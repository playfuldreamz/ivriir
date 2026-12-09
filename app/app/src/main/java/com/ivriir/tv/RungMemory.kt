package com.ivriir.tv

import android.content.Context

/**
 * Per-title rung memory: "the last time we played this title involuntarily fell to 720p".
 *
 * WHY: a device-wide quality pin cannot express "this title's CDN is cold tonight" without also
 * capping every other title. But the memory must be **short-lived and involuntary-only**:
 *
 *  - only an ABR drop / watchdog stall is recorded - never a manual rail tap, so testing 720p for
 *    a minute does not pin the title down for hours;
 *  - the TTL is 4 h, so one bad evening expires;
 *  - the remembered rung is intersected with the LIVE engine ladder before it is used, because a
 *    12 h re-probe can rotate the encode and a stale rung may no longer exist.
 */
object RungMemory {
    private const val PREFS = "ivriir_rung_memory"
    private const val TTL_MS = 4L * 60 * 60 * 1000

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(tmdbId: Int, type: String) = "$tmdbId|$type"

    /** Record an INVOLUNTARY downgrade for this title. Manual rail choices must not call this. */
    fun record(context: Context, tmdbId: Int, type: String, rung: Int) {
        if (rung <= 0) return
        prefs(context).edit()
            .putString(key(tmdbId, type), "$rung|${System.currentTimeMillis()}")
            .apply()
    }

    /** The remembered rung, or null when absent/expired. */
    fun remembered(context: Context, tmdbId: Int, type: String): Int? {
        val raw = prefs(context).getString(key(tmdbId, type), null) ?: return null
        val parts = raw.split('|')
        if (parts.size != 2) return null
        val rung = parts[0].toIntOrNull() ?: return null
        val at = parts[1].toLongOrNull() ?: return null
        if (System.currentTimeMillis() - at > TTL_MS) return null
        return rung
    }

    /** Forget this title (call when the user makes an explicit choice). */
    fun clear(context: Context, tmdbId: Int, type: String) {
        prefs(context).edit().remove(key(tmdbId, type)).apply()
    }

    /**
     * Cap [contractRung] with a remembered rung, but only when that rung still exists in the live
     * ladder. Pure so the guardrail is testable without a device.
     */
    fun cap(contractRung: Int, rememberedRung: Int?, availableRungs: Collection<Int>): Int {
        if (contractRung <= 0) return contractRung
        val remembered = rememberedRung ?: return contractRung
        if (remembered !in availableRungs) return contractRung
        return minOf(contractRung, remembered)
    }
}
