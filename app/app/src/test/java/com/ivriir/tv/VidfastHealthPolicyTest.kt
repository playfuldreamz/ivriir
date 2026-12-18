package com.ivriir.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VidfastHealthPolicyTest {
    @Test
    fun `accepts 200 and 206 ranges with bytes`() {
        assertTrue(vidfastSegmentHealthy(200, 1024))
        assertTrue(vidfastSegmentHealthy(206, 1))
    }

    @Test
    fun `rejects 503 or empty bodies`() {
        assertFalse(vidfastSegmentHealthy(503, 1024))
        assertFalse(vidfastSegmentHealthy(200, 0))
        assertFalse(vidfastSegmentHealthy(206, 0))
        assertFalse(vidfastSegmentHealthy(0, 0))
        assertFalse(vidfastSegmentHealthy(404, 120))
    }
}
