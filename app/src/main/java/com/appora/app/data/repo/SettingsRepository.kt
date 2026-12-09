package com.appora.app.data.repo

import android.content.Context
import androidx.compose.material.icons.filled.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore("appora_settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }

/**
 * Accent palettes the user can choose in Settings. A palette defines the
 * accent colors of the whole app, in light and in dark mode; the neutral
 * surfaces stay tuned for readability in each mode.
 */
enum class ThemePalette { AURORA, OCEAN, FOREST, SUNSET, ROSE, GOLD, GRAPHITE }

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val palette: ThemePalette = ThemePalette.AURORA,
    val dynamicColor: Boolean = false,
    val parallelism: Int = 4,
    val proxy: String = "",
    /** `content://` tree URI of the custom download folder; empty = device Downloads folder. */
    val downloadFolderUri: String = "",
    /**
     * True when new packages go into the `Appora` folder inside the device's
     * Download folder (`Download/Appora`). The default for a fresh install;
     * a user who picked their own folder keeps that folder either way, and
     * the flag survives updates instead of being reset.
     */
    val downloadSubfolder: Boolean = true,
    val simultaneousDownloads: Int = 2,
    val mobileData: Boolean = true,
    val notifications: Boolean = true,
    val onboardingDone: Boolean = false,
    /** True while the user paused the acquisition queue (the rows stay queued). */
    val acquirePaused: Boolean = false
)

class SettingsRepository(private val context: Context) {

    /** The last settings read from the store; null until it emitted once. */
    @Volatile
    var snapshot: AppSettings? = null
        private set

    /** True once the store has been read. The launch screen waits for this, so the first frame is drawn in the saved theme. */
    @Volatile
    var loaded: Boolean = false
        private set

    val settings: Flow<AppSettings> = context.settingsDataStore.data
        .catch { emit(emptyPreferences()) }
        .map(::mapSettings)
        .onEach { value ->
            snapshot = value
            loaded = true
        }

    /** Only the accent palette, for the theme root. */
    val palette: Flow<ThemePalette> = settings.map { it.palette }.distinctUntilChanged()

    suspend fun current(): AppSettings = settings.first()

    suspend fun setTheme(value: ThemeMode) = context.settingsDataStore.edit { it[THEME] = value.name }
    suspend fun setPalette(value: ThemePalette) = context.settingsDataStore.edit { it[PALETTE] = value.name }
    suspend fun setDynamicColor(value: Boolean) = context.settingsDataStore.edit { it[DYNAMIC] = value }
    suspend fun setParallelism(value: Int) = context.settingsDataStore.edit { it[PARALLELISM] = value.coerceIn(1, 12) }
    suspend fun setProxy(value: String) = context.settingsDataStore.edit { it[PROXY] = value.trim() }
    suspend fun setDownloadFolder(value: String) = context.settingsDataStore.edit { it[DOWNLOAD_FOLDER] = value }
    suspend fun setDownloadSubfolder(value: Boolean) = context.settingsDataStore.edit { it[DOWNLOAD_SUBFOLDER] = value }
    suspend fun setSimultaneousDownloads(value: Int) = context.settingsDataStore.edit { it[SIMULTANEOUS] = value.coerceIn(1, 5) }
    suspend fun setMobileData(value: Boolean) = context.settingsDataStore.edit { it[MOBILE_DATA] = value }
    suspend fun setNotifications(value: Boolean) = context.settingsDataStore.edit { it[NOTIFICATIONS] = value }
    suspend fun setOnboardingDone(value: Boolean) = context.settingsDataStore.edit { it[ONBOARDING] = value }
    suspend fun setAcquirePaused(value: Boolean) = context.settingsDataStore.edit { it[ACQUIRE_PAUSED] = value }
    suspend fun clearAll() = context.settingsDataStore.edit { it.clear() }

    private fun mapSettings(prefs: Preferences): AppSettings = AppSettings(
        theme = prefs[THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
        palette = prefs[PALETTE]?.let { runCatching { ThemePalette.valueOf(it) }.getOrNull() } ?: ThemePalette.AURORA,
        dynamicColor = prefs[DYNAMIC] ?: false,
        parallelism = prefs[PARALLELISM] ?: 4,
        proxy = prefs[PROXY].orEmpty(),
        downloadFolderUri = prefs[DOWNLOAD_FOLDER].orEmpty(),
        // Absent = fresh install or an update from a version before the
        // folder existed; either way the tidy Appora folder is the default.
        downloadSubfolder = prefs[DOWNLOAD_SUBFOLDER] ?: true,
        simultaneousDownloads = prefs[SIMULTANEOUS] ?: 2,
        mobileData = prefs[MOBILE_DATA] ?: true,
        notifications = prefs[NOTIFICATIONS] ?: true,
        onboardingDone = prefs[ONBOARDING] ?: false,
        acquirePaused = prefs[ACQUIRE_PAUSED] ?: false
    )

    companion object {
        private val THEME = stringPreferencesKey("theme")
        private val PALETTE = stringPreferencesKey("palette")
        private val DYNAMIC = booleanPreferencesKey("dynamic_color")
        private val PARALLELISM = intPreferencesKey("parallelism")
        private val PROXY = stringPreferencesKey("proxy")
        private val DOWNLOAD_FOLDER = stringPreferencesKey("download_folder")
        private val DOWNLOAD_SUBFOLDER = booleanPreferencesKey("download_subfolder")
        private val SIMULTANEOUS = intPreferencesKey("simultaneous_downloads")
        private val MOBILE_DATA = booleanPreferencesKey("mobile_data")
        private val NOTIFICATIONS = booleanPreferencesKey("notifications")
        private val ONBOARDING = booleanPreferencesKey("onboarding_done")
        private val ACQUIRE_PAUSED = booleanPreferencesKey("acquire_paused")
    }
}
