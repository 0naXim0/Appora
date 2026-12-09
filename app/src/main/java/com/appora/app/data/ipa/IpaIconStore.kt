package com.appora.app.data.ipa

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.appora.app.data.debug.ApporaLog
import com.appora.app.data.plist.BinaryPlistReader
import com.appora.app.data.plist.PlistValue
import com.appora.app.data.plist.XmlPlistReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Extracts the real app icon out of an IPA and keeps it on disk.
 *
 * The archive of a package is opened at most once per package: the decoded
 * icon is stored as a small PNG under the cache folder and served from there
 * afterwards. Packages without a usable icon get an empty marker file, so a
 * missing icon is also looked up only once and never retried on every scroll
 * ([resetFailures] gives every package another chance after an app update).
 *
 * Icons downloaded from the App Store are Apple-crushed PNGs (see
 * [CrushedPng]); they are repaired and decoded like ordinary images, and the
 * bundle's icon files are tried sharpest-first until one of them decodes.
 *
 * The cache lives in the OS-managed cache directory on purpose: Android may
 * clear it when space is low, and every icon is rebuilt from its IPA on the
 * next request.
 */
class IpaIconStore(private val context: Context) {

    private val directory: File get() = File(context.cacheDir, "ipa-icons")

    /**
     * Returns the cached icon of the IPA at [location] (a file path or a
     * `content://` URI), extracting it first when needed, or null when the
     * package has no usable icon. Blocking; call from a background thread.
     */
    fun iconFor(location: String): File? {
        return try {
            val key = cacheKey(location)
            val cached = File(directory, "$key.png")
            if (cached.isFile && cached.length() > 0L) return cached
            if (File(directory, "$key.none").isFile) return null

            // A package the provider only streams cannot be looked into here
            // at all — that says nothing about its icon, so it must not leave
            // a "no icon" marker behind: the marker is only written after a
            // real look into the archive found nothing usable.
            val reader = IpaStorage.openSeekable(context, location) ?: return null
            val png = extract(reader) ?: run {
                writeMarker("$key.none")
                return null
            }
            directory.mkdirs()
            // Write beside the target and rename, so a process death in the
            // middle of writing can never leave a half icon behind.
            val temporary = File(directory, "$key.png.tmp")
            try {
                FileOutputStream(temporary).use { it.write(png) }
                if (!temporary.renameTo(cached)) {
                    temporary.copyTo(cached, overwrite = true)
                    temporary.delete()
                }
            } finally {
                temporary.delete()
            }
            cached
        } catch (error: Exception) {
            ApporaLog.d("IPA", "icon extraction failed for $location: ${error.message}")
            null
        }
    }

    /**
     * Removes the "no icon" markers, so every package whose icon could not be
     * read earlier gets another chance after the extractor improved or a
     * transient provider error cleared. Called once per app start; a package
     * without an icon is then looked up again once per process, never on
     * every scroll.
     */
    fun resetFailures() {
        runCatching {
            directory.listFiles { file -> file.name.endsWith(".none") }
                ?.forEach { it.delete() }
        }
    }

    /** Removes every cached icon, for example when the user clears app data. */
    fun clear() {
        directory.deleteRecursively()
    }

    /**
     * Reads the icon entries of the package and returns the first one that
     * decodes, or null. The caller has already opened a seekable reader; the
     * archive takes ownership of it and closes it.
     */
    private fun extract(reader: RandomAccessReader): ByteArray? {
        RandomAccessZip.open(reader).use { zip ->
            val infoEntry = zip.entries.firstOrNull { entry ->
                // Without case: a bundle repacked with lowercase names is
                // just as valid, and its icon must not be lost over spelling.
                val parts = entry.name.split('/')
                parts.size == 3 && parts[0].equals("Payload", ignoreCase = true) &&
                    parts[1].endsWith(".app", ignoreCase = true) &&
                    parts[2].equals("Info.plist", ignoreCase = true)
            } ?: return null
            val appDir = infoEntry.name.substringBeforeLast('/', missingDelimiterValue = infoEntry.name)
            val infoPlist = parsePlist(zip.read(infoEntry))
            // A bundle can hold its icons in several encodings, some of
            // them not decodable; walk them sharpest-first.
            for (icon in IpaIconSelector.rank(zip, infoPlist, appDir)) {
                if (icon.size > MAX_SOURCE_BYTES) continue
                val bytes = runCatching { zip.read(icon) }.getOrNull() ?: continue
                encode(bytes)?.let { return it }
            }
            return null
        }
    }

    private fun parsePlist(bytes: ByteArray): Map<String, PlistValue> {
        val isBinary = bytes.size >= 8 && String(bytes, 0, 8, Charsets.US_ASCII) == "bplist00"
        return if (isBinary) BinaryPlistReader.parse(bytes) else XmlPlistReader.parse(bytes)
    }

    /**
     * Decodes an icon file and re-encodes it as a PNG of at most [MAX_EDGE]
     * pixels per side, which is plenty for every icon size the UI draws and
     * keeps memory low in long lists. Apple-crushed images are repaired
     * first and their pixels are channel-swapped and un-premultiplied.
     */
    private fun encode(bytes: ByteArray): ByteArray? {
        val crushed = CrushedPng.isCrushed(bytes)
        val source = if (crushed) CrushedPng.rebuild(bytes) ?: return null else bytes

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(source, 0, source.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_EDGE && bounds.outHeight / (sample * 2) >= MAX_EDGE) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            if (crushed) {
                // A crushed image is premultiplied already; multiplying the
                // channels by the alpha again would darken its edges twice.
                inPremultiplied = false
            }
        }
        val decoded = BitmapFactory.decodeByteArray(source, 0, source.size, options) ?: return null
        val scale = MAX_EDGE.toFloat() / maxOf(decoded.width, decoded.height)
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            ).also { if (it !== decoded) decoded.recycle() }
        } else {
            decoded
        }
        val bitmap = if (crushed) fixCrushedPixels(scaled) else scaled
        return try {
            ByteArrayOutputStream().use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) return null
                output.toByteArray()
            }
        } finally {
            bitmap.recycle()
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    /**
     * Apple-crushed images store their pixels premultiplied and with red and
     * blue exchanged. The channels are swapped back and the premultiplication
     * is undone, so the stored icon PNG is an ordinary image again.
     */
    private fun fixCrushedPixels(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val alpha = (pixel ushr 24) and 0xFF
            if (alpha == 0) {
                pixels[index] = 0
                continue
            }
            // The stored red slot holds blue and the stored blue slot red.
            val blue = (pixel ushr 16) and 0xFF
            val green = (pixel ushr 8) and 0xFF
            val red = pixel and 0xFF
            pixels[index] = if (alpha == 255) {
                (alpha shl 24) or (red shl 16) or (green shl 8) or blue
            } else {
                fun straight(channel: Int): Int =
                    ((channel * 255 + alpha / 2) / alpha).coerceIn(0, 255)
                (alpha shl 24) or (straight(red) shl 16) or (straight(green) shl 8) or straight(blue)
            }
        }
        val fixed = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        fixed.setPixels(pixels, 0, width, 0, 0, width, height)
        if (fixed !== source) source.recycle()
        return fixed
    }

    private fun writeMarker(name: String) {
        runCatching {
            directory.mkdirs()
            File(directory, name).writeBytes(ByteArray(0))
        }
    }

    /**
     * Stable identity of one package: its location and size. A re-import of a
     * changed package gets a new key, a renamed file keeps its icon because
     * the location is looked up again by the caller for the new path.
     */
    fun cacheKey(location: String): String {
        val size = IpaStorage.sizeOf(context, location)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$location|$size".toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Longest side of a stored icon, in pixels. */
        const val MAX_EDGE = 256
        private const val MAX_SOURCE_BYTES = 8 * 1024 * 1024
    }
}
