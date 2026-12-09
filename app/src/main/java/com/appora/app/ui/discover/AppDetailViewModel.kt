package com.appora.app.ui.discover

import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.Add
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.data.db.AppEntity
import com.appora.app.data.db.DownloadEntity
import com.appora.app.data.db.OperationEntity
import com.appora.app.data.db.VersionEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.work.AcquireQueue
import com.appora.app.di.AppContainer
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.domain.Platforms
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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

data class AppDetailUiState(
    val app: AppEntity? = null,
    val versions: List<VersionEntity> = emptyList(),
    val loading: Boolean = true,
    val versionsLoading: Boolean = false,
    val versionProgress: String? = null,
    /** True while this app is waiting in the acquisition queue or being acquired. */
    val acquiring: Boolean = false,
    val owned: Boolean = false,
    val message: String? = null,
    val error: ApporaException? = null,
    /** The queued, running or paused download of this app for the active account. */
    val activeDownload: DownloadEntity? = null
)

/** The database state of the screen, all of it tied to the active account. */
private data class LiveState(
    val app: AppEntity? = null,
    val versions: List<VersionEntity> = emptyList(),
    val owned: Boolean = false,
    val activeDownload: DownloadEntity? = null,
    val acquire: OperationEntity? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class AppDetailViewModel(
    private val container: AppContainer,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val trackId: Long = savedStateHandle.get<String>("trackId")?.toLongOrNull() ?: 0L

    private val local = MutableStateFlow(
        AppDetailUiState(loading = true)
    )

    private val accountFlow = container.accountRepository.activeAccount

    private val ownedFlow = accountFlow.flatMapLatest { account ->
        if (account == null) {
            flowOf(false)
        } else {
            container.appRepository.observeOwned(account.id)
                .map { purchases -> purchases.any { it.trackId == trackId } }
        }
    }

    /**
     * The queued, running or paused download of THIS app for the CURRENT
     * account. It is read per account, so the Download button shows the live
     * progress pill as soon as the download is enqueued.
     */
    private val activeDownloadFlow = accountFlow.flatMapLatest { account ->
        if (account == null) flowOf(null) else container.downloadRepository.activeForApp(account.id, trackId)
    }

    /** The newest acquisition row of this app for the current account. */
    private val acquireFlow: Flow<OperationEntity?> = accountFlow.flatMapLatest { account ->
        if (account == null) flowOf(null) else container.acquireQueue.observeLatestAcquire(account.id, trackId)
    }

    val uiState: StateFlow<AppDetailUiState> = combine(
        container.appRepository.observeApp(trackId),
        container.appRepository.observeVersions(trackId),
        ownedFlow,
        activeDownloadFlow,
        acquireFlow
    ) { app, versions, owned, activeDownload, acquire ->
        LiveState(app = app, versions = versions, owned = owned, activeDownload = activeDownload, acquire = acquire)
    }.combine(local) { live, state ->
        val acquiring = live.acquire?.status == AcquireQueue.STATUS_PENDING ||
            live.acquire?.status == AcquireQueue.STATUS_RUNNING
        state.copy(
            app = live.app,
            versions = live.versions,
            owned = live.owned,
            activeDownload = live.activeDownload,
            acquiring = acquiring
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), local.value)

    /** The acquisition row whose outcome was last shown, so it is reported once. */
    private var reportedAcquireId: String? = null

    init {
        load()
        // The acquisition runs in the background queue; its outcome is shown
        // here when the row finishes.
        viewModelScope.launch {
            acquireFlow.collect { row ->
                if (row == null || row.id == reportedAcquireId) return@collect
                when (row.status) {
                    AcquireQueue.STATUS_SUCCESS -> {
                        reportedAcquireId = row.id
                        val message = if (row.message == "Already owned") {
                            "Already in your purchase history — Apple confirmed the license."
                        } else {
                            "Added to your purchase history. You can now download it on any iOS device signed in with this Apple Account."
                        }
                        local.update { it.copy(message = message) }
                    }

                    AcquireQueue.STATUS_FAILED -> {
                        reportedAcquireId = row.id
                        local.update { it.copy(error = ApporaException(ErrorKind.ENGINE, row.message)) }
                    }
                }
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            local.update { it.copy(loading = true, error = null) }
            try {
                val details = container.appRepository.details(trackId)
                if (details == null) {
                    throw ApporaException(ErrorKind.ENGINE, "Apple did not return this app")
                }
                container.appRepository.enrich(details)
                local.update { it.copy(loading = false) }
            } catch (error: ApporaException) {
                local.update { it.copy(loading = false, error = error) }
            }
        }
    }

    /** Loads the version list of the app when it is not in the database yet. */
    fun loadVersions() {
        if (local.value.versionsLoading) return
        viewModelScope.launch {
            local.update { it.copy(versionsLoading = true, versionProgress = "0/0", error = null) }
            try {
                container.appRepository.versions(trackId, "iphone")
                local.update { it.copy(versionsLoading = false, versionProgress = null) }
                viewModelScope.launch {
                    runCatching {
                        container.appRepository.ensureVersionMetadata(trackId, "iphone") { done, total ->
                            local.update { it.copy(versionProgress = "$done/$total") }
                        }
                    }
                    local.update { it.copy(versionProgress = null) }
                }
            } catch (error: ApporaException) {
                local.update { it.copy(versionsLoading = false, versionProgress = null, error = error) }
            }
        }
    }

    /**
     * Queues the license acquisition in the durable background queue. The
     * button shows the waiting state at once and the result arrives through
     * [acquireFlow].
     */
    fun acquire() {
        if (uiState.value.acquiring) return
        val app = uiState.value.app ?: return
        viewModelScope.launch {
            try {
                val account = container.accountRepository.activeAccount()
                    ?: throw ApporaException(ErrorKind.AUTH, "Add an Apple Account first")
                container.acquireQueue.enqueue(account.id, app, null)
                local.update { it.copy(error = null) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApporaException) {
                local.update { it.copy(error = error) }
            } catch (error: Exception) {
                local.update {
                    it.copy(error = ApporaException(ErrorKind.UNKNOWN, error.message ?: "Acquire failed"))
                }
            }
        }
    }

    fun downloadLatest() {
        val app = uiState.value.app ?: return
        download(app.version, null, app.version)
    }

    fun downloadVersion(version: VersionEntity) {
        download(version.version.ifBlank { version.versionId }, version.versionId, version.version)
    }

    /**
     * Download only moves the package; it never acquires a license and never
     * touches the purchase history (that is the Acquire button's job).
     *
     * The app and the account are read when the tap is handled — from
     * [uiState], the combined state, never from a copy captured earlier —
     * and the download is enqueued immediately through the download
     * repository. Apple is the license authority: if the account does not own
     * the app, the engine fails that row with Apple's own license error,
     * which is shown on the row in Downloads.
     */
    private fun download(appVersion: String, versionId: String?, label: String?) {
        if (uiState.value.app == null) {
            local.update { it.copy(error = ApporaException(ErrorKind.ENGINE, "App details are still loading")) }
            return
        }
        viewModelScope.launch {
            try {
                val account = container.accountRepository.activeAccount()
                    ?: throw ApporaException(ErrorKind.AUTH, "Add an Apple Account first")
                val app = uiState.value.app
                    ?: throw ApporaException(ErrorKind.ENGINE, "App details are still loading")

                val id = container.downloadRepository.enqueue(
                    accountId = account.id,
                    app = app,
                    versionId = versionId,
                    versionLabel = label ?: appVersion,
                    platform = Platforms.forDownload(app.platforms)
                )
                ApporaLog.i(
                    "DOWNLOAD",
                    "queued app=${app.trackId} version=${label ?: "latest"} id=$id"
                )
                local.update {
                    it.copy(
                        message = "Download starting · ${app.name} — live in the Downloads tab"
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApporaException) {
                ApporaLog.e("DOWNLOAD", "queue failed for trackId $trackId", error)
                local.update { it.copy(error = error) }
            } catch (error: Exception) {
                ApporaLog.e("DOWNLOAD", "queue failed for trackId $trackId", error)
                local.update {
                    it.copy(error = ApporaException(ErrorKind.UNKNOWN, error.message ?: "Download failed"))
                }
            }
        }
    }

    /** Cancels the in-flight download for this app and removes partial files. */
    fun cancelActiveDownload() {
        val active = uiState.value.activeDownload ?: return
        viewModelScope.launch {
            ApporaLog.i("DOWNLOAD", "user cancelled ${active.id} app=${active.appName}")
            container.downloadRepository.cancel(active.id)
            local.update { it.copy(message = "Download cancelled") }
        }
    }

    fun consumeMessage() {
        local.update { it.copy(message = null) }
    }

    fun consumeError() {
        local.update { it.copy(error = null) }
    }
}
