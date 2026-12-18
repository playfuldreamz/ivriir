package com.ivriir.tv

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Vidfast mints in separate Android processes.
 *
 * API 28+: two bound worker services in :mint0/:mint1 with distinct WebView data-directory
 * suffixes, each with its own Chromium renderer.
 * Fire TV API 25: slot 0 stays the main app's local in-process WebView; slot 1 binds the installed
 * companion package [HELPER_PACKAGE] (its own Android package => its own WebView data directory
 * and Chromium renderer). That gives the TV two parallel mints with no PC helper. If the companion
 * is not installed, slot 1 falls back to the local in-process slot so mints still work.
 */
object VidfastRemoteMint {
    private const val TAG = "IvriirDiag"
    const val SLOTS = 2
    private const val MSG_RESOLVE = 1
    private const val MSG_CANCEL = 2
    private const val MSG_RESULT = 3
    private const val MSG_WARM = 4
    private const val HELPER_PACKAGE = "com.ivriir.tv.mint"
    private const val HELPER_SERVICE = "com.ivriir.tv.mint.MintWorkerService"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val slots = Array(SLOTS) { SlotState(it) }
    private val active = AtomicInteger(0)

    @Volatile
    private var pendingReleaseReason: String? = null

    private class PendingResult {
        val latch = CountDownLatch(1)

        @Volatile
        var attempt: VidfastDirect.Attempt? = null

        @Volatile
        var error: String? = null
    }

    private class SlotState(val index: Int) {
        val useLock = Any()
        var context: Context? = null
        var messenger: Messenger? = null
        var bound = false
        var binding = false
        val nextId = AtomicInteger(1)
        val pending = HashMap<Int, PendingResult>()
        val replyMessenger = Messenger(
            Handler(Looper.getMainLooper()) { msg ->
                if (msg.what == MSG_RESULT) {
                    val id = msg.arg1
                    val p = synchronized(this) { pending.remove(id) }
                    if (p != null) {
                        p.attempt = decodeAttempt(msg.data?.getString("attemptJson"))
                        if (p.attempt == null) {
                            p.error = msg.data?.getString("error") ?: "remote decode failed"
                        }
                        p.latch.countDown()
                    }
                }
                true
            },
        )
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                synchronized(this@SlotState) {
                    messenger = service?.let { Messenger(it) }
                    bound = true
                    binding = false
                }
                Log.i(TAG, "vidfast remote slot=$index connected")
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                synchronized(this@SlotState) {
                    messenger = null
                    bound = false
                }
                Log.w(TAG, "vidfast remote slot=$index disconnected")
            }
        }
    }

    private fun serviceClass(slot: Int): Class<*> =
        if (slot == 0) VidfastMintWorker0::class.java else VidfastMintWorker1::class.java

    private fun bindIntent(app: Context, index: Int): Intent =
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            Intent(app, serviceClass(index)).setAction("com.ivriir.tv.VIDFAST_MINT")
        } else {
            Intent().setComponent(ComponentName(HELPER_PACKAGE, HELPER_SERVICE))
                .setAction("com.ivriir.tv.VIDFAST_MINT")
        }

    private fun ensureBound(state: SlotState, ctx: Context, waitMs: Long = 6_000L): Messenger? {
        var needBind = false
        synchronized(state) {
            state.messenger?.let { return it }
            if (!state.binding) {
                state.context = ctx.applicationContext
                state.binding = true
                needBind = true
            }
        }
        if (needBind) {
            val app = ctx.applicationContext
            val started = CountDownLatch(1)
            mainHandler.post {
                try {
                    val ok = app.bindService(
                        bindIntent(app, state.index),
                        state.connection,
                        Context.BIND_AUTO_CREATE,
                    )
                    if (!ok) {
                        synchronized(state) { state.binding = false }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "vidfast remote slot=${state.index} bind failed: ${e.message}")
                    synchronized(state) { state.binding = false }
                } finally {
                    started.countDown()
                }
            }
            started.await(2, TimeUnit.SECONDS)
        }
        val deadline = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < deadline) {
            synchronized(state) { state.messenger?.let { return it } }
            Thread.sleep(50)
        }
        return null
    }

    /** Bind the remote workers and ask each to create its parked WebView ahead of the first mint. */
    fun warm(context: Context) {
        if (android.os.Build.VERSION.SDK_INT < 28) {
            // Slot 0 is this app's local in-process WebView; slot 1 is the companion package.
            runCatching { VidfastDirect.warm(context, 0) }
            val state = slots[1]
            Thread {
                val m = ensureBound(state, context)
                if (m != null) {
                    runCatching { m.send(Message.obtain(null, MSG_WARM)) }
                }
            }.start()
            return
        }
        for (slot in 0 until SLOTS) {
            val state = slots[slot]
            Thread {
                val m = ensureBound(state, context)
                if (m != null) {
                    runCatching { m.send(Message.obtain(null, MSG_WARM)) }
                }
            }.start()
        }
    }

    /**
     * Resolve one mint in a remote process. Returns null when binding failed so the caller can
     * fall back to the in-process WebView; a completed/failed remote attempt is returned as-is.
     */
    fun resolve(
        context: Context,
        slot: Int,
        tmdbId: Int,
        type: String,
        season: Int,
        episode: Int,
        timeoutMs: Long,
        cancel: () -> Boolean,
    ): VidfastDirect.Attempt? {
        if (slot !in 0 until SLOTS) return null
        if (android.os.Build.VERSION.SDK_INT < 28 && slot == 0) return null
        val state = slots[slot]
        synchronized(state.useLock) {
            val messenger = ensureBound(state, context) ?: return null
            val id = state.nextId.getAndIncrement()
            val p = PendingResult()
            synchronized(state) { state.pending[id] = p }
            active.incrementAndGet()
            val started = System.currentTimeMillis()
            try {
                val data = Bundle().apply {
                    putInt("tmdbId", tmdbId)
                    putString("type", type)
                    putInt("season", season)
                    putInt("episode", episode)
                    putLong("timeoutMs", timeoutMs)
                }
                val msg = Message.obtain(null, MSG_RESOLVE, id, 0).apply {
                    this.data = data
                    replyTo = state.replyMessenger
                }
                try {
                    messenger.send(msg)
                } catch (e: RemoteException) {
                    synchronized(state) {
                        state.messenger = null
                        state.bound = false
                        state.pending.remove(id)
                    }
                    return null
                }
                val hardDeadline = started + timeoutMs + 12_000L
                var cancelSent = false
                while (System.currentTimeMillis() < hardDeadline) {
                    if (p.latch.await(200, TimeUnit.MILLISECONDS)) {
                        return p.attempt ?: VidfastDirect.Attempt(
                            null,
                            System.currentTimeMillis() - started,
                            "remote_error",
                            p.error ?: "remote failed",
                        )
                    }
                    if (!cancelSent && cancel()) {
                        cancelSent = true
                        runCatching { messenger.send(Message.obtain(null, MSG_CANCEL, id, 0)) }
                    }
                }
                runCatching { messenger.send(Message.obtain(null, MSG_CANCEL, id, 0)) }
                return VidfastDirect.Attempt(
                    null,
                    System.currentTimeMillis() - started,
                    "timeout",
                    "remote worker timeout after ${System.currentTimeMillis() - started}ms",
                )
            } finally {
                synchronized(state) { state.pending.remove(id) }
                if (active.decrementAndGet() == 0) {
                    val reason = pendingReleaseReason
                    if (reason != null) {
                        pendingReleaseReason = null
                        mainHandler.post { unbindAllLocked(reason) }
                    }
                }
            }
        }
    }

    fun releaseAll() {
        mainHandler.post {
            pendingReleaseReason = null
            unbindAllLocked("explicit")
        }
    }

    fun releaseIfIdle(reason: String) {
        mainHandler.post {
            if (active.get() > 0) {
                pendingReleaseReason = reason
                return@post
            }
            unbindAllLocked(reason)
        }
    }

    private fun unbindAllLocked(reason: String) {
        var n = 0
        for (state in slots) {
            val ctx: Context?
            val wasBound: Boolean
            synchronized(state) {
                ctx = state.context
                wasBound = state.bound
                state.messenger = null
                state.bound = false
                state.binding = false
            }
            if (wasBound && ctx != null) {
                runCatching { ctx.unbindService(state.connection) }
                n++
            }
        }
        if (n > 0) Log.i(TAG, "vidfast remote release reason=$reason slots=$n")
    }

    // ---- serialization ----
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

    // ---- service side ----
    abstract class WorkerService : Service() {
        protected abstract val workerSlot: Int
        private lateinit var workerThread: HandlerThread
        private lateinit var workerHandler: Handler
        private val currentId = AtomicInteger(-1)
        private val currentCancel = AtomicReference<AtomicBoolean?>(null)
        private val messenger = Messenger(
            Handler(Looper.getMainLooper()) { msg ->
                onMessage(msg)
                true
            },
        )

        override fun onCreate() {
            super.onCreate()
            // Android 9+ requires each process using WebView to declare a distinct data-directory
            // suffix (otherwise Chromium throws "Using WebView from more than one process at once
            // with the same data directory is not supported"). Must run before any WebView exists.
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                runCatching {
                    android.webkit.WebView.setDataDirectorySuffix(
                        "ivriir_vidfast_mint_$workerSlot",
                    )
                }
            }
            workerThread = HandlerThread("vidfast-mint-$workerSlot").apply { start() }
            workerHandler = Handler(workerThread.looper)
            Log.i(
                TAG,
                "vidfast remote service slot=$workerSlot created pid=${android.os.Process.myPid()}",
            )
        }

        override fun onBind(intent: Intent?): IBinder = messenger.binder

        override fun onDestroy() {
            currentCancel.get()?.set(true)
            runCatching { VidfastDirect.release() }
            workerThread.quitSafely()
            Log.i(TAG, "vidfast remote service slot=$workerSlot destroyed")
            super.onDestroy()
        }

        private fun onMessage(msg: Message) {
            when (msg.what) {
                MSG_WARM -> {
                    Handler(Looper.getMainLooper()).post {
                        runCatching { VidfastDirect.warm(applicationContext, 0) }
                    }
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
                            "worker exception",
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
    }
}

class VidfastMintWorker0 : VidfastRemoteMint.WorkerService() {
    override val workerSlot: Int = 0
}

class VidfastMintWorker1 : VidfastRemoteMint.WorkerService() {
    override val workerSlot: Int = 1
}
