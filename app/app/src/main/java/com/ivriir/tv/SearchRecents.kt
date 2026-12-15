package com.ivriir.tv

import android.content.Context

/**
 * The last few submitted queries, per device, newest first.
 *
 * Local only: no accounts, no telemetry (same rule as PlayerPrefs / ContinueWatching). Recorded
 * when the user actually commits a search — opening a result or pressing the IME search action —
 * not on every debounced keystroke, so partial words ("g", "ga", "gam") never pile up here.
 */
object SearchRecents {
    private const val PREFS = "ivriir_search"
    private const val KEY = "recent_queries"
    const val MAX = 6

    fun list(ctx: Context): List<String> =
        prefs(ctx).getString(KEY, "")
            ?.split('\n')
            ?.map { it.trim() }
            ?.filter { it.length >= 2 }
            ?.take(MAX)
            ?: emptyList()

    fun add(ctx: Context, query: String): List<String> {
        val q = query.trim().replace('\n', ' ')
        if (q.length < 2) return list(ctx)
        val next = (listOf(q) + list(ctx).filter { !it.equals(q, ignoreCase = true) }).take(MAX)
        prefs(ctx).edit().putString(KEY, next.joinToString("\n")).apply()
        return next
    }

    fun clear(ctx: Context): List<String> {
        prefs(ctx).edit().remove(KEY).apply()
        return emptyList()
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
