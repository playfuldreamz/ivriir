package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for the pure decisions behind pre-cache, OSD text, focus and slow-load failover. */
class PlayerUiPolicyTest {
    private val rungs = mapOf(2160 to 15879, 1080 to 6030, 720 to 3057, 480 to 1299)

    @Test
    fun `healthy 45 to 80 Mbps link selects 4K on UHD device`() {
        for (mbps in listOf(45.0, 60.0, 80.0)) {
            val plan = QualityMenuPolicy.prefetchPlan(mbps, rungs, 2160, savedPin = null)
            assertEquals("sustainable at $mbps", 2160, plan?.sustainableRung)
            assertEquals("prefetch at $mbps", 2160, plan?.prefetchRung)
        }
    }

    @Test
    fun `degraded 5 Mbps link never selects 1080 or 4K`() {
        val plan = QualityMenuPolicy.prefetchPlan(5.0, rungs, 2160, savedPin = null)
        assertEquals(480, plan?.prefetchRung)
        assertEquals(480, plan?.sustainableRung)
        // 6 Mbps carries 720p with 45% headroom; still nowhere near 1080/4K.
        val plan6 = QualityMenuPolicy.prefetchPlan(6.0, rungs, 2160, savedPin = null)
        assertEquals(720, plan6?.prefetchRung)
        // A too-slow pin cannot force 4K prefetch: ceiling stays link-sustainable.
        val pinnedSlow = QualityMenuPolicy.prefetchPlan(5.0, rungs, 2160, savedPin = 2160)
        assertEquals(480, pinnedSlow?.prefetchRung)
    }

    @Test
    fun `pin QA pin and contract cap the prefetch rung`() {
        assertEquals(
            1080,
            QualityMenuPolicy.prefetchPlan(80.0, rungs, 2160, savedPin = 1080)?.prefetchRung,
        )
        assertEquals(
            720,
            QualityMenuPolicy.prefetchPlan(80.0, rungs, 2160, savedPin = 720)?.prefetchRung,
        )
        assertEquals(
            1080,
            QualityMenuPolicy.prefetchPlan(80.0, rungs, 2160, savedPin = null, contractRung = 1080)?.prefetchRung,
        )
    }

    @Test
    fun `1080 capped device never prefetches 4K even on fast link`() {
        val plan = QualityMenuPolicy.prefetchPlan(80.0, rungs, 1080, savedPin = null, climbRung = 2160)
        assertEquals(1080, plan?.maxRung)
        assertEquals(1080, plan?.prefetchRung)
        assertEquals(1080, plan?.sustainableRung)
    }

    @Test
    fun `no rungs or unknown link skips pre-cache`() {
        assertNull(QualityMenuPolicy.prefetchPlan(80.0, emptyMap(), 2160, savedPin = null))
        assertNull(QualityMenuPolicy.prefetchPlan(0.0, rungs, 2160, savedPin = null))
        // Only a rung below 480 available -> plan exists but nothing to prefetch.
        val lowOnly = QualityMenuPolicy.prefetchPlan(80.0, mapOf(360 to 700), 2160, savedPin = null)
        assertNull(lowOnly?.prefetchRung)
    }

    @Test
    fun `quality menu labels explain unreachable rungs with required Mbps`() {
        val rungs = mapOf(2160 to 15879, 1080 to 6030, 720 to 3057, 480 to 1299)
        assertEquals(
            "2160p (4K) \u00b7 needs ~29 Mbps",
            QualityMenuPolicy.labelWithLinkHint("2160p (4K)", 2160, 5.5, rungs),
        )
        assertEquals(
            "1080p \u00b7 needs ~11 Mbps",
            QualityMenuPolicy.labelWithLinkHint("1080p", 1080, 5.5, rungs),
        )
        // Reachable rung or unknown link keeps the row label untouched.
        assertEquals("480p", QualityMenuPolicy.labelWithLinkHint("480p", 480, 5.5, rungs))
        assertEquals("2160p (4K)", QualityMenuPolicy.labelWithLinkHint("2160p (4K)", 2160, 29.0, rungs))
        assertEquals("2160p (4K)", QualityMenuPolicy.labelWithLinkHint("2160p (4K)", 2160, 0.0, rungs))
    }

    @Test
    fun `refusal banner names rung required Mbps and measured link`() {
        assertEquals(
            "2160p (4K) needs ~29 Mbps - link 5.5 Mbps",
            QualityMenuPolicy.refusalMessage(2160, 5.5),
        )
        assertEquals(
            "1080p needs ~11 Mbps - link 0.1 Mbps",
            QualityMenuPolicy.refusalMessage(1080, 0.1),
        )
    }

    @Test
    fun `debug OSD formats LINK CEIL PIN ACTIVE and BUF`() {
        val auto = DebugOsdPolicy.texts(
            initialLinkMbps = 80.66,
            ceilingRung = 2160,
            pinRung = null,
            pinTooSlow = false,
            activeHeight = 2160,
            backend = "vidfast-direct",
            aheadSec = 41,
        )
        assertEquals("LINK 80.7 Mbps  CEIL 2160p (4K)  AUTO", auto.linkLine)
        assertEquals("ACTIVE 2160p (4K)  vidfast-direct  BUF 41s", auto.activeLine)

        val pinned = DebugOsdPolicy.texts(
            initialLinkMbps = 5.5,
            ceilingRung = 480,
            pinRung = 2160,
            pinTooSlow = true,
            activeHeight = 480,
            backend = "vidfast-direct",
            aheadSec = 50,
        )
        assertEquals("LINK 5.5 Mbps  CEIL 480p  PIN 2160p (4K) > LINK", pinned.linkLine)
        assertEquals("ACTIVE 480p  vidfast-direct  BUF 50s", pinned.activeLine)

        val unknown = DebugOsdPolicy.texts(0.0, 720, 1080, false, null, "", 0)
        assertEquals("LINK ? Mbps  CEIL 720p  PIN 1080p", unknown.linkLine)
        assertEquals("ACTIVE -  -  BUF 0s", unknown.activeLine)
    }

    @Test
    fun `detail root focus redirects when PLAY ready or retry available`() {
        assertTrue(DetailFocusPolicy.shouldRedirectRootFocus(ready = true, canRetry = false))
        assertTrue(DetailFocusPolicy.shouldRedirectRootFocus(ready = false, canRetry = true))
        assertFalse(DetailFocusPolicy.shouldRedirectRootFocus(ready = false, canRetry = false))
    }

    @Test
    fun `prefetch cancel gate stops on cancellation or deadline`() {
        assertFalse(PrefetchCancelPolicy.shouldStop(true, 1_000, 9_000))
        assertTrue(PrefetchCancelPolicy.shouldStop(false, 1_000, 9_000))
        assertFalse(PrefetchCancelPolicy.shouldStop(true, 9_000, 9_000))
        assertTrue(PrefetchCancelPolicy.shouldStop(true, 9_001, 9_000))
    }

    @Test
    fun `slow-load failover requires playing state slow active load and low buffer`() {
        assertTrue(SlowLoadPolicy.shouldPreempt(true, true, 8_000, 12_000))
        assertTrue(SlowLoadPolicy.shouldPreempt(true, true, 8_492, 9_979))
        assertFalse(SlowLoadPolicy.shouldPreempt(false, true, 20_000, 1_000)) // paused
        assertFalse(SlowLoadPolicy.shouldPreempt(true, false, 20_000, 1_000)) // pre-playback
        assertFalse(SlowLoadPolicy.shouldPreempt(true, true, 7_999, 9_000)) // not slow yet
        assertFalse(SlowLoadPolicy.shouldPreempt(true, true, 9_000, 12_001)) // healthy buffer
        assertFalse(SlowLoadPolicy.shouldPreempt(true, true, 9_000, -1)) // bad value
    }
}
