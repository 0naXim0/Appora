package com.appora.app.data.work

import android.content.Context
import android.os.SystemClock
import androidx.work.CoroutineWorker
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.appora.app.ApporaApp
import com.appora.app.data.db.OperationDao
import com.appora.app.data.db.OperationEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.repo.AppRepository
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.domain.Platforms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.withContext

/**
 * Drains the acquisition queue: one row at a time, strictly sequential, for
 * as long as there is something waiting and the queue is not paused.
 *
 * No row is ever lost: the engine call and the status writes run in a
 * non-cancellable block, so a stop of the worker (pause, cancel, system kill
 * of the work) still records the outcome of the item in flight. A row whose
 * status changed underneath (skipped by a cancel) is left alone.
 */
class AcquireWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {

    private sealed interface Outcome {
        data class Done(val message: String) : Outcome
        data object RateLimited : Outcome

        /**
         * A transient transport failure (a connection blip, an Apple anti-fraud
         * proof that would not generate just now): the same class of error a
         * download retries, so an acquisition must not die on it either.
         */
        data class Transient(val message: String) : Outcome
        data class Failed(val message: String) : Outcome

        /** The account itself was rejected; its other rows must not fail one by one. */
        data class AccountRejected(val message: String) : Outcome
    }

    override suspend fun doWork(): Result {
        val container = (applicationContext as ApporaApp).container
        val dao = container.database.operationDao()
        val startedAt = SystemClock.elapsedRealtime()

        // Only one worker of the queue runs at a time, so a row still marked
        // RUNNING when a worker starts belonged to a worker that was stopped.
        withContext(NonCancellable) {
            dao.requeueInterruptedAcquires(System.currentTimeMillis())
        }

        while (!isStopped) {
            if (container.settingsRepository.current().acquirePaused) break
            val waiting = dao.nextPendingAcquire() ?: break
            val now = System.currentTimeMillis()
            // The claim only succeeds while the row is still waiting, so an
            // item the user skipped in the meantime is not started.
            if (dao.claim(waiting.id, MESSAGE_ACQUIRING, now) == 0) continue
            val outcome = withContext(NonCancellable) { acquire(container.appRepository, waiting) }
            val retry = withContext(NonCancellable) { record(dao, waiting, outcome) }
            if (retry) return Result.retry()
            // WorkManager stops long workers on some devices; hand the rest of
            // the queue to a fresh worker well before that.
            if (SystemClock.elapsedRealtime() - startedAt >= MAX_RUNTIME_MS) break
        }
        if (!isStopped) {
            container.acquireQueue.scheduleIfPending()
        }
        return Result.success()
    }

    private suspend fun acquire(repository: AppRepository, row: OperationEntity): Outcome {
        val app = repository.cachedApp(row.trackId)
        val platform = row.platform ?: Platforms.forDownload(app?.platforms.orEmpty())
        return try {
            val result = repository.acquire(row.trackId, platform, row.accountId)
            if (result.success) {
                Outcome.Done(if (result.alreadyOwned) MESSAGE_ALREADY_OWNED else MESSAGE_ACQUIRED)
            } else {
                Outcome.Failed(result.message ?: "Apple did not complete the acquisition")
            }
        } catch (error: CancellationException) {
            // Raised by the engine itself (its own timeout); the worker's own
            // cancellation cannot reach this non-cancellable block.
            Outcome.Failed("The acquisition was interrupted")
        } catch (error: ApporaException) {
            // Only ids and the error kind go to the log, never account data.
            ApporaLog.w(TAG, "acquire failed for row=${row.id} kind=${error.kind}")
            when (error.kind) {
                ErrorKind.RATE_LIMIT -> Outcome.RateLimited
                ErrorKind.NETWORK -> Outcome.Transient(error.message)
                ErrorKind.AUTH, ErrorKind.ACCOUNT -> Outcome.AccountRejected(error.message)
                else -> Outcome.Failed(error.message)
            }
        } catch (error: Exception) {
            ApporaLog.w(TAG, "acquire failed for row=${row.id}: ${error::class.java.simpleName}")
            Outcome.Failed(error.message ?: "Apple did not complete the acquisition")
        }
    }

    /**
     * Writes the outcome of [row]. Returns true when the row is waiting again
     * and the worker should retry after a pause. Every write only changes a
     * row that is still running, so an item the user skipped while the engine
     * was working keeps its "Skipped" state.
     */
    private suspend fun record(dao: OperationDao, row: OperationEntity, outcome: Outcome): Boolean {
        val now = System.currentTimeMillis()
        when (outcome) {
            is Outcome.Done -> dao.finish(row.id, AcquireQueue.STATUS_SUCCESS, outcome.message, now)

            is Outcome.Failed ->
                dao.finish(row.id, AcquireQueue.STATUS_FAILED, outcome.message, now)

            is Outcome.AccountRejected -> {
                if (dao.finish(row.id, AcquireQueue.STATUS_FAILED, outcome.message, now) > 0) {
                    // The account cannot acquire anything right now: fail the
                    // rest of its queue with the same reason instead of one
                    // by one.
                    dao.failWaitingAcquires(row.accountId, outcome.message, now)
                }
            }

            Outcome.RateLimited -> {
                val attempts = (dao.getById(row.id)?.attempt ?: 0) + 1
                if (dao.incrementAttempt(row.id, now) > 0 && attempts < MAX_ATTEMPTS) {
                    dao.finish(row.id, AcquireQueue.STATUS_PENDING, MESSAGE_RATE_LIMITED, now)
                    return true
                }
                dao.finish(row.id, AcquireQueue.STATUS_FAILED, MESSAGE_RATE_LIMIT_FINAL, now)
            }

            is Outcome.Transient -> {
                // Same spaced-retry treatment as rate limiting: the row goes
                // back to pending and the worker returns Result.retry(), so
                // WorkManager's backoff — not a tight loop — spaces the tries.
                val attempts = (dao.getById(row.id)?.attempt ?: 0) + 1
                if (dao.incrementAttempt(row.id, now) > 0 && attempts < MAX_ATTEMPTS) {
                    dao.finish(row.id, AcquireQueue.STATUS_PENDING, outcome.message, now)
                    return true
                }
                dao.finish(row.id, AcquireQueue.STATUS_FAILED, outcome.message, now)
            }
        }
        return false
    }

    private companion object {
        const val TAG = "ACQUIRE"

        /** A worker hands the rest of the queue to a fresh worker after this time. */
        const val MAX_RUNTIME_MS = 8 * 60 * 1000L

        /** Tries per row before Apple's rate limiting gives up. */
        const val MAX_ATTEMPTS = 3

        const val MESSAGE_ACQUIRING = "Acquiring"
        const val MESSAGE_ACQUIRED = "Acquired"
        const val MESSAGE_ALREADY_OWNED = "Already owned"
        const val MESSAGE_RATE_LIMITED = "Rate limited by Apple — retrying"
        const val MESSAGE_RATE_LIMIT_FINAL = "Apple rate-limited this account; try again later"
    }
}
