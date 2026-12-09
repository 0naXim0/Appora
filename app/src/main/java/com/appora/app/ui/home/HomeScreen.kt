package com.appora.app.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.FindInPage
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.appora.app.R
import com.appora.app.data.db.AccountEntity
import com.appora.app.data.db.DownloadEntity
import com.appora.app.ui.appViewModel
import com.appora.app.ui.components.AccountAvatar
import com.appora.app.ui.components.AppIconSmall
import com.appora.app.ui.components.GradientHero
import com.appora.app.ui.components.SectionHeader
import com.appora.app.ui.components.StatusChip
import com.appora.app.ui.components.bottomListPadding
import com.appora.app.ui.components.downloadSubtitle
import com.appora.app.ui.components.formatBytes
import com.appora.app.ui.components.formatRelativeTime
import com.appora.app.ui.components.stringResourceCompat
import com.appora.app.ui.theme.HeroContainer
import com.appora.app.ui.theme.HeroMuted
import com.appora.app.ui.theme.HeroOn
import com.appora.app.ui.theme.Success
import java.util.Calendar

@Composable
fun HomeScreen(
    onOpenAccounts: () -> Unit,
    onOpenActivity: () -> Unit,
    onOpenPurchases: () -> Unit,
    onOpenInspector: () -> Unit,
    onOpenBatch: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val viewModel: HomeViewModel = appViewModel { HomeViewModel(it) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = bottomListPadding()
    ) {
        item {
            Row(
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResourceCompat(R.string.home_greeting, greeting()),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = if (state.account != null) stringResourceCompat(R.string.home_signed_in)
                        else stringResourceCompat(R.string.home_not_signed_in),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // Settings is always one tap away, signed in or not: it does
                // not depend on any account.
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = stringResourceCompat(R.string.settings_title),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            AccountHero(
                account = state.account,
                onOpenAccounts = onOpenAccounts
            )
        }

        item {
            SectionHeader(title = stringResourceCompat(R.string.home_quick_actions))
            QuickActions(
                onActivity = onOpenActivity,
                onHistory = onOpenPurchases,
                onInspector = onOpenInspector,
                onBatch = onOpenBatch
            )
        }

        if (state.activeDownloads.isNotEmpty()) {
            item {
                SectionHeader(
                    title = stringResourceCompat(R.string.home_active_downloads),
                    actionLabel = stringResourceCompat(R.string.action_view_all),
                    onAction = onOpenDownloads
                )
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.activeDownloads.forEach { download ->
                        ActiveDownloadRow(download)
                    }
                }
            }
        }

        if (state.recentDownloads.isNotEmpty()) {
            item {
                SectionHeader(
                    title = stringResourceCompat(R.string.home_recent_downloads),
                    actionLabel = stringResourceCompat(R.string.action_view_all),
                    onAction = onOpenDownloads
                )
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    state.recentDownloads.forEach { download ->
                        RecentDownloadRow(download)
                    }
                }
            }
        }
    }
}

@Composable
private fun greeting(): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when {
        hour < 12 -> "morning"
        hour < 18 -> "afternoon"
        else -> "evening"
    }
}

@Composable
private fun AccountHero(
    account: AccountEntity?,
    onOpenAccounts: () -> Unit
) {
    if (account == null) {
        // No account yet. The card is laid out top to bottom, so nothing has
        // to share a row with the text: the title and the explanation wrap on
        // a narrow phone and stretch on a tablet, and are never truncated.
        Surface(
            onClick = onOpenAccounts,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.AccountCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Text(
                        text = stringResourceCompat(R.string.account_no_accounts_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = stringResourceCompat(R.string.account_no_accounts_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onOpenAccounts,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        Icons.Outlined.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResourceCompat(R.string.home_connect_account),
                        maxLines = 2,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        return
    }

    GradientHero(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.appora.app.ui.components.AccountAvatar(
                    email = account.email,
                    colorHex = account.colorHex,
                    size = 46
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp)
                ) {
                    Text(
                        text = account.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = HeroOn,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = account.email,
                        style = MaterialTheme.typography.bodySmall,
                        color = HeroMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusChip(
                    text = if (account.status == "CONNECTED") {
                        stringResourceCompat(R.string.account_status_connected)
                    } else {
                        stringResourceCompat(R.string.account_status_needs_auth)
                    },
                    color = if (account.status == "CONNECTED") Success else MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = account.storefront.ifBlank { stringResourceCompat(R.string.label_unknown) },
                    style = MaterialTheme.typography.labelMedium,
                    color = HeroMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun QuickActions(
    onActivity: () -> Unit,
    onHistory: () -> Unit,
    onInspector: () -> Unit,
    onBatch: () -> Unit
) {
    // Each action carries its own glyph so the grid can be told apart at a
    // glance: a clock for recent activity, a receipt for purchase history,
    // a page-and-magnifier for the IPA inspector, and the checklist for
    // batch operations.
    val items = listOf(
        QuickAction(stringResourceCompat(R.string.home_recent_activity), Icons.Outlined.History, onActivity),
        QuickAction(
            stringResourceCompat(R.string.home_quick_purchase_history),
            Icons.AutoMirrored.Outlined.ReceiptLong,
            onHistory
        ),
        QuickAction(
            stringResourceCompat(R.string.home_quick_inspector),
            Icons.Outlined.FindInPage,
            onInspector
        ),
        QuickAction(stringResourceCompat(R.string.home_quick_batch), Icons.AutoMirrored.Outlined.PlaylistAddCheck, onBatch)
    )
    // An aligned grid of equal cards: 2 columns on phones, 3 on small tablets
    // and 4 on wider screens, with the same 14 dp gap between rows and columns.
    BoxWithConstraints(modifier = Modifier.padding(horizontal = 20.dp)) {
        val columns = when {
            maxWidth >= 840.dp -> 4
            maxWidth >= 600.dp -> 3
            else -> 2
        }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items.chunked(columns).forEach { rowItems ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    rowItems.forEach { action ->
                        QuickActionTile(action = action, modifier = Modifier.weight(1f).fillMaxHeight())
                    }
                    // Keeps the last row left-aligned and its cards the same width.
                    repeat(columns - rowItems.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

private data class QuickAction(
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

/**
 * One grid card: the icon above a label that may wrap to several lines, so a
 * long label is never clipped or truncated. The clickable Surface gives the
 * ripple feedback; every card of a row shares the height of the tallest one.
 */
@Composable
private fun QuickActionTile(action: QuickAction, modifier: Modifier = Modifier) {
    Surface(
        onClick = action.onClick,
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    action.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = action.label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun ActiveDownloadRow(download: DownloadEntity) {
    Surface(
        shape = RoundedCornerShape(16.dp),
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
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = downloadSubtitle(download),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (download.totalBytes > 0) {
                        val percent = (download.bytesDownloaded * 100 / download.totalBytes).toInt()
                        "$percent%"
                    } else {
                        formatBytes(download.bytesDownloaded)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = {
                    if (download.totalBytes > 0) {
                        (download.bytesDownloaded.toFloat() / download.totalBytes).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )
        }
    }
}

@Composable
private fun RecentDownloadRow(download: DownloadEntity) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconSmall(url = download.artworkUrl, name = download.appName)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp)
            ) {
                Text(
                    text = download.appName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = download.completedAt?.let { formatRelativeTime(it) }
                        ?: stringResourceCompat(R.string.label_unknown),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusChip(
                text = stringResourceCompat(R.string.downloads_completed_status),
                color = Success
            )
        }
    }
}
