package com.appora.app.data.work

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.items
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.appora.app.data.db.AppEntity
import com.appora.app.data.db.OperationDao
import com.appora.app.data.db.OperationEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.repo.SettingsRepository
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Durable queue of license acquisitions.
 *
 * Every request is a row in the `operations` table (type ACQUIRE) before any
 * work is scheduled, so nothing is lost when the user leaves the screen or
 * the process dies. [AcquireWorker] drains the rows one at a time; it keeps
 * running in the background and is scheduled again at app start for whatever
 * is still waiting.
 */
class AcquireQueue(
    private val context: Context,
    private val operationDao: OperationDao,
    private val settingsRepository: SettingsRepository
) {

    /** Serializes the look-then-insert of [enqueue] and [enqueueAll]. */
    private val writeMutex = Mutex()

    /** Number of acquisitions waiting or running, for the queue counters in the interface. */
    val activeCount: Flow<Int> = operationDao.observeActiveAcquireCount()

    fun observeActiveAcquireCount(): Flow<Int> = operationDao.observeActiveAcquireCount()

    fun observeLatestAcquire(accountId: String, trackId: Long): Flow<OperationEntity?> =
        operationDao.observeLatestAcquire(accountId, trackId)

    /**
     * Queues one app for one account. An app that is already waiting or
     * running for that account is not queued twice; the existing row is
     * returned instead.
     */
    suspend fun enqueue(
        accountId: String,
        app: AppEntity,
        platform: String?,
        batchId: String = UUID.randomUUID().toString()
    ): String {
        val id = writeMutex.withLock {
            operationDao.findActiveAcquire(accountId, app.trackId)?.let { return@withLock it.id }
            val row = newRow(accountId, app, platform, batchId)
            operationDao.upsert(row)
            row.id
        }
        scheduleIfPending()
        return id
    }

    /** Queues many app/account pairs of one batch, in the order given. */
    suspend fun enqueueAll(items: List<Triple<String, AppEntity, String?>>, batchId: String) {
        if (items.isEmpty()) return
        writeMutex.withLock {
            val queued = mutableSetOf<Pair<String, Long>>()
            items.forEach { (accountId, app, platform) ->
                if (!queued.add(accountId to app.trackId)) return@forEach
                if (operationDao.findActiveAcquire(accountId, app.trackId) != null) return@forEach
                operationDao.upsert(newRow(accountId, app, platform, batchId))
            }
        }
        scheduleIfPending()
    }

    /**
     * Hands whatever is waiting to WorkManager, as one unique chain of work
     * ("acquire-drain"). Nothing is scheduled while the queue is paused or
     * nothing is waiting. APPEND_OR_REPLACE keeps the work strictly sequential
     * and replaces a chain that failed or was cancelled before.
     */
    suspend fun scheduleIfPending() = withContext(Dispatchers.IO) {
        if (settingsRepository.current().acquirePaused) return@withContext
        val workManager = WorkManager.getInstance(context)
        if (!workerAlive(workManager)) {
            // No worker can be running, so a row still marked RUNNING was
            // interrupted by a stop or a process death. It goes back in line.
            operationDao.requeueInterruptedAcquires(System.currentTimeMillis())
        }
        if (operationDao.countPendingAcquires() == 0) return@withContext
        awaitWorkerExit(workManager)
        val request = OneTimeWorkRequestBuilder<AcquireWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG_ACQUIRE)
            .build()
        runCatching {
            workManager.enqueueUniqueWork(UNIQUE_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }.onFailure {
            ApporaLog.e(TAG_ACQUIRE, "could not schedule the acquisition queue", it)
        }
    }

    /** Stops the queue where it is; the rows stay waiting. */
    suspend fun pause() = withContext(Dispatchers.IO) {
        settingsRepository.setAcquirePaused(true)
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK) }
    }

    /** Continues a paused queue. */
    suspend fun resume() = withContext(Dispatchers.IO) {
        settingsRepository.setAcquirePaused(false)
        scheduleIfPending()
    }

    /** Skips every waiting and running acquisition and stops the worker. */
    suspend fun cancelAll() = withContext(Dispatchers.IO) {
        operationDao.updateActiveAcquires(STATUS_SKIPPED, MESSAGE_CANCELLED, System.currentTimeMillis())
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK) }
    }

    /** Skips the waiting and running rows of one batch. Other batches keep running. */
    suspend fun cancel(batchId: String) = withContext(Dispatchers.IO) {
        operationDao.updatePending(batchId, STATUS_SKIPPED, MESSAGE_CANCELLED, System.currentTimeMillis())
        if (operationDao.countPendingAcquires() == 0) {
            runCatching { WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK) }
        }
    }

    private fun newRow(accountId: String, app: AppEntity, platform: String?, batchId: String): OperationEntity {
        val now = System.currentTimeMillis()
        return OperationEntity(
            id = UUID.randomUUID().toString(),
            batchId = batchId,
            accountId = accountId,
            trackId = app.trackId,
            appName = app.name,
            bundleId = app.bundleId,
            type = TYPE_ACQUIRE,
            status = STATUS_PENDING,
            message = MESSAGE_QUEUED,
            createdAt = now,
            updatedAt = now,
            versionLabel = null,
            platform = platform,
            attempt = 0
        )
    }

    /** True while the unique chain has work that is waiting or running. */
    private suspend fun workerAlive(workManager: WorkManager): Boolean =
        workManager.getWorkInfosForUniqueWorkFlow(UNIQUE_WORK).first().any { info ->
            info.state == WorkInfo.State.ENQUEUED ||
                info.state == WorkInfo.State.RUNNING ||
                info.state == WorkInfo.State.BLOCKED
        }

    /**
     * Waits briefly for a worker that is being cancelled. WorkManager treats
     * cancelling work as still existing; a request appended in that moment
     * could hang behind it.
     */
    private suspend fun awaitWorkerExit(workManager: WorkManager) {
        repeat(WORKER_EXIT_POLLS) {
            val stopping = workManager.getWorkInfosForUniqueWorkFlow(UNIQUE_WORK).first().any { info ->
                // WorkManager 2.9 has no public state for "cancelling"; the
                // name is compared so this compiles on every 2.x version.
                info.state.name == "CANCELLING"
            }
            if (!stopping) return
            kotlinx.coroutines.delay(WORKER_EXIT_POLL_MS)
        }
    }

    companion object {
        const val UNIQUE_WORK = "acquire-drain"
        const val TAG_ACQUIRE = "appora-acquire"

        const val TYPE_ACQUIRE = "ACQUIRE"
        const val STATUS_PENDING = "PENDING"
        const val STATUS_RUNNING = "RUNNING"
        const val STATUS_SUCCESS = "SUCCESS"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_SKIPPED = "SKIPPED"

        const val MESSAGE_QUEUED = "Queued"
        const val MESSAGE_CANCELLED = "Cancelled"

        private const val WORKER_EXIT_POLLS = 30
        private const val WORKER_EXIT_POLL_MS = 100L
    }
}
