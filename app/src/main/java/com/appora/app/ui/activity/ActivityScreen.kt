package com.appora.app.ui.activity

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.PlaylistAddCheck
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.appora.app.R
import com.appora.app.data.db.ActivityEntity
import com.appora.app.di.AppContainer
import com.appora.app.ui.appViewModel
import com.appora.app.ui.components.ApporaTopBar
import com.appora.app.ui.components.ConfirmDialog
import com.appora.app.ui.components.EmptyState
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.formatRelativeTime
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.theme.Danger
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ActivityUiState(val activity: List<ActivityEntity> = emptyList())

/** The whole history of what Appora did on this device. */
class ActivityViewModel(private val container: AppContainer) : ViewModel() {

    val uiState: StateFlow<ActivityUiState> = container.activityRepository.recent
        .map { ActivityUiState(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ActivityUiState())

    fun clear() {
        viewModelScope.launch { container.activityRepository.clear() }
    }
}

/**
 * Recent Activity, on its own screen. The same activity data the Home screen
 * used to show a slice of, grouped by day so a longer history stays readable.
 */
@Composable
fun ActivityScreen(onBack: () -> Unit) {
    val viewModel: ActivityViewModel = appViewModel { ActivityViewModel(it) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        ApporaTopBar(
            title = stringResourceCompat(R.string.activity_title),
            subtitle = stringResourceCompat(R.string.activity_subtitle),
            onBack = onBack,
            actions = {
                if (state.activity.isNotEmpty()) {
                    TextButton(onClick = { confirmClear = true }) {
                        Text(
                            text = stringResourceCompat(R.string.home_clear_activity),
                            color = Danger,
                            maxLines = 1
                        )
                    }
                }
            }
        )

        if (state.activity.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.History,
                title = stringResourceCompat(R.string.activity_empty_title),
                body = stringResourceCompat(R.string.activity_empty_body)
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = 6.dp,
                    bottom = bottomListPadding().calculateBottomPadding() + 12.dp
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                state.activity
                    .groupBy { dayOf(it.timestamp) }
                    .forEach { (day, entries) ->
                        item(key = "day-$day") { DayHeader(label = dayLabel(day)) }
                        entries.forEach { entry ->
                            item(key = entry.id) { ActivityRow(entry) }
                        }
                    }
            }
        }
    }

    if (confirmClear) {
        ConfirmDialog(
            title = stringResourceCompat(R.string.activity_clear_title),
            body = stringResourceCompat(R.string.activity_clear_body),
            confirmLabel = stringResourceCompat(R.string.home_clear_activity),
            onConfirm = {
                viewModel.clear()
                confirmClear = false
            },
            onDismiss = { confirmClear = false }
        )
    }
}

@Composable
private fun DayHeader(label: String) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 2.dp),
        maxLines = 1
    )
}

private fun dayOf(timestamp: Long): LocalDate = java.time.Instant.ofEpochMilli(timestamp)
    .atZone(java.time.ZoneId.systemDefault())
    .toLocalDate()

@Composable
private fun dayLabel(day: LocalDate): String {
    val today = LocalDate.now()
    return when (day) {
        today -> stringResourceCompat(R.string.activity_group_today)
        today.minusDays(1) -> stringResourceCompat(R.string.activity_group_yesterday)
        else -> day.format(DATE_FORMAT)
    }
}

/** The icon of what kind of thing the entry is about. */
private fun iconOf(type: String): ImageVector = when (type) {
    "download" -> Icons.Outlined.CloudDownload
    "acquire" -> Icons.AutoMirrored.Outlined.PlaylistAddCheck
    "library" -> Icons.AutoMirrored.Outlined.LibraryBooks
    "account" -> Icons.Outlined.Person
    else -> Icons.Outlined.History
}

@Composable
private fun ActivityRow(activity: ActivityEntity) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                iconOf(activity.type),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(
                text = activity.title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = activity.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = formatRelativeTime(activity.timestamp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d")
