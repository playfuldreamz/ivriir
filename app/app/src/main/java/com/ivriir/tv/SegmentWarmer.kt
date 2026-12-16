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
     * Continuously keep [ahead] segments warm in front of the playhead.
     *
     * A single batch is not enough: Cloudflare caches per OBJECT, so segment #21 onward is cold
     * again and a 20-segment head start only delays the stall (and a seek lands in cold territory
     * entirely). This loop follows the playhead, re-anchors after a seek, and refills from the
     * origin at ~1.9 Mbps in the background while the player consumes the warm ones at 5.7 Mbps.
     */
    fun warmLoop(
        variantUrl: String,
        referer: String?,
        headers: Map<String, String> = emptyMap(),
        ahead: Int = 45,
        positionMs: () -> Long,
        shouldStop: () -> Boolean,
        onProgress: (Int) -> Unit,
    ) {
        val segments = try { segmentUrls(variantUrl, referer, headers) } catch (_: Exception) { return }
        if (segments.isEmpty()) return
        val segMs = 4_000L
        var cursor = (positionMs() / segMs).toInt().coerceAtLeast(0)
        var consecutiveFailures = 0
        while (!shouldStop()) {
            val target = (positionMs() / segMs).toInt()
            // Seek detection: the playhead jumped away from where we were warming.
            if (target > cursor + 5 || target < cursor - 5) cursor = target.coerceAtLeast(0)
            if (cursor >= segments.size) return
            if (cursor >= target + ahead) {
                Thread.sleep(500)
                continue
            }
            val ok = fetch(segments[cursor], referer, headers, shouldStop)
            if (ok) {
                consecutiveFailures = 0
                cursor++
                onProgress(cursor - target)
            } else {
                consecutiveFailures++
                // Back off rather than hammering a failing origin; give up after 5 in a row.
                if (consecutiveFailures >= 5) {
                    android.util.Log.w(TAG, "warm loop: giving up after 5 failures")
                    return
                }
                Thread.sleep(1_000)
            }
        }
    }

    /**
     * Fetch [count] segments of [variantUrl] starting at [fromSegment], returning
     * (segmentsFetched, bytesFetched).
     *
     * Used before a source SWAP so the new player opens onto cached data instead of a cold start.
     * Measured on the TV: a 4K swap sat LOADING ~45 s because every one of its first segments was a
     * cold origin pull. This runs while the CURRENT source is still playing, so the user keeps a
     * picture throughout.
     *
     * When a [cacheDataSource] is given the bytes are written through it, so the incoming player
     * (reading the same cache) gets exact HITs. Without one this still pulls the bytes, but the
     * player must re-fetch them.
     */
    fun prefetch(
        variantUrl: String,
        referer: String?,
        fromSegment: Int = 0,
        count: Int = 4,
        cacheFactory: androidx.media3.datasource.DataSource.Factory? = null,
        // Signalled once the init segment and the first media segment are cached, so a swap can
        // hand off as soon as B can start instead of waiting for the whole window.
        firstReady: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
    ): PrefetchResult {
        val playlist = try {
            fetchPlaylist(variantUrl, referer)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "prefetch: playlist failed ${e.javaClass.simpleName}")
            null
        }
        if (playlist == null) {
            return PrefetchResult(0, 0, segmentsTotal = 0, fromSegment = fromSegment)
        }
        val start = fromSegment.coerceIn(0, maxOf(0, playlist.count - 1))
        var done = 0
        var bytes = 0L
        // The init segment must be in the cache or the first media segment cannot be parsed.
        playlist.initSegment?.let { bytes += fetchInto(it, referer, cacheFactory) }
        for (i in start until minOf(playlist.count, start + count)) {
            val n = fetchInto(playlist.segments[i], referer, cacheFactory)
            if (n < 0) break
            bytes += n
            done++
            if (done == 1) firstReady?.complete(Unit)
        }
        android.util.Log.i(
            TAG,
            "prefetch: $done segments ($bytes bytes) from=$start total=${playlist.count} " +
                "cache=${cacheFactory != null} of ${variantUrl.takeLast(40)}",
        )
        return PrefetchResult(done, bytes, segmentsTotal = playlist.count, fromSegment = start)
    }

    /**
     * Fetch a media playlist for [url], resolving one level of master if needed.
     *
     * Callers may hand a master (the minted URL) or a variant. If what comes back is still a master
     * (`#EXT-X-STREAM-INF` and no `#EXTINF`), pick the variant nearest [height] and fetch that.
     * Returns null when neither a media playlist nor a resolvable master arrives.
     */
    fun fetchPlaylist(url: String, referer: String?, height: Int = 1080): MediaPlaylist? {
        val body = fetchText(url, referer)
        if (body == null) {
            android.util.Log.w(TAG, "playlist fetch failed ${url.takeLast(50)}")
            return null
        }
        val direct = MediaPlaylist.parse(body, url)
        if (direct != null) return direct
        if (!body.contains("#EXT-X-STREAM-INF")) {
            android.util.Log.w(TAG, "playlist not media (len=${body.length}) ${url.takeLast(50)}")
            return null
        }
        // Master: choose a variant at or below the target, else the lowest.
        val base = url.substringBeforeLast('/') + "/"
        val found = ArrayList<Pair<Int, String>>()
        var pending: Int? = null
        for (line in body.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("#EXT-X-STREAM-INF")) {
                pending = Regex("RESOLUTION=\\d+x(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()
            } else if (t.isNotEmpty() && !t.startsWith("#") && pending != null) {
                found.add(pending!! to (if (t.startsWith("http")) t else base + t))
                pending = null
            }
        }
        if (found.isEmpty()) {
            android.util.Log.w(TAG, "master with no variants ${url.takeLast(50)}")
            return null
        }
        val pick = found.filter { it.first <= height }.maxByOrNull { it.first }
            ?: found.minByOrNull { it.first }!!
        android.util.Log.i(TAG, "master resolved height=$height -> ${pick.first}p")
        val vBody = fetchText(pick.second, referer) ?: return null
        return MediaPlaylist.parse(vBody, pick.second)
    }

    /** How many segments a prefetch fetched, how many bytes, and where the window sat. */
    data class PrefetchResult(
        val segments: Int,
        val bytes: Long,
        val segmentsTotal: Int,
        val fromSegment: Int,
    )

    /**
     * Pull one object to the local cache (when given) or just to the edge, returning bytes or -1.
     *
     * With [cacheFactory] the object is read THROUGH the cache so it is persisted under the same
     * key the player will use, giving an exact HIT. Without it the bytes are drained and discarded.
     */
    private fun fetchInto(
        url: String,
        referer: String?,
        cacheFactory: androidx.media3.datasource.DataSource.Factory?,
    ): Long {
        if (cacheFactory != null) {
            // A DataSource is single-use per open, so take a fresh one per object.
            var ds: androidx.media3.datasource.DataSource? = null
            return try {
                ds = cacheFactory.createDataSource()
                val spec = androidx.media3.datasource.DataSpec.Builder()
                    .setUri(android.net.Uri.parse(url))
                    .setKey(url)
                    .build()
                var total = 0L
                ds.open(spec)
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = ds.read(buf, 0, buf.size)
                    if (n < 0) break
                    total += n
                }
                total
            } catch (e: Exception) {
                android.util.Log.w(TAG, "prefetch cache miss ${e.javaClass.simpleName} $url")
                -1L
            } finally {
                runCatching { ds?.close() }
            }
        }
        return fetchBytes(url, referer)
    }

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
    private fun segmentUrls(
        playlistUrl: String,
        referer: String?,
        headers: Map<String, String> = emptyMap(),
    ): List<String> {
        val body = fetchText(playlistUrl, referer, headers) ?: return emptyList()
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

    private fun fetchText(
        url: String,
        referer: String?,
        headers: Map<String, String> = emptyMap(),
    ): String? = try {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
            .apply {
                headers.forEach { (k, v) ->
                    if (!k.equals("Host", true) && !k.equals("Content-Length", true)) header(k, v)
                }
            }
            .build()
        HttpEngine.client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    } catch (_: Exception) { null }

    /**
     * Actually read the whole segment body. The old version checked `isSuccessful` and closed the
     * response without draining it: that warmed nothing, filled no CDN edge cache, and still burned
     * a connection per segment while competing with playback. Returns true only when the body was
     * fully consumed (or shouldStop aborted it -> false).
     */
    private fun fetch(
        url: String,
        referer: String?,
        headers: Map<String, String> = emptyMap(),
        shouldStop: () -> Boolean = { false },
    ): Boolean = try {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
            .apply {
                headers.forEach { (k, v) ->
                    if (!k.equals("Host", true) && !k.equals("Content-Length", true)) header(k, v)
                }
            }
            .build()
        HttpEngine.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return false
            val input = r.body?.byteStream() ?: return false
            val buf = ByteArray(32 * 1024)
            var total = 0L
            while (true) {
                if (shouldStop()) return false
                val n = input.read(buf)
                if (n < 0) break
                total += n
            }
            total > 0L
        }
    } catch (_: Exception) { false }

    /** Same as [fetch] but returns the body length, or -1 on failure. Used to size the prefetch. */
    private fun fetchBytes(url: String, referer: String?): Long = try {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
            .build()
        HttpEngine.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) -1L else (r.body?.contentLength() ?: 0L)
        }
    } catch (_: Exception) { -1L }

    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
}
