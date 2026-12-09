package com.appora.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.appora.app.R
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.plist.string
import com.appora.app.data.repo.AppSettings
import com.appora.app.ui.components.LocalBottomBarPadding
import com.appora.app.ui.navigation.ApporaNavHost
import com.appora.app.ui.navigation.Routes
import com.appora.app.ui.navigation.navigateToTab
import com.appora.app.ui.onboarding.OnboardingScreen
import kotlinx.coroutines.launch

@Composable
fun ApporaRoot(
    pendingDownloadId: String?,
    onPendingConsumed: () -> Unit
) {
    val container = rememberContainer()
    val settings by container.settingsRepository.settings
        .collectAsStateWithLifecycle(initialValue = AppSettings())
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val showBottomBar = currentRoute in Routes.topLevel

    // Route changes land in the flight recorder, so a crash report always
    // shows what screen the user was on and where they came from.
    LaunchedEffect(currentRoute) {
        currentRoute?.let { ApporaLog.i("NAV", "→ $it") }
    }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(pendingDownloadId) {
        if (pendingDownloadId != null) {
            navController.navigateToTab(Routes.DOWNLOADS)
            onPendingConsumed()
        }
    }

    if (!settings.onboardingDone) {
        OnboardingScreen(onDone = { })
        return
    }

    // The pill floats over the content: content scrolls edge-to-edge underneath
    // it instead of sitting on a solid scaffold strip behind the bar. Screens
    // receive the pill's footprint through LocalBottomBarPadding and add it to
    // their scroll padding so the last row is still reachable.
    val navigationBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomBarSpace = navigationBarInset + PILL_TOTAL_HEIGHT

    Box(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalBottomBarPadding provides if (showBottomBar) bottomBarSpace else 0.dp
        ) {
            ApporaNavHost(
                navController = navController,
                modifier = Modifier.fillMaxSize()
            )
        }

        if (showBottomBar) {
            ApporaBottomBar(
                currentRoute = currentRoute,
                // Every tab tap goes through navigateToTab: it pops back to the
                // start destination (without popping it) and navigates once,
                // so tab screens are never stacked on each other.
                onNavigate = { route -> navController.navigateToTab(route) },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }
}

/** Pill footprint: 14 dp top margin + 68 dp pill + 14 dp bottom margin. */
private val PILL_TOTAL_HEIGHT = 96.dp

private data class BottomItem(
    val route: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector
)

/**
 * A floating pill navigation bar.
 *
 * - Fully rounded (stadium) left and right edges, floating over the content
 *   with symmetric margins. There is no scaffold strip behind it; the screen
 *   content scrolls underneath the pill.
 * - Fixed height and fixed, equally sized item slots. No item ever changes
 *   size, so switching tabs can never reflow or glitch the bar. Only colors
 *   change, which is cheap on every device.
 * - Single-line, non-wrapping labels keep every slot compact and identical.
 * - Settings lives in the Home screen header, keeping the bar to the four
 *   core destinations.
 */
@Composable
private fun ApporaBottomBar(
    currentRoute: String?,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        BottomItem(Routes.HOME, stringResource(R.string.nav_home), Icons.Outlined.Home, Icons.Filled.Home),
        BottomItem(Routes.DISCOVER, stringResource(R.string.nav_discover), Icons.Outlined.Search, Icons.Filled.Search),
        BottomItem(Routes.LIBRARY, stringResource(R.string.nav_library), Icons.AutoMirrored.Outlined.LibraryBooks, Icons.AutoMirrored.Filled.LibraryBooks),
        BottomItem(Routes.DOWNLOADS, stringResource(R.string.nav_downloads), Icons.Outlined.CloudDownload, Icons.Filled.CloudDownload)
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .navigationBarsPadding()
            .padding(top = 14.dp, bottom = 14.dp)
            .height(68.dp),
        shape = RoundedCornerShape(percent = 50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 3.dp,
        shadowElevation = 12.dp,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                PillNavItem(
                    item = item,
                    selected = currentRoute == item.route,
                    onClick = { onNavigate(item.route) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * One fixed-size pill slot: icon above a single-line label. The selected
 * state is a flat accent-tinted stadium; the layout never animates.
 */
@Composable
private fun PillNavItem(
    item: BottomItem,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        onClick = onClick,
        modifier = modifier
            .height(60.dp)
            .semantics { contentDescription = item.label },
        shape = RoundedCornerShape(percent = 50),
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            Color.Transparent
        },
        interactionSource = remember { MutableInteractionSource() }
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = if (selected) item.selectedIcon else item.icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.height(24.dp)
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = item.label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
