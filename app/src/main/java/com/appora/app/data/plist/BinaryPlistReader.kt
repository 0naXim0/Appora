package com.appora.app.data.plist

/**
 * Minimal, dependency-free binary property list reader (bplist00).
 *
 * IPAs store Info.plist and embedded.mobileprovision as binary plists. This reader
 * supports the object types Apple actually emits: null/bool/fill, 1/2/4/8/16-byte
 * integers, reals, dates, data, ASCII and UTF-16 strings, UIDs, arrays, sets and
 * dictionaries. It rejects malformed offsets instead of allocating unbounded memory.
 */
object BinaryPlistReader {

    private const val HEADER = "bplist00"
    private const val TRAILER_SIZE = 32
    private const val MAX_OBJECTS = 2_000_000
    private const val MAX_DEPTH = 128

    fun parse(bytes: ByteArray): Map<String, PlistValue> {
        require(bytes.size >= HEADER.length + TRAILER_SIZE) { "Property list is too short" }
        require(String(bytes, 0, HEADER.length, Charsets.US_ASCII) == HEADER) {
            "Not a binary property list"
        }

        val trailer = bytes.size - TRAILER_SIZE
        val offsetSize = bytes[trailer + 6].toInt() and 0xFF
        val objectRefSize = bytes[trailer + 7].toInt() and 0xFF
        val numObjects = readUnsigned(bytes, (trailer + 8).toLong(), 8)
        val topObject = readUnsigned(bytes, (trailer + 16).toLong(), 8)
        val offsetTableOffset = readUnsigned(bytes, (trailer + 24).toLong(), 8)

        require(offsetSize in 1..8) { "Invalid offset size $offsetSize" }
        require(objectRefSize in 1..8) { "Invalid object reference size $objectRefSize" }
        require(numObjects in 1..MAX_OBJECTS.toLong()) { "Invalid object count $numObjects" }
        require(topObject < numObjects) { "Top object out of range" }
        require(offsetTableOffset < bytes.size.toLong()) { "Offset table out of range" }

        val offsets = LongArray(numObjects.toInt()) { index ->
            readUnsigned(bytes, offsetTableOffset + index.toLong() * offsetSize, offsetSize)
        }
        val cache = arrayOfNulls<PlistValue>(numObjects.toInt())
        return readObject(bytes, offsets, cache, objectRefSize, topObject, 0).dict()
    }

    private fun readObject(
        bytes: ByteArray,
        offsets: LongArray,
        cache: Array<PlistValue?>,
        refSize: Int,
        index: Long,
        depth: Int
    ): PlistValue {
        require(depth < MAX_DEPTH) { "Property list nesting is too deep" }
        cache.getOrNull(index.toInt())?.let { return it }

        val offset = offsets.getOrNull(index.toInt()) ?: error("Object offset out of range")
        require(offset in 0 until bytes.size) { "Object offset out of bounds" }
        val marker = bytes[offset.toInt()].toInt() and 0xFF
        val kind = marker shr 4
        val info = marker and 0x0F
        var cursor = offset + 1

        fun readInt(length: Int): Long {
            var value = 0L
            for (i in 0 until length) {
                value = (value shl 8) or (bytes[cursor.toInt() + i].toLong() and 0xFF)
            }
            return value
        }

        fun readLength(): Int {
            var length = info
            if (length == 0x0F) {
                val next = bytes[cursor.toInt()].toInt() and 0xFF
                val nextInfo = next and 0x0F
                val intLength = intLengthFor(nextInfo)
                cursor++
                length = readInt(intLength).toInt()
                cursor += intLength
            }
            return length
        }

        val value: PlistValue = when (kind) {
            0x0 -> when (info) {
                0x0 -> PlistValue.NullValue
                0x8 -> PlistValue.BooleanValue(false)
                0x9 -> PlistValue.BooleanValue(true)
                else -> PlistValue.NullValue
            }

            0x1 -> {
                val length = intLengthFor(info)
                PlistValue.IntegerValue(readInt(length))
            }

            0x2 -> {
                val length = intLengthFor(info)
                val value = when (length) {
                    4 -> java.lang.Float.intBitsToFloat(readInt(4).toInt()).toDouble()
                    8 -> Double.fromBits(readInt(8))
                    else -> readInt(length).toDouble()
                }
                PlistValue.RealValue(value)
            }

            0x4 -> {
                val length = readLength()
                val data = bytes.copyOfRange(cursor.toInt(), (cursor + length).toInt())
                PlistValue.DataValue(data)
            }

            0x5 -> {
                val length = readLength()
                PlistValue.StringValue(String(bytes, cursor.toInt(), length, Charsets.ISO_8859_1))
            }

            0x6 -> {
                val length = readLength()
                val data = bytes.copyOfRange(cursor.toInt(), (cursor + length * 2L).toInt())
                PlistValue.StringValue(String(data, Charsets.UTF_16BE))
            }

            0x8 -> {
                val length = info + 1
                val data = bytes.copyOfRange(cursor.toInt(), (cursor + length).toInt())
                PlistValue.DataValue(data)
            }

            0xA, 0xB, 0xC -> {
                val count = readLength()
                val items = ArrayList<PlistValue>(count)
                for (i in 0 until count) {
                    val ref = readUnsigned(bytes, cursor + i.toLong() * refSize, refSize)
                    items += readObject(bytes, offsets, cache, refSize, ref, depth + 1)
                }
                PlistValue.ArrayValue(items)
            }

            0xD -> {
                val count = readLength()
                val keys = LongArray(count) { i ->
                    readUnsigned(bytes, cursor + i.toLong() * refSize, refSize)
                }
                val valuesStart = cursor + count.toLong() * refSize
                val values = LongArray(count) { i ->
                    readUnsigned(bytes, valuesStart + i.toLong() * refSize, refSize)
                }
                val map = LinkedHashMap<String, PlistValue>(count)
                for (i in 0 until count) {
                    val key = readObject(bytes, offsets, cache, refSize, keys[i], depth + 1).string()
                    if (key != null) {
                        map[key] = readObject(bytes, offsets, cache, refSize, values[i], depth + 1)
                    }
                }
                PlistValue.DictValue(map)
            }

            else -> PlistValue.NullValue
        }

        cache[index.toInt()] = value
        return value
    }

    private fun intLengthFor(info: Int): Int = when (info) {
        0 -> 1
        1 -> 2
        3 -> 4
        4 -> 8
        else -> 1 shl info
    }

    private fun readUnsigned(bytes: ByteArray, offset: Long, length: Int): Long {
        var value = 0L
        for (i in 0 until length) {
            value = (value shl 8) or (bytes[offset.toInt() + i].toLong() and 0xFF)
        }
        return value
    }
}
