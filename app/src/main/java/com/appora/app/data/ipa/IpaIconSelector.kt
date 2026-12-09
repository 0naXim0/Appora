package com.appora.app.data.ipa

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import com.appora.app.data.plist.PlistValue
import com.appora.app.data.plist.string
import com.appora.app.data.plist.strings

/**
 * Finds the app icon file inside an IPA bundle.
 *
 * iOS apps do not have a single fixed icon file. The Info.plist names icon
 * bases (for example `AppIcon60x60`), and the bundle next to it holds one PNG
 * per size and device class: `AppIcon60x60@2x.png`, `AppIcon60x60@3x.png`,
 * `AppIcon76x76~ipad.png`. Older apps use a single `CFBundleIconFile` such as
 * `icon.png` or `Icon@2x.png`. Apps built with an asset catalog still ship
 * these PNG files beside the catalog, so they are a reliable source even when
 * the artwork itself lives in `Assets.car` (a compiled catalog Appora does
 * not parse).
 *
 * Among the candidates the one with the most pixels wins, read from the PNG
 * header itself rather than guessed from the file name.
 */
object IpaIconSelector {

    /**
     * Matches the point-size, scale and device-class suffixes Apple appends
     * to icon names: `AppIcon60x60@2x.png`, `AppIcon76x76~ipad.png`,
     * `AppIcon~ios-marketing.png`. The device class is matched as a general
     * token because Apple keeps adding classes (`~ipad`, `~iphone`,
     * `~ios-marketing`, …) and a fixed list would drop the sharpest icon of a
     * bundle that uses the newest one.
     */
    private val SUFFIX = Regex("""(-\d+)?(@\d+(?:\.\d+)?x|~[a-z0-9-]+)*""", RegexOption.IGNORE_CASE)
    private val SCALED_ICON = Regex("""^.+@\d+(?:\.\d+)?x.*\.png$""", RegexOption.IGNORE_CASE)
    private val LEGACY_ICON = Regex("""^icon.*\.png$""", RegexOption.IGNORE_CASE)
    private const val PNG_SIGNATURE = "89504E470D0A1A0A"

    /**
     * Returns the archive entry of the sharpest icon in the bundle, or null
     * when the bundle has no usable icon file (the caller then shows its
     * fallback).
     */
    fun select(zip: RandomAccessZip, infoPlist: Map<String, PlistValue>, appDir: String): RandomAccessZip.Entry? =
        rank(zip, infoPlist, appDir).firstOrNull()

    /**
     * Every usable icon file of the bundle, sharpest first. Icons inside
     * packages are sometimes stored in a format Android cannot decode
     * (Apple-crushed PNGs); the caller walks this list and keeps the first
     * entry that decodes.
     */
    fun rank(zip: RandomAccessZip, infoPlist: Map<String, PlistValue>, appDir: String): List<RandomAccessZip.Entry> {
        val files = zip.entriesUnder("$appDir/").filter { entry ->
            // Icons sit directly in the bundle root.
            entry.name.indexOf('/', appDir.length + 1) < 0 &&
                entry.name.endsWith(".png", ignoreCase = true)
        }
        if (files.isEmpty()) return emptyList()
        val bases = iconBases(infoPlist)
        var candidates = if (bases.isEmpty()) {
            files.filter { isConventionalIconName(it) }
        } else {
            files.filter { entry -> bases.any { base -> matchesBase(entry.name, base) } }
        }
        if (candidates.isEmpty() && bases.isNotEmpty()) {
            // The plist names an icon that is not in the bundle: fall back to
            // the conventional icon files instead of giving up.
            candidates = files.filter { isConventionalIconName(it) }
        }
        return candidates
            .associateWith { pixelArea(zip, it) }
            .toList()
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private fun isConventionalIconName(entry: RandomAccessZip.Entry): Boolean {
        val name = entry.name.substringAfterLast('/')
        return SCALED_ICON.matches(name) || LEGACY_ICON.matches(name)
    }

    /** Icon base names declared by the Info.plist, without scale suffixes. */
    private fun iconBases(infoPlist: Map<String, PlistValue>): List<String> {
        val bases = LinkedHashSet<String>()
        infoPlist.string("CFBundleIconFile")?.let { bases += iconBase(it) }
        infoPlist.strings("CFBundleIconFiles").forEach { bases += iconBase(it) }
        for (key in listOf("CFBundleIcons", "CFBundleIcons~iphone", "CFBundleIcons~ipad")) {
            val primary = infoPlist[key]?.dict()?.get("CFBundlePrimaryIcon")?.dict() ?: continue
            primary.strings("CFBundleIconFiles").forEach { bases += iconBase(it) }
            primary.string("CFBundleIconFile")?.let { bases += iconBase(it) }
        }
        return bases.filter { it.isNotBlank() }
    }

    /** Drops the folder and the optional `.png` extension from an icon name. */
    private fun iconBase(name: String): String {
        val fileName = name.substringAfterLast('/')
        return if (fileName.endsWith(".png", ignoreCase = true)) fileName.dropLast(4) else fileName
    }

    private fun matchesBase(entryName: String, base: String): Boolean {
        val fileName = entryName.substringAfterLast('/')
        if (!fileName.startsWith(base, ignoreCase = true)) return false
        val rest = if (fileName.endsWith(".png", ignoreCase = true)) {
            fileName.dropLast(4)
        } else {
            fileName
        }
        return SUFFIX.matches(rest.substring(base.length))
    }

    /**
     * Width x height from the PNG header, or -1 when it is not a readable
     * PNG. Apple-crushed images store their header words byte-swapped; the
     * width and height are un-swapped before they are read.
     */
    fun pixelArea(zip: RandomAccessZip, entry: RandomAccessZip.Entry): Long {
        val header = runCatching { zip.readPrefix(entry, 33) }.getOrNull() ?: return -1L
        if (header.size < 24) return -1L
        val crushed = CrushedPng.isCrushed(header)
        if (!crushed) {
            val signature = header.take(8).joinToString("") { "%02X".format(it) }
            if (signature != PNG_SIGNATURE) return -1L
        }
        // The IHDR data starts at byte 16: width and height as big-endian
        // words, byte-swapped in a crushed image.
        val width = if (crushed) {
            swappedWord(header, 19)
        } else {
            header.readUnsignedInt(16)
        }
        val height = if (crushed) {
            swappedWord(header, 23)
        } else {
            header.readUnsignedInt(20)
        }
        if (width <= 0 || height <= 0 || width > 100_000 || height > 100_000) return -1L
        return width * height
    }

    /** Big-endian word ending at [lastByte], read back-to-front as a swapped word. */
    private fun swappedWord(bytes: ByteArray, lastByte: Int): Long =
        (bytes[lastByte - 3].toLong() and 0xFF shl 24) or
            (bytes[lastByte - 2].toLong() and 0xFF shl 16) or
            (bytes[lastByte - 1].toLong() and 0xFF shl 8) or
            (bytes[lastByte].toLong() and 0xFF)

    private fun ByteArray.readUnsignedInt(offset: Int): Long =
        (this[offset].toLong() and 0xFF shl 24) or (this[offset + 1].toLong() and 0xFF shl 16) or
            (this[offset + 2].toLong() and 0xFF shl 8) or (this[offset + 3].toLong() and 0xFF)
}
