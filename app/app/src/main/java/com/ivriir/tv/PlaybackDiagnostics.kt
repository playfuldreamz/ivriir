package com.ivriir.tv

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData

/**
 * Playback diagnostics: attribute stalls to a cause instead of guessing.
 *
 * The user-visible symptom was "it pauses half the time". Measured advance ratio was 0.31x while
 * the WiFi link was excellent (RSSI -53 dBm, 866 Mbps) and the CDN served 36-43 Mbps to a PC, so
 * "the network is slow" was not an explanation. This listener records, per load:
 *
 *   - bytes and elapsed time  -> real throughput to THIS device (the only honest number)
 *   - buffer level after each load
 *   - rebuffer events (BUFFERING entered after playback had started) and their duration
 *   - HTTP errors / timeouts, and the URL host so the responsible backend is identifiable
 *
 * Logged under one tag so it can be scraped with `adb logcat -s IvriirDiag` on a release build
 * (no debuggable flag needed) and later shipped to the engine.
 */
object PlaybackDiagnostics {
    private const val TAG = "IvriirDiag"

    private data class ActiveLoad(val taskId: Long, val startedAtMs: Long)
    private val activeLoads = java.util.concurrent.ConcurrentHashMap<ExoPlayer, ActiveLoad>()

    /** How long the current non-manifest load has been in flight (0 when idle). */
    fun activeLoadAgeMs(player: ExoPlayer): Long {
        val a = activeLoads[player] ?: return 0L
        return (android.os.SystemClock.elapsedRealtime() - a.startedAtMs).coerceAtLeast(0L)
    }

    private fun clearActive(player: ExoPlayer, taskId: Long) {
        val cur = activeLoads[player] ?: return
        if (cur.taskId == taskId) activeLoads.remove(player, cur)
    }

    fun attach(
        player: ExoPlayer,
        label: String,
        /** Measured throughput of the latest media load, in Mbps. */
        onThroughput: (Double) -> Unit = {},
        /** The player's first rendered frame, with the position at that moment. */
        onFirstFrame: (Long) -> Unit = {},
        // Last so a trailing lambda binds to onStall, not to onThroughput.
        onStall: () -> Unit = {},
    ): () -> Unit {
        val startedAtMs = android.os.SystemClock.elapsedRealtime()
        val listener = object : AnalyticsListener {
            private var rebufferStartMs = 0L
            private var playingSinceMs = 0L
            private var totalRebufferMs = 0L
            private var rebufferCount = 0
            private var loadCount = 0
            private var bytesTotal = 0L

            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
            ) {
                clearActive(player, loadEventInfo.loadTaskId)
                loadCount++
                val bytes = (loadEventInfo.bytesLoaded.coerceAtLeast(0)).toLong()
                bytesTotal += bytes
                val ms = (loadEventInfo.loadDurationMs.coerceAtLeast(1))
                val mbps = if (ms > 0) (bytes * 8.0 / 1000.0) / ms else 0.0
                // Report media loads only: manifests are tiny and would report absurd "throughput".
                if (mediaLoadData.dataType != C.DATA_TYPE_MANIFEST) onThroughput(mbps)
                val buffer = (player.bufferedPosition - player.currentPosition).coerceAtLeast(0)
                val host = runCatching { android.net.Uri.parse(loadEventInfo.uri.toString()).host }
                    .getOrNull() ?: "?"
                val uriTail = if (host.isNullOrEmpty()) {
                    " uri=${loadEventInfo.uri.toString().takeLast(56)}"
                } else ""
                val vf = player.videoFormat
                val rendition = if (vf == null) "?" else "${vf.width}x${vf.height}"
                Log.i(
                    TAG,
                    "load#$loadCount host=$host type=${typeName(mediaLoadData.dataType)} " +
                        "bytes=$bytes ms=$ms mbps=${"%.2f".format(mbps)} " +
                        "bufferMs=$buffer posMs=${player.currentPosition} " +
                        "track=${mediaLoadData.trackFormat?.width}x${mediaLoadData.trackFormat?.height} " +
                        "rend=$rendition dropped=${player.videoDecoderCounters?.droppedBufferCount ?: -1}$uriTail",
                )
            }

            // ABR steps INSIDE an already-selected adaptive group do not fire onTracksChanged.
            // onDownstreamFormatChanged is the signal that the loader is now fetching a
            // different rung, and onLoadStarted gives the track format of the request itself.
            override fun onDownstreamFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                mediaLoadData: MediaLoadData,
            ) {
                val f = mediaLoadData.trackFormat
                Log.i(
                    TAG,
                    "downstreamFormat ${f?.width}x${f?.height} codecs=${f?.codecs} " +
                        "type=${typeName(mediaLoadData.dataType)}",
                )
            }

            override fun onLoadStarted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
            ) {
                if (mediaLoadData.dataType == C.DATA_TYPE_MANIFEST) return
                activeLoads[player] = ActiveLoad(
                    loadEventInfo.loadTaskId,
                    android.os.SystemClock.elapsedRealtime(),
                )
                val f = mediaLoadData.trackFormat
                // Host matters: it is the only way to tell a cinesrc (nebula) 2160 request
                // from a vidfast (greenkite) one on the same trace.
                val host = runCatching {
                    android.net.Uri.parse(loadEventInfo.uri.toString()).host
                }.getOrNull() ?: "?"
                val uriTail = if (host.isEmpty()) {
                    " uri=${loadEventInfo.uri.toString().takeLast(56)}"
                } else ""
                Log.i(
                    TAG,
                    "loadStart host=$host track=${f?.width}x${f?.height} " +
                        "type=${typeName(mediaLoadData.dataType)}$uriTail",
                )
            }

            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
                error: java.io.IOException,
                wasCanceled: Boolean,
            ) {
                clearActive(player, loadEventInfo.loadTaskId)
                val host = runCatching {
                    android.net.Uri.parse(loadEventInfo.uri.toString()).host
                }.getOrNull() ?: "?"
                Log.w(
                    TAG,
                    "loadError host=$host type=${typeName(mediaLoadData.dataType)} " +
                        "canceled=$wasCanceled err=${error.javaClass.simpleName}: ${error.message?.take(90)}",
                )
            }

            override fun onLoadCanceled(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
            ) {
                clearActive(player, loadEventInfo.loadTaskId)
                val host = runCatching {
                    android.net.Uri.parse(loadEventInfo.uri.toString()).host
                }.getOrNull() ?: "?"
                val uriTail = if (host.isEmpty()) {
                    " uri=${loadEventInfo.uri.toString().takeLast(56)}"
                } else ""
                Log.w(
                    TAG,
                    "loadCanceled host=$host type=${typeName(mediaLoadData.dataType)} " +
                        "track=${mediaLoadData.trackFormat?.width}x${mediaLoadData.trackFormat?.height}$uriTail",
                )
            }

            override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
                Log.w(TAG, "playerError ${error.errorCodeName} ${error.message?.take(120)}")
            }

            override fun onRenderedFirstFrame(
                eventTime: AnalyticsListener.EventTime,
                output: Any,
                renderTimeMs: Long,
            ) {
                // The only "pixels are actually on screen" signal. STATE_READY is not it: it fires
                // with an empty surface, which is exactly the black window a swap has to close.
                val ttff = android.os.SystemClock.elapsedRealtime() - startedAtMs
                Log.i(
                    TAG,
                    "firstFrame label=$label posMs=${player.currentPosition} ttffMs=$ttff",
                )
                runCatching { onFirstFrame(player.currentPosition) }
            }

            override fun onPlaybackStateChanged(
                eventTime: AnalyticsListener.EventTime,
                state: Int,
            ) {
                val now = android.os.SystemClock.elapsedRealtime()
                when (state) {
                    ExoPlayer.STATE_READY -> {
                        if (rebufferStartMs > 0) {
                            val stall = now - rebufferStartMs
                            totalRebufferMs += stall
                            Log.w(TAG, "rebufferEnd stallMs=$stall totalStallMs=$totalRebufferMs count=$rebufferCount")
                            rebufferStartMs = 0
                        }
                        playingSinceMs = now
                        // Which rungs this runtime master actually exposed. This is the only way to
                        // tell "ABR stayed at 1080" from "this resolve served a 1080-only master".
                        val heights = player.currentTracks.groups
                            .filter { it.type == C.TRACK_TYPE_VIDEO }
                            .flatMap { g -> (0 until g.length).map { i -> g.getTrackFormat(i).height } }
                            .distinct()
                        Log.i(
                            TAG,
                            "state=READY bufferMs=${(player.bufferedPosition - player.currentPosition).coerceAtLeast(0)} " +
                                "tracks=$heights",
                        )
                        // Why a rung is/ isn't selectable: support, selection, adaptiveness and
                        // the live selector bounds. `tracks=[...]` only proves the group exists.
                        runCatching {
                            player.currentTracks.groups
                                .filter { it.type == C.TRACK_TYPE_VIDEO }
                                .forEachIndexed { gi, g ->
                                    val rows = (0 until g.length).joinToString(" | ") { i ->
                                        val f = g.getTrackFormat(i)
                                        "${f.width}x${f.height}@${f.bitrate} " +
                                            "${f.codecs} sup=${g.isTrackSupported(i)} " +
                                            "sel=${g.isTrackSelected(i)}"
                                    }
                                    Log.i(
                                        TAG,
                                        "trackGroup#$gi adaptive=${g.isAdaptiveSupported()} $rows",
                                    )
                                }
                            val p = player.trackSelectionParameters
                            Log.i(
                                TAG,
                                "trackParams max=${p.maxVideoWidth}x${p.maxVideoHeight} " +
                                    "maxBr=${p.maxVideoBitrate} min=${p.minVideoWidth}x${p.minVideoHeight}",
                            )
                        }
                    }
                    ExoPlayer.STATE_BUFFERING -> {
                        // Only a rebuffer if we had already been playing; the initial load is not.
                        if (playingSinceMs > 0 && rebufferStartMs == 0L) {
                            rebufferStartMs = now
                            rebufferCount++
                            runCatching { onStall() }
                            val vf2 = player.videoFormat
                            Log.w(
                                TAG,
                                "rebufferStart count=$rebufferCount posMs=${player.currentPosition} " +
                                    "bufferMs=${(player.bufferedPosition - player.currentPosition).coerceAtLeast(0)} " +
                                    "rend=${vf2?.width}x${vf2?.height} " +
                                    "dropped=${player.videoDecoderCounters?.droppedBufferCount ?: -1}",
                            )
                        }
                    }
                    ExoPlayer.STATE_ENDED -> {
                        val playedMs = (now - playingSinceMs).coerceAtLeast(0)
                        val ratio = if (playedMs > 0) totalRebufferMs.toDouble() / playedMs else 0.0
                        Log.i(
                            TAG,
                            "ended label=$label loads=$loadCount bytes=$bytesTotal " +
                                "dropped=${player.videoDecoderCounters?.droppedBufferCount ?: -1} " +
                                "playedMs=$playedMs stallMs=$totalRebufferMs stallRatio=${"%.3f".format(ratio)}",
                        )
                    }
                }
            }

            private fun typeName(dataType: Int): String = when (dataType) {
                C.DATA_TYPE_MEDIA -> "media"
                C.DATA_TYPE_MANIFEST -> "manifest"
                C.DATA_TYPE_MEDIA_INITIALIZATION -> "init"
                C.DATA_TYPE_DRM -> "drm"
                C.DATA_TYPE_AD -> "ad"
                else -> "other"
            }
        }
        player.addAnalyticsListener(listener)
        Log.i(TAG, "attached label=$label")
        return {
            player.removeAnalyticsListener(listener)
            activeLoads.remove(player)
        }
    }
}
