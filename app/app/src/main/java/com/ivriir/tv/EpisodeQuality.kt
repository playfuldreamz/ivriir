package com.ivriir.tv

/**
 * Quality state for one episode tile (or one movie) on Detail.
 *
 * `checking` drives the per-episode spinner. `topRung` is the highest normalized rung any
 * probed source can deliver for that exact episode (vidfast mint > cached engine ladder >
 * vixsrc master). It is intentionally source capability, not the device decode ceiling:
 * the tile shows what exists (720 / 1080 / 4K), while playback pins the best rung this
 * device can decode.
 */
data class EpisodeQuality(
    val checking: Boolean = true,
    val topRung: Int = 0,
    val source: String = "",
    val failed: Boolean = false,
    /**
     * Highest rung THIS device can decode. The tile shows source existence AND device
     * playability: a 4K source on a 1080p-capped emulator must not show a ✓4K check while the
     * player and quality picker correctly cap at 1080p.
     */
    val deviceCapRung: Int = 2160,
) {
    val has720: Boolean get() = has(720)
    val has1080: Boolean get() = has(1080)
    val has4k: Boolean get() = has(2160)

    fun has(rung: Int): Boolean =
        !checking && topRung >= rung && deviceCapRung >= rung

    companion object {
        fun checking(deviceCapRung: Int = 2160) =
            EpisodeQuality(checking = true, deviceCapRung = deviceCapRung)
        fun ready(topRung: Int, source: String = "", deviceCapRung: Int = 2160) =
            EpisodeQuality(
                checking = false,
                topRung = topRung,
                source = source,
                deviceCapRung = deviceCapRung,
            )
        fun failed(deviceCapRung: Int = 2160) =
            EpisodeQuality(checking = false, failed = true, deviceCapRung = deviceCapRung)
    }
}

fun episodeQualityKey(season: Int, episode: Int): String = "$season/$episode"

/**
 * Source ordering when a series episode starts from Detail. Vidfast is primary only when its
 * proved top rung is at least the engine ladder and the vixsrc master; a 640x360 single-rendition
 * capture must never outrank a proven 720p vixsrc stream (measured 2026-12-17, Lovecraft S1E1/E5).
 */
object EpisodeSourcePolicy {
    /**
     * Prefer the device-minted vidfast source only when it beats the cached engine source.
     * A tie (both 1080p) must stay on the engine-cached URL: it is already resolved and
     * server-portable, while a fresh vidfast mint's CDN host can 503 its segments (measured
     * 2026-12-17: Elementary S1E1 opened vidfast 1080p, sun2 returned 503 on media, and the
     * watchdog lost ~20 s switching to the cinesrc 1080p that was ready the whole time).
     * When no engine source exists (engineTop 0) a 720p vidfast still wins a 720p vix tie.
     */
    fun preferVidfast(hasMint: Boolean, mintTop: Int, engineTop: Int, vixTop: Int): Boolean =
        hasMint && mintTop > 0 && mintTop >= maxOf(engineTop, vixTop) && mintTop > engineTop
}

/**
 * Pure quality-menu model. The menu is built from renditions the current stream actually
 * contains plus proven vidfast upgrade routes for missing rungs. The saved preference /
 * current pin is never inserted as a fake rendition (that produced phantom 1080/4K rows
 * and hid the 1080 source-switch row on vixsrc-only episodes).
 */
data class QualityMenuSpec(
    /** null = Auto (adaptive / best available). */
    val rung: Int?,
    val variant: Boolean,
    val switchViaVidfast: Boolean,
    val kbps: Int = 0,
    val selected: Boolean = false,
)

/**
 * Decision for the Detail root's focus redirect. The viewport-sized focus root exists only as a
 * safe fallback while PLAY resolves; once PLAY is ready/armed or CHECK AGAIN can retry, focus that
 * lands on the root (e.g. LEFT from the rail) must be handed back to the primary action instead of
 * staying on an invisible leaf where UP/DOWN do nothing.
 */
object DetailFocusPolicy {
    fun shouldRedirectRootFocus(ready: Boolean, canRetry: Boolean): Boolean = ready || canRetry
}

/**
 * Predictive slow-segment failover condition. A segment fetch that has been in flight for
 * [activeLoadMinMs] while the buffer ahead is down to [maxBufferAheadMs] is about to rebuffer;
 * switch while the picture is still moving. Paused playback and healthy deep buffers are exempt.
 */
object SlowLoadPolicy {
    fun shouldPreempt(
        wanted: Boolean,
        sawPlayback: Boolean,
        loadAgeMs: Long,
        bufferAheadMs: Long,
        activeLoadMinMs: Long = 8_000L,
        maxBufferAheadMs: Long = 12_000L,
    ): Boolean = wanted && sawPlayback && loadAgeMs >= activeLoadMinMs &&
        bufferAheadMs in 0..maxBufferAheadMs
}

/**
 * Cooperative cancellation gate for bounded pre-cache reads: abort when the coroutine is no
 * longer active (user backed out / pressed Next / source changed) or the 8 s deadline passed.
 */
object PrefetchCancelPolicy {
    fun shouldStop(coroutineActive: Boolean, nowElapsedMs: Long, deadlineElapsedMs: Long): Boolean =
        !coroutineActive || nowElapsedMs > deadlineElapsedMs
}

/** Debug OSD text formatting, kept pure so LINK / CEIL / PIN / ACTIVE / BUF cannot regress silently. */
object DebugOsdPolicy {
    fun heightLabel(h: Int): String = when (h) {
        2160 -> "2160p (4K)"
        1440 -> "1440p"
        1080 -> "1080p"
        720 -> "720p"
        480 -> "480p"
        360 -> "360p"
        else -> "${h}p"
    }

    data class OsdTexts(val linkLine: String, val activeLine: String)

    fun texts(
        initialLinkMbps: Double,
        ceilingRung: Int,
        pinRung: Int?,
        pinTooSlow: Boolean,
        activeHeight: Int?,
        backend: String,
        aheadSec: Long,
    ): OsdTexts {
        val linkTxt = if (initialLinkMbps > 0.0) "%.1f".format(initialLinkMbps) else "?"
        val pinTxt = when {
            pinRung == null -> "AUTO"
            pinTooSlow -> "PIN ${heightLabel(pinRung)} > LINK"
            else -> "PIN ${heightLabel(pinRung)}"
        }
        val linkLine = "LINK $linkTxt Mbps  CEIL ${heightLabel(ceilingRung)}  $pinTxt"
        val activeLine = "ACTIVE ${activeHeight?.let(::heightLabel) ?: "-"}  " +
            "${backend.ifEmpty { "-" }}  BUF ${aheadSec}s"
        return OsdTexts(linkLine, activeLine)
    }
}

object QualityMenuPolicy {
    private val standardRungs = setOf(480, 720, 1080, 1440, 2160)

    fun normalizeRung(rung: Int): Int = when {
        rung >= 2160 -> 2160
        rung >= 1440 -> 1440
        rung >= 1000 -> 1080
        rung >= 720 -> 720
        rung >= 480 -> 480
        else -> rung
    }

    fun deviceCapRung(uhdSupported: Boolean): Int = if (uhdSupported) 2160 else 1080

    /** Auto (null) and an explicit 2160 preference both ask for best available / 4K. */
    fun allowsBest4k(preferred: Int?): Boolean = preferred == null || preferred >= 2160

    /**
     * Declared AVC bitrate (kbps) used when the live master has not been parsed yet. These are
     * the measured vidfast renditions for the "From" 4K ladder; actual parsed bitrates override
     * them whenever available.
     */
    private val knownKbps = mapOf(2160 to 15_879, 1440 to 9_000, 1080 to 6_030, 720 to 3_057, 480 to 1_299)

    fun bitrateKbps(rung: Int, observed: Map<Int, Int> = emptyMap()): Int {
        val normalized = normalizeRung(rung)
        return observed[normalized]?.takeIf { it > 0 } ?: knownKbps[normalized] ?: 0
    }

    /**
     * Fraction of a measured link usable for a sustained video rendition.
     *
     * 0.55 = 45% headroom, deliberately conservative because the AFTMM's WiFi link is bursty:
     * a 5.4 Mbps 256 KiB probe was followed by a 3 MB 720p segment averaging 2.49 Mbps
     * (2026-12-16), which drained the 3 s cushion and forced a 480p downshift. Requiring 45%
     * headroom gives 480p for ~3-5 Mbps links, 720p for ~5.6-10.9 Mbps, 1080p for ~11-28.9 Mbps,
     * 4K only on a link that proves >=28.9 Mbps (the 4K rendition itself is 15.9 Mbps).
     */
    const val LINK_HEADROOM_FRACTION = 0.55

    /**
     * Highest rung a measured link can actually carry with [LINK_HEADROOM_FRACTION]. Unknown/zero
     * Mbps returns the safest low rung.
     */
    fun sustainableRung(
        mbps: Double,
        capRung: Int,
        observed: Map<Int, Int> = emptyMap(),
    ): Int {
        val cap = normalizeRung(capRung.coerceAtLeast(1)).coerceAtMost(2160)
        val candidates = listOf(2160, 1080, 720, 480).filter { it <= cap }
        if (mbps <= 0.0) return candidates.lastOrNull() ?: 480
        val usableKbps = mbps * 1000.0 * LINK_HEADROOM_FRACTION
        return candidates.firstOrNull { bitrateKbps(it, observed) <= usableKbps }
            ?: candidates.lastOrNull() ?: 480
    }

    /** Link throughput (Mbps) needed to sustain [rung] with the same headroom. */
    fun requiredMbps(rung: Int, observed: Map<Int, Int> = emptyMap()): Double {
        val kbps = bitrateKbps(rung, observed)
        return if (kbps > 0) kbps / (1000.0 * LINK_HEADROOM_FRACTION) else 0.0
    }

    data class PrefetchPlan(
        /** Ceiling this attempt is allowed to open at (device cap, pin, contract/climb). */
        val maxRung: Int,
        /** Highest rung the measured link can sustain with headroom. */
        val sustainableRung: Int,
        /** Rung to pre-cache, or null when no measured rung >= 480 fits. */
        val prefetchRung: Int?,
    )

    /**
     * Quality-menu row label with a required-link hint when the current measured link cannot carry
     * the rung: e.g. `2160p (4K) · needs ~29 Mbps`. Rows stay selectable (a too-heavy cinesrc rung
     * can still rescue to vidfast), so the picker explains itself instead of silently refusing.
     * Unknown link (0) or reachable rung returns [base] unchanged.
     */
    fun labelWithLinkHint(
        base: String,
        rung: Int,
        linkMbps: Double,
        observed: Map<Int, Int> = emptyMap(),
    ): String {
        if (rung <= 0 || linkMbps <= 0.0) return base
        val need = requiredMbps(rung, observed)
        if (need <= 0.0 || need <= linkMbps) return base
        return "$base \u00b7 needs ~${"%.0f".format(need)} Mbps"
    }

    /** Human-readable refusal footer line for a rung the measured link cannot carry. */
    fun refusalMessage(height: Int, linkMbps: Double): String {
        val need = requiredMbps(height)
        return "${DebugOsdPolicy.heightLabel(height)} needs ~${"%.0f".format(need)} Mbps - " +
            "link ${"%.1f".format(linkMbps)} Mbps"
    }

    /**
     * Pure pre-cache choice for PLAY. Mirrors NativePlayer's opening ceiling: device cap ->
     * explicit/QA pin -> contract/climb, then sustainableRung with 45% headroom, then only an
     * available rung in the parsed master <= that ceiling. Returns null when there is no measured
     * link or no rung map, so callers never pre-cache blindly and never hardcode 4K.
     */
    fun prefetchPlan(
        measuredMbps: Double,
        kbpsByRung: Map<Int, Int>,
        deviceCapRung: Int,
        savedPin: Int?,
        contractRung: Int = 0,
        climbRung: Int = 0,
    ): PrefetchPlan? {
        if (measuredMbps <= 0.0 || kbpsByRung.isEmpty()) return null
        val cap = deviceCapRung.coerceIn(1, 2160)
        val pin = savedPin?.coerceAtMost(cap)
        val maxRung = pin ?: (maxOf(contractRung, climbRung).takeIf { it > 0 }?.coerceAtMost(cap) ?: cap)
        val sustainable = sustainableRung(measuredMbps, maxRung, kbpsByRung)
        val rung = kbpsByRung.keys
            .filter { it > 0 && it <= minOf(maxRung, sustainable) }
            .maxOrNull()
            ?.takeIf { it >= 480 }
        return PrefetchPlan(maxRung = maxRung, sustainableRung = sustainable, prefetchRung = rung)
    }

    /**
     * Best rung to open for an episode once its sources are known. Auto picks the highest
     * rung the device can decode and the source can deliver; an explicit 720/1080/2160 pin
     * caps that choice.
     */
    fun bestAvailable(preferred: Int?, deviceCapRung: Int, sourceTopRung: Int): Int {
        val cap = if (deviceCapRung >= 2160) 2160 else 1080
        val src = if (sourceTopRung > 0) normalizeRung(sourceTopRung) else cap
        val ceiling = minOf(cap, src)
        val wanted = preferred ?: 2160
        return minOf(normalizeRung(wanted), ceiling)
    }

    fun rows(
        streamRungs: Collection<Int>,
        kbpsByRung: Map<Int, Int> = emptyMap(),
        activeRung: Int? = null,
        currentPin: Int? = null,
        deviceCapRung: Int = 2160,
        vidfastTopRung: Int = 0,
        alreadyVidfast: Boolean = false,
    ): List<QualityMenuSpec> {
        val cap = if (deviceCapRung >= 2160) 2160 else 1080
        val native = streamRungs
            .map(::normalizeRung)
            .filter { it in standardRungs && it <= cap }
            .distinct()
            .sortedDescending()
        val out = ArrayList<QualityMenuSpec>()
        out.add(
            QualityMenuSpec(
                rung = null,
                variant = false,
                switchViaVidfast = false,
                selected = currentPin == null,
            ),
        )
        val nativeSpecs = native.map { rung ->
            QualityMenuSpec(
                rung = rung,
                variant = true,
                switchViaVidfast = false,
                kbps = kbpsByRung[rung] ?: 0,
                selected = currentPin == rung,
            )
        }
        val switchSpecs = ArrayList<QualityMenuSpec>()
        if (!alreadyVidfast && vidfastTopRung >= 1080) {
            val nativeMax = native.maxOrNull() ?: 0
            val offered = listOf(2160, 1080).filter { rung ->
                rung <= cap && rung <= vidfastTopRung && rung > nativeMax && native.none { it == rung }
            }
            offered.forEach { rung ->
                switchSpecs.add(
                    QualityMenuSpec(
                        rung = rung,
                        variant = false,
                        switchViaVidfast = true,
                        kbps = 0,
                        selected = currentPin == rung,
                    ),
                )
            }
        }
        val renditions = (nativeSpecs + switchSpecs).sortedByDescending { it.rung ?: 0 }
        out.addAll(renditions)
        return out
    }
}
