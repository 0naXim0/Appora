package com.appora.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.data.db.AccountEntity
import com.appora.app.data.db.DownloadEntity
import com.appora.app.di.AppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val account: AccountEntity? = null,
    val accountCount: Int = 0,
    val activeDownloads: List<DownloadEntity> = emptyList(),
    val recentDownloads: List<DownloadEntity> = emptyList(),
    val refreshing: Boolean = false,
    val message: String? = null
)

class HomeViewModel(private val container: AppContainer) : ViewModel() {

    private val refreshing = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)

    val uiState: StateFlow<HomeUiState> = combine(
        container.accountRepository.activeAccount,
        container.accountRepository.accounts,
        container.downloadRepository.active,
        container.downloadRepository.completed
    ) { account, accounts, active, completed ->
        HomeUiState(
            account = account,
            accountCount = accounts.size,
            activeDownloads = active.take(3),
            recentDownloads = completed.take(3)
        )
    }.combine(refreshing) { state, isRefreshing ->
        state.copy(refreshing = isRefreshing)
    }.combine(message) { state, msg ->
        state.copy(message = msg)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            refreshing.value = true
            val account = container.accountRepository.activeAccount()
            if (account != null) {
                runCatching { container.accountRepository.refresh(account.id) }
            }
            refreshing.value = false
        }
    }

    fun consumeMessage() {
        message.value = null
    }
}
