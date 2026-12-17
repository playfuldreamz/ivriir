package com.ivriir.tv

import android.app.Activity
import android.content.Context

/**
 * Keeps the vidfast WebView warm before the first mint needs it.
 *
 * The WebView itself now lives in [VidfastDirect] as one parked, reused instance: Detail calls
 * [warm] when a mint is needed, which constructs the same WebView the mint then navigates
 * (previously this object built a separate empty WebView that the mint never touched, so the
 * construction work was paid twice). See `VidfastDirect.warm` / `ensureView`.
 */
object WebViewPrewarm {
    /** True once the parked WebView exists in this process. Used by QA to assert Auto never warms. */
    val warmed: Boolean
        get() = VidfastDirect.warmed

    /** Create/warm the remote worker WebViews ahead of the first mint. Safe to call repeatedly. */
    fun warm(activity: Activity) {
        VidfastRemoteMint.warm(activity)
    }

    /** Destroy parked WebViews now (tests/teardown/Activity.onDestroy). */
    fun release() {
        VidfastDirect.release()
        VidfastRemoteMint.releaseAll()
    }

    /** Release on lifecycle/memory-trim if no mint is actively using a worker. */
    fun releaseIfIdle(reason: String) {
        VidfastDirect.releaseIfIdle(reason)
        VidfastRemoteMint.releaseIfIdle(reason)
    }

    /** QA-only idle-timeout override (`--ei webviewIdleMs`); production uses 30 min. */
    fun setIdleReleaseMsForQa(ms: Long) {
        VidfastDirect.setIdleReleaseMsForQa(ms)
    }

    /** Small helper so call sites read as intent rather than as a magic number. */
    fun wants4k(context: Context): Boolean =
        QualityMenuPolicy.allowsBest4k(PlayerPrefs.quality(context))
}
