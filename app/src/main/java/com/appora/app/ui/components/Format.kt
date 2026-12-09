package com.appora.app.ui.components

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.appora.app.R
import com.appora.app.data.db.DownloadEntity
import com.appora.app.data.plist.string
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.map

@Composable
fun formatBytes(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
fun formatRelativeTime(timestamp: Long): String =
    DateUtils.getRelativeTimeSpanString(
        timestamp,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS
    ).toString()

@Composable
fun formatDate(timestamp: Long): String =
    SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(timestamp))

@Composable
fun formatDateTime(timestamp: Long): String =
    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(timestamp))

fun formatBytesPlain(context: android.content.Context, bytes: Long): String =
    Formatter.formatShortFileSize(context, bytes)

/** File size in B / KB / MB / GB (binary units); "—" when the size is unknown. */
fun formatFileSize(bytes: Long): String {
    if (bytes <= 0) return "—"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) "$bytes B" else String.format(Locale.US, "%.1f %s", value, units[unit])
}

/** Elapsed time as m:ss, or h:mm:ss from one hour on. */
fun formatElapsed(milliseconds: Long): String {
    val totalSeconds = (milliseconds.coerceAtLeast(0L) / 1000L).toInt()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/**
 * Average transfer rate in the units of [formatFileSize]. Null until 2
 * seconds passed, because an average over a shorter time is meaningless.
 */
fun formatTransferRate(bytes: Long, elapsedMs: Long): String? {
    if (bytes <= 0L || elapsedMs < 2_000L) return null
    val units = arrayOf("B/s", "KB/s", "MB/s", "GB/s")
    var value = bytes.toDouble() * 1000.0 / elapsedMs.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) "${value.toInt()} B/s" else String.format(Locale.US, "%.1f %s", value, units[unit])
}

fun sanitizeFileName(value: String): String =
    value.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "App" }

fun versionCompare(left: String, right: String): Int {
    val a = left.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    val b = right.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    val size = maxOf(a.size, b.size)
    for (i in 0 until size) {
        val diff = (a.getOrNull(i) ?: 0) - (b.getOrNull(i) ?: 0)
        if (diff != 0) return diff
    }
    return 0
}

/** Transfer rate in B/s … GB/s; empty for no rate. */
fun formatRate(bytesPerSecond: Double): String {
    if (bytesPerSecond.isNaN() || bytesPerSecond.isInfinite() || bytesPerSecond <= 0.0) return ""
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytesPerSecond
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) "${value.toInt()} B" else String.format(Locale.US, "%.1f %s", value, units[unit])
}

/** The line under an app name: its version when the row has one, else its bundle id. */
@Composable
fun downloadSubtitle(download: DownloadEntity): String =
    download.versionLabel?.takeIf { it.isNotBlank() }?.let {
        stringResourceCompat(R.string.library_version, it)
    } ?: download.bundleId.ifBlank { "—" }
