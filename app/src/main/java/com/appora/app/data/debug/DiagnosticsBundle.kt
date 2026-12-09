package com.appora.app.data.debug

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.size
import androidx.core.content.FileProvider
import com.appora.app.ApporaApp
import com.appora.app.BuildConfig
import com.appora.app.di.AppContainer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext

/**
 * Builds the single shareable diagnostics bundle the user sends back to the
 * developer: header (version/device/settings), the App Store engine state,
 * the full app log, every on-device crash report, and a best-effort logcat
 * dump. Written to cacheDir/exports so it can be shared through the
 * FileProvider and cleaned by the system.
 */
object DiagnosticsBundle {

    private const val LINE = "────────────────────────────────────────"

    suspend fun build(context: Context, container: com.appora.app.di.AppContainer): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "exports").apply { mkdirs() }
            // Keep the cache tiny: drop bundles older than a week.
            dir.listFiles()?.forEach {
                if (it.lastModified() < System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000) {
                    runCatching { it.delete() }
                }
            }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                .format(Date(System.currentTimeMillis()))
            val file = File(dir, "appora-diagnostics-$stamp.txt")

            file.writeText(buildString {
                appendLine("APPORA DIAGNOSTICS")
                appendLine("Generated $stamp (local device time)")
                appendLine(LINE)
                appendLine("VERSION")
                appendLine("Appora ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                appendLine("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                appendLine("Device ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
                appendLine("ABI ${Build.SUPPORTED_ABIS.joinToString(", ")}")
                appendLine()

                appendLine(LINE)
                appendLine("ENGINE")
                runCatching {
                    val diagnostic = container.engine.diagnose()
                    appendLine("binary=${diagnostic.path}")
                    appendLine("exists=${diagnostic.binaryExists} executable=${diagnostic.binaryExecutable} supportedAbi=${diagnostic.supportedAbi}")
                    appendLine("version=${diagnostic.version}")
                    appendLine("accountStateDirs=${diagnostic.stateDirectories}")
                    appendLine("cacheBytes=${diagnostic.cacheBytes}")
                }.onFailure { appendLine("engine diagnostics failed: ${it.message}") }
                appendLine("sapAssetsReady=${container.engine.sapAssetsReady()}")
                appendLine()

                appendLine(LINE)
                appendLine("SETTINGS")
                runCatching {
                    val settings = container.settingsRepository.current()
                    appendLine("theme=${settings.theme} dynamicColor=${settings.dynamicColor}")
                    appendLine("parallelism=${settings.parallelism} simultaneousDownloads=${settings.simultaneousDownloads}")
                    appendLine("mobileData=${settings.mobileData}")
                    appendLine("proxy=${if (settings.proxy.isBlank()) "<none>" else "<set>"}")
                }.onFailure { appendLine("settings read failed: ${it.message}") }
                appendLine()

                appendLine(LINE)
                appendLine("APP LOG (recent, ${ApporaLog.tail().size} lines)")
                ApporaLog.tail(1500).forEach { appendLine(it) }
                appendLine()

                appendLine(LINE)
                appendLine("CRASH REPORTS (${ApporaApp.crashReports(context).size})")
                val reports = ApporaApp.crashReports(context).take(10)
                if (reports.isEmpty()) {
                    appendLine("(none — no crashes recorded since installation)")
                } else {
                    reports.forEach { report ->
                        appendLine()
                        appendLine("── ${report.name} ──")
                        runCatching { appendLine(report.readText().take(60_000)) }
                    }
                }
                appendLine()

                appendLine(LINE)
                appendLine("LOGCAT (best effort)")
                appendLine(dumpLogcat())
            })
            file
        }

    /**
     * The app's own logcat buffer. On modern Android this only works while
     * the app is alive and only returns the app's own entries — which is
     * exactly what we want — but it can still fail on some OEM ROMs, so it
     * is strictly best-effort.
     */
    private fun dumpLogcat(): String = runCatching {
        val process = ProcessBuilder("logcat", "-d", "-t", "2000", "-v", "time")
            .redirectErrorStream(false)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor()
        output.take(220_000)
    }.getOrElse { error ->
        "logcat unavailable on this device: ${error.javaClass.simpleName}: ${error.message}"
    }
}
