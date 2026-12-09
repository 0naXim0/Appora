package com.appora.app.ui.discover

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.appora.app.R
import com.appora.app.data.plist.string
import com.appora.app.ui.appViewModel
import com.appora.app.ui.components.AccountAvatar
import com.appora.app.ui.components.AppCard
import com.appora.app.ui.components.EmptyState
import com.appora.app.ui.components.ErrorState
import com.appora.app.ui.components.OutlinedPill
import com.appora.app.ui.components.SearchField
import com.appora.app.ui.components.ShimmerList
import com.appora.app.ui.components.StatusChip
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.errorBody
import com.appora.app.ui.components.errorTitle
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.theme.Success

private val SUGGESTIONS = listOf("Telegram", "Minecraft", "Instagram", "Spotify", "WhatsApp", "YouTube")

@Composable
fun DiscoverScreen(
    onOpenDetail: (Long) -> Unit,
    onOpenAccounts: () -> Unit
) {
    val viewModel: DiscoverViewModel = appViewModel { DiscoverViewModel(it) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResourceCompat(R.string.discover_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = if (state.hasAccount) {
                        stringResourceCompat(R.string.discover_metadata_source)
                    } else {
                        stringResourceCompat(R.string.discover_search_requires_account)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            AccountAvatar(
                email = "A",
                colorHex = "#5B6CFF",
                size = 38,
                modifier = Modifier.clickable(onClick = onOpenAccounts)
            )
        }

        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            SearchField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                hint = stringResourceCompat(R.string.discover_search_id_hint),
                onSearch = viewModel::submit
            )
            Spacer(Modifier.height(10.dp))
            FilterRow(selected = state.filter, onSelect = viewModel::setFilter)
        }

        when {
            state.loading -> {
                Spacer(Modifier.height(12.dp))
                ShimmerList(itemCount = 5)
            }

            state.error != null -> {
                ErrorState(
                    title = errorTitle(state.error!!.kind),
                    body = errorBody(state.error!!.kind),
                    retryLabel = stringResourceCompat(R.string.discover_retry_catalog),
                    onRetry = viewModel::retry
                )
            }

            state.query.isBlank() -> {
                InitialHero(onSuggestion = viewModel::setQuery)
            }

            state.visible.isEmpty() -> {
                EmptyState(
                    icon = Icons.Outlined.Search,
                    title = stringResourceCompat(R.string.discover_empty, state.query.trim()),
                    body = stringResourceCompat(R.string.discover_empty_body)
                )
            }

            else -> {
                Text(
                    text = stringResourceCompat(R.string.discover_results_count, state.visible.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                )
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = bottomListPadding().calculateBottomPadding()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(state.visible, key = { it.trackId }) { app ->
                        val owned = app.trackId in state.ownedIds
                        AppCard(
                            name = app.name,
                            subtitle = app.developer.ifBlank { app.bundleId },
                            iconUrl = app.artworkUrl,
                            onClick = { onOpenDetail(app.trackId) },
                            trailing = {
                                if (owned) {
                                    StatusChip(
                                        text = stringResourceCompat(R.string.discover_owned),
                                        color = Success
                                    )
                                } else if (app.price > 0.0) {
                                    Text(
                                        text = stringResourceCompat(R.string.discover_paid, app.price.toString()),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1
                                    )
                                } else {
                                    Text(
                                        text = stringResourceCompat(R.string.discover_free),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterRow(selected: DiscoverFilter, onSelect: (DiscoverFilter) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(DiscoverFilter.entries) { filter ->
            OutlinedPill(
                text = when (filter) {
                    DiscoverFilter.ALL -> stringResourceCompat(R.string.discover_filter_all)
                    DiscoverFilter.FREE -> stringResourceCompat(R.string.discover_filter_free)
                    DiscoverFilter.PAID -> stringResourceCompat(R.string.discover_filter_paid)
                    DiscoverFilter.OWNED -> stringResourceCompat(R.string.discover_filter_owned)
                },
                selected = filter == selected,
                onClick = { onSelect(filter) }
            )
        }
    }
}

@Composable
private fun InitialHero(onSuggestion: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 24.dp)
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Icon(
                    Icons.Outlined.Storefront,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 16.dp)
                )
                Text(
                    text = stringResourceCompat(R.string.discover_initial_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResourceCompat(R.string.discover_initial_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResourceCompat(R.string.discover_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(10.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(SUGGESTIONS) { suggestion ->
                OutlinedPill(
                    text = suggestion,
                    selected = false,
                    onClick = { onSuggestion(suggestion) }
                )
            }
        }
    }
}
