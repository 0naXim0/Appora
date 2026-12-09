package com.appora.app.data.ipa

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32

/**
 * Reads Apple-optimized ("crushed") PNGs, the format every image inside an
 * IPA downloaded from the App Store is in.
 *
 * Xcode's `pngcrush -apple` rewrites a PNG two ways: the data of every
 * critical chunk (IHDR, PLTE, IDAT, IEND) is byte-swapped in 4-byte words,
 * and a `CgBI` chunk is added in front. The swapped bytes make the file
 * unreadable for Android's BitmapFactory — which is why icons of downloaded
 * packages stayed blank. The pixels themselves are stored as premultiplied
 * BGRA instead of RGBA, which [rebuild] leaves to the caller to correct
 * while decoding.
 */
object CrushedPng {

    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val CGBI = "CgBI".toByteArray(Charsets.US_ASCII)

    /** True when [bytes] is a PNG with the CgBI marker of an Apple-crushed image. */
    fun isCrushed(bytes: ByteArray): Boolean {
        if (bytes.size < 16 || !bytes.startsWith(PNG_SIGNATURE)) return false
        // The CgBI chunk comes first: length 4, type "CgBI", 4 data bytes, crc.
        return bytes.copyOfRange(12, 16).contentEquals(CGBI)
    }

    /**
     * Restores a standard PNG structure: the data of every critical chunk is
     * byte-swapped back in 4-byte words, the CgBI chunk is dropped, and the
     * CRC of every repaired chunk is recomputed so the result is a valid PNG.
     * The decoded pixels are still premultiplied BGRA — the caller must swap
     * the red and blue channels and undo the premultiplication while
     * decoding.
     *
     * Returns null when [bytes] is not a chunked PNG at all.
     */
    fun rebuild(bytes: ByteArray): ByteArray? {
        if (bytes.size < 8 || !bytes.startsWith(PNG_SIGNATURE)) return null
        val output = ByteArrayOutputStream(bytes.size)
        output.write(PNG_SIGNATURE)
        var cursor = 8
        while (cursor + 8 <= bytes.size) {
            val length = readInt(bytes, cursor)
            if (length < 0 || length.toLong() + 12 > bytes.size - cursor) return null
            val type = bytes.copyOfRange(cursor + 4, cursor + 8)
            val dataStart = cursor + 8
            val dataEnd = dataStart + length
            when {
                // The optimization marker is dropped completely.
                type.contentEquals(CGBI) -> Unit

                isCritical(type) -> {
                    val restored = swapWords(bytes, dataStart, length)
                    output.write(intBytes(length))
                    output.write(type)
                    output.write(restored)
                    output.write(intBytes(crc32(type, restored)))
                }

                // Ancillary chunks were never swapped; copy them verbatim
                // together with their length, type and CRC.
                else -> output.write(bytes, cursor, 12 + length)
            }
            cursor = dataEnd + 4
        }
        return if (cursor == bytes.size) output.toByteArray() else null
    }

    /** Critical chunks carry an uppercase first letter in their type. */
    private fun isCritical(type: ByteArray): Boolean {
        val first = type.firstOrNull()?.toInt()?.and(0xFF) ?: return false
        return first in 'A'.code..'Z'.code
    }

    /** Byte-swaps every full 4-byte word in `[from, from+length)`. */
    private fun swapWords(bytes: ByteArray, from: Int, length: Int): ByteArray {
        val data = bytes.copyOfRange(from, from + length)
        var index = 0
        while (index + 4 <= data.size) {
            val b0 = data[index]
            data[index] = data[index + 3]
            data[index + 3] = b0
            val b1 = data[index + 1]
            data[index + 1] = data[index + 2]
            data[index + 2] = b1
            index += 4
        }
        return data
    }

    /** CRC-32 of a chunk, over its type followed by its data. */
    private fun crc32(type: ByteArray, data: ByteArray): Int {
        val crc = CRC32()
        crc.update(type)
        crc.update(data)
        return crc.value.toInt()
    }

    private fun readInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun intBytes(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte()
    )

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean {
        if (size < prefix.size) return false
        for (index in prefix.indices) {
            if (this[index] != prefix[index]) return false
        }
        return true
    }
}
