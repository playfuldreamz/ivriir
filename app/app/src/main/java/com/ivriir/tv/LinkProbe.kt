package com.ivriir.tv

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Measures the actual link throughput this device gets for the stream about to play.
 *
 * Why this exists: the AFTMM's WiFi PHY reports 702-780 Mbps and RSSI -56 dBm while sustained LAN
 * TCP is only 3.2-3.7 Mbps and the driver logs 5-18% TX retry/fail rates. Assuming the negotiated
 * link speed (or forcing the highest rendition on a vidfast source) made every cold 4K open
 * rebuffer forever. This probe reads a small first chunk (128 KiB) of a 720p media segment with
 * the exact captured headers, and reports the real delivered Mbps before the player picks its
 * initial track.
 *
 * The probe is deliberately tiny (one ranged read) and bounded (~2.5 s worst case) so it adds no
 * noticeable startup delay on a healthy link and never blocks the player indefinitely.
 */
object LinkProbe {
    private const val TAG = "IvriirDiag"
    private const val SAMPLE_BYTES = 256 * 1024
    private const val TIMEOUT_MS = 3_000L

    data class Sample(
        val mbps: Double,
        val bytes: Long,
        val ms: Long,
        val host: String,
        val variantHeight: Int,
        val status: Int,
        val ttfbMs: Long = 0L,
        /** Highest normalized rung the master offers (0 when it was a bare media playlist). */
        val topRung: Int = 0,
        /** Normalized rung -> declared bandwidth kbps, from the same master. */
        val kbpsByRung: Map<Int, Int> = emptyMap(),
    )

    private val UA =
        "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    /** A short-timeout client sharing the main connection pool (so no new pool/threads per probe). */
    private val probeClient: OkHttpClient by lazy {
        HttpEngine.client.newBuilder()
            .connectTimeout(1_500, TimeUnit.MILLISECONDS)
            .readTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(TIMEOUT_MS + 500, TimeUnit.MILLISECONDS)
            .build()
    }

    /**
     * Probe [masterUrl] with the same Referer / extra headers playback uses. Blocking: call on IO.
     * Returns null when no playlist/segment could be read at all.
     */
    fun probe(
        masterUrl: String,
        referer: String?,
        headers: Map<String, String> = emptyMap(),
    ): Sample? {
        val started = System.currentTimeMillis()
        return try {
            val host = runCatching { URI(masterUrl).host }.getOrNull() ?: "?"
            val master = getText(masterUrl, referer, headers) ?: return null
            // Master or already a media playlist.
            var mediaUrl = masterUrl
            var mediaBody = master
            var variantHeight = 0
            var topRung = 0
            var kbpsByRung: Map<Int, Int> = emptyMap()
            if (master.contains("#EXT-X-STREAM-INF")) {
                val variants = parseVariants(master, masterUrl)
                if (variants.isEmpty()) return null
                // Prefer a <=720p variant (cheap, usually edge-warm); else the lowest.
                val pick = variants.filter { it.height in 1..720 }.maxByOrNull { it.height }
                    ?: variants.minByOrNull { it.height }
                    ?: return null
                variantHeight = pick.height
                mediaUrl = pick.url
                mediaBody = getText(mediaUrl, referer, headers) ?: return null
                val map = HashMap<Int, Int>()
                variants.forEach { v ->
                    val rung = PlaybackPolicy.standardRung(v.width, v.height) ?: v.height
                    if (rung > 0 && v.kbps > 0) map[rung] = maxOf(map[rung] ?: 0, v.kbps)
                }
                kbpsByRung = map
                topRung = map.keys.maxOrNull() ?: 0
            }
            val segment = mediaBody.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                ?: return null
            val segmentUrl = resolve(mediaUrl, segment) ?: return null

            val req = Request.Builder()
                .url(segmentUrl)
                .header("User-Agent", UA)
                .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
                .apply {
                    headers.forEach { (k, v) ->
                        if (!k.equals("Host", true) && !k.equals("Content-Length", true)) header(k, v)
                    }
                }
                .header("Range", "bytes=0-${SAMPLE_BYTES - 1}")
                .build()
            val t0 = System.nanoTime()
            var firstChunkAt = 0L
            var status = -1
            var total = 0L
            probeClient.newCall(req).execute().use { res ->
                status = res.code
                if (!res.isSuccessful) return null
                val body = res.body ?: return null
                val input = body.byteStream()
                val buf = ByteArray(16 * 1024)
                while (total < SAMPLE_BYTES) {
                    val want = minOf(buf.size.toLong(), SAMPLE_BYTES - total).toInt()
                    val n = input.read(buf, 0, want)
                    if (n < 0) break
                    if (firstChunkAt == 0L) firstChunkAt = System.nanoTime()
                    total += n
                }
            }
            val endNs = System.nanoTime()
            val totalMs = ((endNs - t0) / 1_000_000L).coerceAtLeast(1L)
            if (total <= 0L) return null
            val ttfbMs = if (firstChunkAt > 0L) ((firstChunkAt - t0) / 1_000_000L).coerceAtLeast(0L) else totalMs
            // Measure the sustained BODY rate after the first chunk arrives. Including one cold
            // TTFB (~0.8 s measured on the TV) made 256 KiB at 4 Mbps look like 1.1 Mbps and
            // wrongly opened at 480p.
            val bodyMs = if (firstChunkAt > 0L) {
                ((endNs - firstChunkAt) / 1_000_000L).coerceAtLeast(1L)
            } else totalMs
            val mbps = total * 8.0 / (bodyMs * 1000.0)
            val sample = Sample(
                mbps = mbps,
                bytes = total,
                ms = totalMs,
                host = host,
                variantHeight = variantHeight,
                status = status,
                ttfbMs = ttfbMs,
                topRung = topRung,
                kbpsByRung = kbpsByRung,
            )
            Log.i(
                TAG,
                "netprobe host=$host variant=${variantHeight}p bytes=$total totalMs=$totalMs " +
                    "ttfbMs=$ttfbMs bodyMs=$bodyMs mbps=${"%.2f".format(mbps)} status=$status " +
                    "top=${topRung}p rungs=${kbpsByRung.keys.sortedDescending()} " +
                    "sustainable=${QualityMenuPolicy.sustainableRung(mbps, 2160, kbpsByRung)}p",
            )
            sample
        } catch (e: Exception) {
            Log.w(TAG, "netprobe failed ${e.javaClass.simpleName}: ${e.message?.take(100)}")
            null
        }
    }

    private data class Variant(val width: Int, val height: Int, val kbps: Int, val url: String)

    private fun parseVariants(master: String, baseUrl: String): List<Variant> {
        val out = ArrayList<Variant>()
        var pending: Triple<Int, Int, Int>? = null
        for (raw in master.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val res = Regex("RESOLUTION=(\\d+)x(\\d+)").find(line)
                val w = res?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val h = res?.groupValues?.get(2)?.toIntOrNull() ?: 0
                val bw = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                pending = Triple(w, h, (bw / 1000L).toInt())
            } else if (pending != null && line.isNotEmpty() && !line.startsWith("#")) {
                val (w, h, kbps) = pending!!
                resolve(baseUrl, line)?.let { out.add(Variant(w, h, kbps, it)) }
                pending = null
            }
        }
        return out
    }

    private fun getText(url: String, referer: String?, headers: Map<String, String>): String? {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .apply { if (!referer.isNullOrEmpty()) header("Referer", referer) }
            .apply {
                headers.forEach { (k, v) ->
                    if (!k.equals("Host", true) && !k.equals("Content-Length", true)) header(k, v)
                }
            }
            .build()
        return probeClient.newCall(req).execute().use { res ->
            if (!res.isSuccessful) null else res.body?.string()
        }
    }

    private fun resolve(base: String, ref: String): String? =
        runCatching { URI(base).resolve(ref).toString() }.getOrNull()
}
