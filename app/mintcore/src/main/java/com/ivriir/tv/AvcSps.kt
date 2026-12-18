package com.ivriir.tv

import java.io.ByteArrayOutputStream

/**
 * Minimal AVC (H.264) SPS dimension probe for single-rendition HLS captures.
 *
 * Some vidfast TV titles capture a media playlist directly (no `#EXT-X-STREAM-INF` master, so no
 * `RESOLUTION=` metadata). The first MPEG-TS segment still carries the H.264 SPS with the real
 * coded width/height; reading it lets us label/prewarm the stream truthfully instead of rejecting
 * it as "no variants". Pure Kotlin so it is unit-testable on the JVM.
 */
object AvcSps {
    fun parseSps(nal: ByteArray): Pair<Int, Int>? {
        if (nal.size < 4) return null
        val rbsp = unescapeRbsp(nal, 1)
        if (rbsp.size < 3) return null
        return try {
            val r = BitReader(rbsp)
            val profileIdc = r.u(8)
            r.u(8) // constraint flags + reserved
            r.u(8) // level_idc
            r.ue() // seq_parameter_set_id
            var chromaFormatIdc = 1
            var separateColourPlaneFlag = 0
            if (profileIdc in HIGH_PROFILES) {
                chromaFormatIdc = r.ue()
                if (chromaFormatIdc == 3) separateColourPlaneFlag = r.u(1)
                r.ue() // bit_depth_luma_minus8
                r.ue() // bit_depth_chroma_minus8
                r.u(1) // qpprime_y_zero_transform_bypass_flag
                if (r.u(1) == 1) { // seq_scaling_matrix_present_flag
                    val count = if (chromaFormatIdc != 3) 8 else 12
                    for (i in 0 until count) {
                        if (r.u(1) == 1) skipScalingList(r, if (i < 6) 16 else 64)
                    }
                }
            }
            r.ue() // log2_max_frame_num_minus4
            val picOrderCntType = r.ue()
            if (picOrderCntType == 0) {
                r.ue() // log2_max_pic_order_cnt_lsb_minus4
            } else if (picOrderCntType == 1) {
                r.u(1) // delta_pic_order_always_zero_flag
                r.se() // offset_for_non_ref_pic
                r.se() // offset_for_top_to_bottom_field
                repeat(r.ue()) { r.se() }
            }
            r.ue() // max_num_ref_frames
            r.u(1) // gaps_in_frame_num_value_allowed_flag
            val widthMbsMinus1 = r.ue()
            val heightMapUnitsMinus1 = r.ue()
            val frameMbsOnlyFlag = r.u(1)
            if (frameMbsOnlyFlag == 0) r.u(1) // mb_adaptive_frame_field_flag
            r.u(1) // direct_8x8_inference_flag
            var cropLeft = 0
            var cropRight = 0
            var cropTop = 0
            var cropBottom = 0
            if (r.u(1) == 1) {
                cropLeft = r.ue()
                cropRight = r.ue()
                cropTop = r.ue()
                cropBottom = r.ue()
            }
            val width = (widthMbsMinus1 + 1) * 16
            val height = (2 - frameMbsOnlyFlag) * (heightMapUnitsMinus1 + 1) * 16
            val chromaArrayType = if (separateColourPlaneFlag == 1) 0 else chromaFormatIdc
            val cropUnitX = when {
                chromaArrayType == 0 -> 1
                chromaFormatIdc == 3 -> 1
                else -> 2
            }
            val cropUnitY = when {
                chromaArrayType == 0 -> 2 - frameMbsOnlyFlag
                chromaFormatIdc == 3 -> 1
                else -> 2 * (2 - frameMbsOnlyFlag)
            }
            val outW = width - (cropLeft + cropRight) * cropUnitX
            val outH = height - (cropTop + cropBottom) * cropUnitY
            if (outW in 16..8192 && outH in 16..8192) outW to outH else null
        } catch (_: Exception) {
            null
        }
    }

    /** Scan TS packets and return the SPS dimensions of the first H.264 video stream found. */
    fun parseTsDimensions(ts: ByteArray): Pair<Int, Int>? {
        if (ts.size < 188) return null
        var start = -1
        for (i in 0..minOf(187, ts.size - 188)) {
            if ((ts[i].toInt() and 0xff) == 0x47 &&
                (i + 188 >= ts.size || (ts[i + 188].toInt() and 0xff) == 0x47)
            ) {
                start = i
                break
            }
        }
        if (start < 0) return null
        val pids = HashMap<Int, ByteArrayOutputStream>()
        var off = start
        while (off + 188 <= ts.size) {
            if ((ts[off].toInt() and 0xff) != 0x47) {
                off++
                continue
            }
            val b1 = ts[off + 1].toInt() and 0xff
            val b2 = ts[off + 2].toInt() and 0xff
            val b3 = ts[off + 3].toInt() and 0xff
            val pid = ((b1 and 0x1f) shl 8) or b2
            val pusi = (b1 and 0x40) != 0
            val afc = (b3 shr 4) and 0x03
            var p = off + 4
            if ((afc and 2) != 0) {
                if (p >= off + 188) { off += 188; continue }
                p += 1 + (ts[p].toInt() and 0xff)
            }
            if ((afc and 1) != 0 && p < off + 188) {
                var dataStart = p
                if (pusi && off + 188 - dataStart >= 9 &&
                    ts[dataStart].toInt() == 0 && ts[dataStart + 1].toInt() == 0 &&
                    ts[dataStart + 2].toInt() == 1
                ) {
                    val hdrLen = ts[dataStart + 8].toInt() and 0xff
                    dataStart += 9 + hdrLen
                }
                if (dataStart < off + 188) {
                    val buf = pids.getOrPut(pid) { ByteArrayOutputStream() }
                    if (buf.size() < 512 * 1024) buf.write(ts, dataStart, off + 188 - dataStart)
                }
            }
            off += 188
        }
        for (buf in pids.values) {
            val nal = findSps(buf.toByteArray()) ?: continue
            parseSps(nal)?.let { return it }
        }
        return null
    }

    private fun findSps(data: ByteArray): ByteArray? {
        var i = 0
        while (i + 4 < data.size) {
            val scLen = when {
                data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1 &&
                    (data[i + 3].toInt() and 0x1f) == 7 -> 3
                data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 0 &&
                    data[i + 3].toInt() == 1 && i + 4 < data.size &&
                    (data[i + 4].toInt() and 0x1f) == 7 -> 4
                else -> 0
            }
            if (scLen == 0) {
                i++
                continue
            }
            val start = i + scLen
            var end = start + 1
            while (end < data.size - 2) {
                val next = data[end].toInt() == 0 && data[end + 1].toInt() == 0 && (
                    data[end + 2].toInt() == 1 ||
                        (end + 3 < data.size && data[end + 2].toInt() == 0 && data[end + 3].toInt() == 1)
                    )
                if (next) break
                end++
            }
            val stop = minOf(end, start + 128)
            if (stop - start > 1) return data.copyOfRange(start, stop)
            i++
        }
        return null
    }

    private fun unescapeRbsp(nal: ByteArray, offset: Int): ByteArray {
        val out = ByteArrayOutputStream(nal.size)
        var zeros = 0
        for (i in offset until nal.size) {
            val b = nal[i].toInt() and 0xff
            if (zeros >= 2 && b == 3) {
                zeros = 0
                continue
            }
            out.write(b)
            zeros = if (b == 0) zeros + 1 else 0
        }
        return out.toByteArray()
    }

    private fun skipScalingList(r: BitReader, size: Int) {
        var lastScale = 8
        var nextScale = 8
        for (j in 0 until size) {
            if (nextScale != 0) {
                val delta = r.se()
                nextScale = (lastScale + delta + 256) % 256
            }
            lastScale = if (nextScale == 0) lastScale else nextScale
        }
    }

    private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)

    private class BitReader(private val data: ByteArray) {
        private var bitPos = 0

        fun u1(): Int {
            if (bitPos >= data.size * 8) throw IllegalStateException("eof")
            val b = (data[bitPos / 8].toInt() shr (7 - (bitPos % 8))) and 1
            bitPos++
            return b
        }

        fun u(bits: Int): Int {
            var v = 0
            repeat(bits) { v = (v shl 1) or u1() }
            return v
        }

        fun ue(): Int {
            var zeros = 0
            while (u1() == 0) {
                zeros++
                if (zeros > 31) throw IllegalStateException("ue overflow")
            }
            var v = 0
            repeat(zeros) { v = (v shl 1) or u1() }
            return ((1 shl zeros) - 1) + v
        }

        fun se(): Int {
            val k = ue()
            return if (k and 1 == 1) (k + 1) / 2 else -(k / 2)
        }
    }
}
