package com.appora.app

import com.appora.app.data.db.DownloadEntity
import com.appora.app.data.downloads.DownloadWorker
import com.appora.app.data.engine.DownloadProgressTracker
import com.appora.app.data.engine.IpatoolEngine
import com.appora.app.data.engine.SetupStage
import com.appora.app.data.engine.TransferRateEstimator
import com.appora.app.ui.components.formatElapsed
import com.appora.app.ui.components.formatFileSize
import com.appora.app.ui.components.formatRate
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VerificationTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private fun row(id: String = "row-1", versionLabel: String? = "2.1") = DownloadEntity(
        id = id,
        accountId = "account",
        trackId = 123L,
        appName = "App",
        bundleId = "com.example.app",
        artworkUrl = "",
        versionId = null,
        versionLabel = versionLabel,
        platform = "iphone",
        status = "QUEUED",
        bytesDownloaded = 0L,
        totalBytes = 0L,
        filePath = null,
        error = null,
        createdAt = 0L,
        startedAt = null,
        completedAt = null,
        attempt = 0
    )

    // ---- download progress -------------------------------------------------

    @Test
    fun progressCountsTempFileAndRangePartsNotTheFinalFile() {
        val output = File(temporary.root, "App.ipa")
        val tracker = DownloadProgressTracker(output)
        assertEquals(DownloadProgressTracker.Snapshot(0L, -1L), tracker.snapshot())

        File(temporary.root, "App.ipa.tmp").writeBytes(ByteArray(300))
        val parts = File(temporary.root, "App.ipa.tmp.ipatool-parts").apply { mkdirs() }
        File(parts, "0").writeBytes(ByteArray(100))
        File(parts, "1").writeBytes(ByteArray(50))

        assertEquals(DownloadProgressTracker.Snapshot(450L, -1L), tracker.snapshot())
    }

    @Test
    fun progressTakesTheTotalAndTheOffsetFromEngineLines() {
        val output = File(temporary.root, "App.ipa")
        val tracker = DownloadProgressTracker(output)
        File(temporary.root, "App.ipa.tmp").writeBytes(ByteArray(100))

        tracker.onStderrLine("APPORA_PROGRESS total=1000 offset=200")
        assertEquals(DownloadProgressTracker.Snapshot(200L, 1000L), tracker.snapshot())

        // Component bootstrap lines belong to the sign-in setup, not to a download.
        tracker.onStderrLine("APPORA_PROGRESS_SAP read=900")
        tracker.onStderrLine("APPORA_PROGRESS_UNICORN total=5 offset=5")
        assertEquals(DownloadProgressTracker.Snapshot(200L, 1000L), tracker.snapshot())
    }

    @Test
    fun progressNeverReportsMoreThanOneHundredPercent() {
        val output = File(temporary.root, "App.ipa")
        val tracker = DownloadProgressTracker(output)
        File(temporary.root, "App.ipa.tmp").writeBytes(ByteArray(500))
        tracker.onStderrLine("APPORA_PROGRESS total=100 offset=100")
        assertEquals(DownloadProgressTracker.Snapshot(500L, 500L), tracker.snapshot())
    }

    @Test
    fun discardStagingRemovesPartsAndKeepsAFinishedPackageWhenAsked() {
        val output = File(temporary.root, "App.ipa")
        val tracker = DownloadProgressTracker(output)
        File(temporary.root, "App.ipa.tmp").writeBytes(ByteArray(10))
        File(temporary.root, "App.ipa.tmp.ipatool-parts").apply { mkdirs() }.resolve("0").writeBytes(ByteArray(10))
        output.writeBytes(ByteArray(10))

        tracker.discardStaging(keepOutput = true)
        assertTrue(output.exists())
        assertFalse(File(temporary.root, "App.ipa.tmp").exists())
        assertFalse(File(temporary.root, "App.ipa.tmp.ipatool-parts").exists())

        tracker.discardStaging(keepOutput = false)
        assertFalse(output.exists())
    }

    @Test
    fun stagingFileIsPrivateToOneRow() {
        val first = row(id = "aaaa")
        val second = row(id = "bbbb")
        val name = DownloadWorker.stagingName(first)
        assertTrue(name.endsWith("-aaaa.ipa"))
        assertTrue(name.startsWith("App_2.1_123"))
        assertFalse(name == DownloadWorker.stagingName(second))
        // A name must stay short enough for a file name on every file system.
        assertTrue(name.length < 255)
    }

    // ---- transfer rate -----------------------------------------------------

    @Test
    fun rateNeedsTwoSecondsOfSamples() {
        val estimator = TransferRateEstimator()
        assertNull(estimator.update(0L, 0L))
        assertNull(estimator.update(1000L, 1_500L))
        assertEquals(1000.0, estimator.update(2_000L, 2_000L)!!, 0.001)
    }

    @Test
    fun rateFollowsTheCurrentSpeedInsideTheWindow() {
        val estimator = TransferRateEstimator(windowMs = 8_000L)
        var now = 0L
        var bytes = 0L
        // 1000 B/s for ten seconds.
        repeat(20) {
            estimator.update(bytes, now)
            bytes += 500L
            now += 500L
        }
        assertEquals(1000.0, estimator.update(bytes, now)!!, 0.01)
        // Then 5000 B/s: samples older than the window drop out.
        repeat(24) {
            bytes += 2_500L
            now += 500L
            estimator.update(bytes, now)
        }
        assertEquals(5000.0, estimator.update(bytes, now)!!, 0.01)
    }

    @Test
    fun rateStopsWhileNothingArrivesAndRestartsAfterADownloadStartsOver() {
        val estimator = TransferRateEstimator(windowMs = 8_000L)
        estimator.update(0L, 0L)
        assertEquals(1000.0, estimator.update(8_000L, 8_000L)!!, 0.001)
        // Nothing arrives: no rate is reported while the window goes quiet.
        assertNull(estimator.update(8_000L, 20_000L))
        // A count that went down means the download started over.
        assertNull(estimator.update(100L, 20_100L))
        assertNull(estimator.update(1_100L, 21_200L))
        assertEquals(1000.0, estimator.update(2_100L, 22_100L)!!, 0.001)
    }

    // ---- first-time setup progress ----------------------------------------

    @Test
    fun setupLinesBecomeStages() {
        assertEquals(SetupStage.COMPONENTS_READY, IpatoolEngine.parseSetupLine("APPORA_STATUS sap=cached")!!.stage)
        assertEquals(SetupStage.FETCHING_COMPONENTS, IpatoolEngine.parseSetupLine("APPORA_STATUS sap=bootstrap")!!.stage)
        val components = IpatoolEngine.parseSetupLine("APPORA_PROGRESS_SAP read=4096")!!
        assertEquals(4096L, components.transferredBytes)
        assertNull(components.fraction)
        val runtime = IpatoolEngine.parseSetupLine("APPORA_PROGRESS_UNICORN total=1000 offset=250")!!
        assertEquals(SetupStage.FETCHING_RUNTIME, runtime.stage)
        assertEquals(0.25f, runtime.fraction!!, 0.0001f)
        assertEquals(SetupStage.SIGNING_IN, IpatoolEngine.parseSetupLine("APPORA_PROGRESS_UNICORN total=1000 offset=1000")!!.stage)
        assertNull(IpatoolEngine.parseSetupLine("some other engine output"))
        assertNull(IpatoolEngine.parseSetupLine("APPORA_STATUS sap=something-new"))
    }

    // ---- formatting --------------------------------------------------------

    @Test
    fun sizesRatesAndElapsedTimesAreFormatted() {
        assertEquals("—", formatFileSize(0L))
        assertEquals("—", formatFileSize(-1L))
        assertEquals("512 B", formatFileSize(512L))
        assertEquals("1.5 KB", formatFileSize(1_536L))
        assertEquals("2.0 GB", formatFileSize(2L * 1024 * 1024 * 1024))
        assertEquals("", formatRate(0.0))
        assertEquals("999 B", formatRate(999.4))
        assertEquals("1.5 MB", formatRate(1.5 * 1024 * 1024))
        assertEquals("0:05", formatElapsed(5_000L))
        assertEquals("12:05", formatElapsed(725_000L))
        assertEquals("1:00:00", formatElapsed(3_600_000L))
    }
}
