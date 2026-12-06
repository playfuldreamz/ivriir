package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins the swap-timing field arithmetic. A fake clock keeps it deterministic. */
class SwapTimingTest {

    private fun timingAt(startMs: Long) = SwapTiming("rescued") { startMs }

    @Test
    fun `blackout is first frame minus applied`() {
        var now = 1_000L
        val t = SwapTiming("rescue") { now }
        now = 5_000; t.handoff(oldPositionMs = 90_000)
        now = 6_000; t.applied()
        now = 6_450; t.firstFrame(newPositionMs = 90_050)
        assertEquals(450L, t.blackoutMs)
    }

    @Test
    fun `position drift is new minus old and can be negative`() {
        var now = 0L
        val t = SwapTiming("rescue") { now }
        now = 100; t.handoff(oldPositionMs = 90_000)
        now = 200; t.applied()
        now = 300; t.firstFrame(newPositionMs = 87_500)   // 2.5 s rewind
        assertEquals(-2_500L, t.posDriftMs)
    }

    @Test
    fun `total swap spans trigger to first frame`() {
        var now = 10_000L
        val t = SwapTiming("rescue") { now }
        now = 22_000; t.handoff(oldPositionMs = 5_000)
        now = 22_500; t.applied()
        now = 23_000; t.firstFrame(newPositionMs = 5_010)
        assertEquals(13_000L, t.totalSwapMs)
    }

    @Test
    fun `handoff span is measured from the trigger`() {
        var now = 1_000L
        val t = SwapTiming("rescue") { now }
        now = 13_000; t.handoff(oldPositionMs = 0)
        assertEquals(12_000L, t.handoffMs)
    }

    @Test
    fun `unmeasured fields print as a dash`() {
        val t = timingAt(0)
        val line = t.line("aborted")
        assertTrue(line.contains("blackout_ms=-"))
        assertTrue(line.contains("pos_drift_ms=-"))
        assertTrue(line.contains("total_swap_ms=-"))
    }

    @Test
    fun `line carries the measured values and the outcome`() {
        var now = 0L
        val t = SwapTiming("menu") { now }
        now = 100; t.handoff(oldPositionMs = 10_000)
        now = 200; t.applied()
        now = 250; t.firstFrame(newPositionMs = 10_030)
        val line = t.line("committed")
        assertTrue(line.contains("trigger=menu"))
        assertTrue(line.contains("blackout_ms=50"))
        assertTrue(line.contains("pos_drift_ms=30"))
        assertTrue(line.contains("outcome=committed"))
    }

    @Test
    fun `blackout never goes negative even if the frame clock precedes applied`() {
        var now = 5_000L
        val t = SwapTiming("rescue") { now }
        now = 5_000; t.applied()
        now = 4_900; t.firstFrame(0)
        assertEquals(0L, t.blackoutMs)
    }
}
