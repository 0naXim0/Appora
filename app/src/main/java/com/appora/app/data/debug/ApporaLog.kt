package com.appora.app.data.debug

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Settings
import com.appora.app.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Appora's on-device flight recorder.
 *
 * Every meaningful step of the app — engine calls, downloads, navigation,
 * account operations, background work — is written to a rolling log file
 * (files/logs/appora.log, rotated at [MAX_FILE_BYTES]). The log is always
 * on, in debug AND release builds, so a bug observed on a real device can
 * be reproduced from the logs the user shares via Settings → Diagnostics.
 *
 * Privacy: no passwords, no keychain passphrases, no auth codes are ever
 * logged. Engine command lines are recorded with sensitive flags redacted.
 *
 * The ring buffer keeps the last [RING_SIZE] lines in memory so that when
 * the process crashes, the crash journal can embed the tail of the log in
 * the crash report.
 */
object ApporaLog {

    private const val TAG = "ApporaLog"
    private const val RING_SIZE = 4000
    private const val MAX_FILE_BYTES = 4L * 1024 * 1024

    const val DIR_NAME = "logs"
    const val FILE_NAME = "appora.log"
    const val OLD_FILE_NAME = "appora-previous.log"

    private val ring = ArrayDeque<String>(RING_SIZE)
    private val lock = Any()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "appora-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private val counter = AtomicLong(0)

    @Volatile
    private var logFile: File? = null

    private val stampFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() =
            SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    }

    fun init(context: Context) {
        val dir = File(context.filesDir, DIR_NAME).apply { mkdirs() }
        val file = File(dir, FILE_NAME)
        logFile = file
        // Rotate an oversized log at startup so the file never grows
        // without bound across weeks of use.
        if (file.exists() && file.length() > MAX_FILE_BYTES) {
            val old = File(dir, OLD_FILE_NAME)
            runCatching {
                old.delete()
                file.renameTo(old)
            }
        }
        i("LOG", "Appora logger started · ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · " +
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · " +
            "${Build.MANUFACTURER} ${Build.MODEL} · abi ${Build.SUPPORTED_ABIS.joinToString(",")}")
    }

    fun d(tag: String, message: String) = write("D", tag, message, echo = false)
    fun i(tag: String, message: String) = write("I", tag, message, echo = true)
    fun w(tag: String, message: String) = write("W", tag, message, echo = true)

    fun e(tag: String, message: String, error: Throwable? = null) {
        val detail = if (error != null) {
            "$message · ${error.javaClass.simpleName}: ${error.message}"
        } else {
            message
        }
        write("E", tag, detail, echo = true)
    }

    /**
     * Logs an engine subprocess outcome in one compact line. Arguments are
     * recorded with the sensitive parts redacted (passwords are never on argv
     * anyway; auth codes are trimmed to their presence).
     */
    fun engine(command: String, exitCode: Int, durationMs: Long, stdoutBytes: Int, stderrTail: String?) {
        val tail = stderrTail
            ?.lineSequence()
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            ?.toList()
            ?.takeLast(3)
            ?.joinToString(" | ")
            .orEmpty()
            .take(300)
        write(
            "I", "ENGINE",
            "$command → exit $exitCode in ${durationMs}ms · stdout ${stdoutBytes}B" +
                if (tail.isBlank()) "" else " · stderr: $tail"
        )
    }

    /** Last [lines] lines of the in-memory log, oldest first. */
    fun tail(lines: Int = 400): List<String> = synchronized(lock) {
        ring.toList().takeLast(lines)
    }

    /** The current log file, plus the rotated predecessor if present. */
    fun files(context: Context): List<File> {
        val dir = File(context.filesDir, DIR_NAME)
        return listOf(FILE_NAME, OLD_FILE_NAME)
            .map { File(dir, it) }
            .filter { it.exists() }
    }

    fun clear(context: Context) {
        synchronized(lock) { ring.clear() }
        File(context.filesDir, DIR_NAME).listFiles()?.forEach { runCatching { it.delete() } }
    }

    private fun write(level: String, tag: String, message: String, echo: Boolean = true) {
        val line = "${stampFormat.get()!!.format(Date())} $level/$tag: ${redact(message)}"
        synchronized(lock) {
            if (ring.size >= RING_SIZE) ring.removeFirst()
            ring.addLast(line)
        }
        if (echo) {
            when (level) {
                "W" -> Log.w(TAG, line)
                "E" -> Log.e(TAG, line)
                else -> Log.i(TAG, line)
            }
        }
        val file = logFile ?: return
        if (counter.incrementAndGet() % 50L == 0L) {
            rotateIfNeeded(file)
        }
        executor.execute {
            runCatching { file.appendText(line + "\n") }
        }
    }

    private fun rotateIfNeeded(file: File) {
        runCatching {
            if (file.length() > MAX_FILE_BYTES) {
                val old = File(file.parentFile, OLD_FILE_NAME)
                old.delete()
                file.renameTo(old)
            }
        }
    }

    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+")
    private val SECRET = Regex("(password|passphrase|auth[_-]?code|token)=[^\\s&]+", RegexOption.IGNORE_CASE)

    /**
     * Defense in depth: even though call sites already avoid logging
     * secrets, strip anything that looks like an email or key/value secret.
     */
    private fun redact(message: String): String = SECRET.replace(
        EMAIL.replace(message, "<email>")
    ) { "${it.groupValues[1]}=<redacted>" }
        .let { if (it.length > 2000) it.take(2000) + "…(truncated)" else it }
}
