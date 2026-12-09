package com.appora.app.data.downloads

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.outlined.Cancel
import com.appora.app.ApporaApp
import com.appora.app.data.debug.ApporaLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/** Handles Pause / Resume / Cancel actions from download notifications. */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(DownloadWorker.EXTRA_DOWNLOAD_ID) ?: return
        val container = (context.applicationContext as ApporaApp).container
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    DownloadWorker.ACTION_PAUSE -> container.downloadRepository.pause(id)
                    DownloadWorker.ACTION_RESUME -> container.downloadRepository.resume(id)
                    DownloadWorker.ACTION_CANCEL -> container.downloadRepository.cancel(id)
                }
            } catch (error: Exception) {
                // A notification action must never be able to crash the app;
                // the failure is visible in the flight recorder.
                ApporaLog.e("NOTIF", "action ${intent.action} failed for $id", error)
            } finally {
                pending.finish()
            }
        }
    }
}
