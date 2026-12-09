package com.appora.app

import com.appora.app.data.ipa.FileRandomAccessReader
import com.appora.app.data.ipa.RandomAccessReader
import com.appora.app.data.ipa.RandomAccessZip
import com.appora.app.data.plist.IpaInspector
import com.appora.app.data.plist.MachO
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Tests for the 1.8.0 reading pipeline: archives whose per-entry headers are
 * resolved on first use (and the tolerance that brings), the sampled content
 * identity the Library scans with, and the Mach-O fix that keeps the
 * encryption state of large executables readable.
 */
class ZipAndDigestTest {

    @get:Rule
    val temporary = TemporaryFolder()

    /** [RandomAccessReader] over in-memory bytes that counts every read. */
    private class CountingBytesReader(private val bytes: ByteArray) : RandomAccessReader {
        var reads = 0
            private set

        override val length: Long = bytes.size.toLong()

        override fun readAt(position: Long, size: Int): ByteArray {
            reads++
            if (position >= length || size <= 0) return ByteArray(0)
            val end = minOf(length, position + size).toInt()
            return bytes.copyOfRange(position.toInt(), end)
        }

        override fun close() {}
    }

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { stream ->
            entries.forEach { (name, data) ->
                stream.putNextEntry(ZipEntry(name).apply { method = ZipEntry.DEFLATED })
                stream.write(data)
                stream.closeEntry()
            }
        }
        return output.toByteArray()
    }

    @Test
    fun openingAnArchiveReadsOnlyTheDirectoryNotEveryEntry() {
        // An archive with many entries used to cost one read per entry at
        // open; now opening is two reads (the tail with the end record, the
        // central directory) no matter how many entries there are.
        val entries = (0 until 200).map { index ->
            "Payload/App.app/file-$index" to ByteArray(64) { it.toByte() }
        }
        val reader = CountingBytesReader(zipOf(*entries.toTypedArray()))
        RandomAccessZip.open(reader).use { zip ->
            assertEquals(200, zip.entries.size)
            assertTrue("opening read ${reader.reads} chunks", reader.reads <= 2)
        }
    }

    @Test
    fun aBrokenLocalHeaderOfAnUnusedEntryNoLongerRejectsTheArchive() {
        // The second entry's local header is destroyed. Versions before the
        // lazy resolution read every local header at open, so one broken
        // entry made the whole package look like "not an IPA"; the good
        // entry must still be readable.
        val good = "Payload/App.app/Info.plist" to "plist-bytes".toByteArray()
        val other = "Payload/App.app/broken" to ByteArray(32)
        val bytes = zipOf(good, other).toMutableList()

        val secondHeader = indexOfPattern(bytes, "PK\u0003\u0004".toByteArray(), 2)
        assertTrue("second local header not found", secondHeader > 0)
        // Overwrite the signature with something that is not a header.
        for (offset in 0 until 4) bytes[secondHeader + offset] = 0x7F

        RandomAccessZip.open(CountingBytesReader(bytes.toByteArray())).use { zip ->
            val entry = zip.entry(good.first)
            assertNotNull(entry)
            assertEquals("plist-bytes", String(zip.read(entry!!)))
        }
    }

    @Test
    fun aBrokenLocalHeaderFailsOnlyTheEntryThatIsRead() {
        val good = "Payload/App.app/Info.plist" to "plist-bytes".toByteArray()
        val bytes = zipOf(good).toMutableList()
        val header = indexOfPattern(bytes, "PK\u0003\u0004".toByteArray(), 1)
        for (offset in 0 until 4) bytes[header + offset] = 0x7F
        RandomAccessZip.open(CountingBytesReader(bytes.toByteArray())).use { zip ->
            val entry = zip.entry(good.first)
            assertNotNull(entry)
            assertNull(runCatching { zip.read(entry!!) }.getOrNull())
        }
    }

    /** Position of the [occurrence]-th appearance of [needle] in [bytes]. */
    private fun indexOfPattern(bytes: List<Byte>, needle: ByteArray, occurrence: Int): Int {
        var found = 0
        outer@ for (index in 0..bytes.size - needle.size) {
            for (offset in needle.indices) {
                if (bytes[index + offset] != needle[offset]) continue@outer
            }
            found++
            if (found == occurrence) return index
        }
        return -1
    }

    // ---- sampled content identity ------------------------------------------

    @Test
    fun theSampleDigestIsStableAndSeparatesContent() {
        val packageA = zipOf("Payload/A.app/Info.plist" to "alpha".toByteArray())
        val packageB = zipOf("Payload/B.app/Info.plist" to "beta".toByteArray())
        val sameContentAgain = packageA.copyOf()

        val digestA = IpaInspector().sampleDigest(CountingBytesReader(packageA))
        assertEquals(digestA, IpaInspector().sampleDigest(CountingBytesReader(sameContentAgain)))
        assertTrue(
            "different content must produce different samples",
            digestA != IpaInspector().sampleDigest(CountingBytesReader(packageB))
        )
    }

    @Test
    fun theSampleDigestOfAChangedMiddleIsStillTheSample() {
        // A sample reads head and tail; a change in the middle of a large
        // enough package may not move it. That is the accepted trade of the
        // fast identity: it is used for duplicate detection, not for
        // integrity proofs (the full SHA-256 is one tap away in the
        // Inspector). This test pins that the sample reads only a bounded
        // amount, whatever the package size.
        val large = ByteArray(6 * 1024 * 1024) { (it % 251).toByte() }
        val reader = CountingBytesReader(large)
        IpaInspector().sampleDigest(reader)
        // 256 KB head + 256 KB tail at 256 KB chunks = a handful of reads.
        assertTrue("sample read ${reader.reads} chunks", reader.reads <= 3)
    }

    @Test
    fun theFullHashStillCoversEveryByte() {
        val bytes = ByteArray(5 * 1024 * 1024) { (it % 251).toByte() }
        val inspector = IpaInspector()
        val file = File(temporary.root, "big.ipa")
        file.writeBytes(bytes)
        val full = FileRandomAccessReader(file).use { inspector.fullSha256(it) }
        assertEquals(64, full.length)
        // The reference digest of the same bytes, computed independently.
        val reference = java.security.MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
        assertEquals(reference, full)
    }

    // ---- Mach-O fat slices larger than the prefix ---------------------------

    @Test
    fun aFatSliceLargerThanThePrefixStillReportsItsEncryption() {
        // Real executables are far larger than the 2 MB the inspector reads;
        // their load commands sit at the slice start. The scan used to drop
        // any slice that did not fit into the prefix completely, which hid
        // the encryption state of every large executable.
        val slice = machO(command = 0x2C, cryptId = 1)
        val fat = ByteArrayOutputStream()
        fat.write(byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte())) // FAT_MAGIC
        fat.write(int32be(1))              // one slice
        fat.write(int32be(0x0100000C))     // arm64
        fat.write(int32be(0))              // subtype
        fat.write(int32be(4096))           // offset of the slice
        fat.write(int32be(50 * 1024 * 1024)) // size: far beyond the bytes we hold
        fat.write(int32be(14))             // align
        repeat(4096 - fat.size()) { fat.write(0) }
        fat.write(slice)
        val bytes = fat.toByteArray()

        assertEquals(listOf("arm64"), MachO.architectures(bytes))
        val report = MachO.encryption(bytes)
        assertEquals(true, report.encrypted)
        assertEquals(1, report.cryptId)
    }

    /** A little-endian 64-bit Mach-O with one LC_ENCRYPTION_INFO_64 command. */
    private fun machO(command: Int, cryptId: Int): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(int32(0xFEEDFACF.toInt())) // magic, 64-bit
        output.write(int32(0x0100000C))          // cputype arm64
        output.write(int32(0))                   // cpusubtype
        output.write(int32(2))                   // filetype executable
        output.write(int32(1))                   // ncmds
        output.write(int32(24))                  // sizeofcmds
        output.write(int32(0))                   // flags
        output.write(int32(0))                   // reserved
        output.write(int32(command))             // cmd
        output.write(int32(24))                  // cmdsize
        output.write(int32(0))                   // cryptoff
        output.write(int32(0x1000))              // cryptsize
        output.write(int32(cryptId))             // cryptid
        output.write(int32(0))                   // pad
        return output.toByteArray()
    }

    private fun int32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte()
    )

    private fun int32be(value: Int): ByteArray = byteArrayOf(
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte()
    )
}
