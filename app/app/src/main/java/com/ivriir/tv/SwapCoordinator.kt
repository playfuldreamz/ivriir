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
    /** B rendered below the requested rung: keep the current player, release B, report cleanly. */
    private val onRejected: (resolvedRung: Int) -> Unit = {},
) {
    var standbyPlayer: ExoPlayer? = null
        private set
    private var committed = false
    private var pinnedHeight = 0
    private var standbyVideoSize: Pair<Int, Int>? = null
    private var sawFirstFrame = false
    private var decided = false

    /** Best known resolution of the standby player: size callback first, then videoFormat. */
    private fun resolveRung(player: ExoPlayer): Int {
        val size = standbyVideoSize ?: player.videoFormat?.let { it.width to it.height }
        val h = size?.second ?: 0
        val w = size?.first ?: 0
        if (h <= 0) return 0
        return PlaybackPolicy.standardRung(w, h) ?: h
    }

    /** Commit when B reached the target; otherwise release B and keep A. Never fails open. */
    private fun decide(player: ExoPlayer, resolved: Int) {
        if (decided || committed) return
        decided = true
        val target = pinnedHeight
        if (target > 0 && (resolved <= 0 || resolved < target)) {
            committed = true
            android.util.Log.w(
                TAG,
                "standby rejected resolved=${resolved}p target=${target}p - keeping current player",
            )
            release()
            onRejected(resolved)
            return
        }
        committed = true
        try {
            android.util.Log.i(TAG, "standby commit enter")
            onCommitted(player)
            android.util.Log.i(TAG, "standby commit done")
        } catch (e: Exception) {
            android.util.Log.e(TAG, "commit threw ${e.javaClass.simpleName}: ${e.message}")
            onFallback("commit-error")
        }
    }

    /** Last surface size B reported, so the state log says whether it has one at all. */
    private var surfaceSize = "none"

    /**
     * Build, pre-cue and prepare B, pinned to [height].
     *
     * The pin must be set BEFORE playback: B starts on its adaptive default and ExoPlayer does not
     * reliably climb afterwards (measured on the TV: a committed swap sat at 720p indefinitely with
     * the pin only applied at commit). Returns false when standby is unavailable.
     */
    fun startStandby(candidate: EngineApi.Candidate, startPosMs: Long, height: Int): Boolean {
        if (!allowStandby) return false
        pinnedHeight = height
        val player = try {
            build(candidate, height)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "standby build failed: ${e.javaClass.simpleName}")
            return false
        }
        standbyPlayer = player
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                // This fires from MediaCodec's output format as the frame decodes; player.videoFormat
                // can still be null at the instant onRenderedFirstFrame fires.
                if (videoSize.height > 0) standbyVideoSize = videoSize.width to videoSize.height
            }

            override fun onRenderedFirstFrame() {
                if (sawFirstFrame) return
                sawFirstFrame = true
                // FAIL CLOSED. The old gate was 'resolved > 0 && resolved < target', which silently
                // accepted B when the format was unknown at this instant (measured: a vidfast mint
                // with kind=master top=2160 committed at 720p because videoFormat read null here).
                val resolved = resolveRung(player)
                android.util.Log.i(
                    TAG,
                    "standby firstFrame posMs=${player.currentPosition} resolved=${resolved}p " +
                        "target=${pinnedHeight}p size=$standbyVideoSize",
                )
                if (resolved > 0) {
                    decide(player, resolved)
                } else {
                    // Give MediaCodec ~2 s to report its output size before judging.
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        decide(player, resolveRung(player))
                    }, 2_000)
                }
            }

            override fun onSurfaceSizeChanged(width: Int, height: Int) {
                surfaceSize = "${width}x$height"
            }

            override fun onPlaybackStateChanged(state: Int) {
                // hasSurface used to print currentPosition under its name (a copy-paste slip), so
                // the log always looked like a surface existed. onSurfaceSizeChanged is the real
                // evidence: a SurfaceView that never got a surface reports none.
                android.util.Log.i(TAG, "standby state=$state pos=${player.currentPosition} " +
                    "surface=$surfaceSize rend=${player.videoFormat?.height}")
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

    private fun build(candidate: EngineApi.Candidate, height: Int): ExoPlayer {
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
            .apply {
                playWhenReady = false
                volume = 0f
                // Pin BEFORE play. A max-only bound let ABR drop 1080 -> 720 immediately after the
                // first frame (measured on the TV: rend=1080 at firstFrame, 720 a second later), so a
                // MIN floor is needed - but 1080p-class only. PlaybackPolicy.pinFloor returns (0,0)
                // for a 4K target, whose source serves 1080 first; a 3840 floor would exclude that
                // and the frame would never climb (measured: a 2160p switch stayed at 1920x1080).
                val (fw, fh) = PlaybackPolicy.pinFloor(height)
                if (height > 0) {
                    val (maxW, maxH) = PlaybackPolicy.ceilingFor(height)
                    val params = trackSelectionParameters.buildUpon()
                        .setMaxVideoSize(maxW, maxH)
                        .setMinVideoSize(fw, fh)
                        .setMaxVideoBitrate(Int.MAX_VALUE)
                        .setForceLowestBitrate(false)
                    // A 4K standby opens on its bandwidth estimate (1080 at 2.4 Mbps) and the
                    // verify-before-commit gate then rejects it before ABR could climb - measured:
                    // 'standby rejected resolved=1080p target=2160p' on a master that DOES carry 4K
                    // (swap-mint top=2160p kind=master). Force the top rung while it is offscreen.
                    if (height >= 2160) params.setForceHighestSupportedBitrate(true)
                    trackSelectionParameters = params.build()
                }
            }
    }

    companion object {
        const val TAG = "IvriirDiag"
    }
}
