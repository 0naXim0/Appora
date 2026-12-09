package com.appora.app.domain

/**
 * Platform ids used across the app, and how Appora finds out which of them
 * an app supports.
 *
 * Two Apple sources are combined, because neither is complete:
 *
 * - The purchase history the engine reads carries a platform flag per app. It
 *   names iPhone, iPad, Mac and Vision, but never Apple TV or Apple Watch.
 * - The public App Store catalog lists the device models an iOS app runs on.
 *   It proves iPhone, iPad, Apple Watch and Apple TV, but it never names a
 *   Mac, because a Mac app is a separate product in the catalog.
 *
 * When neither source knows, the app has no platforms and the interface says
 * so instead of guessing. Only ids from [ORDER] are ever stored, in that
 * order, so lists compare and display consistently.
 */
object Platforms {
    const val IPHONE = "iphone"
    const val IPAD = "ipad"
    const val MAC = "macos"
    const val APPLE_TV = "appletv"
    const val APPLE_WATCH = "watchos"
    const val VISION = "visionos"

    /** Every known platform id, in the order the interface lists them. */
    val ORDER: List<String> = listOf(IPHONE, IPAD, MAC, APPLE_TV, APPLE_WATCH, VISION)

    /** Platforms the engine can download a package for. */
    val DOWNLOADABLE: List<String> = listOf(IPHONE, IPAD, MAC)

    /** Engine platform names reduced to known ids; anything else is dropped. */
    fun normalize(names: List<String>): List<String> =
        ORDER.filter { id -> names.any { it.equals(id, ignoreCase = true) } }

    /**
     * Platforms proven by the device models of a public catalog entry
     * (`supportedDevices`). An iPod touch model proves the iPhone platform.
     * Returns an empty list when the catalog listed no devices.
     */
    fun fromSupportedDevices(devices: List<String>): List<String> {
        if (devices.isEmpty()) return emptyList()
        fun has(prefix: String) = devices.any { it.startsWith(prefix, ignoreCase = true) }
        return buildList {
            if (has("iPhone") || has("iPod")) add(IPHONE)
            if (has("iPad")) add(IPAD)
            if (has("AppleTV") || has("Apple TV")) add(APPLE_TV)
            if (has("Watch")) add(APPLE_WATCH)
        }
    }

    /** Union of platform lists, in display order. */
    fun merge(vararg lists: List<String>): List<String> =
        ORDER.filter { id -> lists.any { id in it } }

    /**
     * Platforms of an app in the purchase history: what Apple reports for the
     * purchase, completed by what the public catalog proves. Both lists may
     * be empty; the result then is empty too.
     */
    fun ofPurchase(enginePlatforms: List<String>, catalogPlatforms: List<String>): List<String> =
        merge(normalize(enginePlatforms), catalogPlatforms)

    /** Platform to request a package for: the first downloadable one, iPhone by default. */
    fun forDownload(platforms: List<String>): String =
        platforms.firstOrNull { it in DOWNLOADABLE } ?: IPHONE
}
