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
    private const val KEY_QUALITY_SET = "quality_chosen"
    private const val KEY_DEBUG_OSD = "debug_osd"

    /**
     * Pinned rendition height in pixels, or null for Auto (adaptive).
     *
     * Highest quality by default: with no explicit choice yet this reports 4K, and the source
     * ladder plus the device clamp decide what is actually reachable. An explicit Auto is stored as
     * 0 WITH the chosen flag, so picking Auto is respected on the next launch.
     */
    fun quality(context: Context): Int? {
        // No explicit choice = Auto, which opens the measured contract: cinesrc 4K where its
        // ladder has it, 1080p otherwise. Defaulting to 2160 made every fresh install run the
        // 12-17 s vidfast WebView pre-mint on nearly every Detail page (~97% of cinesrc titles cap
        // at 1080p). vidfast 4K stays the explicit rail opt-in.
        val v = prefs(context).getInt(KEY_QUALITY, 0)
        return if (v > 0) v else null
    }

    fun setQuality(context: Context, height: Int?) {
        prefs(context).edit()
            .putInt(KEY_QUALITY, height ?: 0)
            .putBoolean(KEY_QUALITY_SET, true)
            .apply()
    }

    /**
     * QA/debug: keep the player OSD on screen and show live diagnostics. Set by the harness
     * (`--ei debugOsd 1`), persisted so it survives Detail -> Player without plumbing.
     */
    fun debugOsd(context: Context): Boolean = prefs(context).getBoolean(KEY_DEBUG_OSD, false)

    fun setDebugOsd(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_DEBUG_OSD, on).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
