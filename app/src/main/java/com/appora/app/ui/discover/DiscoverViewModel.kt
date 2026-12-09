package com.appora.app.ui.discover

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.data.db.AppEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.di.AppContainer
import com.appora.app.domain.ApporaException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

enum class DiscoverFilter { ALL, FREE, PAID, OWNED }

data class DiscoverUiState(
    val query: String = "",
    val results: List<AppEntity> = emptyList(),
    val visible: List<AppEntity> = emptyList(),
    val loading: Boolean = false,
    val error: ApporaException? = null,
    val filter: DiscoverFilter = DiscoverFilter.ALL,
    val ownedIds: Set<Long> = emptySet(),
    val hasAccount: Boolean = false
)

private data class SearchState(
    val results: List<AppEntity> = emptyList(),
    val loading: Boolean = false,
    val error: ApporaException? = null
)

class DiscoverViewModel(private val container: AppContainer) : ViewModel() {

    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(DiscoverFilter.ALL)
    private val refreshTick = MutableStateFlow(0)

    private val searchState = combine(
        query.debounce(400).distinctUntilChanged(),
        refreshTick
    ) { value, _ -> value }
        .flatMapLatest { value -> search(value) }
        // The whole search pipeline is failure-proof: whatever a search
        // throws (engine error, cancellation race on pressing Enter, an
        // unexpected exception), it becomes an empty/error state instead of
        // cancelling or failing the sharing coroutine — which could take the
        // whole screen and process down with it.
        .catch { error ->
            if (error is CancellationException) throw error
            ApporaLog.e("DISCOVER", "search pipeline failed", error)
            emit(SearchState(error = ApporaException.fromEngine(error.message ?: "Search failed")))
        }
        // Lazily, not WhileSubscribed: the sharing must not restart when the
        // screen comes back. WhileSubscribed(5s) stops the pipeline the
        // moment the screen is not collected for five seconds — opening an
        // app's details, switching tabs, going to the background — and the
        // restart replays the query through flatMapLatest, refiring the
        // same search and throwing the results away for a loading spinner.
        // The state lives with the ViewModel; the search runs once.
        .stateIn(viewModelScope, SharingStarted.Lazily, SearchState())

    private val ownedIds = container.accountRepository.activeAccount
        .flatMapLatest { account ->
            if (account == null) {
                flowOf(emptySet())
            } else {
                container.appRepository.observeOwned(account.id)
                    .map { purchases -> purchases.map { it.trackId }.toSet() }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val hasAccount = container.accountRepository.activeAccount
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val uiState: StateFlow<DiscoverUiState> = combine(
        query,
        filter,
        searchState,
        ownedIds,
        hasAccount
    ) { value, selectedFilter, search, owned, account ->
        // De-duplicate by track ID before anything is keyed on it: engine
        // results can contain the same app once per platform, and LazyColumn
        // crashes outright on duplicate keys.
        val results = search.results.distinctBy { it.trackId }
        val visible = when (selectedFilter) {
            DiscoverFilter.ALL -> results
            DiscoverFilter.FREE -> results.filter { it.price == 0.0 }
            DiscoverFilter.PAID -> results.filter { it.price > 0.0 }
            DiscoverFilter.OWNED -> results.filter { it.trackId in owned }
        }
        DiscoverUiState(
            query = value,
            results = results,
            visible = visible,
            loading = search.loading,
            error = search.error,
            filter = selectedFilter,
            ownedIds = owned,
            hasAccount = account
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DiscoverUiState())

    fun setQuery(value: String) {
        query.value = value
    }

    fun setFilter(value: DiscoverFilter) {
        filter.value = value
    }

    fun retry() {
        invalidateCache()
        refreshTick.value = refreshTick.value + 1
    }

    fun submit() {
        ApporaLog.d("DISCOVER", "search submitted (Enter)")
        invalidateCache()
        refreshTick.value = refreshTick.value + 1
    }

    // ---- Result cache -------------------------------------------------------
    //
    // Searching once should be enough: an identical query asked again soon
    // (re-typing, Enter on the same text, coming back to the app) is served
    // from here instead of asking the engine again. Entries expire, so a
    // genuinely outdated result set is refreshed on the next search; Enter
    // and Retry always bypass the cache. Only the last few queries are kept.

    private data class CachedSearch(val at: Long, val results: List<AppEntity>)

    private val resultCache = LinkedHashMap<String, CachedSearch>()

    private fun invalidateCache() {
        val current = query.value.trim()
        if (current.isNotEmpty()) resultCache.remove(current)
    }

    private fun cached(trimmed: String): List<AppEntity>? {
        val entry = resultCache[trimmed] ?: return null
        if (System.currentTimeMillis() - entry.at > SEARCH_TTL_MS) {
            resultCache.remove(trimmed)
            return null
        }
        return entry.results
    }

    private fun cache(trimmed: String, results: List<AppEntity>) {
        resultCache[trimmed] = CachedSearch(System.currentTimeMillis(), results)
        while (resultCache.size > CACHE_MAX_ENTRIES) {
            resultCache.remove(resultCache.keys.first())
        }
    }

    private fun search(value: String) = flow {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            emit(SearchState())
            return@flow
        }
        cached(trimmed)?.let { results ->
            emit(SearchState(results = results))
            return@flow
        }
        emit(SearchState(loading = true))
        ApporaLog.d("DISCOVER", "searching \"$trimmed\"")
        try {
            val numeric = trimmed.toLongOrNull()
            val results = if (numeric != null) {
                listOfNotNull(container.appRepository.details(numeric))
            } else {
                container.appRepository.search(trimmed, 30)
            }
            ApporaLog.i("DISCOVER", "search \"$trimmed\" → ${results.size} result(s)")
            cache(trimmed, results)
            emit(SearchState(results = results))
        } catch (cancellation: CancellationException) {
            // A cancelled search (typing again, pressing Enter, leaving the
            // tab) must stay cancelled — swallowing the cancellation and
            // emitting afterwards used to break the pipeline.
            throw cancellation
        } catch (error: ApporaException) {
            ApporaLog.w("DISCOVER", "search \"$trimmed\" failed: ${error.kind} · ${error.message}")
            emit(SearchState(error = error))
        } catch (error: Exception) {
            ApporaLog.e("DISCOVER", "search \"$trimmed\" failed", error)
            emit(SearchState(error = ApporaException.fromEngine(error.message ?: "Search failed")))
        }
    }

    private companion object {
        /** How long a result set counts as fresh enough to be reused. */
        private const val SEARCH_TTL_MS = 5 * 60_000L

        /** How many different queries keep their results. */
        private const val CACHE_MAX_ENTRIES = 12
    }
}
