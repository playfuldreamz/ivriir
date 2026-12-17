package com.ivriir.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AvcSpsTest {
    private class BitWriter {
        private val bits = StringBuilder()
        fun u(v: Int, n: Int) { for (i in n - 1 downTo 0) bits.append((v shr i) and 1) }
        fun ue(v: Int) {
            val code = v + 1
            val len = 32 - Integer.numberOfLeadingZeros(code)
            repeat(len - 1) { bits.append('0') }
            for (i in len - 1 downTo 0) bits.append((code shr i) and 1)
        }
        fun bytes(): ByteArray {
            bits.append('1') // rbsp_trailing_bits
            while (bits.length % 8 != 0) bits.append('0')
            return ByteArray(bits.length / 8) { i ->
                var b = 0
                for (j in 0 until 8) b = (b shl 1) or (bits[i * 8 + j] - '0')
                b.toByte()
            }
        }
    }

    private fun sps(widthMbs: Int, heightMapUnits: Int, cropBottom: Int = 0): ByteArray {
        val w = BitWriter()
        w.u(66, 8) // baseline
        w.u(0, 8)
        w.u(40, 8)
        w.ue(0) // sps id
        w.ue(0) // log2_max_frame_num_minus4
        w.ue(0) // pic_order_cnt_type
        w.ue(0) // log2_max_pic_order_cnt_lsb_minus4
        w.ue(4) // max_num_ref_frames
        w.u(0, 1)
        w.ue(widthMbs - 1)
        w.ue(heightMapUnits - 1)
        w.u(1, 1) // frame_mbs_only_flag
        w.u(1, 1) // direct_8x8_inference_flag
        if (cropBottom > 0) {
            w.u(1, 1)
            w.ue(0); w.ue(0); w.ue(0); w.ue(cropBottom)
        } else {
            w.u(0, 1)
        }
        w.u(0, 1) // vui_parameters_present_flag
        return byteArrayOf(0x67.toByte()) + w.bytes()
    }

    @Test
    fun `parses 1080p and 720p baseline SPS`() {
        assertEquals(1920 to 1080, AvcSps.parseSps(sps(120, 68, cropBottom = 4)))
        assertEquals(1280 to 720, AvcSps.parseSps(sps(80, 45)))
        assertNull(AvcSps.parseSps(byteArrayOf(0x67, 0x00)))
    }

    @Test
    fun `extracts dimensions from synthetic mpeg-ts packets`() {
        val nal = sps(120, 68, cropBottom = 4)
        val annexB = byteArrayOf(0, 0, 0, 1) + nal
        val p = ByteArray(188) { 0xFF.toByte() }
        p[0] = 0x47
        p[1] = 0x41 // PUSI on first packet, PID 0x100
        p[2] = 0x00
        p[3] = 0x10 // payload only
        var pos = 4
        // PES header (9 bytes) + no optional header, followed by the Annex B SPS NAL.
        byteArrayOf(0x00, 0x00, 0x01, 0xE0.toByte(), 0x00, 0x00, 0x80.toByte(), 0x00, 0x00).copyInto(p, pos)
        pos += 9
        annexB.copyInto(p, pos)
        assertEquals(1920 to 1080, AvcSps.parseTsDimensions(p))
    }

    @Test
    fun `non-ts or garbage returns null`() {
        assertNull(AvcSps.parseTsDimensions(ByteArray(400)))
        assertNull(AvcSps.parseTsDimensions(ByteArray(0)))
    }
}
