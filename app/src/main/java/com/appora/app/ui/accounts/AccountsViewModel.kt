package com.appora.app.ui.accounts

import androidx.compose.foundation.background
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.appora.app.data.db.AccountEntity
import com.appora.app.data.engine.EngineDiagnostic
import com.appora.app.data.repo.AccountAuthResult
import com.appora.app.data.repo.SignInSession
import com.appora.app.data.repo.TwoFactorRequest
import com.appora.app.di.AppContainer
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.ui.theme.Success
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AccountsUiState(
    val accounts: List<AccountEntity> = emptyList(),
    val active: AccountEntity? = null,
    /** The sign-in running right now, with the engine's progress; null when none runs. */
    val signIn: SignInSession? = null,
    /** The sign-in waiting for its two-factor code; null when none waits. */
    val twoFactor: TwoFactorRequest? = null,
    val needsComponentBootstrap: Boolean = false,
    val message: String? = null,
    val error: ApporaException? = null,
    val diagnostics: EngineDiagnostic? = null,
    val diagnosing: Boolean = false
)

class AccountsViewModel(private val container: AppContainer) : ViewModel() {

    private val local = MutableStateFlow(AccountsUiState())
    private val repository = container.accountRepository

    init {
        viewModelScope.launch {
            val ready = withContext(Dispatchers.IO) { container.engine.sapAssetsReady() }
            local.update { it.copy(needsComponentBootstrap = !ready) }
        }
        // The sign-in belongs to the app, not to this screen. When one ends
        // while this screen is closed, its result is waiting here and is
        // shown once when the screen opens again.
        viewModelScope.launch {
            repository.signInOutcome.collect { outcome ->
                if (outcome == null) return@collect
                local.update { state ->
                    when (outcome) {
                        is AccountAuthResult.Success ->
                            state.copy(message = "Connected ${outcome.account.email}")

                        // A second request for a code means the code that was
                        // sent was rejected.
                        is AccountAuthResult.NeedsTwoFactor -> state.copy(
                            error = ApporaException(
                                ErrorKind.AUTH,
                                "That verification code was rejected. Try a fresh code."
                            )
                        )

                        is AccountAuthResult.Failure -> state.copy(error = outcome.error)
                    }
                }
                repository.consumeSignInOutcome()
            }
        }
    }

    val uiState: StateFlow<AccountsUiState> = combine(
        repository.accounts,
        repository.activeAccount,
        repository.signInSession,
        repository.twoFactorRequest,
        local
    ) { accounts, active, signIn, twoFactor, state ->
        state.copy(accounts = accounts, active = active, signIn = signIn, twoFactor = twoFactor)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountsUiState())

    fun addAccount(email: String, password: String) {
        local.update { it.copy(error = null, message = null) }
        repository.startSignIn(email.trim(), password)
    }

    fun submitTwoFactor(code: String) {
        local.update { it.copy(error = null) }
        repository.submitTwoFactor(code.trim())
    }

    /** Stops the running sign-in, or the request waiting for a two-factor code. */
    fun cancelSignIn() {
        repository.cancelSignIn()
        local.update { it.copy(message = "Sign-in cancelled", error = null) }
    }

    /**
     * Switching is a single local row update, so it is instant on any device;
     * every account keeps its own isolated engine state directory. The new
     * account's purchase history is re-synced in the background by the
     * container when its sync is missing or stale, so owned/Acquired badges
     * across the app follow the switch.
     */
    fun switchTo(accountId: String) {
        viewModelScope.launch {
            container.accountRepository.switchTo(accountId)
            val account = container.accountRepository.account(accountId)
            local.update {
                it.copy(message = account?.let { a -> "Switched to ${a.name}" } ?: "Switched account")
            }
        }
    }

    fun signOut(accountId: String) {
        viewModelScope.launch {
            container.accountRepository.signOut(accountId)
            local.update { it.copy(message = "Signed out") }
        }
    }

    fun refresh(accountId: String) {
        viewModelScope.launch { container.accountRepository.refresh(accountId) }
    }

    fun diagnose() {
        if (local.value.diagnosing) return
        viewModelScope.launch {
            local.update { it.copy(diagnosing = true) }
            val diagnostic = container.engine.diagnose()
            local.update { it.copy(diagnosing = false, diagnostics = diagnostic) }
        }
    }

    fun consumeMessage() {
        local.update { it.copy(message = null) }
    }

    fun consumeError() {
        local.update { it.copy(error = null) }
    }
}
