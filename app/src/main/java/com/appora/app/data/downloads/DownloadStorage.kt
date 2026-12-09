package com.appora.app.data.downloads

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.ipa.IpaStorage
import com.appora.app.data.repo.AppSettings
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Where finished packages are saved. */
sealed interface DownloadTarget {
    /**
     * The device's public Download folder, through MediaStore. With
     * [subfolder] set — the default — packages go into `Download/Appora`,
     * the folder Appora creates for itself on first run.
     */
    data class PublicDownloads(val subfolder: Boolean = true) : DownloadTarget

    /** A folder the user picked in the system file picker. */
    data class PickedFolder(val treeUri: Uri) : DownloadTarget
}

/** One saved package. [location] is a file path or a `content://` URI that IpaStorage can open. */
data class SavedFile(
    val location: String,
    val displayName: String,
    /**
     * True when the package could not be written to the folder the user
     * picked and was saved to the default `Download/Appora` folder instead.
     * The download itself succeeded; the UI says where the file ended up
     * instead of reporting a finished download as failed.
     */
    val fellBackToDefault: Boolean = false
)

/**
 * One `.ipa` package found in the download folder. [lastModifiedAt] is the
 * file's modification time in milliseconds.
 */
data class DownloadFolderFile(
    val location: String,
    val displayName: String,
    val sizeBytes: Long,
    val lastModifiedAt: Long
)

/**
 * Saves finished packages to the user's download folder and keeps the app's
 * access to that folder valid. The default target is the public Downloads
 * folder (MediaStore, no permission needed). The user can instead pick any
 * folder with the system picker; access to it is a persisted grant that can
 * be revoked by the system or the user, so every use re-checks it and falls
 * back to the default folder when the grant is gone.
 */
class DownloadStorage(private val context: Context) {

    private val resolver get() = context.contentResolver

    /** The target to use for a new download: the picked folder, or the default when it is unusable. */
    fun target(settings: AppSettings): DownloadTarget {
        val raw = settings.downloadFolderUri
        if (raw.isBlank()) return DownloadTarget.PublicDownloads(settings.downloadSubfolder)
        val uri = runCatching { Uri.parse(raw) }.getOrNull()
            ?: return DownloadTarget.PublicDownloads(settings.downloadSubfolder)
        return if (isFolderUsable(uri)) {
            DownloadTarget.PickedFolder(uri)
        } else {
            DownloadTarget.PublicDownloads(settings.downloadSubfolder)
        }
    }

    /**
     * The folder Appora saves new packages into when no custom folder is
     * picked: `Download/Appora`, the folder this method creates on first
     * run. Creating a directory another app can also see needs no
     * permission under MediaStore. An existing folder is left untouched, so
     * this is safe to call on every start; a failure is never fatal —
     * downloads then land directly in the Download folder, which works
     * regardless.
     */
    fun ensureDefaultFolder(): Boolean {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val folder = File(downloads, DEFAULT_SUBFOLDER)
        if (folder.isDirectory) return true
        val made = runCatching { folder.mkdirs() || folder.isDirectory }.getOrDefault(false)
        if (made) return true
        // Some devices refuse a direct mkdir through scoped storage. A file
        // inserted with a relative path creates its parent folders as a side
        // effect; the marker itself is removed again right away, but the
        // folder stays.
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "Appora")
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeSubfolderPath())
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                values
            ) ?: return false
            resolver.delete(uri, null, null)
            folder.isDirectory
        }.getOrDefault(false)
    }

    /** `Download/Appora` — where new packages go by default. */
    private fun relativeSubfolderPath(): String =
        Environment.DIRECTORY_DOWNLOADS + "/" + DEFAULT_SUBFOLDER

    /** True when the picked folder is still readable and writable by the app. */
    fun isFolderUsable(uri: Uri): Boolean {
        if (!uri.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true)) return false
        val granted = resolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission && it.isWritePermission
        }
        if (!granted) return false
        // A persisted grant outlives the folder itself, so check the tree still exists.
        return runCatching {
            val document = DocumentsContract.buildDocumentUriUsingTree(
                uri,
                DocumentsContract.getTreeDocumentId(uri)
            )
            resolver.query(
                document,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null
            )?.use { it.moveToFirst() } == true
        }.getOrDefault(false)
    }

    /** Intent of the system folder picker, opened on the Downloads folder when the device allows it. */
    fun pickFolderIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        )
        runCatching {
            putExtra(DocumentsContract.EXTRA_INITIAL_URI, MediaStore.Downloads.EXTERNAL_CONTENT_URI)
        }
    }

    /**
     * Stores the folder the user picked and takes the persistable grant for
     * it. The grant of a previously picked folder is released. Returns false
     * when the picker returned a tree the app cannot keep.
     */
    fun adoptPickedFolder(uri: Uri, settings: AppSettings): Boolean {
        val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val taken = runCatching {
            resolver.takePersistableUriPermission(uri, takeFlags)
        }.isSuccess
        if (!taken) return false
        val previous = settings.downloadFolderUri
        if (previous.isNotBlank() && previous != uri.toString()) {
            runCatching {
                resolver.releasePersistableUriPermission(Uri.parse(previous), takeFlags)
            }
        }
        return true
    }

    fun releaseFolder(settings: AppSettings) {
        val previous = settings.downloadFolderUri
        if (previous.isBlank()) return
        runCatching {
            resolver.releasePersistableUriPermission(
                Uri.parse(previous),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
    }

    /**
     * Short description of a picked folder for the UI, such as
     * "Download/Appora" or "SD card/Backups"; null when it cannot be read.
     */
    fun describeFolder(uri: Uri): String? {
        val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return null
        val volume = id.substringBefore(':', "")
        val path = id.substringAfter(':', "")
        if (path.isNotBlank()) return path.trimStart('/')
        val name = runCatching {
            val document = DocumentsContract.buildDocumentUriUsingTree(uri, id)
            resolver.query(
                document,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        }.getOrNull()
        return name ?: if (volume.equals("primary", ignoreCase = true)) "Internal storage" else volume
    }

    /**
     * Copies a finished package into [target]. The copy is streamed in
     * chunks and checks [isCancelled] between chunks; when the coroutine is
     * cancelled midway, the partially written destination is removed again.
     */
    suspend fun write(
        target: DownloadTarget,
        displayName: String,
        source: File,
        isCancelled: () -> Boolean
    ): SavedFile = withContext(Dispatchers.IO) {
        when (target) {
            is DownloadTarget.PublicDownloads -> writePublic(target.subfolder, displayName, source, isCancelled)
            is DownloadTarget.PickedFolder -> writeToPickedFolderReliably(target, displayName, source, isCancelled)
        }
    }

    /**
     * Saves into the folder the user picked — with the resilience a
     * finished package deserves. At this point the package is fully
     * downloaded and verified; failing here used to report the whole
     * download as failed (and, before that, even discard the complete
     * file) just because the provider rejected the write at the last
     * step: a tree that changed underneath a surviving grant, a provider
     * answering with a native error, a drive that hiccups.
     *
     * So: the write is tried twice — the failure modes here are commonly
     * transient — and when the folder still refuses, the package goes to
     * the default `Download/Appora` folder, which no provider can lock
     * the app out of. The result then carries
     * [SavedFile.fellBackToDefault] so the UI can tell the user where
     * the file landed instead of showing a failure for a download that
     * succeeded.
     */
    private suspend fun writeToPickedFolderReliably(
        target: DownloadTarget.PickedFolder,
        displayName: String,
        source: File,
        isCancelled: () -> Boolean
    ): SavedFile {
        writePicked(target.treeUri, displayName, source, isCancelled)?.let { return it }
        writePicked(target.treeUri, displayName, source, isCancelled)?.let { return it }
        ApporaLog.w(
            "DOWNLOAD",
            "the picked download folder refused the finished package twice; " +
                "saving to " + relativeSubfolderPath() + " instead"
        )
        val saved = writePublic(subfolder = true, displayName, source, isCancelled)
        return saved.copy(fellBackToDefault = true)
    }

    /**
     * Free space at [target], or null when it cannot be determined. A folder
     * on a removable card is measured through its mount point, which is not
     * always readable; the caller then skips the space check.
     */
    fun freeBytes(target: DownloadTarget): Long? = runCatching {
        val path = when (target) {
            is DownloadTarget.PublicDownloads ->
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).absolutePath
            is DownloadTarget.PickedFolder -> folderPath(target.treeUri) ?: return null
        }
        StatFs(path).availableBytes
    }.getOrNull()

    /** True when files saved at [target] take space on the phone's internal storage, like the app's staging files do. */
    fun isOnInternalStorage(target: DownloadTarget): Boolean = when (target) {
        is DownloadTarget.PublicDownloads -> true
        is DownloadTarget.PickedFolder ->
            folderPath(target.treeUri)?.startsWith("/storage/emulated/") == true
    }

    /** File-system path of a picked folder: `primary:Download/Appora` → `/storage/emulated/0/Download/Appora`, or null off the local volume. */
    fun folderPath(treeUri: Uri): String? {
        val id = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        val volume = id.substringBefore(':', "")
        val relative = id.substringAfter(':', "")
        val root = if (volume.equals("primary", ignoreCase = true)) {
            "/storage/emulated/0"
        } else {
            "/storage/$volume"
        }
        return File(root, relative).absolutePath
    }

    /** Deletes a saved package; returns false when nothing was deleted. */
    fun delete(location: String): Boolean = runCatching {
        when {
            location.isBlank() -> false
            IpaStorage.isContentUri(location) -> resolver.delete(Uri.parse(location), null, null) > 0
            else -> File(location).delete()
        }
    }.getOrDefault(false)

    /**
     * Every `.ipa` package in [target], wherever the download folder lives:
     * the device's Download folder through MediaStore, or the picked folder
     * through its document provider. Files other apps put there are listed
     * as long as they are visible to this app.
     */
    fun listPackages(target: DownloadTarget): List<DownloadFolderFile> = runCatching {
        when (target) {
            is DownloadTarget.PublicDownloads -> listPublicDownloads()
            is DownloadTarget.PickedFolder -> listPickedFolder(target.treeUri)
        }
    }.getOrDefault(emptyList())

    private fun listPublicDownloads(): List<DownloadFolderFile> {
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val result = mutableListOf<DownloadFolderFile>()
        resolver.query(
            collection,
            arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DATA,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED
            ),
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("%.ipa"),
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME))
                    ?: continue
                if (!name.endsWith(".ipa", ignoreCase = true)) continue
                val path = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA))
                // A plain path is what finished downloads are registered with;
                // the collection URI is the fallback for providers that keep
                // the real path to themselves.
                val location = if (!path.isNullOrBlank()) {
                    path
                } else {
                    ContentUris.withAppendedId(
                        collection,
                        cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    ).toString()
                }
                result += DownloadFolderFile(
                    location = location,
                    displayName = name,
                    sizeBytes = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)),
                    lastModifiedAt = cursor.getLong(
                        cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                    ) * 1000L
                )
            }
        }
        return result
    }

    private fun listPickedFolder(treeUri: Uri): List<DownloadFolderFile> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri)
        )
        val result = mutableListOf<DownloadFolderFile>()
        resolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            ),
            null,
            null,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                ) ?: continue
                if (!name.endsWith(".ipa", ignoreCase = true)) continue
                val documentId = cursor.getString(
                    cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                )
                result += DownloadFolderFile(
                    location = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId).toString(),
                    displayName = name,
                    sizeBytes = cursor.getLong(cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)),
                    lastModifiedAt = cursor.getLong(
                        cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    )
                )
            }
        }
        return result
    }

    private suspend fun writePublic(
        subfolder: Boolean,
        displayName: String,
        source: File,
        isCancelled: () -> Boolean
    ): SavedFile {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            // New packages land in Download/Appora unless the user turned the
            // tidy folder off; MediaStore creates the folder when needed.
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                if (subfolder) relativeSubfolderPath() else Environment.DIRECTORY_DOWNLOADS
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values)
            ?: throw ApporaException(
                ErrorKind.STORAGE,
                "Could not create the file in the Downloads folder."
            )
        try {
            resolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input -> copy(input, output, isCancelled) }
            } ?: throw IOException("The Downloads folder did not open the file for writing")
            val published = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, published, null, null) == 0) {
                throw IOException("The Downloads folder did not finish the file")
            }
        } catch (cancelled: CancellationException) {
            runCatching { resolver.delete(uri, null, null) }
            throw cancelled
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw ApporaException(
                ErrorKind.STORAGE,
                "Saving to the Downloads folder failed: ${error.message ?: "storage error"}"
            )
        }
        // A plain path is faster for the Library and Inspector; the MediaStore
        // URI is the fallback and stays readable by this app without permission.
        val path = publicPath(uri)
        return SavedFile(
            location = path ?: uri.toString(),
            displayName = displayName
        )
    }

    /**
     * Writes into the picked folder, or null when the folder refused —
     * a grant that outlived its tree, a provider answering with a native
     * error, a full or vanished destination. The caller decides whether
     * to retry or to save elsewhere; only cancellation is propagated.
     */
    private suspend fun writePicked(
        treeUri: Uri,
        displayName: String,
        source: File,
        isCancelled: () -> Boolean
    ): SavedFile? {
        try {
            val parent = DocumentsContract.buildTreeDocumentUri(
                treeUri.authority,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
            val wanted = uniqueName(parent, displayName)
            val document = DocumentsContract.createDocument(
                resolver,
                parent,
                "application/octet-stream",
                wanted
            ) ?: return null
            var complete = false
            try {
                resolver.openOutputStream(document)?.use { output ->
                    source.inputStream().use { input -> copy(input, output, isCancelled) }
                } ?: return null
                complete = true
            } finally {
                if (!complete) runCatching { DocumentsContract.deleteDocument(resolver, document) }
            }
            // Some providers append an extension for a generic MIME type
            // ("name.ipa.bin"); the package keeps its real name.
            var name = documentName(document) ?: wanted
            if (name != wanted) {
                runCatching { DocumentsContract.renameDocument(resolver, document, wanted) }
                    .getOrNull()?.let { name = documentName(it) ?: wanted }
            }
            return SavedFile(location = document.toString(), displayName = name)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ApporaLog.w(
                "DOWNLOAD",
                "the download folder refused the package: ${error.javaClass.simpleName}" +
                    (error.message?.let { ": $it" } ?: "")
            )
            return null
        }
    }

    private suspend fun copy(input: InputStream, output: OutputStream, isCancelled: () -> Boolean) {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        while (true) {
            coroutineContext.ensureActive()
            if (isCancelled()) throw CancellationException("Copy interrupted")
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
        output.flush()
    }

    private fun publicPath(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val path = cursor.getString(0) ?: return@use null
            val file = File(path)
            if (file.length() > 0L) path else null
        }
    }.getOrNull() ?: null

    private fun documentName(document: Uri): String? = runCatching {
        resolver.query(
            document,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    /** [base], with " (n)" before the extension when a file of that name already exists. */
    private fun uniqueName(parent: Uri, base: String): String {
        val existing = runCatching {
            resolver.query(
                DocumentsContract.buildChildDocumentsUriUsingTree(
                    parent,
                    DocumentsContract.getDocumentId(parent)
                ),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                val names = mutableSetOf<String>()
                while (cursor.moveToNext()) cursor.getString(0)?.let(names::add)
                names
            }
        }.getOrNull()
        if (existing == null || base !in existing) return base
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        val extension = if (dot > 0) base.substring(dot) else ""
        var index = 1
        while ("$stem ($index)$extension" in existing) index++
        return "$stem ($index)$extension"
    }

    private companion object {
        const val COPY_BUFFER_BYTES = 4 * 1024 * 1024

        /** The folder Appora creates inside the device's Download folder. */
        const val DEFAULT_SUBFOLDER = "Appora"
    }
}
