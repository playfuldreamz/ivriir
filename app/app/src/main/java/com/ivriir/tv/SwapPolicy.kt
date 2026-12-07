package com.ivriir.tv

/**
 * Pure swap decisions: which segments to prefetch, and the handoff state machine.
 *
 * Kept out of the composables so both are testable without a device. The window math exists
 * because the old prefetch always started at segment 0; measured on the emulator the playhead was
 * at segment 84, so the prefetch warmed a place 5.6 minutes away and the player re-fetched anyway.
 */
object SwapPolicy {

    /** Segments after the playhead's own segment to warm. */
    const val LOOKAHEAD = 3

    /**
     * Segments before the playhead's own segment to warm. The prefetch finishes several seconds
     * before the handoff and the old player keeps advancing, so the handoff position can sit past
     * a forward-only window; a back margin keeps the resume point cached.
     */
    const val BACKMARGIN = 1

    /** How far ahead of the live playhead Player B is pre-cued, in ms. */
    const val PRECUE_AHEAD_MS = 3_500L

    /**
     * Segments to prefetch for a swap targeting [playheadMs] in [pl].
     *
     * Returns the playhead's segment plus [LOOKAHEAD] after it, all absolute indices. Deliberately
     * starts at the playhead's own segment (its start may be behind `playheadMs`, which is fine -
     * the player needs it) and never runs past the end.
     */
    fun prefetchWindow(
        pl: MediaPlaylist,
        playheadMs: Long,
        lookahead: Int = LOOKAHEAD,
        backMargin: Int = BACKMARGIN,
    ): IntRange {
        if (pl.count == 0) return IntRange.EMPTY
        val here = pl.indexAt(playheadMs)
        val from = (here - backMargin).coerceAtLeast(0)
        val to = (here + lookahead).coerceAtMost(pl.count - 1)
        return from..to
    }

    /**
     * Target position to pre-cue Player B at: ahead of the live playhead so B already holds a frame
     * when A reaches it. Clamped inside the prefetched window so B opens onto cached bytes.
     */
    fun precueTargetMs(
        pl: MediaPlaylist,
        playheadMs: Long,
        aheadMs: Long = PRECUE_AHEAD_MS,
        lookahead: Int = LOOKAHEAD,
    ): Long {
        if (pl.count == 0) return playheadMs + aheadMs
        val window = prefetchWindow(pl, playheadMs, lookahead)
        val windowEnd = pl.startOf(window.last) + (pl.durationsSec[window.last] * 1000).toLong()
        return (playheadMs + aheadMs).coerceAtMost(windowEnd)
    }

    /** Offsets below this count as "aligned": one frame or so. */
    const val DRIFT_TOLERANCE_MS = 250L

    fun withinTolerance(driftMs: Long): Boolean = kotlin.math.abs(driftMs) <= DRIFT_TOLERANCE_MS

    /**
     * Index a swap should target after appending [extraCount] rescue candidates to [baseCount] cached
     * ones — always the LAST element.
     *
     * A blind `attempt + 1` is wrong whenever more than one candidate already exists: from
     * [cinesrc, vixsrc] (base 2) it lands on index 1 (vixsrc) instead of the appended vidfast at
     * index 2, and the pin then binds to the wrong source (measured on the TV). Indexing off the
     * appended list also survives a second swap, where a single-slot model had already lost the
     * earlier candidate.
     */
    fun targetedIndex(baseCount: Int, extraCountIncludingNew: Int): Int =
        (baseCount + extraCountIncludingNew - 1).coerceAtLeast(0)

    // ---- handoff state machine -------------------------------------------------------------

    enum class State { IDLE, MINTING, PREFETCHING, STANDBY, AWAITING_FRAME, COMMITTED, ABORTED, TIMEOUT }

    enum class Event { START, MINTED, PREFETCHED, PREPARED, FIRST_FRAME, FAIL, EXPIRE }

    /**
     * Next state, or null for an illegal transition.
     *
     * [STANDBY] and [AWAITING_FRAME] both accept [Event.FAIL]/[Event.EXPIRE] so a standby decoder
     * error or a timeout can fall aside without stranding the machine; the caller decides whether
     * that failure means "try PixelCopy" or "abort".
     */
    fun next(state: State, event: Event): State? = when (state) {
        State.IDLE -> if (event == Event.START) State.MINTING else null
        State.MINTING -> when (event) {
            Event.MINTED -> State.PREFETCHING
            Event.FAIL -> State.ABORTED
            Event.EXPIRE -> State.TIMEOUT
            else -> null
        }
        State.PREFETCHING -> when (event) {
            Event.PREFETCHED -> State.STANDBY
            Event.FAIL -> State.ABORTED
            Event.EXPIRE -> State.TIMEOUT
            else -> null
        }
        State.STANDBY -> when (event) {
            Event.PREPARED -> State.AWAITING_FRAME
            Event.FAIL -> State.ABORTED
            Event.EXPIRE -> State.TIMEOUT
            else -> null
        }
        State.AWAITING_FRAME -> when (event) {
            Event.FIRST_FRAME -> State.COMMITTED
            Event.FAIL -> State.ABORTED
            Event.EXPIRE -> State.TIMEOUT
            else -> null
        }
        State.COMMITTED, State.ABORTED, State.TIMEOUT -> null
    }

    /** Terminal states settle the swap; nothing further is awaited. */
    fun isTerminal(state: State): Boolean =
        state == State.COMMITTED || state == State.ABORTED || state == State.TIMEOUT
}
