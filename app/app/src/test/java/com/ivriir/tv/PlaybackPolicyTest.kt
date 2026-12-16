package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the cold-title policy. Each case is the measured situation that motivated the rule, so
 * reverting the logic makes these fail rather than silently re-shipping the bug.
 */
class PlaybackPolicyTest {

    // --- tooColdFor: the 1080p rescue must fire on a starving origin ---------------------------

    @Test
    fun `1080p on a measured 1692 kbps origin is too cold`() {
        // TV measurement 2026-12-06: cinesrc at 1692 kbps decoded one 1080p frame then drained.
        assertTrue(PlaybackPolicy.tooColdFor(1080, 1.692))
    }

    @Test
    fun `1080p just under 6 Mbps is still too cold`() {
        assertTrue(PlaybackPolicy.tooColdFor(1080, 5.9))
    }

    @Test
    fun `1080p at 6 Mbps is not too cold any more`() {
        assertFalse(PlaybackPolicy.tooColdFor(1080, 6.0))
    }

    @Test
    fun `1080p on a healthy origin is not too cold`() {
        assertFalse(PlaybackPolicy.tooColdFor(1080, 25.0))
    }

    @Test
    fun `4K keeps the derived target, not the flat 6 Mbps`() {
        // 2160 * 6 = 12960 kbps. A 10 Mbps link is fine for 1080p but not for 4K.
        assertTrue(PlaybackPolicy.tooColdFor(2160, 10.0))
        assertFalse(PlaybackPolicy.tooColdFor(1080, 10.0))
    }

    @Test
    fun `no height or no sample never rescues`() {
        assertFalse(PlaybackPolicy.tooColdFor(null, 0.5))
        assertFalse(PlaybackPolicy.tooColdFor(1080, 0.0))
    }

    // --- fastEnoughFor ----------------------------------------------------------------------

    @Test
    fun `2x the target rate is fast enough`() {
        // 1080 * 6 * 2 = 12960 kbps
        assertTrue(PlaybackPolicy.fastEnoughFor(1080, 13.0))
        assertFalse(PlaybackPolicy.fastEnoughFor(1080, 12.9))
    }

    // --- coldRescue: an explicit ask must not be downgraded to the 720p source -----------------

    @Test
    fun `explicit 1080p rescue goes to vidfast, not vixsrc`() {
        // vixsrc tops out at 720p; measured on the TV a requested 1080p ended at 854x462.
        assertEquals(PlaybackPolicy.ColdRescue.VIDFAST, PlaybackPolicy.coldRescue(1080))
    }

    @Test
    fun `explicit 2160p rescue goes to vidfast`() {
        assertEquals(PlaybackPolicy.ColdRescue.VIDFAST, PlaybackPolicy.coldRescue(2160))
    }

    @Test
    fun `Auto keeps the quick vixsrc rescue`() {
        assertEquals(PlaybackPolicy.ColdRescue.VIXSRC, PlaybackPolicy.coldRescue(null))
        assertEquals(PlaybackPolicy.ColdRescue.VIXSRC, PlaybackPolicy.coldRescue(0))
        assertEquals(PlaybackPolicy.ColdRescue.VIXSRC, PlaybackPolicy.coldRescue(720))
    }

    // --- pinFloor: a min floor for 1080p only, none at 4K ------------------------------------

    @Test
    fun `1080p pin gets a 1080-class width floor that admits wide encodes`() {
        assertEquals(1440 to 720, PlaybackPolicy.pinFloor(1080))
    }

    @Test
    fun `standard rung maps wide 1080 by height, 720 crops by width`() {
        assertEquals(1080, PlaybackPolicy.standardRung(2592, 1080))
        assertEquals(1080, PlaybackPolicy.standardRung(1920, 800))
        assertEquals(720, PlaybackPolicy.standardRung(1280, 640))
        assertEquals(720, PlaybackPolicy.standardRung(1728, 720))
        assertEquals(480, PlaybackPolicy.standardRung(852, 480))
        assertEquals(2160, PlaybackPolicy.standardRung(3840, 1600))
    }

    @Test
    fun `cinema wide 4K and vidfast wide 1080 normalize to the right rung`() {
        // Sidesteps the 2076->1440/1080 height-only misclassification: 3840x2076 is a 4K
        // rendition, 1996x1080 is 1080-class, 1332x720 is 720-class.
        assertEquals(2160, PlaybackPolicy.standardRung(3840, 2076))
        assertEquals(1080, PlaybackPolicy.standardRung(1996, 1080))
        assertEquals(720, PlaybackPolicy.standardRung(1332, 720))
    }

    @Test
    fun `standby ceiling admits wide encodes at every rung`() {
        val c1080 = PlaybackPolicy.ceilingFor(1080)
        val c720 = PlaybackPolicy.ceilingFor(720)
        val c2160 = PlaybackPolicy.ceilingFor(2160)
        assertTrue(c1080.first >= 1996 && c1080.second >= 1080)
        assertTrue(c720.first >= 1332 && c720.second >= 720)
        assertTrue(c2160.first >= 3840 && c2160.second >= 2076)
    }

    @Test
    fun `4K pin gets the 1080-class floor so 720 is excluded but 1080 stays eligible`() {
        // Measured on the TV: a 3840 floor excluded the 1080 the source served and the frame never
        // left 1920x1080.
    assertEquals(1440 to 720, PlaybackPolicy.pinFloor(2160))
    }

    @Test
    fun `no pin or unknown height gets no floor`() {
        assertEquals(0 to 0, PlaybackPolicy.pinFloor(null))
        assertEquals(0 to 0, PlaybackPolicy.pinFloor(0))
    }

    @Test
    fun `720p pin gets a matching floor`() {
        assertEquals(960 to 720, PlaybackPolicy.pinFloor(720))
        // A 480p pin must admit the 480p track (the old 640x720 floor excluded it).
        assertEquals(640 to 480, PlaybackPolicy.pinFloor(480))
    }

    // --- stalled ----------------------------------------------------------------------------

    @Test
    fun `frozen past the window triggers`() {
        assertTrue(PlaybackPolicy.stalled(pos = 1000, lastPos = 1000, stallSince = 5_000, now = 16_000))
    }

    @Test
    fun `a position that moved past lastPos does not trigger`() {
        assertFalse(PlaybackPolicy.stalled(2000, 1000, stallSince = 5_000, now = 99_000))
    }

    @Test
    fun `advancing but not armed does not trigger`() {
        // stallSince 0 means the detector has not armed yet.
        assertFalse(PlaybackPolicy.stalled(1000, 1000, stallSince = 0, now = 99_999))
    }

    @Test
    fun `10 s Auto tolerance fires, 9 s does not`() {
        assertTrue(PlaybackPolicy.stalled(1000, 1000, stallSince = 1_000, now = 11_500))
        assertFalse(PlaybackPolicy.stalled(1000, 1000, stallSince = 1_000, now = 10_500))
    }

    /**
     * 2.39:1 encodes are 1920x800 / 3840x1608. The open pin must accept them without dropping a
     * whole tier, which is why pinFloor carries a 4:3 width floor and a 720 height floor.
     */
    @Test
    fun pinFloor_acceptsCinemaAspectRungs() {
        val (fw, fh) = PlaybackPolicy.pinFloor(1080)
        assertTrue("1920x800 should satisfy the 1080 floor", 1920 >= fw && 800 >= fh)
        assertTrue("a 720 track must NOT satisfy the 1080 floor", !(1280 >= fw && 720 >= fh))
        // 2160 uses the 1080-class floor, not (0,0): it still admits 1080 (the rung a cold
        // open lands on) but excludes 720, which a 3.2 Mbps default estimate can otherwise
        // select (2.24 < 2.628). A 3840-wide floor was the old mistake; 1440 is not.
        val (uw, uh) = PlaybackPolicy.pinFloor(2160)
        assertEquals(1440 to 720, uw to uh)
        assertTrue("2160 must stay selectable", 3840 >= uw && 2160 >= uh)
        assertTrue("1080 must stay selectable", 1920 >= uw && 1080 >= uh)
        assertTrue("720 must be excluded", !(1280 >= uw && 720 >= uh))
    }

    @Test
    fun `watchdog rescue prefers a different native backend`() {
        // Measured 2026-12-09 18:52: a stalled vidfast 4K re-minted vidfast, timed out for 30 s and
        // left the viewer on 720p while cinesrc sat healthy in the candidate list.
        val attempts = listOf("cinesrc", "vidfast-direct")
        assertEquals(0, PlaybackPolicy.watchdogAlternate(attempts, 1))
    }

    @Test
    fun `watchdog never bounces back to a backend that already stalled`() {
        val attempts = listOf("cinesrc", "vidfast-direct")
        // vidfast stalled, we moved to cinesrc; when cinesrc later stalls there is nothing to try -
        // re-minting vidfast is exactly the ping-pong this set exists to prevent.
        assertEquals(null, PlaybackPolicy.watchdogAlternate(attempts, 0, setOf("vidfast-direct", "cinesrc")))
    }

    @Test
    fun `watchdog ignores ip-bound sources and the current attempt`() {
        assertEquals(null, PlaybackPolicy.watchdogAlternate(listOf("vidfast-direct"), 0))
        assertEquals(null, PlaybackPolicy.watchdogAlternate(listOf("vixsrc-direct", "vidfast-direct"), 0))
        assertEquals(1, PlaybackPolicy.watchdogAlternate(listOf("cinesrc", "vidlink"), 0))
    }
}
