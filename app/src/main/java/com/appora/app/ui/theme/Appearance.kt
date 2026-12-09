package com.appora.app.ui.theme

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.datastore.preferences.core.edit
import androidx.work.Configuration
import com.appora.app.data.repo.ThemeMode
import kotlinx.coroutines.flow.first

/**
 * A tiny synchronous mirror of the appearance setting.
 *
 * The activity has to pick its window theme (light or dark background, light
 * or dark system-bar icons) before the settings store can be read, because the
 * store is asynchronous. The saved mode is therefore also written to plain
 * shared preferences whenever the settings change; reading them is immediate.
 */
object Appearance {

    private const val FILE = "appora_appearance"
    private const val KEY_THEME = "theme"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /**
     * True when the app should be dark: the saved mode, or the system's dark
     * mode when the app follows the system (also the case before the first
     * setting was ever saved).
     */
    fun isDark(context: Context): Boolean {
        val mode = prefs(context).getString(KEY_THEME, null)
            ?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() }
            ?: ThemeMode.SYSTEM
        return when (mode) {
            ThemeMode.SYSTEM -> systemIsDark(context)
            ThemeMode.LIGHT -> false
            ThemeMode.DARK, ThemeMode.AMOLED -> true
        }
    }

    /** Called whenever the settings change, to keep the mirror current. */
    fun save(context: Context, mode: ThemeMode) {
        prefs(context).edit().putString(KEY_THEME, mode.name).apply()
    }

    private fun systemIsDark(context: Context): Boolean =
        context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
}

/** The activity that hosts a Compose tree, unwrapped from any themed context wrapper. */
fun Context.findActivity(): android.app.Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is android.app.Activity) return current
        current = current.baseContext
    }
    return null
}
