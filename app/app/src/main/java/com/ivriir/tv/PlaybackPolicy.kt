package com.ivriir.tv

/**
 * Pure playback policy decisions, lifted out of the composables so they can be unit-tested.
 *
 * These rules used to be inline and therefore only ever verified by watching a TV. Each one has a
 * measured failure behind it; see the comments on the constants.
 */
object PlaybackPolicy {
    /**
     * A stalled player's rescue target: prefer a DIFFERENT native backend over re-minting the one
     * that just stalled.
     *
     * Measured 2026-12-09 18:52: vidfast 4K stalled on a 38.9 s segment (0.42 Mbps); the watchdog
     * re-minted vidfast, timed out after 30 s, and left the viewer on 720p while cinesrc sat healthy
     * in the candidate list. IP-bound backends (vidfast/vixsrc) are minted per device, so a stall on
     * one is no evidence the other works - but re-asking the SAME one is the worst option.
     *
     * @return index of the alternate candidate, or null when there is none.
     */
    fun watchdogAlternate(
        backends: List<String>,
        current: Int,
        exclude: Set<String> = emptySet(),
    ): Int? = backends.indices.firstOrNull { i ->
        i != current &&
            backends[i] !in exclude &&
            backends[i] !in setOf("vidfast-direct", "vixsrc-direct")
    }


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
     * Minimum video size to pin for [savedHeight], as (width, height), or (0, 0) for no floor.
     *
     * A min floor is what stops ABR walking a pinned rendition back down. But it must apply to
     * 1080p-class only: on a 4K ask the source serves 1080 first while it climbs, and a 3840 floor
     * excludes that, so the frame never leaves 1080 (measured on the TV: a 2160p switch stayed at
     * 1920x1080 with a full floor, while 1080p held correctly with one).
     */
    fun pinFloor(savedHeight: Int?): Pair<Int, Int> {
        val h = savedHeight ?: return 0 to 0
        if (h <= 0) return 0 to 0
        // 1080-class floor for 2160 too. `(0,0)` for 4K used to be the rule (a 3840-wide
        // floor excluded the 1080 the source serves while climbing), but a floor of
        // (1440,720) keeps 2160 AND 1080 selectable while excluding 720 - which matters on
        // a cold open: the default WiFi estimate is 3.2 Mbps, x0.7 = 2.24, below a 2.6 Mbps
        // 720 rung, so without this floor a 4K contract opens at 720p.
        // Width floor is the 4:3 width of the class (1440 for 1080p) so a 1440x1080 or a wide
        // 1920x800 encode qualifies; the height floor 720 excludes a 1280x720 track. The old
        // (1920,1080) floor excluded every wide/4:3 1080 variant and left the player on 720
        // (measured on the TV: 1728x720 after a 1080 source switch).
        // 1080-class floor for every >=1080 tier, including 2160: it admits both 3840x2160 and
        // 1920x1080 (the rung a cold open lands on) and excludes 1280x720. Using h*4/3 here
        // gave 2160 a 2880-wide floor, which re-created the old bug where 1080 was excluded.
        if (h >= 1080) return 1440 to 720
        return (h * 4 / 3) to 720
    }

    /**
     * The `maxVideoSize` ceiling for a rung, with macroblock slack.
     *
     * A strict (1920, 1080) max rejects a 1920x1088 or 3840x2176 encode even though both are
     * the same class: H.264 dimensions are padded to 16-pixel macroblocks, and measured
     * ladders already contain 2592x1080 and 3840x1600. The slack keeps those selectable
     * while still excluding the next rung (a 1080 ceiling excludes 2160's 2176 height).
     */
    fun ceilingFor(height: Int): Pair<Int, Int> = when {
        height >= 2160 -> 4096 to 2176
        height >= 1440 -> 2880 to 1448
        height >= 1080 -> 2048 to 1088
        height >= 720 -> 1376 to 768
        else -> height * 16 / 9 to height + 16
    }

    /**
     * The standard rung a decoded frame belongs to. Height is authoritative when it is close to a
     * standard rung; otherwise use the width, which is how a 2.00:1 720 encode (1280x640) and a
     * 2.39:1 1080 (1920x800) are classified. A 2592x1080 is 1080p, not 1440p.
     */
    fun standardRung(width: Int?, height: Int?): Int? {
        val w = width ?: 0
        val h = height ?: 0
        val byHeight = listOf(2160, 1440, 1080, 720, 480)
            .firstOrNull { h >= it * 9 / 10 && h <= it * 11 / 10 }
        if (byHeight != null) return byHeight
        return when {
            w >= 3400 -> 2160
            w >= 2300 -> 1440
            w >= 1700 -> 1080
            w >= 1100 -> 720
            w >= 700 -> 480
            else -> null
        }
    }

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
