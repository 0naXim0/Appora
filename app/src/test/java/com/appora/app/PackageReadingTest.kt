package com.appora.app

import com.appora.app.data.ipa.CrushedPng
import com.appora.app.data.plist.MachO
import com.appora.app.ui.batch.parseAppIds
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the pure reading logic: the Apple-crushed PNG repair, the
 * FairPlay encryption detection in Mach-O executables, and the App-ID
 * parser of the batch screen.
 */
class PackageReadingTest {

    // ---- Apple-crushed PNG --------------------------------------------------

    @Test
    fun aCrushedPngIsRebuiltIntoTheOriginal() {
        val original = png(
            chunk("IHDR", ihdr(width = 2, height = 2, colorType = 6)),
            chunk("IDAT", deflated(ByteArray(16) { it.toByte() })),
            chunk("IEND", ByteArray(0))
        )

        // What Apple's pngcrush -apple does: a CgBI chunk in front and the
        // data of every critical chunk byte-swapped in 4-byte words.
        val crushed = png(
            chunk("CgBI", byteArrayOf(0, 0, 0, 1)),
            chunk("IHDR", swapWords(ihdr(width = 2, height = 2, colorType = 6))),
            chunk("IDAT", swapWords(deflated(ByteArray(16) { it.toByte() }))),
            chunk("IEND", ByteArray(0))
        )

        assertTrue(CrushedPng.isCrushed(crushed))
        assertFalse(CrushedPng.isCrushed(original))
        assertArrayEquals(original, CrushedPng.rebuild(crushed))
    }

    @Test
    fun ancillaryChunksSurviveTheRepair() {
        val text = chunk("tEXt", "Comment".toByteArray(Charsets.US_ASCII))
        val crushed = png(
            chunk("CgBI", byteArrayOf(0, 0, 0, 1)),
            chunk("IHDR", swapWords(ihdr(1, 1, 6))),
            text,
            chunk("IEND", ByteArray(0))
        )
        val rebuilt = CrushedPng.rebuild(crushed)!!
        // The ancillary chunk is copied verbatim, CgBI dropped.
        assertFalse(containsBytes(rebuilt, "CgBI".toByteArray(Charsets.US_ASCII)))
        assertTrue(containsBytes(rebuilt, text))
    }

    /** True when [needle] appears anywhere in [haystack]. */
    private fun containsBytes(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty()) return true
        outer@ for (index in 0..haystack.size - needle.size) {
            for (offset in needle.indices) {
                if (haystack[index + offset] != needle[offset]) continue@outer
            }
            return true
        }
        return false
    }

    @Test
    fun garbageIsRejectedNotRepaired() {
        assertNull(CrushedPng.rebuild(ByteArray(0)))
        assertNull(CrushedPng.rebuild("not a png at all".toByteArray()))
        // A truncated stream cannot be repaired either.
        val crushed = png(
            chunk("CgBI", byteArrayOf(0, 0, 0, 1)),
            chunk("IHDR", swapWords(ihdr(1, 1, 6)))
        )
        assertNull(CrushedPng.rebuild(crushed.copyOf(crushed.size - 3)))
    }

    // ---- Mach-O encryption -------------------------------------------------

    @Test
    fun anEncryptionCommandWithCryptidOneMeansEncrypted() {
        val bytes = machO(command = 0x2C, cryptId = 1)
        val report = MachO.encryption(bytes)
        assertEquals(true, report.encrypted)
        assertEquals(1, report.cryptId)
    }

    @Test
    fun aCryptidOfZeroMeansDecrypted() {
        val report = MachO.encryption(machO(command = 0x2C, cryptId = 0))
        assertEquals(false, report.encrypted)
        assertEquals(0, report.cryptId)
    }

    @Test
    fun aBinaryWithoutTheCommandReportsNotEncrypted() {
        // A load command that is not the encryption info command.
        val report = MachO.encryption(machO(command = 0x19, cryptId = 1))
        assertEquals(false, report.encrypted)
    }

    @Test
    fun garbageIsNotMachO() {
        assertNull(MachO.encryption(ByteArray(32)).encrypted)
        assertNull(MachO.encryption(ByteArray(0)).encrypted)
    }

    @Test
    fun architecturesComeFromTheFatHeader() {
        // A fat binary carrying one arm64 slice with the encryption command.
        // The fat header and its slice table are big-endian.
        val slice = machO(command = 0x2C, cryptId = 1)
        val fat = ByteArrayOutputStream()
        fat.write(byteArrayOf(0xCA.toByte(), 0xFE.toByte(), 0xBA.toByte(), 0xBE.toByte())) // FAT_MAGIC
        fat.write(int32be(1))            // one slice
        fat.write(int32be(0x0100000C))   // arm64
        fat.write(int32be(0))            // subtype
        fat.write(int32be(4096))         // offset in the file
        fat.write(int32be(slice.size))   // size
        fat.write(int32be(14))           // align
        repeat(4096 - fat.size()) { fat.write(0) }
        fat.write(slice)
        val bytes = fat.toByteArray()
        assertEquals(listOf("arm64"), MachO.architectures(bytes))
        assertEquals(true, MachO.encryption(bytes).encrypted)
    }

    // ---- batch App-ID parsing ----------------------------------------------

    @Test
    fun appIdsParseFromAnySeparatorAndKeepPinnedVersions() {
        val parsed = parseAppIds("123456789, 987654321:8843112\n333:444 junk")
        assertEquals(
            listOf(123456789L to null, 987654321L to "8843112", 333L to "444"),
            parsed
        )
    }

    @Test
    fun junkTokensAreDropped() {
        assertTrue(parseAppIds("hello, 12.5, ,,;").isEmpty())
        assertEquals(listOf(12L to null), parseAppIds("12 junk 13x"))
    }

    // ---- helpers -----------------------------------------------------------

    private fun png(vararg chunks: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        )
        chunks.forEach(output::write)
        return output.toByteArray()
    }

    /** One PNG chunk: length, type, data, CRC-32 over type and data. All big-endian, as PNG stores them. */
    private fun chunk(type: String, data: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(int32be(data.size))
        output.write(type.toByteArray(Charsets.US_ASCII))
        output.write(data)
        val crc = CRC32()
        crc.update(type.toByteArray(Charsets.US_ASCII))
        crc.update(data)
        output.write(int32be(crc.value.toInt()))
        return output.toByteArray()
    }

    private fun ihdr(width: Int, height: Int, colorType: Int): ByteArray {
        val data = ByteArrayOutputStream()
        data.write(int32be(width))
        data.write(int32be(height))
        data.write(byteArrayOf(8, colorType.toByte(), 0, 0, 0))
        return data.toByteArray()
    }

    private fun deflated(data: ByteArray): ByteArray {
        val deflater = java.util.zip.Deflater()
        deflater.setInput(data)
        deflater.finish()
        val buffer = ByteArray(64)
        val output = ByteArrayOutputStream()
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            output.write(buffer, 0, count)
        }
        deflater.end()
        return output.toByteArray()
    }

    private fun swapWords(data: ByteArray): ByteArray {
        val swapped = data.copyOf()
        var index = 0
        while (index + 4 <= swapped.size) {
            val b0 = swapped[index]
            swapped[index] = swapped[index + 3]
            swapped[index + 3] = b0
            val b1 = swapped[index + 1]
            swapped[index + 1] = swapped[index + 2]
            swapped[index + 2] = b1
            index += 4
        }
        return swapped
    }

    /**
     * A little-endian 64-bit Mach-O with one load command that can be made
     * the LC_ENCRYPTION_INFO_64 command (0x2C) or something else.
     */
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
        output.write(int32(0x1000))               // cryptsize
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
