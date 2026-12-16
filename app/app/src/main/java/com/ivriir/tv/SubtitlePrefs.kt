package com.ivriir.tv

import java.util.Locale

/**
 * Explicit subtitle choice for this playback, remembered across source/player failover.
 * null pref = AUTO (never touched the SUBTITLES menu; default language selection applies).
 */
internal data class SubtitlePref(
    val off: Boolean = false,
    val language: String? = null,
    val rawLabel: String? = null,
    val menuLabel: String? = null,
    val tags: String = "",
)

/** One text track candidate on the current source (pure data so matching is unit-testable). */
internal data class SubtitleCandidate(
    val groupIndex: Int,
    val trackIndex: Int,
    val language: String?,
    val rawLabel: String?,
    val menuLabel: String,
    val tags: String,
)

internal fun normSubtitleText(s: String?): String =
    s?.trim()?.lowercase(Locale.ROOT)?.replace(Regex("\\s+"), " ") ?: ""

/**
 * Pick the candidate index to select on a new source.
 *
 * Matching ladder: exact raw label -> exact menu label -> same language + same declared tags ->
 * first track of the same language -> null (language/track not offered: fall back to AUTOMATIC
 * default selector rather than keeping a stale override from the old source or forcing Off).
 * An explicit Off pref returns null as well; callers handle [SubtitlePref.off] before selection.
 */
internal fun chooseSubtitleCandidateIndex(
    candidates: List<SubtitleCandidate>,
    pref: SubtitlePref,
): Int? {
    if (pref.off || candidates.isEmpty()) return null
    val wantRaw = normSubtitleText(pref.rawLabel)
    val wantMenu = normSubtitleText(pref.menuLabel)
    val wantLang = pref.language?.trim()?.lowercase(Locale.ROOT).orEmpty()

    if (wantRaw.isNotEmpty()) {
        val rawMatches = candidates.withIndex().filter { normSubtitleText(it.value.rawLabel) == wantRaw }
        if (rawMatches.size == 1) return rawMatches[0].index
        if (rawMatches.size > 1) {
            if (wantMenu.isNotEmpty()) {
                rawMatches.firstOrNull { normSubtitleText(it.value.menuLabel) == wantMenu }?.let { return it.index }
            }
            if (pref.tags.isNotEmpty()) {
                rawMatches.firstOrNull { it.value.tags == pref.tags }?.let { return it.index }
            }
            return rawMatches[0].index
        }
    }
    if (wantMenu.isNotEmpty()) {
        val i = candidates.indexOfFirst { normSubtitleText(it.menuLabel) == wantMenu }
        if (i >= 0) return i
    }
    if (wantLang.isNotEmpty()) {
        val sameLang = candidates.withIndex().filter {
            (it.value.language?.trim()?.lowercase(Locale.ROOT) ?: "") == wantLang
        }
        if (pref.tags.isNotEmpty()) {
            sameLang.firstOrNull { it.value.tags == pref.tags }?.let { return it.index }
        }
        sameLang.firstOrNull()?.let { return it.index }
    }
    return null
}
