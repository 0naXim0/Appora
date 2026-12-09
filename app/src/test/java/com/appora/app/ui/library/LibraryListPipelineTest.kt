package com.appora.app.ui.library

import com.appora.app.data.db.LibraryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Library list pipeline. [computeVisible] is pure on purpose — it is the
 * only code that decides what the list shows, and these tests pin its
 * behavior without a database or an Android device.
 */
class LibraryListPipelineTest {

    private fun item(
        id: String,
        appName: String = "App $id",
        fileName: String = "$id.ipa",
        bundleId: String = "com.example.$id",
        encrypted: Boolean? = true,
        sizeBytes: Long = 1000,
        importedAt: Long = 1_000L,
        appNameBlank: Boolean = false
    ) = LibraryEntity(
        id = id,
        fileName = fileName,
        filePath = "/data/$fileName",
        appName = if (appNameBlank) "" else appName,
        bundleId = bundleId,
        version = "1.0",
        build = "1",
        minOs = "15.0",
        platform = "iphone",
        architectures = emptyList(),
        deviceFamilies = emptyList(),
        sizeBytes = sizeBytes,
        sha256 = "hash-$id",
        downloadedAt = null,
        importedAt = importedAt,
        source = "DOWNLOAD",
        encrypted = encrypted,
        artworkUrl = ""
    )

    @Test
    fun `query matches file name, app name or bundle id, ignoring case`() {
        val items = listOf(
            item("a", appName = "YouTube Music", bundleId = "com.google.ios.ytm"),
            item("b", appName = "Telegram", bundleId = "org.telegram"),
            item("c", appName = "Overcast", bundleId = "com.overcast.fm")
        )
        // Matches by app name, ignoring case.
        assertEquals(
            listOf("a"),
            computeVisible(items, "youtube", LibraryFilter.ALL, LibrarySort.DATE).map { it.id }
        )
        // Matches by bundle id.
        assertEquals(
            listOf("b"),
            computeVisible(items, "telegram", LibraryFilter.ALL, LibrarySort.DATE).map { it.id }
        )
        // Matches by file name.
        assertEquals(
            listOf("c"),
            computeVisible(items, "c.ipa", LibraryFilter.ALL, LibrarySort.DATE).map { it.id }
        )
        // A blank query shows everything.
        assertEquals(
            3,
            computeVisible(items, " ", LibraryFilter.ALL, LibrarySort.DATE).size
        )
    }

    @Test
    fun `the drm filter shows exactly the packages whose state is known`() {
        val items = listOf(
            item("enc", encrypted = true),
            item("dec", encrypted = false),
            item("unknown", encrypted = null)
        )
        // ALL shows everything, unknown states included.
        assertEquals(
            setOf("enc", "dec", "unknown"),
            computeVisible(items, "", LibraryFilter.ALL, LibrarySort.DATE).map { it.id }.toSet()
        )
        // A specific filter shows only the packages PROVEN to be in that
        // state — a package whose state was never read is not "decrypted",
        // so it does not claim to be.
        assertEquals(
            setOf("dec"),
            computeVisible(items, "", LibraryFilter.DECRYPTED, LibrarySort.DATE).map { it.id }.toSet()
        )
        assertEquals(
            setOf("enc"),
            computeVisible(items, "", LibraryFilter.ENCRYPTED, LibrarySort.DATE).map { it.id }.toSet()
        )
    }

    @Test
    fun `sorting by name is case-insensitive and falls back to the file name`() {
        val items = listOf(
            item("zeta", appName = "zeta", appNameBlank = false),
            item("blank", appNameBlank = true, fileName = "alpha.ipa"),
            item("ALPHA", appName = "ALPHA")
        )
        // The blank app name falls back to its file name; case is ignored.
        assertEquals(
            listOf("ALPHA", "blank", "zeta"),
            computeVisible(items, "", LibraryFilter.ALL, LibrarySort.NAME).map { it.id }
        )
    }

    @Test
    fun `sorting by date and size is descending`() {
        val items = listOf(
            item("old", importedAt = 1L, sizeBytes = 10),
            item("new", importedAt = 3L, sizeBytes = 1),
            item("mid", importedAt = 2L, sizeBytes = 100)
        )
        assertEquals(
            listOf("new", "mid", "old"),
            computeVisible(items, "", LibraryFilter.ALL, LibrarySort.DATE).map { it.id }
        )
        assertEquals(
            listOf("mid", "old", "new"),
            computeVisible(items, "", LibraryFilter.ALL, LibrarySort.SIZE).map { it.id }
        )
    }

    @Test
    fun `query and filter compose`() {
        val items = listOf(
            item("a", appName = "YouTube Music", encrypted = true),
            item("b", appName = "YouTube Kids", encrypted = false),
            item("c", appName = "Telegram", encrypted = false)
        )
        assertEquals(
            listOf("b"),
            computeVisible(items, "you", LibraryFilter.DECRYPTED, LibrarySort.DATE).map { it.id }
        )
    }

    /**
     * A measured bound, not a claim about the device: the pipeline is the
     * only O(n) work left on the list path (it runs off the main thread),
     * and for several hundred packages it must stay far below a frame. The
     * measured number is printed for the release report.
     */
    @Test
    fun `the pipeline stays fast for several hundred packages`() {
        val items = (1..500).map { index ->
            item(
                id = "pkg$index",
                appName = "Package $index",
                bundleId = "com.example.pkg$index",
                encrypted = if (index % 3 == 0) null else index % 2 == 0,
                sizeBytes = index * 1000L,
                importedAt = index.toLong()
            )
        }
        // Warm-up (JIT), then measure.
        repeat(20) { computeVisible(items, "pkg", LibraryFilter.ALL, LibrarySort.NAME) }
        val started = System.nanoTime()
        val visible = computeVisible(items, "pkg", LibraryFilter.ALL, LibrarySort.NAME)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000.0
        println("computeVisible for 500 packages: $elapsedMs ms (${visible.size} visible)")
        assertEquals(500, visible.size)
        assertTrue("pipeline took $elapsedMs ms for 500 packages", elapsedMs < 100.0)
    }
}
