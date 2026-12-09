package com.appora.app.ui.discover

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.appora.app.R
import com.appora.app.data.db.DownloadEntity
import com.appora.app.data.plist.string
import com.appora.app.data.repo.DownloadRepository
import com.appora.app.ui.appViewModelWithSavedState
import com.appora.app.ui.components.AppIconLarge
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.ErrorState
import com.appora.app.ui.components.InfoRow
import com.appora.app.ui.components.InlineMessage
import com.appora.app.ui.components.LoadingState
import com.appora.app.ui.components.StatusChip
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.clickableNoIndication
import com.appora.app.ui.components.errorBody
import com.appora.app.ui.components.errorTitle
import com.appora.app.ui.components.formatBytes
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.theme.Success
import com.appora.app.ui.theme.Warning

@Composable
fun AppDetailScreen(
    onBack: () -> Unit,
    onOpenVersions: () -> Unit
) {
    val viewModel: AppDetailViewModel = appViewModelWithSavedState { container, handle ->
        AppDetailViewModel(container, handle)
    }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    var showAcquireInfo by remember { mutableStateOf(false) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    // Download/acquire problems must be impossible to miss: surface them in a
    // snackbar in addition to the inline card further down the screen.
    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it.message)
            viewModel.consumeError()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ApporaTopBar(
            title = state.app?.name ?: stringResourceCompat(R.string.discover_title),
            onBack = onBack,
            actions = {
                IconButton(onClick = {
                    state.app?.let { app ->
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "${app.name} https://apps.apple.com/app/id${app.trackId}"
                            )
                        }
                        context.startActivity(Intent.createChooser(send, null))
                    }
                }) {
                    Icon(
                        Icons.Filled.Share,
                        contentDescription = stringResourceCompat(R.string.discover_share),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )

        if (state.loading) {
            LoadingState(stringResourceCompat(R.string.discover_loading_details))
            return@Column
        }

        if (state.error != null && state.app == null) {
            ErrorState(
                title = errorTitle(state.error!!.kind),
                body = errorBody(state.error!!.kind),
                retryLabel = stringResourceCompat(R.string.action_retry),
                onRetry = viewModel::load
            )
            return@Column
        }

        val app = state.app ?: return@Column
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = bottomListPadding(extra = 32.dp).calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIconLarge(url = app.artworkUrl, name = app.name)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 16.dp)
                    ) {
                        Text(
                            text = app.name,
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = app.developer.ifBlank { app.sellerName },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (app.price > 0.0) {
                                    stringResourceCompat(R.string.discover_paid, app.price.toString())
                                } else {
                                    stringResourceCompat(R.string.discover_free)
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                            if (app.rating > 0.0) {
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = stringResourceCompat(
                                        R.string.discover_rating,
                                        app.rating.toString(),
                                        app.ratingCount
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            item {
                // Both actions are always available: acquiring adds the app
                // to the purchase history while its IPA is downloading, and
                // vice versa. They run in independent queues and neither one
                // replaces the other's button. The progress of an active
                // download shows in its own pill below the row.
                val activeDownload = state.activeDownload
                val downloadInFlight = activeDownload != null &&
                    activeDownload.status != DownloadRepository.STATUS_COMPLETED &&
                    activeDownload.status != DownloadRepository.STATUS_CANCELLED
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.owned) {
                        // Acquired state: instantly recognizable, green, and
                        // distinct from the neutral Acquire action.
                        OutlinedButton(
                            onClick = viewModel::acquire,
                            enabled = !state.acquiring,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Success.copy(alpha = 0.14f),
                                contentColor = Success
                            ),
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                Success.copy(alpha = 0.55f)
                            )
                        ) {
                            if (state.acquiring) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Success
                                )
                            } else {
                                Icon(
                                    Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResourceCompat(R.string.discover_acquired),
                                maxLines = 1
                            )
                        }
                    } else {
                        OutlinedButton(
                            onClick = viewModel::acquire,
                            enabled = !state.acquiring,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (state.acquiring) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    Icons.Outlined.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResourceCompat(R.string.discover_acquire),
                                maxLines = 1
                            )
                        }
                    }
                    Button(
                        onClick = viewModel::downloadLatest,
                        // One download per app at a time; the pill below
                        // carries the pause/cancel controls while it runs.
                        enabled = !downloadInFlight,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Outlined.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResourceCompat(R.string.download_latest), maxLines = 1)
                    }
                }
            }

            item {
                // The live progress of the app's download, shown on its own
                // line so it never displaces the actions above.
                val activeDownload = state.activeDownload
                if (activeDownload != null &&
                    activeDownload.status != DownloadRepository.STATUS_COMPLETED &&
                    activeDownload.status != DownloadRepository.STATUS_CANCELLED
                ) {
                    DownloadProgressPill(
                        download = activeDownload,
                        onCancel = viewModel::cancelActiveDownload
                    )
                }
            }

            item {
                // Minimal, unobtrusive caption: a small inline info glyph that
                // opens the full explanation, sized to match the body text.
                Text(
                    text = stringResourceCompat(R.string.acquire_info_short),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .fillMaxWidth()
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResourceCompat(R.string.acquire_info_link),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(vertical = 4.dp)
                            .clickableNoIndication { showAcquireInfo = true }
                    )
                }
            }

            item {
                TextButton(onClick = onOpenVersions) {
                    Icon(
                        Icons.Outlined.SystemUpdate,
                        contentDescription = null,
                        modifier = Modifier.width(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResourceCompat(R.string.download_choose_version))
                }
            }

            if (app.price > 0.0) {
                item {
                    InlineMessage(
                        text = stringResourceCompat(R.string.discover_acquire_paid_warning),
                        icon = Icons.Outlined.Warning,
                        container = Warning.copy(alpha = 0.12f),
                        content = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            state.error?.let { error ->
                item {
                    InlineMessage(
                        text = "${errorTitle(error.kind)}: ${error.message}",
                        icon = Icons.Outlined.Warning,
                        container = MaterialTheme.colorScheme.errorContainer,
                        content = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }

            if (app.description.isNotBlank()) {
                item {
                    var expanded by remember { mutableStateOf(false) }
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = stringResourceCompat(R.string.discover_description),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = app.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = if (expanded) Int.MAX_VALUE else 6,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(onClick = { expanded = !expanded }) {
                                Text(
                                    if (expanded) stringResourceCompat(R.string.discover_less)
                                    else stringResourceCompat(R.string.discover_more)
                                )
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(vertical = 8.dp)) {
                        Text(
                            text = stringResourceCompat(R.string.discover_information),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp)
                        )
                        InfoRow(stringResourceCompat(R.string.discover_bundle), app.bundleId)
                        InfoRow(stringResourceCompat(R.string.discover_version), app.version)
                        if (app.fileSizeBytes > 0) {
                            InfoRow(stringResourceCompat(R.string.inspector_size), formatBytes(app.fileSizeBytes))
                        }
                        if (app.minOs.isNotBlank()) {
                            InfoRow(stringResourceCompat(R.string.inspector_min_os), "iOS ${app.minOs}")
                        }
                        if (app.contentRating.isNotBlank()) {
                            InfoRow(stringResourceCompat(R.string.discover_age_label), app.contentRating)
                        }
                        if (app.releaseDate.isNotBlank()) {
                            InfoRow(stringResourceCompat(R.string.discover_updated_label), app.releaseDate.take(10))
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = stringResourceCompat(R.string.discover_compatibility_body, app.minOs.ifBlank { "—" }),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            item {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResourceCompat(R.string.versions_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onOpenVersions) {
                                Text(stringResourceCompat(R.string.download_open_versions), maxLines = 1)
                            }
                        }
                        if (state.versionsLoading) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = state.versionProgress?.let {
                                        stringResourceCompat(
                                            R.string.versions_meta_progress,
                                            it.substringBefore('/').toIntOrNull() ?: 0,
                                            it.substringAfter('/').toIntOrNull() ?: 0
                                        )
                                    } ?: stringResourceCompat(R.string.versions_loading),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else if (state.versions.isEmpty()) {
                            TextButton(onClick = viewModel::loadVersions) {
                                Text(stringResourceCompat(R.string.download_open_versions))
                            }
                        } else {
                            state.versions.take(3).forEach { version ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = version.version.ifBlank { version.versionId },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = version.releaseDate.take(10),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (version.isLatest) {
                                        StatusChip(
                                            text = stringResourceCompat(R.string.versions_latest_badge),
                                            color = Success
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(hostState = snackbar)
    }

    if (showAcquireInfo) {
        AlertDialog(
            onDismissRequest = { showAcquireInfo = false },
            icon = { Icon(Icons.Outlined.CheckCircle, contentDescription = null) },
            title = { Text(stringResourceCompat(R.string.acquire_info_title)) },
            text = { Text(stringResourceCompat(R.string.acquire_info_body)) },
            confirmButton = {
                TextButton(onClick = { showAcquireInfo = false }) {
                    Text(stringResourceCompat(R.string.label_ok))
                }
            }
        )
    }
}

/**
 * The Download button morphs into this pill while a download for the app is
 * in flight: a real progress bar with the byte count, the percentage, and a
 * Cancel control. Cancelling stops the engine run, deletes partial files, and
 * the regular Download button returns.
 */
@Composable
private fun DownloadProgressPill(
    download: com.appora.app.data.db.DownloadEntity,
    onCancel: () -> Unit
) {
    val paused = download.status == DownloadRepository.STATUS_PAUSED
    val fraction = if (download.totalBytes > 0) {
        (download.bytesDownloaded.toFloat() / download.totalBytes).coerceIn(0f, 1f)
    } else {
        0f
    }
    val percent = if (download.totalBytes > 0) (fraction * 100).toInt() else null

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.CloudDownload,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            paused -> stringResourceCompat(R.string.downloads_paused)
                            download.status == DownloadRepository.STATUS_QUEUED ->
                                stringResourceCompat(R.string.downloads_queued)
                            else -> stringResourceCompat(R.string.downloads_running)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    Text(
                        text = when {
                            download.totalBytes > 0 -> stringResourceCompat(
                                R.string.downloads_progress,
                                formatBytes(download.bytesDownloaded),
                                formatBytes(download.totalBytes)
                            )
                            download.bytesDownloaded > 0 -> stringResourceCompat(
                                R.string.downloads_progress_unknown,
                                formatBytes(download.bytesDownloaded)
                            )
                            else -> stringResourceCompat(R.string.downloads_preparing)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                percent?.let {
                    Text(
                        text = "$it%",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1
                    )
                    Spacer(Modifier.width(8.dp))
                }
                IconButton(onClick = onCancel) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = stringResourceCompat(R.string.downloads_cancel),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }
    }
}
