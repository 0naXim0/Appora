package com.appora.app.data.plist

import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Offset
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Encryption state of one Mach-O slice, from its LC_ENCRYPTION_INFO command. */
data class MachEncryption(
    /** True when the slice is FairPlay-encrypted (cryptid != 0). */
    val encrypted: Boolean,
    /** Raw cryptid value: 0 = not encrypted, 1 = App Store FairPlay DRM. */
    val cryptId: Int,
    /** Offset of the encrypted segment, if reported. */
    val cryptOffset: Int,
    /** Size of the encrypted segment, if reported. */
    val cryptSize: Int
)

/** Result of scanning every slice of an executable. */
data class EncryptionReport(
    /**
     * null when no encryption load command was found (the binary predates the
     * command or is not a Mach-O we understand); otherwise true when ANY slice
     * carries a non-zero cryptid, which is how App Store FairPlay IPAs ship.
     */
    val encrypted: Boolean?,
    val cryptId: Int,
    val slices: List<MachEncryption>
) {
    companion object {
        val UNKNOWN = EncryptionReport(null, 0, emptyList())
    }
}

/** Reads CPU architectures and FairPlay encryption state from Mach-O binaries inside an IPA. */
object MachO {

    private const val FAT_MAGIC = 0xCAFEBABEL
    private const val FAT_MAGIC_64 = 0xCAFEBABFL
    private const val MH_MAGIC = 0xFEEDFACEL
    private const val MH_MAGIC_64 = 0xFEEDFACFL

    private const val LC_ENCRYPTION_INFO = 0x21
    private const val LC_ENCRYPTION_INFO_64 = 0x2C
    private const val MAX_COMMANDS = 65536

    fun architectures(bytes: ByteArray): List<String> {
        if (bytes.size < 8) return emptyList()
        val be = readInt(bytes, 0, ByteOrder.BIG_ENDIAN).toLong() and 0xFFFFFFFFL
        val le = readInt(bytes, 0, ByteOrder.LITTLE_ENDIAN).toLong() and 0xFFFFFFFFL

        return when {
            be == FAT_MAGIC || le == FAT_MAGIC ||
                be == FAT_MAGIC_64 || le == FAT_MAGIC_64 -> {
                // Linked set: a fat binary may carry several slices of the same
                // CPU family, and the UI keys architectures by name.
                val names = linkedSetOf<String>()
                parseFat(bytes).forEach { names += it.cpu }
                names.toList()
            }
            else -> listOfNotNull(
                when {
                    le == MH_MAGIC_64 || le == MH_MAGIC -> cpuName(readInt(bytes, 4, ByteOrder.LITTLE_ENDIAN))
                    be == MH_MAGIC_64 || be == MH_MAGIC -> cpuName(readInt(bytes, 4, ByteOrder.BIG_ENDIAN))
                    else -> null
                }
            )
        }
    }

    /**
     * Scans every slice for LC_ENCRYPTION_INFO / LC_ENCRYPTION_INFO_64 and
     * reports whether the executable is FairPlay-encrypted. App Store IPAs
     * carry cryptid = 1 on their arm slice; a dumped/decrypted IPA reports
     * cryptid = 0, and a non-App Store build has no encryption command at all.
     */
    fun encryption(bytes: ByteArray): EncryptionReport {
        if (bytes.size < 8) return EncryptionReport.UNKNOWN
        val be = readInt(bytes, 0, ByteOrder.BIG_ENDIAN).toLong() and 0xFFFFFFFFL
        val le = readInt(bytes, 0, ByteOrder.LITTLE_ENDIAN).toLong() and 0xFFFFFFFFL

        val slices = when {
            be == FAT_MAGIC || le == FAT_MAGIC ||
                be == FAT_MAGIC_64 || le == FAT_MAGIC_64 ->
                parseFat(bytes).mapNotNull { slice -> scanSlice(bytes, slice.offset) }
            else -> listOfNotNull(scanSlice(bytes, 0))
        }
        if (slices.isEmpty()) return EncryptionReport.UNKNOWN
        val encrypted = slices.any { it.encrypted }
        val cryptId = slices.maxOf { it.cryptId }
        return EncryptionReport(
            encrypted = encrypted,
            cryptId = cryptId,
            slices = slices
        )
    }

    // ---------------------------------------------------------------- slices

    private data class SliceInfo(val offset: Int, val size: Int, val cpu: String)

    /**
     * Fat headers and their slices do not share endianness (macOS fat files
     * are big-endian while the arm slices inside are little-endian), so both
     * orders are accepted and re-checked against the slice's own magic.
     */
    private fun parseFat(bytes: ByteArray): List<SliceInfo> {
        if (bytes.size < 8) return emptyList()
        val be = readInt(bytes, 0, ByteOrder.BIG_ENDIAN).toLong() and 0xFFFFFFFFL
        val le = readInt(bytes, 0, ByteOrder.LITTLE_ENDIAN).toLong() and 0xFFFFFFFFL
        val (order, fat64) = when {
            be == FAT_MAGIC -> ByteOrder.BIG_ENDIAN to false
            le == FAT_MAGIC -> ByteOrder.LITTLE_ENDIAN to false
            be == FAT_MAGIC_64 -> ByteOrder.BIG_ENDIAN to true
            le == FAT_MAGIC_64 -> ByteOrder.LITTLE_ENDIAN to true
            else -> return emptyList()
        }
        val count = readInt(bytes, 4, order)
        if (count <= 0 || count > 32) return emptyList()
        val entrySize = if (fat64) 32 else 20
        val result = arrayListOf<SliceInfo>()
        for (index in 0 until count) {
            val base = 8 + index * entrySize
            if (base + entrySize > bytes.size) break
            val cpu = cpuName(readInt(bytes, base, order)) ?: continue
            val (offset, size) = if (fat64) {
                // fat_arch_64: cputype, cpusubtype, offset(uint64), size(uint64), align, reserved
                readLong(bytes, base + 8, order).toInt() to readLong(bytes, base + 16, order).toInt()
            } else {
                // fat_arch: cputype, cpusubtype, offset(uint32), size(uint32), align
                readInt(bytes, base + 8, order) to readInt(bytes, base + 12, order)
            }
            // The slice only has to START inside the bytes we hold: real
            // executables are far larger than the prefix that is read, and
            // the header plus its load commands — everything the scan needs —
            // sit at the slice's start. Rejecting a slice because its total
            // size ran past the prefix used to hide the encryption state of
            // every large executable.
            if (offset >= 0 && size > 0 && offset < bytes.size) {
                result += SliceInfo(offset, size, cpu)
            }
        }
        return result
    }

    /** Scans one Mach-O slice, accepting either byte order at [start]. */
    private fun scanSlice(bytes: ByteArray, start: Int): MachEncryption? {
        val be = readInt(bytes, start, ByteOrder.BIG_ENDIAN).toLong() and 0xFFFFFFFFL
        val order = when (be) {
            MH_MAGIC, MH_MAGIC_64 -> ByteOrder.BIG_ENDIAN
            else -> ByteOrder.LITTLE_ENDIAN
        }
        return runCatching { thinScanInto(bytes, start, order) }.getOrNull()
    }

    /**
     * Walks the load-command table of one Mach-O slice starting at [start]
     * looking for the encryption info command. Bounds are checked at every
     * step so a corrupt or hostile binary can never throw.
     */
    private fun thinScanInto(bytes: ByteArray, start: Int, order: ByteOrder): MachEncryption? {
        if (start + 28 > bytes.size) return null
        val magic = readInt(bytes, start, order).toLong() and 0xFFFFFFFFL
        val is64 = magic == MH_MAGIC_64
        if (!is64 && magic != MH_MAGIC) return null
        val ncmds = readInt(bytes, start + 16, order)
        if (ncmds <= 0 || ncmds > MAX_COMMANDS) return null

        // Header size: the 64-bit header carries an extra reserved field (32
        // bytes total); the 32-bit header is 28 bytes.
        var cursor = start + if (is64) 32 else 28
        repeat(ncmds) {
            if (cursor + 8 > bytes.size) return null
            val cmd = readInt(bytes, cursor, order)
            val cmdSize = readInt(bytes, cursor + 4, order)
            if (cmdSize < 8 || cursor + cmdSize > bytes.size) return null

            if (cmd == LC_ENCRYPTION_INFO && cmdSize >= 20) {
                val cryptId = readInt(bytes, cursor + 16, order)
                return MachEncryption(
                    encrypted = cryptId != 0,
                    cryptId = cryptId,
                    cryptOffset = readInt(bytes, cursor + 8, order),
                    cryptSize = readInt(bytes, cursor + 12, order)
                )
            }
            if (cmd == LC_ENCRYPTION_INFO_64 && cmdSize >= 24) {
                val cryptId = readInt(bytes, cursor + 16, order)
                return MachEncryption(
                    encrypted = cryptId != 0,
                    cryptId = cryptId,
                    cryptOffset = readInt(bytes, cursor + 8, order),
                    cryptSize = readInt(bytes, cursor + 12, order)
                )
            }
            cursor += cmdSize
        }
        // A well-formed Mach-O without the command: definitely not encrypted.
        return MachEncryption(encrypted = false, cryptId = 0, cryptOffset = 0, cryptSize = 0)
    }

    private fun cpuName(rawType: Int): String? {
        val type = rawType and 0xFFFF
        val abi64 = (rawType and 0x01000000) != 0
        return when (type) {
            7 -> if (abi64) "x86_64" else "i386"
            12 -> when {
                (rawType and 0x02000000) != 0 -> "arm64_32"
                abi64 -> "arm64"
                else -> "armv7"
            }
            18 -> if (abi64) "arm64" else "arm"
            else -> null
        }
    }

    private fun readInt(bytes: ByteArray, offset: Int, order: ByteOrder): Int {
        if (offset < 0 || offset + 4 > bytes.size) return 0
        return ByteBuffer.wrap(bytes, offset, 4).order(order).int
    }

    private fun readLong(bytes: ByteArray, offset: Int, order: ByteOrder): Long {
        if (offset < 0 || offset + 8 > bytes.size) return 0L
        return ByteBuffer.wrap(bytes, offset, 8).order(order).long
    }
}
