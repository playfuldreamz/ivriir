package com.ivriir.tv

/**
 * Times one source swap and emits a single summary line.
 *
 * The swap had no timing at all: mint duration was logged, the prefetch's byte count was thrown
 * away, and the window from tearing the old player down to the new one's first frame was invisible.
 * Everything here exists so a before/after can be compared on the same fields.
 *
 * Field meanings are fixed (changing them breaks comparability):
 *   trigger        - which entry point fired (rescue/watchdog/menu/error/stall4k)
 *   mint_ms        - the source mint
 *   prefetch_ms    - the local prefetch
 *   prefetch_bytes - bytes the prefetch pulled
 *   handoff_ms     - trigger -> the swap being applied
 *   blackout_ms    - swap applied -> the NEW player's first rendered frame (>=0)
 *   pos_drift_ms   - new player's first position minus the old player's at handoff (signed)
 *   total_swap_ms  - trigger -> first frame playing
 *
 * Not thread-safe; a swap is a single coalesced flow. Clock is injected for tests.
 */
class SwapTiming(
    val trigger: String,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private val startedAt = clock()
    private var mintMs = -1L
    private var prefetchMs = -1L
    private var prefetchBytes = -1L
    private var handoffAt = -1L
    private var appliedAt = -1L
    private var firstFrameAt = -1L
    private var oldPosAtHandoff = -1L
    private var newPosAtFirstFrame = -1L

    fun minted(ms: Long) { mintMs = ms }
    fun prefetched(ms: Long, bytes: Long) { prefetchMs = ms; prefetchBytes = bytes }

    /** The moment the swap is decided on: old position is sampled here. */
    fun handoff(oldPositionMs: Long) {
        handoffAt = clock()
        oldPosAtHandoff = oldPositionMs
    }

    /** The moment the new source is actually installed. */
    fun applied() { appliedAt = clock() }

    /** First rendered frame of the new player, at [newPositionMs]. */
    fun firstFrame(newPositionMs: Long) {
        firstFrameAt = clock()
        newPosAtFirstFrame = newPositionMs
    }

    val handoffMs: Long get() = elapsedTo(handoffAt)
    val blackoutMs: Long
        get() = if (appliedAt < 0 || firstFrameAt < 0) -1 else (firstFrameAt - appliedAt).coerceAtLeast(0)
    val totalSwapMs: Long
        get() = if (firstFrameAt < 0) -1 else firstFrameAt - startedAt

    /**
     * New minus old. Negative means the new stream starts behind (a rewind, i.e. repeated
     * dialogue); positive means it skipped ahead. Only meaningful once both are known.
     */
    val posDriftMs: Long
        get() = if (oldPosAtHandoff < 0 || newPosAtFirstFrame < 0) Long.MIN_VALUE
                else newPosAtFirstFrame - oldPosAtHandoff

    private fun elapsedTo(t: Long): Long = if (t < 0) -1 else t - startedAt

    /** The one line. Unmeasured fields print as `-`. */
    fun line(outcome: String): String =
        "swap trigger=$trigger mint_ms=${show(mintMs)} prefetch_ms=${show(prefetchMs)} " +
            "prefetch_bytes=${show(prefetchBytes)} handoff_ms=${show(handoffMs)} " +
            "blackout_ms=${show(blackoutMs)} " +
            "pos_drift_ms=${if (posDriftMs == Long.MIN_VALUE) "-" else posDriftMs.toString()} " +
            "total_swap_ms=${show(totalSwapMs)} outcome=$outcome"

    private fun show(v: Long) = if (v < 0) "-" else v.toString()

    companion object {
        const val TAG = "IvriirDiag"

        /** Emit the line. Always safe to call; logs even for aborted swaps so failures are visible. */
        fun emit(t: SwapTiming, outcome: String) {
            android.util.Log.i(TAG, t.line(outcome))
        }
    }
}
