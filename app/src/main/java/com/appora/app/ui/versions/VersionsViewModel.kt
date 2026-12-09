package com.appora.app.ui.versions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.appora.app.data.db.AppEntity
import com.appora.app.data.db.VersionEntity
import com.appora.app.di.AppContainer
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VersionsUiState(
    val trackId: Long = 0L,
    val appName: String = "",
    val versions: List<VersionEntity> = emptyList(),
    val loading: Boolean = true,
    val resolving: Boolean = false,
    val resolved: Int = 0,
    val total: Int = 0,
    val selected: Set<String> = emptySet(),
    val busy: Boolean = false,
    val message: String? = null,
    val error: ApporaException? = null,
    val batchMode: Boolean = false,
    val queue: List<Long> = emptyList(),
    val queueIndex: Int = 0,
    val batchDone: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class VersionsViewModel(
    private val container: AppContainer,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val ids: List<Long> = savedStateHandle.get<String>("ids")
        ?.split(',')
        ?.mapNotNull { it.trim().toLongOrNull() }
        ?.distinct()
        .orEmpty()

    private val singleId: Long = savedStateHandle.get<String>("trackId")?.toLongOrNull() ?: 0L
    private val queue: List<Long> = ids.ifEmpty { listOf(singleId) }

    private val state = MutableStateFlow(
        VersionsUiState(
            batchMode = queue.size > 1,
            queue = queue,
            trackId = queue.firstOrNull() ?: 0L
        )
    )

    // The live version list for the app currently on screen. The repository
    // writes each row's metadata as it resolves, and this Room flow re-emits,
    // so the screen fills in progressively instead of showing an endless
    // spinner for minutes (the 1.4.0 "Choose version" failure).
    private val versionsFlow = state
        .flatMapLatest { current ->
            if (current.trackId == 0L) flowOf(emptyList())
            else container.appRepository.observeVersions(current.trackId)
        }

    val uiState: StateFlow<VersionsUiState> = combine(state, versionsFlow) { s, versions ->
        s.copy(versions = versions)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), state.value)

    init {
        loadCurrent()
    }

    fun loadCurrent() {
        val trackId = queue.getOrNull(state.value.queueIndex) ?: return
        viewModelScope.launch {
            state.update {
                it.copy(
                    trackId = trackId,
                    loading = true,
                    selected = emptySet(),
                    error = null,
                    resolved = 0,
                    total = 0
                )
            }
            val app = container.appRepository.details(trackId)
                ?: container.appRepository.cachedApp(trackId)
            state.update { it.copy(appName = app?.name ?: "App $trackId") }
            try {
                // Phase 1: fast — only the version ID list. The screen renders
                // as soon as this returns.
                container.appRepository.versions(trackId, "iphone")
                state.update { it.copy(loading = false, total = 0) }

                // Phase 2: metadata fills the rows in the background; failures
                // are per-row and never fatal for the screen.
                state.update { it.copy(resolving = true) }
                runCatching {
                    container.appRepository.ensureVersionMetadata(trackId, "iphone") { done, total ->
                        state.update { it.copy(resolved = done, total = total) }
                    }
                }
                state.update { it.copy(resolving = false) }
            } catch (error: ApporaException) {
                state.update { it.copy(loading = false, resolving = false, error = error) }
            }
        }
    }

    fun toggle(versionId: String) {
        state.update { current ->
            val selected = if (versionId in current.selected) {
                current.selected - versionId
            } else {
                current.selected + versionId
            }
            current.copy(selected = selected)
        }
    }

    fun selectAll() {
        state.update { it.copy(selected = it.versions.map { v -> v.versionId }.toSet()) }
    }

    fun clearSelection() {
        state.update { it.copy(selected = emptySet()) }
    }

    fun downloadSelected() {
        if (state.value.busy) return
        viewModelScope.launch {
            state.update { it.copy(busy = true, error = null) }
            try {
                val account = container.accountRepository.activeAccount()
                    ?: throw ApporaException(ErrorKind.AUTH, "Add an Apple Account first")
                val trackId = state.value.trackId
                val app = container.appRepository.details(trackId) ?: fallbackApp(trackId)
                var queued = 0
                state.value.selected.forEach { versionId ->
                    val version = state.value.versions.firstOrNull { it.versionId == versionId }
                    container.downloadRepository.enqueue(
                        accountId = account.id,
                        app = app,
                        versionId = versionId,
                        versionLabel = version?.version?.ifBlank { null } ?: versionId
                    )
                    queued++
                }
                val isBatch = state.value.batchMode
                val hasMore = state.value.queueIndex < queue.lastIndex
                state.update {
                    it.copy(
                        busy = false,
                        selected = emptySet(),
                        message = "Queued $queued download${if (queued == 1) "" else "s"}",
                        batchDone = isBatch && !hasMore
                    )
                }
                if (isBatch && hasMore) {
                    state.update { it.copy(queueIndex = it.queueIndex + 1) }
                    loadCurrent()
                }
            } catch (error: ApporaException) {
                state.update { it.copy(busy = false, error = error) }
            }
        }
    }

    fun skipCurrent() {
        if (!state.value.batchMode) return
        val hasMore = state.value.queueIndex < queue.lastIndex
        if (hasMore) {
            state.update { it.copy(queueIndex = it.queueIndex + 1) }
            loadCurrent()
        } else {
            state.update { it.copy(batchDone = true) }
        }
    }

    fun retry() {
        state.update { it.copy(error = null) }
        loadCurrent()
    }

    fun consumeMessage() {
        state.update { it.copy(message = null) }
    }

    fun consumeError() {
        state.update { it.copy(error = null) }
    }

    private fun fallbackApp(trackId: Long): AppEntity = AppEntity(
        trackId = trackId,
        bundleId = "",
        name = state.value.appName.ifBlank { "App $trackId" },
        developer = "",
        description = "",
        artworkUrl = "",
        artworkUrlLarge = "",
        version = "",
        price = 0.0,
        currency = "",
        platforms = listOf("iphone"),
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
