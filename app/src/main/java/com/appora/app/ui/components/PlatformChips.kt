package com.appora.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.LaptopMac
import androidx.compose.material.icons.outlined.PhoneIphone
import androidx.compose.material.icons.outlined.TabletMac
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.appora.app.R
import com.appora.app.data.plist.string
import com.appora.app.domain.Platforms

/** Display name of a platform id, or null for an id the app does not know. */
@Composable
fun platformLabel(platform: String): String? = when (platform) {
    Platforms.IPHONE -> stringResourceCompat(R.string.platform_iphone)
    Platforms.IPAD -> stringResourceCompat(R.string.platform_ipad)
    Platforms.MAC -> stringResourceCompat(R.string.platform_mac)
    Platforms.APPLE_TV -> stringResourceCompat(R.string.platform_apple_tv)
    Platforms.APPLE_WATCH -> stringResourceCompat(R.string.platform_apple_watch)
    Platforms.VISION -> stringResourceCompat(R.string.platform_vision)
    else -> null
}

private fun platformIcon(platform: String): ImageVector? = when (platform) {
    Platforms.IPHONE -> Icons.Outlined.PhoneIphone
    Platforms.IPAD -> Icons.Outlined.TabletMac
    Platforms.MAC -> Icons.Outlined.LaptopMac
    Platforms.APPLE_TV -> Icons.Outlined.Tv
    Platforms.APPLE_WATCH -> Icons.Outlined.Watch
    Platforms.VISION -> Icons.Outlined.ViewInAr
    else -> null
}

/**
 * The platforms an app genuinely runs on, one small chip each, in a fixed
 * order. Only platforms Apple reported are listed: nothing is guessed.
 *
 * When neither Apple source says anything about the app ([platforms] is
 * empty), a single muted chip says so, so the absence of information is never
 * mistaken for "iPhone only".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlatformChips(platforms: List<String>, modifier: Modifier = Modifier) {
    val known = Platforms.normalize(platforms)
    if (known.isEmpty()) {
        PlatformChipBody(
            icon = Icons.AutoMirrored.Outlined.HelpOutline,
            label = stringResourceCompat(R.string.platform_not_reported),
            emphasized = false,
            modifier = modifier
        )
        return
    }
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        known.forEach { platform ->
            PlatformChipBody(
                icon = platformIcon(platform),
                label = platformLabel(platform) ?: return@forEach,
                emphasized = true
            )
        }
    }
}

@Composable
private fun PlatformChipBody(
    icon: ImageVector?,
    label: String,
    emphasized: Boolean,
    modifier: Modifier = Modifier
) {
    val container = if (emphasized) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = if (emphasized) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = modifier
            .background(container, RoundedCornerShape(7.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (emphasized) MaterialTheme.colorScheme.primary else content,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = content,
            maxLines = 1,
            softWrap = false
        )
    }
}
