package com.appora.app.ui.settings

import android.net.Uri
import android.os.StatFs
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.data.db.AccountEntity
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.debug.DiagnosticsBundle
import com.appora.app.data.engine.EngineDiagnostic
import com.appora.app.data.repo.AppSettings
import com.appora.app.data.repo.DownloadFolderInfo
import com.appora.app.data.repo.ThemeMode
import com.appora.app.data.repo.ThemePalette
import com.appora.app.di.AppContainer
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val downloadFolder: DownloadFolderInfo = DownloadFolderInfo(),
    val engine: EngineDiagnostic? = null,
    val diagnosing: Boolean = false,
    val busy: Boolean = false,
    val libraryCount: Int = 0,
    val libraryBytes: Long = 0,
    val storageFree: Long = 0L,
    val accounts: List<AccountEntity> = emptyList(),
    val activeAccount: AccountEntity? = null,
    val message: String? = null
)

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    private val local = MutableStateFlow(SettingsUiState())
    private val engine = MutableStateFlow<EngineDiagnostic?>(null)

    private val stats = container.libraryRepository.items
        .map { items -> items.size to items.sumOf { it.sizeBytes } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0 to 0L)

    private val accounts = container.accountRepository.accounts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val activeAccount = container.accountRepository.activeAccount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val uiState: StateFlow<SettingsUiState> = combine(
        combine(
            container.settingsRepository.settings,
            container.downloadRepository.downloadFolder
        ) { settings, folder -> settings to folder },
        local,
        engine,
        stats,
        combine(accounts, activeAccount) { list, active -> list to active }
    ) { (settings, folder), state, diagnostic, (count, bytes), (accountList, account) ->
        state.copy(
            settings = settings,
            downloadFolder = folder,
            engine = diagnostic,
            libraryCount = count,
            libraryBytes = bytes,
            storageFree = availableBytes(),
            accounts = accountList,
            activeAccount = account
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    init {
        runDiagnostics()
    }

    /** Makes the folder chosen in the system picker the download folder. */
    fun pickDownloadFolder(uri: Uri) {
        viewModelScope.launch {
            val kept = try {
                container.downloadRepository.setDownloadFolder(uri)
            } catch (error: Exception) {
                com.appora.app.data.debug.ApporaLog.e("SETTINGS", "could not adopt the download folder", error)
                false
            }
            local.update {
                it.copy(
                    message = if (kept) {
                        "Downloads will be saved to the chosen folder"
                    } else {
                        "Appora could not keep access to that folder. Choose another folder."
                    }
                )
            }
        }
    }

    /** Saves downloads to the device's Download folder again. */
    fun resetDownloadFolder() {
        viewModelScope.launch {
            container.downloadRepository.resetDownloadFolder()
            local.update { it.copy(message = "Downloads will be saved to Download/Appora") }
        }
    }

    /** Switches the active Apple Account (used from the Settings account section). */
    fun switchAccount(accountId: String) {
        viewModelScope.launch {
            try {
                container.accountRepository.switchTo(accountId)
                val account = container.accountRepository.account(accountId)
                local.update { it.copy(message = "Switched to ${account?.email ?: "account"}") }
            } catch (error: Exception) {
                local.update { it.copy(message = error.message ?: "Could not switch account") }
            }
        }
    }

    /** Removes an account's local session from this device. */
    fun removeAccount(accountId: String) {
        viewModelScope.launch {
            try {
                val account = container.accountRepository.account(accountId)
                container.accountRepository.signOut(accountId)
                local.update { it.copy(message = "Removed ${account?.email ?: "account"}") }
            } catch (error: Exception) {
                local.update { it.copy(message = error.message ?: "Could not remove account") }
            }
        }
    }

    fun setTheme(value: ThemeMode) {
        viewModelScope.launch { container.settingsRepository.setTheme(value) }
    }

    fun setPalette(value: ThemePalette) {
        viewModelScope.launch { container.settingsRepository.setPalette(value) }
    }

    fun setDynamicColor(value: Boolean) {
        viewModelScope.launch { container.settingsRepository.setDynamicColor(value) }
    }

    fun setParallelism(value: Int) {
        viewModelScope.launch { container.settingsRepository.setParallelism(value) }
    }

    fun setProxy(value: String) {
        viewModelScope.launch {
            container.settingsRepository.setProxy(value)
            container.engine.proxy = value
        }
    }

    fun setSimultaneous(value: Int) {
        viewModelScope.launch { container.settingsRepository.setSimultaneousDownloads(value) }
    }

    fun setMobileData(value: Boolean) {
        viewModelScope.launch { container.settingsRepository.setMobileData(value) }
    }

    fun setNotifications(value: Boolean) {
        viewModelScope.launch { container.settingsRepository.setNotifications(value) }
    }

    fun runDiagnostics() {
        if (local.value.diagnosing) return
        viewModelScope.launch {
            local.update { it.copy(diagnosing = true) }
            engine.value = container.engine.diagnose()
            local.update { it.copy(diagnosing = false) }
        }
    }

    /**
     * Builds the shareable diagnostics bundle (app log + engine state +
     * crash reports + logcat). The file is handed back through [onReady];
     * failures surface as a message so the user knows why nothing shared.
     */
    fun buildDiagnosticsBundle(onReady: (java.io.File) -> Unit) {
        viewModelScope.launch {
            local.update { it.copy(busy = true) }
            try {
                val file = DiagnosticsBundle.build(container.context, container)
                local.update { it.copy(busy = false) }
                onReady(file)
            } catch (error: kotlinx.coroutines.CancellationException) {
                local.update { it.copy(busy = false) }
                throw error
            } catch (error: Exception) {
                com.appora.app.data.debug.ApporaLog.e("DIAG", "failed to build diagnostics bundle", error)
                local.update {
                    it.copy(busy = false, message = "Could not build the log bundle: ${error.message}")
                }
            }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            local.update { it.copy(busy = true) }
            container.clearEngineCache()
            local.update { it.copy(busy = false, message = "Engine cache cleared") }
        }
    }

    fun wipeAll() {
        viewModelScope.launch {
            local.update { it.copy(busy = true) }
            container.wipeAll()
            local.update { it.copy(busy = false, message = "All local data erased") }
        }
    }

    fun consumeMessage() {
        local.update { it.copy(message = null) }
    }

    private fun availableBytes(): Long = runCatching {
        StatFs(container.context.filesDir.path).availableBytes
    }.getOrDefault(0L)
}
