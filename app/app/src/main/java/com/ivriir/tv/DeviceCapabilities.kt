package com.ivriir.tv

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log

/**
 * What this specific device can actually decode.
 *
 * The 4K question on a Fire TV Stick 4K (mantis / mt8695) is not "is there a 2160p rendition"
 * but "can this hardware decode it in its codec". Amazon's spec for this SoC is 4K HEVC, while
 * AVC tops out around 1080p - and the only backend serving 2160p serves **AVC**. Rather than
 * trusting the spec sheet (or a playlist's CODECS string), ask MediaCodecList directly:
 * areSizeAndRateSupported() with the real frame size and rate.
 *
 * Logged once at startup under the IvriirDiag tag so it can be read from a release build.
 */
object DeviceCapabilities {
    private const val TAG = "IvriirDiag"

    private data class Probe(val mime: String, val label: String)

    private val probes = listOf(
        Probe(MediaFormat.MIMETYPE_VIDEO_AVC, "H.264"),
        Probe(MediaFormat.MIMETYPE_VIDEO_HEVC, "HEVC"),
        Probe(MediaFormat.MIMETYPE_VIDEO_AV1, "AV1"),
    )

    /** Frame sizes worth asking about, with the rates that matter for film/TV content. */
    private val sizes = listOf(1920 to 1080, 2560 to 1440, 3840 to 2160)
    private val rates = listOf(24, 30, 60)

    /** `MediaCodecInfo.isSoftwareOnly()` is API 29+; this device is API 25. */
    private fun isSoftware(info: MediaCodecInfo): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            info.isSoftwareOnly
        } else {
            info.name.startsWith("OMX.google.", ignoreCase = true) ||
                info.name.startsWith("c2.android.", ignoreCase = true)
        }

    fun log() = runCatching { logUnsafe() }.onFailure {
        Log.w(TAG, "decoderCaps unavailable: ${it.javaClass.simpleName}: ${it.message}")
    }

    private fun logUnsafe() {
        val list = MediaCodecList(MediaCodecList.ALL_CODECS)
        val sb = StringBuilder("decoderCaps")
        for (p in probes) {
            val decoders = list.codecInfos.filter { info ->
                !info.isEncoder && info.supportedTypes.any { it.equals(p.mime, ignoreCase = true) }
            }
            if (decoders.isEmpty()) {
                sb.append(" | ${p.label}=none")
                continue
            }
            // Prefer a hardware decoder; a software-only one cannot sustain 4K.
            val hw = decoders.firstOrNull { !isSoftware(it) } ?: decoders.first()
            val caps = runCatching { hw.getCapabilitiesForType(p.mime) }.getOrNull()
            val video = caps?.videoCapabilities
            val limit = video?.supportedWidths?.upper?.let { w ->
                "$w x ${video.supportedHeights.upper}"
            } ?: "?"
            val support = sizes.joinToString(",") { (w, h) ->
                val ok = rates.joinToString("/") { r ->
                    val sup = runCatching { video?.areSizeAndRateSupported(w, h, r.toDouble()) }
                        .getOrDefault(false)
                    if (sup == true) "$r" else ""
                }.trim('/').ifEmpty { "-" }
                "${w}x$h@[$ok]"
            }
            sb.append(
                " | ${p.label}: ${hw.name}${if (isSoftware(hw)) " (SW)" else ""} " +
                    "max=$limit sizes=$support",
            )
        }
        Log.i(TAG, sb.toString())
    }

    /** True when a hardware decoder reports support for 4K at 24 fps or better. */
    fun supportsUhd24(mime: String): Boolean = runCatching {
        val list = MediaCodecList(MediaCodecList.ALL_CODECS)
        return list.codecInfos.any { info ->
            if (info.isEncoder || isSoftware(info)) return@any false
            if (info.supportedTypes.none { it.equals(mime, ignoreCase = true) }) return@any false
            val video = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }
                .getOrNull()
            video?.areSizeAndRateSupported(3840, 2160, 24.0) ?: false
        }
    }.getOrDefault(false)
}
