package com.appora.app.data.plist

import com.appora.app.data.ipa.FileRandomAccessReader
import com.appora.app.data.ipa.RandomAccessReader
import com.appora.app.data.ipa.RandomAccessZip
import com.appora.app.domain.Platforms
import java.io.File
import java.security.MessageDigest

/** Metadata read directly from an IPA archive. Filenames are never trusted. */
data class IpaMetadata(
    val bundleId: String,
    val displayName: String,
    val name: String,
    val version: String,
    val build: String,
    val minOs: String,
    val platform: String,
    val supportedPlatforms: List<String>,
    val architectures: List<String>,
    val deviceFamilies: List<String>,
    val executable: String,
    val sdk: String,
    val entitlements: Map<String, PlistValue>,
    val provisioning: ProvisioningInfo?,
    val sizeBytes: Long,
    val sha256: String,
    /**
     * Archive entry holding the sharpest app icon found in the bundle (see
     * [IpaIconSelector]), or null when the bundle has no icon file.
     */
    val iconEntry: String? = null,
    /**
     * FairPlay DRM state from the executable's LC_ENCRYPTION_INFO command:
     * true = encrypted App Store package, false = decrypted/dumped build,
     * null = no encryption command found (non-App Store distribution or the
     * executable could not be parsed).
     */
    val encrypted: Boolean? = null,
    /** Raw cryptid value (1 is the App Store DRM marker). */
    val cryptId: Int = 0,
    /** True when the bundle carries the SC_Info FairPlay license folder. */
    val hasFairPlayLicense: Boolean = false
)

data class ProvisioningInfo(
    val name: String,
    val teamName: String,
    val teamIdentifier: String?,
    val applicationIdentifier: String?,
    val getTaskAllow: Boolean?,
    val betaReportsActive: Boolean?,
    val expirationDate: String?,
    val provisionedDevices: Int,
    val entitlements: Map<String, PlistValue>
)

data class CompatibilityReport(
    val minOs: String?,
    val targetIos: String,
    val architectures: List<String>,
    val hasProvisioning: Boolean,
    val minOsCompatible: Boolean,
    val architectureCompatible: Boolean,
    val signingPresent: Boolean,
    val installable: Boolean,
    val reasons: List<String>
)

/**
 * Inspects IPA packages without executing any code from them. It reads the main
 * Info.plist, the Mach-O executable headers, and the embedded provisioning profile.
 */
class IpaInspector {

    /** Inspects an IPA stored as a plain file. */
    fun inspect(file: File): IpaMetadata = inspect(FileRandomAccessReader(file))

    /**
     * Inspects the package behind [reader] and closes it afterwards. IPAs are
     * read through a [RandomAccessReader] so a package behind a content URI
     * (user-chosen download folder) is inspected exactly like a local file.
     *
     * [IpaMetadata.sha256] holds a fast content sample (see [sampleDigest]),
     * not the full-file hash: the Library scans packages constantly, and
     * hashing gigabytes on every scan is what made it feel slow. The full
     * SHA-256 is available on demand through [fullSha256].
     */
    fun inspect(reader: RandomAccessReader): IpaMetadata {
        val sizeBytes = reader.length
        require(sizeBytes > 0) { "File is empty" }
        // The sample is computed before the archive takes ownership of the
        // reader (the archive closes the reader when it is done).
        val sha256 = sampleDigest(reader)

        var infoPlist: Map<String, PlistValue> = emptyMap()
        var executableName = ""
        var appDir = ""
        var architectures = emptyList<String>()
        var encryption = EncryptionReport.UNKNOWN
        var hasFairPlayLicense = false
        var provisioning: ProvisioningInfo? = null
        var macBundle = false

        RandomAccessZip.open(reader).use { zip ->
            val infoEntry = zip.entries.firstOrNull { entry ->
                // The spelling of the bundle layout is compared without case:
                // packages repacked by third-party tools sometimes carry
                // "payload" or "info.plist", and they are just as valid.
                val parts = entry.name.split('/')
                parts.size == 3 && parts[0].equals("Payload", ignoreCase = true) &&
                    parts[1].endsWith(".app", ignoreCase = true) &&
                    parts[2].equals("Info.plist", ignoreCase = true)
            } ?: zip.entries.firstOrNull { entry ->
                // A Mac app package is a zip of the .app bundle, not an IPA.
                val parts = entry.name.split('/')
                parts.size >= 3 && parts[parts.size - 3].endsWith(".app", ignoreCase = true) &&
                    parts[parts.size - 2].equals("Contents", ignoreCase = true) &&
                    parts.last().equals("Info.plist", ignoreCase = true)
            }?.also { macBundle = true }
                ?: throw IllegalArgumentException("Info.plist not found in IPA")

            // "Payload/App.app/Info.plist" -> "Payload/App.app";
            // "App.app/Contents/Info.plist" -> "App.app".
            appDir = infoEntry.name.substringBeforeLast('/', missingDelimiterValue = infoEntry.name)
                .removeSuffix("/Contents")
            val contentsDir = if (macBundle) "$appDir/Contents" else appDir
            infoPlist = parsePlist(zip.read(infoEntry))
            executableName = infoPlist.string("CFBundleExecutable").orEmpty()

            if (executableName.isNotBlank()) {
                val entry = findExecutable(zip, appDir, contentsDir, executableName)
                if (entry != null) {
                    // Executables reach hundreds of MB; read in full only
                    // what the parsers need: the architecture table lives in
                    // the fat header, the encryption command within the first
                    // load commands. 2 MB covers both with margin.
                    val bytes = runCatching { zip.readPrefix(entry, 2 * 1024 * 1024) }.getOrDefault(ByteArray(0))
                    architectures = MachO.architectures(bytes)
                    encryption = MachO.encryption(bytes)
                }
                // The FairPlay license folder (SC_Info/*.sinf) only exists in
                // App Store packages; it corroborates the executable's cryptid.
                hasFairPlayLicense = zip.entries.any {
                    it.name.startsWith("$appDir/") && it.name.contains("/SC_Info/") && it.name.endsWith(".sinf")
                }
            }
            provisioning = readProvisioning(zip, contentsDir)
        }

        val supportedPlatforms = infoPlist.strings("CFBundleSupportedPlatforms")
        val dtPlatform = infoPlist.string("DTPlatformName").orEmpty()
        val platform = if (macBundle) {
            com.appora.app.domain.Platforms.MAC
        } else {
            normalizePlatform(dtPlatform, supportedPlatforms)
        }
        val families = infoPlist["UIDeviceFamily"]?.array()?.mapNotNull { it.long() }
            ?: emptyList()

        return IpaMetadata(
            bundleId = infoPlist.string("CFBundleIdentifier").orEmpty(),
            displayName = infoPlist.string("CFBundleDisplayName")
                ?: infoPlist.string("CFBundleName").orEmpty(),
            name = infoPlist.string("CFBundleName").orEmpty(),
            version = infoPlist.string("CFBundleShortVersionString").orEmpty(),
            build = infoPlist.string("CFBundleVersion").orEmpty(),
            // A Mac bundle states its minimum macOS version, which is not an
            // iOS requirement; it is kept out of the iOS compatibility check.
            minOs = if (macBundle) "" else infoPlist.string("MinimumOSVersion").orEmpty(),
            platform = platform,
            supportedPlatforms = supportedPlatforms,
            architectures = architectures,
            deviceFamilies = families.mapNotNull(::deviceFamilyName),
            executable = executableName,
            sdk = infoPlist.string("DTSDKName").orEmpty(),
            entitlements = provisioning?.entitlements ?: emptyMap(),
            provisioning = provisioning,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            encrypted = encryption.encrypted,
            cryptId = encryption.cryptId,
            hasFairPlayLicense = hasFairPlayLicense,
            iconEntry = null
        )
    }

    /** A static compatibility assessment. It never claims Apple will accept the install. */
    fun evaluate(metadata: IpaMetadata, targetIos: String): CompatibilityReport {
        val reasons = mutableListOf<String>()
        if (metadata.platform == com.appora.app.domain.Platforms.MAC) {
            // A Mac package is complete and valid, but it never installs on
            // iPhone or iPad; saying so beats a misleading iOS verdict.
            reasons.add("macOS app package: it runs on a Mac, not on iPhone or iPad")
            if (metadata.architectures.isNotEmpty()) {
                reasons.add("Architectures: ${metadata.architectures.joinToString(", ")}")
            }
            return CompatibilityReport(
                minOs = null,
                targetIos = targetIos,
                architectures = metadata.architectures,
                hasProvisioning = metadata.provisioning != null,
                minOsCompatible = false,
                architectureCompatible = false,
                signingPresent = metadata.provisioning != null,
                installable = false,
                reasons = reasons
            )
        }
        val minOsOk = if (metadata.minOs.isBlank() || targetIos.isBlank()) {
            true
        } else {
            compareVersions(targetIos, metadata.minOs) >= 0
        }
        if (!minOsOk) {
            reasons.add("Requires iOS ${metadata.minOs}, target runs iOS $targetIos")
        } else if (metadata.minOs.isNotBlank()) {
            reasons.add("Minimum iOS ${metadata.minOs} satisfied")
        }

        val archOk = metadata.architectures.any { it == "arm64" || it == "arm64_32" || it == "x86_64" }
        if (archOk) {
            reasons.add("Contains a 64-bit slice (${metadata.architectures.joinToString(", ")})")
        } else if (metadata.architectures.isNotEmpty()) {
            reasons.add("Legacy architecture only (${metadata.architectures.joinToString(", ")})")
        } else {
            reasons.add("Architecture information unavailable")
        }

        val hasProvisioning = metadata.provisioning != null
        if (hasProvisioning) {
            reasons.add("Embedded provisioning profile detected")
        } else {
            reasons.add("No embedded provisioning profile; re-signing may be required")
        }

        val installable = minOsOk && archOk && hasProvisioning
        return CompatibilityReport(
            minOs = metadata.minOs.ifBlank { null },
            targetIos = targetIos,
            architectures = metadata.architectures,
            hasProvisioning = hasProvisioning,
            minOsCompatible = minOsOk,
            architectureCompatible = archOk,
            signingPresent = hasProvisioning,
            installable = installable,
            reasons = reasons
        )
    }

    private fun readProvisioning(zip: RandomAccessZip, contentsDir: String): ProvisioningInfo? {
        return try {
            // iOS bundles keep the profile as embedded.mobileprovision, Mac
            // bundles as embedded.provisionprofile inside Contents.
            val entry = zip.entry("$contentsDir/embedded.mobileprovision")
                ?: zip.entry("$contentsDir/embedded.provisionprofile")
                ?: return null
            val bytes = zip.read(entry)
            val plist = extractSignedPlist(bytes) ?: return null
            val entitlements = plist["Entitlements"]?.dict() ?: emptyMap()
            val devices = plist["ProvisionedDevices"]?.array()?.size ?: 0
            ProvisioningInfo(
                name = plist.string("Name").orEmpty(),
                teamName = plist.string("TeamName").orEmpty(),
                teamIdentifier = plist.strings("TeamIdentifier").firstOrNull(),
                applicationIdentifier = entitlements.string("application-identifier"),
                getTaskAllow = entitlements.bool("get-task-allow"),
                betaReportsActive = entitlements.bool("beta-reports-active"),
                expirationDate = plist.string("ExpirationDate"),
                provisionedDevices = devices,
                entitlements = entitlements
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun extractSignedPlist(bytes: ByteArray): Map<String, PlistValue>? {
        val xmlStart = indexOf(bytes, "<?xml".toByteArray(Charsets.US_ASCII))
        if (xmlStart >= 0) {
            val end = indexOf(bytes, "</plist>".toByteArray(Charsets.US_ASCII), xmlStart)
            val slice = if (end > xmlStart) bytes.copyOfRange(xmlStart, end + 8) else bytes.copyOfRange(xmlStart, bytes.size)
            return runCatching { XmlPlistReader.parse(slice) }.getOrNull()
        }
        val binaryStart = indexOf(bytes, "bplist00".toByteArray(Charsets.US_ASCII))
        if (binaryStart >= 0) {
            return runCatching { BinaryPlistReader.parse(bytes.copyOfRange(binaryStart, bytes.size)) }.getOrNull()
        }
        return null
    }

    private fun indexOf(bytes: ByteArray, needle: ByteArray, from: Int = 0): Int {
        outer@ for (i in from..bytes.size - needle.size) {
            for (j in needle.indices) {
                if (bytes[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    /**
     * The executable entry of the bundle. The Info.plist spelling and the
     * archive entry usually match exactly; when they do not (a case
     * difference in a repacked bundle), the file name is matched without
     * case, which covers every layout Apple and the common repack tools
     * produce.
     */
    private fun findExecutable(
        zip: RandomAccessZip,
        appDir: String,
        contentsDir: String,
        executableName: String
    ): RandomAccessZip.Entry? {
        zip.entry("$appDir/$executableName")?.let { return it }
        zip.entry("$contentsDir/MacOS/$executableName")?.let { return it }
        return zip.entries.firstOrNull {
            it.name.startsWith("$appDir/") && !it.isDirectory &&
                it.name.substringAfterLast('/').equals(executableName, ignoreCase = true)
        }
    }

    /**
     * A fast content identity: the package length plus its first and last
     * 256 KB. Two packages with the same sample are the same content for
     * every practical purpose, and reading half a megabyte instead of
     * gigabytes is what keeps the Library instant when it scans. The prefix
     * "ApporaSample" keeps the value from being mistaken for a full
     * SHA-256.
     */
    fun sampleDigest(reader: RandomAccessReader): String {
        val digest = MessageDigest.getInstance("SHA-256")
        // Not a string template: "$reader.length" would render the reader's
        // toString, and the digest would differ per reader instance.
        digest.update(("ApporaSample|" + reader.length + "|").toByteArray(Charsets.US_ASCII))
        var position = 0L
        while (position < reader.length && position < SAMPLE_BYTES) {
            val chunk = reader.readAt(position, (SAMPLE_BYTES - position).toInt())
            if (chunk.isEmpty()) break
            digest.update(chunk, 0, chunk.size)
            position += chunk.size
        }
        if (reader.length > SAMPLE_BYTES * 2) {
            val tailLength = minOf(SAMPLE_BYTES.toLong(), reader.length - SAMPLE_BYTES).toInt()
            var tailPosition = reader.length - tailLength
            while (tailPosition < reader.length) {
                val chunk = reader.readAt(tailPosition, (reader.length - tailPosition).toInt().coerceAtMost(SAMPLE_BYTES))
                if (chunk.isEmpty()) break
                digest.update(chunk, 0, chunk.size)
                tailPosition += chunk.size
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The full-file SHA-256, computed on demand only (the Inspector shows it when asked). */
    fun fullSha256(reader: RandomAccessReader): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = 256 * 1024
        var position = 0L
        while (position < reader.length) {
            val chunk = reader.readAt(position, buffer)
            if (chunk.isEmpty()) break
            digest.update(chunk, 0, chunk.size)
            position += chunk.size
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun parsePlist(bytes: ByteArray): Map<String, PlistValue> {
        val isBinary = bytes.size >= 8 && String(bytes, 0, 8, Charsets.US_ASCII) == "bplist00"
        return if (isBinary) {
            BinaryPlistReader.parse(bytes)
        } else {
            XmlPlistReader.parse(bytes)
        }
    }

    private fun normalizePlatform(dtPlatform: String, supported: List<String>): String {
        if (dtPlatform.isNotBlank()) return dtPlatform
        return supported.firstOrNull() ?: "iphoneos"
    }

    private fun deviceFamilyName(id: Long): String? = when (id) {
        1L -> "iPhone"
        2L -> "iPad"
        3L -> "Apple TV"
        4L -> "Apple Watch"
        5L -> "Vision"
        6L -> "Vision"
        else -> null
    }

    companion object {
        /** Head and tail length of the content sample, in bytes. */
        private const val SAMPLE_BYTES = 256 * 1024

        fun compareVersions(left: String, right: String): Int {
            val a = left.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
            val b = right.split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
            val size = maxOf(a.size, b.size)
            for (i in 0 until size) {
                val diff = (a.getOrNull(i) ?: 0) - (b.getOrNull(i) ?: 0)
                if (diff != 0) return diff
            }
            return 0
        }
    }
}
