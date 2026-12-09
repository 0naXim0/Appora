package com.appora.app.data.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.Build
import android.os.StatFs
import android.os.SystemClock
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Description
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.room.Room
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.appora.app.ApporaApp
import com.appora.app.MainActivity
import com.appora.app.R
import com.appora.app.data.db.DownloadDao
import com.appora.app.data.db.DownloadEntity
import com.appora.app.data.db.PurchaseEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.engine.DownloadProgressTracker
import com.appora.app.data.engine.EngineDownloadResult
import com.appora.app.data.ipa.FileRandomAccessReader
import com.appora.app.data.plist.IpaInspector
import com.appora.app.data.plist.IpaMetadata
import com.appora.app.data.plist.string
import com.appora.app.data.repo.DownloadRepository
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.domain.Platforms
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Executes one IPA download through the bundled engine. The row in Room is the
 * durable source of truth, so the queue survives process death and app restarts.
 *
 * The package is downloaded to a private staging file first. Only after it was
 * checked it is copied into the user's download folder and registered in the
 * Library, and the staging file is removed. [DownloadEntity.phase] tells which
 * of these finishing steps is running.
 */
class DownloadWorker(
    context: Context,
    parameters: WorkerParameters
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_DOWNLOAD_ID) ?: run {
            ApporaLog.e("WORKER", "started without a download id — nothing to do")
            return Result.failure()
        }
        ApporaLog.i("WORKER", "worker started for $id (attempt ${runAttemptCount + 1})")
        return try {
            run(id)
        } catch (cancellation: CancellationException) {
            ApporaLog.w("WORKER", "worker $id stopped")
            settleAfterStop(id)
            throw cancellation
        } catch (error: Throwable) {
            // Absolute safety net: whatever goes wrong, the row must end in a
            // FAILED state with the reason visible to the user and in the log,
            // never silently stuck in QUEUED.
            ApporaLog.e("WORKER", "worker $id crashed unexpectedly", error)
            settleFailure(id, "${error.javaClass.simpleName}: ${error.message ?: "unexpected error"}")
            Result.failure()
        }
    }

    private suspend fun run(id: String): Result {
        val container = (applicationContext as ApporaApp).container
        val downloadDao = container.database.downloadDao()
        val repository = container.downloadRepository
        val item = downloadDao.getById(id) ?: run {
            ApporaLog.e("WORKER", "row $id not found in database")
            return Result.failure()
        }
        if (isStopped) {
            settleAfterStop(id)
            return Result.success()
        }

        val account = container.database.accountDao().getById(item.accountId)
            ?: return fail(item, "The account for this download was removed.")
        val passphrase = container.accountRepository.passphrase(account.id)
            ?: return fail(item, "The account key is missing. Sign in again.")
        val settings = container.settingsRepository.current()
        if (isMetered() && !settings.mobileData) {
            // The user turned mobile data off after this download was queued.
            // It keeps its place in the queue and continues on Wi-Fi.
            withContext(NonCancellable) {
                downloadDao.requeue(id, listOf(DownloadRepository.STATUS_RUNNING))
                repository.reschedule(id)
            }
            return Result.success()
        }

        val file = repository.stagingFile(item)
        val target = container.downloadStorage.target(settings)
        val tracker = DownloadProgressTracker(file)
        val prepared = prepareStaging(downloadDao, item, file, tracker)
        val estimate = prepared?.sizeBytes
            ?: item.totalBytes.takeIf { it > 0 }
            ?: container.database.appDao().getById(item.trackId)?.fileSizeBytes?.takeIf { it > 0 }
            ?: DEFAULT_SIZE_ESTIMATE_BYTES
        if (lacksSpace(estimate, tracker.snapshot().downloaded, target)) {
            return fail(item, "Not enough storage space for this download.")
        }

        // The row is claimed only when a download slot is free, so a download
        // that is waiting behind others still shows as queued.
        return container.withDownloadSlot(settings.simultaneousDownloads) {
            if (downloadDao.start(id, System.currentTimeMillis()) == 0) {
                ApporaLog.i("WORKER", "row $id is no longer queued — nothing to do")
                return@withDownloadSlot Result.success()
            }
            ApporaLog.i(
                "WORKER",
                "download ${item.appName} id=$id version=${item.versionLabel ?: "latest"} → ${file.name}"
            )
            val foreground = runCatching { setForeground(foregroundInfo(item, tracker.snapshot().let { it.downloaded to it.total })) }
            if (foreground.isFailure) {
                // Not fatal: the download continues without foreground priority,
                // but on Android 14+ this would previously cap it at ~10 minutes.
                ApporaLog.w(
                    "WORKER",
                    "setForeground failed for $id: ${foreground.exceptionOrNull()?.javaClass?.simpleName} " +
                        "· ${foreground.exceptionOrNull()?.message} — continuing without foreground"
                )
            }

            try {
                val metadata = if (prepared != null) prepared else {
                    transfer(id, item, account.id, passphrase, file, tracker, target)
                }
                finish(id, item, account.id, file, metadata)
            } catch (error: ApporaException) {
                handleFailure(id, item, error)
            } catch (error: IllegalArgumentException) {
                handleFailure(
                    id,
                    item,
                    ApporaException(ErrorKind.CORRUPT, "The downloaded file is not a valid IPA: ${error.message}")
                )
            } catch (error: Exception) {
                // A stop can surface as an ordinary error when the engine
                // process is destroyed; handleFailure tells both apart.
                handleFailure(id, item, ApporaException(ErrorKind.UNKNOWN, error.message ?: "Download failed"))
            }
        }
    }

    /**
     * Looks at staging files an earlier run left behind. The engine continues
     * a partial download by itself, so a partial file is kept. A file that
     * already holds every byte cannot be continued by the engine: when the
     * engine had already finished it (the app stopped before the package was
     * saved) its metadata is returned and the download is skipped; otherwise
     * it is removed so that the download starts over.
     */
    private suspend fun prepareStaging(
        downloadDao: DownloadDao,
        item: DownloadEntity,
        file: File,
        tracker: DownloadProgressTracker
    ): IpaMetadata? {
        if (file.length() > 0L) {
            val existing = runCatching {
                IpaInspector().inspect(FileRandomAccessReader(file))
            }.getOrNull()
            if (existing != null) {
                ApporaLog.i("WORKER", "using the package an earlier run already downloaded: ${file.name}")
                return existing
            }
            tracker.discardStaging(keepOutput = false)
            return null
        }
        val staged = tracker.snapshot().downloaded
        if (item.totalBytes > 0 && staged >= item.totalBytes) {
            ApporaLog.w("WORKER", "discarding a staging file that holds every byte but was never finished")
            tracker.discardStaging(keepOutput = false)
            downloadDao.updateProgress(item.id, 0L, item.totalBytes)
        }
        return null
    }

    /**
     * Downloads the package and reads its metadata. Progress is written to
     * the row as it arrives, so the Downloads screen always shows the bytes
     * received so far; the notification follows once a second.
     */
    private suspend fun transfer(
        id: String,
        item: DownloadEntity,
        accountId: String,
        passphrase: String,
        file: File,
        tracker: DownloadProgressTracker,
        target: DownloadTarget
    ): IpaMetadata {
        val container = (applicationContext as ApporaApp).container
        val downloadDao = container.database.downloadDao()
        var knownTotal = item.totalBytes
        coroutineScope {
            val updates = Channel<Pair<Long, Long>>(Channel.CONFLATED)
            val notifier = launch {
                var lastShownAt = 0L
                for ((downloaded, total) in updates) {
                    // The progress callback of the engine is not a coroutine,
                    // so the row is written from here.
                    downloadDao.updateProgress(id, downloaded, total)
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastShownAt < NOTIFICATION_INTERVAL_MS) continue
                    lastShownAt = now
                    runCatching { setForeground(foregroundInfo(item, downloaded to total)) }
                }
            }
            try {
                val purchaseDao = container.database.purchaseDao()
                // One engine run per account at a time: a batch download must
                // not race a second package through the same Apple session.
                val licensed = container.engineLock(accountId).withLock {
                    // A download licenses the app on its own: the engine's
                    // --purchase performs Apple's license step and the transfer
                    // in one command — the App Store app does exactly this for
                    // "Get" buttons. Downloading with no license at all is not
                    // possible; Apple only serves packages to accounts that
                    // own them. So the license step runs whenever this account
                    // does not hold the app yet, and again (a retry heals a
                    // local history that ran ahead of Apple) whenever Apple
                    // answers that the account does not own it after all.
                    val owned = purchaseDao.get(accountId, item.trackId) != null
                    suspend fun run(purchase: Boolean): EngineDownloadResult =
                        container.engine.download(
                            stateDir = container.accountRepository.stateDir(accountId),
                            passphrase = passphrase,
                            appId = item.trackId,
                            output = file,
                            versionId = item.versionId,
                            platform = item.platform,
                            purchase = purchase
                        ) { downloaded, total ->
                            updates.trySend(downloaded to total)
                            if (total > 0 && total != knownTotal) {
                                // The real size is known now; the estimate made before
                                // may have been too small for the saved copy.
                                knownTotal = total
                                if (lacksSpace(total, downloaded, target)) {
                                    throw ApporaException(ErrorKind.STORAGE, NOT_ENOUGH_SPACE)
                                }
                            }
                        }
                    try {
                        run(purchase = !owned)
                    } catch (license: ApporaException) {
                        if (license.kind != ErrorKind.LICENSE_REQUIRED) throw license
                        ApporaLog.w(
                            "WORKER",
                            "Apple wants a license for ${item.appName} the account was thought to own — " +
                                "acquiring it with the download"
                        )
                        run(purchase = true)
                    }
                }
                if (licensed.purchased) {
                    // The download acquired the license; mirror it locally
                    // exactly like the manual Acquire does, so the owned
                    // state flips everywhere without waiting for a history
                    // sync.
                    val app = container.database.appDao().getById(item.trackId)
                    purchaseDao.upsertAll(
                        listOf(
                            PurchaseEntity(
                                accountId = accountId,
                                trackId = item.trackId,
                                bundleId = app?.bundleId ?: item.bundleId,
                                name = app?.name ?: item.appName,
                                purchaseDate = "",
                                kind = "iOS App",
                                platform = item.platform.ifBlank { "iphone" },
                                artworkUrl = app?.artworkUrlLarge?.ifBlank { app.artworkUrl }.orEmpty(),
                                syncedAt = System.currentTimeMillis(),
                                platforms = if (item.platform.isBlank()) emptyList() else listOf(item.platform)
                            )
                        )
                    )
                    runCatching {
                        container.activityRepository.log(
                            accountId = accountId,
                            type = "acquire",
                            title = "License acquired (with download)",
                            detail = "App Store ID ${item.trackId}"
                        )
                    }
                }
            } finally {
                updates.close()
                notifier.join()
            }
        }

        val bytes = file.length()
        downloadDao.updateProgress(id, bytes, bytes)
        downloadDao.updatePhase(id, PHASE_VERIFY)
        runCatching { setForeground(foregroundInfo(item, bytes to bytes, phase = PHASE_VERIFY)) }
        val metadata = runCatching {
            IpaInspector().inspect(FileRandomAccessReader(file))
        }.getOrElse { error ->
            val macPackage = item.platform == Platforms.MAC
            if (!macPackage) throw error
            // A Mac download is not an IPA: depending on the app, Apple hands
            // out an app bundle, an installer package or a disk image. The
            // engine has already checked the transfer against Apple's
            // checksums, so the package is kept with what the store knows
            // about the app instead of being reported as a broken IPA.
            ApporaLog.w(
                "WORKER",
                "the Mac package of ${item.trackId} is not an app bundle; " +
                    "it is kept with the store information (${error.message})"
            )
            macPackageMetadata(item, file)
        }
        return metadata
    }

    /** Description of a Mac package whose contents Appora cannot read, built from the store entry. */
    private fun macPackageMetadata(item: DownloadEntity, file: File): IpaMetadata = IpaMetadata(
        bundleId = item.bundleId,
        displayName = item.appName,
        name = item.appName,
        version = item.versionLabel.orEmpty(),
        build = "",
        minOs = "",
        platform = Platforms.MAC,
        supportedPlatforms = listOf(Platforms.MAC),
        architectures = emptyList(),
        deviceFamilies = emptyList(),
        executable = "",
        sdk = "",
        entitlements = emptyMap(),
        provisioning = null,
        sizeBytes = file.length(),
        sha256 = fileSha256(file)
    )

    private fun fileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Saves a checked package to the download folder and registers it in the Library. */
    private suspend fun finish(
        id: String,
        item: DownloadEntity,
        accountId: String,
        staging: File,
        metadata: IpaMetadata
    ): Result {
        val container = (applicationContext as ApporaApp).container
        val downloadDao = container.database.downloadDao()
        val storage = container.downloadStorage
        val settings = container.settingsRepository.current()
        val target = storage.target(settings)
        if (lacksSpace(metadata.sizeBytes, metadata.sizeBytes, target)) {
            // The package itself is kept: a retry after making room saves it
            // without downloading it again.
            throw ApporaException(ErrorKind.STORAGE, NOT_ENOUGH_SPACE)
        }

        downloadDao.updatePhase(id, PHASE_SAVE)
        runCatching { setForeground(foregroundInfo(item, metadata.sizeBytes to metadata.sizeBytes, phase = PHASE_SAVE)) }
        // The row keeps the real size also when the engine never announced it
        // (a package an earlier run had already downloaded).
        downloadDao.updateProgress(id, metadata.sizeBytes, metadata.sizeBytes)
        val saved = storage.write(target, fileName(item), staging) { isStopped }
        // A user-picked folder that could not be resolved (its grant is gone,
        // the tree vanished) also lands in the default folder — resolved
        // quietly by DownloadStorage.target — and the user must hear about
        // that just as clearly.
        val folderFallback = saved.fellBackToDefault ||
            (settings.downloadFolderUri.isNotBlank() && target is DownloadTarget.PublicDownloads)

        // The package is saved. The remaining bookkeeping must run completely,
        // even when the worker is stopped or cancelled in this moment.
        return withContext(NonCancellable) {
            downloadDao.updatePhase(id, PHASE_LIBRARY)
            val completedAt = System.currentTimeMillis()
            if (downloadDao.complete(id, saved.location, completedAt) == 0) {
                // The user cancelled while the package was being saved; the
                // copy belongs to no download anymore.
                storage.delete(saved.location)
                staging.delete()
                return@withContext Result.success()
            }
            runCatching {
                container.libraryRepository.registerDownload(saved.location, saved.displayName, metadata, completedAt, item.artworkUrl)
            }.onFailure { ApporaLog.e("WORKER", "registering ${saved.displayName} in the Library failed", it) }
            staging.delete()
            ApporaLog.i(
                "WORKER",
                "completed ${item.appName} → ${saved.location} (${metadata.sizeBytes}B)"
            )
            runCatching {
                container.activityRepository.log(
                    accountId = accountId,
                    type = "download",
                    title = "Downloaded ${item.appName}",
                    detail = buildString {
                        item.versionLabel?.let { append("Version $it") }
                        if (folderFallback) {
                            if (isNotEmpty()) append(" · ")
                            append("Saved to Download/Appora — the selected folder was not available")
                        }
                    }
                )
            }
            runCatching { showDoneNotification(item, metadata.sizeBytes, folderFallback) }
            Result.success()
        }
    }

    /**
     * Ends a failed download. A network problem keeps the partial file and
     * lets WorkManager try again; the engine then continues from the bytes it
     * already has. Every other failure removes the partial file, except when
     * the package could not be saved for lack of space (see [finish]). The
     * bookkeeping must still run when the worker was stopped while the engine
     * failed, hence the context that cannot be cancelled.
     */
    private suspend fun handleFailure(id: String, item: DownloadEntity, error: ApporaException): Result {
        return withContext(NonCancellable) {
            val container = (applicationContext as ApporaApp).container
            val dao = container.database.downloadDao()
            val row = dao.getById(id) ?: return@withContext Result.failure()
            val running = row.status == DownloadRepository.STATUS_RUNNING
            when {
                !running -> {
                    // The user paused or cancelled while this worker was still
                    // running; that decision stands.
                    ApporaLog.i("WORKER", "row $id is ${row.status} — failure of the old worker ignored")
                    Result.success()
                }
                isStopped -> {
                    // Not a failure: the network dropped or the job was
                    // stopped, and the row is run again later.
                    dao.requeue(id, listOf(DownloadRepository.STATUS_RUNNING))
                    Result.success()
                }
                else -> {
                    val retryLater = error.kind == ErrorKind.NETWORK && runAttemptCount < MAX_ATTEMPTS
                    val message = if (error.kind == ErrorKind.LICENSE_REQUIRED) {
                        "${error.message} — this app needs a purchase Appora cannot complete " +
                            "for you (a paid app the account does not own yet). Buy it on an " +
                            "Apple device first, then download here."
                    } else {
                        error.message
                    }
                    ApporaLog.e("WORKER", "download ${item.appName} failed (${error.kind}): ${error.message}", error)
                    if (retryLater) {
                        dao.requeue(id, listOf(DownloadRepository.STATUS_RUNNING))
                    } else {
                        if (error.kind != ErrorKind.STORAGE) {
                            val staging = container.downloadRepository.stagingFile(row)
                            DownloadProgressTracker(staging).discardStaging(keepOutput = false)
                        }
                        dao.fail(id, message, System.currentTimeMillis())
                    }
                    if (retryLater) Result.retry() else Result.failure()
                }
            }
        }
    }

    /** Early failure before the download started (no account, no key, no space). */
    private suspend fun fail(item: DownloadEntity, message: String): Result = withContext(NonCancellable) {
        ApporaLog.w("WORKER", "download ${item.appName} failed early: $message")
        val dao = (applicationContext as ApporaApp).container.database.downloadDao()
        dao.fail(item.id, message, System.currentTimeMillis())
        Result.failure()
    }

    /**
     * Bookkeeping after WorkManager stopped this worker. A row the user
     * paused or cancelled already has its state. Any other running row goes
     * back to QUEUED: WorkManager runs it again when the network is back and
     * the engine continues from the partial file.
     */
    private suspend fun settleAfterStop(id: String) = withContext(NonCancellable) {
        val dao = (applicationContext as ApporaApp).container.database.downloadDao()
        if (dao.requeue(id, listOf(DownloadRepository.STATUS_RUNNING)) > 0) {
            ApporaLog.i("WORKER", "row $id is queued again after the worker was stopped")
        }
    }

    private suspend fun settleFailure(id: String, message: String) = withContext(NonCancellable) {
        val container = (applicationContext as ApporaApp).container
        val dao = container.database.downloadDao()
        val row = dao.getById(id) ?: return@withContext
        val staging = container.downloadRepository.stagingFile(row)
        DownloadProgressTracker(staging).discardStaging(keepOutput = false)
        dao.fail(id, message, System.currentTimeMillis())
    }

    /**
     * True when the package cannot be stored. It exists twice while it is
     * saved (staging file and copy in the download folder); the copy only
     * takes internal space when the download folder is on the internal
     * storage. [alreadyStaged] bytes are already on disk and are part of the
     * free-space calculation of the system.
     */
    private fun lacksSpace(packageBytes: Long, alreadyStaged: Long, target: DownloadTarget): Boolean {
        val storage = (applicationContext as ApporaApp).container.downloadStorage
        val remaining = (packageBytes - alreadyStaged).coerceAtLeast(0L)
        val copyOnInternal = storage.isOnInternalStorage(target)
        val internalNeeded = remaining + (if (copyOnInternal) packageBytes else 0L) + STORAGE_HEADROOM_BYTES
        if (availableBytes(applicationContext.filesDir) < internalNeeded) return true
        val freeAtTarget = storage.freeBytes(target) ?: return false
        return freeAtTarget < packageBytes + STORAGE_HEADROOM_BYTES
    }

    private fun foregroundInfo(
        item: DownloadEntity,
        progress: Pair<Long, Long>,
        phase: String? = null
    ): ForegroundInfo {
        ensureChannel()
        val notification = buildNotification(item, progress.first, progress.second, phase)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId(item), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId(item), notification)
        }
    }

    private fun buildNotification(
        item: DownloadEntity,
        downloaded: Long,
        total: Long,
        phase: String?
    ): Notification {
        val context = applicationContext
        val open = PendingIntent.getActivity(
            context,
            item.trackId.toInt(),
            Intent(context, MainActivity::class.java).putExtra(EXTRA_DOWNLOAD_ID, item.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // Unique request code per (download, action): with a fixed code,
        // FLAG_UPDATE_CURRENT collapsed every concurrent download's Pause and
        // Cancel intents into one, so all notifications controlled whichever
        // download registered its PendingIntent last.
        val pause = actionPendingIntent(item.id, ACTION_PAUSE, item.id.hashCode() * 31 + 1)
        val cancel = actionPendingIntent(item.id, ACTION_CANCEL, item.id.hashCode() * 31 + 2)

        val title = when (phase) {
            PHASE_SAVE -> context.getString(R.string.notif_saving, item.appName)
            PHASE_VERIFY, PHASE_LIBRARY -> context.getString(R.string.notif_verifying, item.appName)
            else -> context.getString(R.string.notif_downloading, item.appName)
        }
        val finishing = phase != null
        val text = when {
            finishing -> context.getString(R.string.downloads_finishing_status)
            total > 0 -> context.getString(
                R.string.notif_download_progress,
                humanBytes(downloaded),
                humanBytes(total)
            )
            else -> context.getString(R.string.downloads_progress_unknown, humanBytes(downloaded))
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)

        if (finishing) {
            builder.setProgress(0, 0, true)
        } else if (total > 0) {
            builder.setProgress(100, (downloaded * 100 / total).toInt().coerceIn(0, 100), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        builder.addAction(0, context.getString(R.string.downloads_pause), pause)
        builder.addAction(0, context.getString(R.string.action_cancel), cancel)
        return builder.build()
    }

    /**
     * Shows the completion as an ordinary notification. It cannot be the
     * foreground notification, because WorkManager removes that one the
     * moment the worker finishes.
     */
    private fun showDoneNotification(item: DownloadEntity, bytes: Long, folderFallback: Boolean = false) {
        val context = applicationContext
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(
            context,
            item.trackId.toInt(),
            Intent(context, MainActivity::class.java).putExtra(EXTRA_DOWNLOAD_ID, item.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(context.getString(R.string.notif_download_done, item.appName))
            .setContentText(
                if (folderFallback) {
                    context.getString(R.string.notif_download_folder_fallback)
                } else {
                    context.getString(R.string.notif_download_progress, humanBytes(bytes), humanBytes(bytes))
                }
            )
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(if (folderFallback) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching { manager.notify(doneNotificationId(item), notification) }
    }

    private fun actionPendingIntent(downloadId: String, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(applicationContext, DownloadActionReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_DOWNLOAD_ID, downloadId)
        }
        return PendingIntent.getBroadcast(
            applicationContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ensureChannel() {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_DOWNLOADS,
                    applicationContext.getString(R.string.notif_channel_downloads),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = applicationContext.getString(R.string.notif_channel_downloads_desc)
                    setShowBadge(false)
                }
            )
        }
    }

    /**
     * A stable, unique notification id per download row: two simultaneous
     * downloads each get their own live progress notification instead of
     * overwriting each other on one fixed id.
     */
    private fun notificationId(item: DownloadEntity): Int =
        (item.id.hashCode() and Int.MAX_VALUE) % 1_000_000 + 100

    private fun doneNotificationId(item: DownloadEntity): Int = notificationId(item) + 1_000_000

    private fun isMetered(): Boolean {
        val manager = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        return manager.isActiveNetworkMetered
    }

    private fun availableBytes(directory: File): Long = runCatching {
        StatFs(directory.path).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    companion object {
        const val KEY_DOWNLOAD_ID = "download_id"
        const val EXTRA_DOWNLOAD_ID = "extra_download_id"
        const val ACTION_PAUSE = "com.appora.app.action.PAUSE"
        const val ACTION_CANCEL = "com.appora.app.action.CANCEL"
        const val ACTION_RESUME = "com.appora.app.action.RESUME"

        /** Finishing steps, stored in `DownloadEntity.phase`. */
        const val PHASE_VERIFY = "verify"
        const val PHASE_SAVE = "save"
        const val PHASE_LIBRARY = "library"

        /** Name of the staging and saved file: `<App>_<version>_<track id>.ipa`. */
        internal fun fileName(item: DownloadEntity): String {
            val forbidden = Regex("[\\\\/:*?\"<>|]")
            val safeName = item.appName.replace(forbidden, "_").trim().ifEmpty { "App" }
            val version = (item.versionLabel ?: "latest").replace(forbidden, "_")
            return "${safeName}_${version}_${item.trackId}.ipa"
        }

        /**
         * Name of the staging file: the saved name with the row id in it, so
         * two rows of the same app and version (another account, another
         * version choice) never write into one file.
         */
        internal fun stagingName(item: DownloadEntity): String =
            fileName(item).removeSuffix(".ipa") + "-" + item.id + ".ipa"

        private const val CHANNEL_DOWNLOADS = "downloads"
        // Transient Apple-side failures (a Store AMD proof that would not
        // generate, a connection that blipped) deserve more than three
        // spaced tries: every retry keeps the already-downloaded staging
        // bytes and resumes instead of starting over.
        private const val MAX_ATTEMPTS = 5
        private const val NOTIFICATION_INTERVAL_MS = 1_000L

        /** Used for the size check until the engine reports the real size. */
        private const val DEFAULT_SIZE_ESTIMATE_BYTES = 300L * 1024 * 1024
        private const val STORAGE_HEADROOM_BYTES = 100L * 1024 * 1024
        private const val NOT_ENOUGH_SPACE = "Not enough storage space for this package."

        private fun humanBytes(bytes: Long): String {
            val value = bytes.toDouble()
            return when {
                bytes >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", value / (1L shl 30))
                bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", value / (1L shl 20))
                bytes >= 1L shl 10 -> String.format(Locale.US, "%.1f KB", value / (1L shl 10))
                else -> "$bytes B"
            }
        }
    }
}
