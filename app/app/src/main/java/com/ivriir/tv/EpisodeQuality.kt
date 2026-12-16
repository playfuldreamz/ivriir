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
