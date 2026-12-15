package com.ivriir.tv

import android.util.Log
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * vixsrc resolution from the device itself.
 *
 * Why this exists: vixsrc playlist tokens are bound to the IP that minted them. When the cloud
 * runner resolves a vixsrc stream and caches it, every other device gets 403
 * (ERROR_CODE_IO_BAD_HTTP_STATUS) and has to fall back to the WebView player. The API is plain
 * HTTP - no TLS fingerprint gate, no JS - so the TV can mint its own token and play natively.
 *
 * Three hops, same as the runner:
 *   GET /api/{movie|tv}/{tmdb}[/{season}/{episode}] -> {"src": "/embed/<id>?token=..."}
 *   GET <embed page>                               -> window.masterPlaylist{token,expires,url}
 *   GET <playlist url>?token=&expires=&lang=en     -> #EXTM3U
 */
object VixsrcDirect {
    private const val HOST = "https://vixsrc.to"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private const val TAG = "IvriirDiag"
    private const val CACHE_MAX = 16
    /** Refresh this long before the embed page's declared expiry rather than risk a 403 mid-play. */
    private const val EXPIRY_SKEW_MS = 5 * 60_000L

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    /**
     * A playlist that this device may play, plus the Referer its CDN requires.
     * [expiresAtMs] is the embed page's `masterPlaylist.expires` converted to epoch ms; the token
     * is IP-bound to this device's resolver IP and can be reused until then.
     */
    data class Stream(
        val url: String,
        val referer: String,
        /** Highest RESOLUTION the master lists, 0 if unknown. */
        val top: Int = 0,
        val expiresAtMs: Long = 0L,
    )

    private data class Key(val tmdbId: Int, val type: String, val season: Int, val episode: Int)

    /** One in-flight resolve per episode so concurrent Detail/PLAY callers share the same mint. */
    private class Flight {
        val done = CountDownLatch(1)
        @Volatile
        var stream: Stream? = null
    }

    private val cacheLock = Any()
    private val cache = object : LinkedHashMap<Key, Stream>(CACHE_MAX, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Stream>?): Boolean =
            size > CACHE_MAX
    }
    private val inFlight = HashMap<Key, Flight>()

    private fun get(url: String, referer: String): String? = try {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Referer", referer)
            .header("Accept", "*/*")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) null else res.body?.string()
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Resolve a playable HLS URL for one title/episode, or null when vixsrc does not carry it.
     * Best effort: called on a background dispatcher, never throws.
     *
     * Repeat calls reuse the in-memory token while it is still safely inside the embed page's
     * expiry (the embed page advertises ~60 days; measured playlist still 200 after the API's
     * 10 s `src` token expired). Concurrent callers for the same episode share one mint.
     * Error/watchdog rescue paths pass [force] = true so a token that just 403'd/stalled is never
     * handed straight back.
     */
    fun resolve(
        tmdbId: Int,
        type: String,
        season: Int = 1,
        episode: Int = 1,
        force: Boolean = false,
    ): Stream? {
        val key = Key(tmdbId, type, season, episode)
        var waitFor: Flight? = null
        var leader = false
        var hit: Stream? = null
        synchronized(cacheLock) {
            if (!force) {
                val cached = cache[key]
                if (cached != null) {
                    val ttlMs = cached.expiresAtMs - System.currentTimeMillis()
                    if (ttlMs > EXPIRY_SKEW_MS) {
                        hit = cached
                    } else {
                        cache.remove(key)
                    }
                }
                if (hit == null) {
                    val existing = inFlight[key]
                    if (existing != null) {
                        waitFor = existing
                    } else {
                        val f = Flight()
                        inFlight[key] = f
                        waitFor = f
                        leader = true
                    }
                }
            } else {
                cache.remove(key)
            }
        }
        if (hit != null) {
            val stream = hit!!
            val ttlS = ((stream.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            Log.i(
                TAG,
                "vixsrc cache hit tmdb=$tmdbId type=$type ep=$season/$episode " +
                    "top=${stream.top} ttl_s=$ttlS",
            )
            return stream
        }
        if (!force && !leader) {
            val flight = waitFor ?: return null
            try {
                flight.done.await(30, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
            }
            return flight.stream
        }

        val started = System.currentTimeMillis()
        var fresh: Stream? = null
        try {
            fresh = fetch(tmdbId, type, season, episode)
        } catch (_: Exception) {
            fresh = null
        }
        val now = System.currentTimeMillis()
        val ttlMs = fresh?.let { it.expiresAtMs - now } ?: 0L
        if (fresh != null) {
            if (ttlMs > EXPIRY_SKEW_MS) {
                synchronized(cacheLock) { cache[key] = fresh!! }
            }
            Log.i(
                TAG,
                "vixsrc mint tmdb=$tmdbId type=$type ep=$season/$episode top=${fresh!!.top} " +
                    "ms=${now - started} ttl_s=${(ttlMs / 1000L).coerceAtLeast(0L)} force=$force",
            )
        }
        if (leader) {
            val flight = waitFor
            if (flight != null) {
                synchronized(cacheLock) {
                    flight.stream = fresh
                    inFlight.remove(key)
                }
                flight.done.countDown()
            }
        }
        return fresh
    }

    /** Network part of [resolve]: 4 small requests; returns null on any miss/bad playlist. */
    private fun fetch(tmdbId: Int, type: String, season: Int, episode: Int): Stream? {
        val isTv = type == "tv"
        val page = if (isTv) "$HOST/tv/$tmdbId/$season/$episode" else "$HOST/movie/$tmdbId"
        val api = if (isTv) "$HOST/api/tv/$tmdbId/$season/$episode" else "$HOST/api/movie/$tmdbId"

        get("$HOST/", "$HOST/") // warms the origin the way a browser would

        val src = get(api, page)?.let { body ->
            runCatching { JSONObject(body).optString("src") }.getOrNull()
        }
        if (src.isNullOrEmpty()) return null
        val embed = if (src.startsWith("http")) src else HOST + src

        val html = get(embed, page) ?: return null
        val token = Regex("'token':\\s*'([0-9a-fA-F]+)'").find(html)?.groupValues?.get(1) ?: return null
        val expires = Regex("'expires':\\s*'(\\d+)'").find(html)?.groupValues?.get(1) ?: return null
        val expiresAtMs = expires.toLongOrNull()?.times(1000L) ?: return null
        val root = Regex("url:\\s*'(https://[^']+/playlist/\\d+)'").find(html)?.groupValues?.get(1)
            ?: return null
        val url = "$root?token=$token&expires=$expires&lang=en"

        // Only hand ExoPlayer a playlist that actually parses: a dead URL would burn a failover
        // attempt and show the user an error before the fallback player even starts.
        val probe = get(url, embed) ?: return null
        if (!probe.trimStart().startsWith("#EXTM3U")) return null
        // The master is already in hand, so learning the real ceiling is free. Detail uses it to
        // show 720P/1080P/4K honestly instead of guessing from an empty engine ladder (measured
        // 2026-12-14: vixsrc masters carry 1280x720 + 854x480 only for "Only Murders").
        val top = Regex("RESOLUTION=\\d+x(\\d+)")
            .findAll(probe)
            .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }
            .maxOrNull() ?: 0
        return Stream(url, embed, top, expiresAtMs)
    }
}
