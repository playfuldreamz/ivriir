package com.ivriir.tv

import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicReferenceArray
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * vidfast resolution from the device itself, via the player's own JavaScript.
 *
 * Why this exists (measured 2026-12-05): vidfast's 2160p is the only 4K in this pipeline, and its
 * stream token is bound to the IP that minted it. Unlike vixsrc there is NO plain-HTTP path - a
 * full network trace of the site shows the master only appears after `_protection/v3/manifest.vfm`,
 * ~8 `section-*.vfs` fetches and a signed POST. The page HTML carries no m3u8, no media host and no
 * token. So the only way to mint on the device is to run the page's protection JS and catch the
 * request it makes.
 *
 * Three hops, of which only the last is observable:
 *   GET  /{movie|tv}/{id}[/{s}/{e}]   the player page
 *   (page runs _protection/v3)        opaque; this is the part that may not work on a TV WebView
 *   GET  <cdn>/vd/<tok>/master.m3u8   captured here via shouldInterceptRequest
 *
 * The captured request's headers matter: the CDN 403s without the page as Referer. Those headers
 * are handed to ExoPlayer verbatim rather than reconstructed, because impersonating the WebView
 * exactly is the only thing measured to work.
 *
 * THREADING: WebView is main-thread only. Everything here marshals onto the main thread itself and
 * blocks the CALLING (background) thread, so callers never need to know - and the main thread is
 * never blocked.
 */
object VidfastDirect {
    private const val HOST = "https://vidfast.vc"
    private const val TAG = "IvriirDiag"

    /**
     * A small parked WebView pool. One reused WebView per slot lets show-wide episode prefetch
     * run several mints concurrently (series Detail checks/mints every episode and season) while
     * keeping each WebView alive between mints. Each slot is still 1x1 invisible on the current
     * Activity's content root and unloaded to about:blank after capture.
     *
     * Release policy: the parked pool is destroyed when UI stops/backgrounds, on system trim or
     * activity destroy, or after [DEFAULT_IDLE_RELEASE_MS] idle. A release requested while any
     * mint is active is deferred until all active mints finish cleanup.
     */
    const val MAX_SLOTS = 3
    private const val DEFAULT_IDLE_RELEASE_MS = 30 * 60_000L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val warmViews = arrayOfNulls<WebView>(MAX_SLOTS)
    /** Which resolveAttempt currently owns each slot; stale cleanup must not clobber a newer page. */
    private val slotTokens = AtomicReferenceArray<Any?>(MAX_SLOTS)
    @Volatile
    private var anyWarm: Boolean = false
    private val activeMints = AtomicInteger(0)
    @Volatile
    private var idleReleaseMs = DEFAULT_IDLE_RELEASE_MS
    private var pendingReleaseReason: String? = null
    private val idleReleaseRunnable = Runnable {
        if (activeMints.get() == 0) releaseNow("idle_timeout")
        else pendingReleaseReason = "idle_timeout"
    }

    /** True while any parked WebView exists in this process (QA asserts Auto never warms). */
    val warmed: Boolean
        get() = anyWarm

    /** QA-only: shorten the idle timeout via `--ei webviewIdleMs` so the branch is testable fast. */
    fun setIdleReleaseMsForQa(ms: Long) {
        idleReleaseMs = ms.coerceAtLeast(1_000L)
    }

    /** Create a parked WebView in [slot] ahead of the first mint. */
    fun warm(context: android.content.Context, slot: Int = 0) {
        val s = slot.coerceIn(0, MAX_SLOTS - 1)
        mainHandler.post {
            try {
                ensureView(context, s)
                scheduleIdleRelease()
                android.util.Log.i(TAG, "vidfast warm: webview slot=$s ready (reused by the next mint)")
            } catch (e: Exception) {
                android.util.Log.w(TAG, "vidfast warm failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    /** Destroy all parked WebViews now (tests/teardown/activity destroy). */
    fun release() {
        mainHandler.post {
            pendingReleaseReason = null
            releaseNow("explicit")
        }
    }

    fun releaseIfIdle(reason: String) {
        mainHandler.post {
            if (activeMints.get() > 0) {
                pendingReleaseReason = reason
                android.util.Log.i(
                    TAG,
                    "vidfast release deferred reason=$reason active=${activeMints.get()}",
                )
                return@post
            }
            releaseNow(reason)
        }
    }

    /** Main thread only. */
    private fun scheduleIdleRelease() {
        mainHandler.removeCallbacks(idleReleaseRunnable)
        if (warmViews.any { it != null }) mainHandler.postDelayed(idleReleaseRunnable, idleReleaseMs)
    }

    /** Main thread only. */
    private fun releaseNow(reason: String) {
        mainHandler.removeCallbacks(idleReleaseRunnable)
        pendingReleaseReason = null
        var released = 0
        for (i in 0 until MAX_SLOTS) {
            slotTokens.set(i, null)
            val wv = warmViews[i] ?: continue
            warmViews[i] = null
            try {
                (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
                released += 1
            } catch (_: Exception) {
            }
        }
        anyWarm = false
        if (released > 0) {
            android.util.Log.i(TAG, "vidfast release reason=$reason (parked WebViews destroyed=$released)")
        }
    }

    /** Main thread only: return the parked WebView for [slot], creating/configuring/re-attaching it. */
    private fun ensureView(context: android.content.Context, slot: Int): WebView {
        val appContext = context.applicationContext
        val root = (context as? android.app.Activity)?.window?.decorView
            ?.findViewById<android.view.ViewGroup>(android.R.id.content)
        var wv = warmViews[slot]
        if (wv == null) {
            wv = WebView(appContext)
            wv.layoutParams = android.view.ViewGroup.LayoutParams(1, 1)
            wv.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                userAgentString = UA
                loadsImagesAutomatically = true
                blockNetworkImage = false
            }
            wv.webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onConsoleMessage(msg: android.webkit.ConsoleMessage): Boolean {
                    android.util.Log.i(TAG, "vidfast-console: ${msg.messageLevel()} ${msg.message()}")
                    return true
                }
            }
            warmViews[slot] = wv
            anyWarm = true
        }
        if (root != null && wv.parent !== root) {
            try {
                (wv.parent as? android.view.ViewGroup)?.removeView(wv)
            } catch (_: Exception) {
            }
            try {
                root.addView(wv)
                wv.visibility = android.view.View.INVISIBLE
            } catch (_: Exception) {
            }
        }
        return wv
    }

    /** A desktop-ish UA: the site serves the same player, but this avoids any mobile branch. */
    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    /** How long the protection JS gets. Desktop clears it in ~1.5 s; this box takes ~6x that. */
    const val TIMEOUT_MS = 25_000L

    /** A playlist this device may play, plus everything its CDN requires. */
    data class Stream(
        val url: String,
        val referer: String,
        val headers: Map<String, String>,
        val elapsedMs: Long,
    )

    /** What happened, so a failure says WHY rather than just "null". */
    data class Attempt(
        val stream: Stream?,
        val elapsedMs: Long,
        val stage: String,
        val detail: String = "",
        /** Earlier playlist URLs seen during the capture grace window (newest first), for probe fallback. */
        val alternatives: List<Stream> = emptyList(),
    ) {
        val ok: Boolean get() = stream != null
    }

    fun pageUrl(tmdbId: Int, type: String, season: Int = 1, episode: Int = 1): String =
        if (type == "tv") "$HOST/tv/$tmdbId/$season/$episode" else "$HOST/movie/$tmdbId"

    /**
     * Does the captured playlist parse as HLS, and what heights does it offer?
     * Proves the URL is actually usable rather than merely captured.
     */
    fun probe(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Long = TIMEOUT_MS,
        validate: Boolean = false,
    ): JSONObject {
        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) ->
            // Host/Content-Length belong to the transport; forwarding them breaks the request.
            if (!k.equals("Host", true) && !k.equals("Content-Length", true)) builder.header(k, v)
        }
        val out = JSONObject()
        try {
            client.newCall(builder.build()).execute().use { res ->
                val body = res.body?.string() ?: ""
                out.put("status", res.code)
                out.put("isPlaylist", body.trimStart().startsWith("#EXTM3U"))
                val pairs = Regex("RESOLUTION=(\\d+)x(\\d+)").findAll(body)
                    .mapNotNull { m ->
                        val w = m.groupValues.getOrNull(1)?.toIntOrNull()
                        val h = m.groupValues.getOrNull(2)?.toIntOrNull()
                        if (w != null && h != null) w to h else null
                    }
                    .distinct().toList()
                val heights = pairs.map { it.second }.distinct().sorted()
                val rungs = pairs.map { (w, h) -> PlaybackPolicy.standardRung(w, h) ?: h }
                    .distinct().sorted()
                out.put("heights", heights.joinToString(","))
                out.put("rungs", rungs.joinToString(","))
                out.put("has2160", rungs.any { it >= 2160 })
                out.put("bytes", body.length)
                out.put("variants", Regex("#EXT-X-STREAM-INF").findAll(body).count())
                out.put("segments", Regex("#EXTINF").findAll(body).count())
                val tags = body.lineSequence()
                    .filter { it.startsWith("#EXT") && !it.contains("URI=\"http", ignoreCase = true) }
                    .take(8)
                    .joinToString("|")
                    .take(220)
                out.put("tags", tags)
                val firstSegRaw = body.lineSequence()
                    .map { it.trim() }
                    .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                val firstSeg = firstSegRaw?.substringBefore('?')?.takeLast(70) ?: ""
                out.put("firstSeg", firstSeg)
                if (rungs.isEmpty() && body.trimStart().startsWith("#EXTM3U")) {
                    // Single-rendition captures (no RESOLUTION master): measure the real height from
                    // the first MPEG-TS video segment's H.264 SPS so the tile/prewarm is truthful.
                    val segLines = body.lineSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .take(4)
                        .toList()
                    var diagDone = false
                    for (segRaw in segLines) {
                        val segUrl = runCatching {
                            java.net.URI(url).resolve(segRaw).toString()
                        }.getOrNull() ?: continue
                        val got = runCatching {
                            val segReq = builder.build().newBuilder()
                                .url(segUrl)
                                .header("Range", "bytes=0-65535")
                                .build()
                            client.newCall(segReq).execute().use { sr ->
                                val bytes = sr.body?.bytes() ?: ByteArray(0)
                                if (!diagDone) {
                                    diagDone = true
                                    out.put("firstSegStatus", sr.code)
                                    out.put("firstSegType", sr.header("Content-Type") ?: "")
                                    out.put("firstSegLen", sr.body?.contentLength() ?: -1L)
                                    out.put("firstSegGot", bytes.size)
                                    out.put("firstSegHex", bytes.take(32).joinToString("") { "%02x".format(it) })
                                }
                                bytes
                            }
                        }.getOrNull() ?: continue
                        if (got.isEmpty()) continue
                        val dims = AvcSps.parseTsDimensions(got)
                        if (dims != null) {
                            val rung = PlaybackPolicy.standardRung(dims.first, dims.second) ?: dims.second
                            out.put("detected", "${dims.first}x${dims.second}")
                            out.put("heights", dims.second.toString())
                            out.put("rungs", rung.toString())
                            out.put("has2160", rung >= 2160)
                            break
                        }
                    }
                }
                if (validate && res.code == 200 && body.trimStart().startsWith("#EXTM3U")) {
                    // Validate that the playlist's actual media is reachable before offering the
                    // mint. A vidfast master can answer 200 while its segment host returns 503
                    // (measured 2026-12-17: sun2.warmsquare.top media 503 -> ~20 s watchdog
                    // failover). Resolve one level of variant playlist, then range-fetch the
                    // first segment; non-200/206 or an empty body marks the candidate unhealthy.
                    try {
                        var mediaUrl = url
                        var mediaBody = body
                        if (body.contains("#EXT-X-STREAM-INF")) {
                            val variantRaw = body.lineSequence()
                                .map { it.trim() }
                                .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                            if (variantRaw != null) {
                                val vUrl = java.net.URI(url).resolve(variantRaw).toString()
                                val vReq = builder.build().newBuilder().url(vUrl).build()
                                client.newCall(vReq).execute().use { vr ->
                                    val vBody = vr.body?.string() ?: ""
                                    if (vr.code == 200 && vBody.contains("#EXTINF")) {
                                        mediaUrl = vUrl
                                        mediaBody = vBody
                                    } else {
                                        out.put("segmentStatus", vr.code)
                                        out.put("segmentBytes", 0)
                                    }
                                }
                            }
                        }
                        if (!out.has("segmentStatus")) {
                            val segRaw = mediaBody.lineSequence()
                                .map { it.trim() }
                                .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                            if (segRaw != null) {
                                val segUrl = java.net.URI(mediaUrl).resolve(segRaw).toString()
                                val segReq = builder.build().newBuilder()
                                    .url(segUrl)
                                    .header("Range", "bytes=0-65535")
                                    .build()
                                client.newCall(segReq).execute().use { sr ->
                                    val bytes = sr.body?.bytes() ?: ByteArray(0)
                                    out.put("segmentStatus", sr.code)
                                    out.put("segmentBytes", bytes.size)
                                }
                            } else {
                                out.put("segmentStatus", 0)
                                out.put("segmentBytes", 0)
                            }
                        }
                    } catch (e: Exception) {
                        out.put("segmentStatus", 0)
                        out.put("segmentBytes", 0)
                        out.put("segmentError", e.javaClass.simpleName + ": " + (e.message ?: ""))
                    }
                }
            }
        } catch (e: Exception) {
            out.put("error", e.javaClass.simpleName + ": " + (e.message ?: ""))
        }
        return out
    }

    /**
     * Convenience for callers that only want a URL: null when nothing was captured.
     * Runs off the main thread internally, so it is safe to call from a coroutine on IO.
     */
    fun resolve(
        context: android.content.Context,
        tmdbId: Int,
        type: String,
        season: Int = 1,
        episode: Int = 1,
        timeoutMs: Long = TIMEOUT_MS,
        slot: Int = 0,
        onStage: (String) -> Unit = {},
    ): Stream? = resolveAttempt(context, tmdbId, type, season, episode, timeoutMs, onStage, slot = slot).stream

    /**
     * Drive a real WebView to mint, capturing the first media playlist it requests.
     *
     * Safe to call from any thread: the WebView work is posted to the main thread and this blocks
     * the caller until it finishes. Returns an [Attempt] that always explains itself.
     */
    fun resolveAttempt(
        context: android.content.Context,
        tmdbId: Int,
        type: String,
        season: Int = 1,
        episode: Int = 1,
        timeoutMs: Long = TIMEOUT_MS,
        onStage: (String) -> Unit = {},
        /** Cooperative cancellation: polled while waiting so a superseded mint frees the WebView. */
        cancel: () -> Boolean = { false },
        /** Which parked WebView slot this mint may use (0..MAX_SLOTS-1). */
        slot: Int = 0,
    ): Attempt {
        val slotIndex = slot.coerceIn(0, MAX_SLOTS - 1)
        val page = pageUrl(tmdbId, type, season, episode)
        val started = System.currentTimeMillis()
        // The budget below covers the MINT, not the WebView's cold start. Measured 2026-12-05:
        // constructing the first WebView takes ~20 s on a box whose WebView renderer had been
        // reaped ("Killing com.amazon.webview.chromium:webview_service ... empty"), which consumed
        // the whole 20 s timeout and the page never got to run its protection JS. The clock now
        // starts when the page begins loading.
        val budgetFrom = AtomicLong(0L)
        val latch = CountDownLatch(1)
        val found = AtomicReference<Stream?>(null)
        val candidates = CopyOnWriteArrayList<Stream>()
        val lastUrl = AtomicReference("")
        val sawProtection = AtomicBoolean(false)
        val sawPage = AtomicBoolean(false)
        val stage = AtomicReference("init")
        val main = Handler(Looper.getMainLooper())
        val webRef = AtomicReference<WebView?>(null)

        fun elapsed() = System.currentTimeMillis() - started
        fun note(s: String) { stage.set(s); onStage(s) }
        // Remaining budget: the full timeout until the page starts loading, then the real budget.
        fun remaining(): Long {
            val mark: Long = budgetFrom.get()
            if (mark == 0L) return timeoutMs
            val spent: Long = System.currentTimeMillis() - mark
            return (timeoutMs - spent).coerceAtLeast(0L)
        }

        activeMints.incrementAndGet()
        val token = Any()
        // Drive the parked (reused) WebView on the main thread.
        main.post {
            try {
                // A job dropped before its page starts must not load anything (it would leave a
                // stale page competing with the replacement mint on this same slot).
                if (cancel()) {
                    note("cancelled-before-load")
                    latch.countDown()
                    return@post
                }
                mainHandler.removeCallbacks(idleReleaseRunnable)
                slotTokens.set(slotIndex, token)
                val wv = ensureView(context, slotIndex)
                webRef.set(wv)
                // Stop anything still running from the previous mint before swapping the client.
                try { wv.stopLoading() } catch (_: Exception) { }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse? {
                        try {
                            val url = request.url.toString()
                            val short = url.substringBefore('?')
                            if (short.length < 160) android.util.Log.i(TAG, "vidfast-req: $short")
                            if (url.contains("/_protection/")) sawProtection.set(true)
                            // Ignore a stale playlist request arriving from the previous page in a
                            // reused slot before this attempt's page has even started loading.
                            if (isMediaPlaylist(url) && sawPage.get()) {
                                lastUrl.set(url)
                                // Copy the EXACT headers the WebView sent. Reconstructing them is
                                // what produces 403s: the CDN checks Referer and Origin together.
                                val headers = LinkedHashMap<String, String>()
                                request.requestHeaders.forEach { (k, v) -> headers[k] = v }
                                val referer = headers.entries
                                    .firstOrNull { it.key.equals("Referer", true) }
                                    ?.value ?: page
                                val st = Stream(url, referer, headers, elapsed())
                                candidates.add(st)
                                // Keep the LAST playlist URL: the page itself retries a failed
                                // upstream host immediately (measured 2026-12-17: sun1 500 ->
                                // sun2 200 within 4 ms), so the first URL is not always the good one.
                                found.set(st)
                                latch.countDown()
                            }
                        } catch (_: Exception) { }
                        // Never substitute the body: the player must see the real response or its
                        // protection layer fails and the master never arrives.
                        return null
                    }

                    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                        sawPage.set(true)
                        note("page")
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        note("loaded")
                        // Many of these players wait for a gesture before requesting media.
                        view.evaluateJavascript(
                            """
                            (function(){
                              try {
                                var v = document.querySelector('video');
                                if (v) { v.muted = true; v.autoplay = true; try { v.play(); } catch(e){} }
                                var sels = ['button','[class*=play]','[id*=play]','.vjs-big-play-button','video'];
                                for (var i=0;i<sels.length;i++){
                                  var el = document.querySelector(sels[i]);
                                  if (el) { try { el.click(); } catch(e){} }
                                }
                              } catch(e){}
                            })();
                            """.trimIndent(),
                            null,
                        )
                    }

                    override fun onReceivedError(
                        view: WebView,
                        request: WebResourceRequest,
                        error: android.webkit.WebResourceError,
                    ) {
                        if (request.isForMainFrame) {
                            note("page-error: ${error.errorCode} ${error.description}")
                        }
                    }
                }

                note("loading")
                budgetFrom.set(System.currentTimeMillis())
                wv.loadUrl(page)
            } catch (e: Exception) {
                note("webview-error: ${e.javaClass.simpleName}: ${e.message}")
                latch.countDown()
            }
        }

        // Block the CALLER (never the main thread) until captured or timed out. The WebView's own
        // construction can take ~20 s on a cold renderer; that wait must not eat the mint budget,
        // so keep re-checking `remaining()` rather than awaiting one fixed deadline.
        var captured = false
        var cancelled = false
        try {
            while (true) {
                if (cancel()) { cancelled = true; break }
                val left = remaining()
                if (left <= 0L) break
                // Poll in 250 ms slices: `remaining()` only starts moving once the page loads.
                if (latch.await(minOf(left, 250L), TimeUnit.MILLISECONDS)) { captured = true; break }
                if (budgetFrom.get() == 0L) continue
            }
        } catch (_: InterruptedException) {
            captured = false
        }
        // Let the page finish its own immediate retry when the first upstream host returns 500
        // (measured 2026-12-17: vidfast waits 1000 ms, then requests the alternate sun1/sun2 host).
        // Without this window we unloaded the WebView on the failed first URL and reported
        // probe_no_rungs for a stream the page was about to retry successfully.
        if (captured && candidates.isNotEmpty()) runCatching { Thread.sleep(1600L) }

        // Park the WebView instead of destroying it: the next mint reuses the same instance and its
        // already-warmed Chromium process/network cache. UNLOAD the page though: leaving it loaded
        // let the site's player keep streaming video in the background (measured 2026-12-15: a
        // previous mint kept fetching seg-79..88 every 6 s). about:blank stops JS/media while the
        // WebView instance (and its HTTP cache) stays warm for the next mint. A lifecycle/trim
        // release that arrived during this mint runs here, after the capture is finished.
        main.post {
            try {
                val wv = webRef.get()
                // Only clean up if THIS attempt still owns the slot. A preempted job returns
                // ~250 ms before the replacement worker posts its load; without this token the
                // old job's stopLoading/about:blank raced and clobbered the replacement page
                // (measured 2026-12-16: play mint for From S3E4 loaded then never fetched
                // _protection/v3 and timed out; vixsrc 720 fallback).
                if (wv != null && pendingReleaseReason == null && slotTokens.get(slotIndex) === token) {
                    try { wv.stopLoading() } catch (_: Exception) { }
                    try { wv.loadUrl("about:blank") } catch (_: Exception) { }
                }
            } catch (_: Exception) {
            } finally {
                val remaining = activeMints.decrementAndGet()
                if (remaining <= 0) {
                    val pending = pendingReleaseReason
                    if (pending != null) releaseNow(pending)
                    else if (warmViews.any { it != null }) scheduleIdleRelease()
                }
            }
        }

        val seen = candidates.toList()
        val primary = seen.lastOrNull() ?: found.get()
        if (cancelled) {
            return Attempt(null, elapsed(), "cancelled", "superseded by a newer mint")
        }
        if (!captured || primary == null) {
            val why = when {
                !sawPage.get() -> "page never started (network or WebView blocked)"
                !sawProtection.get() -> "page loaded but never fetched _protection/v3 (JS blocked or site changed)"
                lastUrl.get().isNotEmpty() -> "saw media but not a playlist: ${lastUrl.get()}"
                else -> "no media request within ${timeoutMs}ms (stage=${stage.get()})"
            }
            return Attempt(null, elapsed(), stage.get(), why)
        }
        return Attempt(
            stream = primary,
            elapsedMs = elapsed(),
            stage = "captured",
            alternatives = seen.dropLast(1).reversed(),
        )
    }

    /**
     * The tallest video rendition in a master playlist, or 0 when it cannot be read.
     * Used by QA to pin the top rendition (the app's Auto path deliberately caps lower).
     */
    fun topHeight(url: String, headers: Map<String, String>): Int {
        val probe = probe(url, headers)
        val heights = probe.optString("heights", "")
        return heights.split(',').mapNotNull { it.trim().toIntOrNull() }.maxOrNull() ?: 0
    }

    /**
     * The top rendition as a normalized rung (2160/1440/1080/720/480), using WIDTH when the
     * master is a cinema aspect: 3840x1600 and 3840x2076 are 2160-class, 1920x802 is 1080-class.
     * Height-only `rawTop >= 1800 -> 2160` left Spider-Man (top height 1600) as 1600, which then
     * clamped a 2160 vidfast request down to 1440 and picked a 720 rendition (measured 2026-12-16).
     */
    fun topRung(url: String, headers: Map<String, String>): Int {
        val probe = probe(url, headers)
        val rungs = probe.optString("rungs", "")
        return rungs.split(',').mapNotNull { it.trim().toIntOrNull() }.maxOrNull() ?: 0
    }

    /**
     * A master or variant playlist. Deliberately excludes the `.vfm`/`.vfs` protection blobs and
     * anything under `/_protection/`: those are the player's internals, not playable media.
     */
    private fun isMediaPlaylist(url: String): Boolean {
        if (url.contains("_protection", true)) return false
        val path = url.substringBefore('?').lowercase()
        if (path.endsWith(".vfm") || path.endsWith(".vfs")) return false
        return path.endsWith(".m3u8") || path.endsWith(".mpd")
    }
}
