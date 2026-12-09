package com.appora.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.plist.string
import com.appora.app.di.AppContainer
import com.appora.app.ui.components.IpaIconFetcher
import com.appora.app.ui.components.IpaIconKeyer
import com.appora.app.ui.navigation.Routes
import com.appora.app.ui.theme.Appearance
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber

class ApporaApp : Application(), Configuration.Provider, ImageLoaderFactory {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        // The flight recorder starts before anything else, so even a crash
        // during initialization is captured.
        ApporaLog.init(this)
        super.onCreate()
        installCrashJournal()
        container = AppContainer(this)
        // Release builds log to logcat through Timber only in debug, but the
        // ApporaLog file is always written — that is the log users share.
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        Timber.plant(FileLogTree())
        ApporaLog.i("APP", "Application created")
        createNotificationChannels()
        appScope.launch {
            container.settingsRepository.settings.collect { settings ->
                container.engine.proxy = settings.proxy
                // Kept in step with the settings so the next launch can pick
                // the right window theme before the store is read.
                Appearance.save(this@ApporaApp, settings.theme)
            }
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setMinimumLoggingLevel(if (BuildConfig.DEBUG) Log.DEBUG else Log.INFO)
            .build()

    /**
     * The image loader every screen shares. It adds the fetcher that reads an
     * app icon straight out of a local IPA (see [com.appora.app.ui.components.IpaIconModel]);
     * all other images (store artwork) load as usual.
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(IpaIconKeyer(container.iconStore))
            add(IpaIconFetcher.Factory(container.iconStore))
        }
        .build()

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DOWNLOADS,
                getString(R.string.notif_channel_downloads),
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = getString(R.string.notif_channel_downloads_desc) }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_BATCH,
                getString(R.string.notif_channel_batch),
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = getString(R.string.notif_channel_batch_desc) }
        )
    }

    /**
     * The crash journal is the flight recorder for device-only failures: every
     * unhandled exception on any thread is written to files/crash/ before the
     * process dies, keeping the last 10 reports. Each report embeds the tail
     * of the app log and a best-effort logcat dump, so a shared report shows
     * both the stack trace and what the app was doing right before it died.
     */
    private fun installCrashJournal() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { writeCrashReport(thread, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun writeCrashReport(thread: Thread, throwable: Throwable) {
        val dir = File(filesDir, "crash").apply { mkdirs() }
        // Bounded retention: keep the newest 10 reports.
        dir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.drop(9)
            ?.forEach { runCatching { it.delete() } }

        val stamp = System.currentTimeMillis()
        val trace = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        File(dir, "crash-$stamp.txt").writeText(
            buildString {
                appendLine("Appora ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("Device ${Build.MANUFACTURER} ${Build.MODEL}")
                appendLine("Thread ${thread.name}")
                appendLine("At $stamp")
                appendLine()
                appendLine("════ EXCEPTION ════")
                append(trace.take(64_000))
                appendLine()
                appendLine("════ APP LOG TAIL (last 400 lines before crash) ════")
                ApporaLog.tail(400).forEach { appendLine(it) }
                appendLine()
                appendLine("════ LOGCAT ════")
                appendLine(dumpLogcat())
            }
        )
    }

    private fun dumpLogcat(): String = runCatching {
        val process = ProcessBuilder("logcat", "-d", "-t", "1200", "-v", "time")
            .redirectErrorStream(false)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor()
        output.take(200_000)
    }.getOrElse { "logcat unavailable: ${it.javaClass.simpleName}: ${it.message}" }

    companion object {
        const val CHANNEL_DOWNLOADS = "downloads"
        const val CHANNEL_BATCH = "batch"

        fun container(context: Context): AppContainer =
            (context.applicationContext as ApporaApp).container

        /** Newest on-device crash reports, newest first. */
        fun crashReports(context: Context): List<File> =
            File(context.filesDir, "crash").listFiles()
                ?.filter { it.isFile }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
    }
}

/** Routes every Timber log into the on-device ApporaLog file. */
private class FileLogTree : Timber.Tree() {
    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        when {
            t != null -> ApporaLog.e(tag ?: "Timber", message, t)
            priority >= Log.WARN -> ApporaLog.w(tag ?: "Timber", message)
            else -> ApporaLog.d(tag ?: "Timber", message)
        }
    }
}
