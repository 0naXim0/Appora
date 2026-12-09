package com.appora.app.data.ipa

import androidx.compose.foundation.layout.size
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.zip.Inflater
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update

/**
 * Read-only ZIP reader on top of a [RandomAccessReader].
 *
 * IPA packages are ordinary ZIP archives. `java.util.zip.ZipFile` can only
 * open real files, which ruled out packages kept behind a content URI, so this
 * reader parses the central directory itself. Only what an IPA needs is
 * supported: stored and deflated entries, UTF-8 names, ZIP64 sizes and a
 * bounded read into memory. Encrypted entries are reported, not decrypted.
 */
class RandomAccessZip private constructor(
    private val reader: RandomAccessReader,
    private val centralDirectory: ByteArray,
    entries: List<Entry>
) : Closeable {

    class Entry internal constructor(
        val name: String,
        val compressedSize: Long,
        val size: Long,
        val crc: Long,
        val method: Int,
        internal val localOffset: Long,
        val encrypted: Boolean
    ) {
        val isDirectory: Boolean get() = name.endsWith("/")

        /** Where the entry's bytes start; resolved from the local header on first use. */
        internal var dataOffset: Long = -1L
    }

    val entries: List<Entry> = entries

    private val byName: Map<String, Entry> = entries.associateBy { it.name }

    fun entry(name: String): Entry? = byName[name]

    /**
     * Closes the reader this archive was opened with. The archive is unusable
     * afterwards.
     */
    override fun close() {
        reader.close()
    }

    /** Entries whose name starts with [prefix] and that are not directories. */
    fun entriesUnder(prefix: String): List<Entry> =
        entries.filter { it.name.startsWith(prefix) && !it.isDirectory }

    /** True when the archive contains at least one non-directory entry. */
    val hasFiles: Boolean get() = entries.any { !it.isDirectory }

    /**
     * Streams a whole entry, decompressed. Reading an encrypted entry fails
     * with [IOException]; anything else that is unsupported (an unknown
     * compression method, corrupt data) fails the same way rather than
     * returning silently wrong bytes.
     */
    @Throws(IOException::class)
    fun open(entry: Entry): InputStream {
        requireEntry(entry)
        val compressed = SliceInputStream(resolveDataOffset(entry), entry.compressedSize)
        return when (entry.method) {
            METHOD_STORED -> compressed
            METHOD_DEFLATED -> InflaterInputStream(compressed)
            else -> throw IOException("Unsupported ZIP compression method ${entry.method}")
        }
    }

    /**
     * Where an entry's bytes start. The value is read from the entry's local
     * header the first time the entry is opened — opening the archive only
     * parses the central directory, which makes a scan of a package with
     * thousands of entries two reads instead of thousands. An entry whose
     * local header is unreadable fails here, when it is used; a broken entry
     * the caller never opens can no longer reject the whole package.
     */
    @Throws(IOException::class)
    private fun resolveDataOffset(entry: Entry): Long {
        val cached = entry.dataOffset
        if (cached >= 0L) return cached
        if (entry.localOffset < 0 || entry.localOffset + 30 > reader.length) {
            throw IOException("ZIP entry ${entry.name} is out of bounds")
        }
        val local = reader.readAt(entry.localOffset, 30)
        if (local.size < 30 || local.u32(0) != LOCAL_FILE_HEADER) {
            throw IOException("ZIP local header is corrupt")
        }
        val offset = entry.localOffset + 30 + local.u16(26) + local.u16(28)
        if (offset > reader.length) throw IOException("ZIP entry ${entry.name} is out of bounds")
        entry.dataOffset = offset
        return offset
    }

    /**
     * Reads at most [limit] decompressed bytes of [entry], from its start.
     * Returns fewer bytes only when the entry is shorter. Used for large
     * entries (the executable) of which only the head is needed.
     */
    @Throws(IOException::class)
    fun readPrefix(entry: Entry, limit: Int): ByteArray {
        require(limit > 0) { "limit must be positive" }
        requireEntry(entry)
        // The size is unknown (0) for entries written with a trailing data
        // descriptor; then simply read up to the limit.
        val wanted = if (entry.size > 0L) minOf(limit.toLong(), entry.size).toInt() else limit
        open(entry).use { stream ->
            val buffer = ByteArray(wanted)
            var read = 0
            while (read < wanted) {
                val count = stream.read(buffer, read, wanted - read)
                if (count < 0) break
                read += count
            }
            return if (read == wanted) buffer else buffer.copyOf(read)
        }
    }

    /** Reads a whole entry into memory; entries above [limit] bytes are rejected. */
    @Throws(IOException::class)
    fun read(entry: Entry, limit: Int = MAX_ENTRY_BYTES): ByteArray {
        requireEntry(entry)
        if (entry.size > limit) throw IOException("ZIP entry ${entry.name} is too large to read")
        val output = ByteArrayOutputStream(entry.size.coerceIn(0L, limit.toLong()).toInt().coerceAtLeast(64))
        open(entry).use { stream ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > limit) throw IOException("ZIP entry ${entry.name} is too large to read")
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }

    private fun requireEntry(entry: Entry) {
        if (entry.encrypted) throw IOException("ZIP entry ${entry.name} is encrypted")
        if (entry.isDirectory) throw IOException("ZIP entry ${entry.name} is a directory")
    }

    /** Raw bytes of the archive in [position, position + size). */
    private inner class SliceInputStream(private var position: Long, private var remaining: Long) : InputStream() {
        override fun read(): Int {
            val one = readBytes(1)
            return if (one.isEmpty()) -1 else one[0].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            val chunk = readBytes(length)
            if (chunk.isEmpty()) return -1
            System.arraycopy(chunk, 0, buffer, offset, chunk.size)
            return chunk.size
        }

        private fun readBytes(wanted: Int): ByteArray {
            if (remaining <= 0L) return ByteArray(0)
            val size = minOf(wanted.toLong(), remaining, CHUNK_BYTES.toLong()).toInt()
            val chunk = reader.readAt(position, size)
            if (chunk.isEmpty()) throw EOFException("ZIP entry data is truncated")
            position += chunk.size
            remaining -= chunk.size
            return chunk
        }
    }

    /** Inflate stream without a zlib wrapper (raw DEFLATE, as used by ZIP). */
    private class InflaterInputStream(private val source: InputStream) : InputStream() {
        private val inflater = Inflater(true)
        private val input = ByteArray(32 * 1024)
        private val inflated = ByteArray(32 * 1024)
        private var inflatedStart = 0
        private var inflatedEnd = 0
        private val single = ByteArray(1)

        override fun read(): Int {
            val count = read(single, 0, 1)
            return if (count <= 0) -1 else single[0].toInt() and 0xFF
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            // Inflate in chunks until at least one byte is available or the
            // DEFLATE stream ends. A chunk can come back empty when the
            // inflater only consumed bookkeeping, so the end of the stream,
            // not an empty chunk, terminates the loop.
            while (inflatedStart >= inflatedEnd) {
                if (inflater.finished()) return -1
                if (inflater.needsInput()) {
                    val count = source.read(input)
                    if (count < 0) throw EOFException("Deflated ZIP entry is truncated")
                    inflater.setInput(input, 0, count)
                }
                inflatedStart = 0
                inflatedEnd = inflater.inflate(inflated)
            }
            val count = minOf(length, inflatedEnd - inflatedStart)
            System.arraycopy(inflated, inflatedStart, buffer, offset, count)
            inflatedStart += count
            return count
        }

        override fun close() {
            inflater.end()
        }
    }

    companion object {
        private const val METHOD_STORED = 0
        private const val METHOD_DEFLATED = 8

        /** Largest entry read into memory (plists, icons, provisioning profiles are far below this). */
        const val MAX_ENTRY_BYTES = 64 * 1024 * 1024
        private const val MAX_DIRECTORY_BYTES = 32 * 1024 * 1024
        private const val CHUNK_BYTES = 256 * 1024

        private const val END_OF_CENTRAL_DIRECTORY = 0x06054b50L
        private const val CENTRAL_FILE_HEADER = 0x02014b50L
        private const val LOCAL_FILE_HEADER = 0x04034b50L
        private const val ZIP64_END_OF_CENTRAL_DIRECTORY = 0x06064b50L
        private const val ZIP64_END_OF_CENTRAL_DIRECTORY_LOCATOR = 0x07064b50L
        private const val FLAG_ENCRYPTED = 0x1

        /**
         * Parses the central directory of the archive behind [reader]. The
         * returned archive owns the reader and closes it in [close].
         */
        @Throws(IOException::class)
        fun open(reader: RandomAccessReader): RandomAccessZip {
            val length = reader.length
            if (length < 22) throw IOException("Archive is too small to be a ZIP file")

            val tailLength = minOf(length, 22L + 65_535L + 20L).toInt()
            val tail = reader.readAt(length - tailLength, tailLength)
            val eocd = findEndOfCentralDirectory(tail) ?: throw IOException("End of ZIP directory not found")

            var count = tail.u16(eocd + 10).toLong()
            var directoryOffset = tail.u32(eocd + 16)
            if (count == 0xFFFFL || directoryOffset == 0xFFFFFFFFL) {
                // ZIP64: the real values sit in the ZIP64 end record that the
                // locator (right before the end record) points at.
                val locator = eocd - 20
                if (locator < 0 || tail.u32(locator) != ZIP64_END_OF_CENTRAL_DIRECTORY_LOCATOR) {
                    throw IOException("ZIP64 locator not found")
                }
                val zip64Offset = tail.u64(locator + 8)
                val record = reader.readAt(zip64Offset, 56)
                if (record.size < 56 || record.u32(0) != ZIP64_END_OF_CENTRAL_DIRECTORY) {
                    throw IOException("ZIP64 end record not found")
                }
                count = record.u64(32)
                directoryOffset = record.u64(48)
            }
            if (count < 0 || count > 1_000_000) throw IOException("ZIP entry count is invalid")

            val directorySize = length - directoryOffset
            if (directoryOffset < 0 || directoryOffset >= length || directorySize > MAX_DIRECTORY_BYTES) {
                throw IOException("ZIP directory is out of bounds")
            }
            val directory = reader.readAt(directoryOffset, directorySize.toInt())
            if (directory.size < 4L * count) throw IOException("ZIP directory is truncated")

            val entries = ArrayList<Entry>(count.toInt())
            var cursor = 0
            repeat(count.toInt()) {
                if (cursor + 46 > directory.size || directory.u32(cursor) != CENTRAL_FILE_HEADER) {
                    throw IOException("ZIP directory is corrupt")
                }
                val flags = directory.u16(cursor + 8)
                val method = directory.u16(cursor + 10)
                val crc = directory.u32(cursor + 16)
                var compressedSize = directory.u32(cursor + 20)
                var size = directory.u32(cursor + 24)
                val nameLength = directory.u16(cursor + 28)
                val extraLength = directory.u16(cursor + 30)
                val commentLength = directory.u16(cursor + 32)
                var localOffset = directory.u32(cursor + 42)
                if (cursor + 46 + nameLength > directory.size) throw IOException("ZIP directory is corrupt")
                val name = String(directory, cursor + 46, nameLength, Charsets.UTF_8)
                val extraStart = cursor + 46 + nameLength
                if (extraStart + extraLength > directory.size) throw IOException("ZIP directory is corrupt")

                // ZIP64 stores 64-bit values in the extended field, in order,
                // for each of the three fields that was marked with 0xFFFFFFFF.
                var extraCursor = extraStart
                val extraEnd = extraStart + extraLength
                while (extraCursor + 4 <= extraEnd) {
                    val tag = directory.u16(extraCursor)
                    val fieldLength = directory.u16(extraCursor + 2)
                    val fieldStart = extraCursor + 4
                    if (fieldStart + fieldLength > extraEnd) break
                    if (tag == 0x0001) {
                        var fieldCursor = fieldStart
                        if (size == 0xFFFFFFFFL && fieldCursor + 8 <= fieldStart + fieldLength) {
                            size = directory.u64(fieldCursor); fieldCursor += 8
                        }
                        if (compressedSize == 0xFFFFFFFFL && fieldCursor + 8 <= fieldStart + fieldLength) {
                            compressedSize = directory.u64(fieldCursor); fieldCursor += 8
                        }
                        if (localOffset == 0xFFFFFFFFL && fieldCursor + 8 <= fieldStart + fieldLength) {
                            localOffset = directory.u64(fieldCursor)
                        }
                    }
                    extraCursor = fieldStart + fieldLength
                }

                // Resolve where the entry's bytes start: after the local
                // header, whose name and extra field lengths can differ from
                // the central record. The header is read on first use
                // (see [resolveDataOffset]), so opening the archive stays
                // two reads no matter how many entries it has.
                entries += Entry(
                    name = name,
                    compressedSize = compressedSize,
                    size = size,
                    crc = crc,
                    method = method,
                    localOffset = localOffset,
                    encrypted = flags and FLAG_ENCRYPTED != 0
                )
                cursor = extraStart + extraLength + commentLength
            }
            return RandomAccessZip(reader, directory, entries)
        }

        /**
         * Position of the end record inside [tail]. The record is found from
         * the back so an archive comment (or a signature inside a file's data
         * stored at the end) cannot be mistaken for it; the comment length
         * must match the remaining bytes for the match to count.
         */
        private fun findEndOfCentralDirectory(tail: ByteArray): Int? {
            var position = tail.size - 22
            while (position >= 0) {
                if (tail.u32(position) == END_OF_CENTRAL_DIRECTORY) {
                    val commentLength = tail.u16(position + 20)
                    if (position + 22 + commentLength == tail.size) return position
                }
                position--
            }
            return null
        }

        private fun ByteArray.u16(offset: Int): Int =
            (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

        private fun ByteArray.u32(offset: Int): Long =
            u16(offset).toLong() or (u16(offset + 2).toLong() shl 16)

        private fun ByteArray.u64(offset: Int): Long =
            u32(offset) or (u32(offset + 4) shl 32)
    }
}
