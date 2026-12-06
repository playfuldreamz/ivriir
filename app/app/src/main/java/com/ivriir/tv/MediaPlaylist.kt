package com.ivriir.tv

/**
 * A parsed HLS media playlist: segment URIs plus their real durations.
 *
 * Segment length is NOT uniform: vidfast uses ~6 s segments, cinesrc ~4 s, others differ again. The
 * old windowing assumed a fixed 4 s and mapped the playhead to index `pos / 4000`, which lands on
 * the wrong segment on any other ladder. `#EXTINF` gives the true duration, so the playhead can be
 * mapped to the exact segment it sits in.
 */
data class MediaPlaylist(
    /** Absolute segment URIs, in order, excluding the init segment. */
    val segments: List<String>,
    /** `#EXTINF:<duration>` per segment, in seconds. Same length as [segments]. */
    val durationsSec: DoubleArray,
    /** `#EXT-X-MAP` init segment URI, if declared - must be fetched before any media segment. */
    val initSegment: String?,
) {
    val count: Int get() = segments.size

    /** Cumulative start time (ms) of each segment. */
    val startsMs: LongArray by lazy {
        val out = LongArray(durationsSec.size)
        var acc = 0.0
        for (i in durationsSec.indices) {
            out[i] = (acc * 1000).toLong()
            acc += durationsSec[i]
        }
        out
    }

    /** Index of the segment that contains [posMs], clamped into range. */
    fun indexAt(posMs: Long): Int {
        if (segments.isEmpty()) return 0
        val p = posMs.coerceAtLeast(0)
        // Last segment whose start is at or before p.
        var lo = 0
        var hi = startsMs.size - 1
        var ans = 0
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (startsMs[mid] <= p) { ans = mid; lo = mid + 1 } else hi = mid - 1
        }
        return ans.coerceIn(0, segments.size - 1)
    }

    /** Absolute start time (ms) of [index]. */
    fun startOf(index: Int): Long = startsMs[index.coerceIn(0, startsMs.size - 1)]

    companion object {
        private val EXTINF = Regex("""#EXTINF:\s*([0-9.]+)""")
        private val MAP = Regex("""#EXT-X-MAP:URI="([^"]+)"""")

        /**
         * Parse [body] from [playlistUrl]. Returns null when it is not a media playlist
         * (no `#EXTINF`), e.g. a master.
         */
        fun parse(body: String, playlistUrl: String): MediaPlaylist? {
            val base = playlistUrl.substringBeforeLast('/') + "/"
            fun abs(ref: String) = try {
                java.net.URI(base).resolve(ref).toString()
            } catch (_: Exception) { base + ref }

            val init = MAP.find(body)?.groupValues?.get(1)?.let(::abs)
            val segs = ArrayList<String>()
            val durs = ArrayList<Double>()
            var pending: Double? = null
            for (line in body.lineSequence()) {
                val t = line.trim()
                if (t.startsWith("#EXTINF:")) {
                    pending = EXTINF.find(t)?.groupValues?.get(1)?.toDoubleOrNull()
                    continue
                }
                if (t.isEmpty() || t.startsWith("#")) continue
                if (pending != null) {
                    segs.add(abs(t))
                    durs.add(pending)
                    pending = null
                }
            }
            if (segs.isEmpty()) return null
            return MediaPlaylist(segs, durs.toDoubleArray(), init)
        }
    }
}
