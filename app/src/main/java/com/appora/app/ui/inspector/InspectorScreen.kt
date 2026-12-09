package com.appora.app.ui.inspector

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.appora.app.R
import com.appora.app.data.plist.IpaMetadata
import com.appora.app.data.plist.string
import com.appora.app.ui.appViewModelWithSavedState
import com.appora.app.ui.components.AppIcon
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.EmptyState
import com.appora.app.ui.components.InfoRow
import com.appora.app.ui.components.InlineMessage
import com.appora.app.ui.components.LoadingState
import com.appora.app.ui.components.StatusChip
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.errorTitle
import com.appora.app.ui.components.formatBytes
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.theme.Danger
import com.appora.app.ui.theme.Success
import com.appora.app.ui.theme.Warning
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun InspectorScreen(onBack: () -> Unit) {
    val viewModel: InspectorViewModel = appViewModelWithSavedState { container, handle ->
        InspectorViewModel(container, handle)
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.import(uris)
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ApporaTopBar(
            title = stringResourceCompat(R.string.inspector_title),
            subtitle = stringResourceCompat(R.string.inspector_subtitle),
            onBack = onBack,
            actions = {
                IconButton(onClick = {
                    importLauncher.launch(arrayOf("application/octet-stream", "application/zip", "*/*"))
                }) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = stringResourceCompat(R.string.inspector_pick),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )

        if (state.loading) {
            LoadingState(stringResourceCompat(R.string.inspector_loading))
            return@Column
        }

        val metadata = state.metadata
        if (metadata == null) {
            EmptyState(
                icon = Icons.Outlined.Analytics,
                title = stringResourceCompat(R.string.inspector_no_file),
                body = stringResourceCompat(R.string.inspector_no_file_body),
                actionLabel = stringResourceCompat(R.string.inspector_pick),
                onAction = {
                    importLauncher.launch(arrayOf("application/octet-stream", "application/zip", "*/*"))
                }
            )
            state.error?.let { error ->
                InlineMessage(
                    text = "${errorTitle(error.kind)}: ${error.message}",
                    container = MaterialTheme.colorScheme.errorContainer,
                    content = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = bottomListPadding(extra = 32.dp).calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppIcon(
                            url = "",
                            name = metadata.displayName.ifBlank { metadata.name },
                            size = 64.dp,
                            corner = 16.dp,
                            // The real icon, read from the package itself.
                            ipaLocation = state.location
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 14.dp)
                        ) {
                            Text(
                                text = metadata.displayName.ifBlank {
                                    metadata.name.ifBlank { "Unknown app" }
                                },
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = metadata.bundleId,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // FairPlay DRM state, straight from the
                                // executable's LC_ENCRYPTION_INFO command.
                                metadata.encrypted?.let { encrypted ->
                                    StatusChip(
                                        text = stringResourceCompat(
                                            if (encrypted) R.string.inspector_encrypted
                                            else R.string.inspector_decrypted
                                        ),
                                        color = if (encrypted) Warning else Success
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = formatBytes(metadata.sizeBytes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }

            state.error?.let { error ->
                item {
                    InlineMessage(
                        text = "${errorTitle(error.kind)}: ${error.message}",
                        container = MaterialTheme.colorScheme.errorContainer,
                        content = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            item { MetadataCard(metadata) }
            item {
                CompatibilityCard(
                    state = state,
                    onTarget = viewModel::setTargetIos
                )
            }
            item { SigningCard(metadata) }
            item {
                val itemPath = state.item?.filePath
                FileCard(
                    metadata = metadata,
                    fullChecksum = state.fullChecksum,
                    checksumRunning = state.checksumRunning,
                    onComputeChecksum = viewModel::computeChecksum,
                    onOpen = { itemPath?.let { openWith(context, it) } },
                    onCopy = { copy(context, metadata.bundleId) }
                )
            }
            item {
                Text(
                    text = stringResourceCompat(R.string.inspector_disclaimer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        SnackbarHost(hostState = snackbar)
    }
}

@Composable
private fun MetadataCard(metadata: IpaMetadata) {
    SectionCard(title = stringResourceCompat(R.string.inspector_metadata)) {
        InfoRow(stringResourceCompat(R.string.inspector_bundle_id), metadata.bundleId)
        InfoRow(stringResourceCompat(R.string.inspector_display_name), metadata.displayName)
        InfoRow(stringResourceCompat(R.string.inspector_version), metadata.version)
        InfoRow(stringResourceCompat(R.string.inspector_build), metadata.build)
        InfoRow(stringResourceCompat(R.string.inspector_min_os), metadata.minOs.ifBlank { "—" })
        InfoRow(stringResourceCompat(R.string.inspector_platform), metadata.platform)
        InfoRow(
            stringResourceCompat(R.string.inspector_architectures),
            metadata.architectures.joinToString(", ").ifBlank { "—" }
        )
        InfoRow(
            stringResourceCompat(R.string.inspector_device_families),
            metadata.deviceFamilies.joinToString(", ").ifBlank { "—" }
        )
        if (metadata.sdk.isNotBlank()) {
            InfoRow("SDK", metadata.sdk)
        }
        InfoRow(
            stringResourceCompat(R.string.inspector_encryption),
            when (metadata.encrypted) {
                true -> stringResourceCompat(
                    R.string.inspector_encryption_encrypted,
                    metadata.cryptId
                )
                false -> stringResourceCompat(
                    R.string.inspector_encryption_decrypted,
                    metadata.cryptId
                )
                null -> stringResourceCompat(R.string.inspector_encryption_unknown)
            }
        )
        if (metadata.hasFairPlayLicense) {
            InfoRow(
                stringResourceCompat(R.string.inspector_fairplay_license),
                stringResourceCompat(R.string.inspector_fairplay_present)
            )
        }
    }
}

@Composable
private fun CompatibilityCard(
    state: InspectorUiState,
    onTarget: (String) -> Unit
) {
    val report = state.report
    SectionCard(title = stringResourceCompat(R.string.inspector_compatibility)) {
        OutlinedTextField(
            value = state.targetIos,
            onValueChange = onTarget,
            label = { Text(stringResourceCompat(R.string.inspector_target_ios)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(12.dp))
        if (report != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusChip(
                    text = when {
                        report.installable -> stringResourceCompat(R.string.inspector_result_compatible)
                        !report.minOsCompatible -> stringResourceCompat(R.string.inspector_result_incompatible)
                        else -> stringResourceCompat(R.string.inspector_result_unknown)
                    },
                    color = when {
                        report.installable -> Success
                        !report.minOsCompatible -> Danger
                        else -> Warning
                    }
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "iOS ${state.targetIos}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(10.dp))
            report.reasons.forEach { reason ->
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "•",
                        color = if (report.installable) Success else Warning,
                        modifier = Modifier.width(14.dp)
                    )
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SigningCard(metadata: IpaMetadata) {
    SectionCard(title = stringResourceCompat(R.string.inspector_signing)) {
        Text(
            text = stringResourceCompat(R.string.inspector_signing_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(8.dp))
        val provisioning = metadata.provisioning
        if (provisioning == null) {
            InlineMessage(
                text = stringResourceCompat(R.string.inspector_result_signing_unknown),
                icon = Icons.Outlined.Lock,
                container = Warning.copy(alpha = 0.12f),
                content = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        } else {
            InfoRow(stringResourceCompat(R.string.inspector_file), provisioning.name.ifBlank { "—" })
            InfoRow("Team", provisioning.teamName.ifBlank { provisioning.teamIdentifier ?: "—" })
            InfoRow(
                stringResourceCompat(R.string.inspector_entitlement_application_identifier),
                provisioning.applicationIdentifier ?: "—"
            )
            InfoRow(
                stringResourceCompat(R.string.inspector_entitlement_get_task_allow),
                provisioning.getTaskAllow?.toString() ?: "—"
            )
            InfoRow(
                stringResourceCompat(R.string.inspector_entitlement_beta),
                provisioning.betaReportsActive?.toString() ?: "—"
            )
            InfoRow(stringResourceCompat(R.string.devices_serial), provisioning.provisionedDevices.toString())
        }
        if (metadata.entitlements.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            metadata.entitlements.entries.take(8).forEach { (key, value) ->
                val rendered = value.string() ?: value.bool()?.toString() ?: value.long()?.toString() ?: "—"
                InfoRow(key, rendered)
            }
        }
    }
}

@Composable
private fun FileCard(
    metadata: IpaMetadata,
    fullChecksum: String?,
    checksumRunning: Boolean,
    onComputeChecksum: () -> Unit,
    onOpen: () -> Unit,
    onCopy: () -> Unit
) {
    SectionCard(title = stringResourceCompat(R.string.library_details)) {
        InfoRow(stringResourceCompat(R.string.inspector_size), formatBytes(metadata.sizeBytes))
        // The listing works with a fast content sample so the Library stays
        // instant; the exact whole-file hash is one tap away.
        Text(
            text = stringResourceCompat(R.string.inspector_checksum_sample),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, top = 6.dp)
        )
        Text(
            text = metadata.sha256,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        if (fullChecksum != null) {
            Text(
                text = stringResourceCompat(R.string.inspector_checksum_full),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, top = 6.dp)
            )
            Text(
                text = fullChecksum,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        } else {
            TextButton(
                onClick = onComputeChecksum,
                enabled = !checksumRunning,
                modifier = Modifier.padding(start = 12.dp)
            ) {
                if (checksumRunning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                } else {
                    Icon(
                        Icons.Outlined.Tag,
                        contentDescription = null,
                        modifier = Modifier.width(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(stringResourceCompat(R.string.inspector_compute_hash), maxLines = 1)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
            TextButton(onClick = onOpen) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.width(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResourceCompat(R.string.inspector_open_with), maxLines = 1)
            }
            TextButton(onClick = onCopy) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.width(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResourceCompat(R.string.inspector_copy_bundle), maxLines = 1)
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(vertical = 10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
            )
            content()
        }
    }
}

private fun openWith(context: Context, path: String) {
    runCatching {
        // A package in a user-picked folder lives behind a document URI.
        val uri = if (path.startsWith("content://")) {
            android.net.Uri.parse(path)
        } else {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                File(path)
            )
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/octet-stream")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, null))
    }
}

private fun copy(context: Context, value: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("bundle", value))
}
