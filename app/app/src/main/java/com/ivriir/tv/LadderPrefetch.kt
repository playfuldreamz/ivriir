package com.ivriir.tv

import android.content.Context
import android.util.Log
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Pre-resolves one rung on the Detail screen and writes the bytes the player will ask for into
 * [SwapCache].
 *
 * WHY: the ladder used to be discovered at PLAY time - `rankCandidates`, the quality menu and the
 * clamp each fetched a master - so a 1080p title paid a playlist round trip before its first frame
 * and `HlsMediaSource` re-fetched the master the app had already read. Here the master, the chosen
 * variant's playlist, its `#EXT-X-MAP` init segment and segment 0 are fetched ONCE through the
 * cache: the playlist and the init/segment spans are then local HITs for the player.
 *
 * Everything goes through [CacheDataSource] rather than OkHttp directly, because a prefetch is only
 * worth anything if it writes the same cache keys the player reads. `CacheDataSource` forwards the
 * player's `TransferListener` to both its cache-read and upstream sources (1.5.1), so a network
 * fetch still feeds the bandwidth meter and a cache read is correctly ignored by it.
 */
object LadderPrefetch {
    private const val TAG = "IvriirDiag"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    /** One finished prefetch, kept for the menu and for diagnostics. */
    data class Result(
        val rung: Int,
        val variantUrl: String,
        val initUrl: String?,
        val segmentUrl: String?,
        val bytesRead: Long,
        val cachedBytes: Long,
        val ms: Long,
    )

    private val results = ConcurrentHashMap<String, Result>()
    // Detail's effect can run twice while the first fetch is in flight (tvInfo arrives); a
    // results-map check alone cannot stop that race (measured: two 6 MB prefetches 50 ms
    // apart), so claims are made before any IO.
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /** The master URL is part of the key: a re-mint gets a new URL, and two episodes of the
     * same show must never dedupe into one prefetch. */
    fun key(tmdbId: Int, type: String, season: Int, episode: Int, masterUrl: String) =
        "$tmdbId|$type|$season|$episode|${masterUrl.hashCode()}"

    fun get(
        tmdbId: Int,
        type: String,
        season: Int,
        episode: Int,
        masterUrl: String,
    ): Result? = results[key(tmdbId, type, season, episode, masterUrl)]

    /**
     * Fetch master + chosen rung + init + segment 0 through the cache. Blocking: call on IO.
     *
     * @param rung the contract rung the client will open at (0 = nothing to do).
     */
    fun prefetch(
        context: Context,
        cacheKey: String,
        masterUrl: String,
        referer: String,
        extraHeaders: Map<String, String>,
        rung: Int,
        // Cooperative cancellation: a blocking cache read cannot be interrupted, so the caller
        // passes the Detail screen's job state and the prefetch stops between reads. Backing out
        // of Detail must not keep pulling a 6 MB segment in the background.
        shouldStop: () -> Boolean = { false },
        // Segments to cache. The opening rung defaults to 2 (a 10 s startup cushion on 8 s
        // segments needs two); a vidfast pre-mint only needs the first segment for the first frame.
        segments: Int = 2,
    ): Result? {
        if (rung <= 0 || masterUrl.isEmpty()) return null
        val cache = SwapCache.get() ?: return null
        if (!inFlight.add(cacheKey)) return null
        val started = System.currentTimeMillis()
        var cachedBytes = 0L
        val upstream = OkHttpDataSource.Factory(HttpEngine.client).apply {
            val headers = LinkedHashMap<String, String>()
            headers["User-Agent"] = UA
            if (referer.isNotEmpty()) headers["Referer"] = referer
            headers.putAll(extraHeaders)
            setDefaultRequestProperties(headers)
        }
        val factory: DataSource.Factory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setEventListener(object : CacheDataSource.EventListener {
                override fun onCachedBytesRead(cacheSizeBytes: Long, read: Long) {
                    cachedBytes += read
                }

                override fun onCacheIgnored(reason: Int) = Unit
            })
        return try {
            val (master, masterBase) = readAll(factory, masterUrl, shouldStop) ?: return null
            if (shouldStop()) return null
            val variants = parseVariants(master)
            if (variants.isEmpty()) {
                Log.i(TAG, "prefetch rung=$rung skipped: no #EXT-X-STREAM-INF (media playlist)")
                return null
            }
            // Nearest rung at or below the contract: a 1080 contract on a 2160 ladder picks 1080.
            val target = variants
                .filter { PlaybackPolicy.standardRung(it.width, it.height)?.let { r -> r <= rung } == true }
                .maxByOrNull { PlaybackPolicy.standardRung(it.width, it.height) ?: 0 }
                ?: variants.minByOrNull { PlaybackPolicy.standardRung(it.width, it.height) ?: 0 }
                ?: return null
            val variantUrl = resolve(masterBase, target.uri) ?: return null
            val (playlist, variantBase) = readAll(factory, variantUrl, shouldStop) ?: return null
            if (shouldStop()) return null
            val initUri = Regex("#EXT-X-MAP:URI=\"([^\"]+)\"").find(playlist)?.groupValues?.get(1)
            val segUris = playlist.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .take(segments.coerceAtLeast(1))
                .toList()
            val initUrl = initUri?.let { resolve(variantBase, it) }
            val segmentUrl = segUris.firstOrNull()?.let { resolve(variantBase, it) }
            var bytes = 0L
            // The init segment must be fully read or CacheDataSink leaves no usable span.
            // TWO segments, not one: the contract path asks for a 10 s startup cushion, and one
            // 8 s segment leaves frame 0 waiting on a cold origin pull (measured on AFTMM: a
            // 10 s stall -> the rescue ladder took over before cinesrc ever rendered).
            initUrl?.let { bytes += readAll(factory, it, shouldStop)?.first?.length ?: 0 }
            segUris.forEach { seg ->
                if (shouldStop()) return@forEach
                val url = resolve(variantBase, seg) ?: return@forEach
                bytes += readAll(factory, url, shouldStop)?.first?.length ?: 0
            }
            if (shouldStop()) return null
            val result = Result(
                rung = PlaybackPolicy.standardRung(target.width, target.height) ?: rung,
                variantUrl = variantUrl,
                initUrl = initUrl,
                segmentUrl = segmentUrl,
                bytesRead = bytes,
                cachedBytes = cachedBytes,
                ms = System.currentTimeMillis() - started,
            )
            results[cacheKey] = result
            Log.i(
                TAG,
                "prefetch rung=${result.rung} variant=${target.width}x${target.height} " +
                    "bytes=$bytes cached=$cachedBytes ms=${result.ms}",
            )
            result
        } catch (e: Exception) {
            Log.w(TAG, "prefetch rung=$rung failed: ${e.javaClass.simpleName}: ${e.message}")
            null
        } finally {
            inFlight.remove(cacheKey)
        }
    }

    /**
     * Cache ONLY the media playlist of a fallback rung (a few KB), not its segments.
     *
     * A 3-tier segment prefetch costs ~32 MB per Detail visit (2160 ~18.8 MB + 1080 ~9 + 720 ~4.5),
     * evicts neighbouring titles and competes with PLAY. The opening rung keeps its segments; the
     * other tiers only need their playlist warm so a later switch skips one round trip.
     */
    fun prefetchPlaylist(
        context: Context,
        cacheKey: String,
        masterUrl: String,
        referer: String,
        extraHeaders: Map<String, String>,
        rung: Int,
        shouldStop: () -> Boolean = { false },
    ): Boolean {
        if (rung <= 0 || masterUrl.isEmpty()) return false
        val cache = SwapCache.get() ?: return false
        val upstream = OkHttpDataSource.Factory(HttpEngine.client).apply {
            val headers = LinkedHashMap<String, String>()
            headers["User-Agent"] = UA
            if (referer.isNotEmpty()) headers["Referer"] = referer
            headers.putAll(extraHeaders)
            setDefaultRequestProperties(headers)
        }
        val factory: DataSource.Factory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return try {
            val (master, masterBase) = readAll(factory, masterUrl) ?: return false
            if (shouldStop()) return false
            val variants = parseVariants(master)
            if (variants.isEmpty()) return false
            val target = variants
                .filter { PlaybackPolicy.standardRung(it.width, it.height)?.let { r -> r <= rung } == true }
                .maxByOrNull { PlaybackPolicy.standardRung(it.width, it.height) ?: 0 }
                ?: variants.minByOrNull { PlaybackPolicy.standardRung(it.width, it.height) ?: 0 }
                ?: return false
            val variantUrl = resolve(masterBase, target.uri) ?: return false
            if (shouldStop()) return false
            readAll(factory, variantUrl) != null
        } catch (e: Exception) {
            Log.w(TAG, "prefetchPlaylist rung=$rung failed: ${e.javaClass.simpleName}")
            false
        }
    }

    private data class Variant(val width: Int, val height: Int, val uri: String)

    private fun parseVariants(body: String): List<Variant> {
        val out = ArrayList<Variant>()
        var pending: Pair<Int, Int>? = null
        for (raw in body.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val m = Regex("RESOLUTION=(\\d+)x(\\d+)").find(line)
                pending = m?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
            } else if (pending != null && line.isNotEmpty() && !line.startsWith("#")) {
                out.add(Variant(pending!!.first, pending!!.second, line))
                pending = null
            }
        }
        return out
    }

    /**
     * Read [url] fully through [factory]. Returns (body, baseUri). The base URI comes from the
     * data source after open(), so a redirected master resolves its children against the URL that
     * actually served, not the one we asked for.
     */
    private fun readAll(
        factory: DataSource.Factory,
        url: String,
        shouldStop: () -> Boolean = { false },
    ): Pair<String, String>? {
        val ds = factory.createDataSource()
        try {
            val spec = DataSpec.Builder().setUri(android.net.Uri.parse(url)).build()
            ds.open(spec)
            val base = (ds as? BaseDataSource)?.uri?.toString() ?: url
            val out = ByteArrayOutputStream()
            val buf = ByteArray(32 * 1024)
            while (true) {
                // A bounded pre-cache must be able to abort mid-segment on a slow link; without
                // these checks a cancelled prefetch kept reading a 14 MB 4K segment in the
                // background and raced the player.
                if (shouldStop()) return null
                val n = ds.read(buf, 0, buf.size)
                if (n == -1) break
                out.write(buf, 0, n)
            }
            if (shouldStop()) return null
            return out.toString(Charsets.UTF_8.name()) to base
        } finally {
            runCatching { ds.close() }
        }
    }

    private fun resolve(base: String, ref: String): String? =
        runCatching { URI(base).resolve(ref).toString() }.getOrNull()
}
