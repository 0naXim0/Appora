package com.appora.app.data.db

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY isActive DESC, lastUsedAt DESC")
    fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE isActive = 1 LIMIT 1")
    fun observeActive(): Flow<AccountEntity?>

    @Query("SELECT * FROM accounts WHERE isActive = 1 LIMIT 1")
    suspend fun getActive(): AccountEntity?

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE email = :email LIMIT 1")
    suspend fun getByEmail(email: String): AccountEntity?

    @Query("SELECT * FROM accounts ORDER BY isActive DESC, lastUsedAt DESC")
    suspend fun getAll(): List<AccountEntity>

    @Upsert
    suspend fun upsert(account: AccountEntity)

    @Upsert
    suspend fun upsertAll(accounts: List<AccountEntity>)

    @Delete
    suspend fun delete(account: AccountEntity)

    @Query(
        "UPDATE accounts SET isActive = CASE WHEN id = :id THEN 1 ELSE 0 END, " +
            "lastUsedAt = CASE WHEN id = :id THEN :now ELSE lastUsedAt END " +
            "WHERE id = :id OR isActive = 1"
    )
    suspend fun setActive(id: String, now: Long)

    @Query("UPDATE accounts SET status = :status WHERE id = :id")
    suspend fun updateStatus(id: String, status: String)

    @Query("UPDATE accounts SET name = :name, storefront = :storefront, status = :status, lastUsedAt = :now WHERE id = :id")
    suspend fun updateProfile(id: String, name: String, storefront: String, status: String, now: Long)

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun count(): Int

    @Query("DELETE FROM accounts")
    suspend fun clear()
}

@Dao
interface AppDao {
    @Upsert
    suspend fun upsertAll(apps: List<AppEntity>)

    @Upsert
    suspend fun upsert(app: AppEntity)

    @Query("SELECT * FROM apps WHERE trackId = :trackId")
    suspend fun getById(trackId: Long): AppEntity?

    @Query("SELECT * FROM apps WHERE trackId = :trackId")
    fun observeById(trackId: Long): Flow<AppEntity?>

    @Query("SELECT * FROM apps WHERE trackId IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<AppEntity>

    @Query("SELECT * FROM apps WHERE name LIKE '%' || :query || '%' ORDER BY name LIMIT :limit")
    suspend fun searchByName(query: String, limit: Int): List<AppEntity>

    @Query("DELETE FROM apps")
    suspend fun clear()
}

@Dao
interface PurchaseDao {
    @Query("SELECT * FROM purchases WHERE accountId = :accountId ORDER BY purchaseDate DESC, name COLLATE NOCASE")
    fun observeByAccount(accountId: String): Flow<List<PurchaseEntity>>

    @Query("SELECT * FROM purchases WHERE accountId = :accountId")
    suspend fun getByAccount(accountId: String): List<PurchaseEntity>

    @Query("SELECT * FROM purchases WHERE accountId = :accountId AND trackId = :trackId")
    suspend fun get(accountId: String, trackId: Long): PurchaseEntity?

    @Upsert
    suspend fun upsertAll(items: List<PurchaseEntity>)

    @Query("DELETE FROM purchases WHERE accountId = :accountId")
    suspend fun clearForAccount(accountId: String)

    @Query("SELECT COUNT(*) FROM purchases WHERE accountId = :accountId")
    suspend fun countForAccount(accountId: String): Int

    @Query("SELECT MAX(syncedAt) FROM purchases WHERE accountId = :accountId")
    suspend fun lastSyncedAt(accountId: String): Long?
}

@Dao
interface DownloadDao {
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED','RUNNING','PAUSED') ORDER BY createdAt DESC")
    fun observeActive(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED' ORDER BY completedAt DESC")
    fun observeCompleted(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status IN ('FAILED','CANCELLED') ORDER BY createdAt DESC")
    fun observeFailed(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun getById(id: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE id = :id")
    fun observeById(id: String): Flow<DownloadEntity?>

    @Query(
        "SELECT * FROM downloads WHERE trackId = :trackId AND accountId = :accountId " +
            "AND status IN ('QUEUED','RUNNING','PAUSED') LIMIT 1"
    )
    suspend fun findActiveForApp(accountId: String, trackId: Long): DownloadEntity?

    @Query(
        "SELECT * FROM downloads WHERE trackId = :trackId AND accountId = :accountId " +
            "AND status IN ('QUEUED','RUNNING','PAUSED') ORDER BY createdAt DESC LIMIT 1"
    )
    fun observeActiveForApp(accountId: String, trackId: Long): Flow<DownloadEntity?>

    @Query(
        "SELECT * FROM downloads WHERE trackId = :trackId AND accountId = :accountId " +
            "AND status = 'COMPLETED' ORDER BY completedAt DESC LIMIT 1"
    )
    fun observeCompletedForApp(accountId: String, trackId: Long): Flow<DownloadEntity?>

    @Upsert
    suspend fun upsert(download: DownloadEntity)

    @Query("UPDATE downloads SET bytesDownloaded = :bytes, totalBytes = :total WHERE id = :id")
    suspend fun updateProgress(id: String, bytes: Long, total: Long)

    @Query(
        "UPDATE downloads SET status = :status, error = :error, startedAt = :startedAt, " +
            "completedAt = :completedAt, filePath = :filePath WHERE id = :id"
    )
    suspend fun updateStatus(
        id: String,
        status: String,
        error: String?,
        startedAt: Long?,
        completedAt: Long?,
        filePath: String?
    )

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("UPDATE downloads SET phase = :phase WHERE id = :id")
    suspend fun updatePhase(id: String, phase: String?)

    // The transitions below are conditional: a row the user paused or
    // cancelled while its worker was still finishing must never be flipped
    // back to a finished or failed state by that worker.

    /** Queues a row again; only a row in [from] states changes. */
    @Query(
        "UPDATE downloads SET status = 'QUEUED', error = NULL, phase = NULL, startedAt = NULL, " +
            "completedAt = NULL WHERE id = :id AND status IN (:from)"
    )
    suspend fun requeue(id: String, from: List<String>): Int

    /** Full restart of a failed or cancelled row: the partial file was discarded. */
    @Query(
        "UPDATE downloads SET status = 'QUEUED', error = NULL, phase = NULL, startedAt = NULL, " +
            "completedAt = NULL, bytesDownloaded = 0, totalBytes = 0 " +
            "WHERE id = :id AND status IN ('FAILED', 'CANCELLED')"
    )
    suspend fun restart(id: String): Int

    @Query("UPDATE downloads SET status = 'PAUSED', phase = NULL WHERE id = :id AND status IN ('QUEUED', 'RUNNING')")
    suspend fun pause(id: String): Int

    @Query(
        "UPDATE downloads SET status = 'CANCELLED', error = NULL, phase = NULL, completedAt = :now " +
            "WHERE id = :id AND status IN ('QUEUED', 'RUNNING', 'PAUSED')"
    )
    suspend fun cancel(id: String, now: Long): Int

    @Query(
        "UPDATE downloads SET status = 'COMPLETED', error = NULL, phase = NULL, completedAt = :now, " +
            "filePath = :filePath, bytesDownloaded = totalBytes " +
            "WHERE id = :id AND status IN ('QUEUED', 'RUNNING', 'PAUSED')"
    )
    suspend fun complete(id: String, filePath: String, now: Long): Int

    @Query(
        "UPDATE downloads SET status = 'FAILED', error = :error, phase = NULL, completedAt = :now " +
            "WHERE id = :id AND status IN ('QUEUED', 'RUNNING')"
    )
    suspend fun fail(id: String, error: String, now: Long): Int

    /**
     * Claims a queued row for a worker. A row the user paused or cancelled in
     * the meantime keeps its state and returns 0, so that worker does nothing.
     */
    @Query(
        "UPDATE downloads SET status = 'RUNNING', error = NULL, phase = NULL, " +
            "startedAt = COALESCE(startedAt, :now), completedAt = NULL " +
            "WHERE id = :id AND status IN ('QUEUED', 'RUNNING')"
    )
    suspend fun start(id: String, now: Long): Int

    @Query("DELETE FROM downloads WHERE status IN ('COMPLETED','CANCELLED')")
    suspend fun clearFinished()

    @Query(
        "SELECT * FROM downloads WHERE status IN ('QUEUED','RUNNING','PAUSED') ORDER BY createdAt DESC"
    )
    suspend fun getActiveAll(): List<DownloadEntity>

    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('QUEUED','RUNNING','PAUSED')")
    suspend fun countActive(): Int
}

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library ORDER BY importedAt DESC")
    fun observeAll(): Flow<List<LibraryEntity>>

    @Query("SELECT * FROM library ORDER BY importedAt DESC")
    suspend fun getAll(): List<LibraryEntity>

    @Query("SELECT * FROM library WHERE id = :id")
    suspend fun getById(id: String): LibraryEntity?

    @Query("SELECT * FROM library WHERE filePath = :path LIMIT 1")
    suspend fun getByPath(path: String): LibraryEntity?

    @Query("SELECT COUNT(*) FROM library WHERE sha256 = :sha256")
    suspend fun countBySha256(sha256: String): Int

    @Query("UPDATE library SET sizeBytes = :size WHERE id = :id")
    suspend fun updateSize(id: String, size: Long)

    /** Rows saved before sizes were recorded, or files that changed on disk. */
    @Query("SELECT * FROM library WHERE sizeBytes <= 0")
    suspend fun getWithUnknownSize(): List<LibraryEntity>

    /**
     * Rows whose encryption state was never read: saved by an older
     * inspection, or at a moment the package's executable could not be
     * opened. The Library re-inspects these in the background and the
     * inspection screen writes the live answer back, so the DRM pill on
     * the card catches up with what the file actually says.
     */
    @Query("SELECT * FROM library WHERE encrypted IS NULL")
    suspend fun getWithUnknownEncryption(): List<LibraryEntity>

    @Query("UPDATE library SET encrypted = :encrypted WHERE id = :id")
    suspend fun updateEncryption(id: String, encrypted: Boolean)

    @Upsert
    suspend fun upsert(item: LibraryEntity)

    @Upsert
    suspend fun upsertAll(items: List<LibraryEntity>)

    @Delete
    suspend fun delete(item: LibraryEntity)

    @Query("UPDATE library SET fileName = :fileName, filePath = :filePath WHERE id = :id")
    suspend fun rename(id: String, fileName: String, filePath: String)

    @Query("SELECT COUNT(*) FROM library")
    suspend fun count(): Int

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM library")
    suspend fun totalSize(): Long

    @Query("DELETE FROM library")
    suspend fun clear()
}

@Dao
interface OperationDao {
    @Query("SELECT * FROM operations WHERE batchId = :batchId ORDER BY createdAt")
    fun observeByBatch(batchId: String): Flow<List<OperationEntity>>

    @Query("SELECT * FROM operations WHERE batchId = :batchId ORDER BY createdAt")
    suspend fun getByBatch(batchId: String): List<OperationEntity>

    @Query("SELECT * FROM operations ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<OperationEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<OperationEntity>)

    @Upsert
    suspend fun upsert(item: OperationEntity)

    @Query("SELECT * FROM operations WHERE id = :id")
    suspend fun getById(id: String): OperationEntity?

    @Query("UPDATE operations SET status = :status, message = :message, updatedAt = :now, versionLabel = :versionLabel WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, message: String, now: Long, versionLabel: String?)

    /**
     * Claims a waiting row for the worker. A row the user skipped in the
     * meantime keeps its state and returns 0, so that row is not run.
     */
    @Query(
        "UPDATE operations SET status = 'RUNNING', message = :message, updatedAt = :now " +
            "WHERE id = :id AND status = 'PENDING'"
    )
    suspend fun claim(id: String, message: String, now: Long): Int

    /** Ends a running row with its outcome; returns 0 when the row is no longer running. */
    @Query(
        "UPDATE operations SET status = :status, message = :message, updatedAt = :now " +
            "WHERE id = :id AND status = 'RUNNING'"
    )
    suspend fun finish(id: String, status: String, message: String, now: Long): Int

    @Query("UPDATE operations SET status = :status, message = :message, updatedAt = :now WHERE batchId = :batchId AND status IN ('PENDING','RUNNING')")
    suspend fun updatePending(batchId: String, status: String, message: String, now: Long)

    /** Counts one more try for a running row; returns 0 when the row is not running anymore. */
    @Query("UPDATE operations SET attempt = attempt + 1, updatedAt = :now WHERE id = :id AND status = 'RUNNING'")
    suspend fun incrementAttempt(id: String, now: Long): Int

    @Query("DELETE FROM operations WHERE batchId = :batchId")
    suspend fun deleteByBatch(batchId: String)

    // ---- Durable acquisition queue ---------------------------------------

    /** Oldest waiting acquisition; the queue worker takes exactly one at a time. */
    @Query(
        "SELECT * FROM operations WHERE type = 'ACQUIRE' AND status = 'PENDING' " +
            "ORDER BY createdAt LIMIT 1"
    )
    suspend fun nextPendingAcquire(): OperationEntity?

    @Query(
        "SELECT * FROM operations WHERE type = 'ACQUIRE' AND accountId = :accountId " +
            "AND trackId = :trackId AND status IN ('PENDING','RUNNING') LIMIT 1"
    )
    suspend fun findActiveAcquire(accountId: String, trackId: Long): OperationEntity?

    @Query(
        "SELECT * FROM operations WHERE type = 'ACQUIRE' AND accountId = :accountId " +
            "AND trackId = :trackId ORDER BY createdAt DESC LIMIT 1"
    )
    fun observeLatestAcquire(accountId: String, trackId: Long): Flow<OperationEntity?>

    @Query("SELECT COUNT(*) FROM operations WHERE type = 'ACQUIRE' AND status IN ('PENDING','RUNNING')")
    fun observeActiveAcquireCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM operations WHERE type = 'ACQUIRE' AND status = 'PENDING'")
    suspend fun countPendingAcquires(): Int

    /** Puts acquisitions back in line after a process death interrupted them. */
    @Query(
        "UPDATE operations SET status = 'PENDING', message = '', updatedAt = :now " +
            "WHERE type = 'ACQUIRE' AND status = 'RUNNING'"
    )
    suspend fun requeueInterruptedAcquires(now: Long)

    @Query(
        "UPDATE operations SET status = 'FAILED', message = :message, updatedAt = :now " +
            "WHERE type = 'ACQUIRE' AND accountId = :accountId AND status = 'PENDING'"
    )
    suspend fun failWaitingAcquires(accountId: String, message: String, now: Long)

    @Query(
        "UPDATE operations SET status = :status, message = :message, updatedAt = :now " +
            "WHERE type = 'ACQUIRE' AND status IN ('PENDING','RUNNING')"
    )
    suspend fun updateActiveAcquires(status: String, message: String, now: Long)

    /** Batch that still has work in line, newest first; restores the Batch screen after a restart. */
    @Query(
        "SELECT batchId FROM operations WHERE type = 'ACQUIRE' AND status IN ('PENDING','RUNNING') " +
            "ORDER BY createdAt DESC LIMIT 1"
    )
    suspend fun latestUnfinishedBatch(): String?

    /** Newest batch of the queue, finished or not. */
    @Query("SELECT batchId FROM operations WHERE type = 'ACQUIRE' ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestBatch(): String?

    @Query("DELETE FROM operations WHERE status IN ('SUCCESS','SKIPPED','FAILED') AND createdAt < :cutoff")
    suspend fun prune(cutoff: Long)
}

@Dao
interface ActivityDao {
    @Query("SELECT * FROM activities ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<ActivityEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: ActivityEntity)

    @Query("DELETE FROM activities")
    suspend fun clear()
}

@Dao
interface VersionDao {
    @Upsert
    suspend fun upsertAll(items: List<VersionEntity>)

    @Query("SELECT * FROM versions WHERE trackId = :trackId ORDER BY isLatest DESC, releaseDate DESC")
    fun observeByApp(trackId: Long): Flow<List<VersionEntity>>

    @Query("SELECT * FROM versions WHERE trackId = :trackId ORDER BY isLatest DESC, releaseDate DESC")
    suspend fun getByApp(trackId: Long): List<VersionEntity>

    @Query("DELETE FROM versions WHERE trackId = :trackId")
    suspend fun deleteForApp(trackId: Long)
}
