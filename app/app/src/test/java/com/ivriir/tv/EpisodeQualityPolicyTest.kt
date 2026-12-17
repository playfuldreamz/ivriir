package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EpisodeQualityPolicyTest {
    @Test
    fun `checking episode hides checkmarks but keeps rungs for rendering`() {
        val q = EpisodeQuality.checking()
        assertTrue(q.checking)
        assertFalse(q.has720)
        assertFalse(q.has1080)
        assertFalse(q.has4k)
        assertEquals("3/4", episodeQualityKey(3, 4))
    }

    @Test
    fun `source capability lights rungs only when device can decode them`() {
        val tv = EpisodeQuality.ready(2160, "vidfast", deviceCapRung = 2160)
        assertTrue(tv.has720)
        assertTrue(tv.has1080)
        assertTrue(tv.has4k)
        val emulator = EpisodeQuality.ready(2160, "vidfast", deviceCapRung = 1080)
        assertTrue(emulator.has720)
        assertTrue(emulator.has1080)
        assertFalse(emulator.has4k)
        val only720 = EpisodeQuality.ready(720, "vixsrc", deviceCapRung = 2160)
        assertTrue(only720.has720)
        assertFalse(only720.has1080)
        assertFalse(only720.has4k)
    }

    @Test
    fun `low single-rendition vidfast never outranks vixsrc 720`() {
        assertFalse(EpisodeSourcePolicy.preferVidfast(true, 360, 0, 720))
        assertFalse(EpisodeSourcePolicy.preferVidfast(false, 0, 0, 720))
        assertTrue(EpisodeSourcePolicy.preferVidfast(true, 720, 0, 720))
        assertTrue(EpisodeSourcePolicy.preferVidfast(true, 1080, 0, 720))
        assertFalse(EpisodeSourcePolicy.preferVidfast(true, 720, 1080, 720))
        // Equal rung: the cached engine source wins over a fresh vidfast mint.
        assertFalse(EpisodeSourcePolicy.preferVidfast(true, 1080, 1080, 720))
        assertTrue(EpisodeSourcePolicy.preferVidfast(true, 2160, 1080, 720))
        // Sole vidfast source is still primary when nothing better is proven.
        assertTrue(EpisodeSourcePolicy.preferVidfast(true, 360, 0, 0))
    }

    @Test
    fun `checking episode with device cap still hides checks`() {
        val q = EpisodeQuality.checking(deviceCapRung = 1080)
        assertTrue(q.checking)
        assertFalse(q.has720)
        assertFalse(q.has1080)
        assertFalse(q.has4k)
    }

    @Test
    fun `auto picks highest decodable rung while explicit pin caps it`() {
        assertEquals(2160, QualityMenuPolicy.bestAvailable(null, 2160, 2160))
        assertEquals(1080, QualityMenuPolicy.bestAvailable(null, 1080, 2160))
        assertEquals(1080, QualityMenuPolicy.bestAvailable(1080, 2160, 2160))
        assertEquals(720, QualityMenuPolicy.bestAvailable(720, 2160, 2160))
        assertEquals(720, QualityMenuPolicy.bestAvailable(null, 2160, 720))
    }

    @Test
    fun `auto and explicit 2160 both allow best quality 4k`() {
        assertTrue(QualityMenuPolicy.allowsBest4k(null))
        assertTrue(QualityMenuPolicy.allowsBest4k(2160))
        assertFalse(QualityMenuPolicy.allowsBest4k(1080))
        assertFalse(QualityMenuPolicy.allowsBest4k(720))
    }

    @Test
    fun `vixsrc 720 episode with 4k vidfast offers both 1080 and 4k switches on uhd device`() {
        val rows = QualityMenuPolicy.rows(
            streamRungs = listOf(720, 480),
            kbpsByRung = mapOf(720 to 2150, 480 to 1200),
            activeRung = 720,
            currentPin = null,
            deviceCapRung = 2160,
            vidfastTopRung = 2160,
            alreadyVidfast = false,
        )
        val labels = rows.map { it.rung }
        assertEquals(listOf(null, 2160, 1080, 720, 480), labels)
        assertTrue(rows.first().selected)
        assertEquals(listOf(2160, 1080), rows.filter { it.switchViaVidfast }.map { it.rung })
        assertEquals(listOf(720, 480), rows.filter { it.variant }.map { it.rung })
    }

    @Test
    fun `1080 device gets 1080 switch but never a 4k switch or rendition`() {
        val rows = QualityMenuPolicy.rows(
            streamRungs = listOf(720, 480),
            kbpsByRung = mapOf(720 to 2150, 480 to 1200),
            activeRung = 480,
            currentPin = null,
            deviceCapRung = 1080,
            vidfastTopRung = 2160,
            alreadyVidfast = false,
        )
        assertEquals(listOf(null, 1080, 720, 480), rows.map { it.rung })
        assertEquals(listOf(1080), rows.filter { it.switchViaVidfast }.map { it.rung })
    }

    @Test
    fun `vidfast stream shows its real variants and no source switch rows`() {
        val rows = QualityMenuPolicy.rows(
            streamRungs = listOf(2160, 1080, 720, 480),
            kbpsByRung = mapOf(2160 to 15856, 1080 to 6023, 720 to 3057, 480 to 1298),
            activeRung = 1080,
            currentPin = 1080,
            deviceCapRung = 2160,
            vidfastTopRung = 2160,
            alreadyVidfast = true,
        )
        assertEquals(listOf(null, 2160, 1080, 720, 480), rows.map { it.rung })
        assertTrue(rows.none { it.switchViaVidfast })
        assertTrue(rows.first { it.rung == 1080 }.selected)
        assertFalse(rows.first { it.rung == null }.selected)
    }

    @Test
    fun `phantom saved 2160 pin never appears on a 720-only stream`() {
        val rows = QualityMenuPolicy.rows(
            streamRungs = listOf(720, 480),
            activeRung = 720,
            currentPin = 2160,
            deviceCapRung = 2160,
            vidfastTopRung = 0,
            alreadyVidfast = false,
        )
        assertEquals(listOf(null, 720, 480), rows.map { it.rung })
        assertTrue(rows.none { it.switchViaVidfast })
        assertTrue(rows.none { it.rung == 2160 })
    }

    @Test
    fun `stream already 1080 only offers 4k switch when vidfast proves 2160`() {
        val rows = QualityMenuPolicy.rows(
            streamRungs = listOf(1080, 720),
            kbpsByRung = mapOf(1080 to 4692, 720 to 2628),
            activeRung = 1080,
            currentPin = null,
            deviceCapRung = 2160,
            vidfastTopRung = 2160,
            alreadyVidfast = false,
        )
        assertEquals(listOf(null, 2160, 1080, 720), rows.map { it.rung })
        assertEquals(listOf(2160), rows.filter { it.switchViaVidfast }.map { it.rung })
    }

    @Test
    fun `sustainable rung follows measured link with conservative headroom`() {
        // TV measurement 2026-12-16: 3.2-5.4 Mbps bursty link. 480p needs 2.36 Mbps, 720p
        // 5.56, 1080p 10.96, 4K 28.87 with the 0.55 safety fraction.
        assertEquals(480, QualityMenuPolicy.sustainableRung(4.0, 2160))
        assertEquals(480, QualityMenuPolicy.sustainableRung(5.4, 2160))
        assertEquals(720, QualityMenuPolicy.sustainableRung(6.0, 2160))
        assertEquals(720, QualityMenuPolicy.sustainableRung(10.0, 2160))
        assertEquals(1080, QualityMenuPolicy.sustainableRung(12.0, 2160))
        assertEquals(2160, QualityMenuPolicy.sustainableRung(30.0, 2160))
        assertEquals(1080, QualityMenuPolicy.sustainableRung(30.0, 1080))
        assertEquals(480, QualityMenuPolicy.sustainableRung(0.0, 2160))
        assertEquals(6030, QualityMenuPolicy.bitrateKbps(1080))
    }

    @Test
    fun `required link mbps matches bitrate over headroom fraction`() {
        assertEquals(5.5581, QualityMenuPolicy.requiredMbps(720), 0.001)
        assertEquals(28.8709, QualityMenuPolicy.requiredMbps(2160), 0.001)
    }

    @Test
    fun `vidfast 1080 top does not advertise 4k`() {
        val rows = QualityMenuPolicy.rows(
            streamRungs = listOf(720, 480),
            activeRung = 720,
            currentPin = null,
            deviceCapRung = 2160,
            vidfastTopRung = 1080,
            alreadyVidfast = false,
        )
        assertEquals(listOf(null, 1080, 720, 480), rows.map { it.rung })
        assertEquals(listOf(1080), rows.filter { it.switchViaVidfast }.map { it.rung })
    }
}
