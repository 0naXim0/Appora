package com.appora.app.data.repo

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.outlined.Watch
import androidx.room.Room
import com.appora.app.data.db.AccountDao
import com.appora.app.data.db.ActivityDao
import com.appora.app.data.db.ActivityEntity
import com.appora.app.data.db.PurchaseDao
import com.appora.app.data.db.PurchaseEntity
import com.appora.app.data.engine.EngineApp
import com.appora.app.data.engine.IpatoolEngine
import com.appora.app.data.engine.ItunesApi
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.domain.Platforms
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class PurchaseRepository(
    private val purchaseDao: PurchaseDao,
    private val accountDao: AccountDao,
    private val accountRepository: AccountRepository,
    private val engine: IpatoolEngine,
    private val itunes: ItunesApi,
    private val activityDao: ActivityDao
) {

    fun observe(accountId: String) = purchaseDao.observeByAccount(accountId)

    suspend fun count(accountId: String): Int = purchaseDao.countForAccount(accountId)

    /** Per-account in-flight guard: only one sync per account at a time. */
    private val inFlight = mutableSetOf<String>()
    private val inFlightMutex = Mutex()

    /**
     * The owned/Acquired state of every app is derived from the local purchase
     * history, so that history has to be Apple's, not the user's memory of it.
     * This runs a sync when the account's rows are missing or stale — covering
     * app start, sign-in and account switches — and does nothing when a fresh
     * history (or another sync) is already in place. It is safe to call from
     * anywhere, as often as needed.
     */
    suspend fun syncIfStale(accountId: String, maxAgeMs: Long = 6 * 60 * 60 * 1000L): Boolean {
        // Inside the lock: a concurrent sync is joined silently, a fresh
        // history is skipped, and only a stale/missing one is claimed.
        inFlightMutex.withLock {
            if (accountId in inFlight) return true
            val lastSync = runCatching { purchaseDao.lastSyncedAt(accountId) }.getOrNull()
            val rows = runCatching { purchaseDao.countForAccount(accountId) }.getOrNull() ?: 0
            // A never-synced account must sync even if an old timestamp exists.
            val stale = rows == 0 || lastSync == null ||
                System.currentTimeMillis() - lastSync > maxAgeMs
            if (!stale) return false
            inFlight += accountId
        }
        try {
            runCatching { sync(accountId) }
            return true
        } finally {
            inFlightMutex.withLock { inFlight -= accountId }
        }
    }

    /**
     * Pulls the account's real purchase history page by page, storing each page
     * as it arrives so the history list builds up live instead of staying empty
     * behind a spinner for the whole (potentially multi-minute) fetch. The
     * account's rows are cleared first, so only what Apple returns in this sync
     * remains when it finishes.
     */
    suspend fun sync(accountId: String, onProgress: (Int) -> Unit = {}): Int {
        val account = accountDao.getById(accountId)
            ?: throw ApporaException(ErrorKind.ACCOUNT, "Account not found")
        val passphrase = accountRepository.passphrase(accountId)
            ?: throw ApporaException(ErrorKind.AUTH, "Account key is missing")
        val stateDir = accountRepository.stateDir(accountId)

        purchaseDao.clearForAccount(accountId)

        val collected = LinkedHashMap<Long, EngineApp>()
        var page = 1
        val limit = 100
        while (page <= 20) {
            val result = engine.listPurchases(stateDir, passphrase, page, limit, null)
            if (result.apps.isEmpty()) break
            // Some engine builds ignore the page flag and repeat page 1; a page
            // that adds nothing new means the history is complete.
            val before = collected.size
            result.apps.forEach { collected[it.id] = it }
            onProgress(collected.size)

            // Persist this page immediately: the observed Room flow re-emits
            // and the list fills in while the next page is still loading.
            upsertPage(accountId, collected.values.toList(), account.storefront)

            if (collected.size == before) break
            if (result.apps.size < limit) break
            page++
        }

        val count = collected.size
        activityDao.insert(
            com.appora.app.data.db.ActivityEntity(
                id = UUID.randomUUID().toString(),
                accountId = accountId,
                type = "history",
                title = "Purchase history synced",
                detail = "$count apps from Apple",
                timestamp = System.currentTimeMillis()
            )
        )
        return count
    }

    private suspend fun upsertPage(
        accountId: String,
        apps: List<EngineApp>,
        storefront: String
    ) {
        if (apps.isEmpty()) return
        val country = ItunesApi.storefrontToCountry(storefront)
        val artworkById = runCatching { itunes.lookup(apps.map { it.id }, country) }
            .getOrDefault(emptyList())
            .associateBy { it.trackId }

        val now = System.currentTimeMillis()
        purchaseDao.upsertAll(
            apps.map { app ->
                val catalog = artworkById[app.id]
                // The purchase history says which platforms Apple recorded for
                // the purchase; the public catalog adds the ones the history
                // never names (Apple TV, Apple Watch). Nothing is guessed.
                val platforms = Platforms.ofPurchase(app.platforms, catalog?.platforms.orEmpty())
                PurchaseEntity(
                    accountId = accountId,
                    trackId = app.id,
                    bundleId = app.bundleId.ifBlank { catalog?.bundleId.orEmpty() },
                    name = app.name.ifBlank { catalog?.name.orEmpty() }.ifBlank { "App ${app.id}" },
                    purchaseDate = app.purchaseDate.orEmpty(),
                    // A short platform summary; empty when Apple reported none.
                    kind = platforms.joinToString("+"),
                    platform = platforms.firstOrNull().orEmpty(),
                    artworkUrl = catalog?.artworkUrlLarge?.ifBlank { catalog.artworkUrl }.orEmpty(),
                    syncedAt = now,
                    platforms = platforms
                )
            }
        )
    }
}
