package com.appora.app.data.repo

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.FileProvider
import com.appora.app.data.db.ActivityDao
import com.appora.app.data.db.ActivityEntity
import com.appora.app.data.db.LibraryDao
import com.appora.app.data.db.LibraryEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.downloads.DownloadStorage
import com.appora.app.data.downloads.DownloadTarget
import com.appora.app.data.ipa.IpaStorage
import com.appora.app.data.plist.IpaInspector
import com.appora.app.data.plist.IpaMetadata
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class LibraryStats(val count: Int, val totalBytes: Long)

/** Outcome of an import. Only real IPA packages are counted as imported. */
data class ImportResult(
    /** Packages added to the Library. */
    val imported: List<LibraryEntity>,
    /** Packages whose content is already in the Library; they were not added again. */
    val duplicates: Int,
    /** Selected files that are not IPA packages. They were ignored completely. */
    val skipped: Int,
    /** Names of files that could not be read. */
    val failed: List<String>
) {
    /** Files that will not appear in the Library, with a reason for each. */
    val notImported: Int get() = duplicates + skipped + failed.size
}

/** What a download-folder sync changed. */
data class LibrarySyncResult(val added: Int, val removed: Int)

private sealed interface ImportOutcome {
    data class Added(val item: LibraryEntity) : ImportOutcome
    data object Duplicate : ImportOutcome
    data object NotAnIpa : ImportOutcome

    /** The package could not be read at all (provider, grant, storage). */
    data class Failed(val name: String) : ImportOutcome
}

/**
 * The Library: a collection of IPA references. Downloads are registered when
 * they finish, imports keep a reference to the file the user picked (the
 * package is never copied — a 2 GB import must not turn into 4 GB of
 * storage), and [syncWithDownloadFolder] keeps the whole thing in step with
 * what is actually on disk.
 */
class LibraryRepository(
    private val context: Context,
    private val libraryDao: LibraryDao,
    private val activityDao: ActivityDao,
    private val settingsRepository: SettingsRepository,
    private val downloadStorage: DownloadStorage
) {

    val items = libraryDao.observeAll()

    private val inspector = IpaInspector()
    private val syncMutex = Mutex()

    /** Wall clock of the last finished folder sync; guards the screen-open sync. */
    @Volatile
    private var lastSyncAt = 0L

    /** Set when the background DRM-state backfill ran; once per process. */
    @Volatile
    private var encryptionBackfillRan = false

    /**
     * Imports packages the user picked, one file at a time. A file only
     * becomes a Library entry when its archive really holds an app bundle
     * (`Payload/<App>.app/Info.plist`) — the content decides, never the file
     * name or the MIME type a provider reports. The package itself is NOT
     * copied: the entry keeps a reference to the picked location and reads
     * it there, so importing never doubles the storage the packages take.
     * Packages whose content is already in the Library are not added twice.
     * A package that could not be read at all (provider error, revoked
     * grant, no space for a streamed copy) is reported as failed — that
     * must not be presented as "not an IPA".
     */
    suspend fun import(
        uris: List<Uri>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): ImportResult = withContext(Dispatchers.IO) {
        val imported = mutableListOf<LibraryEntity>()
        val failed = mutableListOf<String>()
        var duplicates = 0
        var skipped = 0
        uris.forEachIndexed { index, uri ->
            val location = storageLocation(uri)
            val name = IpaStorage.displayName(context, location) ?: "file ${index + 1}"
            try {
                when (val outcome = importOne(uri, location)) {
                    is ImportOutcome.Added -> imported += outcome.item
                    ImportOutcome.Duplicate -> duplicates++
                    ImportOutcome.NotAnIpa -> skipped++
                    is ImportOutcome.Failed -> failed += outcome.name
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ApporaLog.e("LIBRARY", "import of $name failed", error)
                failed += name
            }
            onProgress(index + 1, uris.size)
        }
        if (imported.isNotEmpty()) {
            activityDao.insert(
                ActivityEntity(
                    id = UUID.randomUUID().toString(),
                    accountId = null,
                    type = "library",
                    title = if (imported.size == 1) "IPA imported" else "${imported.size} IPAs imported",
                    detail = imported.first().appName +
                        if (imported.size > 1) " and ${imported.size - 1} more" else "",
                    timestamp = System.currentTimeMillis()
                )
            )
        }
        ApporaLog.i(
            "LIBRARY",
            "import of ${uris.size} file(s): ${imported.size} imported, $duplicates already present, $skipped not IPAs, ${failed.size} failed"
        )
        ImportResult(
            imported = imported,
            duplicates = duplicates,
            skipped = skipped,
            failed = failed
        )
    }

    /**
     * Registers the package behind [uri] as a reference. Access to the file
     * is kept across restarts with a persistable URI grant when the picker
     * offers one; when access is lost later, the entry stays and every
     * action on it reports the file as unavailable instead of failing
     * silently.
     */
    private suspend fun importOne(uri: Uri, location: String): ImportOutcome {
        if (location.startsWith("content://")) {
            // Best effort: some pickers only give a short-lived grant.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        val name = IpaStorage.displayName(context, location) ?: "Imported.ipa"
        if (libraryDao.getByPath(location) != null) return ImportOutcome.Duplicate
        // Opening first separates the two failure classes: an open failure
        // is a read problem (provider, grant, no room for a streamed copy)
        // and must not be presented as "not an IPA", while any error on
        // already-readable bytes is a structural verdict on the content.
        val metadata = try {
            IpaStorage.open(context, location).use { reader ->
                try {
                    inspector.inspect(reader)
                } catch (structural: Exception) {
                    // No readable app bundle: no Payload/<App>.app/Info.plist
                    // or no ZIP archive at all.
                    ApporaLog.w("LIBRARY", "$name is not an IPA: ${structural.message}")
                    return ImportOutcome.NotAnIpa
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ApporaLog.w("LIBRARY", "$name could not be read: ${error.message}")
            return ImportOutcome.Failed(name)
        }
        if (libraryDao.countBySha256(metadata.sha256) > 0) return ImportOutcome.Duplicate
        val item = toEntity(location, safeName(name), metadata, SOURCE_IMPORT, downloadedAt = null)
        libraryDao.upsert(item)
        return ImportOutcome.Added(item)
    }

    /**
     * Brings the Library in step with the download folder: every package
     * saved there is registered — no matter which Appora run or app put it
     * there — and entries whose file disappeared are dropped. Referenced
     * imports whose file became unreadable are kept: a drive or provider
     * may come back, and the entry says the file is unavailable instead of
     * silently forgetting the user's collection.
     */
    suspend fun syncWithDownloadFolder(force: Boolean = false): LibrarySyncResult = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            // The folder watcher and the app-start scan keep the Library
            // current; a sync that just ran makes a screen re-open a no-op,
            // so returning to the Library never re-scans for nothing.
            // [force] is set by everyone who KNOWS something changed: the
            // watcher after a file event, the startup scan, a folder switch.
            if (!force && System.currentTimeMillis() - lastSyncAt < SYNC_FRESH_MS) {
                return@withLock LibrarySyncResult(0, 0)
            }
            try {
                val settings = settingsRepository.current()
                val target = downloadStorage.target(settings)
                val files = downloadStorage.listPackages(target)

                var removed = 0
                libraryDao.getAll()
                    .filter { it.source == SOURCE_DOWNLOAD && belongsToTarget(it.filePath, target) }
                    .forEach { item ->
                        if (IpaStorage.isReadable(context, item.filePath)) return@forEach
                        libraryDao.delete(item)
                        removed++
                    }

                var added = 0
                for (file in files) {
                    if (libraryDao.getByPath(file.location) != null) continue
                    val metadata = runCatching {
                        IpaStorage.open(context, file.location).use { inspector.inspect(it) }
                    }.getOrNull() ?: continue
                    // The same content is already registered under another
                    // location; keep that entry instead of a second one.
                    if (libraryDao.countBySha256(metadata.sha256) > 0) continue
                    libraryDao.upsert(
                        toEntity(file.location, file.displayName, metadata, SOURCE_DOWNLOAD, downloadedAt = file.lastModifiedAt)
                    )
                    added++
                }
                if (added > 0 || removed > 0) {
                    ApporaLog.i(
                        "LIBRARY",
                        "download folder sync: $added added, $removed removed, ${files.size} package(s) found"
                    )
                }
                LibrarySyncResult(added, removed)
            } finally {
                lastSyncAt = System.currentTimeMillis()
            }
        }
    }

    /**
     * True when [location] points into [target]: only such entries are
     * dropped when their file disappears. A row of an older download folder
     * keeps its entry even after the grant for that folder was released.
     */
    private fun belongsToTarget(location: String, target: DownloadTarget): Boolean = when (target) {
        is DownloadTarget.PublicDownloads ->
            location.startsWith("/storage/emulated/0/Download/") ||
                location.startsWith("content://media/external/downloads/") ||
                location.startsWith("content://media/external_primary/downloads/")

        is DownloadTarget.PickedFolder -> {
            val treeId = runCatching { DocumentsContract.getTreeDocumentId(target.treeUri) }.getOrNull()
            treeId != null && location.contains("/tree/$treeId/")
        }
    }

    /**
     * Registers a package the download worker just saved. Its metadata was
     * read when the download finished, so the file is not read again here.
     */
    suspend fun registerDownload(
        location: String,
        displayName: String,
        metadata: IpaMetadata,
        completedAt: Long,
        artworkUrl: String
    ): LibraryEntity = withContext(Dispatchers.IO) {
        val fresh = toEntity(location, displayName, metadata, SOURCE_DOWNLOAD, completedAt)
            .copy(artworkUrl = artworkUrl)
        // Registering the same saved file again updates its row instead of
        // adding a second one for it.
        val item = libraryDao.getByPath(location)?.let { fresh.copy(id = it.id) } ?: fresh
        libraryDao.upsert(item)
        item
    }

    /**
     * Adds packages that earlier Appora versions saved in the app's private
     * download folder (`files/downloads`) to the Library, so they stay
     * reachable after the update. Files already registered are left alone.
     */
    suspend fun adoptPrivateDownloads(): Int = withContext(Dispatchers.IO) {
        val directory = File(context.filesDir, "downloads")
        val files = directory.listFiles { file ->
            file.isFile && file.name.endsWith(".ipa", ignoreCase = true)
        }.orEmpty()
        var adopted = 0
        for (file in files) {
            if (libraryDao.getByPath(file.absolutePath) != null) continue
            val metadata = runCatching { inspector.inspect(file) }.getOrNull() ?: continue
            libraryDao.upsert(
                toEntity(file.absolutePath, file.name, metadata, SOURCE_DOWNLOAD, downloadedAt = file.lastModified())
            )
            adopted++
        }
        if (adopted > 0) ApporaLog.i("LIBRARY", "added $adopted package(s) from earlier versions to the Library")
        adopted
    }

    /** Records the real size of entries saved before sizes were stored. */
    suspend fun refreshMissingSizes() = withContext(Dispatchers.IO) {
        libraryDao.getWithUnknownSize().forEach { item ->
            val size = IpaStorage.sizeOf(context, item.filePath)
            if (size > 0) libraryDao.updateSize(item.id, size)
        }
    }

    /**
     * Re-reads the DRM state of packages whose `encrypted` value was never
     * recorded — rows saved by an older inspection, or at a moment the
     * executable could not be opened. The inspection screen always computes
     * the state live, so without this backfill its verdict would stay ahead
     * of the card forever. Once per process: packages whose state stays
     * unknown after a real look are not re-opened on every screen visit.
     */
    suspend fun refreshUnknownEncryption() = withContext(Dispatchers.IO) {
        if (encryptionBackfillRan) return@withContext
        encryptionBackfillRan = true
        val pending = libraryDao.getWithUnknownEncryption()
        for (item in pending) {
            val metadata = runCatching {
                IpaStorage.open(context, item.filePath).use { inspector.inspect(it) }
            }.getOrNull() ?: continue
            metadata.encrypted?.let { encrypted ->
                libraryDao.updateEncryption(item.id, encrypted)
            }
        }
    }

    /** Writes a DRM state that a live inspection just read into its row. */
    suspend fun applyEncryption(id: String, encrypted: Boolean) {
        libraryDao.updateEncryption(id, encrypted)
    }

    /** Reads the metadata of a package again, for the Inspector. */
    suspend fun inspect(item: LibraryEntity): IpaMetadata? = withContext(Dispatchers.IO) {
        runCatching { IpaStorage.open(context, item.filePath).use { inspector.inspect(it) } }
            .getOrNull()
    }

    suspend fun rename(id: String, newName: String): String {
        val trimmed = newName.trim()
        if (!trimmed.endsWith(".ipa", ignoreCase = true) || trimmed.contains('/') || trimmed.contains('\\')) {
            throw ApporaException(ErrorKind.ENGINE, "Use a file name ending in .ipa")
        }
        val item = libraryDao.getById(id)
            ?: throw ApporaException(ErrorKind.ENGINE, "File not found")
        if (IpaStorage.isContentUri(item.filePath)) {
            // A package in a folder the user picked is renamed through its
            // document provider.
            val renamed = runCatching {
                DocumentsContract.renameDocument(context.contentResolver, Uri.parse(item.filePath), trimmed)
            }.getOrNull() ?: throw ApporaException(ErrorKind.ENGINE, "Could not rename the file")
            libraryDao.rename(id, trimmed, (renamed ?: Uri.parse(item.filePath)).toString())
        } else {
            val source = File(item.filePath)
            val target = File(source.parentFile, trimmed)
            if (target.exists() && target.absolutePath != source.absolutePath) {
                throw ApporaException(ErrorKind.ENGINE, "A file with that name already exists")
            }
            if (!source.renameTo(target)) {
                throw ApporaException(ErrorKind.ENGINE, "Could not rename the file")
            }
            libraryDao.rename(id, trimmed, target.absolutePath)
        }
        return trimmed
    }

    /**
     * Removes a package from the Library. A package Appora saved itself is
     * deleted from storage with it; a package the user imported by reference
     * keeps its file — it was never Appora's to delete.
     */
    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        val item = libraryDao.getById(id) ?: return@withContext
        if (item.source == SOURCE_DOWNLOAD) {
            val removed = runCatching {
                if (IpaStorage.isContentUri(item.filePath)) {
                    context.contentResolver.delete(Uri.parse(item.filePath), null, null)
                    !IpaStorage.isReadable(context, item.filePath)
                } else {
                    val file = File(item.filePath)
                    file.delete() || !file.exists()
                }
            }.getOrDefault(false)
            if (!removed) {
                ApporaLog.w("LIBRARY", "the file of ${item.fileName} could not be deleted from ${item.filePath}")
            }
        }
        libraryDao.delete(item)
    }

    /** The batch form of [delete], one package after another. */
    suspend fun deleteAll(ids: List<String>) = withContext(Dispatchers.IO) {
        ids.forEach { id -> delete(id) }
    }

    /**
     * Removes entries from the Library without touching any file — the batch
     * form of removing a reference. A downloaded package that still sits in
     * the download folder naturally returns with the next folder sync; an
     * imported reference is gone for good.
     */
    suspend fun removeEntries(ids: List<String>) = withContext(Dispatchers.IO) {
        ids.forEach { id -> libraryDao.getById(id)?.let { libraryDao.delete(it) } }
    }

    suspend fun get(id: String): LibraryEntity? = libraryDao.getById(id)

    suspend fun stats(): LibraryStats = LibraryStats(
        count = libraryDao.count(),
        totalBytes = libraryDao.totalSize()
    )

    /**
     * URI for sharing a package. A package in the user's download folder is
     * shared through its own document URI; the caller must grant read access
     * to it on the share intent.
     */
    fun shareUri(item: LibraryEntity): Uri {
        if (IpaStorage.isContentUri(item.filePath)) return Uri.parse(item.filePath)
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            File(item.filePath)
        )
    }

    suspend fun export(item: LibraryEntity, destination: Uri) = withContext(Dispatchers.IO) {
        val input = try {
            IpaStorage.openStream(context, item.filePath)
        } catch (error: IOException) {
            throw ApporaException(ErrorKind.ENGINE, "File not found")
        }
        val output = context.contentResolver.openOutputStream(destination)
            ?: throw ApporaException(ErrorKind.ENGINE, "Cannot write to the selected location")
        input.use { source ->
            output.use { sink ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    coroutineContext.ensureActive()
                    val read = source.read(buffer)
                    if (read < 0) break
                    sink.write(buffer, 0, read)
                }
            }
        }
    }

    private fun toEntity(
        location: String,
        fileName: String,
        metadata: IpaMetadata,
        source: String,
        downloadedAt: Long?
    ): LibraryEntity = LibraryEntity(
        id = UUID.randomUUID().toString(),
        fileName = fileName,
        filePath = location,
        appName = metadata.displayName.ifBlank {
            metadata.name.ifBlank { fileName.substringBeforeLast('.') }
        },
        bundleId = metadata.bundleId,
        version = metadata.version,
        build = metadata.build,
        minOs = metadata.minOs,
        platform = metadata.platform,
        architectures = metadata.architectures,
        deviceFamilies = metadata.deviceFamilies,
        sizeBytes = metadata.sizeBytes,
        sha256 = metadata.sha256,
        downloadedAt = downloadedAt,
        importedAt = System.currentTimeMillis(),
        source = source,
        encrypted = metadata.encrypted,
        artworkUrl = ""
    )

    private fun safeName(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().ifEmpty { "Imported.ipa" }

    /** A location IpaStorage can open: document URIs stay as they are, file URIs become paths. */
    private fun storageLocation(uri: Uri): String =
        if (uri.scheme.equals("file", ignoreCase = true)) uri.path ?: uri.toString() else uri.toString()

    companion object {
        /** A sync younger than this makes a screen-open sync a no-op. */
        private const val SYNC_FRESH_MS = 10_000L

        const val SOURCE_DOWNLOAD = "DOWNLOAD"
        const val SOURCE_IMPORT = "IMPORT"

        private const val COPY_BUFFER_BYTES = 256 * 1024
    }
}
