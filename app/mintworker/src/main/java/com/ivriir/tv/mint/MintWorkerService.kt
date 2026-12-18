package com.ivriir.tv.mint

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log
import com.ivriir.tv.VidfastDirect
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Companion vidfast mint worker on Fire TV AFTMM (API 25).
 *
 * Fire TV runs every WebView inside one app process on a single Chromium renderer, and the
 * multi-process WebView data-directory suffix API only exists on Android 9+ (API 28). A separate
 * package has its OWN WebView data directory, so this service gives the main app a second,
 * independent Chromium renderer on the TV itself: main process slot 0 + this package slot 1 mints
 * in parallel with no PC helper.
 *
 * Protocol mirrors VidfastRemoteMint: MSG_WARM=4, MSG_RESOLVE=1, MSG_CANCEL=2, MSG_RESULT=3,
 * Bundle {tmdbId,type,season,episode,timeoutMs} -> reply Bundle {attemptJson}.
 */
class MintWorkerService : Service() {
    private lateinit var workerThread: HandlerThread
    private lateinit var workerHandler: Handler
    private val currentId = AtomicInteger(-1)
    private val currentCancel = AtomicReference<AtomicBoolean?>(null)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val messenger = Messenger(
        Handler(Looper.getMainLooper()) { msg ->
            onMessage(msg)
            true
        },
    )

    override fun onCreate() {
        super.onCreate()
        workerThread = HandlerThread("vidfast-mint-helper").apply { start() }
        workerHandler = Handler(workerThread.looper)
        Log.i(TAG, "vidfast companion service created pid=${android.os.Process.myPid()}")
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        currentCancel.get()?.set(true)
        runCatching { VidfastDirect.release() }
        workerThread.quitSafely()
        Log.i(TAG, "vidfast companion service destroyed")
        super.onDestroy()
    }

    private fun onMessage(msg: Message) {
        when (msg.what) {
            MSG_WARM -> mainHandler.post {
                runCatching { VidfastDirect.warm(applicationContext, 0) }
            }
            MSG_RESOLVE -> {
                val id = msg.arg1
                val replyTo = msg.replyTo
                val data = msg.data ?: return
                val tmdbId = data.getInt("tmdbId")
                val type = data.getString("type") ?: "tv"
                val season = data.getInt("season")
                val episode = data.getInt("episode")
                val timeoutMs = data.getLong("timeoutMs")
                val cancelFlag = AtomicBoolean(false)
                currentId.set(id)
                currentCancel.set(cancelFlag)
                val started = System.currentTimeMillis()
                workerHandler.post {
                    val attempt = runCatching {
                        VidfastDirect.resolveAttempt(
                            context = applicationContext,
                            tmdbId = tmdbId,
                            type = type,
                            season = season,
                            episode = episode,
                            timeoutMs = timeoutMs,
                            cancel = { cancelFlag.get() },
                            slot = 0,
                        )
                    }.getOrNull()
                    val out = attempt ?: VidfastDirect.Attempt(
                        null,
                        System.currentTimeMillis() - started,
                        "remote_error",
                        "helper worker exception",
                    )
                    if (currentId.get() == id) {
                        currentId.set(-1)
                        currentCancel.set(null)
                    }
                    val reply = Message.obtain(null, MSG_RESULT, id, 0)
                    reply.data = Bundle().apply { putString("attemptJson", encodeAttempt(out)) }
                    runCatching { replyTo?.send(reply) }
                }
            }
            MSG_CANCEL -> {
                val id = msg.arg1
                if (currentId.get() == id) currentCancel.get()?.set(true)
            }
        }
    }

    private fun streamToJson(s: VidfastDirect.Stream): JSONObject = JSONObject().apply {
        put("url", s.url)
        put("referer", s.referer)
        put("elapsedMs", s.elapsedMs)
        put("headers", JSONObject().apply { s.headers.forEach { (k, v) -> put(k, v) } })
    }

    private fun streamFromJson(o: JSONObject?): VidfastDirect.Stream? {
        if (o == null) return null
        val headers = LinkedHashMap<String, String>()
        o.optJSONObject("headers")?.let { h ->
            val keys = h.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                headers[k] = h.optString(k)
            }
        }
        return VidfastDirect.Stream(
            o.optString("url"), o.optString("referer"), headers, o.optLong("elapsedMs"),
        )
    }

    private fun encodeAttempt(a: VidfastDirect.Attempt): String {
        val arr = JSONArray()
        a.alternatives.forEach { arr.put(streamToJson(it)) }
        return JSONObject().apply {
            put("elapsedMs", a.elapsedMs)
            put("stage", a.stage)
            put("detail", a.detail)
            a.stream?.let { put("stream", streamToJson(it)) }
            put("alternatives", arr)
        }.toString()
    }

    private fun decodeAttempt(json: String?): VidfastDirect.Attempt? {
        if (json.isNullOrEmpty()) return null
        return runCatching {
            val o = JSONObject(json)
            val alts = ArrayList<VidfastDirect.Stream>()
            val arr = o.optJSONArray("alternatives")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    streamFromJson(arr.optJSONObject(i))?.let { alts.add(it) }
                }
            }
            VidfastDirect.Attempt(
                stream = streamFromJson(o.optJSONObject("stream")),
                elapsedMs = o.optLong("elapsedMs"),
                stage = o.optString("stage"),
                detail = o.optString("detail"),
                alternatives = alts,
            )
        }.getOrNull()
    }

    companion object {
        private const val TAG = "IvriirDiag"
        private const val MSG_RESOLVE = 1
        private const val MSG_CANCEL = 2
        private const val MSG_RESULT = 3
        private const val MSG_WARM = 4
    }
}
