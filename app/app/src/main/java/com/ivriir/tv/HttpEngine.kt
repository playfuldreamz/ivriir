package com.ivriir.tv

import android.util.Log
import okhttp3.ConnectionPool
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Shared HTTP transport for media segments, with phase-level timing.
 *
 * Why this exists: the 1080p stalls were per-segment fetches of 13.8-17.2 s interleaved with
 * 60-100 ms ones. That is bimodal, and the usual causes are (a) a pooled socket that went stale
 * during the loader's idle window and hangs on first write, (b) sitting out the connect timeout on
 * an IPv6 or dead edge address, or (c) the CDN doing an origin pull for a cold segment. Guessing
 * between them is expensive, so every slow call logs dns/connect/ttfb/body time plus the CDN's
 * cache headers. Media3's DefaultHttpDataSource uses HttpURLConnection and exposes none of this,
 * nor any way to control the connection pool.
 */
object HttpEngine {
    private const val TAG = "IvriirDiag"

    /** A segment fetch slower than this gets a full phase breakdown. */
    private const val SLOW_MS = 1_500L

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // Fail off a dead route in 3 s instead of hanging on the default 10 s.
            .connectTimeout(3, TimeUnit.SECONDS)
            // MEASURED: every slow 1080p segment is cf=MISS (Cloudflare origin pull) with a
            // TTFB of 6-10 s and a fast body. Aborting early does NOT warm the edge - a partial
            // pull leaves the object uncached, so the retry MISSes again and the loop stalls
            // (measured: 6 s timeout -> 3 rebuffers, 3 aborted pulls). Let the pull finish:
            // a 25 s read timeout covers the worst observed total (23.7 s).
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            // CDNs and home NAT drop idle TCP state after 10-30 s, but OkHttp keeps idle sockets
            // for 5 minutes by default - so after the loader's idle window it can write onto a
            // half-open socket and stall. Evict at 20 s instead.
            .connectionPool(ConnectionPool(5, 20, TimeUnit.SECONDS))
            // HTTP/2 keep-alive: detects dead connections promptly instead of on first use.
            .pingInterval(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .eventListenerFactory { call -> TimingListener(call.request().url.host) }
            .build()
    }

    private class TimingListener(private val host: String) : EventListener() {
        private val start = System.nanoTime()
        private var dnsStart = 0L
        private var connectStart = 0L
        private var connectEnd = 0L
        private var requestEnd = 0L
        private var ttfb = 0L
        private var addr: InetAddress? = null
        private var reused: Boolean? = null

        private fun ms(from: Long): Long =
            if (from == 0L) -1 else (System.nanoTime() - from) / 1_000_000

        override fun dnsStart(call: okhttp3.Call, domainName: String) {
            dnsStart = System.nanoTime()
        }

        override fun dnsEnd(call: okhttp3.Call, domainName: String, inetAddressList: List<InetAddress>) {
            addr = inetAddressList.firstOrNull()
        }

        override fun connectionAcquired(call: okhttp3.Call, connection: okhttp3.Connection) {
            // A reused connection never fires connectStart; recording it distinguishes
            // "stale pooled socket" from "fresh connection, slow server".
            reused = connection.route() != null
        }

        override fun connectStart(call: okhttp3.Call, inetSocketAddress: java.net.InetSocketAddress, proxy: java.net.Proxy) {
            connectStart = System.nanoTime()
            reused = false
        }

        override fun connectEnd(call: okhttp3.Call, inetSocketAddress: java.net.InetSocketAddress, proxy: java.net.Proxy, protocol: okhttp3.Protocol?) {
            connectEnd = System.nanoTime()
        }

        override fun requestHeadersEnd(call: okhttp3.Call, request: okhttp3.Request) {
            requestEnd = System.nanoTime()
        }

        override fun responseHeadersStart(call: okhttp3.Call) {
            ttfb = System.nanoTime()
        }

        private var status = -1
        private var bytes = -1L
        private var cf = "-"
        private var age = "-"
        private var server = "-"
        private var ray = "-"

        override fun responseHeadersEnd(call: Call, response: Response) {
            status = response.code
            bytes = response.body?.contentLength() ?: -1L
            cf = response.header("cf-cache-status") ?: "-"
            age = response.header("age") ?: "-"
            server = response.header("server") ?: "-"
            ray = response.header("cf-ray") ?: "-"
        }

        override fun responseBodyEnd(call: Call, byteCount: Long) {
            if (byteCount > 0) bytes = byteCount
        }

        override fun callEnd(call: Call) {
            if (call.isCanceled()) return
            val total = ms(start)
            if (total < SLOW_MS) return
            val connectMs = if (connectStart == 0L) -1 else (connectEnd - connectStart) / 1_000_000
            val ttfbMs = if (ttfb == 0L || requestEnd == 0L) -1 else (ttfb - requestEnd) / 1_000_000
            Log.w(
                TAG,
                "httpSlow host=$host totalMs=$total dnsMs=${ms(dnsStart)} connectMs=$connectMs " +
                    "reused=${reused ?: "?"} ttfbMs=$ttfbMs addr=${addr?.hostAddress ?: "?"} " +
                    "status=$status bytes=$bytes cf=$cf age=$age server=$server ray=$ray",
            )
        }

        override fun callFailed(call: okhttp3.Call, ioe: IOException) {
            Log.w(TAG, "httpFail host=$host afterMs=${ms(start)} ${ioe.javaClass.simpleName}: ${ioe.message?.take(90)}")
        }
    }
}
