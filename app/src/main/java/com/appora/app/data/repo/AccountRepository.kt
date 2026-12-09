package com.appora.app.data.repo

import android.content.Context
import androidx.compose.foundation.layout.size
import com.appora.app.data.db.AccountDao
import com.appora.app.data.db.AccountEntity
import com.appora.app.data.db.ActivityDao
import com.appora.app.data.db.ActivityEntity
import com.appora.app.data.engine.EngineAuthResult
import com.appora.app.data.engine.IpatoolEngine
import com.appora.app.data.engine.SetupProgress
import com.appora.app.data.engine.SetupStage
import com.appora.app.data.security.KeystorePassphraseStore
import com.appora.app.domain.ApporaException
import com.appora.app.domain.ErrorKind
import com.appora.app.ui.theme.Success
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

sealed interface AccountAuthResult {
    data class Success(val account: AccountEntity) : AccountAuthResult
    data class NeedsTwoFactor(val accountId: String) : AccountAuthResult
    data class Failure(val error: ApporaException) : AccountAuthResult
}

/**
 * The sign-in that is running right now, whatever screen is in front. It
 * lives in the app process, not in a screen: leaving the Accounts screen
 * during the one-time component download must not cancel the sign-in.
 */
data class SignInSession(
    /** Identifies this attempt, so a progress line of a cancelled attempt can never update a newer one. */
    val id: String,
    val email: String,
    val startedAt: Long,
    /** When the engine last reported something; a long silence is shown as a stall. */
    val lastUpdateAt: Long,
    val progress: SetupProgress? = null
)

/** Apple accepted the password and is waiting for a two-factor code. */
data class TwoFactorRequest(val accountId: String, val email: String)

class AccountRepository(
    private val context: Context,
    private val accountDao: AccountDao,
    private val activityDao: ActivityDao,
    private val engine: IpatoolEngine,
    private val vault: KeystorePassphraseStore
) {

    // ---- Sign-in session ---------------------------------------------------
    // One sign-in at a time, owned by the app. Screens only observe it.

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val session = MutableStateFlow<SignInSession?>(null)
    private val pending = MutableStateFlow<TwoFactorRequest?>(null)
    private val lastOutcome = MutableStateFlow<AccountAuthResult?>(null)
    private var signInJob: Job? = null

    /** Password of the sign-in that is waiting for its two-factor code. Kept in memory only. */
    private var pendingPassword: String? = null

    /** The running sign-in, or null when none is running. */
    val signInSession: StateFlow<SignInSession?> = session.asStateFlow()

    /** The sign-in waiting for a two-factor code, or null. */
    val twoFactorRequest: StateFlow<TwoFactorRequest?> = pending.asStateFlow()

    /** The result of the last finished sign-in, until the UI shows it. */
    val signInOutcome: StateFlow<AccountAuthResult?> = lastOutcome.asStateFlow()

    /** True while a sign-in is running or waiting for its two-factor code. */
    fun isSigningIn(): Boolean = session.value != null || pending.value != null

    /**
     * Starts a sign-in. Returns false when one is already running or waiting
     * for a code, in which case nothing changes.
     */
    fun startSignIn(email: String, password: String): Boolean {
        if (isSigningIn()) return false
        // Kept for the two-factor step, which signs in again with the code.
        pendingPassword = password
        lastOutcome.value = null
        beginSession(email = email, isCodeStep = false) { onProgress ->
            addAccount(email, password, onProgress)
        }
        return true
    }

    /** Finishes the waiting sign-in with the two-factor code. False when no sign-in waits for one. */
    fun submitTwoFactor(code: String): Boolean {
        val request = pending.value ?: return false
        val password = pendingPassword ?: run {
            // The code step needs the password again; without it the request
            // cannot be completed, so it is dropped instead of staying stuck.
            cancelSignIn()
            return false
        }
        pending.value = null
        lastOutcome.value = null
        beginSession(email = request.email, isCodeStep = true) { onProgress ->
            completeTwoFactor(request, code, password, onProgress)
        }
        return true
    }

    /** Stops the running sign-in and the engine process behind it. */
    fun cancelSignIn() {
        signInJob?.cancel()
        signInJob = null
        pending.value?.let { cleanup(it.accountId) }
        pending.value = null
        pendingPassword = null
        session.value = null
        lastOutcome.value = null
    }

    /** Hands the last sign-in result over to the UI, which shows it once. */
    fun consumeSignInOutcome() {
        lastOutcome.value = null
    }

    /**
     * Runs one sign-in attempt in the app scope and publishes how it ended.
     * [isCodeStep] marks the second attempt of a two-factor sign-in: when
     * Apple asks for a code again, that means the code it was given was
     * rejected, which the UI must say.
     */
    private fun beginSession(
        email: String,
        isCodeStep: Boolean,
        signIn: suspend (onProgress: (SetupProgress) -> Unit) -> AccountAuthResult
    ) {
        // The engine does not announce the size of the components it fetches.
        // The size of the last bootstrap that completed on this device stands
        // in for it, which turns the byte counter into a real percentage from
        // the second bootstrap on.
        val referenceBytes = engine.lastBootstrapBytes()
        val attemptId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        session.value = SignInSession(
            id = attemptId,
            email = email,
            startedAt = now,
            lastUpdateAt = now
        )
        signInJob = appScope.launch {
            val result = try {
                signIn { progress ->
                    val withTotal = if (
                        progress.stage == SetupStage.FETCHING_COMPONENTS &&
                        progress.totalBytes == 0L &&
                        referenceBytes > 0L
                    ) {
                        progress.copy(totalBytes = maxOf(referenceBytes, progress.transferredBytes))
                    } else {
                        progress
                    }
                    session.update { current ->
                        if (current?.id == attemptId) {
                            current.copy(progress = withTotal, lastUpdateAt = System.currentTimeMillis())
                        } else {
                            current
                        }
                    }
                }
            } catch (cancellation: CancellationException) {
                // Cancelled on purpose: its state was cleared by cancelSignIn.
                throw cancellation
            } catch (error: ApporaException) {
                AccountAuthResult.Failure(error)
            } catch (error: Exception) {
                AccountAuthResult.Failure(
                    ApporaException(ErrorKind.UNKNOWN, error.message ?: "Apple sign-in failed")
                )
            }
            session.update { current -> if (current?.id == attemptId) null else current }
            when (result) {
                is AccountAuthResult.Success -> {
                    pendingPassword = null
                    lastOutcome.value = result
                }

                is AccountAuthResult.NeedsTwoFactor -> {
                    pending.value = TwoFactorRequest(accountId = result.accountId, email = email)
                    if (isCodeStep) lastOutcome.value = result
                }

                is AccountAuthResult.Failure -> {
                    pendingPassword = null
                    lastOutcome.value = result
                }
            }
        }
    }

    fun stateDir(accountId: String): File =
        context.filesDir.resolve("engine/accounts/$accountId")

    val accounts: Flow<List<AccountEntity>> = accountDao.observeAll()
    val activeAccount: Flow<AccountEntity?> = accountDao.observeActive()

    fun passphrase(accountId: String): String? = vault.get(accountId)

    fun stateDirectoryCount(): Int =
        context.filesDir.resolve("engine/accounts").listFiles()?.count { it.isDirectory } ?: 0

    /**
     * Removes engine state directories (session, cookies, and the persisted
     * device identity) that no longer belong to a saved account — for example
     * after an interrupted sign-in. The account id is a UUID, so a directory
     * name can never collide with a legitimate saved account.
     */
    suspend fun pruneOrphanStateDirs() {
        val root = context.filesDir.resolve("engine/accounts")
        val saved = accountDao.getAll().map { it.id }.toSet()
        root.listFiles()?.filter { it.isDirectory && it.name !in saved }?.forEach { dir ->
            dir.deleteRecursively()
            vault.remove(dir.name)
        }
    }

    /**
     * Signs in a new account. The account id, its key and its engine state
     * directory exist for this attempt only: they are removed again when it
     * ends in anything but a saved account or a two-factor request, including
     * when it is cancelled.
     */
    private suspend fun addAccount(
        email: String,
        password: String,
        onProgress: (SetupProgress) -> Unit
    ): AccountAuthResult {
        val accountId = UUID.randomUUID().toString()
        val passphrase = vault.generatePassphrase()
        vault.put(accountId, passphrase)
        val stateDir = stateDir(accountId)
        stateDir.mkdirs()

        val result = try {
            engine.login(stateDir, passphrase, email, password, null, onProgress)
        } catch (cancellation: CancellationException) {
            cleanup(accountId)
            throw cancellation
        }
        return settle(accountId, email, result)
    }

    private suspend fun completeTwoFactor(
        request: TwoFactorRequest,
        code: String,
        password: String,
        onProgress: (SetupProgress) -> Unit
    ): AccountAuthResult {
        // The captured request is the source of truth here. The global
        // `pending` was already cleared by submitTwoFactor, so re-reading it
        // always saw null — and every code submission died with "verification
        // session expired" before the engine was even started, which also
        // deleted the attempt's engine state (the very session the code
        // belonged to) through cleanup(). Captured state, one owner.
        val accountId = request.accountId
        val passphrase = passphrase(accountId)
            ?: return AccountAuthResult.Failure(ApporaException(ErrorKind.AUTH, "Missing account key"))

        val result = try {
            engine.login(stateDir(accountId), passphrase, request.email, password, code, onProgress)
        } catch (cancellation: CancellationException) {
            cleanup(accountId)
            throw cancellation
        }
        return settle(accountId, request.email, result, isCodeStep = true)
    }

    /** Turns the engine's verdict into the account outcome, dropping the attempt's leftovers on failure. */
    private suspend fun settle(
        accountId: String,
        email: String,
        result: EngineAuthResult,
        isCodeStep: Boolean = false
    ): AccountAuthResult = when (result) {
        is EngineAuthResult.NeedsTwoFactor -> AccountAuthResult.NeedsTwoFactor(accountId)

        is EngineAuthResult.Success -> AccountAuthResult.Success(
            finalizeAccount(
                accountId,
                result.email.ifBlank { email },
                result.name,
                result.storefront
            )
        )

        is EngineAuthResult.Failure -> {
            if (isCodeStep && isRejectedCode(result.error.message)) {
                // Apple rejected the code but the attempt is still alive:
                // keep its engine session, key and password, and ask for a
                // fresh code instead of making the user start all over.
                AccountAuthResult.NeedsTwoFactor(accountId)
            } else {
                cleanup(accountId)
                AccountAuthResult.Failure(result.error)
            }
        }
    }

    companion object {
        const val STATUS_CONNECTED = "CONNECTED"
        const val STATUS_NEEDS_AUTH = "NEEDS_AUTH"
        private val PALETTE = listOf(
            "#5B6CFF", "#8B5CF6", "#0EA5E9", "#10B981",
            "#F59E0B", "#EF4444", "#EC4899", "#14B8A6"
        )

        /**
         * True for engine verdicts that mean "the code was wrong, Apple is
         * still waiting" (the engine words it as "try a fresh 2FA code").
         * These are recoverable: the same attempt can continue with another
         * code — its session, key and password are all still valid.
         */
        internal fun isRejectedCode(text: String?): Boolean {
            val value = text.orEmpty()
            if (value.contains("fresh 2FA code", ignoreCase = true)) return true
            return value.contains("2FA", ignoreCase = true) &&
                value.containsAny("reject", "incorrect", "invalid", "wrong")
        }

        private fun String.containsAny(vararg words: String): Boolean =
            words.any { contains(it, ignoreCase = true) }
    }

    suspend fun refresh(accountId: String): AccountEntity? {
        val account = accountDao.getById(accountId) ?: return null
        val passphrase = passphrase(accountId) ?: return null
        return try {
            val info = engine.accountInfo(stateDir(accountId), passphrase)
            val updated = account.copy(
                name = info.name.ifBlank { account.name },
                storefront = info.storefront.ifBlank { account.storefront },
                status = STATUS_CONNECTED,
                lastUsedAt = System.currentTimeMillis()
            )
            accountDao.upsert(updated)
            updated
        } catch (error: ApporaException) {
            if (error.kind == ErrorKind.AUTH) {
                accountDao.updateStatus(accountId, STATUS_NEEDS_AUTH)
            }
            account.copy(status = STATUS_NEEDS_AUTH)
        }
    }

    suspend fun switchTo(accountId: String) {
        accountDao.setActive(accountId, System.currentTimeMillis())
        val account = accountDao.getById(accountId) ?: return
        activityDao.insert(
            activity(accountId, "account", "Switched account", account.email)
        )
    }

    suspend fun signOut(accountId: String) {
        val account = accountDao.getById(accountId)
        val passphrase = passphrase(accountId)
        if (passphrase != null) {
            runCatching { engine.revoke(stateDir(accountId), passphrase) }
        }
        cleanup(accountId)
        account?.let { accountDao.delete(it) }
        activityDao.insert(
            activity(null, "account", "Signed out", account?.email ?: "Apple Account")
        )
    }

    suspend fun removeLocal(accountId: String) {
        cleanup(accountId)
        accountDao.getById(accountId)?.let { accountDao.delete(it) }
    }

    suspend fun wipeAll() {
        // A sign-in that is still running would recreate state after the wipe.
        cancelSignIn()
        context.filesDir.resolve("engine/accounts").deleteRecursively()
        vault.clear()
        accountDao.clear()
        pending.value = null
        pendingPassword = null
    }

    suspend fun activeAccount(): AccountEntity? = accountDao.getActive()

    suspend fun account(accountId: String): AccountEntity? = accountDao.getById(accountId)

    suspend fun ensurePassphrase(accountId: String): String? = passphrase(accountId)

    /**
     * Persists the signed-in account. An older saved account with the same
     * email is replaced so re-connecting an Apple ID never leaves duplicates.
     */
    private suspend fun finalizeAccount(
        accountId: String,
        email: String,
        name: String,
        storefront: String
    ): AccountEntity {
        accountDao.getByEmail(email)?.let { existing ->
            if (existing.id != accountId) {
                cleanup(existing.id)
                accountDao.delete(existing)
            }
        }

        val now = System.currentTimeMillis()
        val account = AccountEntity(
            id = accountId,
            email = email,
            name = name.ifBlank { email.substringBefore('@') },
            storefront = storefront,
            isActive = false,
            status = STATUS_CONNECTED,
            createdAt = now,
            lastUsedAt = now,
            colorHex = PALETTE[Math.floorMod(email.hashCode(), PALETTE.size)]
        )
        accountDao.upsert(account)
        accountDao.setActive(accountId, now)
        activityDao.insert(activity(accountId, "account", "Apple Account connected", email))
        pending.value = null
        return account
    }

    private fun cleanup(accountId: String) {
        stateDir(accountId).deleteRecursively()
        vault.remove(accountId)
    }

    private fun activity(accountId: String?, type: String, title: String, detail: String) =
        com.appora.app.data.db.ActivityEntity(
            id = UUID.randomUUID().toString(),
            accountId = accountId,
            type = type,
            title = title,
            detail = detail,
            timestamp = System.currentTimeMillis()
        )
}
