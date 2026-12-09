package com.appora.app.ui.navigation

import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController

/**
 * The ONE way to open a top-level tab (Home, Discover, Library, Downloads).
 *
 * Every tab jump in the app goes through this function: the bottom bar, the
 * "Library" buttons on the Downloads screen, the Home shortcuts and the
 * download notification. Before this existed, some of those jumps pushed the
 * tab with a plain `navigate(...)`, which stacks one tab screen on top of
 * another (for example Library above Downloads). Navigation Compose keeps
 * only one saved state per tab switch, so a stacked pair leaves the tab
 * state bookkeeping in a shape it was never designed for, and tab taps can
 * stop landing on the tapped tab.
 *
 * Popping up to the start destination (saving state) and then restoring the
 * target keeps exactly one tab screen on the stack at any time, so a tab tap
 * always lands on the tapped tab, no matter where the user navigated from.
 *
 * Home is the start destination, so it is reached by popping back to it. It
 * must not use `restoreState`: the controller also records the start
 * destination as the owner of the state saved by a pop-up-to-start, so a
 * restoring navigate to Home would bring back the tab that was just left
 * instead of showing Home.
 */
fun NavHostController.navigateToTab(route: String) {
    val start = graph.findStartDestination()
    if (route == start.route) {
        if (!popBackStack(start.id, inclusive = false)) {
            navigate(route) { launchSingleTop = true }
        }
        return
    }
    navigate(route) {
        popUpTo(start.id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
