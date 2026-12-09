package com.appora.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.appora.app.R
import com.appora.app.data.db.AccountEntity
import com.appora.app.data.engine.EngineDiagnostic
import com.appora.app.data.engine.SetupStage
import com.appora.app.data.plist.string
import com.appora.app.data.repo.SignInSession
import com.appora.app.ui.appViewModel
import com.appora.app.ui.components.AccountAvatar
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.ConfirmDialog
import com.appora.app.ui.components.EmptyState
import com.appora.app.ui.components.InlineMessage
import com.appora.app.ui.components.StatusChip
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.errorTitle
import com.appora.app.ui.components.formatBytes
import com.appora.app.ui.components.formatElapsed
import com.appora.app.ui.components.formatFileSize
import com.appora.app.ui.components.formatTransferRate
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.theme.Success
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

/** A download stage that reported nothing for this long is shown as stalled. */
private const val STALL_AFTER_MS = 30_000L

@Composable
fun AccountsScreen(
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit = {}
) {
    val viewModel: AccountsViewModel = appViewModel { AccountsViewModel(it) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var signOutTarget by remember { mutableStateOf<AccountEntity?>(null) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message, state.twoFactor) {
        if (state.twoFactor == null && state.message?.startsWith("Connected") == true) {
            showAdd = false
        }
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }
    // A sign-in keeps running when this screen is closed, and its result is
    // kept until it is shown: opening the screen while one runs, or after one
    // failed, brings the sign-in sheet up with that state.
    LaunchedEffect(state.signIn, state.twoFactor, state.error) {
        if (state.signIn != null || state.twoFactor != null || state.error != null) showAdd = true
    }

    val signIn = state.signIn

    Column(modifier = Modifier.fillMaxSize()) {
        ApporaTopBar(
            title = stringResourceCompat(R.string.accounts_title),
            subtitle = stringResourceCompat(R.string.accounts_subtitle),
            onBack = onBack,
            actions = {
                IconButton(onClick = { showAdd = true }, enabled = signIn == null) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = stringResourceCompat(R.string.account_add),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )

        if (state.accounts.isEmpty() && signIn == null) {
            EmptyState(
                icon = Icons.Outlined.PersonAdd,
                title = stringResourceCompat(R.string.account_no_accounts_title),
                body = stringResourceCompat(R.string.account_no_accounts_body),
                actionLabel = stringResourceCompat(R.string.account_add),
                onAction = { showAdd = true }
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = bottomListPadding().calculateBottomPadding()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (signIn != null) {
                    item(key = "sign-in-progress") {
                        SignInProgressCard(session = signIn, onCancel = viewModel::cancelSignIn)
                    }
                }

                items(state.accounts, key = { it.id }) { account ->
                    AccountCard(
                        account = account,
                        isActive = account.isActive,
                        onSwitch = { viewModel.switchTo(account.id) },
                        onSignOut = { signOutTarget = account },
                        onRefresh = { viewModel.refresh(account.id) }
                    )
                }

                item {
                    Spacer(Modifier.height(8.dp))
                    DiagnosticsCard(
                        diagnostic = state.diagnostics,
                        running = state.diagnosing,
                        onRun = viewModel::diagnose
                    )
                }
            }
        }
        SnackbarHost(hostState = snackbar)
    }

    if (showAdd) {
        AddAccountSheet(
            state = state,
            onDismiss = {
                // Closing the sheet while Apple waits for a code ends that
                // request; a running sign-in keeps going in the app.
                if (state.twoFactor != null) viewModel.cancelSignIn()
                viewModel.consumeError()
                showAdd = false
            },
            onSignIn = viewModel::addAccount,
            onVerify = viewModel::submitTwoFactor,
            onCancelSignIn = viewModel::cancelSignIn
        )
    }

    signOutTarget?.let { account ->
        ConfirmDialog(
            title = stringResourceCompat(R.string.account_sign_out),
            body = stringResourceCompat(R.string.account_sign_out_confirm, account.email),
            confirmLabel = stringResourceCompat(R.string.account_sign_out),
            onConfirm = {
                viewModel.signOut(account.id)
                signOutTarget = null
            },
            onDismiss = { signOutTarget = null }
        )
    }
}

@Composable
private fun AccountCard(
    account: AccountEntity,
    isActive: Boolean,
    onSwitch: () -> Unit,
    onSignOut: () -> Unit,
    onRefresh: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AccountAvatar(email = account.email, colorHex = account.colorHex, size = 46)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp)
                ) {
                    Text(
                        text = account.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = account.email,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (isActive) {
                    StatusChip(
                        text = stringResourceCompat(R.string.account_active),
                        color = Success
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "${stringResourceCompat(R.string.account_storefront)}: " +
                        account.storefront.ifBlank { stringResourceCompat(R.string.label_unknown) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onRefresh) {
                    Text(stringResourceCompat(R.string.action_refresh), maxLines = 1)
                }
                if (!isActive) {
                    TextButton(onClick = onSwitch) {
                        Text(stringResourceCompat(R.string.account_switch), maxLines = 1)
                    }
                }
                TextButton(onClick = onSignOut) {
                    Text(
                        stringResourceCompat(R.string.account_sign_out),
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/** The running sign-in, as a card above the account list. */
@Composable
private fun SignInProgressCard(session: SignInSession, onCancel: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = session.email,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))
            SignInProgress(session = session, onCancel = onCancel)
        }
    }
}

@Composable
private fun DiagnosticsCard(
    diagnostic: com.appora.app.data.engine.EngineDiagnostic?,
    running: Boolean,
    onRun: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.BugReport,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResourceCompat(R.string.account_diagnostic),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (running) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = onRun) {
                        Text(stringResourceCompat(R.string.settings_engine_diagnostics), maxLines = 1)
                    }
                }
            }
            Text(
                text = stringResourceCompat(R.string.account_diagnostic_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (diagnostic != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (diagnostic.binaryExists && diagnostic.supportedAbi && diagnostic.binaryExecutable) {
                        stringResourceCompat(R.string.settings_engine_ok)
                    } else {
                        stringResourceCompat(R.string.settings_engine_missing)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (diagnostic.binaryExists && diagnostic.supportedAbi) Success
                    else MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${diagnostic.version} · ${formatBytes(diagnostic.cacheBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AddAccountSheet(
    state: AccountsUiState,
    onDismiss: () -> Unit,
    onSignIn: (String, String) -> Unit,
    onVerify: (String) -> Unit,
    onCancelSignIn: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var email by rememberSaveable { mutableStateOf(state.twoFactor?.email.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    val twoFactor = state.twoFactor != null
    val signIn = state.signIn
    val signingInLabel = stringResourceCompat(R.string.account_signing_in)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                if (twoFactor) Icons.Outlined.Key else Icons.Outlined.Cloud,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = if (twoFactor) stringResourceCompat(R.string.account_2fa_title)
                else stringResourceCompat(R.string.account_add),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = if (twoFactor) stringResourceCompat(R.string.account_2fa_message)
                else stringResourceCompat(R.string.account_auth_note),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (twoFactor) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { value -> code = value.filter(Char::isDigit).take(6) },
                    label = { Text(stringResourceCompat(R.string.account_2fa_title)) },
                    placeholder = { Text(stringResourceCompat(R.string.account_2fa_hint)) },
                    singleLine = true,
                    enabled = signIn == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onVerify(code) },
                    enabled = code.length >= 4 && signIn == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    if (signIn != null) {
                        // The indicator alone, in the exact centre of the button.
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(20.dp)
                                .semantics { contentDescription = signingInLabel },
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        Text(stringResourceCompat(R.string.account_2fa_verify), maxLines = 1)
                    }
                }
                if (signIn != null) {
                    SignInProgress(session = signIn, onCancel = onCancelSignIn)
                }
                TextButton(onClick = onDismiss, enabled = signIn == null) {
                    Text(stringResourceCompat(R.string.action_back))
                }
            } else {
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResourceCompat(R.string.account_email)) },
                    placeholder = { Text(stringResourceCompat(R.string.account_email_hint)) },
                    singleLine = true,
                    enabled = signIn == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResourceCompat(R.string.account_password)) },
                    placeholder = { Text(stringResourceCompat(R.string.account_password_hint)) },
                    singleLine = true,
                    enabled = signIn == null,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    leadingIcon = {
                        Icon(Icons.Outlined.Lock, contentDescription = null)
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onSignIn(email, password) },
                    enabled = email.contains('@') && password.isNotEmpty() && signIn == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    if (signIn != null) {
                        // The indicator alone, in the exact centre of the button. The
                        // button keeps its height, so the sheet does not jump.
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(20.dp)
                                .semantics { contentDescription = signingInLabel },
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.width(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResourceCompat(R.string.account_sign_in), maxLines = 1)
                    }
                }
                if (signIn != null) {
                    SignInProgress(session = signIn, onCancel = onCancelSignIn)
                } else if (state.needsComponentBootstrap) {
                    Text(
                        text = stringResourceCompat(R.string.account_first_login_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        Icons.Outlined.Lock,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResourceCompat(R.string.settings_privacy_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            state.error?.let { error ->
                InlineMessage(
                    text = "${errorTitle(error.kind)}\n${error.message}",
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }
    }
}

/**
 * What the engine is doing during a sign-in. A plain sign-in is a short wait;
 * the first one on a device first downloads Apple's components, and that
 * download shows its size, how long it has been running and how fast it goes.
 * The bar is only filled when the size of the current step is known: a
 * percentage guessed from nothing would be a lie, not progress.
 */
@Composable
private fun SignInProgress(session: SignInSession, onCancel: () -> Unit) {
    // The clock runs in the composition, so the elapsed time moves without
    // the engine having to report anything.
    var now by remember(session.id) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(session.id) {
        while (true) {
            delay(1_000L)
            now = System.currentTimeMillis()
        }
    }
    val elapsedMs = (now - session.startedAt).coerceAtLeast(0L)
    val progress = session.progress
    val downloading = progress?.isDownloading == true
    val fraction = progress?.fraction
    val stalled = downloading && now - session.lastUpdateAt >= STALL_AFTER_MS

    val title = when (progress?.stage) {
        SetupStage.FETCHING_COMPONENTS -> stringResourceCompat(R.string.account_setup_components)
        SetupStage.FETCHING_RUNTIME -> stringResourceCompat(R.string.account_setup_runtime)
        else -> stringResourceCompat(R.string.account_sign_in_to_apple)
    }
    val detail = if (downloading) {
        val transferred = formatFileSize(progress.transferredBytes)
        val amount = if (fraction != null) {
            stringResourceCompat(
                R.string.account_setup_downloaded_of,
                transferred,
                formatFileSize(progress.totalBytes)
            )
        } else {
            stringResourceCompat(R.string.account_setup_downloaded, transferred)
        }
        val elapsed = stringResourceCompat(R.string.account_setup_elapsed, formatElapsed(elapsedMs))
        val rate = formatTransferRate(progress.transferredBytes, elapsedMs)
        if (rate != null) "$amount · $elapsed · $rate" else "$amount · $elapsed"
    } else if (progress?.stage == SetupStage.COMPONENTS_READY) {
        stringResourceCompat(R.string.account_components_ready)
    } else {
        session.email
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (fraction != null) {
            // The bar stops short of full while the step runs: the last piece
            // can be larger than the announced size, and a full bar on a
            // running download would read as finished.
            LinearProgressIndicator(
                progress = { minOf(fraction, 0.99f) },
                modifier = Modifier.fillMaxWidth(),
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                if (downloading) {
                    Text(
                        text = stringResourceCompat(R.string.account_setup_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(onClick = onCancel) {
                Text(stringResourceCompat(R.string.action_cancel), maxLines = 1)
            }
        }
        Text(
            text = detail,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (stalled) {
            Text(
                text = stringResourceCompat(R.string.account_setup_stalled),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (downloading) {
            Text(
                text = stringResourceCompat(R.string.account_setup_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
