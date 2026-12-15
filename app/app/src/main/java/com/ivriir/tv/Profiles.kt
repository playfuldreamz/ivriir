package com.ivriir.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Local profiles ("Who's watching"), device-only.
 *
 * One JSON blob in SharedPreferences `ivriir_profiles`: the profile list, the active profile id
 * and an optional PIN hash for profile changes. The first run creates ONE main profile ("YOU")
 * with no cap; existing Continue Watching / My List / saved quality stay on their legacy
 * unsuffixed keys for that profile, so nothing is lost when profiles arrive. Other profiles get
 * their own keys via [scopedKey].
 *
 * A profile has an optional maturity cap: "pg" (kids: movies up to PG, series up to TV-PG) or
 * "pg13" (teen: movies up to PG-13, series up to TV-14), using TMDB US certification - the same
 * rule the engine applies to rows/search/recommendations; unknown ratings are blocked.
 */
object Profiles {
    const val MAIN_ID = "main"
    const val CAP_PG = "pg"
    const val CAP_PG13 = "pg13"
    val AVATARS = listOf("\u25C9", "\u25B2", "\u25C6", "\u25A0", "\u25CF", "\u2605")

    private const val PREFS = "ivriir_profiles"
    private const val KEY_STATE = "state"
    // SharedPreferences files whose per-profile keys carry the "__<profileId>" suffix.
    private val SCOPED_PREFS = listOf("ivriir_continue", "ivriir_mylist", "ivriir_player")

    private fun safeCap(cap: String?): String? {
        val c = cap?.trim()?.lowercase() ?: return null
        return if (c == CAP_PG || c == CAP_PG13) c else null
    }

    data class Profile(
        val id: String,
        val name: String,
        val avatar: Int = 0,
        val cap: String? = null,
    ) {
        /** Engine maturity-cap parameter for this profile; null = no cap. */
        val capParam: String? get() = cap
        val kids: Boolean get() = cap == CAP_PG
        val teen: Boolean get() = cap == CAP_PG13
        val avatarGlyph: String get() = AVATARS[avatar.coerceIn(0, AVATARS.size - 1)]

        fun toJson(): JSONObject = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("avatar", avatar)
            .put("cap", cap ?: JSONObject.NULL)
            // Kept for rollback: an older build only understands the kids boolean.
            .put("kids", kids)

        companion object {
            fun fromJson(o: JSONObject): Profile? {
                val id = o.optString("id")
                if (id.isEmpty()) return null
                val cap = if (o.has("cap")) {
                    if (o.isNull("cap")) null else safeCap(o.optString("cap"))
                } else if (o.optBoolean("kids", false)) {
                    CAP_PG
                } else {
                    null
                }
                return Profile(
                    id = id,
                    name = o.optString("name", "PROFILE").ifBlank { "PROFILE" },
                    avatar = o.optInt("avatar", 0).coerceIn(0, AVATARS.size - 1),
                    cap = cap,
                )
            }
        }
    }

    private data class State(val profiles: List<Profile>, val active: String, val pinHash: String?)

    @Volatile private var activeCache: String? = null

    private fun readState(ctx: Context): State {
        val raw = prefs(ctx).getString(KEY_STATE, null)
        if (raw != null) {
            try {
                val o = JSONObject(raw)
                val arr = o.optJSONArray("profiles")
                val list = ArrayList<Profile>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let(Profile::fromJson)?.let { list.add(it) }
                    }
                }
                if (list.isNotEmpty()) {
                    val active = o.optString("active", MAIN_ID)
                        .takeIf { id -> list.any { it.id == id } } ?: list.first().id
                    val pin = if (o.isNull("pinHash")) null else o.optString("pinHash").ifEmpty { null }
                    activeCache = active
                    return State(list, active, pin)
                }
            } catch (_: Exception) {
                // fall through to the first-run state
            }
        }
        activeCache = MAIN_ID
        return State(listOf(Profile(MAIN_ID, "YOU", 0, null)), MAIN_ID, null)
    }

    private fun writeState(ctx: Context, st: State) {
        val o = JSONObject()
        val arr = JSONArray()
        st.profiles.forEach { arr.put(it.toJson()) }
        o.put("profiles", arr).put("active", st.active)
        if (st.pinHash != null) o.put("pinHash", st.pinHash) else o.put("pinHash", JSONObject.NULL)
        activeCache = st.active
        prefs(ctx).edit().putString(KEY_STATE, o.toString()).apply()
    }

    fun list(ctx: Context): List<Profile> = readState(ctx).profiles

    fun active(ctx: Context): Profile {
        val st = readState(ctx)
        return st.profiles.firstOrNull { it.id == st.active } ?: st.profiles.first()
    }

    fun activeId(ctx: Context): String = activeCache ?: active(ctx).id

    fun setActive(ctx: Context, id: String) {
        val st = readState(ctx)
        if (st.profiles.any { it.id == id }) writeState(ctx, st.copy(active = id))
    }

    /** Adds a profile (does not switch to it) and returns it. Name is trimmed, max 20 chars. */
    fun add(ctx: Context, name: String, avatar: Int, cap: String?): Profile {
        val st = readState(ctx)
        val id = "p" + System.currentTimeMillis().toString(36)
        val finalCap = safeCap(cap)
        val finalName = name.trim().take(20).ifBlank {
            when (finalCap) {
                CAP_PG -> "KIDS"
                CAP_PG13 -> "TEEN"
                else -> "PROFILE ${st.profiles.size + 1}"
            }
        }
        val profile = Profile(id, finalName, avatar.coerceIn(0, AVATARS.size - 1), finalCap)
        writeState(ctx, st.copy(profiles = st.profiles + profile))
        return profile
    }

    /**
     * Updates an existing profile's name/avatar/maturity cap. Returns the saved profile or null.
     * The main profile stays uncapped: it is the device's anchor profile and keeps the legacy
     * (unsuffixed) Continue Watching / My List / quality keys.
     */
    fun update(ctx: Context, id: String, name: String, avatar: Int, cap: String?): Profile? {
        val st = readState(ctx)
        val existing = st.profiles.firstOrNull { it.id == id } ?: return null
        val finalName = name.trim().take(20).ifBlank { existing.name }
        val updated = existing.copy(
            name = finalName,
            avatar = avatar.coerceIn(0, AVATARS.size - 1),
            cap = if (id == MAIN_ID) null else safeCap(cap),
        )
        writeState(ctx, st.copy(profiles = st.profiles.map { if (it.id == id) updated else it }))
        return updated
    }

    /** True when [id] can be deleted right now: never the main or the active profile. */
    fun canDelete(id: String, activeId: String): Boolean = id != MAIN_ID && id != activeId

    /**
     * Deletes a non-main, non-active profile and purges its scoped Continue Watching / My List /
     * saved-quality keys. Returns true when removed.
     */
    fun delete(ctx: Context, id: String): Boolean {
        val st = readState(ctx)
        if (id == MAIN_ID || st.profiles.size <= 1 || id == st.active) return false
        writeState(ctx, st.copy(profiles = st.profiles.filterNot { it.id == id }))
        val removed = purgeScopedData(ctx, id)
        android.util.Log.i("IvriirDiag", "profile purge id=$id keys=$removed")
        return true
    }

    /** Removes every "<base>__<profileId>" key left behind by a deleted profile. */
    private fun purgeScopedData(ctx: Context, id: String): Int {
        val suffix = "__$id"
        var removed = 0
        for (name in SCOPED_PREFS) {
            val p = ctx.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
            val stale = p.all.keys.filter { it.endsWith(suffix) }
            if (stale.isEmpty()) continue
            val edit = p.edit()
            stale.forEach { edit.remove(it) }
            edit.apply()
            removed += stale.size
        }
        return removed
    }

    fun hasPin(ctx: Context): Boolean = readState(ctx).pinHash != null

    fun checkPin(ctx: Context, pin: String): Boolean {
        val hash = readState(ctx).pinHash ?: return false
        return hash == hashPin(pin)
    }

    fun setPin(ctx: Context, pin: String) {
        val st = readState(ctx)
        writeState(ctx, st.copy(pinHash = hashPin(pin)))
    }

    fun clearPin(ctx: Context) {
        val st = readState(ctx)
        writeState(ctx, st.copy(pinHash = null))
    }

    private fun hashPin(pin: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest("ivriir-pin:$pin".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /**
     * Per-profile storage key. The main profile keeps the legacy unsuffixed key so data created
     * before profiles existed stays visible; every other profile gets its own namespace.
     */
    fun scopedKey(ctx: Context, base: String): String {
        val id = activeCache ?: activeId(ctx)
        return if (id == MAIN_ID) base else "${base}__$id"
    }

    /** Client-side mirror of the engine's cap rule: fail closed on an unknown certification. */
    fun certAllowed(cert: String?, type: String, cap: String?): Boolean {
        if (cap == null) return true
        val c = cert?.trim()?.uppercase().orEmpty()
        if (c.isEmpty()) return false
        return when (safeCap(cap)) {
            CAP_PG -> when (type) {
                "tv" -> c in listOf("TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG")
                "movie" -> c in listOf("G", "PG")
                else -> false
            }
            CAP_PG13 -> when (type) {
                "tv" -> c in listOf("TV-Y", "TV-Y7", "TV-Y7-FV", "TV-G", "TV-PG", "TV-14")
                "movie" -> c in listOf("G", "PG", "PG-13")
                else -> false
            }
            else -> false
        }
    }

    fun capLabel(cap: String): String = when (safeCap(cap)) {
        CAP_PG -> "PG / TV-PG"
        CAP_PG13 -> "PG-13 / TV-14"
        else -> cap.uppercase()
    }

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
