package com.ivriir.tv

import android.content.Context
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import java.io.File

/**
 * The one process-wide local swap cache.
 *
 * A source swap used to prepare the incoming player against cold origin segments. Prefetching only
 * "warmed the edge": the bytes were pulled and discarded, so the player re-fetched them and sat
 * black. With a SimpleCache the prefetch writes the exact objects the player will ask for and the
 * read is a local HIT.
 *
 * Singleton on purpose: ExoPlayer's CacheDataSource and the prefetch writer must share one
 * [SimpleCache] instance and one cache key, or nothing hits. [install] is called once from the
 * Activity; [dataSourceFactory] is what the player reads through.
 */
object SwapCache {
    private const val TAG = "IvriirDiag"

    /** Hard ceiling. Two 4K segments are ~30 MB, so this holds a comfortable window either side. */
    // 192 MiB: a 4K title's Detail prefetch is up to ~19 MB (2160 init + 2 segments), and
    // browsing 4-5 Detail pages must not evict the one the user is about to play.
    // 256 MiB: several 4K Detail prefetches (~19 MB each) must not evict the title the
    // user is about to play.
    private const val MAX_BYTES = 256L * 1024 * 1024

    private var cache: SimpleCache? = null
    private var upstream: DataSource.Factory? = null

    /** Create the cache over [dir]. Safe to call again; the previous instance is kept if present. */
    @Synchronized
    fun install(context: Context) {
        if (cache != null) return
        val dir = File(context.cacheDir, "swapcache")
        cache = try {
            SimpleCache(
                dir,
                LeastRecentlyUsedCacheEvictor(MAX_BYTES),
                androidx.media3.database.StandaloneDatabaseProvider(context),
            )
        } catch (e: Exception) {
            android.util.Log.w(TAG, "swapcache install failed: ${e.javaClass.simpleName}")
            null
        }
    }

    @Synchronized
    fun get(): Cache? = cache

    /**
     * Data source the player and the writer both use. `flagIgnoreCacheHeaders = true` because the
     * segment hosts send no usable cache headers (Cloudflare's `cf-cache-status` is not one media3
     * honours).
     */
    @Synchronized
    fun dataSourceFactory(upstreamFactory: DataSource.Factory): DataSource.Factory? {
        upstream = upstreamFactory
        val c = cache ?: return null
        return CacheDataSource.Factory()
            .setCache(c)
            .setUpstreamDataSourceFactory(upstreamFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /**
     * True when [url] is fully cached: the direct proof that the player's master read is a
     * local HIT rather than a re-fetch (logged once per player in `IvriirDiag`).
     */
    /** Diagnostic: every cached playlist key, so a key mismatch is visible instead of guessed. */
    @Synchronized
    fun playlistKeys(): List<String> = runCatching {
        cache?.keys?.filter { it.contains(".m3u8") } ?: emptyList()
    }.getOrDefault(emptyList())

    @Synchronized
    fun cachedBytes(url: String): Long {
        val c = cache ?: return 0L
        // Partial is enough to prove the prefetch wrote the key the player asks for:
        // `isCached` with an unset length can read false on a span whose length the cache
        // has not finalised, which is exactly the ambiguous case this probe exists to settle.
        return runCatching { c.getCachedBytes(url, 0L, Long.MAX_VALUE) }.getOrDefault(0L)
    }

    /**
     * Drop every cached object. Called on a title change so a 4K from one title never aliases a
     * 1080p of the next. Keys are full segment URLs, which already encode backend+rendition.
     */
    @Synchronized
    fun clear() {
        val c = cache ?: return
        runCatching {
            for (key in c.keys.toList()) c.removeResource(key)
        }.onFailure { android.util.Log.w(TAG, "swapcache clear: ${it.javaClass.simpleName}") }
    }
}
