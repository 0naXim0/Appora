package com.appora.app.ui.purchases

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Sync
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.data.db.AccountEntity
import com.appora.app.data.db.AppEntity
import com.appora.app.data.db.PurchaseEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.di.AppContainer
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.domain.Platforms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One filter per platform Apple can report, plus "All". */
enum class PurchaseFilter(val platform: String?) {
    ALL(null),
    IPHONE(Platforms.IPHONE),
    IPAD(Platforms.IPAD),
    MAC(Platforms.MAC),
    APPLE_TV(Platforms.APPLE_TV),
    APPLE_WATCH(Platforms.APPLE_WATCH),
    VISION(Platforms.VISION)
}

data class PurchasesUiState(
    val account: AccountEntity? = null,
    val items: List<PurchaseEntity> = emptyList(),
    val visible: List<PurchaseEntity> = emptyList(),
    val query: String = "",
    val filter: PurchaseFilter = PurchaseFilter.ALL,
    val selected: Set<Long> = emptySet(),
    val syncing: Boolean = false,
    val syncProgress: Int = 0,
    val busy: Boolean = false,
    val message: String? = null,
    val error: ApporaException? = null
)

class PurchasesViewModel(private val container: AppContainer) : ViewModel() {

    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(PurchaseFilter.ALL)
    private val selected = MutableStateFlow<Set<Long>>(emptySet())
    // 1.4.0: syncing starts false. In 1.3.0 the initial state was
    // `syncing = true` while sync() refused to run under that state, so the
    // screen showed an endless progress bar and never recovered.
    private val local = MutableStateFlow(PurchasesUiState())
    private var autoSyncAttempted = false

    private val accountFlow = container.accountRepository.activeAccount

    private val itemsFlow = accountFlow.flatMapLatest { account ->
        if (account == null) flowOf(emptyList())
        else container.purchaseRepository.observe(account.id)
    }

    val uiState: StateFlow<PurchasesUiState> = combine(
        accountFlow,
        itemsFlow,
        query,
        filter,
        selected
    ) { account, items, text, selectedFilter, selectedIds ->
        // The engine reports some apps once per platform (iphone/ipad entries
        // share one track ID); a LazyColumn keyed by track ID would crash on
        // duplicates, so de-duplicate here.
        val distinct = items.distinctBy { it.trackId }
        PurchasesUiState(
            account = account,
            items = distinct,
            visible = filterItems(distinct, text, selectedFilter),
            query = text,
            filter = selectedFilter,
            selected = selectedIds
        )
    }.combine(local) { base, state ->
        state.copy(
            account = base.account,
            items = base.items,
            visible = filterItems(base.items, base.query, base.filter),
            query = base.query,
            filter = base.filter,
            selected = base.selected
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), local.value)

    init {
        syncIfEmpty()
    }

    fun syncIfEmpty() {
        if (autoSyncAttempted) return
        autoSyncAttempted = true
        viewModelScope.launch {
            try {
                val account = container.accountRepository.activeAccount() ?: return@launch
                val count = container.purchaseRepository.count(account.id)
                if (count == 0) sync()
            } catch (error: Exception) {
                local.update { it.copy(syncing = false) }
            }
        }
    }

    fun sync() {
        if (local.value.syncing) return
        viewModelScope.launch {
            local.update { it.copy(syncing = true, error = null, syncProgress = 0) }
            ApporaLog.i("PURCHASES", "history sync started")
            try {
                val account = container.accountRepository.activeAccount()
                    ?: throw ApporaException(ErrorKind.AUTH, "Add an Apple Account first")
                val count = container.purchaseRepository.sync(account.id) { progress ->
                    local.update { it.copy(syncProgress = progress) }
                }
                ApporaLog.i("PURCHASES", "history sync finished: $count apps")
                local.update { it.copy(syncing = false, message = "Loaded $count apps from Apple") }
            } catch (cancellation: CancellationException) {
                // Leaving the screen cancels the in-flight sync; that is
                // normal, never an error state and never swallowed.
                local.update { it.copy(syncing = false) }
                throw cancellation
            } catch (error: ApporaException) {
                ApporaLog.e("PURCHASES", "history sync failed", error)
                local.update { it.copy(syncing = false, error = error) }
            } catch (error: Exception) {
                ApporaLog.e("PURCHASES", "history sync failed", error)
                local.update {
                    it.copy(
                        syncing = false,
                        error = ApporaException(ErrorKind.UNKNOWN, error.message ?: "Sync failed")
                    )
                }
            }
        }
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun setFilter(value: PurchaseFilter) {
        filter.value = value
    }

    fun toggle(trackId: Long) {
        selected.update { current ->
            if (trackId in current) current - trackId else current + trackId
        }
    }

    fun selectAllVisible() {
        selected.update { current ->
            current + uiState.value.visible.map { it.trackId }
        }
    }

    fun clearSelection() {
        selected.value = emptySet()
    }

    fun downloadSelected() {
        if (local.value.busy) return
        viewModelScope.launch {
            local.update { it.copy(busy = true, error = null) }
            try {
                val account = container.accountRepository.activeAccount()
                    ?: throw ApporaException(ErrorKind.AUTH, "Add an Apple Account first")
                val items = selectedPurchases()
                if (items.isEmpty()) {
                    local.update { it.copy(busy = false, message = "Nothing selected") }
                    return@launch
                }
                var queued = 0
                for (purchase in items) {
                    // Purchase-history items are already licensed by definition:
                    // they exist here precisely because Apple already tied them
                    // to this account. No license is re-acquired and nothing is
                    // re-validated — the download is queued straight from the
                    // history row itself, offline-first, with no catalog lookup
                    // that could block or fail the tap.
                    container.downloadRepository.enqueue(
                        accountId = account.id,
                        app = purchase.toAppEntity(),
                        versionId = null,
                        versionLabel = null,
                        // The package is requested for a platform the app
                        // really supports (iPhone and iPad first).
                        platform = Platforms.forDownload(platformsOf(purchase))
                    )
                    queued++
                }
                ApporaLog.i("PURCHASES", "direct download: $queued queued straight from history")
                selected.value = emptySet()
                local.update {
                    it.copy(busy = false, message = "Queued $queued download${if (queued == 1) "" else "s"}")
                }
            } catch (cancellation: CancellationException) {
                local.update { it.copy(busy = false) }
                throw cancellation
            } catch (error: ApporaException) {
                ApporaLog.e("PURCHASES", "batch download failed", error)
                local.update { it.copy(busy = false, error = error) }
            } catch (error: Exception) {
                ApporaLog.e("PURCHASES", "batch download failed", error)
                local.update {
                    it.copy(busy = false, error = ApporaException(ErrorKind.UNKNOWN, error.message ?: "Download failed"))
                }
            }
        }
    }

    /** The selected purchase rows, in list order. */
    private fun selectedPurchases(): List<PurchaseEntity> {
        val selectedIds = selected.value
        if (selectedIds.isEmpty()) return emptyList()
        return uiState.value.items.filter { it.trackId in selectedIds }
    }

    /** A history row carries everything the download queue needs. */
    private fun PurchaseEntity.toAppEntity(): AppEntity = AppEntity(
        trackId = trackId,
        bundleId = bundleId,
        name = name,
        developer = "",
        description = "",
        artworkUrl = artworkUrl,
        artworkUrlLarge = artworkUrl,
        version = "",
        price = 0.0,
        currency = "",
        platforms = platformsOf(this),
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

    fun consumeMessage() {
        local.update { it.copy(message = null) }
    }

    fun consumeError() {
        local.update { it.copy(error = null) }
    }

    private fun filterItems(
        items: List<PurchaseEntity>,
        text: String,
        selectedFilter: PurchaseFilter
    ): List<PurchaseEntity> = items.filter { item ->
        val matchesText = text.isBlank() ||
            item.name.contains(text, ignoreCase = true) ||
            item.bundleId.contains(text, ignoreCase = true) ||
            item.trackId.toString() == text.trim()
        // A filter matches an app that lists that platform. Apps whose
        // platforms Apple did not report appear under "All" only.
        val matchesFilter = selectedFilter.platform?.let { it in platformsOf(item) } ?: true
        matchesText && matchesFilter
    }

    /**
     * The platforms of a history row. Rows written before platforms were
     * recorded only have the single primary platform; that one still counts.
     */
    private fun platformsOf(item: PurchaseEntity): List<String> =
        item.platforms.ifEmpty { Platforms.normalize(listOf(item.platform)) }
}
