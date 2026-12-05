package com.ivriir.tv

import android.app.Activity
import android.content.Context
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import java.util.concurrent.atomic.AtomicReference

/**
 * Keeps Android's WebView provider loaded before the first 4K mint needs it.
 *
 * WHY: `VidfastDirect` builds a WebView to intercept the source's master playlist. The first
 * `WebView(...)` in a process pays for loading the whole chromium provider, and on this Fire TV
 * that measured **~20 s** when the renderer had been reaped (`Killing
 * com.amazon.webview.chromium:webview_service ... empty`) — so a cold first 4K switch took 22-27 s
 * instead of the ~12 s a warm mint costs.
 *
 * SCOPE: only 4K callers may warm. `DetailScreen` calls [warm] when the saved quality is 2160p or
 * higher and nothing otherwise, so an Auto or 1080p user never initialises a WebView at all.
 *
 * WHY THE DETAIL SCREEN AND NOT APP LAUNCH: Android reaps an idle, empty `webview_service`, so a
 * WebView created at launch can be gone by the time the user presses PLAY minutes later. Starting
 * it when the user opens the thing that leads to Play keeps it alive across exactly that gap.
 *
 * The instance is parked 1x1 and INVISIBLE, attached to the content root, for the same reason
 * `VidfastDirect` does it: an unattached WebView gets its renderer reaped mid-work. It loads no
 * page — constructing it is the entire cost we are paying down.
 */
object WebViewPrewarm {
    private const val TAG = "IvriirDiag"

    private val view = AtomicReference<WebView?>(null)
    private val host = AtomicReference<Activity?>(null)

    /** True once a WebView exists in this process. Used by QA to assert Auto never warms. */
    @Volatile
    var warmed: Boolean = false
        private set

    /**
     * Create the parked WebView if this Activity does not already own one. Idempotent and safe to
     * call on every recomposition. Never throws: a failed warm-up must not break the Detail screen.
     */
    fun warm(activity: Activity) {
        if (host.get() === activity && view.get() != null) return
        try {
            val existing = view.getAndSet(null)
            if (existing != null) detach(existing)
            host.set(null)

            val wv = WebView(activity.applicationContext)
            wv.layoutParams = ViewGroup.LayoutParams(1, 1)
            val root = activity.window?.decorView
                ?.findViewById<ViewGroup>(android.R.id.content)
            root?.addView(wv)
            wv.visibility = View.INVISIBLE
            wv.settings.javaScriptEnabled = true
            view.set(wv)
            host.set(activity)
            warmed = true
            Log.i(TAG, "prewarm: webview ready (provider loaded ahead of the first 4K mint)")
        } catch (e: Exception) {
            Log.w(TAG, "prewarm: unavailable ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun detach(wv: WebView) {
        try {
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
            Log.i(TAG, "prewarm: released")
        } catch (_: Exception) {
        }
    }

    /** Only for tests/teardown; normal playback leaves the warm instance in place. */
    fun release() {
        val wv = view.getAndSet(null)
        host.set(null)
        if (wv != null) detach(wv)
    }

    /** Small helper so call sites read as intent rather than as a magic number. */
    fun wants4k(context: Context): Boolean = (PlayerPrefs.quality(context) ?: 0) >= 2160
}
