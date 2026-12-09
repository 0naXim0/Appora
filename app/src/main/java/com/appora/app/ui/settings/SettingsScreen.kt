package com.appora.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.appora.app.ApporaApp
import com.appora.app.BuildConfig
import com.appora.app.R
import com.appora.app.data.db.AccountEntity
import com.appora.app.data.plist.string
import com.appora.app.data.repo.ThemeMode
import com.appora.app.data.repo.ThemePalette
import com.appora.app.ui.appViewModel
import com.appora.app.ui.components.AccountAvatar
import com.appora.app.ui.components.ApporaMark
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.ConfirmDialog
import com.appora.app.ui.components.DownloadFolderSetting
import com.appora.app.ui.components.InlineMessage
import com.appora.app.ui.components.OutlinedPill
import com.appora.app.ui.components.SectionHeader
import com.appora.app.ui.components.SettingsRow
import com.appora.app.ui.components.StatusChip
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.formatBytes
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.theme.HeroGradientEnd
import com.appora.app.ui.theme.HeroGradientStart
import com.appora.app.ui.theme.HeroMuted
import com.appora.app.ui.theme.HeroOn
import com.appora.app.ui.theme.PaletteSwatch
import com.appora.app.ui.theme.Success
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenAccounts: () -> Unit = {}
) {
    val viewModel: SettingsViewModel = appViewModel { SettingsViewModel(it) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var showLicenses by remember { mutableStateOf(false) }
    var showWipe by remember { mutableStateOf(false) }
    var showProxy by remember { mutableStateOf(false) }
    var showSwitchAccount by remember { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<com.appora.app.data.db.AccountEntity?>(null) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ApporaTopBar(
            title = stringResourceCompat(R.string.settings_title),
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = bottomListPadding()
        ) {
            item {
                SectionHeader(title = stringResourceCompat(R.string.settings_accounts))
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    val active = state.activeAccount
                    if (active != null) {
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                com.appora.app.ui.components.AccountAvatar(
                                    email = active.email,
                                    colorHex = active.colorHex,
                                    size = 42
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 12.dp)
                                ) {
                                    Text(
                                        text = active.email,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResourceCompat(
                                            R.string.settings_account_current,
                                            active.name,
                                            active.storefront.ifBlank { stringResourceCompat(R.string.label_unknown) }
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                StatusChip(
                                    text = if (active.status == "CONNECTED") {
                                        stringResourceCompat(R.string.account_status_connected)
                                    } else {
                                        stringResourceCompat(R.string.account_status_needs_auth)
                                    },
                                    color = if (active.status == "CONNECTED") {
                                        Success
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    }
                                )
                            }
                        }
                    } else {
                        InlineMessage(
                            text = stringResourceCompat(R.string.account_no_accounts_body),
                            container = MaterialTheme.colorScheme.surfaceContainer,
                            content = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_account_switch),
                        subtitle = if (state.accounts.isEmpty()) {
                            stringResourceCompat(R.string.account_no_accounts_title)
                        } else {
                            stringResourceCompat(R.string.settings_account_count, state.accounts.size)
                        },
                        onClick = { showSwitchAccount = true }
                    )
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_account_add),
                        subtitle = stringResourceCompat(R.string.account_auth_note),
                        onClick = onOpenAccounts
                    )
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_account_manage),
                        subtitle = stringResourceCompat(R.string.accounts_subtitle),
                        onClick = onOpenAccounts
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }

            item {
                SectionHeader(title = stringResourceCompat(R.string.settings_appearance))
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ThemeMode.entries.size) { index ->
                            val mode = ThemeMode.entries[index]
                            OutlinedPill(
                                text = when (mode) {
                                    ThemeMode.SYSTEM -> stringResourceCompat(R.string.settings_theme_system)
                                    ThemeMode.LIGHT -> stringResourceCompat(R.string.settings_theme_light)
                                    ThemeMode.DARK -> stringResourceCompat(R.string.settings_theme_dark)
                                    ThemeMode.AMOLED -> stringResourceCompat(R.string.settings_theme_amoled)
                                },
                                selected = state.settings.theme == mode,
                                onClick = { viewModel.setTheme(mode) }
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = stringResourceCompat(R.string.settings_palette),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemePalette.entries.forEach { palette ->
                            PaletteSwatch(
                                palette = palette,
                                selected = state.settings.palette == palette,
                                label = paletteLabel(palette),
                                onClick = { viewModel.setPalette(palette) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (state.settings.dynamicColor) {
                            stringResourceCompat(
                                R.string.settings_palette_dynamic_note,
                                paletteLabel(state.settings.palette)
                            )
                        } else {
                            stringResourceCompat(R.string.settings_palette_selected, paletteLabel(state.settings.palette))
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_dynamic_color),
                        subtitle = stringResourceCompat(R.string.settings_dynamic_color_desc),
                        trailing = {
                            Switch(
                                checked = state.settings.dynamicColor,
                                onCheckedChange = viewModel::setDynamicColor
                            )
                        }
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }

            item {
                SectionHeader(title = stringResourceCompat(R.string.settings_engine))
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.BugReport,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = state.engine?.version
                                            ?: stringResourceCompat(R.string.label_loading),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = state.engine?.path
                                            ?: stringResourceCompat(R.string.settings_engine_path),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (state.engine != null) {
                                    StatusChip(
                                        text = if (state.engine!!.supportedAbi && state.engine!!.binaryExists) {
                                            stringResourceCompat(R.string.settings_engine_ok)
                                        } else {
                                            stringResourceCompat(R.string.settings_engine_incompatible)
                                        },
                                        color = if (state.engine!!.supportedAbi && state.engine!!.binaryExists) {
                                            Success
                                        } else {
                                            MaterialTheme.colorScheme.error
                                        }
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = stringResourceCompat(R.string.settings_engine_parallel) +
                                    ": ${state.settings.parallelism}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Slider(
                                value = state.settings.parallelism.toFloat(),
                                onValueChange = { viewModel.setParallelism(it.toInt()) },
                                valueRange = 1f..12f,
                                steps = 10
                            )
                            TextButton(onClick = viewModel::runDiagnostics, enabled = !state.diagnosing) {
                                if (state.diagnosing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(8.dp))
                                }
                                Text(stringResourceCompat(R.string.settings_engine_diagnostics), maxLines = 1)
                            }
                            Text(
                                text = stringResourceCompat(R.string.settings_engine_diagnostics_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_proxy),
                        subtitle = state.settings.proxy.ifBlank {
                            stringResourceCompat(R.string.settings_proxy_desc)
                        },
                        onClick = { showProxy = true }
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }

            item {
                SectionHeader(title = stringResourceCompat(R.string.settings_downloads))
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    DownloadFolderSetting(
                        folder = state.downloadFolder,
                        onPicked = viewModel::pickDownloadFolder,
                        onReset = viewModel::resetDownloadFolder,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                    Text(
                        text = stringResourceCompat(R.string.settings_download_simultaneous) +
                            ": ${state.settings.simultaneousDownloads}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Slider(
                        value = state.settings.simultaneousDownloads.toFloat(),
                        onValueChange = { viewModel.setSimultaneous(it.toInt()) },
                        valueRange = 1f..5f,
                        steps = 3
                    )
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_download_mobile_data),
                        subtitle = stringResourceCompat(R.string.settings_download_mobile_data_desc),
                        trailing = {
                            Switch(
                                checked = state.settings.mobileData,
                                onCheckedChange = viewModel::setMobileData
                            )
                        }
                    )
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_notifications),
                        subtitle = stringResourceCompat(R.string.settings_notifications_desc),
                        trailing = {
                            Switch(
                                checked = state.settings.notifications,
                                onCheckedChange = viewModel::setNotifications
                            )
                        }
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }

            item {
                SectionHeader(title = stringResourceCompat(R.string.settings_library))
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    Text(
                        text = "${state.libraryCount} IPA · ${formatBytes(state.libraryBytes)} · " +
                            stringResourceCompat(
                                R.string.settings_storage_free,
                                formatBytes(state.storageFree)
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }

            item {
                SectionHeader(title = stringResourceCompat(R.string.settings_privacy))
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    InlineMessage(
                        text = stringResourceCompat(R.string.settings_privacy_body),
                        container = MaterialTheme.colorScheme.surfaceContainer,
                        content = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_clear_cache),
                        subtitle = stringResourceCompat(R.string.settings_clear_cache_desc),
                        onClick = viewModel::clearCache
                    )
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_wipe),
                        subtitle = stringResourceCompat(R.string.settings_wipe_desc),
                        onClick = { showWipe = true }
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }

            item {
                SectionHeader(title = stringResourceCompat(R.string.settings_support))
                Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                    InlineMessage(
                        text = stringResourceCompat(R.string.settings_support_desc),
                        container = MaterialTheme.colorScheme.surfaceContainer,
                        content = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val context = LocalContext.current
                    SettingsRow(
                        title = stringResourceCompat(R.string.settings_share_logs),
                        subtitle = if (state.busy) {
                            stringResourceCompat(R.string.settings_share_logs_busy)
                        } else {
                            stringResourceCompat(R.string.settings_share_logs_desc)
                        },
                        onClick = {
                            viewModel.buildDiagnosticsBundle { file ->
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    context,
                                    context.packageName + ".fileprovider",
                                    file
                                )
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(
                                    Intent.createChooser(
                                        send,
                                        context.getString(R.string.settings_share_via)
                                    )
                                )
                            }
                        }
                    )
                    val crashes = com.appora.app.ApporaApp.crashReports(context)
                    SettingsRow(
                        title = if (crashes.isEmpty()) {
                            stringResourceCompat(R.string.settings_crash_none)
                        } else {
                            stringResourceCompat(R.string.settings_crash_reports, crashes.size)
                        },
                        subtitle = stringResourceCompat(R.string.settings_crash_reports_desc),
                        onClick = {
                            if (crashes.isNotEmpty()) {
                                // Share the newest crash report directly.
                                val newest = crashes.first()
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    context,
                                    context.packageName + ".fileprovider",
                                    newest
                                )
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(
                                    Intent.createChooser(send, newest.name)
                                )
                            }
                        }
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }

            item {
                SectionHeader(title = stringResourceCompat(R.string.settings_about))
                AboutSection(onShowLicenses = { showLicenses = true })
                Spacer(Modifier.height(16.dp))
            }
        }
        SnackbarHost(hostState = snackbar)
    }

    if (showSwitchAccount) {
        AlertDialog(
            onDismissRequest = { showSwitchAccount = false },
            title = { Text(stringResourceCompat(R.string.settings_account_switch)) },
            text = {
                if (state.accounts.isEmpty()) {
                    Text(stringResourceCompat(R.string.account_no_accounts_body))
                } else {
                    Column {
                        state.accounts.forEach { account ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                com.appora.app.ui.components.AccountAvatar(
                                    email = account.email,
                                    colorHex = account.colorHex,
                                    size = 36
                                )
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(start = 10.dp)
                                ) {
                                    Text(
                                        text = account.email,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (account.isActive) {
                                            stringResourceCompat(R.string.account_active)
                                        } else {
                                            account.storefront.ifBlank {
                                                stringResourceCompat(R.string.label_unknown)
                                            }
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!account.isActive) {
                                    TextButton(onClick = {
                                        viewModel.switchAccount(account.id)
                                        showSwitchAccount = false
                                    }) {
                                        Text(stringResourceCompat(R.string.account_switch), maxLines = 1)
                                    }
                                }
                                IconButton(onClick = { removeTarget = account }) {
                                    Icon(
                                        Icons.Outlined.Close,
                                        contentDescription = stringResourceCompat(R.string.settings_account_remove),
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSwitchAccount = false }) {
                    Text(stringResourceCompat(R.string.label_ok))
                }
            }
        )
    }

    removeTarget?.let { account ->
        ConfirmDialog(
            title = stringResourceCompat(R.string.settings_account_remove),
            body = stringResourceCompat(R.string.account_sign_out_confirm, account.email),
            confirmLabel = stringResourceCompat(R.string.settings_account_remove),
            onConfirm = {
                viewModel.removeAccount(account.id)
                removeTarget = null
            },
            onDismiss = { removeTarget = null }
        )
    }

    if (showLicenses) {
        AlertDialog(
            onDismissRequest = { showLicenses = false },
            title = { Text(stringResourceCompat(R.string.settings_licenses)) },
            text = {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp)
                ) {
                    Text(
                        text = LICENSE_TEXT,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showLicenses = false }) {
                    Text(stringResourceCompat(R.string.label_ok))
                }
            }
        )
    }

    if (showProxy) {
        var value by remember { mutableStateOf(state.settings.proxy) }
        AlertDialog(
            onDismissRequest = { showProxy = false },
            title = { Text(stringResourceCompat(R.string.settings_proxy)) },
            text = {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    placeholder = { Text(stringResourceCompat(R.string.settings_proxy_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setProxy(value)
                    showProxy = false
                }) { Text(stringResourceCompat(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showProxy = false }) {
                    Text(stringResourceCompat(R.string.action_cancel))
                }
            }
        )
    }

    if (showWipe) {
        ConfirmDialog(
            title = stringResourceCompat(R.string.settings_wipe_confirm),
            body = stringResourceCompat(R.string.settings_wipe_body),
            confirmLabel = stringResourceCompat(R.string.settings_wipe),
            onConfirm = {
                viewModel.wipeAll()
                showWipe = false
            },
            onDismiss = { showWipe = false }
        )
    }
}

/**
 * The About card: creator branding, version and build, the creator's website
 * (opened in the browser for one-tap access to their other projects), and the
 * open-source attribution entries.
 */
@Composable
private fun AboutSection(onShowLicenses: () -> Unit) {
    val context = LocalContext.current

    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
        // Brand hero: the palette's hero gradient, readable in both modes.
        Surface(
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .background(
                        Brush.linearGradient(listOf(HeroGradientStart, HeroGradientEnd))
                    )
                    .padding(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // The real launcher icon — the same adaptive-icon layers the
                // home screen shows, not a stand-in monogram — so the app
                // and its About card share one identity.
                ApporaMark(size = 52.dp)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 14.dp)
                ) {
                    Text(
                        text = stringResourceCompat(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        color = HeroOn,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResourceCompat(R.string.settings_version, BuildConfig.VERSION_NAME) +
                            " · " + stringResourceCompat(R.string.settings_build, BuildConfig.VERSION_CODE.toString()),
                        style = MaterialTheme.typography.bodySmall,
                        color = HeroMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // Creator credit.
        SettingsRow(
            title = stringResourceCompat(R.string.settings_created_by),
            subtitle = stringResourceCompat(R.string.settings_creator_tagline),
            onClick = { }
        )

        // Quick access to the creator's projects.
        val website = stringResourceCompat(R.string.settings_website_url)
        SettingsRow(
            title = stringResourceCompat(R.string.settings_website),
            subtitle = stringResourceCompat(R.string.settings_website_desc),
            onClick = {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(website))
                    )
                }
            },
            trailing = {
                Icon(
                    Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
            }
        )

        SettingsRow(
            title = stringResourceCompat(R.string.settings_licenses),
            subtitle = stringResourceCompat(R.string.settings_licenses_body),
            onClick = onShowLicenses
        )

        SettingsRow(
            title = stringResourceCompat(R.string.settings_source),
            subtitle = stringResourceCompat(R.string.settings_source_body)
        )
    }
}

/** The display name of an accent palette. */
@Composable
private fun paletteLabel(palette: ThemePalette): String = stringResourceCompat(
    when (palette) {
        ThemePalette.AURORA -> R.string.settings_palette_aurora
        ThemePalette.OCEAN -> R.string.settings_palette_ocean
        ThemePalette.FOREST -> R.string.settings_palette_forest
        ThemePalette.SUNSET -> R.string.settings_palette_sunset
        ThemePalette.ROSE -> R.string.settings_palette_rose
        ThemePalette.GOLD -> R.string.settings_palette_gold
        ThemePalette.GRAPHITE -> R.string.settings_palette_graphite
    }
)

private const val LICENSE_TEXT = """
Appora bundles and adapts the following open-source software:

• ipatool-termux — MIT License
  https://github.com/d3vin4/ipatool-termux

• ipatool by Majd Alfhaily — MIT License
  https://github.com/majd/ipatool

• ipatool-cpp / Sorvigolova — MIT License
  https://github.com/Sorvigolova/ipatool

• IPA_Downloader by kda2495 — MIT License
  https://github.com/kda2495/IPA_Downloader

• Unicorn Engine — GPLv2
  https://www.unicorn-engine.org

• mbedTLS — Apache-2.0
  https://github.com/Mbed-TLS/mbedtls

• Inter typeface — SIL Open Font License 1.1
  https://github.com/rsms/inter

• AndroidX, Jetpack Compose, Kotlin, OkHttp, Coil, kotlinx.serialization — Apache-2.0

Apple, App Store, iPhone, and iPad are trademarks of Apple Inc.
Appora is an independent client and is not affiliated with Apple.
"""
