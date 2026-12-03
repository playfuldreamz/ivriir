package com.ivriir.tv

import android.content.Context

/**
 * Small per-device player preferences.
 *
 * Quality choice is a device preference, not a per-title one: a Fire TV on WiFi that needed 720p
 * for one episode needs it for the next. Kept local (no accounts, no telemetry), separate from
 * Continue Watching so pruning watch history never resets playback settings.
 */
object PlayerPrefs {
    private const val PREFS = "ivriir_player"
    private const val KEY_QUALITY = "quality_height"

    /** Pinned rendition height in pixels, or null for Auto (adaptive). */
    fun quality(context: Context): Int? {
        val v = prefs(context).getInt(KEY_QUALITY, 0)
        return if (v > 0) v else null
    }

    fun setQuality(context: Context, height: Int?) {
        prefs(context).edit().putInt(KEY_QUALITY, height ?: 0).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
