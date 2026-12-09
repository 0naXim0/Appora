package com.appora.app.data.engine

import androidx.compose.foundation.layout.size
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first

/**
 * Tracks the byte progress of one engine download.
 *
 * The engine never writes to the requested output path directly. It downloads
 * into `<output>.tmp` and renames that file to `<output>` only after the
 * package was validated and patched. Packages of 128 MiB and more are fetched
 * as four HTTP ranges: the first range keeps growing `<output>.tmp`, the other
 * three are written to `<output>.tmp.ipatool-parts/<n>` and appended at the
 * end. The final path therefore stays at 0 bytes for almost the whole
 * download, which is why watching it shows no progress at all.
 *
 * Two sources are combined by [snapshot]:
 *
 * 1. `APPORA_PROGRESS total=<n> offset=<n>` lines on stderr. The engine writes
 *    one at most per MiB and only for bytes that pass through its own writer,
 *    so they carry the authoritative total but not the bytes of the three
 *    extra ranges.
 * 2. The size of the temp file plus the part files on disk. This covers all
 *    ranges and also the time before the first progress line is written.
 *
 * The class is pure Kotlin (no Android types) so the arithmetic can be unit
 * tested; [com.appora.app.data.engine.IpatoolEngine.download] owns the
 * polling that feeds it.
 */
class DownloadProgressTracker(private val output: File) {

    data class Snapshot(
        /** Bytes received so far (all ranges). */
        val downloaded: Long,
        /** Best known size of the package, or -1 while the engine has not reported it. */
        val total: Long
    )

    private val reportedTotal = AtomicLong(-1L)
    private val reportedOffset = AtomicLong(-1L)

    /** Feed every stderr line of the engine process here; unrelated lines are ignored. */
    fun onStderrLine(line: String) {
        // The trailing space matters: APPORA_PROGRESS_SAP and
        // APPORA_PROGRESS_UNICORN are component bootstrap status lines, not
        // IPA transfer progress.
        if (!line.startsWith("$PROGRESS_PREFIX ") && line != PROGRESS_PREFIX) return
        for (token in line.substringAfter(PROGRESS_PREFIX).trim().split(' ')) {
            val key = token.substringBefore('=')
            val value = token.substringAfter('=', "").toLongOrNull() ?: continue
            when (key) {
                "total" -> reportedTotal.set(value)
                // `offset` is the absolute file position the engine writer has
                // reached (it starts at the resume position, not at 0).
                "offset", "downloaded", "bytes", "read" -> reportedOffset.set(value)
            }
        }
    }

    /**
     * Current progress. Safe to call from any thread while the download runs.
     * I/O errors while stating the staging files are treated as "no bytes
     * seen on disk" so a poll can never abort the download.
     */
    fun snapshot(): Snapshot {
        val finalBytes = output.length()
        val tmpBytes = stagingFile(output, TMP_SUFFIX).length()
        var partBytes = 0L
        stagingFile(output, PARTS_SUFFIX).listFiles()?.forEach { part ->
            partBytes += safeLength(part)
        }
        val onDisk = finalBytes + tmpBytes + partBytes
        val reported = reportedOffset.get()
        val downloaded = maxOf(onDisk, reported)
        val reportedTotal = this.reportedTotal.get()
        // A total below what is already on disk would be a wrong total (never
        // seen with the current engine, kept as a guard against > 100 %).
        val total = if (reportedTotal > 0) maxOf(reportedTotal, downloaded) else -1L
        return Snapshot(downloaded = downloaded, total = total)
    }

    /**
     * Removes every staging artifact of this output: the temp file, the range
     * part folder and an unfinished final file. Called when a download is
     * cancelled or failed so no partial data is left behind. A finished
     * download ([keepOutput] = true) keeps the final file.
     */
    fun discardStaging(keepOutput: Boolean) {
        stagingFile(output, TMP_SUFFIX).delete()
        stagingFile(output, PARTS_SUFFIX).deleteRecursively()
        if (!keepOutput) output.delete()
    }

    private fun safeLength(file: File): Long = try {
        file.length()
    } catch (_: SecurityException) {
        0L
    }

    companion object {
        /** Must stay in sync with [IpatoolEngine.PROGRESS_PREFIX]. */
        const val PROGRESS_PREFIX = "APPORA_PROGRESS"
        const val TMP_SUFFIX = ".tmp"
        const val PARTS_SUFFIX = ".tmp.ipatool-parts"

        /** The engine's staging file for [output]. */
        fun stagingFile(output: File, suffix: String): File = File(output.path + suffix)
    }
}
