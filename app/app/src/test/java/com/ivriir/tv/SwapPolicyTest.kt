package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the prefetch window (real #EXTINF durations, not a fixed 4 s) and the handoff state machine.
 * The window cases are the measured bug: the old prefetch warmed segment 0 wherever the playhead was.
 */
class SwapPolicyTest {

    private fun playlist(vararg secs: Double) = MediaPlaylist(
        segments = (0 until secs.size).map { "https://cdn/s$it.ts" },
        durationsSec = secs.toList().toDoubleArray(),
        initSegment = null,
    )

    // --- window -------------------------------------------------------------------------------

    @Test
    fun `window is centred on the playhead segment with a back margin`() {
        // 6 s segments; playhead 600 s -> segment 100, window 99..103.
        val pl = playlist(*DoubleArray(400) { 6.0 })
        val w = SwapPolicy.prefetchWindow(pl, 600_000)
        assertEquals(99, w.first)
        assertEquals(103, w.last)
    }

    @Test
    fun `back margin clamps at the very start`() {
        val pl = playlist(4.0, 4.0, 4.0)
        assertEquals(0, SwapPolicy.prefetchWindow(pl, 0).first)
    }

    @Test
    fun `variable durations map to the right segment`() {
        // 4 s segments for 100 s, then 6 s segments.
        val durs = DoubleArray(120) { if (it < 25) 4.0 else 6.0 }
        val pl = playlist(*durs)
        // 100 s exactly is the first 6 s segment (index 25).
        assertEquals(25, pl.indexAt(100_000))
        val w = SwapPolicy.prefetchWindow(pl, 100_000)
        assertEquals(24, w.first)   // back margin
        assertEquals(28, w.last)
    }

    @Test
    fun `window clamps at the end`() {
        val pl = playlist(6.0, 6.0, 6.0)
        val w = SwapPolicy.prefetchWindow(pl, 12_500)
        assertEquals(1, w.first)
        assertEquals(2, w.last)
    }

    @Test
    fun `window at the very start is the first segment`() {
        val pl = playlist(4.0, 4.0, 4.0)
        assertEquals(0, SwapPolicy.prefetchWindow(pl, 0).first)
    }

    @Test
    fun `empty playlist yields an empty window`() {
        assertTrue(SwapPolicy.prefetchWindow(playlist(), 5_000).isEmpty())
    }

    // --- pre-cue ------------------------------------------------------------------------------

    @Test
    fun `precue sits ahead of the playhead`() {
        val pl = playlist(*DoubleArray(100) { 6.0 })
        val target = SwapPolicy.precueTargetMs(pl, 300_000)
        assertTrue("target must be ahead", target > 300_000)
    }

    @Test
    fun `precue stays inside the prefetched window`() {
        val pl = playlist(*DoubleArray(100) { 6.0 })
        val w = SwapPolicy.prefetchWindow(pl, 300_000)
        val target = SwapPolicy.precueTargetMs(pl, 300_000)
        val windowEnd = pl.startOf(w.last) + 6_000
        assertTrue("target must be inside the window end", target <= windowEnd)
    }

    // --- tolerance ----------------------------------------------------------------------------

    @Test
    fun `drift tolerance is 250 ms either way`() {
        assertTrue(SwapPolicy.withinTolerance(250))
        assertTrue(SwapPolicy.withinTolerance(-250))
        assertFalse(SwapPolicy.withinTolerance(251))
        assertFalse(SwapPolicy.withinTolerance(-251))
    }

    // --- targetedIndex: a swap targets the appended candidate, never attempt+1 -----------------

    @Test
    fun `swap from two cached candidates lands on the appended vidfast, not vixsrc`() {
        // [cinesrc, vixsrc] then one append (vidfast) -> index 2. attempt+1 would give 1 (vixsrc),
        // which is the bug measured on the TV.
        assertEquals(2, SwapPolicy.targetedIndex(baseCount = 2, extraCountIncludingNew = 1))
        assertTrue(SwapPolicy.targetedIndex(2, 1) != 1)
    }

    @Test
    fun `a second append targets the newest candidate`() {
        assertEquals(3, SwapPolicy.targetedIndex(baseCount = 2, extraCountIncludingNew = 2))
    }

    @Test
    fun `single base candidate still appends past it`() {
        assertEquals(1, SwapPolicy.targetedIndex(baseCount = 1, extraCountIncludingNew = 1))
    }

    @Test
    fun `no candidates never yields a negative index`() {
        assertEquals(0, SwapPolicy.targetedIndex(baseCount = 0, extraCountIncludingNew = 0))
    }

    // --- state machine ------------------------------------------------------------------------

    @Test
    fun `happy path reaches committed`() {
        var s = SwapPolicy.next(SwapPolicy.State.IDLE, SwapPolicy.Event.START)!!
        for (e in listOf(
            SwapPolicy.Event.MINTED,
            SwapPolicy.Event.PREFETCHED,
            SwapPolicy.Event.PREPARED,
            SwapPolicy.Event.FIRST_FRAME,
        )) {
            s = SwapPolicy.next(s, e)!!
        }
        assertEquals(SwapPolicy.State.COMMITTED, s)
        assertTrue(SwapPolicy.isTerminal(s))
    }

    @Test
    fun `standby codec failure aborts from standby`() {
        val s = SwapPolicy.next(SwapPolicy.State.STANDBY, SwapPolicy.Event.FAIL)
        assertEquals(SwapPolicy.State.ABORTED, s)
    }

    @Test
    fun `a frame without prepare is illegal`() {
        assertNull(SwapPolicy.next(SwapPolicy.State.STANDBY, SwapPolicy.Event.FIRST_FRAME))
    }

    @Test
    fun `terminal states accept nothing`() {
        assertNull(SwapPolicy.next(SwapPolicy.State.COMMITTED, SwapPolicy.Event.FIRST_FRAME))
        assertNull(SwapPolicy.next(SwapPolicy.State.ABORTED, SwapPolicy.Event.START))
    }

    @Test
    fun `timeout is reachable from every pre-frame stage`() {
        for (s in listOf(
            SwapPolicy.State.MINTING,
            SwapPolicy.State.PREFETCHING,
            SwapPolicy.State.STANDBY,
            SwapPolicy.State.AWAITING_FRAME,
        )) {
            assertEquals(SwapPolicy.State.TIMEOUT, SwapPolicy.next(s, SwapPolicy.Event.EXPIRE))
        }
    }
}
