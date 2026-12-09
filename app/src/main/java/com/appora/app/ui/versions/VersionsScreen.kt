package com.appora.app.ui.versions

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.appora.app.R
import com.appora.app.data.db.VersionEntity
import com.appora.app.data.plist.string
import com.appora.app.ui.appViewModelWithSavedState
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.EmptyState
import com.appora.app.ui.components.ErrorState
import com.appora.app.ui.components.LoadingState
import com.appora.app.ui.components.SelectionBar
import com.appora.app.ui.components.StatusChip
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.floatingBarBottomPadding
import com.appora.app.ui.components.errorBody
import com.appora.app.ui.components.errorTitle
import com.appora.app.ui.components.selectionBarListExtra
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.theme.Success
import com.appora.app.ui.theme.Warning

@Composable
fun VersionsScreen(onBack: () -> Unit) {
    val viewModel: VersionsViewModel = appViewModelWithSavedState { container, handle ->
        VersionsViewModel(container, handle)
    }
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
            title = state.appName.ifBlank { stringResourceCompat(R.string.versions_title) },
            subtitle = if (state.batchMode) {
                "${state.queueIndex + 1} / ${state.queue.size} · ${stringResourceCompat(R.string.versions_subtitle)}"
            } else {
                stringResourceCompat(R.string.versions_subtitle)
            },
            onBack = onBack,
            actions = {
                if (state.batchMode) {
                    TextButton(onClick = viewModel::skipCurrent) {
                        Icon(Icons.Filled.SkipNext, contentDescription = null)
                        Text(stringResourceCompat(R.string.action_continue), maxLines = 1)
                    }
                }
            }
        )

        if (state.batchDone) {
            EmptyState(
                icon = Icons.Outlined.TaskAlt,
                title = stringResourceCompat(R.string.batch_finished),
                body = stringResourceCompat(R.string.downloads_batch_hint),
                actionLabel = stringResourceCompat(R.string.action_done),
                onAction = onBack
            )
            return@Column
        }

        when {
            state.loading -> {
                LoadingState(
                    label = stringResourceCompat(R.string.versions_loading)
                )
            }

            state.error != null -> {
                ErrorState(
                    title = errorTitle(state.error!!.kind),
                    body = errorBody(state.error!!.kind),
                    retryLabel = stringResourceCompat(R.string.action_retry),
                    onRetry = viewModel::retry
                )
            }

            state.versions.isEmpty() -> {
                EmptyState(
                    icon = Icons.Outlined.SystemUpdate,
                    title = stringResourceCompat(R.string.versions_empty),
                    body = stringResourceCompat(R.string.versions_empty_body)
                )
            }

            else -> {
                // Metadata resolves in the background after the list is shown;
                // this compact banner keeps the user informed without blocking.
                if (state.resolving) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (state.total > 0) {
                                stringResourceCompat(
                                    R.string.versions_meta_progress,
                                    state.resolved,
                                    state.total
                                )
                            } else {
                                stringResourceCompat(R.string.versions_loading)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        bottom = bottomListPadding(
                            extra = if (state.selected.isNotEmpty()) selectionBarListExtra() else 24.dp
                        ).calculateBottomPadding()
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResourceCompat(R.string.versions_select),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (state.selected.isNotEmpty()) {
                                TextButton(onClick = viewModel::clearSelection) {
                                    Text(stringResourceCompat(R.string.action_clear), maxLines = 1)
                                }
                            }
                            TextButton(onClick = viewModel::selectAll) {
                                Text(stringResourceCompat(R.string.action_select_all), maxLines = 1)
                            }
                        }
                    }
                    items(state.versions.distinctBy { it.versionId }, key = { it.versionId }) { version ->
                        VersionRow(
                            version = version,
                            selected = version.versionId in state.selected,
                            onToggle = { viewModel.toggle(version.versionId) }
                        )
                    }
                }
            }
        }

        SnackbarHost(hostState = snackbar)
        }

        // Floating bottom bar: Download stays reachable without scrolling,
        // and the list above reserves space for it, so nothing is covered.
        if (state.selected.isNotEmpty()) {
            SelectionBar(
                count = state.selected.size,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .imePadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = floatingBarBottomPadding() + 12.dp),
                actions = {
                    Button(
                        onClick = viewModel::downloadSelected,
                        enabled = !state.busy
                    ) {
                        Icon(
                            Icons.Outlined.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.width(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResourceCompat(
                                R.string.versions_download_selected,
                                state.selected.size
                            ),
                            maxLines = 1
                        )
                    }
                }
            )
        }
    }
}

@Composable
private fun VersionRow(
    version: VersionEntity,
    selected: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        onClick = onToggle,
        shape = MaterialTheme.shapes.large,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(checked = selected, onCheckedChange = { onToggle() })
            Spacer(Modifier.width(4.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = version.version.ifBlank {
                            stringResourceCompat(R.string.versions_id, version.versionId)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (version.isLatest) {
                        Spacer(Modifier.width(8.dp))
                        StatusChip(
                            text = stringResourceCompat(R.string.versions_latest_badge),
                            color = Success
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                val details = buildList {
                    if (version.releaseDate.isNotBlank()) add(version.releaseDate.take(10))
                    if (version.minOs.isNotBlank()) add("iOS ${version.minOs}+")
                    add("ID ${version.versionId}")
                }
                Text(
                    text = details.joinToString("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                if (version.version.isBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResourceCompat(R.string.versions_meta_failed),
                        style = MaterialTheme.typography.labelSmall,
                        color = Warning,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
