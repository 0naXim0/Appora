package com.appora.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.appora.app.ui.ApporaRoot
import com.appora.app.ui.theme.Appearance
import com.appora.app.ui.theme.ApporaTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var pendingDownloadId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        // The window takes the app's own light or dark theme, so its background
        // and its system-bar icons match what is drawn even when the chosen
        // theme differs from the system's dark mode setting. The launch screen
        // itself keeps the brand navy in both modes (its mark is white).
        setTheme(
            if (Appearance.isDark(this)) {
                R.style.Theme_Appora_Night
            } else {
                R.style.Theme_Appora_Day
            }
        )
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // The system launch screen stays until the saved appearance has been
        // read, so the first frame is already drawn in the user's theme and
        // never flashes the default one. The settings flow always emits once,
        // even when the store is corrupt, so this cannot hold the screen.
        val settings = (application as ApporaApp).container.settingsRepository
        splash.setKeepOnScreenCondition { !settings.loaded }
        pendingDownloadId = intent?.getStringExtra(EXTRA_DOWNLOAD_ID)
        setContent {
            ApporaTheme {
                ApporaRoot(
                    pendingDownloadId = pendingDownloadId,
                    onPendingConsumed = { pendingDownloadId = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingDownloadId = intent.getStringExtra(EXTRA_DOWNLOAD_ID)
    }

    companion object {
        const val EXTRA_DOWNLOAD_ID = "extra_download_id"
    }
}
