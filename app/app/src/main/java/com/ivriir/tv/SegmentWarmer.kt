package com.ivriir.tv

import okhttp3.Request
import java.net.URI

/**
 * Warms a rendition's segments at the CDN edge before the player switches to it.
 *
 * Measured on cinesrc (2026-12-03): a cold 1080p segment is a Cloudflare `cf=MISS` origin pull at
 * ~1.2-1.9 Mbps, while the same segment once cached is served at 100-200 Mbps (edge HIT). The
 * player needs 5.7 Mbps, so a cold first play cannot keep up - but a *warm* one is perfect
 * (measured: replaying the same episode at 1080p gave 32 loads, 0 slow calls, 0 rebuffers).
 *
 * So instead of refusing 1080p, fetch its segments in the background while the user watches 720p,
 * then promote the quality once enough of them are cached at the user's own PoP.
 */
object SegmentWarmer {

    private const val TAG = "IvriirDiag"

    /** Segments to have warm before switching. 20 x ~4 s covers a healthy buffer window. */
    const val TARGET_AHEAD = 20

    /**
     * Fetch the first [count] segments of [variantUrl] sequentially.
     *
     * Sequential on purpose: parallel pulls would compete with the playing stream for the same
     * link, which is exactly the marginal link this is meant to help. [onProgress] is called with
     * the number warmed so far; [shouldStop] lets the caller abandon (user left, quality changed).
     */
    fun warm(
        variantUrl: String,
        referer: String?,
        fromSegment: Int,
        count: Int = TARGET_AHEAD,
        shouldStop: () -> Boolean,
        onProgress: (Int) -> Unit,
    ) {
        val segments = try {
            segmentUrls(variantUrl, referer)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "warm: playlist failed ${e.javaClass.simpleName}")
            return
        }
        if (segments.isEmpty()) return
        var done = 0
        for (i in fromSegment until minOf(segments.size, fromSegment + count)) {
            if (shouldStop()) return
            val ok = fetch(segments[i], referer)
            if (!ok) continue
            done++
            onProgress(done)
        }
        android.util.Log.i(TAG, "warm: done $done segments of ${variantUrl.takeLast(40)}")
    }

    /** Ordered absolute segment URLs (init segment included when the playlist declares one). */
    private fun segmentUrls(playlistUrl: String, referer: String?): List<String> {
        val body = fetchText(playlistUrl, referer) ?: return emptyList()
        val base = playlistUrl.substringBeforeLast('/') + "/"
        val out = ArrayList<String>()
        // #EXT-X-MAP carries the fMP4 init segment: warm it first or the first switch still stalls.
        Regex("#EXT-X-MAP:URI=\"([^\"]+)\"").find(body)?.let { m ->
            out.add(resolve(base, m.groupValues[1]))
        }
        for (line in body.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            out.add(resolve(base, t))
        }
        return out
    }

    private fun resolve(base: String, ref: String): String =
        try { URI(base).resolve(ref).toString() } catch (_: Exception) { base + ref }

    private fun fetchText(url: String, referer: String?): String? = try {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
            .build()
        HttpEngine.client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    } catch (_: Exception) { null }

    private fun fetch(url: String, referer: String?): Boolean = try {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
            .build()
        HttpEngine.client.newCall(req).execute().use { r -> r.isSuccessful }
    } catch (_: Exception) { false }

    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
}
