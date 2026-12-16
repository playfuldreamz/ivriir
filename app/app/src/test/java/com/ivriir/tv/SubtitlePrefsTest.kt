package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pins explicit subtitle preference matching across source failover (multi-track ladder). */
class SubtitlePrefsTest {
    private val vixsrcTracks = listOf(
        SubtitleCandidate(3, 0, "forced-ita", "Italian [Forced]", "italian [forced]", ""),
        SubtitleCandidate(4, 0, "it", "Italian", "italian", ""),
        SubtitleCandidate(5, 0, "en", "English", "english", ""),
        SubtitleCandidate(6, 0, "en", "English [CC]", "english [cc]", ""),
        SubtitleCandidate(7, 0, "en", "English", "english · default", "DEFAULT"),
    )

    @Test
    fun `exact raw label wins over same-language default and CC`() {
        // User picked embedded ENGLISH [CC] (raw label "English [CC]", lang en, tags empty).
        val pref = SubtitlePref(off = false, language = "en", rawLabel = "English [CC]", menuLabel = "ENGLISH [CC]", tags = "")
        assertEquals(3, chooseSubtitleCandidateIndex(vixsrcTracks, pref))
    }

    @Test
    fun `exact menu label matches when raw label differs`() {
        val pref = SubtitlePref(off = false, language = null, rawLabel = null, menuLabel = "ENGLISH [CC]", tags = "")
        assertEquals(3, chooseSubtitleCandidateIndex(vixsrcTracks, pref))
    }

    @Test
    fun `same language and tags picks default side-loaded track on vidfast`() {
        // vidfast-direct exposes only the side-loaded ENGLISH (tags DEFAULT).
        val vidfastTracks = listOf(
            SubtitleCandidate(2, 0, "en", "English", "english · default", "DEFAULT"),
        )
        val pref = SubtitlePref(off = false, language = "en", rawLabel = "English [CC]", menuLabel = "ENGLISH [CC]", tags = "")
        // language fallback matches English even though [CC] label/tags are unavailable
        assertEquals(0, chooseSubtitleCandidateIndex(vidfastTracks, pref))
        // if a second same-language track exists, same declared tags wins
        val twoEnglish = listOf(
            SubtitleCandidate(2, 0, "en", "English", "english", ""),
            SubtitleCandidate(3, 0, "en", "English", "english · default", "DEFAULT"),
        )
        val prefDefault = SubtitlePref(off = false, language = "en", rawLabel = "English", menuLabel = "ENGLISH · DEFAULT", tags = "DEFAULT")
        assertEquals(1, chooseSubtitleCandidateIndex(twoEnglish, prefDefault))
    }

    @Test
    fun `unavailable language returns null so caller falls back to auto`() {
        val pref = SubtitlePref(off = false, language = "it", rawLabel = "Italian", menuLabel = "ITALIAN", tags = "")
        val vidfast = listOf(SubtitleCandidate(2, 0, "en", "English", "english · default", "DEFAULT"))
        assertNull(chooseSubtitleCandidateIndex(vidfast, pref))
    }

    @Test
    fun `off and empty candidates return null`() {
        val off = SubtitlePref(off = true)
        assertNull(chooseSubtitleCandidateIndex(vixsrcTracks, off))
        val pref = SubtitlePref(off = false, language = "en", rawLabel = "English", menuLabel = "ENGLISH")
        assertNull(chooseSubtitleCandidateIndex(emptyList(), pref))
    }

    @Test
    fun `normalization ignores case and whitespace`() {
        val pref = SubtitlePref(off = false, language = "EN", rawLabel = "  english   [cc] ", menuLabel = "ENGLISH [CC]")
        assertEquals(3, chooseSubtitleCandidateIndex(vixsrcTracks, pref))
    }
}
