package com.appora.app.data.ipa

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import androidx.compose.foundation.layout.size
import com.appora.app.data.debug.ApporaLog
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.flow.catch

/**
 * Positional read access to an IPA, independent of where the package lives.
 *
 * Appora keeps IPAs in two kinds of places: plain files in its own library
 * folder, and documents the user picked with the Android file picker (the
 * custom download folder), which are only reachable through a `content://`
 * URI. Reading through this interface lets the inspector, the icon extractor
 * and the hasher treat both the same way.
 */
interface RandomAccessReader : Closeable {
    /** Total size in bytes. */
    val length: Long

    /**
     * Reads up to [size] bytes starting at [position]. The result is shorter
     * than requested only at the end of the data; it is empty at or past the
     * end.
     */
    fun readAt(position: Long, size: Int): ByteArray
}

/** [RandomAccessReader] over a file on the local file system. */
class FileRandomAccessReader(file: File) : RandomAccessReader {
    private val handle = RandomAccessFile(file, "r")

    override val length: Long = handle.length()

    override fun readAt(position: Long, size: Int): ByteArray {
        if (position < 0 || size <= 0 || position >= length) return ByteArray(0)
        val wanted = min(size.toLong(), length - position).toInt()
        val buffer = ByteArray(wanted)
        var read = 0
        while (read < wanted) {
            handle.seek(position + read)
            val count = handle.read(buffer, read, wanted - read)
            if (count <= 0) break
            read += count
        }
        return if (read == wanted) buffer else buffer.copyOf(read)
    }

    override fun close() {
        handle.close()
    }
}

/**
 * [RandomAccessReader] over a content URI, using the file descriptor the
 * provider hands out. Works for every provider that backs its documents with
 * a real, seekable file (local storage, most file managers). Providers that
 * return a pipe instead cannot be read positionally; [IpaStorage.open] falls
 * back to a temporary copy for those.
 */
class ContentRandomAccessReader(
    private val descriptor: ParcelFileDescriptor,
    private val channel: FileChannel
) : RandomAccessReader {

    override val length: Long = channel.size()

    override fun readAt(position: Long, size: Int): ByteArray {
        if (position < 0 || size <= 0 || position >= length) return ByteArray(0)
        val wanted = min(size.toLong(), length - position).toInt()
        val buffer = ByteBuffer.allocate(wanted)
        var read = 0
        while (read < wanted) {
            buffer.position(read)
            val count = channel.read(buffer, position + read)
            if (count <= 0) break
            read += count
        }
        return if (read == wanted) buffer.array() else buffer.array().copyOf(read)
    }

    /**
     * Closes the descriptor. The channel is backed by the very same file
     * descriptor, so it must not be closed separately: closing one descriptor
     * twice can hit an unrelated descriptor that the system already reused.
     */
    override fun close() {
        runCatching { descriptor.close() }
    }

    companion object {
        /**
         * Opens [uri] for positional reads, or returns null when the provider
         * does not hand out a seekable descriptor (a pipe).
         */
        fun open(context: Context, uri: Uri): ContentRandomAccessReader? {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return null
            try {
                // A stream built on the raw descriptor does not own it; the
                // ParcelFileDescriptor stays the single owner.
                val channel = FileInputStream(descriptor.fileDescriptor).channel
                // A pipe has no length; asking for it fails or yields 0.
                if (channel.size() <= 0L) {
                    descriptor.close()
                    return null
                }
                return ContentRandomAccessReader(descriptor, channel)
            } catch (error: Exception) {
                ApporaLog.d("IPA", "content descriptor for $uri is not seekable: ${error.message}")
                runCatching { descriptor.close() }
                return null
            }
        }
    }
}

/** A copy of a content document in the cache; removed again when closed. */
private class TransientFileRandomAccessReader(
    private val file: File,
    private val cacheDir: File
) : RandomAccessReader {
    private val delegate = FileRandomAccessReader(file)
    override val length: Long get() = delegate.length
    override fun readAt(position: Long, size: Int): ByteArray = delegate.readAt(position, size)
    override fun close() {
        delegate.close()
        file.delete()
        cacheDir.delete()
    }
}

/** Opens IPAs by stored location: an absolute path or a `content://` URI. */
object IpaStorage {

    /**
     * Opens [location] for positional reads. The caller owns the reader and
     * must close it.
     *
     * Throws [IOException] when the location cannot be read at all (file
     * missing, permission revoked, document deleted).
     */
    @Throws(IOException::class)
    fun open(context: Context, location: String): RandomAccessReader {
        if (!isContentUri(location)) {
            val file = File(location)
            if (!file.isFile) throw IOException("IPA file is missing")
            return FileRandomAccessReader(file)
        }
        val uri = Uri.parse(location)
        ContentRandomAccessReader.open(context, uri)?.let { return it }
        // Not seekable: stream it into the cache once, inspect the copy and
        // delete it again. This costs disk space equal to the package, so it
        // is only the fallback for pipe-backed providers.
        val cacheDir = File(context.cacheDir, "ipa-read").apply { mkdirs() }
        val target = File(cacheDir, "${UUID.randomUUID()}.ipa")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("IPA document is not readable")
            input.use { source ->
                target.outputStream().use { sink -> source.copyTo(sink, 256 * 1024) }
            }
            if (target.length() == 0L) throw IOException("IPA document is empty")
            return TransientFileRandomAccessReader(target, cacheDir)
        } catch (error: Exception) {
            target.delete()
            cacheDir.delete()
            if (error is IOException) throw error
            throw IOException("IPA document is not readable", error)
        }
    }

    /**
     * Opens [location] for positional reads WITHOUT ever copying the package:
     * a plain file or a seekable content document. Returns null when only a
     * stream is available (a pipe-backed provider). Callers that must not
     * duplicate gigabytes — icon extraction, quick checks — use this and
     * simply do nothing for such locations.
     */
    fun openSeekable(context: Context, location: String): RandomAccessReader? {
        if (!isContentUri(location)) {
            val file = File(location)
            return if (file.isFile) FileRandomAccessReader(file) else null
        }
        return ContentRandomAccessReader.open(context, Uri.parse(location))
    }

    /** True when the document still exists and Appora may read it. */
    fun isReadable(context: Context, location: String): Boolean {
        if (!isContentUri(location)) return File(location).isFile
        return try {
            context.contentResolver.openFileDescriptor(Uri.parse(location), "r")?.use { true } ?: false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Human-readable document name for a content URI, or the file name of a
     * path. Returns null when the provider does not publish a name.
     */
    fun displayName(context: Context, location: String): String? {
        if (!isContentUri(location)) return File(location).name
        return runCatching {
            context.contentResolver.query(Uri.parse(location), arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    val column = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
                }
        }.getOrNull()
    }

    fun isContentUri(location: String): Boolean = location.startsWith("content://")

    /** Size in bytes, or -1 when it cannot be determined. */
    fun sizeOf(context: Context, location: String): Long {
        if (!isContentUri(location)) {
            val file = File(location)
            return if (file.isFile) file.length() else -1L
        }
        return runCatching {
            context.contentResolver.openFileDescriptor(Uri.parse(location), "r")?.use { descriptor ->
                Os.fstat(descriptor.fileDescriptor).st_size
            } ?: -1L
        }.getOrDefault(-1L)
    }

    /** Opens a stream over the whole package, for hashing or copying. */
    @Throws(IOException::class)
    fun openStream(context: Context, location: String): InputStream {
        if (!isContentUri(location)) return File(location).inputStream()
        return context.contentResolver.openInputStream(Uri.parse(location))
            ?: throw IOException("IPA document is not readable")
    }
}
