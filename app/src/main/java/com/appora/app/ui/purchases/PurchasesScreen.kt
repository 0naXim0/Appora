package com.appora.app.ui.purchases

import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import com.appora.app.data.db.PurchaseEntity
import com.appora.app.data.plist.string
import com.appora.app.ui.appViewModel
import com.appora.app.ui.components.AppIconSmall
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.EmptyState
import com.appora.app.ui.components.ErrorState
import com.appora.app.ui.components.OutlinedPill
import com.appora.app.ui.components.PlatformChips
import com.appora.app.ui.components.SearchField
import com.appora.app.ui.components.SelectionBar
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.floatingBarBottomPadding
import com.appora.app.ui.components.errorBody
import com.appora.app.ui.components.errorTitle
import com.appora.app.ui.components.platformLabel
import com.appora.app.ui.components.selectionBarListExtra
import com.appora.app.ui.components.stringResourceCompat

@Composable
fun PurchasesScreen(
    onBack: () -> Unit,
    onOpenVersions: (Long) -> Unit
) {
    val viewModel: PurchasesViewModel = appViewModel { PurchasesViewModel(it) }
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
                title = stringResourceCompat(R.string.purchases_title),
                subtitle = state.account?.let {
                    stringResourceCompat(R.string.purchases_subtitle, it.email)
                } ?: stringResourceCompat(R.string.purchases_requires_account),
                onBack = onBack,
                actions = {
                    IconButton(onClick = viewModel::sync, enabled = !state.syncing) {
                        if (state.syncing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                Icons.Filled.Sync,
                                contentDescription = stringResourceCompat(R.string.purchases_sync),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )

            Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                SearchField(
                    value = state.query,
                    onValueChange = viewModel::setQuery,
                    hint = stringResourceCompat(R.string.purchases_search_hint)
                )
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(PurchaseFilter.entries) { filter ->
                        OutlinedPill(
                            text = filter.platform?.let { platformLabel(it) }
                                ?: stringResourceCompat(R.string.purchases_filter_all),
                            selected = filter == state.filter,
                            onClick = { viewModel.setFilter(filter) }
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }

            if (state.syncing) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(
                        text = if (state.syncProgress > 0) {
                            stringResourceCompat(R.string.purchases_syncing_count, state.syncProgress)
                        } else {
                            stringResourceCompat(R.string.purchases_syncing)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            state.error?.let { error ->
                ErrorState(
                    title = errorTitle(error.kind),
                    body = errorBody(error.kind),
                    retryLabel = stringResourceCompat(R.string.action_retry),
                    onRetry = viewModel::sync
                )
            }

            when {
                state.account == null -> {
                    EmptyState(
                        icon = Icons.Outlined.History,
                        title = stringResourceCompat(R.string.purchases_empty),
                        body = stringResourceCompat(R.string.purchases_requires_account)
                    )
                }

                !state.syncing && state.visible.isEmpty() -> {
                    EmptyState(
                        icon = Icons.Outlined.ShoppingBag,
                        title = stringResourceCompat(R.string.purchases_empty),
                        body = stringResourceCompat(R.string.purchases_empty_body),
                        actionLabel = stringResourceCompat(R.string.purchases_sync),
                        onAction = viewModel::sync
                    )
                }

                else -> {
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
                                    text = stringResourceCompat(R.string.purchases_sort_date),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                TextButton(onClick = viewModel::selectAllVisible) {
                                    Text(stringResourceCompat(R.string.action_select_all), maxLines = 1)
                                }
                                if (state.selected.isNotEmpty()) {
                                    TextButton(onClick = viewModel::clearSelection) {
                                        Text(stringResourceCompat(R.string.action_clear), maxLines = 1)
                                    }
                                }
                            }
                        }
                        items(state.visible, key = { it.trackId }) { purchase ->
                            PurchaseRow(
                                purchase = purchase,
                                selected = purchase.trackId in state.selected,
                                onToggle = { viewModel.toggle(purchase.trackId) }
                            )
                        }
                        item {
                            Text(
                                text = stringResourceCompat(R.string.purchases_page_end),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    }
                }
            }
            SnackbarHost(hostState = snackbar)
        }

        // Floating selection bar: the actions for the current selection stay
        // pinned at the bottom of the screen, always reachable without
        // scrolling, and they never overlap the list's last row (the list
        // reserves space through selectionBarListExtra).
        //
        // Purchase-history items are already licensed — they only appear here
        // because Apple tied them to the account — so the only actions are a
        // direct Download and, for a single app, the choice of a specific
        // version. There is deliberately no "Acquire Licenses" action here:
        // re-acquiring an already-owned license is a redundant step.
        if (state.selected.isNotEmpty()) {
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
                            onClick = { state.selected.first().let(onOpenVersions) },
                            enabled = !state.busy
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.FormatListBulleted,
                                contentDescription = null,
                                modifier = Modifier.width(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResourceCompat(R.string.batch_action_version),
                                maxLines = 1
                            )
                        }
                    }
                    Button(
                        onClick = viewModel::downloadSelected,
                        enabled = !state.busy
                    ) {
                        if (state.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                Icons.Outlined.CloudDownload,
                                contentDescription = null,
                                modifier = Modifier.width(18.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResourceCompat(
                                R.string.purchases_download_count,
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

/**
 * One app of the purchase history. The platforms Apple reported for it are
 * shown as chips under the name, so the user sees on which devices the app
 * really runs before selecting it for a download.
 */
@Composable
private fun PurchaseRow(purchase: PurchaseEntity, selected: Boolean, onToggle: () -> Unit) {
    val border = if (selected) {
        Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(18.dp))
    } else {
        Modifier
    }
    Surface(
        onClick = onToggle,
        modifier = Modifier
            .fillMaxWidth()
            .then(border),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        }
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIconSmall(url = purchase.artworkUrl, name = purchase.name)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp)
                ) {
                    Text(
                        text = purchase.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val date = purchase.purchaseDate.take(10)
                    if (date.isNotBlank()) {
                        Text(
                            text = date,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                Checkbox(checked = selected, onCheckedChange = { onToggle() })
            }
            PlatformChips(
                platforms = purchase.platforms,
                modifier = Modifier.padding(top = 8.dp, end = 8.dp)
            )
        }
    }
}
