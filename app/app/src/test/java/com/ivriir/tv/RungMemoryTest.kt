package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pins the per-title memory guardrails: 4 h TTL, involuntary-only, intersected with the live ladder. */
class RungMemoryTest {

    @Test
    fun `a remembered rung that still exists caps the contract`() {
        assertEquals(720, RungMemory.cap(2160, 720, listOf(2160, 1080, 720)))
    }

    @Test
    fun `a remembered rung rotated out of the ladder is ignored`() {
        // A 12 h re-probe can drop a rung; a stale 720 must not cap a title whose ladder is now 2160.
        assertEquals(2160, RungMemory.cap(2160, 720, listOf(2160, 1080)))
    }

    @Test
    fun `memory never raises a contract`() {
        assertEquals(1080, RungMemory.cap(1080, 2160, listOf(2160, 1080)))
    }

    @Test
    fun `no memory or unknown contract is unchanged`() {
        assertEquals(2160, RungMemory.cap(2160, null, listOf(2160)))
        assertEquals(0, RungMemory.cap(0, 720, listOf(720)))
    }
}
