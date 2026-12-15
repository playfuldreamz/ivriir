package com.ivriir.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local "My List" watchlist.
 *
 * Device-only: no accounts, no telemetry (same rule as ContinueWatching / SearchRecents). Entries
 * are full catalogue cards (title, year, rating, poster, backdrop, description) so the Home row
 * renders immediately from disk with no engine round trip, newest addition first. One entry per
 * title (type + tmdbId); removing is idempotent; the Home row is hidden when the list is empty.
 */
object MyList {
    private const val PREFS = "ivriir_mylist"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_ENTRIES = 100

    data class Entry(
        val tmdbId: Int,
        val type: String,
        val title: String,
        val year: String?,
        val rating: Double?,
        val poster: String?,
        val backdrop: String?,
        val description: String?,
        val addedAt: Long,
    ) {
        val key: String get() = "$type:$tmdbId"

        fun toRowItem(): EngineApi.RowItem = EngineApi.RowItem(
            tmdbId = tmdbId,
            title = title,
            year = year,
            type = type,
            rating = rating,
            poster = poster,
            backdrop = backdrop,
            description = description,
        )

        fun toJson(): JSONObject = JSONObject()
            .put("tmdbId", tmdbId)
            .put("type", type)
            .put("title", title)
            .put("year", year ?: JSONObject.NULL)
            .put("rating", rating ?: JSONObject.NULL)
            .put("poster", poster ?: JSONObject.NULL)
            .put("backdrop", backdrop ?: JSONObject.NULL)
            .put("description", description ?: JSONObject.NULL)
            .put("addedAt", addedAt)

        companion object {
            fun fromJson(o: JSONObject): Entry? {
                val tmdbId = o.optInt("tmdbId", 0)
                if (tmdbId <= 0) return null
                return Entry(
                    tmdbId = tmdbId,
                    type = o.optString("type", "movie"),
                    title = o.optString("title", ""),
                    year = if (o.isNull("year")) null else o.optString("year"),
                    rating = if (o.isNull("rating")) null else o.optDouble("rating"),
                    poster = if (o.isNull("poster")) null else o.optString("poster"),
                    backdrop = if (o.isNull("backdrop")) null else o.optString("backdrop"),
                    description = if (o.isNull("description")) null else o.optString("description"),
                    addedAt = o.optLong("addedAt", 0L),
                )
            }
        }
    }

    /** Per-profile key: the main profile keeps the legacy key, other profiles are namespaced. */
    private fun key(context: Context): String = Profiles.scopedKey(context, KEY_ENTRIES)

    fun list(context: Context): List<Entry> {
        val raw = prefs(context).getString(key(context), null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length())
                .mapNotNull { i -> arr.optJSONObject(i)?.let(Entry::fromJson) }
                .sortedByDescending { it.addedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun contains(context: Context, type: String, tmdbId: Int): Boolean =
        list(context).any { it.type == type && it.tmdbId == tmdbId }

    /** Adds or removes the title; returns true when it is now IN My List. */
    fun toggle(context: Context, item: EngineApi.RowItem): Boolean {
        if (item.tmdbId <= 0) return false
        if (contains(context, item.type, item.tmdbId)) {
            remove(context, item.type, item.tmdbId)
            return false
        }
        val entry = Entry(
            tmdbId = item.tmdbId,
            type = item.type,
            title = item.title,
            year = item.year,
            rating = item.rating,
            poster = item.poster,
            backdrop = item.backdrop,
            description = item.description,
            addedAt = System.currentTimeMillis(),
        )
        val kept = list(context).filterNot { it.key == entry.key }
        write(context, (listOf(entry) + kept).take(MAX_ENTRIES))
        return true
    }

    fun remove(context: Context, type: String, tmdbId: Int) {
        val key = "$type:$tmdbId"
        write(context, list(context).filterNot { it.key == key })
    }

    private fun write(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString(key(context), arr.toString()).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
