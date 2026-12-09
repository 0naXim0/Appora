package com.appora.app.ui.batch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.data.db.AccountEntity
import com.appora.app.data.db.AppEntity
import com.appora.app.data.db.OperationEntity
import com.appora.app.data.work.AcquireQueue
import com.appora.app.di.AppContainer
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.domain.Platforms
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class BatchSource { HISTORY, SEARCH, IDS }

data class BatchUiState(
    val source: BatchSource = BatchSource.HISTORY,
    val query: String = "",
    val idsQuery: String = "",
    val pinnedVersions: Map<Long, String> = emptyMap(),
    val apps: List<AppEntity> = emptyList(),
    /**
     * The source the on-screen apps came from. Switching to the purchase
     * history loads its apps when the list still holds another source's
     * results — but never reloads them on a plain return to the tab.
     */
    val appsSource: BatchSource? = null,
    val selected: Set<Long> = emptySet(),
    /**
     * Every app ever selected in this batch, also from earlier searches whose
     * results are no longer on screen. The batch actions run on these, so a
     * selection survives any number of new searches.
     */
    val selectedApps: Map<Long, AppEntity> = emptyMap(),
    val loading: Boolean = false,
    /** The rows of the batch on screen; they follow the database. */
    val results: List<OperationEntity> = emptyList(),
    /** Everything waiting or running in the acquisition queue, this batch included. */
    val queueCount: Int = 0,
    val acquirePaused: Boolean = false,
    val allAccounts: Boolean = false,
    val message: String? = null,
    val error: ApporaException? = null
) {
    /** True while this batch still has rows waiting or being acquired. */
    val running: Boolean
        get() = results.any {
            it.status == AcquireQueue.STATUS_PENDING || it.status == AcquireQueue.STATUS_RUNNING
        }
}

/**
 * Parses a free-form list of App Store IDs: `123456789, 987654321:8843112`,
 * new lines, spaces or semicolons all work. `appId:versionId` pins an exact
 * external version for downloads.
 */
fun parseAppIds(text: String): List<Pair<Long, String?>> {
    return text.split(',', '\n', ';')
        .flatMap { it.split(' ', '\t') }
        .map { it.trim().trim(':', '.') }
        .filter { it.isNotBlank() }
        .mapNotNull { token ->
            val parts = token.split(':')
            val id = parts.firstOrNull()?.toLongOrNull() ?: return@mapNotNull null
            val version = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
            id to version
        }
}

class BatchViewModel(private val container: AppContainer) : ViewModel() {

    private val state = MutableStateFlow(BatchUiState())
    private val batchId = MutableStateFlow<String?>(null)

    private val resultsFlow = batchId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList())
        else container.database.operationDao().observeByBatch(id)
    }

    val uiState: StateFlow<BatchUiState> = combine(
        state,
        resultsFlow,
        container.acquireQueue.activeCount,
        container.settingsRepository.settings.map { it.acquirePaused }.distinctUntilChanged()
    ) { current, results, queueCount, paused ->
        current.copy(results = results, queueCount = queueCount, acquirePaused = paused)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BatchUiState())

    init {
        // The queue outlives this screen: bring back the batch that still has
        // work in line after the app was closed or the process died. A batch
        // that finished meanwhile comes back as well, so its results are
        // still there after a detour to another screen.
        viewModelScope.launch {
            runCatching {
                val dao = container.database.operationDao()
                batchId.value = dao.latestUnfinishedBatch() ?: dao.latestBatch()
            }
        }
        // The screen opens on the purchase history, and its apps are the
        // point of that tab: they are loaded right away instead of waiting
        // for a "Select Apps" tap.
        loadApps()
    }

    fun setSource(value: BatchSource) {
        state.update { it.copy(source = value) }
        // Entering the purchase-history tab shows its apps immediately when
        // the list holds another source's results or is empty. Returning to
        // it never repeats the request — the history is reloaded only
        // through the reload action.
        if (value == BatchSource.HISTORY &&
            state.value.appsSource != BatchSource.HISTORY &&
            !state.value.loading
        ) {
            loadApps()
        }
    }

    fun setQuery(value: String) {
        state.update { it.copy(query = value) }
    }

    fun setIdsQuery(value: String) {
        state.update { it.copy(idsQuery = value) }
    }

    fun setAllAccounts(value: Boolean) {
        state.update { it.copy(allAccounts = value) }
    }

    fun loadApps() {
        viewModelScope.launch {
            state.update { it.copy(loading = true, error = null) }
            try {
                val loaded: List<AppEntity> = when (state.value.source) {
                    BatchSource.HISTORY -> {
                        val account = container.accountRepository.activeAccount()
                            ?: throw ApporaException(ErrorKind.AUTH, "Add an Apple Account first")
                        val purchases = container.database.purchaseDao().getByAccount(account.id)
                        // One batched catalog lookup instead of one call per app.
                        container.appRepository.detailsBatch(purchases.map { it.trackId })
                    }

                    BatchSource.SEARCH -> {
                        if (state.value.query.isBlank()) emptyList()
                        else container.appRepository.search(state.value.query, 30)
                    }

                    BatchSource.IDS -> resolveIds()
                }
                // The selection is deliberately kept: a new search only
                // replaces what is on screen, and anything selected before
                // stays part of the batch.
                val origin = state.value.source
                state.update { it.copy(apps = loaded, loading = false, appsSource = origin) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApporaException) {
                state.update { it.copy(loading = false, error = error) }
            } catch (error: Exception) {
                state.update {
                    it.copy(
                        loading = false,
                        error = ApporaException(ErrorKind.UNKNOWN, error.message ?: "Could not load apps")
                    )
                }
            }
        }
    }

    /**
     * Resolves the pasted App Store IDs against Apple's catalog, keeping any
     * pinned `appId:versionId` pairs for exact-version downloads.
     */
    private suspend fun resolveIds(): List<AppEntity> {
        val pairs = parseAppIds(state.value.idsQuery)
        if (pairs.isEmpty()) {
            state.update { it.copy(message = "No valid App Store IDs found") }
            return emptyList()
        }
        val pinned = pairs.mapNotNull { (id, version) -> version?.let { id to it } }.toMap()
        val resolved = container.appRepository.detailsBatch(pairs.map { it.first })
        val known = resolved.map { it.trackId }.toSet()
        val missing = pairs.map { it.first }.count { it !in known }
        state.update {
            it.copy(
                pinnedVersions = pinned,
                message = if (missing > 0) "${resolved.size} apps resolved · $missing ID(s) not found on the App Store"
                else "${resolved.size} apps resolved"
            )
        }
        return resolved
    }

    /** Toggles one app in the selection; the app is kept, not only its id. */
    fun toggle(app: AppEntity) {
        state.update { current ->
            if (app.trackId in current.selected) {
                current.copy(
                    selected = current.selected - app.trackId,
                    selectedApps = current.selectedApps - app.trackId
                )
            } else {
                current.copy(
                    selected = current.selected + app.trackId,
                    selectedApps = current.selectedApps + (app.trackId to app)
                )
            }
        }
    }

    /** Adds everything on screen to the selection; earlier picks stay too. */
    fun selectAll() {
        state.update { current ->
            current.copy(
                selected = current.selected + current.apps.map { it.trackId },
                selectedApps = current.selectedApps + current.apps.associateBy { it.trackId }
            )
        }
    }

    fun clearSelection() {
        state.update { it.copy(selected = emptySet(), selectedApps = emptyMap()) }
    }

    /** Opens the version browser for everything selected. */
    fun startVersions(onVersions: (List<Long>) -> Unit) {
        if (uiState.value.running) return
        val selected = state.value.selected
        if (selected.isEmpty()) {
            state.update { it.copy(message = "Select at least one app") }
            return
        }
        onVersions(selected.toList())
    }

    /** The accounts the batch runs for; null when there is none. */
    private suspend fun accounts(): List<AccountEntity>? {
        val accounts = if (state.value.allAccounts) {
            container.accountRepository.accounts.first()
        } else {
            listOfNotNull(container.accountRepository.activeAccount())
        }
        return accounts.takeIf { it.isNotEmpty() }
    }

    /**
     * Queues one acquisition row per app and account in the durable queue.
     * The queue worker runs them in the background; this screen only follows
     * the rows. Everything ever selected is acquired, including apps picked
     * during earlier searches.
     */
    fun startAcquire() {
        viewModelScope.launch {
            val accountList = accounts()
            if (accountList == null) {
                state.update {
                    it.copy(error = ApporaException(ErrorKind.AUTH, "Add an Apple Account first"))
                }
                return@launch
            }
            val selectedApps = state.value.selectedApps.values
            if (selectedApps.isEmpty()) {
                state.update { it.copy(message = "Select at least one app") }
                return@launch
            }
            val id = UUID.randomUUID().toString()
            batchId.value = id
            state.update { it.copy(error = null) }
            try {
                val items = accountList.flatMap { account ->
                    selectedApps.map { app -> Triple<String, AppEntity, String?>(account.id, app, null) }
                }
                container.acquireQueue.enqueueAll(items, id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                state.update {
                    it.copy(
                        error = ApporaException(ErrorKind.UNKNOWN, error.message ?: "Could not queue the apps")
                    )
                }
            }
        }
    }

    /**
     * Queues a download for every selected app (and account), with any pinned
     * version from the App-IDs source. The download queue runs them in the
     * background; selections stay so the same picks can be acquired too.
     */
    fun startDownload() {
        viewModelScope.launch {
            state.update { it.copy(error = null) }
            try {
                val accountList = accounts()
                if (accountList == null) {
                    state.update {
                        it.copy(error = ApporaException(ErrorKind.AUTH, "Add an Apple Account first"))
                    }
                    return@launch
                }
                val pinned = state.value.pinnedVersions
                val selectedApps = state.value.selectedApps.values
                if (selectedApps.isEmpty()) {
                    state.update { it.copy(message = "Select at least one app") }
                    return@launch
                }
                var queued = 0
                for (app in selectedApps) {
                    val versionId = pinned[app.trackId]
                    for (account in accountList) {
                        container.downloadRepository.enqueue(
                            accountId = account.id,
                            app = app,
                            versionId = versionId,
                            versionLabel = versionId?.let { "version $it" }
                                ?: app.version.ifBlank { null },
                            platform = Platforms.forDownload(app.platforms)
                        )
                        queued++
                    }
                }
                state.update {
                    it.copy(message = "Queued $queued downloads")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                state.update {
                    it.copy(
                        error = ApporaException(ErrorKind.UNKNOWN, error.message ?: "Batch download failed")
                    )
                }
            }
        }
    }

    fun pause() {
        viewModelScope.launch { container.acquireQueue.pause() }
    }

    fun resume() {
        viewModelScope.launch { container.acquireQueue.resume() }
    }

    /** Skips what is still waiting in this batch; other batches keep running. */
    fun cancel() {
        val id = batchId.value ?: return
        viewModelScope.launch { container.acquireQueue.cancel(id) }
    }

    /** Queues the failed rows of the batch again, each for its own account. */
    fun retryFailed() {
        val failed = uiState.value.results.filter { it.status == AcquireQueue.STATUS_FAILED }
        if (failed.isEmpty()) return
        val id = UUID.randomUUID().toString()
        batchId.value = id
        viewModelScope.launch {
            container.acquireQueue.enqueueAll(
                failed.map { row ->
                    Triple<String, AppEntity, String?>(row.accountId, appFromRow(row), row.platform)
                },
                id
            )
        }
    }

    fun clearResults() {
        val id = batchId.value ?: return
        viewModelScope.launch {
            container.database.operationDao().deleteByBatch(id)
            batchId.value = null
            state.update { it.copy(message = null) }
        }
    }

    fun consumeMessage() {
        state.update { it.copy(message = null) }
    }

    fun consumeError() {
        state.update { it.copy(error = null) }
    }

    /** The catalog entry of a row, for queueing it again without another lookup. */
    private fun appFromRow(row: OperationEntity): AppEntity = AppEntity(
        trackId = row.trackId,
        bundleId = row.bundleId,
        name = row.appName,
        developer = "",
        description = "",
        artworkUrl = "",
        artworkUrlLarge = "",
        version = "",
        price = 0.0,
        currency = "",
        platforms = emptyList(),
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
}
