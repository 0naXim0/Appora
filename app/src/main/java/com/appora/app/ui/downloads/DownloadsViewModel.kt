package com.appora.app.ui.downloads

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.data.db.DownloadEntity
import com.appora.app.data.engine.TransferRateEstimator
import com.appora.app.data.repo.DownloadRepository
import com.appora.app.di.AppContainer
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DownloadsTab { ACTIVE, COMPLETED, FAILED }

data class DownloadsUiState(
    val tab: DownloadsTab = DownloadsTab.ACTIVE,
    val active: List<DownloadEntity> = emptyList(),
    val completed: List<DownloadEntity> = emptyList(),
    val failed: List<DownloadEntity> = emptyList(),
    /** Real file size of a finished package, by its location in the Library. */
    val librarySizes: Map<String, Long> = emptyMap(),
    /** The user allowed downloads over mobile data. */
    val mobileDataAllowed: Boolean = true,
    /** The current network is metered (mobile data or a hotspot). */
    val metered: Boolean = false,
    val busyIds: Set<String> = emptySet(),
    /** Transfer rate in bytes per second of the running downloads, by row id. */
    val rates: Map<String, Double> = emptyMap(),
    val message: String? = null
) {
    /** The size measured from the saved file; the downloaded byte count when the file is not in the Library. */
    fun sizeOf(download: DownloadEntity): Long =
        download.filePath?.let { librarySizes[it] } ?: download.totalBytes

    /** True while a queued download waits because mobile data is off and the network is metered. */
    fun waitingForWifi(download: DownloadEntity): Boolean =
        download.status == DownloadRepository.STATUS_QUEUED && !mobileDataAllowed && metered
}

class DownloadsViewModel(private val container: AppContainer) : ViewModel() {

    private val tab = MutableStateFlow(DownloadsTab.ACTIVE)
    private val busy = MutableStateFlow<Set<String>>(emptySet())
    private val message = MutableStateFlow<String?>(null)

    /** Byte counters of the running downloads, sampled for the transfer rate. */
    private val rateEstimators = mutableMapOf<String, TransferRateEstimator>()

    /**
     * Whether the current network is metered. It only matters for the
     * "Waiting for Wi-Fi" label of queued downloads; the download workers
     * decide for themselves when they may run.
     */
    private val metered = callbackFlow {
        val manager = container.context.getSystemService(ConnectivityManager::class.java)
        if (manager == null) {
            trySend(false)
            close()
            return@callbackFlow
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                trySend(!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
            }
        }
        trySend(manager.isActiveNetworkMetered)
        manager.registerDefaultNetworkCallback(callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.distinctUntilChanged()

    init {
        // Self-healing: rows left QUEUED/RUNNING by a previous crash get their
        // worker re-scheduled the moment the user opens this screen, so a
        // recovery from a crash never leaves a download frozen at 0%.
        viewModelScope.launch {
            runCatching { container.downloadRepository.reconcileOrphans() }
        }
    }

    val uiState: StateFlow<DownloadsUiState> = combine(
        tab,
        container.downloadRepository.active,
        container.downloadRepository.completed,
        container.downloadRepository.failed,
        busy
    ) { selected, active, completed, failed, busyIds ->
        DownloadsUiState(
            tab = selected,
            active = active,
            completed = completed,
            failed = failed,
            busyIds = busyIds
        )
    }.combine(container.libraryRepository.items) { state, library ->
        state.copy(
            librarySizes = library
                .filter { it.sizeBytes > 0 && it.filePath.isNotBlank() }
                .associate { it.filePath to it.sizeBytes }
        )
    }.combine(message) { state, msg ->
        state.copy(message = msg)
    }.combine(container.settingsRepository.settings) { state, settings ->
        state.copy(mobileDataAllowed = settings.mobileData)
    }.combine(metered) { state, isMetered ->
        state.copy(metered = isMetered)
    }.map { state -> state.copy(rates = transferRates(state)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DownloadsUiState())

    /**
     * Transfer rate of every running download, from the byte counts that
     * arrived over the last seconds. A row that is not running (or whose
     * bytes went back) starts over.
     */
    private fun transferRates(state: DownloadsUiState): Map<String, Double> {
        val now = SystemClock.elapsedRealtime()
        val running = state.active.filter { it.status == DownloadRepository.STATUS_RUNNING }
        rateEstimators.keys.retainAll(running.map { it.id }.toSet())
        val rates = mutableMapOf<String, Double>()
        running.forEach { row ->
            val rate = rateEstimators.getOrPut(row.id) { TransferRateEstimator() }
                .update(row.bytesDownloaded, now)
            if (rate != null) rates[row.id] = rate
        }
        return rates
    }

    fun setTab(value: DownloadsTab) {
        tab.value = value
    }

    fun pause(id: String) = launch(id) { container.downloadRepository.pause(id) }
    fun resume(id: String) = launch(id) { container.downloadRepository.resume(id) }
    fun retry(id: String) = launch(id) { container.downloadRepository.retry(id) }
    fun cancel(id: String) = launch(id) { container.downloadRepository.cancel(id) }
    fun remove(id: String) = launch(id) { container.downloadRepository.remove(id) }

    fun clearCompleted() {
        viewModelScope.launch {
            container.downloadRepository.clearFinished()
            message.value = "Cleared finished downloads"
        }
    }

    fun consumeMessage() {
        message.value = null
    }

    private fun launch(id: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            busy.update { it + id }
            try {
                block()
            } finally {
                busy.update { it - id }
            }
        }
    }
}
