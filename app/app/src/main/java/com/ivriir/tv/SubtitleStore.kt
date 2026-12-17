package com.ivriir.tv

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Local subtitle cache.
 *
 * Why this exists: the engine's vidrift subtitle endpoint answers a 50-130 KB WebVTT file in
 * 2-10 s on the TV (measured 2026-12-16: movie 603 took 4.18 s for 84 KB; series S3E9 took
 * 1.98 s). Attaching those URLs directly to ExoPlayer's MediaItem caused two coupled failures:
 *
 *  1. Media3 1.5.1 merges side-loaded subtitles into the same MediaPeriod as the HLS stream;
 *     MergingMediaPeriod.isLoading() is true while the subtitle source loads, so ExoPlayer stops
 *     asking the HLS source to load the next video segment until the subtitle finishes (even a
 *     local file source stalled the HLS loader for 3-4 s on AFTMM and the emulator). Movie 603
 *     drained its 7.3 s buffer and rebuffered.
 *  2. The slow subtitle read fed DefaultBandwidthMeter through the shared TransferListener. The
 *     only network sample was 84 KB / 4.18 s = 0.16 Mbps, so the meter collapsed from the seeded
 *     72.3 Mbps to 187 kbps and ABR dropped 1080p -> 720p immediately.
 *
 * Solution: fetch the subtitle text into a persistent local file in the background when playback
 * is resolved, parse the cues, and render them as a Compose overlay in the player. ExoPlayer no
 * longer receives side-loaded subtitle configurations at all: no merged MediaPeriod, no stall,
 * no bandwidth-meter corruption. PLAY never waits: if the file is ready its cues are attached,
 * otherwise the overlay is simply absent and the background fetch leaves it ready for the next
 * playback.
 */
object SubtitleStore {
    private const val TAG = "IvriirDiag"
    private const val MAX_FILES = 80
    private const val UA =
        "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    data class Cue(val startMs: Long, val endMs: Long, val text: String)

    data class LocalSubtitle(
        val lang: String,
        val label: String,
        val url: String,
        val cues: List<Cue>,
    )

    @Volatile
    private var appContext: Context? = null
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val parsed = ConcurrentHashMap<String, List<Cue>>()
    private val io = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "subtitle-store").apply { isDaemon = true }
    }
    private val client by lazy {
        HttpEngine.client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
    }

    fun install(context: Context) {
        appContext = context.applicationContext
    }

    private fun dir(context: Context): File =
        File(context.filesDir, "subtitles").apply { if (!exists()) mkdirs() }

    internal fun nameFor(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) } + ".sub"
    }

    fun cachedFile(context: Context, url: String): File? {
        if (!url.startsWith("http", ignoreCase = true)) return null
        val f = File(dir(context), nameFor(url))
        return if (f.isFile && f.length() > 0L) f else null
    }

    /** Start (or reuse) a background fetch for every remote subtitle URL. Never blocks. */
    fun prefetchAsync(subtitles: List<EngineApi.Subtitle>) {
        val ctx = appContext ?: return
        for (s in subtitles) {
            val url = s.url
            if (!url.startsWith("http", ignoreCase = true)) continue
            if (cachedFile(ctx, url) != null) continue
            if (!running.add(url)) continue
            io.submit {
                try {
                    val started = SystemClock.elapsedRealtime()
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", UA)
                        .header("Referer", "https://embed.vidrift.net/")
                        .build()
                    client.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) {
                            Log.i(TAG, "subtitle fetch failed host=${hostOf(url)} status=${res.code}")
                            return@submit
                        }
                        val body = res.body ?: return@submit
                        val target = File(dir(ctx), nameFor(url))
                        val tmp = File(dir(ctx), nameFor(url) + ".part")
                        body.byteStream().use { input ->
                            tmp.outputStream().use { out -> input.copyTo(out, 16 * 1024) }
                        }
                        if (tmp.length() <= 0L) {
                            tmp.delete()
                            Log.i(TAG, "subtitle fetch failed host=${hostOf(url)} empty=1")
                            return@submit
                        }
                        if (!tmp.renameTo(target)) {
                            tmp.delete()
                            Log.i(TAG, "subtitle fetch failed host=${hostOf(url)} rename=1")
                            return@submit
                        }
                        prune(dir(ctx))
                        Log.i(
                            TAG,
                            "subtitle cached host=${hostOf(url)} bytes=${target.length()} " +
                                "ms=${SystemClock.elapsedRealtime() - started}",
                        )
                    }
                } catch (e: Exception) {
                    Log.i(
                        TAG,
                        "subtitle fetch failed host=${hostOf(url)} " +
                            "err=${e.javaClass.simpleName}: ${e.message?.take(80)}",
                    )
                } finally {
                    running.remove(url)
                }
            }
        }
    }

    /**
     * Return local subtitles already cached when the player opens, parsed into cues.
     * Missing URLs are started in the background and omitted for this attempt (never block PLAY).
     */
    fun resolveLocal(context: Context, subtitles: List<EngineApi.Subtitle>): List<LocalSubtitle> {
        prefetchAsync(subtitles)
        val out = ArrayList<LocalSubtitle>(subtitles.size)
        for (s in subtitles) {
            if (!s.url.startsWith("http", ignoreCase = true)) continue
            val f = cachedFile(context, s.url) ?: continue
            val cues = parsed[s.url] ?: runCatching {
                parseCues(f.readText(Charsets.UTF_8))
            }.getOrNull()?.also { parsed[s.url] = it } ?: continue
            if (cues.isNotEmpty()) {
                out.add(LocalSubtitle(s.lang, s.label, s.url, cues))
            }
        }
        return out
    }

    /** The cue text visible at [positionMs], or null. Pure so it can be unit tested. */
    fun textAt(cues: List<Cue>, positionMs: Long): String? {
        var first = -1
        var last = -1
        for (i in cues.indices) {
            val c = cues[i]
            if (c.startMs <= positionMs && positionMs < c.endMs) {
                if (first < 0) first = i
                last = i
            }
        }
        if (first < 0) return null
        return cues.subList(first, last + 1).joinToString("\n") { it.text }
    }

    private fun timestampMs(raw: String): Long? {
        val m = Regex("^(?:(\\d+):)?(\\d{1,2}):(\\d{2})[.,](\\d{1,3})$").matchEntire(raw.trim()) ?: return null
        val h = m.groupValues[1].ifEmpty { "0" }.toLongOrNull() ?: return null
        val min = m.groupValues[2].toLongOrNull() ?: return null
        val sec = m.groupValues[3].toLongOrNull() ?: return null
        val ms = m.groupValues[4].padEnd(3, '0').toLongOrNull() ?: return null
        return ((h * 60 + min) * 60 + sec) * 1000 + ms
    }

    private fun cleanCueText(raw: String): String {
        var t = raw.replace(Regex("<[^>]+>"), "")
        val entities = mapOf(
            "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"",
            "&#39;" to "'", "&apos;" to "'", "&nbsp;" to " ",
            "&lrm;" to "", "&rlm;" to "",
        )
        for ((k, v) in entities) t = t.replace(k, v)
        return t.replace(Regex("&#(\\d+);")) { m ->
            val code = m.groupValues[1].toIntOrNull()
            if (code != null) String(Character.toChars(code)) else m.value
        }.lines().joinToString("\n") { it.trim() }.trim()
    }

    /**
     * Parse WebVTT (and SubRip) text into sorted cues. Pure so it can be unit tested.
     * Cue settings after the end timestamp (position/align/...) and markup tags are dropped.
     */
    fun parseCues(body: String): List<Cue> {
        val out = ArrayList<Cue>()
        val blocks = body.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n\\s*\n"))
        for (block in blocks) {
            val lines = block.lines()
            val arrowIdx = lines.indexOfFirst { it.contains("-->") }
            if (arrowIdx < 0) continue
            val timing = lines[arrowIdx]
            val parts = timing.split("-->")
            if (parts.size < 2) continue
            val start = timestampMs(parts[0]) ?: continue
            val endToken = parts[1].trim().split(Regex("\\s+")).firstOrNull() ?: continue
            val end = timestampMs(endToken) ?: continue
            if (end <= start) continue
            val text = cleanCueText(lines.drop(arrowIdx + 1).joinToString("\n"))
            if (text.isNotBlank()) out.add(Cue(start, end, text))
        }
        out.sortBy { it.startMs }
        return out
    }

    private fun prune(dir: File) {
        synchronized(this) {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".sub") } ?: return
            if (files.size <= MAX_FILES) return
            files.sortedBy { it.lastModified() }
                .take(files.size - MAX_FILES)
                .forEach { it.delete() }
        }
    }

    private fun hostOf(url: String): String =
        runCatching { Uri.parse(url).host }.getOrNull() ?: "?"
}
