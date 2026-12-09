package com.appora.app.data.engine

/**
 * Transfer rate of one download, from the byte counts reported while it runs.
 *
 * The counts are kept as samples over a sliding window of a few seconds, so
 * the rate follows the current speed instead of an average over the whole
 * download (which a long pause or a resumed download would distort).
 */
class TransferRateEstimator(
    private val windowMs: Long = 8_000L,
    private val minSpanMs: Long = 2_000L
) {
    private class Sample(val bytes: Long, val atMs: Long)

    private val samples = ArrayDeque<Sample>()

    /**
     * Adds the byte count [bytes] seen at [nowMs] and returns the rate in
     * bytes per second: null until [minSpanMs] was observed, and null when
     * nothing arrived inside the window (a stalled download). A count that
     * went down means the download started over; the samples then start over
     * too.
     */
    fun update(bytes: Long, nowMs: Long): Double? {
        val last = samples.lastOrNull()
        if (last != null && bytes < last.bytes) samples.clear()
        // One sample per half second is enough and keeps a long download small.
        val current = samples.lastOrNull()
        val unchanged = current != null && current.bytes == bytes && nowMs - current.atMs < SAMPLE_SPACING_MS
        if (!unchanged) samples.addLast(Sample(bytes, nowMs))
        while (samples.size > 2 && nowMs - samples.first().atMs > windowMs) samples.removeFirst()
        return rate()
    }

    private fun rate(): Double? {
        val first = samples.firstOrNull() ?: return null
        val last = samples.lastOrNull() ?: return null
        val span = last.atMs - first.atMs
        if (span < minSpanMs) return null
        val received = last.bytes - first.bytes
        if (received <= 0L) return null
        return received.toDouble() * 1000.0 / span.toDouble()
    }

    private companion object {
        const val SAMPLE_SPACING_MS = 500L
    }
}
