package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleStoreTest {
    @Test
    fun `parses webvtt cues with settings tags and multiline text`() {
        val vtt = """
            WEBVTT

            intro
            00:00:01.000 --> 00:00:03.500 align:start position:10%
            <v Speaker>Hello &amp; welcome</v>

            2
            00:00:05.250 --> 00:00:07.000
            Second <i>line</i>
            continues here
        """.trimIndent()
        val cues = SubtitleStore.parseCues(vtt)
        assertEquals(2, cues.size)
        assertEquals(1000L, cues[0].startMs)
        assertEquals(3500L, cues[0].endMs)
        assertEquals("Hello & welcome", cues[0].text)
        assertEquals(5250L, cues[1].startMs)
        assertEquals("Second line\ncontinues here", cues[1].text)
        assertEquals("Hello & welcome", SubtitleStore.textAt(cues, 2000))
        assertNull(SubtitleStore.textAt(cues, 4000))
        assertEquals("Second line\ncontinues here", SubtitleStore.textAt(cues, 5250))
        assertNull(SubtitleStore.textAt(cues, 7000))
    }

    @Test
    fun `parses subrip comma timestamps and ignores index lines`() {
        val srt = "1\r\n00:00:59,900 --> 00:01:02,100\r\nCaf&eacute; line\r\n\r\n2\r\n00:01:03,000 --> 00:01:04,000\r\nNext\r\n"
        val cues = SubtitleStore.parseCues(srt)
        assertEquals(2, cues.size)
        assertEquals(59_900L, cues[0].startMs)
        assertEquals(62_100L, cues[0].endMs)
        assertEquals(63_000L, cues[1].startMs)
    }

    @Test
    fun `overlapping active cues are joined and sorted input is assumed`() {
        val cues = listOf(
            SubtitleStore.Cue(0, 2000, "one"),
            SubtitleStore.Cue(500, 1500, "two"),
            SubtitleStore.Cue(3000, 4000, "three"),
        )
        assertEquals("one\ntwo", SubtitleStore.textAt(cues, 1000))
        assertEquals("one", SubtitleStore.textAt(cues, 1600))
        assertNull(SubtitleStore.textAt(cues, 2500))
        assertEquals("three", SubtitleStore.textAt(cues, 3500))
    }

    @Test
    fun `cache file name is deterministic and distinct per url`() {
        val a = SubtitleStore.nameFor("https://example.test/a/en")
        val b = SubtitleStore.nameFor("https://example.test/a/en")
        val c = SubtitleStore.nameFor("https://example.test/b/en")
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertTrue(a.endsWith(".sub"))
        assertEquals(68, a.length)
    }
}
