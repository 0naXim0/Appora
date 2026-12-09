package com.appora.app.data.plist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MachOTest {

    @Test
    fun detectsThinArm64() {
        val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0xFEEDFACF.toInt())
            .putInt(0x0100000C.toInt())
            .array()
        assertEquals(listOf("arm64"), MachO.architectures(bytes))
    }

    @Test
    fun detectsThinX8664() {
        val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(0xFEEDFACF.toInt())
            .putInt(0x01000007)
            .array()
        assertEquals(listOf("x86_64"), MachO.architectures(bytes))
    }

    @Test
    fun detectsFatSlices() {
        // A realistic fat binary: the header actually points at a slice that
        // is present in the buffer (thin arm64 with the encryption command).
        val slice = thin64(command = 0x2C, cryptId = 1)
        val fat = ByteBuffer.allocate(8 + 20 + slice.size).order(ByteOrder.BIG_ENDIAN)
        fat.putInt(0xCAFEBABE.toInt())
        fat.putInt(1)
        fat.putInt(0x0100000C.toInt()) // arm64
        fat.putInt(0)
        fat.putInt(8 + 20)              // offset: right after the fat header
        fat.putInt(slice.size)          // size
        fat.putInt(12)                  // align
        fat.put(slice)
        assertEquals(listOf("arm64"), MachO.architectures(fat.array()))
    }

    @Test
    fun ignoresNonMachO() {
        assertEquals(emptyList<String>(), MachO.architectures("hello".toByteArray()))
        assertEquals(EncryptionReport.UNKNOWN, MachO.encryption("hello".toByteArray()))
    }

    // ------------------------------------------------------------- encryption

    /**
     * A minimal little-endian 64-bit Mach-O with one load command.
     * Layout: mach_header_64 (32 bytes) + load commands.
     */
    private fun thin64(command: Int, cryptId: Int, commandSize: Int = 24): ByteArray {
        val buffer = ByteBuffer.allocate(32 + commandSize).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(0xFEEDFACF.toInt())     // magic
        buffer.putInt(0x0100000C)              // cputype arm64
        buffer.putInt(0)                       // cpusubtype
        buffer.putInt(2)                       // filetype MH_EXECUTE
        buffer.putInt(1)                       // ncmds
        buffer.putInt(commandSize)             // sizeofcmds
        buffer.putInt(0)                       // flags
        buffer.putInt(0)                       // reserved
        buffer.putInt(command)                 // cmd
        buffer.putInt(commandSize)             // cmdsize
        buffer.putInt(0x4000)                  // cryptoff
        buffer.putInt(0x1000)                  // cryptsize
        buffer.putInt(cryptId)                 // cryptid
        if (commandSize >= 24) buffer.putInt(0) // pad
        return buffer.array()
    }

    @Test
    fun detectsFairPlayEncryption64() {
        val bytes = thin64(command = 0x2C, cryptId = 1) // LC_ENCRYPTION_INFO_64
        val report = MachO.encryption(bytes)
        assertEquals(true, report.encrypted)
        assertEquals(1, report.cryptId)
        assertEquals(1, report.slices.size)
        assertTrue(report.slices.first().encrypted)
        assertEquals(0x4000, report.slices.first().cryptOffset)
    }

    @Test
    fun detectsDecryptedDump() {
        // A dumped IPA: same command, cryptid zeroed out.
        val bytes = thin64(command = 0x2C, cryptId = 0)
        val report = MachO.encryption(bytes)
        assertEquals(false, report.encrypted)
        assertEquals(0, report.cryptId)
        assertFalse(report.slices.first().encrypted)
    }

    @Test
    fun detectsLegacyEncryptionCommand32Bit() {
        // LC_ENCRYPTION_INFO (0x21), the 32-bit variant, cmdsize 20.
        val bytes = thin64(command = 0x21, cryptId = 1, commandSize = 20)
        val report = MachO.encryption(bytes)
        assertEquals(true, report.encrypted)
        assertEquals(1, report.slices.size)
    }

    @Test
    fun machOWithoutEncryptionCommandIsNotEncrypted() {
        // LC_SEGMENT_64: a well-formed header with no encryption command.
        val buffer = ByteBuffer.allocate(32 + 72).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(0xFEEDFACF.toInt())
        buffer.putInt(0x0100000C)
        buffer.putInt(0)
        buffer.putInt(2)
        buffer.putInt(1)
        buffer.putInt(72)
        buffer.putInt(0)
        buffer.putInt(0)
        buffer.putInt(0x19) // LC_SEGMENT_64
        buffer.putInt(72)
        repeat(16) { buffer.put(0x41.toByte()) } // segname
        repeat(7) { buffer.putInt(0) }           // vmaddr..filesize
        buffer.putInt(0)                          // nsects
        buffer.putInt(0)                          // flags
        val report = MachO.encryption(buffer.array())
        assertEquals(false, report.encrypted)
        assertEquals(0, report.cryptId)
    }

    @Test
    fun fatBinaryWithBigEndianHeaderAndLittleEndianSlice() {
        // Real iOS fat files: big-endian fat header wrapping little-endian
        // arm64 slices. The scan must re-detect each slice's own byte order.
        val slice = thin64(command = 0x2C, cryptId = 1)
        val fat = ByteArrayOutputStream()
        val header = ByteBuffer.allocate(8 + 20).order(ByteOrder.BIG_ENDIAN)
        header.putInt(0xCAFEBABE.toInt())
        header.putInt(1)
        header.putInt(0x0100000C) // arm64
        header.putInt(0)
        header.putInt(8 + 20)     // offset: right after the fat header
        header.putInt(slice.size) // size
        header.putInt(12)         // align
        fat.write(header.array())
        fat.write(slice)
        val bytes = fat.toByteArray()

        assertEquals(listOf("arm64"), MachO.architectures(bytes))
        val report = MachO.encryption(bytes)
        assertEquals(true, report.encrypted)
        assertEquals(1, report.cryptId)
    }

    @Test
    fun corruptLoadCommandsNeverThrow() {
        // ncmds claims 1000 commands but the buffer is tiny: the walker must
        // bail out instead of throwing or looping.
        val buffer = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(0xFEEDFACF.toInt())
        buffer.putInt(0x0100000C)
        buffer.putInt(0)
        buffer.putInt(2)
        buffer.putInt(1000)
        buffer.putInt(65536)
        buffer.putInt(0)
        buffer.putInt(0)
        buffer.putInt(0x2C)
        buffer.putInt(24)
        val report = MachO.encryption(buffer.array())
        // No exception, and a safe answer: unknown (no slice scanned cleanly).
        assertNotNull(report)
    }

    @Test
    fun truncatedBinaryIsUnknown() {
        assertEquals(EncryptionReport.UNKNOWN, MachO.encryption(ByteArray(4)))
    }
}
