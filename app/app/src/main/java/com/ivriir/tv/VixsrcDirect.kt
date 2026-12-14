package com.ivriir.tv

import org.json.JSONObject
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

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    /** A playlist that this device may play, plus the Referer its CDN requires. */
    data class Stream(val url: String, val referer: String, /** Highest RESOLUTION the master lists, 0 if unknown. */ val top: Int = 0)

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
     */
    fun resolve(tmdbId: Int, type: String, season: Int = 1, episode: Int = 1): Stream? {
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
        return Stream(url, embed, top)
    }
}
