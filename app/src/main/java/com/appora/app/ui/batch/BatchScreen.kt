package com.appora.app.ui.batch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAddCheck
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appora.app.R
import com.appora.app.data.db.OperationEntity
import com.appora.app.data.work.AcquireQueue
import com.appora.app.ui.appViewModel
import com.appora.app.ui.components.AppCard
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.EmptyState
import com.appora.app.ui.components.LoadingState
import com.appora.app.ui.components.OutlinedPill
import com.appora.app.ui.components.SearchField
import com.appora.app.ui.components.SelectionBar
import com.appora.app.ui.components.StatusChip
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.floatingBarBottomPadding
import com.appora.app.ui.components.selectionBarListExtra
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.theme.Danger
import com.appora.app.ui.theme.Success
import com.appora.app.ui.theme.Warning

@Composable
fun BatchScreen(
    onBack: () -> Unit,
    onOpenVersions: (List<Long>) -> Unit
) {
    val viewModel: BatchViewModel = appViewModel { BatchViewModel(it) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
        ApporaTopBar(
            title = stringResourceCompat(R.string.batch_title),
            subtitle = stringResourceCompat(R.string.batch_subtitle),
            onBack = onBack
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                bottom = bottomListPadding(
                    extra = if (state.selected.isNotEmpty()) selectionBarListExtra() else 24.dp
                ).calculateBottomPadding()
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text(
                    text = stringResourceCompat(R.string.batch_select_from),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(BatchSource.entries) { source ->
                        val label = when (source) {
                            BatchSource.HISTORY -> stringResourceCompat(R.string.batch_from_history)
                            BatchSource.SEARCH -> stringResourceCompat(R.string.batch_from_search)
                            BatchSource.IDS -> stringResourceCompat(R.string.batch_from_ids)
                        }
                        OutlinedPill(
                            text = label,
                            selected = source == state.source,
                            onClick = { viewModel.setSource(source) }
                        )
                    }
                }
            }

            if (state.source == BatchSource.SEARCH) {
                item {
                    // Enter on the keyboard and the button inside the field
                    // both run the search; the selection survives it.
                    SearchField(
                        value = state.query,
                        onValueChange = viewModel::setQuery,
                        hint = stringResourceCompat(R.string.discover_search_hint),
                        onSearch = viewModel::loadApps
                    )
                }
            } else if (state.source == BatchSource.IDS) {
                item {
                    Column {
                        Text(
                            text = stringResourceCompat(R.string.batch_ids_help),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        // The resolve action lives inside the field, on its
                        // right end — the same integrated circle the search
                        // tab shows — instead of a button below it, so the
                        // two sources share one visual language and the
                        // layout gains no extra vertical height.
                        OutlinedTextField(
                            value = state.idsQuery,
                            onValueChange = viewModel::setIdsQuery,
                            label = { Text(stringResourceCompat(R.string.batch_ids_hint)) },
                            minLines = 3,
                            maxLines = 8,
                            trailingIcon = {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 40.dp)
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (state.idsQuery.isNotBlank() && !state.loading) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.surfaceContainerHighest
                                            }
                                        )
                                        .clickable(
                                            enabled = state.idsQuery.isNotBlank() && !state.loading,
                                            onClick = viewModel::loadApps
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (state.loading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(
                                            Icons.Outlined.PlayArrow,
                                            contentDescription = stringResourceCompat(R.string.batch_resolve),
                                            tint = if (state.idsQuery.isNotBlank()) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            } else {
                item {
                    // The purchase history loads itself when the tab opens;
                    // this action is only a manual refresh for new purchases.
                    OutlinedButton(onClick = viewModel::loadApps, enabled = !state.loading) {
                        if (state.loading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(stringResourceCompat(R.string.batch_reload_apps), maxLines = 1)
                    }
                }
            }

            if (state.apps.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // Apps picked during earlier searches stay selected,
                        // so the count can be larger than what is on screen.
                        Text(
                            text = stringResourceCompat(R.string.purchases_selected, state.selected.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                            maxLines = 1
                        )
                        TextButton(onClick = viewModel::selectAll) {
                            Text(stringResourceCompat(R.string.action_select_all), maxLines = 1)
                        }
                        TextButton(onClick = viewModel::clearSelection) {
                            Text(stringResourceCompat(R.string.action_clear), maxLines = 1)
                        }
                    }
                }
                items(state.apps.distinctBy { it.trackId }, key = { it.trackId }, contentType = { "batch-app" }) { app ->
                    // Selection is derived per item: a toggle recomposes this
                    // row only, and no other row or the list registration.
                    val selected by remember(app.trackId) {
                        derivedStateOf { viewModel.uiState.value.selected.contains(app.trackId) }
                    }
                    val pinnedVersion = viewModel.uiState.value.pinnedVersions[app.trackId]
                    AppCard(
                        name = app.name,
                        subtitle = listOfNotNull(
                            app.developer.ifBlank { app.bundleId }.ifBlank { null },
                            pinnedVersion?.let { "version $it" }
                        ).joinToString(" · "),
                        iconUrl = app.artworkUrl,
                        selected = selected,
                        onClick = { viewModel.toggle(app) },
                        trailing = {
                            Checkbox(
                                checked = selected,
                                onCheckedChange = { viewModel.toggle(app) }
                            )
                        }
                    )
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResourceCompat(R.string.batch_all_accounts),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResourceCompat(R.string.batch_all_accounts_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(checked = state.allAccounts, onCheckedChange = viewModel::setAllAccounts)
                    }
                }
            }

            if (state.results.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(8.dp))
                    BatchResults(
                        results = state.results,
                        running = state.running,
                        paused = state.acquirePaused,
                        queueCount = state.queueCount,
                        onPause = viewModel::pause,
                        onResume = viewModel::resume,
                        onCancel = viewModel::cancel,
                        onRetry = viewModel::retryFailed,
                        onClear = viewModel::clearResults
                    )
                }
            }

            if (state.apps.isEmpty() && !state.loading) {
                item {
                    EmptyState(
                        icon = Icons.AutoMirrored.Outlined.PlaylistAddCheck,
                        title = stringResourceCompat(R.string.batch_no_apps),
                        body = stringResourceCompat(R.string.batch_no_apps_body)
                    )
                }
            }

            if (state.loading) {
                item { LoadingState(stringResourceCompat(R.string.label_loading)) }
            }
        }
        SnackbarHost(hostState = snackbar)
        }

        // Floating action bar: compact, pinned to the bottom of the screen,
        // always reachable without scrolling. The two primary actions act on
        // everything selected; "select all" and "clear selection" stay in the
        // list header above, where they are reachable without a selection.
        //
        // The actions follow the source: apps picked from the purchase
        // history are already licensed — asking to acquire them again would
        // be a redundant step — so that tab offers a direct download only,
        // exactly like the Purchase History screen itself.
        //
        // Picking a specific version only makes sense for one app at a time,
        // so that action appears exactly when a single app is selected and
        // hides itself the moment the selection grows.
        if (state.apps.isNotEmpty() && state.selected.isNotEmpty()) {
            val fromHistory = state.source == BatchSource.HISTORY
            // floatingBarBottomPadding() keeps the bar clear of any bottom
            // system UI (navigation bar on full-screen routes like this one,
            // pill navigation where a screen carries it) and imePadding()
            // lifts it above the keyboard — the actions can never end up
            // covered or untappable.
            SelectionBar(
                count = state.selected.size,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .imePadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = floatingBarBottomPadding() + 12.dp),
                actions = {
                    if (state.selected.size == 1) {
                        FilledTonalButton(
                            onClick = { viewModel.startVersions(onOpenVersions) },
                            enabled = !state.running
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.FormatListBulleted,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResourceCompat(R.string.batch_action_version),
                                maxLines = 1
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = viewModel::startDownload,
                        enabled = !state.running
                    ) {
                        Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResourceCompat(R.string.batch_action_download),
                            maxLines = 1
                        )
                    }
                    if (!fromHistory) {
                        Button(
                            onClick = viewModel::startAcquire,
                            enabled = !state.running
                        ) {
                            if (state.running) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    Icons.AutoMirrored.Outlined.PlaylistAddCheck,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResourceCompat(R.string.batch_action_acquire),
                                maxLines = 1
                            )
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun BatchResults(
    results: List<OperationEntity>,
    running: Boolean,
    paused: Boolean,
    queueCount: Int,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onClear: () -> Unit
) {
    val success = results.count { it.status == "SUCCESS" }
    val failed = results.count { it.status == "FAILED" }
    val skipped = results.count { it.status == "SKIPPED" }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = if (running) {
                    stringResourceCompat(
                        R.string.batch_running,
                        results.count { it.status == "SUCCESS" || it.status == "FAILED" },
                        results.size
                    )
                } else {
                    stringResourceCompat(R.string.batch_finished)
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResourceCompat(R.string.batch_finished_body, success, failed, skipped),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (running) {
                // Everything in the acquisition queue, this batch included.
                Text(
                    text = stringResourceCompat(R.string.batch_queue_count, queueCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (running) {
                    if (paused) {
                        TextButton(onClick = onResume) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.width(16.dp))
                            Text(stringResourceCompat(R.string.batch_resume), maxLines = 1)
                        }
                    } else {
                        TextButton(onClick = onPause) {
                            Text(stringResourceCompat(R.string.batch_pause), maxLines = 1)
                        }
                    }
                    TextButton(onClick = onCancel) {
                        Text(
                            stringResourceCompat(R.string.batch_cancel),
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1
                        )
                    }
                } else {
                    TextButton(onClick = onRetry, enabled = failed > 0) {
                        Text(stringResourceCompat(R.string.batch_retry_failed), maxLines = 1)
                    }
                    TextButton(onClick = onClear) {
                        Text(stringResourceCompat(R.string.batch_clear), maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            results.forEach { result ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = result.appName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = result.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    StatusChip(
                        text = when (result.status) {
                            AcquireQueue.STATUS_SUCCESS -> stringResourceCompat(
                                if (result.message == "Already owned") {
                                    R.string.batch_item_already_owned
                                } else {
                                    R.string.batch_item_acquired
                                }
                            )
                            AcquireQueue.STATUS_RUNNING -> stringResourceCompat(R.string.batch_item_acquiring)
                            AcquireQueue.STATUS_SKIPPED -> stringResourceCompat(R.string.batch_item_skipped)
                            AcquireQueue.STATUS_FAILED -> stringResourceCompat(R.string.batch_item_failed)
                            else -> stringResourceCompat(R.string.batch_item_queued)
                        },
                        color = when (result.status) {
                            "SUCCESS" -> Success
                            "FAILED" -> Danger
                            "SKIPPED" -> Warning
                            "RUNNING" -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}
