package com.ivriir.tv

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Thin client for the Ivriir engine. The app holds no scraping logic: it asks the engine
 * what is playable and hands the resulting embed URL to the player.
 */
object EngineApi {

    /** Baked-in engine URL; a fallback keeps the app working if one host rotates. */
    private val bases = listOf(
        "https://ivriir-engine.oboseuwadiale.workers.dev",
    )

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Short-timeout client for on-device ladder probes of cached engine masters (tiny bodies). */
    private val ladderHttp by lazy {
        http.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private fun parseHeaders(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = o.optString(k)
            if (v.isNotEmpty()) out[k] = v
        }
        return out
    }

    data class Item(
        val tmdbId: Int,
        val title: String,
        val year: String?,
        val type: String,
        val rating: Double?,
        val poster: String?,
        val description: String?,
    )

    data class PlayOption(
        val provider: String,
        val backend: String?,
        val state: String,
        val playable: Boolean,
        val hlsUrl: String?,
    )

    private fun getJson(path: String): JSONObject {
        var last: IOException? = null
        for (base in bases) {
            try {
                val req = Request.Builder().url(base + path).build()
                http.newCall(req).execute().use { res ->
                    val body = res.body?.string() ?: ""
                    if (!res.isSuccessful) throw IOException("HTTP ${res.code}: $body")
                    return JSONObject(body)
                }
            } catch (e: IOException) {
                last = e
            }
        }
        throw last ?: IOException("no engine reachable")
    }

    /**
     * Ask the engine to resolve this title in the background (runner drains the queue).
     *
     * For TV the (season, episode) pair is part of the request: the engine caches one stream
     * per episode, so asking for S2E3 must not be answered by the cached S1E1 URL.
     */
    fun requestTitle(tmdbId: Int, type: String, title: String, season: Int = 1, episode: Int = 1) {
        try {
            val body = JSONObject()
                .put("tmdbId", tmdbId)
                .put("type", type)
                .put("title", title)
                .put("season", season)
                .put("episode", episode)
                .toString()
                .toRequestBody("application/json".toMediaType())
            for (base in bases) {
                try {
                    val req = Request.Builder().url(base + "/v1/request").post(body).build()
                    http.newCall(req).execute().use { if (it.isSuccessful) return }
                } catch (_: IOException) {
                    // try the next base
                }
            }
        } catch (_: Exception) {
            // Best effort: the next play attempt simply tries again.
        }
    }

    data class SeasonRequestResult(
        val queued: Boolean,
        val requested: Int,
        val missing: List<Int>,
        val alreadyResolved: Int,
        val delegated: Boolean,
        val dispatched: Boolean,
    )

    /**
     * Batch engine prewarm for one selected TV season. One POST upserts every missing episode
     * into the runner queue so portable backends resolve the season concurrently instead of one
     * title at a time from the device.
     */
    fun requestSeason(
        tmdbId: Int,
        type: String,
        title: String,
        season: Int,
        episodes: List<Int>,
    ): SeasonRequestResult? {
        if (type != "tv") return null
        val eps = episodes.distinct().sorted().take(100)
        if (eps.isEmpty()) return null
        try {
            val arr = JSONArray()
            eps.forEach { arr.put(it) }
            val body = JSONObject()
                .put("tmdbId", tmdbId)
                .put("type", type)
                .put("title", title)
                .put("season", season)
                .put("episodes", arr)
                .toString()
                .toRequestBody("application/json".toMediaType())
            for (base in bases) {
                try {
                    val req = Request.Builder().url(base + "/v1/request/season").post(body).build()
                    http.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) return@use
                        val o = JSONObject(res.body?.string() ?: "{}")
                        val missingArr = o.optJSONArray("missing")
                        val missing = ArrayList<Int>()
                        if (missingArr != null) {
                            for (i in 0 until missingArr.length()) missing.add(missingArr.optInt(i))
                        }
                        return SeasonRequestResult(
                            queued = o.optBoolean("queued", false),
                            requested = o.optInt("requested", eps.size),
                            missing = missing,
                            alreadyResolved = o.optInt("alreadyResolved", 0),
                            delegated = o.optBoolean("delegated", false),
                            dispatched = o.optBoolean("dispatched", false),
                        )
                    }
                } catch (_: IOException) {
                    // try the next base
                }
            }
        } catch (_: Exception) {
            // Best effort: quick badges and vidfast warming still run without the engine queue.
        }
        return null
    }

    data class SeasonEpisodeCache(
        val episode: Int,
        val cached: Boolean,
        val topRung: Int,
        val backend: String?,
    )

    /** Compact poll of engine-cached portable streams for selected-season episodes. */
    fun seasonStatus(tmdbId: Int, season: Int, episodes: List<Int>): Map<Int, SeasonEpisodeCache>? {
        val eps = episodes.distinct().sorted().take(100)
        if (eps.isEmpty()) return null
        return try {
            val json = getJson(
                "/v1/season-status?id=$tmdbId&season=$season&episodes=${eps.joinToString(",")}",
            )
            val arr = json.optJSONArray("episodes") ?: return emptyMap()
            val out = HashMap<Int, SeasonEpisodeCache>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ep = o.optInt("episode")
                out[ep] = SeasonEpisodeCache(
                    episode = ep,
                    cached = o.optBoolean("cached", false),
                    topRung = o.optInt("top", 0),
                    backend = if (o.isNull("backend")) null else o.optString("backend"),
                )
            }
            out
        } catch (_: Exception) {
            null
        }
    }

    data class RowItem(
        val tmdbId: Int,
        val title: String,
        val year: String?,
        val type: String,
        val rating: Double?,
        val poster: String?,
        val backdrop: String?,
        val description: String?,
        /** Top 10 position (1..10) from the engine; null on every other row/card. */
        val rank: Int? = null,
        /** True only when the engine proved a recent release date (or a "New releases" row). */
        val isNew: Boolean = false,
    )

    data class Row(val id: String, val title: String, val items: List<RowItem>)

    private fun parseRowItem(o: JSONObject): RowItem = RowItem(
        tmdbId = o.optInt("tmdbId"),
        title = o.optString("title"),
        year = if (o.isNull("year")) null else o.optString("year"),
        type = o.optString("type", "movie"),
        rating = if (o.isNull("rating")) null else o.optDouble("rating"),
        poster = if (o.isNull("poster")) null else o.optString("poster"),
        backdrop = if (o.isNull("backdrop")) null else o.optString("backdrop"),
        description = if (o.isNull("description")) null else o.optString("description"),
        rank = if (o.isNull("rank")) null else o.optInt("rank").takeIf { it > 0 },
        // JSON key from the engine is `isNew` (mapTmdbItem); keep one name end to end.
        isNew = o.optBoolean("isNew", false),
    )

    private fun parseRowItems(arr: org.json.JSONArray): List<RowItem> {
        val items = ArrayList<RowItem>(arr.length())
        for (j in 0 until arr.length()) {
            val o = arr.optJSONObject(j) ?: continue
            items.add(parseRowItem(o))
        }
        return items
    }

    /** Catalog rows for the home screen (TMDB stays server-side). */
    fun rows(cap: String? = null): List<Row> {
        val suffix = cap?.let { "?cap=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        val json = getJson("/v1/rows$suffix")
        val arr = json.optJSONArray("rows") ?: return emptyList()
        val out = ArrayList<Row>(arr.length())
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val itemsArr = r.optJSONArray("items") ?: continue
            out.add(Row(r.optString("id"), r.optString("title"), parseRowItems(itemsArr)))
        }
        return out
    }

    /**
     * "Because you watched <seed>" from TMDB recommendations for the device's most recent
     * Continue Watching title. Null when TMDB has none (the client then hides the row).
     */
    fun forYou(type: String, tmdbId: Int, cap: String? = null): Row? {
        val t = java.net.URLEncoder.encode(type, "UTF-8")
        val suffix = cap?.let { "&cap=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        val json = getJson("/v1/for-you?id=$tmdbId&type=$t$suffix")
        val row = json.optJSONObject("row") ?: return null
        val items = parseRowItems(row.optJSONArray("items") ?: return null)
        if (items.isEmpty()) return null
        return Row(row.optString("id", "for-you"), row.optString("title"), items)
    }

    /** One cast member from TMDB credits; profile may be null when TMDB has no headshot. */
    data class CastMember(val name: String, val character: String, val profile: String?)

    /** A YouTube trailer entry (key is the video id; opened externally, never embedded). */
    data class Trailer(val key: String, val name: String)

    /** TMDB enrichment for the Detail page (one engine call, one upstream request). */
    data class DetailInfo(
        val genres: List<String> = emptyList(),
        val certification: String? = null,
        val runtime: Int? = null,
        val cast: List<CastMember> = emptyList(),
        val trailer: Trailer? = null,
        val similar: List<RowItem> = emptyList(),
    )

    fun detail(tmdbId: Int, type: String, cap: String? = null): DetailInfo {
        val t = java.net.URLEncoder.encode(type, "UTF-8")
        val suffix = cap?.let { "&cap=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        val json = getJson("/v1/detail?id=$tmdbId&type=$t$suffix")
        val genres = ArrayList<String>()
        json.optJSONArray("genres")?.let { ga ->
            for (i in 0 until ga.length()) ga.optString(i).takeIf { it.isNotBlank() }?.let { genres.add(it) }
        }
        val cast = ArrayList<CastMember>()
        json.optJSONArray("cast")?.let { ca ->
            for (i in 0 until ca.length()) {
                val c = ca.optJSONObject(i) ?: continue
                val name = c.optString("name")
                if (name.isBlank()) continue
                cast.add(
                    CastMember(
                        name = name,
                        character = c.optString("character"),
                        profile = if (c.isNull("profile")) null else c.optString("profile").ifEmpty { null },
                    ),
                )
            }
        }
        val trailer = json.optJSONObject("trailer")?.let { tr ->
            val key = tr.optString("key")
            if (key.isBlank()) null else Trailer(key, tr.optString("name", "Trailer"))
        }
        val similar = json.optJSONArray("similar")?.let { parseRowItems(it) } ?: emptyList()
        return DetailInfo(
            genres = genres,
            certification = if (json.isNull("certification")) null
                else json.optString("certification").ifEmpty { null },
            runtime = if (json.isNull("runtime")) null else json.optInt("runtime").takeIf { it > 0 },
            cast = cast,
            trailer = trailer,
            similar = similar,
        )
    }

/**
     * The renditions a stream actually offers, parsed from its HLS master playlist.
     *
     * Why: the quality menu used to show a fixed ladder including 4K, even when the source
     * topped out at 1080p - so picking "4K" silently played 1080p. Parsing the master is the
     * only honest answer, and it also tells us the codec per rendition (4K here is AVC, 16 Mbps).
     */
    data class Rendition(val width: Int, val height: Int, val bitrateKbps: Int, val codecs: String)

    /**
     * One rung of the ladder the ENGINE measured for this source (P0).
     *
     * Distinct from [Rendition], which is parsed from a master playlist on the device: this
     * one is known BEFORE playback, which is what lets Detail promise a rung without a fetch.
     */
    data class Variant(
        val rung: Int,
        val width: Int,
        val height: Int,
        val kbps: Int,
        val codecs: String,
        val variantUrl: String?,
        val tier: String,
    )

    /**
     * What a minted URL actually offers: status, playlist kind, and the best resolution.
     * `maxRung` is normalized through PlaybackPolicy.standardRung(width, height) so a cinema
     * 3840x2076 master is 2160-class and a 1996x1080 master is 1080-class (height-only parsing
     * returned 2076 -> misclassified as 1440 and aborted the 2160 swap with vidfast_max_2076).
     */
    data class MasterProbe(
        val http: Int,
        val kind: String,
        val maxHeight: Int,
        val maxWidth: Int = 0,
        val maxRung: Int = 0,
    )

    /**
     * Probe a freshly minted URL WITH the captured headers. A vidfast mint returns a URL that only
     * answers for its own Referer/UA/cookies, so a header-less read returns nothing and "topHeight"
     * silently reported 0 (measured: swap-mint asked=2160p top=0p while the stream decoded 720p).
     */
    fun probeMaster(
        url: String,
        referer: String?,
        headers: Map<String, String>,
        quick: Boolean = false,
    ): MasterProbe {
        val client = if (quick) ladderHttp else http
        fun requestFor(target: String, range: Boolean = false): Request =
            Request.Builder()
                .url(target)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) " +
                    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
                .apply {
                    headers.forEach { (k, v) ->
                        if (!k.equals("Host", true) && !k.equals("Content-Length", true)) header(k, v)
                    }
                }
                .apply { if (range) header("Range", "bytes=0-65535") }
                .build()
        val body = try {
            client.newCall(requestFor(url)).execute().use { res ->
                val text = res.body?.string() ?: ""
                val kind = when {
                    text.contains("#EXT-X-STREAM-INF") -> "master"
                    text.contains("#EXTINF") -> "media"
                    else -> "unknown"
                }
                val resolutions = Regex("RESOLUTION=(\\d+)x(\\d+)").findAll(text)
                    .mapNotNull { m ->
                        val w = m.groupValues[1].toIntOrNull()
                        val h = m.groupValues[2].toIntOrNull()
                        if (w != null && h != null) w to h else null
                    }
                    .toList()
                val maxRung = resolutions
                    .map { (w, h) -> PlaybackPolicy.standardRung(w, h) ?: h }
                    .maxOrNull() ?: 0
                val top = resolutions.maxByOrNull { (w, h) -> PlaybackPolicy.standardRung(w, h) ?: h }
                if (kind == "media" && maxRung == 0) {
                    // Single-rendition captures have no RESOLUTION metadata; measure the real
                    // height from the first MPEG-TS segment's H.264 SPS so the proactive 1080p
                    // swap can judge them honestly (e.g. Alcatraz vidfast E3 is 1080 master,
                    // E1 is 720-only master).
                    val firstSeg = text.lineSequence()
                        .map { it.trim() }
                        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                    if (firstSeg != null) {
                        val segUrl = runCatching {
                            java.net.URI(url).resolve(firstSeg).toString()
                        }.getOrNull()
                        if (segUrl != null) {
                            val bytes = runCatching {
                                client.newCall(requestFor(segUrl, range = true)).execute().use { sr ->
                                    sr.body?.bytes() ?: ByteArray(0)
                                }
                            }.getOrNull()
                            val dims = bytes?.let { AvcSps.parseTsDimensions(it) }
                            if (dims != null) {
                                val rung = PlaybackPolicy.standardRung(dims.first, dims.second) ?: dims.second
                                return MasterProbe(res.code, kind, dims.second, dims.first, rung)
                            }
                        }
                    }
                }
                return MasterProbe(
                    res.code,
                    kind,
                    top?.second ?: 0,
                    top?.first ?: 0,
                    if (kind == "master") maxRung else 0,
                )
            }
        } catch (e: Exception) {
            return MasterProbe(0, "error", 0)
        }
    }

    fun renditions(masterUrl: String, referer: String?): List<Rendition> {
        val body = try {
            val req = Request.Builder()
                .url(masterUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) " +
                    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return emptyList()
                res.body?.string() ?: ""
            }
        } catch (_: Exception) {
            return emptyList()
        }
        if (!body.contains("#EXT-X-STREAM-INF")) return emptyList()
        val out = ArrayList<Rendition>()
        for (line in body.lineSequence()) {
            if (!line.startsWith("#EXT-X-STREAM-INF")) continue
            val res = Regex("RESOLUTION=(\\d+)x(\\d+)").find(line) ?: continue
            val bandwidth = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val codecs = Regex("CODECS=\"([^\"]+)\"").find(line)?.groupValues?.get(1) ?: ""
            out.add(
                Rendition(
                    width = res.groupValues[1].toInt(),
                    height = res.groupValues[2].toInt(),
                    bitrateKbps = (bandwidth / 1000).toInt(),
                    codecs = codecs,
                ),
            )
        }
        return out.distinctBy { it.height to it.codecs }.sortedByDescending { it.height }
    }

/**
     * The variant playlist URL for [height] inside a master playlist (nearest at or below it).
     * Needed by the segment warmer: warming has to know the segment URIs of the target rendition.
     */
    fun renditionUrl(
        masterUrl: String,
        referer: String?,
        height: Int,
        headers: Map<String, String> = emptyMap(),
    ): String? {
        val body = try {
            val req = Request.Builder()
                .url(masterUrl)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) " +
                    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
                .apply {
                    headers.forEach { (k, v) ->
                        if (!k.equals("Host", true) && !k.equals("Content-Length", true)) header(k, v)
                    }
                }
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                res.body?.string() ?: ""
            }
        } catch (_: Exception) {
            return null
        }
        var pending: Int? = null
        val found = ArrayList<Pair<Int, String>>()
        for (line in body.lineSequence()) {
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                pending = Regex("RESOLUTION=\\d+x(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull()
            } else if (pending != null && line.isNotBlank() && !line.startsWith("#")) {
                found.add(pending to line.trim())
                pending = null
            }
        }
        if (found.isEmpty()) return null
        val base = masterUrl.substringBeforeLast('/') + "/"
        val pick = found.filter { it.first <= height }.maxByOrNull { it.first } ?: found.minByOrNull { it.first }!!
        val uri = pick.second
        return if (uri.startsWith("http")) uri else base + uri
    }

/**
     * Order candidates by the quality they can actually deliver: highest max rendition first,
     * and among equals the leanest bitrate. The engine orders by recency, which is not the same
     * thing - a freshly cached 480p-capable source would beat a cached 1080p one.
     */
    fun rankCandidates(candidates: List<Candidate>): List<Candidate> {
        if (candidates.size < 2) return candidates
        val scored = candidates.map { c ->
            val rends = runCatching { renditions(c.url, c.referer) }.getOrDefault(emptyList())
            val maxH = rends.maxOfOrNull { it.height } ?: 0
            val kbps = rends.filter { it.height == maxH }.maxOfOrNull { it.bitrateKbps } ?: 0
            Triple(c, maxH, kbps)
        }
        return scored.sortedWith(
            compareByDescending<Triple<Candidate, Int, Int>> { it.second }
                .thenBy { it.third }
                .thenBy { it.first.backend },
        ).map { it.first }
    }

    /**
     * Rank candidates by the ENGINE's ladder instead of fetching each master on the PLAY path.
     *
     * `rankCandidates` below is the fallback for a title the probe has never laddered: it
     * fetches every candidate's master playlist, which is exactly the round trip P2 removes.
     */
    fun rankByLadder(candidates: List<Candidate>): List<Candidate> =
        candidates.sortedWith(
            compareByDescending<Candidate> { it.variants.maxOfOrNull { v -> v.rung } ?: 0 }
                .thenByDescending { it.variants.maxOfOrNull { v -> v.kbps } ?: 0 }
                .thenBy { it.backend },
        )

    /** Full-text search across the engine's provider set. */
    fun search(query: String, cap: String? = null): List<Item> {
        val capSuffix = cap?.let { "&cap=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        val json = getJson("/v1/search?q=" + java.net.URLEncoder.encode(query, "UTF-8") + capSuffix)
        val arr = json.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<Item>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                Item(
                    tmdbId = o.optInt("tmdbId"),
                    title = o.optString("title"),
                    year = if (o.isNull("year")) null else o.optString("year"),
                    type = o.optString("type", "movie"),
                    rating = if (o.isNull("rating")) null else o.optDouble("rating"),
                    poster = if (o.isNull("poster")) null else o.optString("poster"),
                    description = if (o.isNull("description")) null else o.optString("description"),
                )
            )
        }
        return out
    }

    data class Segment(val startMs: Long, val endMs: Long)

    /** Intro/recap/outro timestamps from the engine (IntroDB-backed); null when unavailable. */
    data class Intro(
        val intro: Segment?,
        val recap: Segment?,
        val outro: Segment?,
        val noIntro: Boolean,
        val noOutro: Boolean,
    )

    fun intro(tmdbId: Int, type: String, season: Int, episode: Int): Intro? {
        val json = getJson("/v1/intro?tmdb=$tmdbId&type=$type&season=$season&episode=$episode")
        if (json.has("error")) return null
        fun segment(name: String): Segment? {
            val o = json.optJSONObject(name) ?: return null
            val start = o.optLong("startMs", -1)
            val end = o.optLong("endMs", -1)
            if (start < 0 || end <= start) return null
            return Segment(start, end)
        }
        return Intro(
            intro = segment("intro"),
            recap = segment("recap"),
            outro = segment("outro"),
            noIntro = json.optBoolean("noIntro"),
            noOutro = json.optBoolean("noOutro"),
        )
    }

    data class Candidate(
        val backend: String,
        val url: String,
        val referer: String?,
        val mimeType: String?,
        /**
         * Extra headers the source requires, verbatim from the WebView that minted the URL
         * (vidfast). Empty for engine-cached candidates, whose only need is [referer].
         */
        val headers: Map<String, String> = emptyMap(),
        /** This backend's stored ladder, so a switch target's quality is known up front. */
        val variants: List<Variant> = emptyList(),
    )

    data class Playback(
        val options: List<PlayOption>,
        val hlsUrl: String?,
        val subtitles: List<Subtitle>,
        val hlsReferer: String?,
        val hlsMimeType: String?,
        val candidates: List<Candidate>,
        /** The engine's stored ladder for the primary source (empty when never probed). */
        val variants: List<Variant> = emptyList(),
        /** Highest rung the contract can hold (floor + origin applied); null = unknown. */
        val guaranteedRung: Int? = null,
        /** Highest rung a provider DECLARED (vidsrc.sh) without a measured ladder. */
        val declaredRung: Int? = null,
        /** Origin throughput measured by the probe machine (NOT the TV's link). */
        val sourceKbps: Int? = null,
        /** Extra headers required by the primary backend's CDN (e.g. vidrock Origin). */
        val hlsHeaders: Map<String, String> = emptyMap(),
    )

    data class Subtitle(
        val lang: String,
        val label: String,
        val mimeType: String,
        val url: String,
    )

    /** One season of a series: TMDB's number, how many episodes it has, its name. */
    data class Season(val number: Int, val episodes: Int, val name: String)

    data class TvInfo(val name: String, val seasons: List<Season>)

    /**
     * Season/episode shape for the picker. TMDB metadata (not provider data), so it works even
     * when no provider has been probed for this show yet.
     */
    fun tvInfo(tmdbId: Int): TvInfo {
        val json = getJson("/v1/tv?id=$tmdbId")
        val arr = json.optJSONArray("seasons") ?: return TvInfo(json.optString("name"), emptyList())
        val out = ArrayList<Season>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val n = o.optInt("n", 0)
            if (n <= 0) continue
            out.add(Season(number = n, episodes = o.optInt("episodes", 0), name = o.optString("name")))
        }
        return TvInfo(json.optString("name"), out)
    }

    /** One episode of a season (TMDB metadata; the detail shelf renders these). */
    data class Episode(
        val number: Int,
        val name: String,
        val runtime: Int,
        val airDate: String,
        val overview: String,
        val still: String?,
    )

    data class SeasonEpisodes(val season: Int, val name: String, val episodes: List<Episode>)

    /** Episode names/runtimes for one season; the detail picker uses it. */
    fun seasonEpisodes(tmdbId: Int, season: Int): SeasonEpisodes {
        val json = getJson("/v1/season?id=$tmdbId&season=$season")
        val arr = json.optJSONArray("episodes") ?: return SeasonEpisodes(season, "", emptyList())
        val out = ArrayList<Episode>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val n = o.optInt("n", 0)
            if (n <= 0) continue
            out.add(
                Episode(
                    number = n,
                    name = o.optString("name"),
                    runtime = o.optInt("runtime", 0),
                    airDate = o.optString("airDate"),
                    overview = o.optString("overview"),
                    still = if (o.isNull("still")) null else o.optString("still"),
                ),
            )
        }
        return SeasonEpisodes(season, json.optString("name"), out)
    }

    /** Ranked play options for a title; the first playable one is what we auto-play. */
    fun playback(tmdbId: Int, type: String, season: Int = 1, episode: Int = 1): Playback {
        val json = getJson("/v1/play?id=$tmdbId&type=$type&season=$season&episode=$episode")
        val arr = json.optJSONArray("options") ?: return Playback(emptyList(), null, emptyList(), null, null, emptyList())
        val out = ArrayList<PlayOption>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                PlayOption(
                    provider = o.optString("provider"),
                    backend = if (o.isNull("backend")) null else o.optString("backend"),
                    state = o.optString("state", "unknown"),
                    playable = o.optBoolean("playable", false),
                    hlsUrl = if (o.isNull("hlsUrl")) null else o.optString("hlsUrl").ifEmpty { null },
                )
            )
        }
        val subs = ArrayList<Subtitle>()
        json.optJSONArray("subtitles")?.let { sa ->
            for (i in 0 until sa.length()) {
                val s = sa.optJSONObject(i) ?: continue
                subs.add(
                    Subtitle(
                        lang = s.optString("lang", "en"),
                        label = s.optString("label", "English"),
                        mimeType = s.optString("mimeType", "text/vtt"),
                        url = s.optString("url"),
                    )
                )
            }
        }
        val variants = ArrayList<Variant>()
        json.optJSONArray("variants")?.let { va ->
            for (i in 0 until va.length()) {
                val v = va.optJSONObject(i) ?: continue
                variants.add(
                    Variant(
                        rung = v.optInt("rung"),
                        width = v.optInt("width"),
                        height = v.optInt("height"),
                        kbps = v.optInt("kbps"),
                        codecs = v.optString("codecs"),
                        variantUrl = if (v.isNull("variantUrl")) null
                            else v.optString("variantUrl").ifEmpty { null },
                        tier = v.optString("tier", "measured"),
                    ),
                )
            }
        }
        fun intOrNull(name: String): Int? =
            if (json.isNull(name)) null else json.optInt(name).takeIf { it > 0 }
        // No blocking HEAD probe here: the old probe only caught 404s (a 404 answered in ms)
        // but let the slow 2-10 s GET body through, and attaching that URL to ExoPlayer stalled
        // HLS loading and collapsed the bandwidth meter (measured 2026-12-16 on movie 603).
        // No subtitle prefetch here: playback() is also called for every episode quality check on
        // series Detail, which queued 40 subtitle downloads for a show. PlayerScreen triggers the
        // fetch only for the episode actually about to play.
        val pb = Playback(
            options = out,
            hlsUrl = if (json.isNull("hlsUrl")) null else json.optString("hlsUrl").ifEmpty { null },
            subtitles = subs,
            hlsReferer = if (json.isNull("hlsReferer")) null else json.optString("hlsReferer").ifEmpty { null },
            hlsMimeType = if (json.isNull("hlsMimeType")) null else json.optString("hlsMimeType").ifEmpty { null },
            variants = variants,
            guaranteedRung = intOrNull("guaranteedRung"),
            declaredRung = intOrNull("declaredRung"),
            sourceKbps = intOrNull("sourceKbps"),
            hlsHeaders = parseHeaders(json.optJSONObject("headers")),
            candidates = buildList {
                json.optJSONArray("candidates")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val c = arr.optJSONObject(i) ?: continue
                        val u = c.optString("url")
                        // vidrift's resolver has been dead since 2026-12-05 (WAF 403 / 404 media).
                        // Its cached rows still surface as candidates and cost six 404 retries during
                        // startup on AFTMM, competing with the first segment.
                        if (c.optString("backend").equals("vidrift", ignoreCase = true)) continue
                        if (u.isNotEmpty()) {
                            add(
                                Candidate(
                                    backend = c.optString("backend", "unknown"),
                                    url = u,
                                    referer = if (c.isNull("referer")) null else c.optString("referer"),
                                    mimeType = if (c.isNull("mimeType")) null else c.optString("mimeType"),
                                    headers = parseHeaders(c.optJSONObject("headers")),
                                    variants = c.optJSONArray("variants")?.let { va ->
                                        (0 until va.length()).mapNotNull { vi ->
                                            val v = va.optJSONObject(vi) ?: return@mapNotNull null
                                            Variant(
                                                rung = v.optInt("rung"),
                                                width = v.optInt("width"),
                                                height = v.optInt("height"),
                                                kbps = v.optInt("kbps"),
                                                codecs = v.optString("codecs"),
                                                variantUrl = if (v.isNull("variantUrl")) null
                                                    else v.optString("variantUrl").ifEmpty { null },
                                                tier = v.optString("tier", "measured"),
                                            )
                                        }
                                    } ?: emptyList(),
                                )
                            )
                        }
                    }
                }
            },
        )
        // The engine's stored ladder is authoritative, but queue-resolved streams can arrive
        // with a playable URL and no ladder rows yet (the queue-only runner posts streams
        // before parsing masters, and Workers cannot fetch cinesrc's CDN). Probe the master
        // once on the device with a short timeout so Detail shows the real rung and PLAY
        // prefers the native cached source over a 720p device mint. Skipped when the engine
        // already returned variants or when there is no cached URL.
        if (pb.variants.isNotEmpty() || pb.hlsUrl == null) return pb
        val probe = runCatching {
            probeMaster(pb.hlsUrl, pb.hlsReferer, pb.hlsHeaders, quick = true)
        }.getOrNull() ?: return pb
        if ((probe.kind != "master" && probe.kind != "media") || probe.maxRung <= 0) return pb
        val synth = Variant(
            rung = probe.maxRung,
            width = probe.maxWidth,
            height = probe.maxHeight,
            kbps = 0,
            codecs = "",
            variantUrl = null,
            tier = "measured",
        )
        return pb.copy(
            variants = listOf(synth),
            candidates = pb.candidates.map { c ->
                if (c.url == pb.hlsUrl && c.variants.isEmpty()) c.copy(variants = listOf(synth)) else c
            },
        )
    }
}
