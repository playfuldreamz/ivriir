package com.ivriir.tv

/**
 * Pure playback policy decisions, lifted out of the composables so they can be unit-tested.
 *
 * These rules used to be inline and therefore only ever verified by watching a TV. Each one has a
 * measured failure behind it; see the comments on the constants.
 */
object PlaybackPolicy {

    /** Below this the current origin cannot carry a 1080p-class rendition at all. */
    const val COLD_1080_KBPS = 6_000

    /**
     * Is the link too slow for [height] on the source we are currently playing?
     *
     * Measured: a cinesrc origin at 1692 kbps let a pinned 1080p decode one frame and drain straight
     * back to 720p. Anything under ~6 Mbps is that same situation, so 1080p-class asks use 6 Mbps
     * rather than the generic `height * 6` (which is ~6.5 for 1080 - close, but it let 6.0-6.4 Mbps
     * through). 4K keeps the generic target, which is far higher.
     */
    fun tooColdFor(height: Int?, lastMbps: Double): Boolean {
        if (height == null || lastMbps <= 0.0) return false
        val targetKbps = height * 6
        val limit = if (height in 1080..1439) minOf(targetKbps, COLD_1080_KBPS) else targetKbps
        return lastMbps * 1000 < limit
    }

    /** Comfortably above the rendition: no warm needed. */
    fun fastEnoughFor(height: Int?, lastMbps: Double): Boolean {
        if (height == null || lastMbps <= 0.0) return false
        return lastMbps * 1000 > height * 6 * 2
    }

    /**
     * Which rescue the cold ladder should take for the saved quality.
     *
     * vixsrc tops out at 720p, so an explicit 1080p+ ask must go to vidfast instead or it gets
     * walked back down (measured on the TV: a requested 1080p ended at 854x462). Auto keeps the
     * quick vixsrc rescue, whose entire point is speed.
     */
    fun coldRescue(savedHeight: Int?): ColdRescue =
        if ((savedHeight ?: 0) >= 1080) ColdRescue.VIDFAST else ColdRescue.VIXSRC

    enum class ColdRescue { VIXSRC, VIDFAST }

    /**
     * Should the stall watchdog trigger at this sample?
     *
     * `stallSince` is the last time the position advanced (0 = not armed yet). `frozenMs` is how long
     * a frozen position is tolerated - 10 s for the Auto cold ladder, which was 15 s and sat too long
     * on a genuinely cold origin (measured `state=1 buf=0` well past it).
     */
    fun stalled(pos: Long, lastPos: Long, stallSince: Long, now: Long, frozenMs: Long = 10_000): Boolean =
        stallSince > 0 && pos <= lastPos && now - stallSince > frozenMs
}
