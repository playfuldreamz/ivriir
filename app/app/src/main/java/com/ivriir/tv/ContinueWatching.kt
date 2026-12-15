package com.ivriir.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local "continue watching" store.
 *
 * The engine deliberately knows nothing about who is watching: progress is a device concern, so
 * it lives in app-private SharedPreferences as one JSON blob (20 entries max). No accounts, no
 * telemetry - a resume point must survive app restarts and a Fire TV reboot.
 */
object ContinueWatching {

    private const val PREFS = "ivriir_continue"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_ENTRIES = 20

    // Do not save a resume point for the first seconds of a title, and drop it when the audience
    // is essentially at the end (otherwise the row fills with "finished" items).
    private const val MIN_POSITION_MS = 20_000L
    private const val REMAINING_MS = 60_000L
    private const val FINISHED_FRACTION = 0.95f

    data class Entry(
        val tmdbId: Int,
        val type: String,
        val title: String,
        val poster: String?,
        val backdrop: String?,
        val season: Int,
        val episode: Int,
        val positionMs: Long,
        val durationMs: Long,
        val updatedAt: Long,
    ) {
        val key: String get() = "$type:$tmdbId:$season:$episode"

        /** 0..1, for the progress bar. */
        val progress: Float
            get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

        val remainingMs: Long get() = (durationMs - positionMs).coerceAtLeast(0L)

        /** True for series; the card labels the episode. */
        val isTv: Boolean get() = type == "tv"

        fun toJson(): JSONObject = JSONObject()
            .put("tmdbId", tmdbId)
            .put("type", type)
            .put("title", title)
            .put("poster", poster ?: JSONObject.NULL)
            .put("backdrop", backdrop ?: JSONObject.NULL)
            .put("season", season)
            .put("episode", episode)
            .put("positionMs", positionMs)
            .put("durationMs", durationMs)
            .put("updatedAt", updatedAt)

        companion object {
            fun fromJson(o: JSONObject): Entry? {
                val tmdbId = o.optInt("tmdbId", 0)
                if (tmdbId <= 0) return null
                return Entry(
                    tmdbId = tmdbId,
                    type = o.optString("type", "movie"),
                    title = o.optString("title", ""),
                    poster = if (o.isNull("poster")) null else o.optString("poster"),
                    backdrop = if (o.isNull("backdrop")) null else o.optString("backdrop"),
                    season = o.optInt("season", 1),
                    episode = o.optInt("episode", 1),
                    positionMs = o.optLong("positionMs", 0L),
                    durationMs = o.optLong("durationMs", 0L),
                    updatedAt = o.optLong("updatedAt", 0L),
                )
            }
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Newest first. */
    /** Per-profile key: the main profile keeps the legacy key, other profiles are namespaced. */
    private fun key(context: Context): String = Profiles.scopedKey(context, KEY_ENTRIES)

    fun list(context: Context): List<Entry> {
        val raw = prefs(context).getString(key(context), null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(Entry::fromJson) }
                .sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun find(context: Context, type: String, tmdbId: Int, season: Int, episode: Int): Entry? =
        list(context).firstOrNull {
            it.type == type && it.tmdbId == tmdbId && it.season == season && it.episode == episode
        }

    /**
     * Record progress for a title/episode. Called every few seconds by the player, so it is cheap
     * and idempotent: an entry is replaced, not appended.
     */
    fun save(
        context: Context,
        tmdbId: Int,
        type: String,
        title: String,
        poster: String?,
        backdrop: String?,
        season: Int,
        episode: Int,
        positionMs: Long,
        durationMs: Long,
    ) {
        if (tmdbId <= 0 || positionMs < MIN_POSITION_MS) return
        if (durationMs > 0 && positionMs >= durationMs * FINISHED_FRACTION) {
            // Watched to the end: forget it instead of showing "2 min left" forever.
            remove(context, type, tmdbId, season, episode)
            return
        }
        if (durationMs > 0 && durationMs - positionMs < REMAINING_MS) return

        val entry = Entry(
            tmdbId = tmdbId,
            type = type,
            title = title,
            poster = poster,
            backdrop = backdrop,
            season = if (type == "tv") season else 0,
            episode = if (type == "tv") episode else 0,
            positionMs = positionMs,
            durationMs = durationMs,
            updatedAt = System.currentTimeMillis(),
        )
        val kept = list(context).filterNot { it.key == entry.key }
        val next = (listOf(entry) + kept).take(MAX_ENTRIES)
        write(context, next)
    }

    fun remove(context: Context, type: String, tmdbId: Int, season: Int, episode: Int) {
        val key = "$type:$tmdbId:$season:$episode"
        val kept = list(context).filterNot { it.key == key }
        write(context, kept)
    }

    private fun write(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString(key(context), arr.toString()).apply()
    }
}
