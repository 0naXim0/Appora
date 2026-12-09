package com.appora.app.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.appora.app.R
import com.appora.app.data.db.DownloadEntity
import com.appora.app.data.plist.string
import com.appora.app.data.repo.DownloadRepository
import com.appora.app.ui.appViewModel
import com.appora.app.ui.components.AppIconSmall
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.EmptyState
import com.appora.app.ui.components.StatusChip
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.downloadSubtitle
import com.appora.app.ui.components.formatBytes
import com.appora.app.ui.components.formatFileSize
import com.appora.app.ui.components.formatRate
import com.appora.app.ui.components.formatRelativeTime
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.navigation.navigateToTab
import com.appora.app.ui.theme.Danger
import com.appora.app.ui.theme.Success
import com.appora.app.ui.theme.Warning
import kotlin.math.min
import kotlinx.coroutines.flow.first

@Composable
fun DownloadsScreen(onOpenLibrary: () -> Unit) {
    val viewModel: DownloadsViewModel = appViewModel { DownloadsViewModel(it) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        ApporaTopBar(
            title = stringResourceCompat(R.string.downloads_title),
            subtitle = stringResourceCompat(R.string.downloads_subtitle),
            actions = {
                // The download folder itself is chosen on the Library screen,
                // where the collection it fills is shown.
                IconButton(onClick = viewModel::clearCompleted) {
                    Icon(
                        Icons.Outlined.DoneAll,
                        contentDescription = stringResourceCompat(R.string.downloads_clear_completed),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )

        // ScrollableTabRow gives every tab its intrinsic width — the label
        // and its count badge are always FULLY visible. A fixed TabRow forced
        // all three tabs to share the screen width, which cropped "Completed"
        // on narrow screens no matter how the label shrank; with scrolling,
        // width pressure turns into a swipe instead of a truncation.
        ScrollableTabRow(
            selectedTabIndex = state.tab.ordinal,
            edgePadding = 16.dp
        ) {
            DownloadsTab.entries.forEach { tab ->
                Tab(
                    selected = state.tab == tab,
                    onClick = { viewModel.setTab(tab) },
                    text = {
                        val label = when (tab) {
                            DownloadsTab.ACTIVE -> stringResourceCompat(R.string.downloads_active)
                            DownloadsTab.COMPLETED -> stringResourceCompat(R.string.downloads_completed)
                            DownloadsTab.FAILED -> stringResourceCompat(R.string.downloads_failed)
                        }
                        val count = when (tab) {
                            DownloadsTab.ACTIVE -> state.active.size
                            DownloadsTab.COMPLETED -> state.completed.size
                            DownloadsTab.FAILED -> state.failed.size
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.tab == tab) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                softWrap = false
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(
                                        if (state.tab == tab) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                        } else {
                                            MaterialTheme.colorScheme.surfaceVariant
                                        }
                                    )
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = count.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (state.tab == tab) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                )
            }
        }

        val items = when (state.tab) {
            DownloadsTab.ACTIVE -> state.active
            DownloadsTab.COMPLETED -> state.completed
            DownloadsTab.FAILED -> state.failed
        }

        if (items.isEmpty()) {
            val (icon, title) = when (state.tab) {
                DownloadsTab.ACTIVE ->
                    Icons.Outlined.CloudDownload to stringResourceCompat(R.string.downloads_empty_active)
                DownloadsTab.COMPLETED ->
                    Icons.Outlined.DoneAll to stringResourceCompat(R.string.downloads_empty_completed)
                DownloadsTab.FAILED ->
                    Icons.Outlined.ErrorOutline to stringResourceCompat(R.string.downloads_empty_failed)
            }
            EmptyState(
                icon = icon,
                title = title,
                body = stringResourceCompat(R.string.downloads_batch_hint),
                modifier = Modifier.padding(top = 12.dp),
                // Only the completed downloads live on in the Library.
                actionLabel = if (state.tab == DownloadsTab.COMPLETED) {
                    stringResourceCompat(R.string.downloads_open_library)
                } else {
                    null
                },
                onAction = if (state.tab == DownloadsTab.COMPLETED) onOpenLibrary else null
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                // The same 12 dp gap between the tab controls and the first
                // card in every tab.
                contentPadding = PaddingValues(start = 20.dp, top = 12.dp, end = 20.dp, bottom = bottomListPadding().calculateBottomPadding()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(items, key = { it.id }) { download ->
                    DownloadRow(
                        download = download,
                        busy = download.id in state.busyIds,
                        fileSize = state.sizeOf(download),
                        waitingForWifi = state.waitingForWifi(download),
                        bytesPerSecond = if (download.status == DownloadRepository.STATUS_RUNNING) {
                            state.rates[download.id]
                        } else {
                            null
                        },
                        onPause = { viewModel.pause(download.id) },
                        onResume = { viewModel.resume(download.id) },
                        onRetry = { viewModel.retry(download.id) },
                        onCancel = { viewModel.cancel(download.id) },
                        onRemove = { viewModel.remove(download.id) },
                        onOpenLibrary = onOpenLibrary
                    )
                }
            }
        }
        SnackbarHost(hostState = snackbar)
    }
}

@Composable
private fun DownloadRow(
    download: DownloadEntity,
    busy: Boolean,
    fileSize: Long,
    waitingForWifi: Boolean,
    bytesPerSecond: Double?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onOpenLibrary: () -> Unit
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconSmall(url = download.artworkUrl, name = download.appName)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp)
                ) {
                    Text(
                        text = download.appName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = downloadSubtitle(download),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // While the package is checked and saved the row is still
                // "running", but "Finishing" says what is going on.
                StatusChip(
                    text = if (download.phase != null) {
                        stringResourceCompat(R.string.downloads_finishing_status)
                    } else {
                        statusLabel(download.status)
                    },
                    color = statusColor(download.status)
                )
            }

            if (download.status == DownloadRepository.STATUS_QUEUED ||
                download.status == DownloadRepository.STATUS_RUNNING ||
                download.status == DownloadRepository.STATUS_PAUSED
            ) {
                Spacer(Modifier.height(10.dp))
                // After the last byte arrived the worker verifies, saves and
                // registers the package (phase); the bar then stays full.
                val finishing = download.phase != null
                val known = download.totalBytes > 0
                val fraction = when {
                    finishing -> 1f
                    known -> (download.bytesDownloaded.toFloat() / download.totalBytes).coerceIn(0f, 1f)
                    else -> 0f
                }
                if (!finishing && !known && download.status == DownloadRepository.STATUS_RUNNING) {
                    // The size is not known yet: show activity without a fake percentage.
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = when {
                            finishing -> stringResourceCompat(R.string.downloads_finishing_status)
                            download.status == DownloadRepository.STATUS_RUNNING ->
                                stringResourceCompat(R.string.downloads_status_downloading)
                            download.status == DownloadRepository.STATUS_PAUSED ->
                                stringResourceCompat(R.string.downloads_paused)
                            waitingForWifi -> stringResourceCompat(R.string.downloads_waiting_wifi)
                            else -> stringResourceCompat(R.string.downloads_queued)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (finishing || known) {
                        Text(
                            text = "${(fraction * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                    }
                }
                // Rate and remaining time are sampled by the screen from the
                // byte counts of the running row.
                val rate = bytesPerSecond ?: 0.0
                val extras = listOfNotNull(
                    formatRate(rate).takeIf { it.isNotEmpty() }
                        ?.let { stringResourceCompat(R.string.downloads_rate, it) },
                    if (known && rate > 0.0) {
                        remainingLabel(((download.totalBytes - download.bytesDownloaded) / rate).toLong())
                    } else {
                        null
                    }
                ).joinToString("  ·  ")
                val progressText = when {
                    known -> formatBytes(download.bytesDownloaded) + " / " + formatBytes(download.totalBytes)
                    download.status == DownloadRepository.STATUS_RUNNING -> stringResourceCompat(
                        R.string.downloads_progress_unknown,
                        formatBytes(download.bytesDownloaded)
                    )
                    // A waiting download has no size until the engine starts it.
                    else -> stringResourceCompat(R.string.downloads_size_pending)
                }
                Text(
                    text = if (extras.isEmpty()) progressText else "$progressText  ·  $extras",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            download.error?.let { error ->
                Spacer(Modifier.height(6.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = download.completedAt?.let { formatRelativeTime(it) }
                        ?: formatRelativeTime(download.createdAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                when (download.status) {
                    DownloadRepository.STATUS_RUNNING, DownloadRepository.STATUS_QUEUED -> {
                        TextButton(onClick = onPause, enabled = !busy) {
                            Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.width(16.dp))
                            Text(stringResourceCompat(R.string.downloads_pause), maxLines = 1)
                        }
                        IconButton(onClick = onCancel, enabled = !busy) {
                            Icon(
                                Icons.Outlined.Cancel,
                                contentDescription = stringResourceCompat(R.string.downloads_cancel),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    DownloadRepository.STATUS_PAUSED -> {
                        TextButton(onClick = onResume, enabled = !busy) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.width(16.dp))
                            Text(stringResourceCompat(R.string.downloads_resume), maxLines = 1)
                        }
                        IconButton(onClick = onCancel, enabled = !busy) {
                            Icon(
                                Icons.Outlined.Cancel,
                                contentDescription = stringResourceCompat(R.string.downloads_cancel),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    DownloadRepository.STATUS_FAILED -> {
                        TextButton(onClick = onRetry, enabled = !busy) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.width(16.dp))
                            Text(stringResourceCompat(R.string.downloads_retry), maxLines = 1)
                        }
                        IconButton(onClick = onRemove, enabled = !busy) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = stringResourceCompat(R.string.downloads_remove),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DownloadRepository.STATUS_CANCELLED -> {
                        // A cancelled download stays actionable: one tap
                        // re-queues it from scratch.
                        TextButton(onClick = onRetry, enabled = !busy) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.width(16.dp))
                            Text(stringResourceCompat(R.string.downloads_retry), maxLines = 1)
                        }
                        IconButton(onClick = onRemove, enabled = !busy) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = stringResourceCompat(R.string.downloads_remove),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DownloadRepository.STATUS_COMPLETED -> {
                        Text(
                            text = formatFileSize(fileSize),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                        // Goes through navigateToTab, so Library is never
                        // stacked on top of Downloads.
                        TextButton(onClick = onOpenLibrary) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.width(16.dp))
                            Text(stringResourceCompat(R.string.downloads_open_library), maxLines = 1)
                        }
                    }

                    else -> {
                        if (busy) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun statusLabel(status: String): String = when (status) {
    DownloadRepository.STATUS_QUEUED -> stringResourceCompat(R.string.downloads_queued)
    DownloadRepository.STATUS_RUNNING -> stringResourceCompat(R.string.downloads_running)
    DownloadRepository.STATUS_PAUSED -> stringResourceCompat(R.string.downloads_paused)
    DownloadRepository.STATUS_COMPLETED -> stringResourceCompat(R.string.downloads_completed_status)
    DownloadRepository.STATUS_FAILED -> stringResourceCompat(R.string.downloads_failed_status)
    DownloadRepository.STATUS_CANCELLED -> stringResourceCompat(R.string.downloads_cancelled)
    else -> status
}

@Composable
private fun statusColor(status: String) = when (status) {
    DownloadRepository.STATUS_RUNNING, DownloadRepository.STATUS_QUEUED -> MaterialTheme.colorScheme.primary
    DownloadRepository.STATUS_PAUSED -> Warning
    DownloadRepository.STATUS_COMPLETED -> Success
    DownloadRepository.STATUS_FAILED -> Danger
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Remaining time of a download from its seconds: "45 s left", "3 min left", "1 h 20 min left". */
@Composable
private fun remainingLabel(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    return when {
        safe < 60 -> stringResourceCompat(R.string.downloads_eta_seconds, safe)
        safe < 3600 -> stringResourceCompat(R.string.downloads_eta_minutes, safe / 60)
        else -> stringResourceCompat(R.string.downloads_eta_hours, safe / 3600, (safe % 3600) / 60)
    }
}
