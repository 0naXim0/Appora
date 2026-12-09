package com.appora.app.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.appora.app.ui.accounts.AccountsScreen
import com.appora.app.ui.activity.ActivityScreen
import com.appora.app.ui.batch.BatchScreen
import com.appora.app.ui.discover.AppDetailScreen
import com.appora.app.ui.discover.DiscoverScreen
import com.appora.app.ui.downloads.DownloadsScreen
import com.appora.app.ui.home.HomeScreen
import com.appora.app.ui.inspector.InspectorScreen
import com.appora.app.ui.library.LibraryScreen
import com.appora.app.ui.purchases.PurchasesScreen
import com.appora.app.ui.settings.SettingsScreen
import com.appora.app.ui.versions.VersionsScreen

object Routes {
    const val HOME = "home"
    const val DISCOVER = "discover"
    const val LIBRARY = "library"
    const val DOWNLOADS = "downloads"
    const val SETTINGS = "settings"
    const val ACCOUNTS = "accounts"
    const val PURCHASES = "purchases"
    const val ACTIVITY = "activity"
    const val VERSIONS = "versions?trackId={trackId}&ids={ids}"
    const val APP_DETAIL = "app/{trackId}"
    const val BATCH = "batch"
    const val INSPECTOR = "inspector?itemId={itemId}&path={path}"

    // Settings is reachable from the Home screen header, so the bar stays
    // down to the four core destinations.
    val topLevel = listOf(HOME, DISCOVER, LIBRARY, DOWNLOADS)
}

@Composable
fun ApporaNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier
) {
    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier,
        // Near-instant fades: the default navigation fade (700 ms) reads as
        // laggy on mid-range devices; 90/60 ms is perceived as immediate.
        enterTransition = { fadeIn(tween(durationMillis = 90)) },
        exitTransition = { fadeOut(tween(durationMillis = 60)) },
        popEnterTransition = { fadeIn(tween(durationMillis = 90)) },
        popExitTransition = { fadeOut(tween(durationMillis = 60)) }
    ) {
        composable(Routes.HOME) {
            HomeScreen(
                // Every jump to a tab goes through navigateToTab, so a tab
                // screen is never stacked on top of another one.
                onOpenAccounts = { navController.navigate(Routes.ACCOUNTS) },
                onOpenActivity = { navController.navigate(Routes.ACTIVITY) },
                onOpenPurchases = { navController.navigate(Routes.PURCHASES) },
                onOpenInspector = { navController.navigate(Routes.INSPECTOR) },
                onOpenBatch = { navController.navigate(Routes.BATCH) },
                onOpenDownloads = { navController.navigateToTab(Routes.DOWNLOADS) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) }
            )
        }

        composable(Routes.DISCOVER) {
            DiscoverScreen(
                onOpenDetail = { trackId -> navController.navigate("app/$trackId") },
                onOpenAccounts = { navController.navigate(Routes.ACCOUNTS) }
            )
        }

        composable(Routes.LIBRARY) {
            LibraryScreen(
                onOpenInspector = { itemId -> navController.navigate("inspector?itemId=$itemId") }
            )
        }

        composable(Routes.DOWNLOADS) {
            DownloadsScreen(
                onOpenLibrary = { navController.navigateToTab(Routes.LIBRARY) }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onOpenAccounts = { navController.navigate(Routes.ACCOUNTS) }
            )
        }

        composable(Routes.ACCOUNTS) {
            AccountsScreen(onBack = { navController.popBackStack() })
        }

        composable(Routes.PURCHASES) {
            PurchasesScreen(
                onBack = { navController.popBackStack() },
                // A single selected history app can be fetched in a specific
                // version; the Versions screen opens in single-app mode.
                onOpenVersions = { trackId -> navController.navigate("versions?trackId=$trackId") }
            )
        }

        composable(Routes.ACTIVITY) {
            ActivityScreen(onBack = { navController.popBackStack() })
        }

        composable(
            route = Routes.VERSIONS,
            arguments = listOf(
                navArgument("trackId") { type = NavType.StringType; defaultValue = "" },
                navArgument("ids") { type = NavType.StringType; defaultValue = "" }
            )
        ) {
            VersionsScreen(onBack = { navController.popBackStack() })
        }

        composable(
            route = Routes.APP_DETAIL,
            arguments = listOf(navArgument("trackId") { type = NavType.StringType })
        ) { entry ->
            val trackId = entry.arguments?.getString("trackId").orEmpty()
            AppDetailScreen(
                onBack = { navController.popBackStack() },
                onOpenVersions = { navController.navigate("versions?trackId=$trackId") }
            )
        }

        composable(Routes.BATCH) {
            BatchScreen(
                onBack = { navController.popBackStack() },
                onOpenVersions = { ids ->
                    navController.navigate("versions?ids=${ids.joinToString(",")}")
                }
            )
        }

        composable(
            route = Routes.INSPECTOR,
            arguments = listOf(
                navArgument("itemId") { type = NavType.StringType; defaultValue = "" },
                navArgument("path") { type = NavType.StringType; defaultValue = "" }
            )
        ) {
            InspectorScreen(onBack = { navController.popBackStack() })
        }
    }
}
