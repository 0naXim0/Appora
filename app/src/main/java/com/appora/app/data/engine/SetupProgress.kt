package com.appora.app.data.engine

/**
 * The steps the engine goes through while signing in. The first sign-in on a
 * device downloads Apple's App Store components first; later sign-ins only
 * run the Apple sign-in itself.
 */
enum class SetupStage {
    /** The engine has started and Apple has not answered yet. */
    CONTACTING_APPLE,

    /** The Apple components are already on the device; only the sign-in remains. */
    COMPONENTS_READY,

    /**
     * One-time fetch of Apple's App Store components. The engine streams the
     * parts it needs and does not announce how large that is, so the total
     * is unknown on the first device it runs on.
     */
    FETCHING_COMPONENTS,

    /** One-time fetch of the FairPlay runtime. The engine announces its size. */
    FETCHING_RUNTIME,

    /** Everything is in place and the Apple sign-in request itself is running. */
    SIGNING_IN
}

/**
 * Progress of the engine's sign-in at one moment.
 *
 * [transferredBytes] is what the current download stage has transferred so
 * far. [totalBytes] is the announced size of that stage, or 0 when the engine
 * did not announce one — a percentage must then not be shown.
 */
data class SetupProgress(
    val stage: SetupStage,
    val transferredBytes: Long = 0L,
    val totalBytes: Long = 0L
) {
    /** True while the engine is downloading one of its one-time components. */
    val isDownloading: Boolean
        get() = stage == SetupStage.FETCHING_COMPONENTS || stage == SetupStage.FETCHING_RUNTIME

    /** 0..1 when the size of the current stage is known, else null. */
    val fraction: Float?
        get() = if (isDownloading && totalBytes > 0L) {
            (transferredBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
        } else {
            null
        }
}
