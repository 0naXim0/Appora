package com.appora.app.data.repo

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.appora.app.data.db.AccountDao
import com.appora.app.data.db.AppEntity
import com.appora.app.data.db.DownloadDao
import com.appora.app.data.db.DownloadEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.downloads.DownloadStorage
import com.appora.app.data.downloads.DownloadTarget
import com.appora.app.data.downloads.DownloadWorker
import com.appora.app.data.engine.DownloadProgressTracker
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** The download folder as the UI shows it. */
data class DownloadFolderInfo(
    /** True when the user picked a folder (it may have become unusable since). */
    val isCustom: Boolean = false,
    /** True when the picked folder is still readable and writable by the app. */
    val isUsable: Boolean = false,
    /** Path or name of the picked folder; empty for the device's Download folder. */
    val name: String = "",
    /** Free space at the folder, or null when it cannot be measured. */
    val freeBytes: Long? = null
)

class DownloadRepository(
    private val context: Context,
    private val downloadDao: DownloadDao,
    private val accountDao: AccountDao,
    private val settingsRepository: SettingsRepository,
    private val storage: DownloadStorage
) {

    val active = downloadDao.observeActive()
    val completed = downloadDao.observeCompleted()
    val failed = downloadDao.observeFailed()
    val all = downloadDao.observeAll()

    /**
     * Private folder the engine downloads into; finished packages are copied
     * out of it. It is separate from the folder earlier versions saved
     * packages to (`files/downloads`), so those files are never taken for
     * leftovers.
     */
    fun stagingDirectory(): File = File(context.filesDir, "staging").apply { mkdirs() }

    /**
     * The file a download is staged in before it is saved to the download
     * folder. Its name holds the row id, so no two rows share a staging file.
     */
    fun stagingFile(item: DownloadEntity): File = File(stagingDirectory(), DownloadWorker.stagingName(item))

    /** The download that is currently queued, running or paused for an app, if any. */
    fun activeForApp(accountId: String, trackId: Long) = downloadDao.observeActiveForApp(accountId, trackId)

    // ---- Download folder -----------------------------------------------------

    /**
     * The folder new downloads are saved to, as the UI shows it. Reading a
     * picked folder means asking its document provider, so this runs off the
     * main thread and only when something is listening.
     */
    val downloadFolder: Flow<DownloadFolderInfo> = settingsRepository.settings
        .map(::describeDownloadFolder)
        .flowOn(Dispatchers.IO)
        .distinctUntilChanged()

    /**
     * Makes the folder the user picked in the system picker the download
     * folder. Returns false when the system did not grant lasting access to
     * it; the previous folder then stays in use.
     */
    suspend fun setDownloadFolder(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val settings = settingsRepository.current()
        if (!storage.adoptPickedFolder(uri, settings)) return@withContext false
        settingsRepository.setDownloadFolder(uri.toString())
        ApporaLog.i("DOWNLOADS", "download folder changed")
        true
    }

    /** Saves downloads to the device's Download folder again and gives up the picked folder's grant. */
    suspend fun resetDownloadFolder() = withContext(Dispatchers.IO) {
        storage.releaseFolder(settingsRepository.current())
        settingsRepository.setDownloadFolder("")
        ApporaLog.i("DOWNLOADS", "download folder reset to the device Download folder")
    }

    private fun describeDownloadFolder(settings: AppSettings): DownloadFolderInfo {
        val custom = settings.downloadFolderUri.isNotBlank()
        val target = storage.target(settings)
        val free = runCatching { storage.freeBytes(target) }.getOrNull()
        return when (target) {
            is DownloadTarget.PublicDownloads -> DownloadFolderInfo(
                isCustom = custom,
                isUsable = false,
                // The default location names the exact folder: Download/Appora
                // with the tidy subfolder, the Download folder itself without.
                name = if (target.subfolder) "Download/Appora" else "Download",
                freeBytes = free
            )

            is DownloadTarget.PickedFolder -> DownloadFolderInfo(
                isCustom = true,
                isUsable = true,
                name = runCatching { storage.describeFolder(target.treeUri) }.getOrNull()
                    ?: target.treeUri.lastPathSegment.orEmpty(),
                freeBytes = free
            )
        }
    }

    suspend fun enqueue(
        accountId: String,
        app: AppEntity,
        versionId: String?,
        versionLabel: String?,
        platform: String = "iphone"
    ): String {
        val existing = downloadDao.findActiveForApp(accountId, app.trackId)
        if (existing != null && existing.versionId == versionId) {
            ApporaLog.i(
                "QUEUE",
                "already queued: ${app.name} (${existing.status}) id=${existing.id}"
            )
            // Always (re-)schedule, even for a row that already exists: if the
            // process died between the row insert and the WorkManager run
            // (or the work already finished terminally while the row stayed
            // QUEUED), a fresh KEEP enqueue revives it. If a worker is already
            // running for this row, KEEP makes this a no-op. This is the fix
            // for rows that sat at 0% forever while every new tap silently
            // returned "already queued" without ever starting a worker.
            schedule(existing.id)
            return existing.id
        }

        val id = UUID.randomUUID().toString()
        val entity = DownloadEntity(
            id = id,
            accountId = accountId,
            trackId = app.trackId,
            appName = app.name,
            bundleId = app.bundleId,
            artworkUrl = app.artworkUrl.ifBlank { app.artworkUrlLarge },
            versionId = versionId,
            versionLabel = versionLabel,
            platform = platform,
            status = STATUS_QUEUED,
            bytesDownloaded = 0L,
            totalBytes = 0L,
            filePath = null,
            error = null,
            phase = null,
            createdAt = System.currentTimeMillis(),
            startedAt = null,
            completedAt = null,
            attempt = 0
        )
        downloadDao.upsert(entity)
        ApporaLog.i(
            "QUEUE",
            "enqueued ${app.name} trackId=${app.trackId} version=${versionLabel ?: "latest"} id=$id"
        )
        schedule(id)
        return id
    }

    suspend fun enqueueByIds(
        accountId: String,
        apps: List<AppEntity>,
        versionIds: Map<Long, String> = emptyMap(),
        versionLabels: Map<Long, String> = emptyMap()
    ): List<String> = apps.map { app ->
        enqueue(
            accountId = accountId,
            app = app,
            versionId = versionIds[app.trackId],
            versionLabel = versionLabels[app.trackId]
        )
    }

    /**
     * Hands a row to WorkManager. Each row is one unique work, so scheduling
     * the same row twice never starts two workers for it. Downloads wait for
     * an unmetered network when the user turned mobile data off.
     */
    private suspend fun schedule(id: String, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val settings = settingsRepository.current()
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_DOWNLOAD_ID to id))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(
                        if (settings.mobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
                    )
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG_DOWNLOAD)
            .build()
        runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(workName(id), policy, request)
        }.onFailure {
            ApporaLog.e("QUEUE", "enqueueUniqueWork($id) failed — download can never start", it)
        }
    }

    /**
     * Pauses a download. The row is changed before the worker is cancelled,
     * so a worker that is still finishing sees the pause at its next check
     * and leaves the row alone.
     */
    suspend fun pause(id: String) {
        ApporaLog.i("QUEUE", "pause requested for $id")
        if (downloadDao.pause(id) == 0) return
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        val item = downloadDao.getById(id) ?: return
        val output = stagingFile(item)
        // The engine continues a pinned version from the bytes it already has;
        // the extra ranges of a large package are always fetched again, so
        // they are removed here. An unpinned "latest" download may resolve to
        // a newer version later, so its partial file must not be reused.
        if (item.versionId.isNullOrBlank()) {
            DownloadProgressTracker(output).discardStaging(keepOutput = false)
            downloadDao.updateProgress(id, 0L, 0L)
        } else {
            DownloadProgressTracker.stagingFile(output, DownloadProgressTracker.PARTS_SUFFIX).deleteRecursively()
            // The bytes already received sit in the engine's temp file, not in the
            // final one, so the row keeps showing them while it is paused.
            downloadDao.updateProgress(
                id,
                DownloadProgressTracker(output).snapshot().downloaded,
                item.totalBytes
            )
        }
    }

    /** Continues a paused download; its worker starts again from the staging file. */
    suspend fun resume(id: String) {
        ApporaLog.i("QUEUE", "resume requested for $id")
        if (downloadDao.requeue(id, listOf(STATUS_PAUSED)) == 0) return
        replaceWorker(id)
    }

    /**
     * Starts a failed or cancelled download again. Partial files are not
     * removed here: the worker keeps a package that is already complete and
     * only saves it, and discards anything incomplete.
     */
    suspend fun retry(id: String) {
        ApporaLog.i("QUEUE", "retry requested for $id")
        if (downloadDao.restart(id) == 0) return
        replaceWorker(id)
    }

    /**
     * Queues a row again after its worker was stopped or cancelled (pause,
     * retry, a changed network rule). The old worker gets a moment to finish
     * its bookkeeping, so it cannot change the row behind the new worker's
     * back; the request then replaces whatever is left of it. With the KEEP
     * policy a request handed over while the old work is still stopping
     * would be dropped and the row would wait forever.
     */
    private suspend fun replaceWorker(id: String) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelUniqueWork(workName(id))
        val oldWorkerStopped = run {
            repeat(WORKER_EXIT_POLLS) {
                val busy = workManager.getWorkInfosForUniqueWork(workName(id)).await()
                    .any { !it.state.isFinished }
                if (!busy) return@run true
                delay(WORKER_EXIT_POLL_MS)
            }
            false
        }
        if (!oldWorkerStopped) {
            ApporaLog.w("QUEUE", "the old worker of $id did not stop in time; its work is replaced")
        }
        schedule(id, ExistingWorkPolicy.REPLACE)
    }

    /**
     * Queues every waiting download again under the current network rule.
     * WorkManager keeps the constraints a request was created with, so a
     * change of the mobile-data setting only reaches queued downloads when
     * their requests are replaced. Running downloads are not interrupted.
     */
    suspend fun refreshConstraints() = withContext(Dispatchers.IO) {
        downloadDao.getActiveAll()
            .filter { it.status == STATUS_QUEUED }
            .forEach { row -> replaceWorker(row.id) }
    }

    /** Queues a waiting download again under the current network rule. */
    suspend fun reschedule(id: String) = replaceWorker(id)

    /** Cancels a download and removes its partial files. A finished package is never touched. */
    suspend fun cancel(id: String) {
        ApporaLog.i("QUEUE", "cancel requested for $id — removing work and partial files")
        if (downloadDao.cancel(id, System.currentTimeMillis()) == 0) return
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        discardStaging(id)
    }

    /**
     * Removes a failed or cancelled entry from the list together with any
     * partial file it still has. Active entries must be cancelled first;
     * a finished package stays in the download folder and in the Library.
     */
    suspend fun remove(id: String) {
        val item = downloadDao.getById(id) ?: return
        val active = item.status == STATUS_QUEUED || item.status == STATUS_RUNNING || item.status == STATUS_PAUSED
        if (active || item.status == STATUS_COMPLETED) return
        discardStaging(id)
        downloadDao.deleteById(id)
    }

    private suspend fun discardStaging(id: String) {
        val item = downloadDao.getById(id) ?: return
        DownloadProgressTracker(stagingFile(item)).discardStaging(keepOutput = false)
    }

    /**
     * Self-healing pass for rows orphaned by a process death: a crash or
     * system kill between the Room insert and the WorkManager run (or a
     * worker that died mid-run) leaves rows QUEUED/RUNNING with no live work,
     * which used to sit at 0% forever. Every such row is re-scheduled. PAUSED
     * rows are deliberately excluded — a pause is a user decision and must
     * never auto-resume. Staging files that belong to no active row are
     * removed. Called at app start.
     */
    suspend fun reconcileOrphans() = withContext(Dispatchers.IO) {
        val workManager = WorkManager.getInstance(context)
        val rows = downloadDao.getActiveAll()
        var revived = 0
        for (row in rows) {
            val state = workManager.getWorkInfosForUniqueWork(workName(row.id)).await()
                .firstOrNull()?.state
            val alive = state == WorkInfo.State.ENQUEUED ||
                state == WorkInfo.State.RUNNING ||
                state == WorkInfo.State.BLOCKED
            when {
                !alive && row.status != STATUS_PAUSED -> {
                    downloadDao.requeue(row.id, listOf(STATUS_QUEUED, STATUS_RUNNING))
                    schedule(row.id)
                    revived++
                    ApporaLog.i(
                        "QUEUE",
                        "revived orphaned download ${row.appName} id=${row.id} (was ${row.status}, work=$state)"
                    )
                }
                // The work is waiting to start, so the row is not running yet.
                state == WorkInfo.State.ENQUEUED && row.status == STATUS_RUNNING -> {
                    downloadDao.requeue(row.id, listOf(STATUS_RUNNING))
                }
            }
        }
        sweepStaging(rows)
        if (revived > 0) {
            ApporaLog.i("QUEUE", "reconcile revived $revived orphaned download(s)")
        }
    }

    /**
     * Deletes every staging file that no queued, running or paused row uses
     * anymore. Nothing in the staging folder is permanent: a finished package
     * is copied out and its staging file removed, so anything else there
     * (partials of cancelled or failed rows, files named by an earlier app
     * version) is a leftover.
     */
    private fun sweepStaging(activeRows: List<DownloadEntity>) {
        val inUse = activeRows.flatMap { row ->
            val output = stagingFile(row).path
            listOf(
                output,
                "$output${DownloadProgressTracker.TMP_SUFFIX}",
                "$output${DownloadProgressTracker.PARTS_SUFFIX}"
            )
        }.toSet()
        val cutoff = System.currentTimeMillis() - STAGING_SWEEP_MIN_AGE_MS
        stagingDirectory().listFiles()?.forEach { file ->
            // A file a worker is writing to right now is always young; the row
            // of a new download may not have been visible to the query above.
            if (file.path in inUse || file.lastModified() > cutoff) return@forEach
            val deleted = file.deleteRecursively()
            ApporaLog.i("QUEUE", "removed leftover staging file ${file.name} ($deleted)")
        }
        // Earlier versions staged their downloads in files/downloads; no
        // worker uses those partial files anymore.
        File(context.filesDir, "downloads").listFiles()?.forEach { file ->
            val leftover = file.name.endsWith(DownloadProgressTracker.TMP_SUFFIX) ||
                file.name.endsWith(DownloadProgressTracker.PARTS_SUFFIX)
            if (leftover) file.deleteRecursively()
        }
    }

    suspend fun clearFinished() = downloadDao.clearFinished()

    suspend fun byId(id: String): DownloadEntity? = downloadDao.getById(id)

    suspend fun accountExists(accountId: String): Boolean = accountDao.getById(accountId) != null

    private fun workName(id: String) = "download-$id"

    companion object {
        const val TAG_DOWNLOAD = "appora-download"
        const val STATUS_QUEUED = "QUEUED"
        const val STATUS_RUNNING = "RUNNING"
        const val STATUS_PAUSED = "PAUSED"
        const val STATUS_COMPLETED = "COMPLETED"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_CANCELLED = "CANCELLED"

        /** Younger staging files are never swept (see [sweepStaging]). */
        private const val STAGING_SWEEP_MIN_AGE_MS = 10 * 60 * 1000L

        /** How long [replaceWorker] waits for the old worker to stop at most. */
        private const val WORKER_EXIT_POLLS = 30
        private const val WORKER_EXIT_POLL_MS = 100L
    }
}
