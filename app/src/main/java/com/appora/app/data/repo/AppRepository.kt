package com.appora.app.data.repo

import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.filled.Add
import androidx.room.Room
import com.appora.app.data.db.AccountDao
import com.appora.app.data.db.ActivityDao
import com.appora.app.data.db.ActivityEntity
import com.appora.app.data.db.AppDao
import com.appora.app.data.db.AppEntity
import com.appora.app.data.db.PurchaseDao
import com.appora.app.data.db.PurchaseEntity
import com.appora.app.data.db.VersionDao
import com.appora.app.data.db.VersionEntity
import com.appora.app.data.engine.EngineApp
import com.appora.app.data.engine.IpatoolEngine
import com.appora.app.data.engine.ItunesApi
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import java.util.UUID
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeout

data class AcquireResult(
    val success: Boolean,
    val alreadyOwned: Boolean,
    val message: String?
)

class AppRepository(
    private val appDao: AppDao,
    private val accountDao: AccountDao,
    private val purchaseDao: PurchaseDao,
    private val versionDao: VersionDao,
    private val activityDao: com.appora.app.data.db.ActivityDao,
    private val engine: IpatoolEngine,
    private val itunes: ItunesApi,
    private val accountRepository: AccountRepository,
    private val settingsRepository: SettingsRepository,
    /** The per-account engine lock of the app container (one engine run per Apple Account). */
    private val engineLockFor: (String) -> Mutex = { Mutex() }
) {

    fun observeApp(trackId: Long) = appDao.observeById(trackId)

    fun observeVersions(trackId: Long) = versionDao.observeByApp(trackId)

    fun observeOwned(accountId: String) = purchaseDao.observeByAccount(accountId)

    /**
     * Searches the authenticated storefront first, then enriches the sparse engine
     * results with Apple's public catalog metadata. If no account is connected, the
     * public catalog is used directly. Results are always real Apple data.
     *
     * Results are de-duplicated by track ID before they are returned: the engine
     * reports some apps once per platform (iphone/ipad entries share one track ID),
     * and a LazyColumn keyed by track ID would crash on duplicates, so every list
     * this method feeds must receive distinct entries.
     */
    suspend fun search(query: String, limit: Int = 30): List<AppEntity> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()

        val account = accountDao.getActive()
        val country = account?.let { ItunesApi.storefrontToCountry(it.storefront) }

        // A hung or failing engine call must never block search behind its full
        // 2-minute default timeout: the public catalog fallback can serve the
        // query, so cap the engine leg at 45 seconds. Only the timeout itself
        // is swallowed — a caller cancellation (typing again, leaving the
        // screen) must keep propagating so the pipeline cancels promptly.
        val engineApps = if (account != null && engine.isAvailable()) {
            val passphrase = accountRepository.passphrase(account.id)
            if (passphrase != null) {
                try {
                    withTimeout(45_000L) {
                        engine.search(accountRepository.stateDir(account.id), passphrase, trimmed, limit, null)
                    }
                } catch (error: TimeoutCancellationException) {
                    null
                }
            } else {
                null
            }
        } else {
            null
        }

        if (!engineApps.isNullOrEmpty()) {
            val distinct = engineApps.distinctBy { it.id }
            val publicById = runCatching { itunes.lookup(distinct.map { it.id }, country) }
                .getOrDefault(emptyList())
                .associateBy { it.trackId }
            val merged = distinct.map { app ->
                publicById[app.id]?.let { mergeEntities(it, app.toEntity()) } ?: app.toEntity()
            }
            appDao.upsertAll(merged)
            return merged
        }

        val fallback = try {
            itunes.search(trimmed, limit, country)
        } catch (error: ApporaException) {
            if (error.kind == ErrorKind.NETWORK) {
                // Keep whatever catalog data was cached instead of failing the whole screen.
                appDao.searchByName(trimmed, limit)
            } else {
                throw error
            }
        }
        val distinctFallback = fallback.distinctBy { it.trackId }
        appDao.upsertAll(distinctFallback)
        return distinctFallback
    }

    suspend fun details(trackId: Long): AppEntity? {
        val existing = appDao.getById(trackId)
        val account = accountDao.getActive()
        val country = account?.let { ItunesApi.storefrontToCountry(it.storefront) }
        val fresh = runCatching { itunes.lookup(trackId, country) }.getOrNull()
        val merged = when {
            existing != null && fresh != null -> mergeEntities(fresh, existing)
            fresh != null -> fresh
            else -> existing
        }
        merged?.let { appDao.upsert(it) }
        return merged
    }

    /**
     * Batch catalog enrichment for lists and batch operations. The public lookup
     * API accepts many IDs per request, so this avoids one network call per app.
     */
    suspend fun detailsBatch(ids: List<Long>): List<AppEntity> {
        if (ids.isEmpty()) return emptyList()
        val account = accountDao.getActive()
        val country = account?.let { ItunesApi.storefrontToCountry(it.storefront) }
        val cached = appDao.getByIds(ids).associateBy { it.trackId }
        val missing = ids.filter { it !in cached }

        val fetched = mutableListOf<AppEntity>()
        if (missing.isNotEmpty()) {
            missing.chunked(100).forEach { chunk ->
                runCatching { itunes.lookup(chunk, country) }
                    .getOrDefault(emptyList())
                    .let { fetched += it }
            }
            if (fetched.isNotEmpty()) appDao.upsertAll(fetched)
        }

        return ids.mapNotNull { id ->
            cached[id] ?: fetched.firstOrNull { it.trackId == id }
        }
    }

    suspend fun enrich(app: AppEntity): AppEntity {
        if (app.artworkUrl.isNotBlank() && app.description.isNotBlank()) return app
        val account = accountDao.getActive()
        val country = account?.let { ItunesApi.storefrontToCountry(it.storefront) }
        val fresh = runCatching { itunes.lookup(app.trackId, country) }.getOrNull() ?: return app
        val merged = mergeEntities(fresh, app)
        appDao.upsert(merged)
        return merged
    }

    /**
     * Loads the full version ID list for an app. Two phases:
     *
     * 1. `versions()` returns immediately with one entity per version ID (no
     *    metadata yet) so the UI can render the list right away. Choosing a
     *    version never blocks behind a long metadata batch again.
     * 2. `ensureVersionMetadata()` resolves display names, release dates and
     *    minimum OS versions for those IDs in the background with bounded
     *    parallelism, upserting each row as it resolves — the observed Room
     *    flow re-emits, so the list fills in progressively. Per-version
     *    failures are non-fatal and surfaced on the row itself.
     */
    suspend fun versions(
        trackId: Long,
        platform: String? = "iphone",
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): List<VersionEntity> {
        val account = accountDao.getActive()
            ?: throw ApporaException(ErrorKind.AUTH, "Add an Apple Account to browse versions")
        val passphrase = accountRepository.passphrase(account.id)
            ?: throw ApporaException(ErrorKind.AUTH, "Account key is missing")
        val stateDir = accountRepository.stateDir(account.id)

        val (ids, latest) = engine.listVersions(stateDir, passphrase, trackId, platform)
        if (ids.isEmpty()) {
            versionDao.deleteForApp(trackId)
            return emptyList()
        }

        val now = System.currentTimeMillis()
        val entities = ids.mapIndexed { index, id ->
            VersionEntity(
                trackId = trackId,
                versionId = id,
                version = "",
                releaseDate = "",
                minOs = "",
                platform = platform ?: "iphone",
                isLatest = latest?.let { it == id } ?: (index == 0),
                syncedAt = now
            )
        }
        versionDao.deleteForApp(trackId)
        versionDao.upsertAll(entities)
        return entities
    }

    suspend fun ensureVersionMetadata(
        trackId: Long,
        platform: String? = "iphone",
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ) {
        val account = accountDao.getActive() ?: return
        val passphrase = accountRepository.passphrase(account.id) ?: return
        val stateDir = accountRepository.stateDir(account.id)

        val existing = versionDao.getByApp(trackId)
        val pending = existing.filter { it.version.isBlank() }
        if (pending.isEmpty()) return

        val settings = settingsRepository.current()
        // Cap the engine concurrency at 2: metadata lookups are cheap per call,
        // but a burst of 4+ simultaneous engine processes trips Apple's rate
        // limiting on the account, which used to turn "Choose version" into an
        // endless wait followed by an error.
        val parallelism = settings.parallelism.coerceAtMost(2)
        engine.versionMetadataBatch(
            stateDir = stateDir,
            passphrase = passphrase,
            appId = trackId,
            versionIds = pending.map { it.versionId },
            platform = platform,
            parallelism = parallelism,
            onProgress = onProgress
        ).forEachIndexed { index, result ->
            val base = pending.getOrNull(index) ?: return@forEachIndexed
            val meta = result.getOrNull() ?: return@forEachIndexed
            versionDao.upsertAll(
                listOf(
                    base.copy(
                        version = meta.version,
                        releaseDate = meta.releaseDate.orEmpty(),
                        minOs = meta.minimumOs.orEmpty()
                    )
                )
            )
        }
    }

    suspend fun acquire(
        trackId: Long,
        platform: String? = null,
        accountId: String? = null
    ): AcquireResult {
        val account = (if (accountId != null) accountDao.getById(accountId) else accountDao.getActive())
            ?: throw ApporaException(ErrorKind.AUTH, "Add an Apple Account to acquire apps")
        val passphrase = accountRepository.passphrase(account.id)
            ?: throw ApporaException(ErrorKind.AUTH, "Account key is missing")
        try {
            // One engine run per account: a batch acquire behind a download
            // (or another acquire) would race Apple's shared session state.
            val (success, alreadyOwned) = engineLockFor(account.id).withLock {
                engine.purchase(
                    accountRepository.stateDir(account.id), passphrase, trackId, platform
                )
            }
            if (success) {
                // Mirror the acquired license into the local purchase history so
                // the owned state (and every UI keyed off it) flips immediately,
                // instead of waiting for the next full history sync.
                val app = appDao.getById(trackId)
                purchaseDao.upsertAll(
                    listOf(
                        com.appora.app.data.db.PurchaseEntity(
                            accountId = account.id,
                            trackId = trackId,
                            bundleId = app?.bundleId.orEmpty(),
                            name = app?.name ?: "App $trackId",
                            purchaseDate = "",
                            kind = "iOS App",
                            platform = platform ?: "iphone",
                            artworkUrl = app?.artworkUrlLarge?.ifBlank { app.artworkUrl }.orEmpty(),
                            syncedAt = System.currentTimeMillis(),
                            platforms = if (platform != null) listOf(platform) else emptyList()
                        )
                    )
                )
                activityDao.insert(
                    com.appora.app.data.db.ActivityEntity(
                        id = UUID.randomUUID().toString(),
                        accountId = account.id,
                        type = "acquire",
                        title = if (alreadyOwned) "Already owned" else "License acquired",
                        detail = "App Store ID $trackId",
                        timestamp = System.currentTimeMillis()
                    )
                )
            }
            return AcquireResult(
                success = success,
                alreadyOwned = alreadyOwned,
                message = if (success) {
                    if (alreadyOwned) "Apple confirmed this app is already associated with your account."
                    else "Apple confirmed the license is now associated with your account."
                } else {
                    null
                }
            )
        } catch (error: ApporaException) {
            // Apple is the authority: if it rejects a paid app the account does
            // not own, surface a clear explanation instead of the raw protocol
            // text. Free apps keep their original error message.
            val price = appDao.getById(trackId)?.price ?: 0.0
            if (price > 0.0 && error.kind != ErrorKind.NETWORK) {
                throw ApporaException(
                    error.kind,
                    "This is a paid app and your Apple Account does not own it yet. " +
                        "Complete the purchase on an Apple device first; Appora can only acquire " +
                        "free apps and apps already tied to the account."
                )
            }
            throw error
        }
    }

    suspend fun isOwned(trackId: Long, accountId: String): Boolean =
        purchaseDao.get(accountId, trackId) != null

    suspend fun ownedTrackIds(accountId: String): Set<Long> =
        purchaseDao.getByAccount(accountId).map { it.trackId }.toSet()

    suspend fun cachedApp(trackId: Long): AppEntity? = appDao.getById(trackId)

    suspend fun publicLookup(trackId: Long): AppEntity? = runCatching { itunes.lookup(trackId) }.getOrNull()

    suspend fun searchPublic(query: String, limit: Int = 10): List<AppEntity> =
        runCatching { itunes.search(query, limit) }.getOrDefault(emptyList())

    private fun EngineApp.toEntity(): AppEntity = AppEntity(
        trackId = id,
        bundleId = bundleId,
        name = name,
        developer = "",
        description = "",
        artworkUrl = "",
        artworkUrlLarge = "",
        version = version,
        price = price,
        currency = "",
        platforms = platforms.ifEmpty { listOf("iphone") },
        minOs = "",
        releaseDate = "",
        fileSizeBytes = 0L,
        rating = 0.0,
        ratingCount = 0,
        genres = emptyList(),
        screenshots = emptyList(),
        sellerName = "",
        contentRating = "",
        lastUpdated = System.currentTimeMillis()
    )

    private fun mergeEntities(rich: AppEntity, sparse: AppEntity): AppEntity = rich.copy(
        version = sparse.version.ifBlank { rich.version },
        platforms = if (rich.platforms.isEmpty()) sparse.platforms else rich.platforms,
        price = if (rich.price == 0.0 && sparse.price > 0.0) sparse.price else rich.price,
        bundleId = rich.bundleId.ifBlank { sparse.bundleId }
    )
}
