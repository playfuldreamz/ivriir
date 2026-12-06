package com.ivriir.tv

import android.content.Context
import android.graphics.Bitmap
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

/**
 * Runs one source swap, trying the zero-blackout path first.
 *
 * Why: a swap used to increment an attempt key, disposing the old PlayerView and building a new
 * player from nothing. The surface was empty from teardown to the new stream's first frame - an
 * unmanaged black window (measured 2946-3372 ms). Here Player B is prepared and pre-cued while A
 * keeps playing, and only becomes visible on its first rendered frame.
 *
 * Two paths:
 *  - **standby** (default): a second player on a second surface, hidden until it renders.
 *  - **pixelCopy** (fallback): hold A's last frame in a bitmap, swap on the single player, drop the
 *    bitmap once the new stream renders. Used when the device cannot run two video decoders, and at
 *    runtime when the standby player fails with a codec error despite the capability probe.
 */
class SwapCoordinator(
    private val context: Context,
    /** True when this device can hold two decoders at this height. */
    private val allowStandby: Boolean,
    /** Data source factory carrying the candidate's captured headers (vidfast needs Referer). */
    private val dsFactoryFor: (EngineApi.Candidate) -> androidx.media3.datasource.DataSource.Factory,
    private val mediaItemFor: (EngineApi.Candidate) -> androidx.media3.common.MediaItem,
    /** B rendered its first frame: caller flips the surfaces and releases A. */
    private val onCommitted: (ExoPlayer) -> Unit,
    /** Standby cannot be used: caller must do a plain swap (and may hold a frame). */
    private val onFallback: (reason: String) -> Unit,
) {
    var standbyPlayer: ExoPlayer? = null
        private set
    private var committed = false

    /** Build, pre-cue and prepare B. Returns false when standby is unavailable. */
    fun startStandby(candidate: EngineApi.Candidate, startPosMs: Long): Boolean {
        if (!allowStandby) return false
        val player = try {
            build(candidate)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "standby build failed: ${e.javaClass.simpleName}")
            return false
        }
        standbyPlayer = player
        player.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (committed) return
                committed = true
                android.util.Log.i(TAG, "standby firstFrame posMs=${player.currentPosition}")
                onCommitted(player)
            }

            override fun onPlaybackStateChanged(state: Int) {
                android.util.Log.i(TAG, "standby state=$state pos=${player.currentPosition} " +
                    "hasSurface=${player.currentPosition} rend=${player.videoFormat?.height}")
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val codec = error.errorCodeName.contains("DECODER", true) ||
                    error.errorCodeName.contains("CODEC", true) ||
                    error.errorCodeName.contains("INIT", true)
                android.util.Log.w(TAG, "standby error ${error.errorCodeName} codec=$codec")
                if (!committed) {
                    release()
                    onFallback(if (codec) "codec" else "error")
                }
            }
        })
        return try {
            player.setMediaItem(mediaItemFor(candidate))
            player.prepare()
            if (startPosMs > 0) player.seekTo(startPosMs)
            // B must actually PLAY to reach onRenderedFirstFrame: a paused player settles at READY
            // with no frame rendered (measured: state=3, rend=480, firstFrame never fired, timeout).
            // It is muted and invisible, pre-cued ahead of A, so this is unseen until the flip.
            player.playWhenReady = true
            true
        } catch (e: Exception) {
            android.util.Log.w(TAG, "standby prepare failed: ${e.javaClass.simpleName}")
            release()
            false
        }
    }

    fun release() {
        runCatching { standbyPlayer?.release() }
        standbyPlayer = null
        committed = false
    }

    /** Disown the standby player without releasing it: the caller now owns it (adopted as primary). */
    fun disown() {
        standbyPlayer = null
        committed = false
    }

    private fun build(candidate: EngineApi.Candidate): ExoPlayer {
        val sourceFactory = DefaultMediaSourceFactory(
            DefaultDataSource.Factory(context, dsFactoryFor(candidate)),
        )
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(sourceFactory)
            // Short buffer: B is about to become primary and two long buffers do not both fit.
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 30_000, 5_000, 8_000)
                    .build(),
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply { playWhenReady = false; volume = 0f }
    }

    companion object {
        const val TAG = "IvriirDiag"
    }
}
