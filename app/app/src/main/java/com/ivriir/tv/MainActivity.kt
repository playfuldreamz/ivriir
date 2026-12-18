package com.ivriir.tv

import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.media3.common.C
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable

/**
 * Ivriir TV client (MVP).
 *
 * Flow: Search -> pick a title -> engine returns ranked play options -> auto-play the first
 * playable one in a WebView. The user never sees a provider list unless they ask for it.
 */
class MainActivity : ComponentActivity() {
    /** Hold the WiFi radio in high-performance mode while the app is visible: Fire TV's default
     *  power-save drops sustained throughput to a few Mbps (measured 3.5-5.5 Mbps LAN vs 268 Mbps
     *  on the PC), which makes 1080p/4K playback stall no matter how much we buffer. */
    private var streamWifiLock: WifiManager.WifiLock? = null

    override fun onStart() {
        super.onStart()
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        streamWifiLock = runCatching {
            wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ivriir:stream")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }.onFailure {
            android.util.Log.w("IvriirDiag", "wifilock acquire failed: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull()
        android.util.Log.i("IvriirDiag", "wifilock acquired=${streamWifiLock != null}")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // QA hook: `adb shell am start -n com.ivriir.tv/.MainActivity --ei tmdb 603`
        // jumps straight to playback of one title, so playback can be tested without
        // fighting D-pad focus through the list.
        val qaTmdb = intent?.getIntExtra("tmdb", 0) ?: 0
        val qaType = intent?.getStringExtra("type") ?: "movie"
        val qaSeason = intent?.getIntExtra("season", 1) ?: 1
        val qaEpisode = intent?.getIntExtra("episode", 1) ?: 1
        // --ei startAt <ms>: start this far in. Lets QA reach the end of an episode (and thus
        // exercise "up next") without pressing right-arrow for twenty minutes.
        val qaStartMs = intent?.getIntExtra("startAt", 0) ?: 0
        // --es hls <url> [--es ref <referer>]: play any HLS stream, for hardware soak tests
        // (e.g. does this box really decode 2160p AVC without dropping frames?).
        val qaHls = intent?.getStringExtra("hls")
        val qaRef = intent?.getStringExtra("ref")

        // Any title/stream extra is DIAGNOSTIC ONLY and must never appear in an acceptance run.
        // Logged so the harness AND the verifier can reject a run launched this way, instead of
        // trusting a harness's own description of how it launched (a real gap: --ei tmdb was used
        // during a debugging session and nothing in the pipeline objected).
        val diagExtras = buildList {
            if (qaTmdb > 0) add("tmdb=$qaTmdb")
            if (qaHls != null) add("hls")
            if (qaStartMs > 0) add("startAt=$qaStartMs")
            for (k in listOf("vidfastPlay", "vidfastProbe", "qualityAfterMs", "swapAfterMs",
                             "forceFallback", "setQuality", "webviewIdleMs")) {
                if (intent?.hasExtra(k) == true) add(k)
            }
        }
        if (diagExtras.isNotEmpty()) {
            android.util.Log.w("IvriirDiag", "diag deeplink launch ${diagExtras.joinToString(" ")}")
        }
        // --ei setQuality <height>: set the device quality preference (0 = Auto) before any UI is
        // built. The installed build is release-signed, so `run-as` cannot edit shared_prefs from
        // the host; this is how a test drives Auto vs 2160p without a debuggable APK.
        val qaSetQuality = intent?.getIntExtra("setQuality", -1) ?: -1
        if (qaSetQuality >= 0) {
            PlayerPrefs.setQuality(this, if (qaSetQuality > 0) qaSetQuality else null)
            android.util.Log.i("IvriirDiag", "qa: quality preference set to $qaSetQuality")
        }
        // --ei vidfastProbe <tmdb>: run the vidfast WebView mint and report to IvriirDiag, then
        // exit. Exists so the `_protection/v3` question can be answered on the real device without
        // building UI around a path that may not work at all.
        val qaVidfastProbe = intent?.getIntExtra("vidfastProbe", 0) ?: 0
        if (qaVidfastProbe > 0) {
            runVidfastProbe(qaVidfastProbe, qaType, qaSeason, qaEpisode)
            return
        }
        // --ei vidfastPlay <tmdb>: mint through VidfastDirect and PLAY the result through the real
        // player with its captured headers. The probe only proves the URL fetches; this proves the
        // segments decode, which is the thing that actually has to work.
        val qaVidfastPlay = intent?.getIntExtra("vidfastPlay", 0) ?: 0
        // --ei swapAfterMs N: auto-trigger the menu swap N ms into playback (QA only).
        val qaSwapAfterMs = intent?.getIntExtra("swapAfterMs", 0) ?: 0
        // --ei qualityAfterMs N: apply a rendition switch N ms into playback, through the same
        // applyQuality() the quality rail calls. Exists because adb key injection cannot reliably
        // open the rail on this build, and the 1080 -> 2160 blackout needs measuring.
        val qaQualityAfterMs = intent?.getIntExtra("qualityAfterMs", 0) ?: 0
        // --ei debugOsd 1: keep the player OSD up and show live diagnostics (QA harness).
        // A normal launch (no extra) must CLEAR it: a QA run must never leave the controls pinned
        // for the next person who just wants to watch (measured: the OSD stayed up after every
        // harness run because the pref persisted).
        if ((intent?.getIntExtra("debugOsd", 0) ?: 0) > 0) {
            PlayerPrefs.setDebugOsd(this, true)
        } else {
            PlayerPrefs.setDebugOsd(this, false)
        }
        // --ei forceFallback 1: force the PixelCopy single-player swap so that path is exercised on
        // demand instead of only when a device happens to reject a second decoder.
        qaForceFallback = (intent?.getIntExtra("forceFallback", 0) ?: 0) > 0
        // --es updateUrl <url>: point the self-update check at a local releases JSON (emulator QA).
        UpdateClient.qaReleasesUrl = intent?.getStringExtra("updateUrl")
        // --es screen search: open a screen directly, so a visual QA pass does not have to fight
        // D-pad focus through Home. Currently only "search" is defined.
        val qaScreen = intent?.getStringExtra("screen")
        // --ei detail 1: send a movie deep link through the real Detail screen (contract + prefetch)
        // instead of the QA shortcut that builds a Player directly. Needed to test the DEFAULT
        // unpinned flow on hardware without D-pad-walking the home rows.
        val qaDetail = (intent?.getIntExtra("detail", 0) ?: 0) > 0
        // --ei webviewIdleMs <ms>: QA-only override of the parked WebView idle-release timeout.
        val qaWebviewIdleMs = intent?.getIntExtra("webviewIdleMs", 0) ?: 0
        // --es title <label>: the OSD title for a --es hls stream (visual QA of the player chrome).
        val qaTitle = intent?.getStringExtra("title")
        if (qaVidfastPlay > 0) {
            runVidfastPlay(qaVidfastPlay, qaType, qaSeason, qaEpisode)
            return
        }
        if (qaWebviewIdleMs > 0) {
            WebViewPrewarm.setIdleReleaseMsForQa(qaWebviewIdleMs.toLong())
            android.util.Log.i("IvriirDiag", "qa: vidfast idle release set to ${qaWebviewIdleMs}ms")
        }
        // Once per process: what this box can really decode (4K is codec-dependent here).
        DeviceCapabilities.log()
        // Record the active text scale: G7's larger-text evidence reads this from the log.
        android.util.Log.i(
            "IvriirDiag",
            "ui fontScale=${resources.configuration.fontScale} density=${resources.displayMetrics.density}",
        )
        // One shared swap cache for the whole process; the player reads through it so a prefetch is
        // a local HIT rather than a re-fetch. Installed once, cleared on every title change.
        SwapCache.install(this)
        SubtitleStore.install(applicationContext)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                App(
                    qaTmdb, qaType, qaSeason, qaEpisode, qaStartMs, qaHls, qaRef, qaSwapAfterMs,
                    qaScreen, qaTitle, qaDetail, qaQualityAfterMs,
                )
            }
        }
    }

    /** UI hidden/backgrounded: free the ~55 MB parked WebView unless a mint is using it. */
    override fun onStop() {
        runCatching { streamWifiLock?.release() }
        streamWifiLock = null
        super.onStop()
        WebViewPrewarm.releaseIfIdle("ui_stopped")
    }

    /** System memory pressure: destroy the idle parked WebView; defer if a mint is active. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE) {
            WebViewPrewarm.releaseIfIdle("trim_memory_$level")
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        WebViewPrewarm.releaseIfIdle("low_memory")
    }

    override fun onDestroy() {
        WebViewPrewarm.release()
        super.onDestroy()
    }

    /**
     * QA: mint with `VidfastDirect` and play the result through the real player, headers and all.
     * The probe proves the URL is fetchable; this proves the segments decode from `rapidbrook.top`
     * with the forwarded headers, which is the only thing that matters for playback.
     */
    private fun runVidfastPlay(tmdbId: Int, type: String, season: Int, episode: Int) {
        Thread {
            try {
                val attempt = VidfastDirect.resolveAttempt(
                    context = this,
                    tmdbId = tmdbId,
                    type = type,
                    season = season,
                    episode = episode,
                    timeoutMs = 20_000L,
                    onStage = { android.util.Log.i("IvriirDiag", "vidfastplay: stage=$it") },
                )
                android.util.Log.i(
                    "IvriirDiag",
                    "vidfastplay: mint stage=${attempt.stage} elapsed=${attempt.elapsedMs}ms ok=${attempt.ok}" +
                        (if (attempt.detail.isNotEmpty()) " detail=${attempt.detail}" else ""),
                )
                val s = attempt.stream
                if (s == null) {
                    android.util.Log.w("IvriirDiag", "vidfastplay: NO STREAM - cannot test playback")
                    runOnUiThread { finish() }
                    return@Thread
                }
                android.util.Log.i(
                    "IvriirDiag",
                    "vidfastplay: playing with ${s.headers.size} captured headers " +
                        s.headers.keys.sorted().joinToString(","),
                )
                // Real playback through PlayerScreen: same code path a user takes. The QA hook
                // has no saved quality preference, so tell the player to pin the stream's top
                // rendition - otherwise Auto caps at 1080p and the 4K path is never exercised.
                val topHeight = VidfastDirect.topHeight(s.url, s.headers)
                android.util.Log.i("IvriirDiag", "vidfastplay: top rendition = ${topHeight}p")
                runOnUiThread {
                    setContent {
                        MaterialTheme(colorScheme = darkColorScheme()) {
                            var exit by remember { mutableStateOf(false) }
                            if (!exit) {
                                PlayerScreen(
                                    request = PlayRequest(
                                        tmdbId = tmdbId,
                                        type = type,
                                        title = "vidfast 4K",
                                        baseTitle = "vidfast 4K",
                                        season = season,
                                        episode = episode,
                                        poster = null,
                                        backdrop = null,
                                        hlsUrl = s.url,
                                        hlsReferer = s.referer,
                                        hlsMimeType = "application/x-mpegURL",
                                        candidates = listOf(
                                            EngineApi.Candidate(
                                                "vidfast-direct", s.url, s.referer,
                                                "application/x-mpegURL", s.headers,
                                            ),
                                        ),
                                        subtitles = emptyList(),
                                        provider = "vidfast-direct",
                                        // QA: pin the top rendition so the 4K decode path is the
                                        // one under test. Normal playback leaves this 0 (Auto).
                                        qaPinHeight = topHeight,
                                    ),
                                    onExit = { exit = true; finish() },
                                    onNext = { },
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("IvriirDiag", "vidfastplay: CRASH ${e.javaClass.simpleName}: ${e.message}")
                runOnUiThread { finish() }
            }
        }.start()
    }

    /**
     * QA: answer "does this box's WebView clear vidfast's _protection/v3, and how fast?".
     *
     * Runs the mint, then fetches the captured master with the WebView's own headers to prove the
     * URL is actually usable (a captured URL that 403s is worse than no URL). Reports one line per
     * fact to `IvriirDiag` so `adb logcat` is the whole interface - no UI, no user interaction.
     * Finishes the activity when done so the result is unambiguous in the log.
     */
    private fun runVidfastProbe(tmdbId: Int, type: String, season: Int, episode: Int) {
        Thread {
            try {
                val attempt = VidfastDirect.resolveAttempt(
                    context = this,
                    tmdbId = tmdbId,
                    type = type,
                    season = season,
                    episode = episode,
                    onStage = { android.util.Log.i("IvriirDiag", "vidfast: stage=$it") },
                )
                android.util.Log.i(
                    "IvriirDiag",
                    "vidfast: mint result stage=${attempt.stage} elapsed=${attempt.elapsedMs}ms ok=${attempt.ok}" +
                        (if (attempt.detail.isNotEmpty()) " detail=${attempt.detail}" else ""),
                )
                val s = attempt.stream
                if (s == null) {
                    android.util.Log.w("IvriirDiag", "vidfast: PROBE FAIL - no playlist captured")
                } else {
                    val safe = s.url.replace(Regex("[?&]s=[^&]*"), "?s=<redacted>")
                    android.util.Log.i("IvriirDiag", "vidfast: captured $safe")
                    android.util.Log.i(
                        "IvriirDiag",
                        "vidfast: headers sent = ${s.headers.keys.sorted().joinToString(",")}",
                    )
                    // Fetch it with those exact headers: a captured URL that 403s is worse than none.
                    val probe = VidfastDirect.probe(s.url, s.headers)
                    android.util.Log.i("IvriirDiag", "vidfast: probe $probe")
                }
            } catch (e: Exception) {
                android.util.Log.e("IvriirDiag", "vidfast: PROBE CRASH ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                android.util.Log.i("IvriirDiag", "vidfast: PROBE DONE")
                runOnUiThread { finish() }
            }
        }.start()
    }
}

/** Which episode comes after this one. Resolved by the picker (it already has the season list). */
private data class EpisodeRef(val season: Int, val episode: Int)

/**
 * Everything the player needs for one playback, including the identity used for Continue
 * Watching. One object instead of a nine-argument lambda keeps the screen wiring readable.
 */
private data class PlayRequest(
    val tmdbId: Int,
    val type: String,
    /** Display title ("Game of Thrones  S2 E3" for series). */
    val title: String,
    /** Clean title without the episode suffix, for Continue Watching. */
    val baseTitle: String,
    val season: Int,
    val episode: Int,
    val poster: String?,
    val backdrop: String?,
    val hlsUrl: String?,
    val hlsReferer: String?,
    val hlsMimeType: String?,
    val candidates: List<EngineApi.Candidate>,
    val subtitles: List<EngineApi.Subtitle>,
    val provider: String,
    /**
     * QA only: pin this rendition height on load, bypassing the saved preference. 0 = normal
     * behaviour. Exists so a hardware test can exercise 2160p without a writable prefs file
     * (the installed build is release, so `run-as` is unavailable).
     */
    val qaPinHeight: Int = 0,
    /** The rung the engine's stored ladder can guarantee (0 = unknown / never probed). */
    val contractRung: Int = 0,
    /** That rung's measured bitrate, for the badge and diagnostics (0 = unknown). */
    val contractKbps: Int = 0,
    /** A 4K upgrade is expected (pre-mint in flight or wanted): the per-source clamp defers. */
    val proactive4k: Boolean = false,
    /**
     * Allow the PLAYER to mint/switch to 4K after playback starts. False when Detail already ran
     * the 4K pre-mint and proved it unavailable: the user asked for "4K or 1080p", not 1080p that
     * silently becomes 4K a minute later (measured AFTMM 2026-12-11: cinesrc 1080 -> vidfast 2160
     * mid-playback). Continue Watching keeps the default true because it never visits Detail.
     */
    val allowProactive4k: Boolean = true,
    /** Height Detail wants the player to reach from the shared vidfast mint (0 = none).
     *  1080 for a 720-only source, 2160 for a 4K ask; the mint's real top may settle lower. */
    val proactiveTarget: Int = 0,
    /** The ceiling the Detail mint actually proved (0 = unknown). Stops the player from asking
     *  for 4K again after Detail already learned the source tops out at 1080/720. */
    val mintTopKnown: Int = 0,
    /** The engine's stored ladder; the menu/clamp read it instead of fetching a master. */
    val ladderVariants: List<EngineApi.Variant> = emptyList(),
    /** Highest rung the DEVICE can decode; the ceiling lets ABR climb to it naturally. */
    val climbRung: Int = 0,
    /** Best rung any OTHER cached candidate can deliver (0 = none): the rail offers only rungs
     * that some source actually has. */
    val otherMaxRung: Int = 0,
    /** Resume point; 0 = start from the beginning. */
    val startPositionMs: Long = 0L,
    /** QA only: auto-trigger a menu swap this many ms into playback. 0 = normal. */
    val qaSwapAfterMs: Int = 0,
    /** QA only: apply this rendition switch N ms into playback (rail path, no UI). */
    val qaQualityAfterMs: Int = 0,
    val qaQualityHeight: Int = 2160,
    /** Next episode to offer when this one ends (null = series finale or a movie). */
    val next: EpisodeRef? = null,
)

private sealed interface Screen {
    data object Home : Screen
    data object Search : Screen
    data object Profiles : Screen
    data class Detail(
        val item: EngineApi.RowItem,
        val initialSeason: Int = 1,
        val initialEpisode: Int = 1,
        /** Resume point handed straight to the player (Continue Watching). */
        val initialPositionMs: Long = 0L,
        /** QA only: apply a rendition switch N ms into playback. */
        val qaQualityAfterMs: Int = 0,
        /** Start playing as soon as the stream resolves (Continue Watching skips the picker). */
        val autoStart: Boolean = false,
    ) : Screen
    data class Player(val request: PlayRequest) : Screen
}

/** Search state kept at App level so leaving the player does not wipe the query/results. */
private class SearchState {
    var query by mutableStateOf("")
    var results by mutableStateOf<List<EngineApi.Item>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var queuedHint by mutableStateOf<String?>(null)
    var loaded by mutableStateOf(false)
    /** Last top-result title/episode queued by warm-on-search in this app run (plain field). */
    var lastWarmQueuedKey: String? = null
}

@Composable
private fun App(
    qaTmdb: Int = 0,
    qaType: String = "movie",
    qaSeason: Int = 1,
    qaEpisode: Int = 1,
    qaStartMs: Int = 0,
    qaHls: String? = null,
    qaRef: String? = null,
    qaSwapAfterMs: Int = 0,
    qaScreen: String? = null,
    qaTitle: String? = null,
    qaDetail: Boolean = false,
    qaQualityAfterMs: Int = 0,
) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    val search = remember { SearchState() }
    // Page B — Labelled Rail. The collapsed flag is hoisted so it survives destination changes;
    // the rail is not mounted at all on the Player (see the scaffold below).
    var railCollapsed by rememberSaveable { mutableStateOf(false) }
    var railActive by remember { mutableStateOf("home") }
    var homeTarget by remember { mutableStateOf<String?>(null) }
    var homeUpdateRequest by remember { mutableStateOf(0) }
    // A screen transition must swallow the key that caused it (or its tail): on AFTMM the ENTER
    // that opened a series Detail arrived again on the always-mounted rail and activated Home
    // 260 ms later (measured 2026-12-13, "From" tmdb=124364). Rail activations are ignored for a
    // short window after any transition; deliberate rail use after that is untouched.
    var railGuardUntil by remember { mutableStateOf(0L) }
    LaunchedEffect(screen) { railGuardUntil = System.currentTimeMillis() + 1000 }
    val railEntryFocus = remember { FocusRequester() }
    // QA deep link to a screen (visual QA only; see onCreate).
    LaunchedEffect(qaScreen) {
        if (qaScreen == "search") screen = Screen.Search
    }
    BackHandler(enabled = screen !is Screen.Home) {
        railActive = "home"
        screen = Screen.Home
    }

    LaunchedEffect(qaHls) {
        if (!qaHls.isNullOrEmpty()) {
            screen = Screen.Player(
                PlayRequest(
                    tmdbId = 0,
                    type = qaType,
                    title = qaTitle ?: "qa stream",
                    baseTitle = qaTitle ?: "qa stream",
                    season = qaSeason,
                    episode = qaEpisode,
                    poster = null,
                    backdrop = null,
                    hlsUrl = qaHls,
                    hlsReferer = qaRef,
                    hlsMimeType = "application/x-mpegURL",
                    candidates = listOf(EngineApi.Candidate("qa", qaHls, qaRef, "application/x-mpegURL")),
                    subtitles = emptyList(),
                    provider = "qa",
                    qaSwapAfterMs = qaSwapAfterMs,
                ),
            )
        }
    }

    LaunchedEffect(qaTmdb) {
        if (qaTmdb > 0 && qaDetail) {
            screen = Screen.Detail(
                item = EngineApi.RowItem(
                    tmdbId = qaTmdb,
                    title = "tmdb:$qaTmdb",
                    year = null,
                    type = qaType,
                    rating = null,
                    poster = null,
                    backdrop = null,
                    description = null,
                ),
                initialSeason = qaSeason,
                initialEpisode = qaEpisode,
                initialPositionMs = qaStartMs.toLong(),
                autoStart = qaStartMs > 0,
                qaQualityAfterMs = qaQualityAfterMs,
            )
            return@LaunchedEffect
        }
        if (qaTmdb > 0) {
            if (qaType == "tv") {
                // QA for a series goes through the real path: Detail (with the requested
                // season/episode preselected) -> the picker -> PLAY.
                screen = Screen.Detail(
                    item = EngineApi.RowItem(
                        tmdbId = qaTmdb,
                        title = "tmdb:$qaTmdb",
                        year = null,
                        type = "tv",
                        rating = null,
                        poster = null,
                        backdrop = null,
                        description = null,
                    ),
                    initialSeason = qaSeason,
                    initialEpisode = qaEpisode,
                    initialPositionMs = qaStartMs.toLong(),
                    autoStart = qaStartMs > 0,
                )
            } else {
                try {
                    val pb = withContext(Dispatchers.IO) {
                        EngineApi.playback(qaTmdb, qaType, qaSeason, qaEpisode)
                    }
                    val best = pb.options.firstOrNull { it.playable } ?: pb.options.firstOrNull()
                    val contract = contractFor(pb)
                    val climb = climbRungFor(pb)
                    val primaryBackend = pb.candidates.firstOrNull()?.backend
                    val otherMaxRung = pb.candidates
                        .filter { it.backend != primaryBackend }
                        .maxOfOrNull { c -> c.variants.maxOfOrNull { it.rung } ?: 0 } ?: 0
                    android.util.Log.i(
                        "IvriirDiag",
                        "qaHook detail after=$qaQualityAfterMs",
                    )
                    android.util.Log.i(
                        "IvriirDiag",
                        "candidates=[${pb.candidates.joinToString { "${it.backend}:${it.variants.maxOfOrNull { v -> v.rung } ?: 0}" }}] " +
                            "hls=${pb.hlsUrl?.takeLast(36)}",
                    )
                    if (best != null) {
                        screen = Screen.Player(
                            PlayRequest(
                                tmdbId = qaTmdb,
                                type = qaType,
                                title = "tmdb:$qaTmdb",
                                baseTitle = "tmdb:$qaTmdb",
                                season = qaSeason,
                                episode = qaEpisode,
                                poster = null,
                                backdrop = null,
                                hlsUrl = pb.hlsUrl ?: best.hlsUrl,
                                hlsReferer = pb.hlsReferer,
                                hlsMimeType = pb.hlsMimeType,
                                candidates = pb.candidates,
                                subtitles = pb.subtitles,
                                provider = best.provider,
                                contractRung = contract.first,
                                contractKbps = contract.second,
                            ladderVariants = pb.variants,
                            climbRung = climb,
                            otherMaxRung = otherMaxRung,
                                qaSwapAfterMs = qaSwapAfterMs,
                            ),
                        )
                    }
                } catch (_: Exception) {
                    // stay on home
                }
            }
        }
    }

    val railPage = when (screen) {
        Screen.Home -> "HOME"
        Screen.Search -> "SEARCH"
        Screen.Profiles -> "PROFILES"
        is Screen.Detail -> "DETAIL"
        is Screen.Player -> ""
    }
    Column(Modifier.fillMaxSize()) {
        // One top navbar for every page except the Player. It spans the full width (above the
        // rail) so the actions sit at the right edge instead of leaving the rail's width as dead
        // space after SEARCH. The title count is gone; Search keeps its result count.
        if (screen !is Screen.Player) {
            SgStatusStrip(
                status = when (screen) {
                    Screen.Search -> when {
                        search.loading -> Str.searching()
                        search.results.isNotEmpty() -> Str.results(search.results.size)
                        // An empty field shows Recent; it is not a failed search.
                        search.loaded && search.query.isNotBlank() -> Str.noResults
                        else -> ""
                    }
                    else -> ""
                },
                onUpdate = {
                    homeUpdateRequest += 1
                    if (screen !is Screen.Home) {
                        railActive = "home"
                        screen = Screen.Home
                    }
                },
                onSearch = {
                    if (screen is Screen.Search) {
                        railActive = "home"
                        screen = Screen.Home
                    } else {
                        railActive = "search"
                        screen = Screen.Search
                    }
                },
                searchLabel = if (screen is Screen.Search) Str.home else Str.search,
                railFocus = railEntryFocus,
            )
        }
    Row(Modifier.weight(1f).fillMaxWidth()) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            when (val s = screen) {
                Screen.Home -> HomeScreen(
                    onOpen = {
                        railGuardUntil = System.currentTimeMillis() + 1000
                        screen = Screen.Detail(it)
                    },
                    onSearch = { railActive = "search"; screen = Screen.Search },
                    onResume = { entry ->
                        // Jump straight back into the episode: the picker is preselected and the
                        // player seeks to the saved position, so "continue" is one button press.
                        railGuardUntil = System.currentTimeMillis() + 1000
                        screen = Screen.Detail(
                            item = EngineApi.RowItem(
                                tmdbId = entry.tmdbId,
                                title = entry.title,
                                year = null,
                                type = entry.type,
                                rating = null,
                                poster = entry.poster,
                                backdrop = entry.backdrop,
                                description = null,
                            ),
                            initialSeason = entry.season.coerceAtLeast(1),
                            initialEpisode = entry.episode.coerceAtLeast(1),
                            initialPositionMs = entry.positionMs,
                            autoStart = true,
                        )
                    },
                    scrollTarget = homeTarget,
                    onScrollDone = { homeTarget = null },
                    railFocus = railEntryFocus,
                    updateRequest = homeUpdateRequest,
                )
                Screen.Search -> SearchScreen(
                    state = search,
                    onPlay = { request -> screen = Screen.Player(request) },
                    onOpenDetail = {
                        // The ENTER that opens Detail can arrive again on the rail ~250 ms later.
                        // Set the guard synchronously here; a LaunchedEffect(screen) runs after
                        // composition and lost the race (measured AFTMM 2026-12-13, "From").
                        railGuardUntil = System.currentTimeMillis() + 1000
                        screen = Screen.Detail(it)
                    },
                    onBack = { railActive = "home"; screen = Screen.Home },
                    railFocus = railEntryFocus,
                )
                Screen.Profiles -> ProfilesScreen(
                    onProfileSwitched = {
                        // A profile switch changes every per-profile surface: drop the cached
                        // Search results (never leak another profile's results) and reload Home
                        // for the new cap/list/continue state.
                        search.query = ""
                        search.results = emptyList()
                        search.loading = false
                        search.error = null
                        search.loaded = false
                        railActive = "home"
                        homeTarget = "top"
                        screen = Screen.Home
                    },
                    onProfileEdited = {
                        // Editing the active profile (name/avatar/kids cap) must not keep stale
                        // Search results from the old cap; Home reloads on next entry.
                        search.query = ""
                        search.results = emptyList()
                        search.loading = false
                        search.error = null
                        search.loaded = false
                    },
                )
                is Screen.Detail -> {
                    // One breadcrumb per transition: 'how did we get to the player' must be answerable
                    // from the log instead of inferred (a Search tap once landed in playback with no
                    // Detail at all and there was no line saying so).
                    android.util.Log.i(
                        "IvriirDiag",
                        "nav detail tmdb=${s.item.tmdbId} type=${s.item.type} " +
                            "ep=${s.initialSeason}/${s.initialEpisode} autoStart=${s.autoStart}",
                    )
                    DetailScreen(
                        item = s.item,
                        initialSeason = s.initialSeason,
                        initialEpisode = s.initialEpisode,
                        initialPositionMs = s.initialPositionMs,
                        autoStart = s.autoStart,
                        // This is the link that was missing: the Screen.Detail field existed and
                        // was set from the intent, but the render site never forwarded it, so the QA
                        // hook always saw 0.
                        qaQualityAfterMs = s.qaQualityAfterMs,
                        onPlay = { request ->
                            android.util.Log.i("IvriirDiag", "nav play tmdb=${request.tmdbId} from=detail")
                            screen = Screen.Player(request)
                        },
                        onOpenTitle = { next ->
                            // "More like this" opens that title's Detail. Same rail guard as every
                            // other transition: the ENTER that opened it must not leak to the rail.
                            railGuardUntil = System.currentTimeMillis() + 1000
                            screen = Screen.Detail(next)
                        },
                    )
                }
                is Screen.Player -> PlayerScreen(
                    request = s.request,
                    onExit = { railActive = "home"; screen = Screen.Home },
                    onNext = { next ->
                        // Auto-advance reuses the whole Detail path (engine cache -> device vixsrc
                        // -> queue -> fallback), so a new episode resolves exactly like a first play.
                        screen = Screen.Detail(
                            item = EngineApi.RowItem(
                                tmdbId = s.request.tmdbId,
                                title = s.request.baseTitle,
                                year = null,
                                type = s.request.type,
                                rating = null,
                                poster = s.request.poster,
                                backdrop = s.request.backdrop,
                                description = null,
                            ),
                            initialSeason = next.season,
                            initialEpisode = next.episode,
                            autoStart = true,
                        )
                    },
                )
            }
        }
        // Page B — Labelled Rail. Never mounted on the Player: the picture is full-bleed and the
        // OSD owns the screen, so there is no hidden tab-stop to land on either.
        if (screen !is Screen.Player) {
            SgRail(
                collapsed = railCollapsed,
                activeId = when (screen) {
                    Screen.Search -> "search"
                    Screen.Home -> railActive
                    Screen.Profiles -> "profiles"
                    else -> null
                },
                onToggle = { railCollapsed = !railCollapsed },
                onNavigate = { item ->
                    val now = System.currentTimeMillis()
                    if (now < railGuardUntil) {
                        android.util.Log.i(
                            "IvriirDiag",
                            "rail nav ignored id=${item.id} page=$railPage wait=${railGuardUntil - now}ms",
                        )
                    } else {
                        android.util.Log.i("IvriirDiag", "rail nav id=${item.id} page=$railPage")
                        railActive = item.id
                        when (item.id) {
                            "home" -> { homeTarget = "top"; screen = Screen.Home }
                            "search" -> { homeTarget = null; screen = Screen.Search }
                            "profiles" -> { homeTarget = null; screen = Screen.Profiles }
                            else -> { homeTarget = item.target; screen = Screen.Home }
                        }
                    }
                },
                entryFocus = railEntryFocus,
            )
        }
    }
    }
}

// ---------------------------------------------------------------- home

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HomeScreen(
    onOpen: (EngineApi.RowItem) -> Unit,
    onSearch: () -> Unit,
    onResume: (ContinueWatching.Entry) -> Unit,
    /** Rail section jump: "top", "continue", or a catalogue row title. */
    scrollTarget: String? = null,
    onScrollDone: () -> Unit = {},
    /** RIGHT from the hero/status SEARCH enters the rail here. */
    railFocus: FocusRequester? = null,
    /** Increment from the shared top bar's UPDATE action; 0 on first composition. */
    updateRequest: Int = 0,
) {
    val context = LocalContext.current
    var rows by remember { mutableStateOf<List<EngineApi.Row>>(emptyList()) }
    var resume by remember { mutableStateOf<List<ContinueWatching.Entry>>(emptyList()) }
    // "Because you watched X": personalised row from the most recent Continue Watching title.
    // Null (hidden) when there is no history or TMDB has no recommendations — never a placeholder.
    var forYou by remember { mutableStateOf<EngineApi.Row?>(null) }
    // My List: local watchlist cards, newest first. Hidden while empty (no placeholder row).
    var myList by remember { mutableStateOf<List<EngineApi.RowItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val firstCard = remember { FocusRequester() }
    // Owned here so a row can scroll itself fully into view when it takes focus.
    val listState = rememberLazyListState()

    // Rail section jumps. "top" returns to the hero; "continue" to the timetable; anything else
    // matches a catalogue row title. The target is cleared once consumed so recomposition does
    // not keep re-scrolling.
    LaunchedEffect(scrollTarget, rows, resume, forYou, myList) {
        val target = scrollTarget ?: return@LaunchedEffect
        if (target == "top") {
            runCatching { listState.animateScrollToItem(0) }
            onScrollDone()
            return@LaunchedEffect
        }
        val fy = forYou
        val ml = myList.isNotEmpty()
        if (rows.isEmpty() && fy == null && !ml) return@LaunchedEffect
        val hasHero = rows.firstOrNull()?.items?.isNullOrEmpty() == false
        val heroOffset = if (hasHero) 1 else 0
        val resumeOffset = if (resume.isNotEmpty()) 1 else 0
        val myListOffset = if (ml) 1 else 0
        val forYouOffset = if (fy != null) 1 else 0
        val cappedProfile = Profiles.active(context).capParam != null
        val rowTarget = railTargetTitle(target, cappedProfile)
        val index = when {
            target == "continue" -> if (resume.isNotEmpty()) heroOffset else -1
            ml && target.equals("My List", ignoreCase = true) -> heroOffset + resumeOffset
            fy != null && target.equals(fy.title, ignoreCase = true) ->
                heroOffset + resumeOffset + myListOffset
            else -> {
                val rowIndex = rows.indexOfFirst { it.title.equals(rowTarget, ignoreCase = true) }
                if (rowIndex >= 0) heroOffset + resumeOffset + myListOffset + forYouOffset + rowIndex else -1
            }
        }
        if (index >= 0) runCatching { listState.animateScrollToItem(index) }
        onScrollDone()
    }

    // ---- self-update ----
    val updateScope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf<UpdateUiState>(UpdateUiState.Idle) }
    var prompt by remember { mutableStateOf<UpdateClient.Check.Available?>(null) }
    // Drop a cached APK for a version that is already installed (i.e. we just upgraded).
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { UpdateClient.cleanInstalled(context) } }

    fun checkForUpdate(verbose: Boolean) {
        if (updateState is UpdateUiState.Checking || updateState is UpdateUiState.Downloading) return
        updateScope.launch {
            updateState = UpdateUiState.Checking
            when (val r = UpdateClient.check(context)) {
                is UpdateClient.Check.Available -> {
                    updateState = UpdateUiState.Available(r.versionName, r.notes, r.assetSize)
                    prompt = r
                }
                is UpdateClient.Check.UpToDate -> updateState = UpdateUiState.UpToDate
                // A silent background check must not shout; only the explicit one reports a failure.
                is UpdateClient.Check.Unavailable ->
                    updateState = if (verbose) UpdateUiState.Failed(r.reason) else UpdateUiState.Idle
            }
        }
    }
    // One silent check per Home entry: short and non-blocking, silent offline.
    LaunchedEffect(Unit) { checkForUpdate(verbose = false) }
    LaunchedEffect(updateRequest) {
        if (updateRequest > 0) checkForUpdate(verbose = true)
    }

    fun startDownload(info: UpdateClient.Check.Available) {
        updateScope.launch {
            updateState = UpdateUiState.Downloading(info.versionName, 0)
            val apk = UpdateClient.download(context, info.assetUrl, info.versionCode) { pct ->
                updateState = UpdateUiState.Downloading(info.versionName, pct)
            }
            if (apk == null) {
                updateState = UpdateUiState.Failed(Str.downloadFailed)
                return@launch
            }
            val problem = withContext(Dispatchers.IO) { UpdateClient.verify(context, apk, info.assetSize) }
            if (problem != null) {
                updateState = UpdateUiState.Failed(problem)
                return@launch
            }
            prompt = null
            if (UpdateClient.install(context, apk)) {
                // Older APKs are dead weight now; keep only this one for the installer.
                withContext(Dispatchers.IO) { UpdateClient.cleanOld(context, apk) }
                updateState = UpdateUiState.Ready(info.versionName)
            } else {
                // API 26+ and unknown sources not granted: send them to the setting, then retry.
                updateState = UpdateUiState.Failed(Str.allowInstallsThenUpdate)
                UpdateClient.unknownSourcesIntent(context)?.let { runCatching { context.startActivity(it) } }
            }
        }
    }

    // Menu key on a Continue Watching card forgets that entry (finished/abandoned). Reloading
    // from disk keeps the row honest without a second source of truth.
    fun forget(entry: ContinueWatching.Entry) {
        ContinueWatching.remove(context, entry.type, entry.tmdbId, entry.season, entry.episode)
        resume = ContinueWatching.list(context)
    }

    // MENU on a My List card removes it directly from Home; reloading from disk keeps the row
    // honest and hides it the moment the last entry goes.
    fun forgetFromMyList(item: EngineApi.RowItem) {
        MyList.remove(context, item.type, item.tmdbId)
        myList = MyList.list(context).map { it.toRowItem() }
        android.util.Log.i("IvriirDiag", "mylist remove tmdb=${item.tmdbId} size=${myList.size}")
    }

    LaunchedEffect(Unit) {
        // Reloaded every time Home is composed, so a position saved by the player shows up as
        // soon as the user backs out.
        resume = withContext(Dispatchers.IO) { ContinueWatching.list(context) }
        myList = withContext(Dispatchers.IO) { MyList.list(context).map { it.toRowItem() } }
        val profile = Profiles.active(context)
        val cap = profile.capParam
        try {
            rows = withContext(Dispatchers.IO) { EngineApi.rows(cap) }
            android.util.Log.i(
                "IvriirDiag",
                "home profile=${profile.id} kids=${profile.kids} cap=${cap ?: "none"} " +
                    "rows=" + rows.joinToString { "${it.title}:${it.items.size}" },
            )
        } catch (e: Exception) {
            error = e.message
        } finally {
            loading = false
        }
        // "Because you watched X": seeded by the most recent Continue Watching entry only.
        // Hidden when there is no history or the engine returns no recommendations.
        val seed = resume.firstOrNull()
        forYou = if (seed == null) null else runCatching {
            withContext(Dispatchers.IO) {
                val exclude = resume.map { it.tmdbId }.toSet()
                EngineApi.forYou(seed.type, seed.tmdbId, cap)?.let { row ->
                    val items = row.items.filter { it.tmdbId !in exclude }
                    if (items.isEmpty()) null else row.copy(items = items)
                }
            }
        }.getOrNull()
        android.util.Log.i(
            "IvriirDiag",
            "home forYou seed=${seed?.type}:${seed?.tmdbId} " +
                "row=${forYou?.title ?: "none"} items=${forYou?.items?.size ?: 0}",
        )
        android.util.Log.i(
            "IvriirDiag",
            "home myList size=${myList.size} ids=${myList.joinToString(",") { "${it.type}:${it.tmdbId}" }}",
        )
    }

    // Grant the FIRST focus exactly once per Home entry.
    //
    // `firstCard` is bound to card 0, and a LazyColumn/LazyRow remembers its own focused card after
    // that. Re-running requestFocus() on every return to Home therefore yanked the selection back to
    // card 0: measured on the emulator, tapping BACK then RIGHT then OK advanced one card the first
    // time and then stuck, reopening the same title forever. The guard below fires once, so the D-pad
    // owns focus from then on.
    var focusGranted by remember { mutableStateOf(false) }
    LaunchedEffect(rows, resume) {
        if (!focusGranted && rows.isNotEmpty()) {
            kotlinx.coroutines.delay(120)
            // The hero is item 0. Scroll there BEFORE asking for focus, otherwise the list can be
            // parked on the Continue table and the hero's focus target is not composed yet, so the
            // request fails and focus falls back to the status strip.
            runCatching { listState.scrollToItem(0) }
            runCatching { firstCard.requestFocus() }
            focusGranted = true
            // Compose brings the focused OPEN button into view with a scroll that at font_scale
            // 2.0 moved the list ~154 px, clipping the hero title against the top of the viewport
            // (measured G7). Once focus has settled, return to the top: OPEN is still fully on
            // screen there, and the title/description are readable again.
            kotlinx.coroutines.delay(180)
            runCatching { listState.scrollToItem(0) }
        }
    }

    Column(Modifier.fillMaxSize().background(SG.bg).padding(top = 18.dp, bottom = 20.dp)) {
        // Update prompt sits under the shared top navbar, over the rows.
        prompt?.let { info ->
            BackHandler { prompt = null }
            UpdatePrompt(
                versionName = info.versionName,
                notes = info.notes,
                size = info.assetSize,
                percent = (updateState as? UpdateUiState.Downloading)?.percent,
                onUpdate = { startDownload(info) },
                onLater = { prompt = null },
            )
        }
        Spacer(Modifier.height(10.dp))
        error?.let {
            Text(Str.homeError(it), color = Color(0xFFFF8A80), fontSize = 15.sp, modifier = Modifier.padding(horizontal = 48.dp).sgLiveRegion())
            Spacer(Modifier.height(8.dp))
        }

        // ONE scrolling list for the whole page.
        //
        // WHY: this used to be a fixed header + a non-scrolling Column holding Continue watching,
        // with only the catalogue rows inside a LazyColumn. Measured on the TV (960x540 dp at
        // density 2): header 92 + Continue watching 242 + one catalogue row 362 = 714 dp against
        // 540 dp of screen, so 174 dp of every poster card was cut off and its title was never
        // fully visible. Making the page a single LazyColumn lets everything scroll, which is what
        // a TV grid needs: nothing may be permanently pinned if the content does not fit.
        // The hero is item 0 of the list (see below): it scrolls away so the shelves get the
        // full 540 dp viewport. It used to sit above the list and permanently eat ~half of it.
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            // Bottom padding must leave room for a WHOLE row beneath the last one.
            //
            // Without it the list runs out of scrollable content at the final row, so
            // animateScrollToItem is clamped there and that row's label stays tucked under the
            // fixed header - measured: "Popular series" clipped while every earlier row was fine.
            // 300 dp is about one poster card, which is exactly the room the last row needs to
            // scroll clear of the header.
            contentPadding = PaddingValues(bottom = 200.dp),
            state = listState,
        ) {
            // NOW panel: the first catalog title as a 3-column instrument readout (art, info,
            // specs), straight from the chosen Signal Guide home scene. It is the first ITEM so
            // it scrolls away instead of pinning half the viewport.
            rows.firstOrNull()?.items?.firstOrNull()?.let { now ->
                item(key = "hero") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)
                            .border(1.dp, SG.line).background(SG.panel).padding(14.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(Modifier.width(ST.artHero).aspectRatio(2f / 3f).border(1.dp, SG.line).background(SG.bg).sgDecorative()) {
                            now.poster?.let {
                                AsyncImage(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            SgLabel(Str.now + Str.dotSeparator + listOfNotNull(now.year, now.type.uppercase()).joinToString(Str.dotSeparator), color = SG.amber, size = ST.meta)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                now.title,
                                color = SG.ink,
                                fontSize = ST.display.sp,
                                letterSpacing = (-0.5).sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            now.description?.let {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    it,
                                    color = SG.muted,
                                    fontSize = ST.body.sp,
                                    lineHeight = 18.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth(0.9f),
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            // FlowRow: at large system font scales the two buttons wrap instead of
                            // pushing past the info column.
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                SgPrimaryButton(
                                    label = Str.open,
                                    onClick = { onOpen(now) },
                                    focusRequester = firstCard,
                                )
                                SgButton(Str.search, onClick = onSearch, rightFocus = railFocus)
                            }
                        }
                        Spacer(Modifier.width(16.dp))
                        // The scene's readout is a stacked spec column, not a horizontal strip.
                        Column(
                            Modifier.width(150.dp).border(1.dp, SG.line).padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            listOf(
                                Str.specYear to (now.year ?: Str.noValue),
                                Str.specScore to (now.rating?.let { "%.1f".format(it) } ?: Str.noValue),
                                Str.specKind to now.type.uppercase(),
                                Str.specReady to Str.yes,
                            ).forEachIndexed { i, (k, v) ->
                                if (i > 0) Spacer(Modifier.height(8.dp))
                                SgLabel(k, size = ST.micro)
                                Text(
                                    v,
                                    color = if (v == Str.yes) SG.signal else SG.ink,
                                    fontSize = ST.value.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            }
            if (resume.isNotEmpty()) {
                // One full-width timetable, exactly as the chosen scene: header row, then the
                // Continue rows stacked vertically. This used to be a horizontal LazyRow of
                // full-width rows, so each item was ~152 dp wide and its title/episode/progress
                // columns collapsed to nothing (measured: only "01" and the time survived).
                item(key = "resume") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SgLabel("\u25B8", color = SG.signal, size = 12, modifier = Modifier.sgDecorative())
                            Spacer(Modifier.width(6.dp))
                            SgLabel(Str.continueHeader, color = SG.ink, size = ST.section)
                            Spacer(Modifier.width(16.dp))
                            SgLabel(Str.menuRemove, size = 10)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth().border(1.dp, SG.line).padding(horizontal = 12.dp, vertical = 6.dp).sgDecorative()) {
                            SgLabel(Str.colIndex, size = 9, modifier = Modifier.width(40.dp))
                            SgLabel(Str.colTitle, size = 9, modifier = Modifier.weight(1.6f))
                            SgLabel(Str.colEpisode, size = 9, modifier = Modifier.weight(1.2f))
                            SgLabel(Str.colProgress, size = 9, modifier = Modifier.weight(1.2f))
                            SgLabel(Str.colLeft, size = 9, modifier = Modifier.width(90.dp))
                        }
                        resume.forEachIndexed { index, entry ->
                            ResumeLine(
                                index = index,
                                entry = entry,
                                focusRequester = null,
                                onClick = { onResume(entry) },
                                onRemove = { forget(entry) },
                            )
                        }
                    }
                }
            }

            // The hero is item 0 and the Continue table (when present) item 1; My List (when
            // non-empty) follows the Continue table, then the personalised "Because you watched"
            // shelf, then the catalogue rows.
            val hasHero = rows.firstOrNull()?.items?.isNullOrEmpty() == false
            val prefix = (if (hasHero) 1 else 0) + (if (resume.isNotEmpty()) 1 else 0)
            val myListOffset = if (myList.isNotEmpty()) 1 else 0
            if (myList.isNotEmpty()) {
                item(key = "myList") {
                    HomeCatalogueRow(
                        row = EngineApi.Row("mylist", Str.myList, myList),
                        listIndex = prefix,
                        focusGranted = focusGranted,
                        listState = listState,
                        onOpen = onOpen,
                        onRemove = { forgetFromMyList(it) },
                        hint = Str.menuRemove,
                    )
                }
            }
            forYou?.let { row ->
                item(key = "forYou") {
                    HomeCatalogueRow(
                        row = row,
                        listIndex = prefix + myListOffset,
                        focusGranted = focusGranted,
                        listState = listState,
                        onOpen = onOpen,
                    )
                }
            }
            val rowsOffset = prefix + myListOffset + (if (forYou != null) 1 else 0)
            itemsIndexed(rows) { rowIndex, row ->
                HomeCatalogueRow(
                    row = row,
                    listIndex = rowsOffset + rowIndex,
                    focusGranted = focusGranted,
                    listState = listState,
                    onOpen = onOpen,
                )
            }
            if (!loading && rows.isEmpty()) {
                item(key = "empty") {
                    Box(
                        Modifier.fillMaxWidth().padding(horizontal = 18.dp)
                            .border(1.dp, SG.line).padding(16.dp),
                    ) {
                        SgLabel(Str.noCatalogueRows, size = 11)
                    }
                }
            }
        }
    }
}

/** Capped (kids/teen) profiles get the engine's cap-filtered rows; rail jumps map to those titles. */
private fun railTargetTitle(target: String, capped: Boolean): String = if (!capped) {
    target
} else {
    when (target) {
        Str.targetTopWeek -> "Top 10 for kids"
        Str.targetPopularMovies -> "Kids movies"
        Str.targetTopRated -> "Family top rated"
        Str.targetPopularSeries -> "Kids series"
        else -> target
    }
}

/**
 * One catalogue shelf on Home: signal caret + title + count, then a horizontal LazyRow of poster
 * cards. Scrolls the whole shelf into view when focus enters it.
 *
 * WHY: a LazyColumn only keeps the FOCUSED ITEM visible, and the focused item here is a card
 * inside a LazyRow - so a row could hold focus while its poster bottom and its own label sat
 * off-screen (measured: the "Popular series" label clipped and Breaking Bad's title cut off at the
 * bottom edge). animateScrollToItem addresses the ROW (label included) by index; scrollOffset -96
 * leaves room for the fixed header (title + Search), or aligning to the top tucks the row's own
 * label underneath it.
 */
@Composable
private fun HomeCatalogueRow(
    row: EngineApi.Row,
    listIndex: Int,
    focusGranted: Boolean,
    listState: LazyListState,
    onOpen: (EngineApi.RowItem) -> Unit,
    /** When set, MENU on a focused card calls this (My List: remove directly from Home). */
    onRemove: ((EngineApi.RowItem) -> Unit)? = null,
    /** Optional right-aligned header hint (e.g. "MENU = REMOVE"). */
    hint: String? = null,
) {
    var rowFocused by remember(row.id) { mutableStateOf(false) }
    LaunchedEffect(rowFocused, listIndex) {
        // Only after entry focus has settled: the first focus must not yank the list away from
        // the hero before the user has moved.
        if (rowFocused && focusGranted) {
            runCatching { listState.animateScrollToItem(listIndex, scrollOffset = -96) }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { rowFocused = it.hasFocus },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SgLabel("\u25B8", color = SG.signal, size = 12, modifier = Modifier.sgDecorative())
            Spacer(Modifier.width(6.dp))
            SgLabel(row.title.uppercase(), color = SG.ink, size = ST.section)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.border(1.dp, SG.line).padding(horizontal = 5.dp)) {
                SgLabel(row.items.size.toString(), size = 10)
            }
            if (hint != null) {
                Spacer(Modifier.weight(1f))
                SgLabel(hint, size = 10)
            }
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            // Vertical inset so a focused card's scale-up does not paint over the row label.
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        ) {
            itemsIndexed(row.items) { _, item ->
                PosterCard(
                    item = item,
                    focusRequester = null,
                    onClick = { onOpen(item) },
                    onRemove = onRemove?.let { remove -> { remove(item) } },
                )
            }
        }
    }
}

/** "Continue watching" card: artwork, episode label, remaining time and a progress bar. */
/** One row of the Continue timetable: number, title, episode, meter+percent, time left. */
@Composable
private fun ResumeLine(
    index: Int,
    entry: ContinueWatching.Entry,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    // 2dp transparent ring always: the table's hairlines stay 1dp, and focus adds a signal ring
    // without changing the row's size (a D-pad table must not reflow when focus moves).
    Box(Modifier.fillMaxWidth().border(2.dp, if (focused) SG.signal else Color.Transparent)) {
        Row(
            Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
                .border(1.dp, SG.line)
                .background(SG.panel)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Menu) { onRemove(); true } else false
                }
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .clickable(onClick = onClick)
                .sgClearA11y(
                    Str.resumeLineA11y(
                        entry.title,
                        Str.episodeOrFilm(entry.isTv, entry.season, entry.episode),
                        (entry.progress * 100).toInt(),
                        fmt(entry.remainingMs),
                    ),
                    click = onClick,
                )
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SgLabel((index + 1).toString().padStart(2, '0'), size = 11, modifier = Modifier.width(40.dp))
            Row(Modifier.weight(1.6f), verticalAlignment = Alignment.CenterVertically) {
                Text(entry.title, color = SG.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SgLabel(
                Str.episodeOrFilm(entry.isTv, entry.season, entry.episode),
                size = 12, modifier = Modifier.weight(1.2f),
            )
            Row(Modifier.weight(1.2f), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(5.dp).background(SG.line).sgDecorative()) {
                    Box(Modifier.fillMaxWidth(entry.progress).height(5.dp).background(SG.signal))
                }
                Spacer(Modifier.width(8.dp))
                SgLabel(Str.percent((entry.progress * 100).toInt()), size = 11)
            }
            Spacer(Modifier.width(12.dp))
            SgLabel(fmt(entry.remainingMs), size = 12, modifier = Modifier.width(90.dp))
        }
    }
}

@Composable
private fun ResumeCard(
    entry: ContinueWatching.Entry,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.colors(containerColor = SG.panel),
        modifier = Modifier
            .width(260.dp)
            // Fire TV remote MENU key. Long-press on a tv-material3 Card is not exposed, and a
            // dedicated key is more discoverable on a remote than a hidden gesture.
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.Menu) {
                    onRemove()
                    true
                } else {
                    false
                }
            }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
    ) {
        Column {
            Box {
                AsyncImage(
                    model = entry.backdrop ?: entry.poster,
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    // 16:9 backdrop at the fixed card width, instead of a hard-coded 146 dp that
                    // made the Continue watching block 242 dp tall and ate half the screen before
                    // the first catalogue row.
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                )
                // Progress bar pinned to the bottom of the artwork.
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(5.dp)
                        .background(Color(0xCC000000)),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(entry.progress)
                            .height(5.dp)
                            .background(SG.signal),
                    )
                }
            }
            Text(
                entry.title,
                color = SG.ink,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Text(
                Str.remainingLine(entry.isTv, entry.season, entry.episode, fmt(entry.remainingMs)),
                color = SG.muted,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp).padding(bottom = 8.dp),
            )
        }
    }
}

@Composable
private fun PosterCard(
    item: EngineApi.RowItem,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
    /** Remote MENU key on a focused card (My List row: remove without opening Detail). */
    onRemove: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    // 2dp transparent ring always, so focus never changes the card's size. The scene's tiles
    // have a 1px frame and no focus scale; this keeps the same geometry on a D-pad.
    Box(
        Modifier
            .width(ST.artTile)
            .border(2.dp, if (focused) SG.signal else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (onRemove != null) {
                    Modifier.onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Menu) {
                            onRemove()
                            true
                        } else false
                    }
                } else {
                    Modifier
                },
            )
            // A stable handle for automated tests.
            //
            // uiautomator reports the FOCUSED Compose node as the header, so a harness had to open
            // cards one by one and read the Detail screen to learn what it had selected - a ~7 min
            // walk with blind BACK -> sleep -> RIGHT steps. This tag makes the card addressable
            // directly: "card:<tmdbId>". contentDescription carries the title FIRST (qa/harness.py
            // matches cards by it) followed by kind, year, rating, rank and NEW for TalkBack.
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(onClick = onClick)
            .sgClearA11y(
                Str.posterA11y(
                    item.title,
                    if (item.type == "tv") Str.series else Str.film,
                    item.year,
                    item.rating,
                    item.rank,
                    item.isNew,
                ),
                testTagValue = "card:${item.tmdbId}",
                click = onClick,
            ),
    ) {
        Column(Modifier.fillMaxWidth().border(1.dp, SG.line).background(SG.panel)) {
            // Poster artwork at a true 2:3 ratio (190 x 285) rather than a fixed 270 dp height.
            //
            // The old 270 dp image + 2-line title + padding came to ~326 dp per card. With the
            // header and Continue watching above it that overflowed the 540 dp screen by 174 dp,
            // so the bottom of every card - including its title - was permanently cut off.
            // aspectRatio keeps the poster correct at any card width instead of hard-coding one.
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
                AsyncImage(
                    model = item.poster,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                // Top 10 rank badge: solid signal tag, dark mono numeral (#1..#10).
                item.rank?.let { rank ->
                    Box(
                        Modifier.align(Alignment.TopStart).padding(4.dp)
                            .background(SG.signal).padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        SgLabel(Str.rank(rank), color = SG.signalInk, size = ST.label, weight = FontWeight.Bold)
                    }
                }
                // NEW badge: only when the engine proved a recent release date (or the row is
                // "New releases"); never shown on an old title.
                if (item.isNew) {
                    Box(
                        Modifier.align(Alignment.TopEnd).padding(4.dp)
                            .background(SG.amber).padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        SgLabel(Str.newBadge, color = SG.bg, size = ST.micro, weight = FontWeight.Bold)
                    }
                }
            }
            Column(Modifier.padding(horizontal = 6.dp, vertical = 5.dp)) {
                Text(
                    item.title,
                    color = SG.ink,
                    fontSize = ST.label.sp,
                    lineHeight = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                // The scene's tile meta: year, quality, rating. A catalogue row carries no quality,
                // so year + rating fill the same slot honestly.
                SgLabel(
                    listOfNotNull(
                        item.year,
                        item.rating?.let { "\u2605${"%.1f".format(it)}" },
                    ).joinToString("  "),
                    size = ST.micro,
                )
            }
        }
    }
}

// -------------------------------------------------------------- detail

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailScreen(
    item: EngineApi.RowItem,
    initialSeason: Int = 1,
    initialEpisode: Int = 1,
    initialPositionMs: Long = 0L,
    autoStart: Boolean = false,
    qaQualityAfterMs: Int = 0,
    onPlay: (PlayRequest) -> Unit,
    onOpenTitle: (EngineApi.RowItem) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val fontScale = LocalDensity.current.fontScale
    // TMDB enrichment for this Detail (genres, certification, cast, trailer, More like this).
    // One engine call; sections render only when their data is real, never as placeholders.
    var detailInfo by remember(item.tmdbId) { mutableStateOf<EngineApi.DetailInfo?>(null) }
    // Honest trailer fallback: a device with neither YouTube nor a browser cannot open the
    // external trailer URL, so say so instead of leaving OK as a dead button.
    var trailerNote by remember(item.tmdbId) { mutableStateOf<String?>(null) }
    // My List membership for this title; toggled by the detail action and persisted on device.
    var inMyList by remember(item.tmdbId) { mutableStateOf(MyList.contains(ctx, item.type, item.tmdbId)) }
    // Active profile + maturity cap. Kids profiles fail closed: without a known certification
    // the title is blocked (no resolve, no playback) and the page explains why.
    val activeProfile = remember { Profiles.active(ctx) }
    val capParam = activeProfile.capParam
    var blockedReason by remember(item.tmdbId) { mutableStateOf<String?>(null) }
    var detailTried by remember(item.tmdbId) { mutableStateOf(false) }
    // Owned here so the initial focus settle can return the page to the top (see the focus effect).
    val detailScroll = rememberScrollState()
    var initialScrollSettled by remember(item.tmdbId) { mutableStateOf(false) }
    // Last engine queue request sent from this Detail visit, keyed by title + episode + retry.
    // A resolve-effect restart must never POST /v1/request for the same episode a second time.
    var lastQueuedKey by remember(item.tmdbId) { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var queued by remember { mutableStateOf<String?>(null) }
    val playFocus = remember { FocusRequester() }
    // Safe focus target while PLAY is disabled (contract resolving / 4K mint pending). Without
    // it, a failed playFocus.requestFocus() left focus on the always-mounted rail, and the ENTER
    // that opened Detail (or its repeat) activated rail Home: Search -> Detail -> Home
    // (measured on AFTMM 2026-12-13, "From" tmdb=124364).
    val detailFocus = remember { FocusRequester() }
    val isTv = item.type == "tv"

    // Episode picker. The season list is TMDB metadata, so it exists even when no provider has
    // been probed for this show yet. Selections are read inside start() so a click always uses
    // the latest values instead of whatever the composition captured.
    var tvInfo by remember(item.tmdbId) { mutableStateOf<EngineApi.TvInfo?>(null) }
    var tvError by remember(item.tmdbId) { mutableStateOf<String?>(null) }
    var seasonIdx by remember(item.tmdbId) { mutableStateOf(0) }
    var episode by remember(item.tmdbId) { mutableStateOf(1) }
    // The selected season's episodes (real names/runtimes) and local progress entries for the
    // shelf's NEXT / WATCHED states.
    var seasonList by remember(item.tmdbId) { mutableStateOf<List<EngineApi.Episode>>(emptyList()) }
    var episodesLoading by remember(item.tmdbId) { mutableStateOf(false) }
    var episodesError by remember(item.tmdbId) { mutableStateOf<String?>(null) }
    var resumeEntries by remember(item.tmdbId) { mutableStateOf<List<ContinueWatching.Entry>>(emptyList()) }
    // Quality contract (P2): ONE engine call on Detail tells us the best rung this title's
    // source can actually hold, so PLAY opens there instead of discovering it afterwards.
    var contractRung by remember(item.tmdbId) { mutableStateOf(0) }
    var contractKbps by remember(item.tmdbId) { mutableStateOf(0) }
    // A stream can exist without a stored ladder: a freshly resolved queue title is cached before
    // the ladder backfill parses its master. Readiness is "a source exists", never "a rung is
    // known", or such a title could never be played at all.
    var hasPlayableStream by remember(item.tmdbId) { mutableStateOf(false) }
    // 0 = measuring/ready, 1 = resolving (spinner, no retry yet), 2 = nothing cached.
    var resolveState by remember(item.tmdbId) { mutableStateOf(0) }
    // Live seconds for the resolving pill, so a 40 s runner reads as progress, not a freeze.
    var resolveElapsed by remember(item.tmdbId) { mutableStateOf(0) }
    var resolveRetry by remember(item.tmdbId) { mutableStateOf(0) }
    // Target height for the vidfast mint: 0 none, 1080 when the known source tops out below it,
    // 2160 when 4K is wanted. ONE mint reports the real ceiling (720/1080/2160), which the pills
    // and the player both read. Detail no longer guesses 4K from an empty engine ladder.
    var mintTarget by remember(item.tmdbId) { mutableStateOf(0) }
    // The primary source's real ceiling (contract rung or the vixsrc master), 0 if unknown.
    var sourceTop by remember(item.tmdbId) { mutableStateOf(0) }
    // Per-rung readiness: contract rung is known from the ladder; the vidfast rung is only
    // advertised once the mint PROVES it (never a fake 1080/4K, never a stuck spinner).
    var mintState by remember(item.tmdbId) { mutableStateOf(0) }
    var mintTop by remember(item.tmdbId) { mutableStateOf(0) }
    // Set by start() right before navigation: DisposableEffect must NOT cancel a mint that is
    // about to be consumed by the player.
    var startingPlayback by remember(item.tmdbId) { mutableStateOf(false) }
    // Series-only: quality state for EVERY episode of the show, keyed "season/episode".
    // All episodes and all seasons are seeded as checking (spinner) and probed/pre-minted
    // concurrently; each episode tile reads its own value.
    val episodeQualities = remember(item.tmdbId) {
        mutableStateMapOf<String, EpisodeQuality>()
    }
    // Set when a tapped episode is being prepared/launched: other show-prefetch coroutines stop
    // falling back to vixsrc / updating tiles so playback gets the network and mint workers.
    var tvPlaybackPending by remember(item.tmdbId) { mutableStateOf(false) }
    // P2 (binding): warming is never serial. Every episode of the selected season launches its
    // quick engine + vixsrc probes together; 64 permits covers normal TV seasons (up to 24-30
    // episodes) without the old Semaphore(4) waves that made 720 badges arrive in batches.
    val qualityProbeSemaphore = remember(item.tmdbId) { Semaphore(64) }
    // PLAY is live as soon as a playable source exists. For a series, episodes are played from
    // their rows (with the selected episode's own best source); the top PLAY button stays live
    // once the show metadata is present and prioritises the selected episode's mint on press.
    val qualitiesReady = if (isTv) {
        tvInfo != null && blockedReason == null
    } else {
        hasPlayableStream && !loading && error == null
    }
    // An uncached title gets CHECK AGAIN once the bounded wait has elapsed, so the action is
    // never a dead button and a second press re-queues the resolve.
    val canRetry = !isTv && !qualitiesReady && resolveState == 2
    var playArmed by remember { mutableStateOf(false) }
    LaunchedEffect(qualitiesReady) {
        if (qualitiesReady) {
            kotlinx.coroutines.delay(400)  // swallow a key-up/repeat from the screen that opened Detail
            playArmed = true
        } else {
            playArmed = false
        }
    }
    var startOver by remember(item.tmdbId) { mutableStateOf(false) }
    // Progress is read from history regardless of entry route (Search, Home, long-press Details),
    // so the bar and RESUME/START OVER are identical everywhere.
    val historyEntry = remember(item.tmdbId, initialSeason, initialEpisode) {
        ContinueWatching.find(ctx, item.type, item.tmdbId, initialSeason, initialEpisode)
    }
    val progressFrac = remember(historyEntry, startOver) {
        if (historyEntry == null) 0f
        else if (startOver) 0f
        else if (historyEntry.durationMs > 0) {
            (historyEntry.positionMs.toFloat() / historyEntry.durationMs).coerceIn(0f, 1f)
        } else 0f
    }

    // Enrichment is independent of playback resolution: it loads alongside tvInfo/the contract and
    // a failure just leaves the optional sections out (the page still plays).
    LaunchedEffect(item.tmdbId, item.type) {
        try {
            val info = withContext(Dispatchers.IO) { EngineApi.detail(item.tmdbId, item.type, capParam) }
            detailInfo = info
            android.util.Log.i(
                "IvriirDiag",
                "detail info tmdb=${item.tmdbId} genres=${info.genres.size} " +
                    "cert=${info.certification ?: "-"} cast=${info.cast.size} " +
                    "trailer=${info.trailer?.key ?: "-"} similar=${info.similar.size}",
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Leaving Detail cancels this effect; that is not a fetch failure (it used to log
            // "detail info failed ...: The coroutine scope left the composition").
            throw e
        } catch (e: Exception) {
            android.util.Log.w("IvriirDiag", "detail info failed tmdb=${item.tmdbId}: ${e.message}")
        }
        detailTried = true
    }

    LaunchedEffect(item.tmdbId) {
        if (isTv) {
            try {
                val info = withContext(Dispatchers.IO) { EngineApi.tvInfo(item.tmdbId) }
                tvInfo = info
                // Honour a deep-linked season/episode (QA hook) and keep the picker consistent
                // with what PLAY will send.
                val index = info.seasons.indexOfFirst { it.number == initialSeason }
                if (index >= 0) {
                    seasonIdx = index
                    episode = initialEpisode.coerceIn(1, maxOf(info.seasons[index].episodes, 1))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                tvError = e.message
            }
            try {
                val all = withContext(Dispatchers.IO) { ContinueWatching.list(ctx) }
                resumeEntries = all.filter { it.tmdbId == item.tmdbId && it.type == item.type }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // History is optional decoration on Detail; resolution does not depend on it.
            }
        }
    }

    // The selected season's episode names. Keyed on tvInfo too, because the first pass can run
    // before the season metadata arrives and has no season number to ask for.
    LaunchedEffect(item.tmdbId, seasonIdx, tvInfo) {
        if (!isTv) return@LaunchedEffect
        val season = tvInfo?.seasons?.getOrNull(seasonIdx) ?: return@LaunchedEffect
        episodesLoading = true
        episodesError = null
        try {
            seasonList = withContext(Dispatchers.IO) {
                EngineApi.seasonEpisodes(item.tmdbId, season.number)
            }.episodes
            episodesLoading = false
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Season/episode switch or leaving Detail: the next pass owns the state.
            throw e
        } catch (e: Exception) {
            episodesError = e.message
            seasonList = emptyList()
            episodesLoading = false
        }
    }

    // Series: when the visible season changes, promote that season's episode checks/mints ahead
    // of the rest of the show (all seasons are still checked concurrently in the pool).
    LaunchedEffect(item.tmdbId, item.type, seasonIdx, tvInfo) {
        if (!isTv) return@LaunchedEffect
        val info = tvInfo ?: return@LaunchedEffect
        val seasonNo = info.seasons.getOrNull(seasonIdx)?.number ?: 1
        VidfastMintCache.preferSeason(item.tmdbId, item.type, seasonNo)
    }

    // Series: warm ONLY the selected season. All episodes of that season run the quick HTTP
    // checks (engine + vixsrc) in parallel and the slow vidfast queue is promoted to the
    // focused episode as D-pad focus moves. Previously every season was queued (Elementary
    // put 154 episode jobs behind one Detail visit), diluting time-to-1080 for the season the
    // user is actually browsing. The engine also gets one batch request for the selected
    // season so portable backends can warm it server-side; cache polls update badges when
    // those streams land.
    LaunchedEffect(item.tmdbId, item.type, tvInfo, blockedReason, seasonIdx) {
        if (!isTv) return@LaunchedEffect
        val info = tvInfo ?: return@LaunchedEffect
        if (blockedReason != null) {
            VidfastMintCache.cancelWarm()
            return@LaunchedEffect
        }
        val selectedSeason = info.seasons.getOrNull(seasonIdx)
            ?: info.seasons.firstOrNull() ?: return@LaunchedEffect
        val seasonNo = selectedSeason.number
        val epNumbers = (1..selectedSeason.episodes.coerceAtLeast(0)).toList()
        if (epNumbers.isEmpty()) return@LaunchedEffect
        // A season switch must not keep the previous season's WebView jobs alive.
        VidfastMintCache.cancelWarm()
        val deviceCapRung = QualityMenuPolicy.deviceCapRung(
            DeviceCapabilities.supportsUhd24("video/avc") ||
                DeviceCapabilities.supportsUhd24("video/hevc"),
        )
        val device4k = deviceCapRung >= 2160
        epNumbers.forEach { epNo ->
            episodeQualities[episodeQualityKey(seasonNo, epNo)] = EpisodeQuality.checking(deviceCapRung)
        }
        val activity = ctx.findActivity() ?: return@LaunchedEffect
        val pref = PlayerPrefs.quality(ctx)
        val target = if (device4k && QualityMenuPolicy.allowsBest4k(pref)) 2160 else 1080
        val engineReq = kotlinx.coroutines.CompletableDeferred<EngineApi.SeasonRequestResult?>()
        coroutineScope {
            // Batch engine prewarm: one POST queues every missing episode of the selected
            // season for the portable resolver path; the runner resolves them concurrently.
            launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        EngineApi.requestSeason(item.tmdbId, item.type, item.title, seasonNo, epNumbers)
                    }.getOrNull()
                }
                engineReq.complete(res)
                if (res != null) {
                    android.util.Log.i(
                        "IvriirDiag",
                        "season prewarm queued tmdb=${item.tmdbId} season=$seasonNo eps=${epNumbers.size} " +
                            "missing=${res.missing.size} already=${res.alreadyResolved} " +
                            "delegated=${res.delegated} dispatched=${res.dispatched}",
                    )
                } else {
                    android.util.Log.i(
                        "IvriirDiag",
                        "season prewarm unavailable tmdb=${item.tmdbId} season=$seasonNo eps=${epNumbers.size}",
                    )
                }
            }
            epNumbers.forEach { epNo ->
                launch {
                    val qKey = episodeQualityKey(seasonNo, epNo)
                    val cached = VidfastMintCache.peek(item.tmdbId, item.type, seasonNo, epNo)
                    // Kick off the two quick HTTP checks in parallel, then enqueue the slow WebView
                    // mint. Badges publish as soon as vixsrc answers (~1 s), never waiting on the
                    // vidfast queue.
                    val pbDeferred = async(Dispatchers.IO) {
                        withTimeoutOrNull(8_000L) {
                            qualityProbeSemaphore.withPermit {
                                runCatching {
                                    EngineApi.playback(item.tmdbId, item.type, seasonNo, epNo)
                                }.getOrNull()
                            }
                        }
                    }
                    val vxDeferred = async(Dispatchers.IO) {
                        withTimeoutOrNull(8_000L) {
                            qualityProbeSemaphore.withPermit {
                                runCatching {
                                    VixsrcDirect.resolve(item.tmdbId, item.type, seasonNo, epNo)
                                }.getOrNull()
                            }
                        }
                    }
                    if (cached == null &&
                        !VidfastMintCache.isActive(item.tmdbId, item.type, seasonNo, epNo)
                    ) {
                        VidfastMintCache.warm(
                            activity, item.tmdbId, item.type, seasonNo, epNo,
                            target = target, source = "show",
                        )
                    }
                    val vx = vxDeferred.await()
                    val vxTop = qualityRung(vx?.top ?: 0)
                    val cachedNow = VidfastMintCache.peek(item.tmdbId, item.type, seasonNo, epNo)
                    val cachedTop = qualityRung(cachedNow?.top ?: 0)
                    var top = maxOf(vxTop, cachedTop)
                    var source = when {
                        cachedTop >= vxTop && cachedTop > 0 -> "vidfast-direct"
                        vxTop > 0 -> "vixsrc-direct"
                        else -> ""
                    }
                    var engineTop = 0
                    if (!tvPlaybackPending) {
                        episodeQualities[qKey] = EpisodeQuality(
                            checking = false,
                            topRung = top,
                            source = source,
                            failed = top < 720,
                            deviceCapRung = deviceCapRung,
                        )
                    }
                    android.util.Log.i(
                        "IvriirDiag",
                        "episode check tmdb=${item.tmdbId} season=$seasonNo ep=$epNo " +
                            "top=${top}p src=${source.ifEmpty { "-" }} engine=pending vix=${vxTop}p",
                    )
                    // Engine ladder can add a cached 1080/4K; await it after the fast badge.
                    val pb = pbDeferred.await()
                    engineTop = qualityRung(pb?.variants?.maxOfOrNull { it.rung } ?: 0)
                    if (engineTop > top && !tvPlaybackPending) {
                        top = engineTop
                        source = "cached"
                        episodeQualities[qKey] = EpisodeQuality(
                            checking = false,
                            topRung = top,
                            source = source,
                            failed = top < 720,
                            deviceCapRung = deviceCapRung,
                        )
                        android.util.Log.i(
                            "IvriirDiag",
                            "episode check tmdb=${item.tmdbId} season=$seasonNo ep=$epNo " +
                                "top=${top}p src=${source.ifEmpty { "-" }} engine=${engineTop}p vix=${vxTop}p",
                        )
                    }
                    // Background: wait for this episode's show-wide mint (cancelled when leaving
                    // Detail or when playback starts) and promote the tile to its vidfast rungs.
                    val mint = withTimeoutOrNull(12 * 60_000L) {
                        VidfastMintCache.await(item.tmdbId, item.type, seasonNo, epNo, timeoutMs = 0L)
                    }
                    var mintTopLogged = 0
                    if (mint != null) {
                        val mintTop = qualityRung(mint.top)
                        mintTopLogged = mintTop
                        val newTop = maxOf(top, mintTop)
                        val newSource = if (mintTop >= top && mintTop > 0) "vidfast-direct" else source
                        top = newTop
                        source = newSource
                        if (!tvPlaybackPending) {
                            episodeQualities[qKey] = EpisodeQuality(
                                checking = false,
                                topRung = newTop,
                                source = newSource,
                                failed = newTop < 720,
                                deviceCapRung = deviceCapRung,
                            )
                            android.util.Log.i(
                                "IvriirDiag",
                                "episode mint tmdb=${item.tmdbId} season=$seasonNo ep=$epNo " +
                                    "top=${newTop}p src=${newSource.ifEmpty { "-" }} engine=${engineTop}p " +
                                    "vix=${vxTop}p mint=${mintTop}p",
                            )
                        }
                    }
                    if (top < 720 && !tvPlaybackPending) {
                        // Vixsrc check may have failed transiently; retry once so a sub-720 mint
                        // still settles to the proven 720 fallback instead of looking un-prewarmed.
                        val vx2 = withTimeoutOrNull(8_000L) {
                            withContext(Dispatchers.IO) {
                                qualityProbeSemaphore.withPermit {
                                    runCatching {
                                        VixsrcDirect.resolve(item.tmdbId, item.type, seasonNo, epNo)
                                    }.getOrNull()
                                }
                            }
                        }
                        val vx2Top = qualityRung(vx2?.top ?: 0)
                        if (vx2Top > top) {
                            val newTop = maxOf(top, vx2Top)
                            top = newTop
                            source = "vixsrc-direct"
                            episodeQualities[qKey] = EpisodeQuality(
                                checking = false,
                                topRung = newTop,
                                source = source,
                                failed = newTop < 720,
                                deviceCapRung = deviceCapRung,
                            )
                            android.util.Log.i(
                                "IvriirDiag",
                                "episode quality tmdb=${item.tmdbId} season=$seasonNo ep=$epNo " +
                                    "top=${vx2Top}p src=vixsrc-direct engine=${engineTop}p mint=${mintTopLogged}p",
                            )
                        }
                    }
                }
            }
            // Pick up portable streams as the engine runner resolves the batch queue; one
            // compact status request per poll instead of N /v1/play calls.
            launch {
                val res = engineReq.await() ?: return@launch
                if (res.missing.isEmpty()) return@launch
                val pending = res.missing.toMutableSet()
                val deadline = android.os.SystemClock.elapsedRealtime() + 90_000L
                while (pending.isNotEmpty() &&
                    android.os.SystemClock.elapsedRealtime() < deadline &&
                    !tvPlaybackPending
                ) {
                    kotlinx.coroutines.delay(3_000L)
                    if (tvPlaybackPending) break
                    val statuses = withContext(Dispatchers.IO) {
                        runCatching {
                            EngineApi.seasonStatus(item.tmdbId, seasonNo, pending.toList())
                        }.getOrNull()
                    } ?: continue
                    for ((ep, st) in statuses) {
                        if (!st.cached) continue
                        pending.remove(ep)
                        val qKey = episodeQualityKey(seasonNo, ep)
                        val cur = episodeQualities[qKey]
                        val curTop = if (cur == null || cur.checking) 0 else cur.topRung
                        var newTop = st.topRung
                        var backend = st.backend
                        if (newTop <= 0) {
                            // Engine cached the stream but reported no ladder (queue-only
                            // runner posts before parsing masters; Workers cannot fetch
                            // cinesrc's CDN). playback() probes the master on-device and
                            // returns the synthesized rung so the badge still reaches 1080p.
                            val pb = withContext(Dispatchers.IO) {
                                runCatching {
                                    EngineApi.playback(item.tmdbId, item.type, seasonNo, ep)
                                }.getOrNull()
                            }
                            newTop = qualityRung(pb?.variants?.maxOfOrNull { it.rung } ?: 0)
                            backend = pb?.candidates?.firstOrNull()?.backend ?: backend
                        }
                        if (newTop > curTop && !tvPlaybackPending) {
                            episodeQualities[qKey] = EpisodeQuality(
                                checking = false,
                                topRung = newTop,
                                source = "cached",
                                failed = newTop < 720,
                                deviceCapRung = deviceCapRung,
                            )
                            android.util.Log.i(
                                "IvriirDiag",
                                "episode engine tmdb=${item.tmdbId} season=$seasonNo ep=$ep " +
                                    "top=${newTop}p src=cached backend=${backend ?: "-"}",
                            )
                        }
                    }
                }
            }
        }
    }

    // A series' ladder is per EPISODE, so the contract is keyed on the selection as well.
    //
    // An UNCACHED title used to be a dead end: this effect made one /v1/play call, found no
    // ladder, and the PLAY gate then left the button reading "… LOADING QUALITY" forever without
    // a request ever being sent. Detail now queues the title with the runner itself, polls while
    // the user is here, and turns the action into CHECK AGAIN after a bounded wait.
    LaunchedEffect(item.tmdbId, item.type, seasonIdx, episode, tvInfo, tvError, resolveRetry) {
        val seasonNumber = tvInfo?.seasons?.getOrNull(seasonIdx)?.number ?: 1
        val episodeNumber = if (isTv) episode else 1
        // A series' season list decides which episode to resolve. Before tvInfo arrives this
        // effect used to guess season 1, call /v1/play (+ vixsrc, sometimes /v1/request), then get
        // cancelled and restarted when tvInfo landed — logging "detail resolve failed: The
        // coroutine scope left the composition" and queueing the title twice. Wait for tvInfo (or
        // tvError, which falls back to the season-1 guess) — both are keys, so the effect starts
        // once, after the selection is settled.
        if (isTv && tvInfo == null && tvError == null) return@LaunchedEffect
        resolveState = 0
        hasPlayableStream = false
        contractRung = 0
        contractKbps = 0
        mintTarget = 0
        mintState = 0
        mintTop = 0
        sourceTop = 0
        blockedReason = null
        // Kids/teen profile: wait for the enrichment certification, then fail closed when the
        // rating is missing or above the cap. Nothing is resolved, queued or minted for a blocked title.
        if (capParam != null) {
            var waited = 0
            while (!detailTried && waited < 4000) {
                kotlinx.coroutines.delay(50)
                waited += 50
            }
            val cert = detailInfo?.certification
            if (cert == null || !Profiles.certAllowed(cert, item.type, capParam)) {
                blockedReason = if (cert == null) {
                    Str.blockedNoCert
                } else {
                    Str.blockedOverCap(cert, Profiles.capLabel(capParam))
                }
                resolveState = 3
                android.util.Log.i(
                    "IvriirDiag",
                    "detail blocked tmdb=${item.tmdbId} profile=${activeProfile.id} cert=${cert ?: "-"}",
                )
                return@LaunchedEffect
            }
        }
        // Series: quality discovery/minting is per episode in the show-wide prefetch above.
        // The old single-selected-episode resolve here caused stale E1 mint state to leak into
        // the tapped episode's PlayRequest and must not run for TV.
        if (isTv) {
            resolveState = 0
            return@LaunchedEffect
        }
        try {
            var current = withContext(Dispatchers.IO) {
                EngineApi.playback(item.tmdbId, item.type, seasonNumber, episodeNumber)
            }
            var rawContract = contractFor(current)
            // No master and no candidate = the engine has never cached this title.
            if (rawContract.first <= 0 && current.hlsUrl == null && current.candidates.isEmpty()) {
                // Before asking the runner, ask vixsrc from THIS device: its tokens are IP-bound,
                // so the engine can never cache a URL this box may use. Measured 2026-12-14:
                // 171-298 ms for the API hop and ~170 ms for a title it does not carry, so the
                // whole attempt is 0.2-2 s instead of a GitHub round trip. Without this, Detail
                // showed NO CACHED SOURCE for a title that could play instantly (Interstellar,
                // tmdb 157336: vixsrc 200 in 171 ms while the engine had nothing), and the PLAY
                // button never called start() on that path.
                val vixT0 = android.os.SystemClock.elapsedRealtime()
                val deviceStream = withContext(Dispatchers.IO) {
                    VixsrcDirect.resolve(item.tmdbId, item.type, seasonNumber, episodeNumber)
                }
                android.util.Log.i(
                    "IvriirDiag",
                    "detail vixsrc tmdb=${item.tmdbId} season=$seasonNumber ep=$episodeNumber " +
                        "hit=${deviceStream != null} ms=${android.os.SystemClock.elapsedRealtime() - vixT0}",
                )
                if (deviceStream != null) {
                    // A native stream the engine cannot know about. PLAY is live now; start() mints
                    // the same URL again (~0.8 s) so the token is fresh at playback time.
                    val pref = PlayerPrefs.quality(ctx)
                    val device4k = DeviceCapabilities.supportsUhd24("video/avc") ||
                        DeviceCapabilities.supportsUhd24("video/hevc")
                    val wantsBest4k = device4k && QualityMenuPolicy.allowsBest4k(pref)
                    // The vixsrc master was parsed on resolve, so this is the real ceiling (e.g.
                    // 720p for "Only Murders"); mint vidfast only when it can improve on it.
                    sourceTop = deviceStream.top
                    mintTarget = when {
                        wantsBest4k && qualityRung(sourceTop) < 2160 -> 2160
                        pref != 720 && qualityRung(sourceTop) < 1080 -> 1080
                        else -> 0
                    }
                    hasPlayableStream = true
                    resolveState = 0
                    return@LaunchedEffect
                }
                resolveState = 1
                // One /v1/request per episode (and per explicit CHECK AGAIN retry): the guard is
                // written BEFORE the network call, so a cancellation mid-POST cannot cause a
                // duplicate queue on the next pass.
                val queueKey = "${item.tmdbId}|${item.type}|$seasonNumber|$episodeNumber|$resolveRetry"
                if (lastQueuedKey != queueKey) {
                    lastQueuedKey = queueKey
                    withContext(Dispatchers.IO) {
                        EngineApi.requestTitle(item.tmdbId, item.type, item.title, seasonNumber, episodeNumber)
                    }
                    android.util.Log.i(
                        "IvriirDiag",
                        "resolve queued tmdb=${item.tmdbId} season=$seasonNumber ep=$episodeNumber",
                    )
                } else {
                    android.util.Log.i(
                        "IvriirDiag",
                        "resolve queue skip duplicate tmdb=${item.tmdbId} season=$seasonNumber ep=$episodeNumber",
                    )
                }
                var waitedS = 0
                // ONE loading state until the answer is known. A title that resolves lands on
                // PLAYABLE directly; only an exhausted wait becomes CHECK AGAIN, so the page never
                // flashes "no source" and then switches to playable (measured 2026-12-14).
                while (waitedS < 180) {
                    kotlinx.coroutines.delay(3000)
                    waitedS += 3
                    current = withContext(Dispatchers.IO) {
                        EngineApi.playback(item.tmdbId, item.type, seasonNumber, episodeNumber)
                    }
                    rawContract = contractFor(current)
                    if (rawContract.first > 0 || current.hlsUrl != null || current.candidates.isNotEmpty()) break
                }
                android.util.Log.i(
                    "IvriirDiag",
                    "resolve done tmdb=${item.tmdbId} waited=${waitedS}s " +
                        "hls=${current.hlsUrl != null} candidates=${current.candidates.size} " +
                        "rung=${rawContract.first}",
                )
            }
            if (rawContract.first <= 0 && current.hlsUrl == null && current.candidates.isEmpty()) {
                resolveState = 2
                return@LaunchedEffect
            }
            val pb = current
            // The primary source's real ceiling: the stored ladder or the contract. Everything
            // downstream (pills, mint target, player) reads this instead of guessing.
            val top = pb.variants.maxOfOrNull { it.rung } ?: 0
            val knownTop = maxOf(top, rawContract.first)
            sourceTop = knownTop
            val pref = PlayerPrefs.quality(ctx)
            val device4k = DeviceCapabilities.supportsUhd24("video/avc") ||
                DeviceCapabilities.supportsUhd24("video/hevc")
            val wantsBest4k = device4k && QualityMenuPolicy.allowsBest4k(pref)
            // ONE mint target: Auto/best wants 4K when this device can decode it; an explicit
            // 720/1080 pin caps the ask. The mint reports the true ceiling (720/1080/2160).
            mintTarget = when {
                wantsBest4k && qualityRung(knownTop) < 2160 -> 2160
                pref != 720 && qualityRung(knownTop) < 1080 -> 1080
                else -> 0
            }
            hasPlayableStream = true
            // A resolve that completed during the wait is READY, not still checking. Without this
            // the pill/button kept the CHECKING label even though qualitiesReady was true.
            resolveState = 0
            val contract0 = rawContract
            val contract = RungMemory.cap(
                contract0.first,
                RungMemory.remembered(ctx, item.tmdbId, item.type),
                pb.variants.map { it.rung },
            ) to contract0.second
            // Prefetch the rung we are about to promise: master, variant playlist, init
            // map and segment 0, all through SwapCache, so PLAY is a local HIT and the
            // player's own master read is cached too.
            withContext(Dispatchers.IO) {
                val master = pb.hlsUrl
                val prefetchKey = master?.let { m ->
                    LadderPrefetch.key(item.tmdbId, item.type, seasonNumber, episodeNumber, m)
                } ?: ""
                // Once per title/episode: the effect re-runs when tvInfo arrives, and a
                // second 6 MB prefetch adds nothing (measured: two runs 66 ms apart).
                if (master != null && contract.first > 0 && LadderPrefetch.get(
                        item.tmdbId, item.type, seasonNumber, episodeNumber, master,
                    ) == null
                ) {
                    val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
                    LadderPrefetch.prefetch(
                        context = ctx,
                        cacheKey = prefetchKey,
                        masterUrl = master,
                        referer = pb.hlsReferer ?: "",
                        extraHeaders = emptyMap(),
                        // Prefetch the rung the player ACTUALLY opens at. Measured cold on
                        // AFTMM: a 2160 contract opened at 3840x2160 (cinesrc lists 4K first),
                        // so prefetching 1080 left the 4K init/segment cold -> TTFF 12.96 s,
                        // while a 1080-only title (prefetch matches open rung) hit 2.05 s.
                        rung = contract.first,
                        shouldStop = { job?.isActive == false },
                    )
                    // Fallback tiers: cache only their MEDIA PLAYLIST (a few KB), never their
                    // segments. Three-tier segment prefetching costs ~32 MB per Detail visit
                    // (2160 ~18.8 MB + 1080 ~9 + 720 ~4.5), evicts neighbouring titles and competes
                    // with PLAY; a warm playlist still saves a round trip when the user switches.
                    pb.variants.map { it.rung }
                        .filter { it > 0 && it != contract.first }
                        .distinct()
                        .sortedDescending()
                        .forEach { rung ->
                            if (job?.isActive == false) return@forEach
                            LadderPrefetch.prefetchPlaylist(
                                context = ctx,
                                cacheKey = prefetchKey + "|$rung",
                                masterUrl = master,
                                referer = pb.hlsReferer ?: "",
                                extraHeaders = emptyMap(),
                                rung = rung,
                                shouldStop = { job?.isActive == false },
                            )
                        }
                }
            }
            // The mint target is chosen above from this top: an unprobed 0 counts as "below 1080"
            // and mints once, which is how a vixsrc-only 720p title reaches 1080.
            contractRung = contract.first
            contractKbps = contract.second
            android.util.Log.i(
                "IvriirDiag",
                "contract detail rung=${contract.first} kbps=${contract.second} " +
                    "season=$seasonNumber ep=$episodeNumber",
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Normal lifecycle (leaving Detail, switching season/episode, CHECK AGAIN): the next
            // pass owns the state, so do not log a failure or overwrite resolveState/contractRung.
            throw e
        } catch (e: Exception) {
            contractRung = 0
            contractKbps = 0
            resolveState = 2
            android.util.Log.w("IvriirDiag", "detail resolve failed: ${e.message}")
        }
    }

    // Tick the resolving pill once a second. Restarts per resolve attempt and stops as soon as
    // the state leaves 1, so nothing animates once the page is settled.
    LaunchedEffect(resolveState) {
        if (resolveState != 1) {
            resolveElapsed = 0
            return@LaunchedEffect
        }
        val start = android.os.SystemClock.elapsedRealtime()
        while (true) {
            kotlinx.coroutines.delay(250)
            resolveElapsed = ((android.os.SystemClock.elapsedRealtime() - start) / 1000).toInt()
        }
    }

    // Do NOT grab focus before the contract resolves: a stray or slightly-held ENTER from the
    // previous screen then starts playback within the first frames (measured: Search -> player with
    // no Detail/TMDB badge). Focusing after the ladder is known keeps the visible PLAY authoritative.
    LaunchedEffect(qualitiesReady, canRetry, playArmed) {
        // playArmed is the key that matters for PLAY: it flips 400 ms after qualitiesReady, when
        // the button becomes enabled/focusable. Requesting focus on the qualitiesReady edge ran
        // while the button was still disabled, so requestFocus() no-opped and the next ENTER hit
        // the rail (measured 2026-12-11 on the uncached path: CHECK AGAIN -> PLAYABLE -> Home).
        // A series used to force the request as soon as tvInfo arrived, which re-created the same
        // bug even while the button read CHECKING SOURCES (measured 2026-12-13, "From").
        // Do NOT pull focus onto CHECK AGAIN: the button sits below the fold, and focusing it
        // scrolled the poster out of view the moment the uncached state appeared (measured
        // 2026-12-14). ENTER on the page itself retries (onKeyEvent below), and the D-pad can
        // still reach the button.
        val ready = qualitiesReady && playArmed
        if (ready) {
            // The button flips enabled in the same frame the effect runs; one retry after layout
            // covers a no-op requestFocus (measured 2026-12-14: deeplink path left no focus).
            runCatching { playFocus.requestFocus() }
            kotlinx.coroutines.delay(120)
            runCatching { playFocus.requestFocus() }
            // Compose's focus bring-into-view scrolled the page ~192 px on open, hiding the
            // meta line and the quality pills above the title (measured 2026-12-15 with the
            // enrichment sections present). Once the initial PLAY focus settles, return to the
            // top so the page opens showing the pills; later focus moves scroll normally.
            if (!initialScrollSettled) {
                initialScrollSettled = true
                kotlinx.coroutines.delay(150)
                // Return to the top at EVERY font scale. Compose's focus bring-into-view scrolls
                // PLAY ~325 px down the page (measured G7 font_scale 2.0: title and pills clipped
                // off the top and unreachable by D-pad). With the compact large-text header the
                // focused PLAY button is still fully on screen at scroll 0 (bounds [332,706]-
                // [769,802] at font_scale 2.0), so scrolling back never hides focus.
                runCatching { detailScroll.scrollTo(0) }
            }
        } else if (!canRetry) {
            runCatching { detailFocus.requestFocus() }
        }
    }

    // ONE mint, started as soon as the source shows a better rung may exist (mintTarget > 0:
    // 1080 when the source tops out at 720, 2160 when 4K is wanted). The WebView pre-warm stays
    // tied to this screen; the first WebView in a process costs ~20 s, which is why this is not
    // done at app launch. PLAY does not wait for it: start() opens the current source and the
    // player consumes this same mint and swaps when it lands.
    LaunchedEffect(mintTarget, hasPlayableStream, blockedReason, item.tmdbId, seasonIdx, episode) {
        if (blockedReason != null) {
            VidfastMintCache.cancelWarm()
            return@LaunchedEffect
        }
        if (!hasPlayableStream) return@LaunchedEffect  // still resolving: never cancel a Search warm
        if (mintTarget == 0) {
            // This Detail resolved and needs no mint (source already meets the saved quality):
            // drop a Search warm for some other title so it does not keep the parked WebView busy.
            VidfastMintCache.cancelWarm()
            return@LaunchedEffect
        }
        val activity = ctx.findActivity()
        if (activity == null) {
            android.util.Log.w("IvriirDiag", "prewarm-gate: no Activity, cannot mint")
            return@LaunchedEffect
        }
        val seasonNo = tvInfo?.seasons?.getOrNull(seasonIdx)?.number ?: 1
        val episodeNo = if (isTv) episode else 1
        // A cached entry that already meets this target means the episode was minted in this
        // session (Search warm, an earlier open, the previous episode): skip the WebView warm-up
        // and let the poll below report state 2 immediately.
        val cached = VidfastMintCache.peek(item.tmdbId, item.type, seasonNo, episodeNo)
        if (cached == null || qualityRung(cached.top) < mintTarget) {
            WebViewPrewarm.warm(activity)
        }
        VidfastMintCache.start(activity, item.tmdbId, item.type, seasonNo, episodeNo, target = mintTarget)
        while (true) {
            val (s, top) = VidfastMintCache.status(item.tmdbId, item.type, seasonNo, episodeNo)
            mintState = s
            mintTop = top
            if (s == 2 || s == 3) break
            kotlinx.coroutines.delay(400)
        }
        android.util.Log.i(
            "IvriirDiag",
            "detail mint tmdb=${item.tmdbId} season=$seasonNo ep=$episodeNo " +
                "target=${mintTarget}p state=$mintState top=${mintTop}p",
        )
    }

    DisposableEffect(item.tmdbId) {
        onDispose {
            if (!startingPlayback) VidfastMintCache.cancel()
        }
    }

    /**
     * Series playback: one request per tapped episode using the best source that episode can
     * actually deliver. A completed vidfast entry >=720p opens immediately; otherwise the fast
     * HTTP sources (vixsrc 720 / cached engine) open right away and the slow background show
     * WebView queue is cancelled instead of blocking playback. If no HTTP source exists, a play
     * mint is awaited as before. Never carries Detail state from another episode, and never
     * opens a 480/720 vixsrc source first when vidfast proved 1080/4K for this episode.
     */
    fun startTvEpisode(seasonNumber: Int, episodeNumber: Int) {
        if (blockedReason != null || loading || startingPlayback) return
        val qKey = episodeQualityKey(seasonNumber, episodeNumber)
        val label = "${item.title}  S$seasonNumber E$episodeNumber"
        val deviceCapRung = QualityMenuPolicy.deviceCapRung(
            DeviceCapabilities.supportsUhd24("video/avc") ||
                DeviceCapabilities.supportsUhd24("video/hevc"),
        )
        tvPlaybackPending = true
        val startAt = if (startOver) 0L
        else if (seasonNumber == initialSeason && episodeNumber == initialEpisode) initialPositionMs else 0L
        val nextEpisode = run {
            val seasons = tvInfo?.seasons ?: emptyList()
            val season = seasons.firstOrNull { it.number == seasonNumber }
            when {
                season == null -> null
                episodeNumber < season.episodes -> EpisodeRef(seasonNumber, episodeNumber + 1)
                else -> {
                    val idx = seasons.indexOfFirst { it.number == seasonNumber }
                    if (idx >= 0 && idx + 1 < seasons.size) EpisodeRef(seasons[idx + 1].number, 1) else null
                }
            }
        }
        scope.launch {
            loading = true
            error = null
            queued = null
            episodeQualities[qKey] = EpisodeQuality.checking(deviceCapRung)
            try {
                val activity = ctx.findActivity() ?: ctx
                val device4k = deviceCapRung >= 2160
                val pref = PlayerPrefs.quality(ctx)
                val wantsBest4k = device4k && QualityMenuPolicy.allowsBest4k(pref)
                val mintTargetRung = if (wantsBest4k) 2160 else 1080
                val pbDeferred = scope.async(Dispatchers.IO) {
                    runCatching {
                        EngineApi.playback(item.tmdbId, item.type, seasonNumber, episodeNumber)
                    }.getOrNull()
                }
                val vixDeferred = scope.async(Dispatchers.IO) {
                    runCatching {
                        VixsrcDirect.resolve(item.tmdbId, item.type, seasonNumber, episodeNumber)
                    }.getOrNull()
                }
                val pb = pbDeferred.await() ?: EngineApi.Playback(
                    emptyList(), null, emptyList(), null, null, emptyList(),
                )
                val vix = vixDeferred.await()
                val best = pb.options.firstOrNull { it.playable } ?: pb.options.firstOrNull()
                val ranked = withContext(Dispatchers.IO) {
                    when {
                        pb.candidates.isEmpty() -> emptyList()
                        pb.candidates.any { it.variants.isNotEmpty() } -> EngineApi.rankByLadder(pb.candidates)
                        else -> EngineApi.rankCandidates(pb.candidates)
                    }
                }
                // P2 / best-source: the engine now ranks cached candidates by measured rung, but
                // keep the client honest too - if another cached backend's ladder beats the
                // primary response, play that candidate instead of the newest-but-lower row.
                val pbTop = pb.variants.maxOfOrNull { it.rung } ?: 0
                val rankedBest = ranked.firstOrNull()
                val rankedTop = rankedBest?.variants?.maxOfOrNull { it.rung } ?: 0
                val useRanked = rankedBest != null && rankedBest.url.isNotEmpty() &&
                    (pb.hlsUrl == null || rankedTop > pbTop)
                val pbDecision = if (useRanked) {
                    pb.copy(
                        hlsUrl = rankedBest!!.url,
                        hlsReferer = rankedBest.referer ?: pb.hlsReferer,
                        hlsMimeType = rankedBest.mimeType ?: pb.hlsMimeType,
                        hlsHeaders = if (rankedBest.headers.isNotEmpty()) rankedBest.headers else pb.hlsHeaders,
                        variants = rankedBest.variants,
                    )
                } else {
                    pb
                }
                val rawContract = contractFor(pbDecision)
                val contract = RungMemory.cap(
                    rawContract.first,
                    RungMemory.remembered(ctx, item.tmdbId, item.type),
                    pbDecision.variants.map { it.rung },
                ) to rawContract.second
                val climb = climbRungFor(pbDecision)
                val primaryBackend = rankedBest?.backend ?: pb.candidates.firstOrNull()?.backend
                val otherMaxRung = pb.candidates
                    .filter { it.backend != primaryBackend }
                    .maxOfOrNull { c -> c.variants.maxOfOrNull { it.rung } ?: 0 } ?: 0
                val nativeUrl = pbDecision.hlsUrl ?: best?.hlsUrl
                val enginePrimary = nativeUrl?.let { url ->
                    if (useRanked) {
                        rankedBest
                    } else {
                        EngineApi.Candidate(
                            backend = rankedBest?.backend ?: best?.backend ?: "cached",
                            url = url,
                            referer = pbDecision.hlsReferer,
                            mimeType = pbDecision.hlsMimeType ?: "application/x-mpegURL",
                            headers = pbDecision.hlsHeaders,
                            variants = pbDecision.variants,
                        )
                    }
                }
                // Fast start: use a completed vidfast entry when it already proves >=720p, else
                // open vixsrc/engine immediately instead of blocking on the slow WebView queue.
                var mintNow = VidfastMintCache.peek(item.tmdbId, item.type, seasonNumber, episodeNumber)
                val cachedMintTop = qualityRung(mintNow?.top ?: 0)
                val haveFastSource = enginePrimary != null ||
                    (vix != null && qualityRung(vix.top) > 0)
                if (mintNow == null || cachedMintTop < 720) {
                    if (haveFastSource) {
                        // Stop background show warming before playback so the shared WebView
                        // renderer does not compete with the player on the Fire TV.
                        VidfastMintCache.cancel()
                    } else {
                        VidfastMintCache.start(
                            activity, item.tmdbId, item.type, seasonNumber, episodeNumber,
                            target = mintTargetRung, source = "play",
                        )
                        VidfastMintCache.cancelAllExcept(item.tmdbId, item.type, seasonNumber, episodeNumber)
                        mintNow = VidfastMintCache.await(
                            item.tmdbId, item.type, seasonNumber, episodeNumber, timeoutMs = 45_000L,
                        )
                    }
                } else {
                    // Usable cached entry already exists; drop unrelated show prefetch jobs.
                    VidfastMintCache.cancelAllExcept(item.tmdbId, item.type, seasonNumber, episodeNumber)
                }
                val mint = mintNow
                val vidfastCand = mint?.let {
                    EngineApi.Candidate("vidfast-direct", it.url, it.referer, "application/x-mpegURL", it.headers)
                }
                val vixCand = vix?.let {
                    EngineApi.Candidate("vixsrc-direct", it.url, it.referer, "application/x-mpegURL")
                }
                val engineTop = qualityRung(rawContract.first)
                val mintTop = qualityRung(mint?.top ?: 0)
                val vixTop = qualityRung(vix?.top ?: 0)
                // Best quality by default: a single-rendition vidfast capture can top out at
                // 640x360 while vixsrc proves 720p (measured 2026-12-17, Lovecraft S1E1/E5). Keep
                // the low vidfast URL as a fallback candidate, never ahead of the better source.
                val preferVidfast = EpisodeSourcePolicy.preferVidfast(
                    hasMint = mint != null,
                    mintTop = mintTop,
                    engineTop = engineTop,
                    vixTop = vixTop,
                )
                val preferVix = !preferVidfast && vix != null && vixTop > engineTop
                val candidates = buildList {
                    if (preferVidfast) vidfastCand?.let(::add)
                    if (preferVix) vixCand?.let(::add)
                    enginePrimary?.let(::add)
                    addAll(ranked)
                    if (!preferVix) vixCand?.let(::add)
                    if (!preferVidfast) vidfastCand?.let(::add)
                }.distinctBy { it.url }
                val primaryIsVidfast = preferVidfast || (enginePrimary == null && vix == null)
                val primaryNative = when {
                    primaryIsVidfast -> mint?.url ?: enginePrimary?.url ?: vix?.url
                    preferVix -> vix?.url ?: enginePrimary?.url ?: mint?.url
                    enginePrimary != null -> enginePrimary.url
                    vix != null -> vix.url
                    else -> mint?.url
                }
                if (primaryNative == null && candidates.isEmpty()) {
                    episodeQualities[qKey] = EpisodeQuality.failed(deviceCapRung)
                    error = Str.noPlayableSource()
                    startingPlayback = false
                    return@launch
                }
                val topProven = maxOf(mintTop, engineTop, vixTop)
                val bestSource = when {
                    preferVidfast -> "vidfast-direct"
                    preferVix -> "vixsrc-direct"
                    engineTop > 0 -> "cached"
                    vix != null -> "vixsrc-direct"
                    else -> ""
                }
                episodeQualities[qKey] = EpisodeQuality(
                    checking = false,
                    topRung = topProven,
                    source = bestSource,
                    failed = topProven < 720,
                    deviceCapRung = deviceCapRung,
                )
                val referer = when {
                    primaryIsVidfast && mint != null -> mint.referer
                    preferVix && vix != null -> vix.referer ?: pbDecision.hlsReferer ?: mint?.referer
                    enginePrimary != null && primaryNative == enginePrimary.url ->
                        enginePrimary.referer ?: pbDecision.hlsReferer ?: mint?.referer ?: vix?.referer
                    vix != null -> vix.referer ?: mint?.referer ?: pbDecision.hlsReferer
                    else -> mint?.referer ?: pbDecision.hlsReferer
                }
                val mime = enginePrimary?.mimeType ?: if (mint != null || vix != null) "application/x-mpegURL"
                    else (pbDecision.hlsMimeType ?: "application/x-mpegURL")
                android.util.Log.i(
                    "IvriirDiag",
                    "play tap tmdb=${item.tmdbId} type=${item.type} ep=$seasonNumber/$episodeNumber " +
                        "tvBest=1 vidfast=${mint?.top ?: 0}p rungs=${mint?.rungs ?: emptyList<Int>()} " +
                        "engine=${rawContract.first}p vix=${vix?.top ?: 0}p " +
                        "candidates=[${candidates.joinToString { "${it.backend}:${it.url.takeLast(26)}" }}]",
                )
                startingPlayback = true
                onPlay(
                    PlayRequest(
                        tmdbId = item.tmdbId,
                        type = item.type,
                        title = label,
                        baseTitle = item.title,
                        season = seasonNumber,
                        episode = episodeNumber,
                        poster = item.poster,
                        backdrop = item.backdrop,
                        hlsUrl = primaryNative,
                        hlsReferer = referer,
                        hlsMimeType = mime,
                        candidates = candidates,
                        subtitles = pb.subtitles,
                        provider = when {
                            primaryIsVidfast && mint != null -> "vidfast (pre-minted)"
                            preferVix && vix != null -> "vixsrc (device)"
                            enginePrimary != null && primaryNative == enginePrimary.url ->
                                best?.provider ?: "cached"
                            vix != null -> "vixsrc (device)"
                            mint != null -> "vidfast (pre-minted)"
                            else -> best?.provider ?: "cached"
                        },
                        startPositionMs = startAt,
                        qaQualityAfterMs = qaQualityAfterMs,
                        contractRung = when {
                            primaryIsVidfast && mint != null -> maxOf(contract.first, mintTop)
                            preferVix && vix != null -> maxOf(contract.first, vixTop)
                            enginePrimary != null -> contract.first
                            vix != null -> maxOf(contract.first, vixTop)
                            mint != null -> maxOf(contract.first, mintTop)
                            else -> contract.first
                        },
                        contractKbps = contract.second,
                        // Best/4K preference defers the per-source clamp so a default 1080/4K
                        // title keeps its top rendition instead of being clamped down to 720.
                        proactive4k = QualityMenuPolicy.allowsBest4k(pref),
                        // Fresh per-episode decision: never reuse selected-E1 Detail state.
                        // Fast vixsrc starts at 720; let the player proactively mint vidfast for
                        // this episode and swap up to 1080/4K if it actually proves one (measured:
                        // Alcatraz E3 has a 1080p vidfast master, E1 tops at 720p).
                        proactiveTarget = when {
                            primaryIsVidfast -> 0
                            pref == 720 || pref == 480 -> 0
                            wantsBest4k -> 2160
                            else -> 1080
                        },
                        mintTopKnown = if (primaryIsVidfast) mintTop else 0,
                        allowProactive4k = false,
                        ladderVariants = if (primaryIsVidfast && mint != null) emptyList() else pb.variants,
                        climbRung = climb,
                        otherMaxRung = otherMaxRung,
                        next = nextEpisode,
                    ),
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                tvPlaybackPending = false
                startingPlayback = false
                throw e
            } catch (e: Exception) {
                error = e.message
                tvPlaybackPending = false
                startingPlayback = false
                episodeQualities[qKey] = EpisodeQuality.failed(deviceCapRung)
                android.util.Log.w("IvriirDiag", "tv detail resolve failed: ${e.message}")
            } finally {
                loading = false
            }
        }
    }

    fun start(epOverride: Int? = null) {
        if (blockedReason != null || loading || startingPlayback) return
        val seasonNumber = tvInfo?.seasons?.getOrNull(seasonIdx)?.number ?: 1
        val episodeNumber = if (isTv) (epOverride ?: episode) else 1
        if (isTv) {
            startTvEpisode(seasonNumber, episodeNumber)
            return
        }
        startingPlayback = true
        android.util.Log.i(
            "IvriirDiag",
            "play tap tmdb=${item.tmdbId} type=${item.type} ep=$seasonNumber/$episodeNumber " +
                "mintState=$mintState mintTop=${mintTop}p",
        )
        val label = if (isTv) "${item.title}  S$seasonNumber E$episodeNumber" else item.title
        // Resume only the episode the Detail was opened for. Selecting a different episode must
        // not inherit the saved position of the first one.
        val startAt = if (startOver) 0L
        else if (seasonNumber == initialSeason && episodeNumber == initialEpisode) initialPositionMs else 0L
        // "Up next" is computed here because this is the only place that has the whole season
        // list; the player then needs no network call when the episode ends.
        val nextEpisode = if (isTv) {
            val seasons = tvInfo?.seasons ?: emptyList()
            val season = seasons.getOrNull(seasonIdx)
            when {
                season == null -> null
                episodeNumber < season.episodes -> EpisodeRef(seasonNumber, episodeNumber + 1)
                seasonIdx + 1 < seasons.size -> EpisodeRef(seasons[seasonIdx + 1].number, 1)
                else -> null
            }
        } else {
            null
        }
        scope.launch {
            loading = true
            error = null
            queued = null
            // A ready pre-mint means vidfast will be the primary source; resolve the vixsrc
            // fallback in PARALLEL with /v1/play instead of serially after it (saves the second
            // vixsrc mint from the tap-to-attach path). Cached/non-pre-mint paths keep the
            // original sequential logic untouched.
            val preMintNow = if (mintTarget > 0) {
                VidfastMintCache.peek(item.tmdbId, item.type, seasonNumber, episodeNumber)
                    ?.takeIf { qualityRung(it.top) >= 1080 }
            } else null
            val directDef = if (preMintNow != null) {
                scope.async(Dispatchers.IO) {
                    runCatching {
                        VixsrcDirect.resolve(item.tmdbId, item.type, seasonNumber, episodeNumber)
                    }.getOrNull()
                }
            } else null
            try {
                var pb = withContext(Dispatchers.IO) {
                    EngineApi.playback(item.tmdbId, item.type, seasonNumber, episodeNumber)
                }
                var best = pb.options.firstOrNull { it.playable } ?: pb.options.firstOrNull()
                // Resolve the device-only source BEFORE the "no option" bail: a title the engine
                // has never cached still has an option row, but the old order returned
                // "no playable source" for any response with an empty options list, which is
                // exactly what an uncached title returns when the registry has no row for it.
                var native = pb.hlsUrl ?: best?.hlsUrl
                // The cloud runner cannot mint a vixsrc token that works here (its tokens are
                // IP-bound), so ask vixsrc from this device first: ~0.3 s instead of a WebView.
                var direct: VixsrcDirect.Stream? = null
                if (native == null) {
                    direct = if (directDef != null) {
                        runCatching { directDef.await() }.getOrNull()
                    } else {
                        withContext(Dispatchers.IO) {
                            VixsrcDirect.resolve(item.tmdbId, item.type, seasonNumber, episodeNumber)
                        }
                    }
                    native = direct?.url
                } else {
                    directDef?.cancel()
                }
                if (native == null && best == null) {
                    error = Str.noPlayableSource()
                } else {
                    if (native == null) {
                        // First time this title/episode is played: ask the engine to resolve it and
                        // wait briefly, so it plays natively instead of falling back. The runner
                        // needs ~30-90 s, so do not stall the user that long: after ~20 s play the
                        // fallback and let the cache fill for the next attempt.
                        withContext(Dispatchers.IO) {
                            EngineApi.requestTitle(item.tmdbId, item.type, item.title, seasonNumber, episodeNumber)
                        }
                        queued = Str.queuedPreparing
                        repeat(4) { attempt ->
                            kotlinx.coroutines.delay(5000)
                            pb = withContext(Dispatchers.IO) {
                                EngineApi.playback(item.tmdbId, item.type, seasonNumber, episodeNumber)
                            }
                            native = pb.hlsUrl
                            if (native != null) {
                                queued = Str.queuedReady
                                return@repeat
                            }
                            if (attempt >= 3) {
                                queued = Str.queuedStillPreparing
                            }
                        }
                        best = pb.options.firstOrNull { it.playable } ?: best
                    }
                    // The contract comes from the SAME playback response start() already has, so
                    // PLAY cannot race the Detail badge effect (measured: an auto-start path used
                    // to pass 0 because the effect had not finished).
                    val rawContract = contractFor(pb)
                    val contract0 = rawContract
                    val contract = RungMemory.cap(
                        contract0.first,
                        RungMemory.remembered(ctx, item.tmdbId, item.type),
                        pb.variants.map { it.rung },
                    ) to contract0.second
                    val climb = climbRungFor(pb)
                    val primaryBackend = pb.candidates.firstOrNull()?.backend
                    val otherMaxRung = pb.candidates
                        .filter { it.backend != primaryBackend }
                        .maxOfOrNull { c -> c.variants.maxOfOrNull { it.rung } ?: 0 } ?: 0
                    android.util.Log.i(
                        "IvriirDiag",
                        "qaHook detail after=$qaQualityAfterMs",
                    )
                    android.util.Log.i(
                        "IvriirDiag",
                        "candidates=[${pb.candidates.joinToString { "${it.backend}:${it.variants.maxOfOrNull { v -> v.rung } ?: 0}" }}] " +
                            "hls=${pb.hlsUrl?.takeLast(36)}",
                    )
                    val referer = direct?.referer ?: pb.hlsReferer
                    val mime = if (direct != null) "application/x-mpegURL" else pb.hlsMimeType
                    // Prefer the cached source that can deliver the best rendition.
                    val viaLadder = pb.candidates.any { it.variants.isNotEmpty() }
                    android.util.Log.i(
                        "IvriirDiag",
                        "rank via=${if (viaLadder) "ladder" else "masters"} n=${pb.candidates.size}",
                    )
                    // Engine ladder first: ranking by stored rungs costs no master fetch at all.
                    // The old path fetched every candidate's playlist on the PLAY path.
                    val ranked = withContext(Dispatchers.IO) {
                        if (pb.candidates.any { it.variants.isNotEmpty() }) {
                            EngineApi.rankByLadder(pb.candidates)
                        } else {
                            EngineApi.rankCandidates(pb.candidates)
                        }
                    }
                    val prefNowRaw = PlayerPrefs.quality(ctx)
                    val prefNow = prefNowRaw ?: 0
                    // Consume a finished mint of EITHER tier (1080 or 2160). A 2160 ask that only
                    // reached 1080 still opens the better source. A mint still running stays in the
                    // cache: the player awaits it and swaps with a prefetched handoff (no blackout
                    // beyond the existing swap), so PLAY never waits for the WebView here.
                    // The pref check replaces `mintTarget > 0` because autoStart (Next Episode /
                    // Continue Watching) presses PLAY before the Detail resolve effect has computed
                    // mintTarget — a Search/next-episode warm must still be adopted there.
                    val preMint = if (prefNow != 720) {
                        VidfastMintCache.peek(item.tmdbId, item.type, seasonNumber, episodeNumber)
                            ?.takeIf { qualityRung(it.top) >= 1080 }
                            ?.also {
                                VidfastMintCache.take(item.tmdbId, item.type, seasonNumber, episodeNumber)
                                android.util.Log.i(
                                    "IvriirDiag",
                                    "premint hit tmdb=${item.tmdbId} top=${it.top}p -> opening vidfast first",
                                )
                            }
                    } else {
                        null
                    }
                    if (preMint == null && mintTarget > 0) {
                        android.util.Log.i(
                            "IvriirDiag",
                            "premint peek tmdb=${item.tmdbId} target=${mintTarget}p not ready " +
                                "-> open contract, swap when it lands",
                        )
                    }
                    val candidates = buildList {
                        preMint?.let {
                            add(
                                EngineApi.Candidate(
                                    "vidfast-direct", it.url, it.referer,
                                    "application/x-mpegURL", it.headers,
                                ),
                            )
                        }
                        direct?.let {
                            // Try the device-minted stream first; the engine's cached backends are
                            // the failover, not the other way round.
                            add(EngineApi.Candidate("vixsrc-direct", it.url, it.referer, "application/x-mpegURL"))
                        }
                        addAll(ranked)
                    }
                    val provider = if (direct != null) "vixsrc (device)" else (best?.provider ?: "source")
                    // Native only: the old 7movies WebView fallback is dead (boot http 403) and is
                    // removed from the app. If no native stream survived, stay on Detail with an
                    // honest error instead of entering a zero-candidate Player screen.
                    if (native == null && candidates.isEmpty()) {
                        queued = null
                        error = Str.noPlayableSource()
                        startingPlayback = false
                        android.util.Log.i(
                            "IvriirDiag",
                            "play unavailable tmdb=${item.tmdbId} type=${item.type} " +
                                "season=$seasonNumber ep=$episodeNumber no native candidate",
                        )
                        return@launch
                    }
                    onPlay(
                        PlayRequest(
                            tmdbId = item.tmdbId,
                            type = item.type,
                            title = label,
                            baseTitle = item.title,
                            season = seasonNumber,
                            episode = episodeNumber,
                            poster = item.poster,
                            backdrop = item.backdrop,
                            hlsUrl = native,
                            hlsReferer = referer,
                            hlsMimeType = mime,
                            candidates = candidates,
                            subtitles = pb.subtitles,
                            provider = if (preMint != null) "vidfast (pre-minted)" else provider,
                            startPositionMs = startAt,
                            qaQualityAfterMs = qaQualityAfterMs,
                            contractRung = if (preMint != null) maxOf(contract.first, preMint.top) else contract.first,
                            proactive4k = QualityMenuPolicy.allowsBest4k(prefNowRaw),
                            // What Detail wants the player to reach from the SAME mint. A finished
                            // mint passes its real top; a running one passes the target, and the
                            // player awaits the cache before switching.
                            proactiveTarget = when {
                                qualityRung(mintTop) >= 1080 -> qualityRung(mintTop)
                                qualityRung(mintTarget) >= 1080 -> qualityRung(mintTarget)
                                else -> 0
                            },
                            mintTopKnown = qualityRung(mintTop),
                            // If Detail ran a mint, the player must not start a second one. Without
                            // this, a vixsrc-only 720p title skipped Detail's old gate and the
                            // player spun up a 4K mint that could only end at "tops out at 1080".
                            allowProactive4k = mintTarget == 0 && mintTop == 0,
                            contractKbps = contract.second,
                            ladderVariants = pb.variants,
                            climbRung = climb,
                            otherMaxRung = otherMaxRung,
                            next = nextEpisode,
                        ),
                    )
                }
            } catch (e: Exception) {
                error = e.message
            } finally {
                directDef?.cancel()
                loading = false
            }
        }
    }

    // Continue Watching: jump straight into playback once the picker's selection is settled.
    var autoStarted by remember { mutableStateOf(false) }
    LaunchedEffect(autoStart, tvInfo) {
        if (autoStart && !autoStarted && (!isTv || tvInfo != null)) {
            autoStarted = true
            start()
        }
    }

    // Signal Guide (language C) Detail - "A Poster + Spec": artwork anchored left, the spec
    // column beside it, season/episode steppers under the description, PLAY as the one
    // signal-coloured action, and the season shelf beneath with real episode names.
    // Focus/key root stays OUTSIDE the scrolling Column: a focusable root whose bounds were the
    // whole scrollable content got "brought into view" when it took focus, scrolling the page
    // ~90px on open and hiding the quality pills. Viewport-sized root + inner scroller = no
    // scroll on focus; key handlers still receive everything bubbled from the content.
    Box(
        Modifier.fillMaxSize().background(SG.bg)
            // Returning LEFT from the always-mounted rail lands on this viewport-sized focus root
            // (its bounds touch the rail; child buttons sit further left). Without this redirect
            // the root kept focus silently and UP/DOWN did nothing, so the user could never get
            // back into the Detail content. Once PLAY is ready/armed, hand focus to PLAY.
            .onFocusChanged { state ->
                if (state.isFocused) {
                    val ready = qualitiesReady && playArmed
                    android.util.Log.i(
                        "IvriirDiag",
                        "detail root focus ready=$ready armed=$playArmed canRetry=$canRetry",
                    )
                    if (DetailFocusPolicy.shouldRedirectRootFocus(ready, canRetry)) {
                        runCatching { playFocus.requestFocus() }
                    }
                }
            }
            .focusRequester(detailFocus)
            .focusable()
            .onPreviewKeyEvent { event ->
                // Swallow ENTER only while PLAY is disabled: the key that opened Detail must not
                // leak to the rail (Home) before the contract/4K mint settles.
                val ready = (qualitiesReady && playArmed) || canRetry
                !ready && event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter)
            }
            // Bubbled, not previewed: a focused stepper or button consumes its own ENTER first.
            // With the page focus, ENTER retries the uncached title without the focus jump.
            .onKeyEvent { event ->
                if (canRetry && event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter)
                ) {
                    resolveRetry += 1
                    true
                } else false
            },
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(detailScroll)) {
        Row(
            // Compact vertical rhythm at large system fonts so the title, pills and PLAY stay
            // in one viewport instead of the page opening scrolled halfway down the header
            // (measured G7 font_scale 2.0: title clipped off the top, unreachable by D-pad).
            Modifier.fillMaxWidth().padding(
                horizontal = 22.dp,
                vertical = if (fontScale > 1.25f) 8.dp else 20.dp,
            ),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.width(ST.artPoster)) {
                Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).border(1.dp, SG.line).background(SG.panel).sgDecorative()) {
                    item.poster?.let {
                        AsyncImage(
                            model = it,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                SgLabel(Str.tmdb(item.tmdbId), size = ST.meta)
            }
            Spacer(Modifier.width(24.dp))
            Column(Modifier.weight(1f)) {
                SgLabel(
                    listOfNotNull(
                        item.year,
                        item.type.uppercase(),
                        item.rating?.let { "\u2605 $it" },
                        detailInfo?.runtime?.takeIf { it > 0 }?.let { Str.minutesShort(it) },
                    ).joinToString(Str.wideSeparator),
                    color = SG.signal,
                    size = ST.meta,
                )
                Spacer(Modifier.height(4.dp))
                // Movies keep the single title-quality promise. Series move quality checks to
                // each episode tile (there is no one quality for a whole show: episodes differ).
                if (!isTv) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (!hasPlayableStream) {
                            ReadinessPill(
                                text = when {
                                    blockedReason != null -> Str.blockedPill
                                    resolveState == 2 -> Str.noCachedSource
                                    resolveState == 1 -> Str.resolvingSourceElapsed(resolveElapsed)
                                    else -> Str.checkingSource
                                },
                                color = SG.amber,
                                busy = resolveState != 2 && blockedReason == null,
                                live = true,
                            )
                        } else {
                            // One pill per quality, each driven by evidence, not a guess: the engine's
                            // contract rung, the parsed vixsrc master, and the vidfast mint's real top.
                            val bestKnown = qualityRung(maxOf(contractRung, sourceTop, mintTop))
                            if (bestKnown == 0) {
                                ReadinessPill(text = Str.playable, color = SG.signal, live = true)
                            } else {
                                QualityPill(Str.quality720, bestKnown >= 720, mintTarget >= 720 && mintState < 2)
                                QualityPill(Str.quality1080, bestKnown >= 1080, mintTarget >= 1080 && mintState < 2)
                                QualityPill(Str.quality4k, bestKnown >= 2160, mintTarget >= 2160 && mintState < 2)
                            }
                        }
                    }
                }

                if (historyEntry != null && historyEntry.positionMs > 0) {
                    Spacer(Modifier.height(8.dp))
                    // Progress is shown on EVERY route into Detail, not just a resume tap.
                    Box(
                        Modifier
                            .width(240.dp)
                            .height(3.dp)
                            .background(SG.muted.copy(alpha = 0.25f))
                            .sgDecorative(),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(progressFrac)
                                .height(3.dp)
                                .background(SG.signal),
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SgLabel(
                            Str.resumeAt(startOver, fmt(if (startOver) 0L else historyEntry.positionMs)),
                            color = if (startOver) SG.amber else SG.signal,
                            size = ST.meta,
                        )
                        val toggleLabel = if (startOver) Str.resume else Str.startOver
                        Box(
                            Modifier
                                .border(1.dp, SG.muted.copy(alpha = 0.5f))
                                .clickable { startOver = !startOver }
                                .sgClearA11y(
                                    if (startOver) Str.resumeToggleResume else Str.resumeToggleStartOver,
                                    click = { startOver = !startOver },
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            SgLabel(toggleLabel, color = SG.muted, size = ST.meta)
                        }
                    }
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    item.title,
                    color = SG.ink,
                    fontSize = ST.display.sp,
                    lineHeight = (ST.display + 2).sp,
                    letterSpacing = (-0.5).sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(7.dp))
                item.description?.let {
                    Text(
                        it,
                        color = SG.muted,
                        fontSize = ST.body.sp,
                        lineHeight = 18.sp,
                        // Two lines at large text scale keeps the header (title + pills +
                        // actions) inside one 540 dp viewport; the full synopsis lives on Detail
                        // at normal scale (measured G7 font_scale 2.0).
                        maxLines = if (fontScale > 1.25f) 2 else 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(0.92f),
                    )
                }
                // Genres + certification from TMDB: amber boxed rating (e.g. TV-MA / PG-13) and
                // muted mono genres. Rendered only when the enrichment returned them.
                detailInfo?.let { info ->
                    if (info.certification != null || info.genres.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        // FlowRow + 2-line genres: the genre line wraps at large system fonts
                        // instead of ending in "ACTIO…" (measured font_scale 2.0, G7).
                        FlowRow(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            info.certification?.let { cert ->
                                Box(Modifier.border(1.dp, SG.amber).padding(horizontal = 6.dp, vertical = 2.dp)) {
                                    SgLabel(cert.uppercase(), color = SG.amber, size = ST.meta, weight = FontWeight.Bold)
                                }
                            }
                            if (info.genres.isNotEmpty()) {
                                SgLabel(
                                    info.genres.joinToString(Str.separator).uppercase(),
                                    color = SG.muted,
                                    size = ST.meta,
                                    maxLines = 2,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(if (fontScale > 1.25f) 8.dp else 14.dp))
                // The stepper boxes used to carry this state; keep it as a line so a failed TV
                // metadata fetch is still visible (the shelf cannot render without seasons).
                if (isTv && tvInfo == null) {
                    SgLabel(
                        if (tvError == null) Str.loadingEpisodesShort else Str.noEpisodeList(tvError ?: ""),
                        color = if (tvError == null) SG.muted else SG.amber,
                        size = ST.meta,
                        modifier = Modifier.sgLiveRegion(),
                    )
                    Spacer(Modifier.height(10.dp))
                }
                val playSeason = tvInfo?.seasons?.getOrNull(seasonIdx)?.number ?: 1
                if (blockedReason != null) {
                    Column(
                        Modifier.fillMaxWidth().border(1.dp, SG.amber).padding(horizontal = 12.dp, vertical = 10.dp)
                            .sgLive(
                                "${Str.blockedInProfile} ${activeProfile.name.uppercase()} " +
                                    "${Str.profileWord}. ${blockedReason ?: ""}",
                            ),
                    ) {
                        SgLabel(
                            "${Str.blockedInProfile} ${activeProfile.name.uppercase()} ${Str.profileWord}",
                            color = SG.amber,
                            size = ST.section,
                            weight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        SgLabel(blockedReason ?: "", color = SG.ink, size = ST.meta)
                        Spacer(Modifier.height(4.dp))
                        SgLabel(Str.switchProfileHint, size = ST.micro)
                    }
                } else {
                    // FlowRow: at a large font scale the actions and the key hint wrap onto their
                    // own lines instead of squeezing the buttons off-screen (measured G7).
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SgPrimaryButton(
                            label = when {
                                resolveState == 1 -> Str.resolvingSource
                                canRetry -> Str.checkAgain
                                !qualitiesReady -> Str.loadingButton
                                isTv -> Str.playEpisode(playSeason, episode)
                                else -> Str.play
                            },
                            onClick = {
                                android.util.Log.i(
                                    "IvriirDiag",
                                    "play tap ready=$qualitiesReady armed=$playArmed retry=$canRetry " +
                                        "contract=${contractRung}p mint=$mintState state=$resolveState",
                                )
                                if (qualitiesReady && playArmed) start()
                                else if (canRetry) resolveRetry += 1
                            },
                            focusRequester = playFocus,
                            enabled = (qualitiesReady && playArmed) || canRetry,
                            busy = resolveState == 1,
                        )
                        // Trailer entry: opens the TMDB YouTube trailer externally (Fire TV YouTube
                        // app or browser). No embedded player, no extra WebView.
                        detailInfo?.trailer?.let { trailer ->
                            SgButton(Str.trailer, onClick = {
                                android.util.Log.i("IvriirDiag", "detail trailer tmdb=${item.tmdbId} key=${trailer.key}")
                                trailerNote = null
                                val intent = android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    Uri.parse("https://www.youtube.com/watch?v=${trailer.key}"),
                                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                runCatching { ctx.startActivity(intent) }
                                    .onFailure {
                                        android.util.Log.w("IvriirDiag", "trailer launch failed: ${it.message}")
                                        trailerNote = Str.trailerFailed
                                    }
                            })
                        }
                        // My List toggle: labelled action with an explicit saved state
                        // ("+ MY LIST" ↔ "✓ MY LIST", signal outline while saved). Local + immediate.
                        SgButton(
                            label = if (inMyList) Str.myListSaved else Str.myListAdd,
                            go = inMyList,
                            selectedState = inMyList,
                            state = if (inMyList) Str.savedState else null,
                            onClick = {
                                inMyList = MyList.toggle(ctx, item)
                                android.util.Log.i("IvriirDiag", "mylist toggle tmdb=${item.tmdbId} in=$inMyList")
                            },
                        )
                        Box(
                            Modifier.heightIn(min = ST.control).padding(start = 8.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            SgLabel(if (isTv) Str.detailHintTv else Str.detailHintMovie, size = 10)
                        }
                    }
                }
                trailerNote?.let {
                    Spacer(Modifier.height(8.dp))
                    SgLabel(it, color = SG.amber, size = ST.meta, modifier = Modifier.sgLiveRegion())
                }
                error?.let {
                    Spacer(Modifier.height(12.dp))
                    SgLabel(Str.engineError(it), color = SG.amber, size = 11, modifier = Modifier.sgLiveRegion())
                }
                queued?.let { Spacer(Modifier.height(12.dp)); SgLabel(it.uppercase(), color = SG.signal, size = 11, modifier = Modifier.sgLiveRegion()) }
            }
        }

        // Cast strip: real TMDB headshots + names + characters; skipped when TMDB has no cast.
        detailInfo?.cast?.takeIf { it.isNotEmpty() }?.let { cast ->
            Spacer(Modifier.height(4.dp))
            CastStrip(cast)
        }

        if (isTv && blockedReason == null) {
            val seasons = tvInfo?.seasons ?: emptyList()
            val season = seasons.getOrNull(seasonIdx)
            if (season != null) {
                EpisodeShelf(
                    seasons = seasons,
                    seasonIndex = seasonIdx,
                    season = season.number,
                    episodes = seasonList,
                    selected = episode,
                    resume = resumeEntries,
                    qualities = episodeQualities,
                    loading = episodesLoading,
                    error = episodesError,
                    onEpisodeFocused = { epNo ->
                        VidfastMintCache.focusEpisode(item.tmdbId, item.type, season.number, epNo)
                    },
                    onSelectSeason = { idx ->
                        seasonIdx = idx
                        episode = 1
                    },
                    onPlay = { ep ->
                        episode = ep.number
                        start(ep.number)
                    },
                )
            }
        }
        // "More like this": TMDB recommendations first, then similar titles (deduped by the
        // engine). Poster cards reuse Home's PosterCard; OK opens that title's Detail.
        detailInfo?.similar?.takeIf { blockedReason == null && it.isNotEmpty() }?.let { similar ->
            Spacer(Modifier.height(10.dp))
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(horizontal = 22.dp).padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SgLabel("\u25b8", color = SG.signal, size = 12, modifier = Modifier.sgDecorative())
                    Spacer(Modifier.width(6.dp))
                    SgLabel(Str.moreLikeThis, color = SG.ink, size = ST.section)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.border(1.dp, SG.line).padding(horizontal = 5.dp)) {
                        SgLabel(similar.size.toString(), size = 10)
                    }
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp),
                ) {
                    itemsIndexed(similar) { _, title ->
                        PosterCard(
                            item = title,
                            focusRequester = null,
                            onClick = { onOpenTitle(title) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * Cast strip on Detail: 2:3 headshots from TMDB (initial tile when TMDB has no photo), actor
 * name and character in the mono label voice. Always ONE horizontal row of focusable tiles:
 * D-pad LEFT/RIGHT walks the entire cast and scrolls the row to keep the focused tile visible;
 * UP/DOWN leaves the row normally (PLAY above, More like this below).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CastStrip(cast: List<EngineApi.CastMember>) {
    // Tiles may grow at large system font scales; the row scrolls horizontally instead of wrapping
    // (a FlowRow used to stack cast across two or more lines).
    val fontScale = LocalDensity.current.fontScale
    val tileWidth = if (fontScale <= 1.15f) 92.dp
        else 92.dp * (fontScale.coerceAtMost(2f) * 0.75f).coerceAtLeast(1f)
    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    val tilePx = with(density) { tileWidth.toPx() }
    val stepPx = with(density) { (tileWidth + 10.dp).toPx() }
    var viewportPx by remember { mutableStateOf(0) }
    var focusedIndex by remember { mutableStateOf(-1) }
    LaunchedEffect(focusedIndex) {
        if (focusedIndex >= 0 && viewportPx > 0) {
            val left = focusedIndex * stepPx
            val right = left + tilePx
            val target = when {
                left < scrollState.value -> left
                right > scrollState.value + viewportPx -> right - viewportPx
                else -> null
            }
            if (target != null) {
                scrollState.animateScrollTo(target.toInt().coerceIn(0, scrollState.maxValue))
            }
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgLabel("\u25B8", color = SG.signal, size = 12, modifier = Modifier.sgDecorative())
            Spacer(Modifier.width(6.dp))
            SgLabel(Str.cast, color = SG.ink, size = ST.section)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.border(1.dp, SG.line).padding(horizontal = 5.dp)) {
                SgLabel(cast.size.toString(), size = 10)
            }
        }
        Spacer(Modifier.height(8.dp))
        // Non-lazy Row: at most 15 small tiles, so every tile is composed and reachable by D-pad
        // focus traversal; horizontalScroll follows the focused tile via the effect above.
        Row(
            Modifier.fillMaxWidth()
                .onSizeChanged { viewportPx = it.width }
                .horizontalScroll(scrollState),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            cast.forEachIndexed { index, member ->
                CastTile(
                    member = member,
                    tileWidth = tileWidth,
                    index = index,
                    onFocusChanged = { focused ->
                        if (focused) focusedIndex = index
                        else if (focusedIndex == index) focusedIndex = -1
                    },
                )
            }
        }
    }
}

@Composable
private fun CastTile(
    member: EngineApi.CastMember,
    tileWidth: Dp,
    index: Int,
    onFocusChanged: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier.width(tileWidth)
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
                if (it.isFocused) {
                    android.util.Log.i("IvriirDiag", "detail cast focus index=$index name=${member.name}")
                }
            }
            .focusable()
            .sgA11y(
                if (member.character.isNotBlank()) "${member.name}, ${member.character}"
                else member.name,
            )
            // Constant 2dp ring + 4dp padding so focusing never changes layout geometry.
            .border(2.dp, if (focused) SG.signal else Color.Transparent, RoundedCornerShape(3.dp))
            .background(
                if (focused) Color(0x1F3DDC84) else Color.Transparent,
                RoundedCornerShape(3.dp),
            )
            .padding(4.dp),
    ) {
        Box(
            Modifier.width(56.dp).aspectRatio(2f / 3f)
                .border(1.dp, if (focused) SG.signal else SG.line)
                .background(SG.panel)
                .sgDecorative(),
        ) {
            if (member.profile != null) {
                AsyncImage(
                    model = member.profile,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    SgLabel(member.name.take(1).uppercase(), color = SG.signal, size = 18)
                }
            }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            member.name,
            color = if (focused) SG.signal else SG.ink,
            fontSize = ST.label.sp,
            lineHeight = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (member.character.isNotBlank()) {
            SgLabel(member.character.uppercase(), size = ST.micro, maxLines = 2)
        }
    }
}

/** Episode shelf. The season selector lives in its header: a bordered SEASON n ▾ control that
 *  expands a grid of seasons in place (no overlay, no focus trap), and the rows are the episode
 *  picker. Replaces the old SEASON/EPISODE stepper boxes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EpisodeShelf(
    seasons: List<EngineApi.Season>,
    seasonIndex: Int,
    season: Int,
    episodes: List<EngineApi.Episode>,
    selected: Int,
    resume: List<ContinueWatching.Entry>,
    qualities: Map<String, EpisodeQuality> = emptyMap(),
    loading: Boolean,
    error: String?,
    onEpisodeFocused: (Int) -> Unit = {},
    onSelectSeason: (Int) -> Unit,
    onPlay: (EngineApi.Episode) -> Unit,
) {
    var menuOpen by remember(seasons.size) { mutableStateOf(false) }
    var selectFocused by remember { mutableStateOf(false) }
    val selectFocus = remember { FocusRequester() }
    val currentSeasonFocus = remember { FocusRequester() }

    // BACK closes the picker first; only a second BACK leaves Detail.
    BackHandler(enabled = menuOpen) {
        menuOpen = false
        runCatching { selectFocus.requestFocus() }
    }
    LaunchedEffect(menuOpen) {
        if (menuOpen) {
            // Long enough for the grid to be composed and laid out; the requester throws if the
            // target node has not been placed yet, which used to leave focus on the header.
            kotlinx.coroutines.delay(150)
            runCatching { currentSeasonFocus.requestFocus() }
                .onFailure {
                    android.util.Log.w("IvriirDiag", "season focus failed: ${it.message}")
                }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 4.dp)) {
        val hint = if (menuOpen) Str.seasonHintOpen else Str.seasonHintClosed
        // Normal scale keeps the locked header (hint at the right edge); at large system font
        // scales the header wraps so nothing is pushed off-screen (measured font_scale 2.0, G7).
        val selector: @Composable () -> Unit = {
            SeasonSelector(
                season = season,
                menuOpen = menuOpen,
                focused = selectFocused,
                focusRequester = selectFocus,
                onFocusChanged = { selectFocused = it },
                onToggle = {
                    menuOpen = !menuOpen
                    android.util.Log.i("IvriirDiag", "season menu open=$menuOpen")
                    if (!menuOpen) runCatching { selectFocus.requestFocus() }
                },
            )
        }
        if (LocalDensity.current.fontScale <= 1.25f) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SgLabel("\u25b8", color = SG.signal, size = 12, modifier = Modifier.sgDecorative())
                Spacer(Modifier.width(6.dp))
                selector()
                Spacer(Modifier.width(10.dp))
                if (episodes.isNotEmpty()) SgLabel(Str.episodesCount(episodes.size), size = ST.micro)
                Spacer(Modifier.weight(1f))
                SgLabel(hint, size = ST.micro)
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SgLabel("\u25b8", color = SG.signal, size = 12, modifier = Modifier.sgDecorative())
                selector()
                if (episodes.isNotEmpty()) SgLabel(Str.episodesCount(episodes.size), size = ST.micro)
                SgLabel(hint, size = ST.micro)
            }
        }
        if (menuOpen) {
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth().border(1.dp, SG.line).background(SG.panel).padding(10.dp)) {
                seasons.indices.chunked(6).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEach { idx ->
                            val s = seasons[idx]
                            SeasonCell(
                                // Weight, never a fixed width: six fixed cells plus gaps can
                                // exceed the panel, and Row then squeezes the LAST cell, which
                                // stacked its episode count (measured 2026-12-14).
                                modifier = Modifier.weight(1f),
                                season = s,
                                selected = idx == seasonIndex,
                                focusRequester = if (idx == seasonIndex) currentSeasonFocus else null,
                                onClick = {
                                    menuOpen = false
                                    onSelectSeason(idx)
                                    runCatching { selectFocus.requestFocus() }
                                },
                            )
                        }
                        // Keep a short final row aligned with the full ones instead of stretching
                        // its cells across the width.
                        repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        when {
            loading -> Box(Modifier.fillMaxWidth().border(1.dp, SG.line).padding(14.dp)) {
                SgLabel(Str.loadingEpisodes, size = ST.label)
            }
            error != null -> Box(Modifier.fillMaxWidth().border(1.dp, SG.line).padding(14.dp)) {
                SgLabel(Str.episodeListUnavailable(error), color = SG.amber, size = ST.meta)
            }
            episodes.isEmpty() -> Box(Modifier.fillMaxWidth().border(1.dp, SG.line).padding(14.dp)) {
                SgLabel(Str.noEpisodesInSeason, size = ST.meta)
            }
            else -> episodes.forEach { ep ->
                val saved = resume.firstOrNull { it.season == season && it.episode == ep.number }
                val progress = saved?.progress ?: 0f
                EpisodeRow(
                    ep = ep,
                    selected = ep.number == selected,
                    progress = progress,
                    watched = progress >= 0.9f,
                    next = progress > 0f && progress < 0.9f,
                    quality = qualities[episodeQualityKey(season, ep.number)],
                    onClick = { onPlay(ep) },
                    onFocus = { onEpisodeFocused(ep.number) },
                )
            }
        }
    }
}

/** The `SEASON n ▾` header control: opens/closes the season grid. */
@Composable
private fun SeasonSelector(
    season: Int,
    menuOpen: Boolean,
    focused: Boolean,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.border(1.dp, if (focused || menuOpen) SG.signal else SG.line)
            .background(if (focused || menuOpen) SG.panel else Color.Transparent)
            .onFocusChanged { onFocusChanged(it.isFocused) }
            .focusRequester(focusRequester)
            .clickable(onClick = onToggle)
            .sgClearA11y(
                "${Str.seasonLabel(season)}. Press OK to choose a season.",
                state = if (menuOpen) "Open" else null,
                click = onToggle,
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SgLabel(
            Str.seasonLabel(season),
            color = if (focused || menuOpen) SG.signal else SG.ink,
            size = ST.section,
        )
        Spacer(Modifier.width(8.dp))
        SgLabel(
            if (menuOpen) "\u25b4" else "\u25be",
            color = if (focused || menuOpen) SG.signal else SG.muted,
            size = 11,
            modifier = Modifier.sgDecorative(),
        )
    }
}

/** One season cell: S<n>, episode count, selected = signal frame, focused = signal fill. */
@Composable
private fun SeasonCell(
    modifier: Modifier = Modifier,
    season: EngineApi.Season,
    selected: Boolean,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier.heightIn(min = ST.control)
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .sgClearA11y(
                Str.seasonA11y(season.number, season.episodes, selected),
                selectedState = selected,
                click = onClick,
            )
            .background(if (focused) SG.signal else if (selected) SG.panel else Color.Transparent)
            .border(1.dp, if (focused || selected) SG.signal else SG.line)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(2.dp).height(14.dp)
                .background(if (selected) SG.signal else Color.Transparent)
                .sgDecorative(),
        )
        Spacer(Modifier.width(8.dp))
        SgLabel(
            Str.seasonCellLabel(season.number),
            color = if (focused) SG.signalInk else if (selected) SG.signal else SG.ink,
            size = ST.section,
            weight = if (selected) FontWeight.Bold else FontWeight.Normal,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        SgLabel(
            Str.seasonEpisodesLabel(season.episodes),
            color = if (focused) SG.signalInk.copy(alpha = 0.75f) else SG.muted,
            size = ST.micro,
            maxLines = 1,
        )
    }
}

/** One episode row: number, TMDB still, name + one-line overview, progress, runtime, state.
 *  OK plays that episode. The still and overview come from /v1/season (already fetched). */
@Composable
private fun EpisodeRow(
    ep: EngineApi.Episode,
    selected: Boolean,
    progress: Float,
    watched: Boolean,
    next: Boolean,
    quality: EpisodeQuality? = null,
    onClick: () -> Unit,
    onFocus: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val epName = ep.name.ifBlank { Str.episodeFallbackName(ep.number) }
    val stateLabel = when {
        next -> Str.next
        watched -> Str.watched
        else -> ""
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocus()
                }
                .clickable(onClick = onClick)
                .sgClearA11y(
                    Str.episodeRowA11y(ep.number, epName, ep.runtime, stateLabel.ifBlank { null }),
                    click = onClick,
                )
                .background(if (focused) SG.panel else Color.Transparent)
                // Constant 2dp ring: focus never reflows the shelf.
                .border(2.dp, if (focused) SG.signal else Color.Transparent)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(2.dp).height(30.dp)
                    .background(if (selected) SG.signal else Color.Transparent)
                    .sgDecorative(),
            )
            Spacer(Modifier.width(8.dp))
            SgLabel(
                ep.number.toString().padStart(2, '0'),
                color = if (selected) SG.signal else SG.muted,
                size = ST.meta,
                modifier = Modifier.widthIn(min = 30.dp),
            )
            // 16:9 still (or an empty framed slot when TMDB has none — never fake art).
            Box(
                Modifier.width(88.dp).aspectRatio(16f / 9f)
                    .border(1.dp, SG.line).background(SG.panel).sgDecorative(),
            ) {
                ep.still?.let { still ->
                    AsyncImage(
                        model = still,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    epName,
                    color = if (watched) SG.muted else SG.ink,
                    fontSize = ST.body.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (ep.overview.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        ep.overview,
                        color = SG.muted,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            EpisodeQualityBadges(quality)
            Spacer(Modifier.width(8.dp))
            if (progress > 0f) {
                Box(Modifier.width(72.dp).height(4.dp).background(SG.line).sgDecorative()) {
                    Box(
                        Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(4.dp)
                            .background(SG.signal),
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
            SgLabel(
                if (ep.runtime > 0) Str.minutesShort(ep.runtime) else "",
                size = ST.micro,
                modifier = Modifier.widthIn(min = 42.dp),
            )
            SgLabel(
                stateLabel,
                color = if (next) SG.signal else SG.muted,
                size = ST.micro,
                modifier = Modifier.widthIn(min = 60.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(SG.line).sgDecorative())
    }
}

/**
 * Per-episode quality mini-icons for a series episode row: a spinner while that episode's
 * sources are being checked/pre-minted concurrently, then compact 720 / 1080 / 4K badges with
 * check marks on the rungs that exist (small enough for every episode tile to carry them).
 */
@Composable
private fun EpisodeQualityBadges(quality: EpisodeQuality?) {
    // Missing key = no active check (seeded states always exist); never render an eternal spinner.
    val q = quality ?: EpisodeQuality.failed()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.semantics {
            contentDescription = when {
                q.checking -> "Checking qualities"
                q.failed -> "No quality available"
                else -> buildList {
                    if (q.has720) add("720p")
                    if (q.has1080) add("1080p")
                    if (q.has4k) add("4K")
                }.joinToString(", ").ifEmpty { "No quality available" }
            }
        },
    ) {
        if (q.checking) {
            SgSpinner(size = 10, color = SG.amber)
            Spacer(Modifier.width(2.dp))
        }
        QualityMiniBadge("720", q, 720)
        QualityMiniBadge("1080", q, 1080)
        QualityMiniBadge("4K", q, 2160)
    }
}

@Composable
private fun QualityMiniBadge(short: String, q: EpisodeQuality, rung: Int) {
    val ok = q.has(rung)
    val text = if (ok) "\u2713$short" else short
    Box(
        Modifier
            .border(1.dp, if (ok) SG.signal.copy(alpha = 0.85f) else SG.line)
            .background(if (ok) SG.signal.copy(alpha = 0.14f) else Color.Transparent)
            .padding(horizontal = 3.dp, vertical = 1.dp),
    ) {
        SgLabel(
            text,
            color = if (ok) SG.signal else SG.muted.copy(alpha = 0.65f),
            size = 8,
            maxLines = 1,
        )
    }
}

@Composable
private fun SearchScreen(
    state: SearchState,
    onPlay: (PlayRequest) -> Unit,
    onOpenDetail: (EngineApi.RowItem) -> Unit,
    onBack: () -> Unit,
    /** RIGHT from HOME enters the rail here. */
    railFocus: FocusRequester? = null,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    // Active profile read at search time: a kids profile passes its maturity cap so the engine
    // returns only titles inside it.
    val appCtx = LocalContext.current
    var query by remember { mutableStateOf(state.query) }
    var results by remember { mutableStateOf(state.results) }
    var loading by remember { mutableStateOf(state.loading) }
    var error by remember { mutableStateOf(state.error) }
    var queuedHint by remember { mutableStateOf(state.queuedHint) }

    // Persist back into the App-level holder so returning from the player keeps results.
    fun sync() {
        state.query = query
        state.results = results
        state.loading = loading
        state.error = error
        state.queuedHint = queuedHint
    }

    fun doSearch(raw: String) {
        // No "dune" fallback: an empty query must show an empty field and no results, otherwise
        // the screen claims 16 results the user never asked for (and every QA search appended
        // onto it).
        val q = raw.trim()
        if (q.isEmpty()) {
            results = emptyList()
            loading = false
            sync()
            return
        }
        scope.launch {
            loading = true
            error = null
            queuedHint = null
            try {
                val profile = Profiles.active(appCtx)
                val found = withContext(Dispatchers.IO) { EngineApi.search(q, profile.capParam) }
                // A slow response must not overwrite the screen after the user has already
                // cleared the field: an empty query shows Recent, never stale results.
                if (query.trim() == q) {
                    results = found
                    state.loaded = true
                }
            } catch (e: Exception) {
                if (query.trim() == q) {
                    error = e.message ?: "search failed"
                    results = emptyList()
                }
            } finally {
                loading = false
                sync()
            }
        }
    }

    fun play(item: EngineApi.Item) {
        scope.launch {
            loading = true
            error = null
            try {
                val opts = withContext(Dispatchers.IO) {
                    EngineApi.playback(item.tmdbId, item.type)
                }
                // Resolve the measured contract HERE too: a search result plays instantly,
                // bypassing Detail, and without this it fell back to the 720p Auto ceiling
                // (measured: The Odyssey decoded 1280x720 while its ladder had 2160).
                val contract = contractFor(opts)
                val climb = climbRungFor(opts)
                val best = opts.options.firstOrNull { it.playable } ?: opts.options.firstOrNull()
                if (best != null) {
                    var nativeUrl = opts.hlsUrl ?: best.hlsUrl
                    // vixsrc tokens are IP-bound, so the engine's copy would 403 here; mint one
                    // from this device instead (see VixsrcDirect).
                    var direct: VixsrcDirect.Stream? = null
                    if (nativeUrl == null) {
                        direct = withContext(Dispatchers.IO) {
                            VixsrcDirect.resolve(item.tmdbId, item.type)
                        }
                        nativeUrl = direct?.url
                    }
                    if (nativeUrl == null) {
                        // Not in the cache yet: queue it so the runner resolves it, and play
                        // the fallback meanwhile. Next attempt is native.
                        withContext(Dispatchers.IO) {
                            EngineApi.requestTitle(item.tmdbId, item.type, item.title)
                        }
                        queuedHint = Str.queuedSearchBg
                    }
                    val candidates = buildList {
                        direct?.let {
                            add(EngineApi.Candidate("vixsrc-direct", it.url, it.referer, "application/x-mpegURL"))
                        }
                        addAll(opts.candidates)
                    }
                    if (nativeUrl == null && candidates.isEmpty()) {
                        error = Str.noPlayableSourceFor(item.title)
                        return@launch
                    }
                    onPlay(
                        PlayRequest(
                            tmdbId = item.tmdbId,
                            type = item.type,
                            title = item.title,
                            baseTitle = item.title,
                            season = 1,
                            episode = 1,
                            poster = item.poster,
                            backdrop = null,
                            hlsUrl = nativeUrl,
                            hlsReferer = direct?.referer ?: opts.hlsReferer,
                            hlsMimeType = if (direct != null) "application/x-mpegURL" else opts.hlsMimeType,
                            candidates = candidates,
                            subtitles = opts.subtitles,
                            provider = if (direct != null) "vixsrc (device)" else best.provider,
                            contractRung = contract.first,
                            contractKbps = contract.second,
                            ladderVariants = opts.variants,
                            climbRung = climb,
                        ),
                    )
                } else {
                    error = Str.noPlayableSourceFor(item.title)
                }
            } catch (e: Exception) {
                error = e.message
            } finally {
                loading = false
            }
        }
    }

    // Only fetch the default list on a genuinely fresh screen; returning from the player keeps
    // the previous query and results. The default query is written INTO the field: the scene's
    // field is a value with a caret, and an empty field showing 16 results for "dune" would lie.
    LaunchedEffect(Unit) {
        if (state.results.isEmpty() && state.query.isNotBlank()) doSearch(state.query)
    }

    // Search as you type. Relying on the IME "search" action is fragile with a TV remote
    // (adb/remote ENTER can insert a newline instead), so debounce the query instead.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length >= 2) {
            kotlinx.coroutines.delay(650)
            doSearch(q)
        } else if (q.isEmpty() && results.isNotEmpty()) {
            // Backspacing to an empty field returns the screen to its Recent state.
            doSearch("")
        }
    }

    // ---- Signal Guide (C), Search page B "Oversized Query" ----
    // The field is the unmistakable hero; results stay quiet beneath it in a two-up grid.
    // The query owns the screen because typing is the expensive action on a TV remote.
    val fieldFocus = remember { FocusRequester() }
    val firstResultFocus = remember { FocusRequester() }
    // Recent searches: local, persisted, newest first. Shown only while the query is empty.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var recents by remember { mutableStateOf(SearchRecents.list(ctx)) }
    var clearFocused by remember { mutableStateOf(false) }
    val showRecents = query.isBlank() && results.isEmpty() && recents.isNotEmpty()
    val firstRecentFocus = remember { FocusRequester() }
    var fieldFocused by remember { mutableStateOf(false) }
    // On a TV the leanback keyboard is modal and swallows DOWN. After the user dismisses it with
    // BACK the field loses focus; hand focus to the first result so the next action is a choice,
    // not a hunt. An explicit UP out of the field opts out of the handoff.
    var fieldWasFocused by remember { mutableStateOf(false) }
    var suppressResultFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }
    LaunchedEffect(fieldFocused, results, recents) {
        if (fieldFocused) {
            fieldWasFocused = true
            suppressResultFocus = false
        } else if (fieldWasFocused && !suppressResultFocus && (results.isNotEmpty() || showRecents)) {
            if (results.isNotEmpty()) runCatching { firstResultFocus.requestFocus() }
            else runCatching { firstRecentFocus.requestFocus() }
            fieldWasFocused = false
        }
    }

    // G6 warm-on-search: once results for the settled query are on screen, check the top result's
    // source and (when it cannot already deliver 1080/4K) warm a vidfast mint in the parked
    // WebView. The user's next few seconds (reading results, Detail loading, pressing PLAY) overlap
    // the ~7-9 s mint, so PLAY often opens the 1080/4K source directly instead of swapping to it.
    // Cancelled automatically when the query, results or loading state change, or on leaving Search.
    LaunchedEffect(results, query, loading) {
        if (loading || results.isEmpty()) return@LaunchedEffect
        val q = query.trim()
        if (q.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(450)
        val top = results.firstOrNull() ?: return@LaunchedEffect
        val activity = ctx.findActivity() ?: return@LaunchedEffect
        val pref = PlayerPrefs.quality(ctx) ?: 0
        if (pref == 720) return@LaunchedEffect
        // Search opens a series at S1E1 (season/episode selection happens in Detail), so that is
        // the episode Detail would mint if the user picks this result.
        val season = 1
        val episode = 1
        if (VidfastMintCache.peek(top.tmdbId, top.type, season, episode) != null) return@LaunchedEffect
        if (VidfastMintCache.isActive(top.tmdbId, top.type, season, episode)) return@LaunchedEffect
        val pb = withContext(Dispatchers.IO) {
            runCatching { EngineApi.playback(top.tmdbId, top.type, season, episode) }.getOrNull()
        } ?: return@LaunchedEffect
        // Same target rule as Detail: 4K when asked and decodable, else 1080 when the source tops
        // out below it (an uncached engine result counts as below: vixsrc can only add 720).
        val rawContract = contractFor(pb)
        val knownTop = maxOf(pb.variants.maxOfOrNull { it.rung } ?: 0, rawContract.first)
        val device4k = DeviceCapabilities.supportsUhd24("video/avc") ||
            DeviceCapabilities.supportsUhd24("video/hevc")
        val target = when {
            pref >= 2160 && device4k && qualityRung(knownTop) < 2160 -> 2160
            pref != 720 && qualityRung(knownTop) < 1080 -> 1080
            else -> 0
        }
        if (target == 0) return@LaunchedEffect
        android.util.Log.i(
            "IvriirDiag",
            "warm-search tmdb=${top.tmdbId} type=${top.type} ep=$season/$episode " +
                "target=${target}p knownTop=${knownTop}p q=\"$q\"",
        )
        // G6 follow-up: also ask the engine queue to resolve the top uncached result in the
        // background, so the portable stream can be cached before the user presses PLAY. Only
        // when the engine has no live stream/candidates; keyed on the SearchState (not just this
        // composition) so returning to Search never resets a dead title's queue attempts. Run in
        // the screen scope so an unreachable engine can never delay the on-device vidfast mint.
        val queueKey = "${top.tmdbId}|${top.type}|$season|$episode"
        if (pb.hlsUrl == null && pb.candidates.isEmpty() && state.lastWarmQueuedKey != queueKey) {
            state.lastWarmQueuedKey = queueKey
            scope.launch {
                withContext(Dispatchers.IO) {
                    EngineApi.requestTitle(top.tmdbId, top.type, top.title, season, episode)
                }
                android.util.Log.i(
                    "IvriirDiag",
                    "warm-search queue tmdb=${top.tmdbId} type=${top.type} ep=$season/$episode",
                )
            }
        }
        WebViewPrewarm.warm(activity)
        VidfastMintCache.warm(activity, top.tmdbId, top.type, season, episode, target)
    }

    Column(
        Modifier.fillMaxSize().background(SG.bg).onPreviewKeyEvent { event ->
            // Root-level preview: the field's own handler does not fire on AFTMM (no log),
            // so DOWN is intercepted here before the text field swallows it.
            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionDown &&
                fieldFocused && (results.isNotEmpty() || showRecents)
            ) {
                val ok = if (results.isNotEmpty()) {
                    runCatching { firstResultFocus.requestFocus() }.isSuccess
                } else {
                    runCatching { firstRecentFocus.requestFocus() }.isSuccess
                }
                android.util.Log.i(
                    "IvriirDiag",
                    "search root down ok=$ok results=${results.size} recents=${recents.size}",
                )
                true
            } else {
                false
            }
        },
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(26.dp))
            Column(Modifier.widthIn(max = 630.dp).fillMaxWidth()) {
                SgLabel(Str.searchTagline, color = SG.signal, size = 10)
                Spacer(Modifier.height(10.dp))

                // The oversized field: bordered surface, mono value, blinking signal caret.
                Row(
                    Modifier.fillMaxWidth()
                        .border(1.dp, if (fieldFocused) SG.signal else SG.line)
                        .background(SG.panel)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("\u2315", color = SG.muted, fontSize = 18.sp, modifier = Modifier.sgDecorative())
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            SgLabel(Str.searchPlaceholder, color = SG.muted, size = 12)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = SG.ink, fontSize = ST.display.sp, letterSpacing = 0.2.sp),
                            // The scene's blinking signal caret.
                            cursorBrush = SolidColor(SG.signal),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                recents = SearchRecents.add(ctx, query)
                                doSearch(query)
                            }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(fieldFocus)
                                .onFocusChanged { fieldFocused = it.isFocused }
                                // TalkBack names the edit box; the empty-field placeholder is
                                // a separate label and would otherwise be read as its only
                                // context. mergeDescendants keeps the label on the field's own
                                // accessibility node (measured G7 TalkBack walkthrough).
                                .semantics(mergeDescendants = true) {
                                    contentDescription = Str.searchFieldA11y
                                }
                                // A plain text field traps D-pad focus on TV: pressing Down moves
                                // the caret, not the selection, so the user can never reach the
                                // results. Hand Down/Up back to the focus system instead.
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown
                                        && (event.key == Key.DirectionDown || event.key == Key.DirectionUp)
                                    ) {
                                        if (event.key == Key.DirectionDown) {
                                            // Deterministic: DOWN enters the grid at the FIRST
                                            // result, not whichever column happens to be nearer
                                            // the field's centre (measured: it picked column 2).
                                            // requestFocus() silently no-ops when the first row is
                                            // not bound yet (measured on AFTMM: focus stayed in the
                                            // field and results were unreachable), so fall back to
                                            // the focus system and log which path ran.
                                            val direct = when {
                                                results.isNotEmpty() ->
                                                    runCatching { firstResultFocus.requestFocus() }.isSuccess
                                                showRecents ->
                                                    runCatching { firstRecentFocus.requestFocus() }.isSuccess
                                                else -> false
                                            }
                                            val moved = if (!direct) {
                                                runCatching {
                                                    focusManager.moveFocus(FocusDirection.Down)
                                                }.isSuccess
                                            } else true
                                            android.util.Log.i(
                                                "IvriirDiag",
                                                "search down direct=$direct moved=$moved results=${results.size}",
                                            )
                                        } else {
                                            suppressResultFocus = true
                                            focusManager.moveFocus(FocusDirection.Up)
                                        }
                                        true
                                    } else {
                                        false
                                    }
                                },
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                error?.let {
                    SgLabel(Str.engineError(it), color = SG.amber, size = 10, modifier = Modifier.sgLiveRegion())
                    Spacer(Modifier.height(4.dp))
                }
                queuedHint?.let {
                    SgLabel(it.uppercase(), color = SG.signal, size = 10, modifier = Modifier.sgLiveRegion())
                    Spacer(Modifier.height(4.dp))
                }

                if (results.isEmpty() && query.isBlank()) {
                    if (recents.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            SgLabel("\u25b8", color = SG.signal, size = 10, modifier = Modifier.sgDecorative())
                            Spacer(Modifier.width(6.dp))
                            SgLabel(Str.recent, color = SG.ink, size = ST.meta)
                            Spacer(Modifier.weight(1f))
                            SgLabel(Str.okSearchAgain, size = ST.micro)
                        }
                        Spacer(Modifier.height(6.dp))
                        recents.forEachIndexed { idx, recent ->
                            RecentQueryRow(
                                query = recent,
                                focusRequester = if (idx == 0) firstRecentFocus else null,
                            ) {
                                query = recent
                                doSearch(recent)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        ClearRecentsRow(onFocusChanged = { clearFocused = it }) {
                            recents = SearchRecents.clear(ctx)
                            runCatching { fieldFocus.requestFocus() }
                        }
                    }
                } else if (results.isEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Box(Modifier.fillMaxWidth().border(1.dp, SG.line).padding(16.dp)) {
                        SgLabel(
                            if (loading) Str.searchingEllipsis else Str.noMatches(query),
                            size = 11,
                            modifier = Modifier.sgLiveRegion(),
                        )
                    }
                } else {
                    Spacer(Modifier.height(14.dp))
                    LazyColumn(
                        Modifier.weight(1f),
                        contentPadding = PaddingValues(bottom = 6.dp),
                    ) {
                        itemsIndexed(results.chunked(2)) { chunkIndex, pair ->
                            Row(Modifier.fillMaxWidth()) {
                                pair.forEachIndexed { i, item ->
                                    Box(Modifier.weight(1f)) {
                                        SgResultRow(
                                            item = item,
                                            focusRequester = if (chunkIndex == 0 && i == 0) firstResultFocus else null,
                                        ) {
                                            // Product flow: a result ALWAYS opens Detail, which
                                            // lazily resolves the measured quality ladder; the user
                                            // presses PLAY there. Only Home's resume row skips Detail.
                                            // Opening a result commits the query to Recent searches.
                                            recents = SearchRecents.add(ctx, state.query.ifBlank { query })
                                            onOpenDetail(item.asRowItem())
                                        }
                                    }
                                    if (i == 0) Spacer(Modifier.width(16.dp))
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), horizontalArrangement = Arrangement.End) {
                    SgLabel(
                        if (fieldFocused) {
                            val down = when {
                                results.isNotEmpty() -> Str.downResults
                                showRecents -> Str.downRecent
                                else -> null
                            }
                            Str.searchFooterType(down)
                        } else if (results.isEmpty() && showRecents) {
                            Str.searchFooterRecent(clearFocused)
                        } else {
                            Str.searchFooterResults
                        },
                        size = 9,
                    )
                }
            }
        }
    }
}

/**
 * One compact result line from Search B: 32px-class art, title + mono meta, a right-hand tag.
 * A custom focusable Row rather than a tv-material3 Card: Card's 1.1 focus scale on a full-width
 * grid cell paints over its neighbour, and this row's only focus affordance is the signal border.
 */
/**
 * One recent-search row: the query in the mono label voice with the magnifier glyph, focus ring
 * matching SgResultRow (2dp signal border, panel fill). OK re-runs the query.
 */
@Composable
private fun RecentQueryRow(
    query: String,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(onClick = onClick)
            .sgClearA11y(Str.recentA11y(query), click = onClick)
            .background(if (focused) SG.panel else Color.Transparent)
            .border(2.dp, if (focused) SG.signal else Color.Transparent)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("\u2315", color = if (focused) SG.signal else SG.muted, fontSize = 13.sp, modifier = Modifier.sgDecorative())
        Spacer(Modifier.width(10.dp))
        SgLabel(
            query.uppercase(),
            color = if (focused) SG.ink else SG.muted,
            size = 12,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        SgLabel("\u21b5", color = if (focused) SG.signal else SG.muted, size = 12, modifier = Modifier.sgDecorative())
    }
}

/** Clears the recent-search list and hands focus back to the query field. */
@Composable
private fun ClearRecentsRow(
    onFocusChanged: (Boolean) -> Unit = {},
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .onFocusChanged {
                focused = it.isFocused
                onFocusChanged(it.isFocused)
            }
            .clickable(onClick = onClick)
            .sgClearA11y(Str.clearRecentsA11y, click = onClick)
            .border(1.dp, if (focused) SG.amber else SG.line)
            .background(if (focused) SG.panel else Color.Transparent)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SgLabel(Str.clearRecents, color = if (focused) SG.amber else SG.muted, size = ST.micro)
    }
}

@Composable
private fun SgResultRow(
    item: EngineApi.Item,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        (event.key == Key.DirectionCenter || event.key == Key.Enter)
                    ) {
                        onClick()
                        true
                    } else {
                        false
                    }
                }
                // This custom-focusable row keeps its visible Text children in the accessibility
                // tree (qa/app_flow.py reads them for the grid geometry); the focusable Row node
                // itself carries the spoken label + click action for TalkBack.
                .sgA11y(
                    Str.resultA11y(
                        item.title,
                        if (item.type == "tv") Str.series else Str.film,
                        item.year,
                        item.rating,
                    ),
                    click = onClick,
                )
                .background(if (focused) SG.panel else Color.Transparent)
                // Constant 2dp so focusing never shifts the row by a pixel.
                .border(2.dp, if (focused) SG.signal else Color.Transparent)
                .padding(horizontal = 4.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(22.dp).aspectRatio(2f / 3f).background(SG.line).sgDecorative()) {
                item.poster?.let {
                    AsyncImage(
                        model = it,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                // Two lines: at a large system font "Game of Thrones" used to be cut to
                // "Game of Thr…" by the tag + poster (measured font_scale 2.0, G7).
                Text(
                    item.title,
                    color = SG.ink,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(1.dp))
                SgLabel(
                    listOfNotNull(
                        item.year,
                        item.rating?.let { "\u2605 ${"%.1f".format(it)}" },
                    ).joinToString("  \u00b7  "),
                    size = 10,
                )
            }
            Spacer(Modifier.width(8.dp))
            // The scene tags quality, which a search result does not know until playback is
            // resolved. Show the honest equivalent (kind) in the same slot and grammar.
            SgTag(if (item.type == "tv") Str.series else Str.film)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(SG.line))
    }
}

/** Small hairline tag, mono: the right-hand slot on a result row. */
@Composable
private fun SgTag(text: String, signal: Boolean = false) {
    Box(
        Modifier.border(1.dp, if (signal) SG.signal else SG.line)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        SgLabel(text, color = if (signal) SG.signal else SG.muted, size = 9)
    }
}

/** Search results carry no backdrop; the detail screen treats that as "no art". */
private fun EngineApi.Item.asRowItem(): EngineApi.RowItem = EngineApi.RowItem(
    tmdbId = tmdbId,
    title = title,
    year = year,
    type = type,
    rating = rating,
    poster = poster,
    backdrop = null,
    description = description,
)

@Composable
private fun PlayerScreen(request: PlayRequest, onExit: () -> Unit, onNext: (EpisodeRef) -> Unit) {
    // Native only (Media3 renders inside this activity - no external app, no Intent). The old
    // 7movies WebView fallback is dead (boot http 403) and was removed; when no native candidate
    // exists or every native attempt fails, an honest error panel replaces the player.
    // Fire TV's screensaver kicks in on inactivity and covers the video; hold the screen on
    // for as long as the player is composed.
    val view = LocalView.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // A cache key is just the segment URL, so a different title must not reuse the previous title's
    // objects. Clearing here keeps the 128 MiB bound per-title rather than across a whole session.
    // Clear stale spans on a title change - but NOT when Detail just prefetched this exact
    // episode: the unconditional clear ran on player entry and wiped the master + segment 0
    // the prefetch had written (measured: masterCachedBytes=0, playlists=0 right after a
    // successful 6.26 MB prefetch). Keys are full URLs, so cross-title aliasing is not a
    // reason to clear here.
    LaunchedEffect(request.tmdbId, request.season, request.episode) {
        val mintEntry = VidfastMintCache.peek(request.tmdbId, request.type, request.season, request.episode)
        val prefetched = LadderPrefetch.get(
            request.tmdbId, request.type, request.season, request.episode,
            request.hlsUrl ?: "",
        ) ?: mintEntry?.let {
            LadderPrefetch.get(request.tmdbId, request.type, request.season, request.episode, it.url)
        }
        // A vidfast pre-mint's prefetch (or one still in flight) must not be wiped on PLAY.
        if (prefetched == null && mintEntry == null) SwapCache.clear()
    }

    // Continue Watching: the player owns the truth about position/duration. Write at most every
    // few seconds (not on every 500 ms poll) and once more on the way out.
    var latestPos by remember { mutableStateOf(request.startPositionMs) }
    var latestDur by remember { mutableStateOf(0L) }
    var lastSaveAt by remember { mutableStateOf(0L) }
    fun saveProgress() {
        if (latestDur <= 0L) return
        ContinueWatching.save(
            context = context,
            tmdbId = request.tmdbId,
            type = request.type,
            title = request.baseTitle,
            // Fall back to whatever the entry already has.
            //
            // WHY: a play started without artwork (a QA-hook launch, or a resume whose entry was
            // already art-less) passed null straight through, so every 5-second save OVERWROTE a
            // good poster with null. The entry could then never recover: it was null on load, null
            // on resume, null on the next save. Preserving the existing value stops that rot.
            poster = request.poster ?: ContinueWatching.find(
                context, request.type, request.tmdbId, request.season, request.episode,
            )?.poster,
            backdrop = request.backdrop ?: ContinueWatching.find(
                context, request.type, request.tmdbId, request.season, request.episode,
            )?.backdrop,
            season = request.season,
            episode = request.episode,
            positionMs = latestPos,
            durationMs = latestDur,
        )
    }
    DisposableEffect(Unit) { onDispose { saveProgress() } }

    // Play-time failover: try each cached backend natively, best first, before ever showing
    // the WebView player. A PlayAttempt carries the extra headers a device-minted source needs
    // (vidfast: its CDN wants the WebView's own Referer/Origin/UA), not just the referer.
    val attempts = remember(request.candidates, request.hlsUrl, request.hlsReferer, request.hlsMimeType) {
        if (request.candidates.isNotEmpty()) {
            request.candidates.map {
                PlayAttempt(it.backend, it.url, it.referer ?: "https://embed.vidrift.net/", it.mimeType, it.headers)
            }
        } else if (request.hlsUrl != null) {
            listOf(PlayAttempt(request.provider, request.hlsUrl, request.hlsReferer ?: "https://embed.vidrift.net/", request.hlsMimeType))
        } else {
            emptyList()
        }
    }
    var attempt by remember { mutableStateOf(0) }
    // Non-null = no native source could play this request (initial empty candidates or every
    // native rescue/attempt failed). Shown as an error panel; never routes to a WebView.
    var playbackError by remember { mutableStateOf<String?>(null) }
    // Device-minted fallback (see onError): 0 = not tried, 1 = tried.
    var deviceTry by remember { mutableStateOf(0) }
    // vidfast is tried at most once per playback, and only when 4K is actually wanted: its mint
    // costs ~11-13 s (measured), so Auto must never pay it.
    var vidfastTry by remember { mutableStateOf(0) }
    // One mint at a time. applyQuality's slow-origin check and the quality-drop watchdog can both
    // decide to rescue within a second of each other; without this they double-mint and double-swap.
    var vidfastSwitching by remember { mutableStateOf(false) }
    // Auto-quality cold-stall ladder already ran once: never loop vixsrc/vidfast forever.
    var coldTried by remember { mutableStateOf(false) }
    // The in-flight quality warm, owned HERE and shared with NativePlayer via a MutableState so the
    // 4K source switch can cancel a hung 1080p warm from this scope.
    val warmJob = remember { mutableStateOf<Job?>(null) }
    // Human-facing quality-switch state, shared by the source switch (here) and the warm loop
    // (inside NativePlayer). It is the only switch feedback the OSD renders.
    val switchUi = remember { mutableStateOf<SwitchUi?>(null) }
    // Position to resume at after a source switch, so asking for 4K from the Quality Menu does not
    // restart the title (the player is recreated with a new attempt key).
    var resumeAfterSwitchMs by remember { mutableStateOf(0L) }
    // Stall detector feeding the 4K trigger: last position and the moment it last advanced.
    // Keyed on attempt: a failover/rescue attempt starts at resumeAfterSwitchMs (or 0) with an
    // empty buffer; carrying the previous attempt's stall clock made the fresh attempt look
    // frozen immediately (>3 s old) and fired the watchdog again within one tick, spawning a
    // rapid vixsrc-direct push loop (measured 2026-12-15: attempts 1..23 in ~8 s after a dead
    // cinesrc 720 variant returned HTTP 530).
    var stallPos by remember(attempt) { mutableStateOf(-1L) }
    var stallSince by remember(attempt) { mutableStateOf(0L) }
    // One watchdog decision per attempt: the old separate ladders could each fire once and
    // fight over the same freeze clock. Reset with attemptKey so a new source gets a fresh run.
    var watchdogFired by remember(attempt) { mutableStateOf(false) }
    // A first frame proves the source is actually rendering; before that, a slow cold open is
    // expected, not a stall (see the startup grace in the watchdog).
    var sawFrame by remember(attempt) { mutableStateOf(false) }
    // Playback has actually advanced past its starting position AFTER the first frame: on a 4K
    // stream the first frame can render while the player is still filling its startup cushion, and
    // that final buffering gap (>3 s on a slow side-loaded subtitle, measured 2026-12-15 on AFTMM)
    // is startup, not a stall. A resume/deep-link starts at pos>0 before any frame, so pos>0 alone
    // is NOT proof of playback (it fired the 3 s watchdog during startup on S3E4 2026-12-16).
    var sawPlayback by remember(attempt) { mutableStateOf(false) }
    var lastProgressPos by remember(attempt) { mutableStateOf(-1L) }
    // Backends that stalled during this playback: never bounce a rescue back to one.
    var stalledBackends by remember { mutableStateOf(emptySet<String>()) }
    // Timing for the in-flight swap, or null. Emitted exactly once when the swap resolves.
    var swapTiming by remember { mutableStateOf<SwapTiming?>(null) }
    // The attempt index the in-flight swap will install. Only a first frame from THIS attempt
    // completes the timing; the outgoing player keeps ticking and would otherwise consume it.
    var swapTargetAttempt by remember { mutableStateOf(-1) }
    // Position Player B is pre-cued at (ahead of the live playhead, inside the prefetched window).
    var prefetchTargetMs by remember { mutableStateOf(0L) }
    // ---- zero-blackout handoff ----
    // A swap can be committed by a standby player (B) instead of the attempt increment. When it is,
    // this holds the candidate B is playing so the player composable adopts it rather than building
    // from the attempt list.
    var standbyCandidate by remember { mutableStateOf<EngineApi.Candidate?>(null) }
    // B's view is drawn over A but hidden until B renders; then A is released and B is shown.
    var standbyVisible by remember { mutableStateOf(false) }
    // A held last frame (PixelCopy fallback) shown over the black gap.
    var heldFrameBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    // Coordinator for the in-flight swap, built lazily by the swap entry point.
    var coordinator by remember { mutableStateOf<SwapCoordinator?>(null) }
    // A standby player handed to the next attempt instead of building one.
    var adoptedPlayer by remember { mutableStateOf<ExoPlayer?>(null) }
    // Mirror of the coordinator's current B, as state so Compose re-renders the overlay when set.
    var standbyPlayerState by remember { mutableStateOf<ExoPlayer?>(null) }
    // The visible primary surface, for PixelCopy. Assigning is not state (no recomposition needed).
    var primarySurface: android.view.SurfaceView? by remember { mutableStateOf(null) }
    // After a standby commit the overlay IS the picture: leave it up and let the primary stay
    // detached. It is only cleared when the next swap starts (or the coordinator is reset).
    LaunchedEffect(attempt) { /* recompose on attempt so the overlay update runs */ }
    // One place to mint, so the proactive path, the onError path and the Quality Menu all agree.
    // ALWAYS hops to Dispatchers.IO: resolveAttempt blocks its caller until the WebView finishes,
    // and it needs the MAIN thread to construct that WebView. Calling it from a main-dispatcher
    // coroutine deadlocks - measured 2026-12-05: the gate fired, the main thread sat in the latch,
    // no WebView was ever created and not one vidfast request appeared.
    val mintVidfast: suspend (Int, String, Int, Int) -> VidfastDirect.Attempt = { tmdb, t, se, ep ->
        // One owner for the parked WebView: consume a finished/in-flight pre-mint, otherwise
        // request the mint through the SAME single-flight cache (source=player). That supersedes
        // any stale warm, registers as a PRIORITY active job so Search/next warms skip instead of
        // colliding on the WebView, and keeps the minted URL for the session cache.
        val pre = VidfastMintCache.await(tmdb, t, se, ep, 30_000L)
        if (pre != null && qualityRung(pre.top) >= 1080) {
            android.util.Log.i("IvriirDiag", "premint consumed by swap top=${pre.top}p")
            VidfastDirect.Attempt(
                stream = VidfastDirect.Stream(pre.url, pre.referer, pre.headers, 0L),
                elapsedMs = 0L,
                stage = "premint",
                detail = "minted while on Detail",
            )
        } else {
            VidfastMintCache.start(context, tmdb, t, se, ep, target = 1080, source = "player")
            val e = VidfastMintCache.await(tmdb, t, se, ep, 50_000L)
            if (e != null) {
                android.util.Log.i("IvriirDiag", "premint consumed by swap top=${e.top}p")
                VidfastDirect.Attempt(
                    stream = VidfastDirect.Stream(e.url, e.referer, e.headers, 0L),
                    elapsedMs = 0L,
                    stage = "premint",
                    detail = "minted by player",
                )
            } else {
                VidfastDirect.Attempt(
                    stream = null,
                    elapsedMs = 0L,
                    stage = "failed",
                    detail = "vidfast mint failed or timed out",
                )
            }
        }
    }
    // 4K is "wanted" for Auto (null) and an explicit 2160 pin; an explicit lower pin stays capped.
    var wants4k by remember { mutableStateOf(QualityMenuPolicy.allowsBest4k(PlayerPrefs.quality(context))) }
    // A 4K source is only worth minting/switching on a device that can DECODE 2160. The emulator
    // advertises the source but its software decoder rejects it, and the OSD read
    // "FAILED 2160p (4K)" (measured 2026-12-11). Detail already gates on this; the player must
    // gate too because a Continue Watching request never visits Detail.
    val deviceSupports4k = remember {
        DeviceCapabilities.supportsUhd24("video/avc") || DeviceCapabilities.supportsUhd24("video/hevc")
    }
    // The source's real ceiling, reported once the renditions parse. 0 = not known yet. Both the
    // "start a 4K mint" decision and the "never downgrade a healthy native 4K" guard need it.
    var streamCeiling by remember { mutableStateOf(0) }
    // A direct-to-player route (Continue Watching) never visits Detail, so it must start the same
    // pre-mint here. It waits for streamCeiling (the first renditions parse) instead of the ladder,
    // because Continue Watching PlayRequests carry no variants: on a native cinesrc 4K title that
    // saves a pointless ~25 s vidfast WebView mint, and on a 1080p title the mint still lands long
    // before the resume needs it. The mint lives in a process-wide cache, so the SwapCoordinator
    // path picks it up without the user touching anything.
    LaunchedEffect(request.tmdbId, request.season, request.episode, streamCeiling) {
        val pref = PlayerPrefs.quality(context)
        val best4k = QualityMenuPolicy.allowsBest4k(pref)
        // Any existing entry already carries a minted verdict for this episode (top=1040 means
        // the master tops out at 1080): never re-mint beside it for 4K.
        val cachedAny = VidfastMintCache.peek(request.tmdbId, request.type, request.season, request.episode) != null
        if (request.allowProactive4k && deviceSupports4k && best4k && streamCeiling in 1 until 1440 &&
            !cachedAny
        ) {
            android.util.Log.i(
                "IvriirDiag",
                "premint start from player (no Detail): tmdb=${request.tmdbId} ceiling=${streamCeiling}p",
            )
            VidfastMintCache.start(
                context, request.tmdbId, request.type, request.season, request.episode,
                target = 2160, source = "player",
            )
        } else if (best4k && streamCeiling >= 2160) {
            // Positive evidence that a native-4K source skipped the ~25 s WebView mint.
            android.util.Log.i(
                "IvriirDiag",
                "premint skip from player: source already ${streamCeiling}p, no vidfast needed",
            )
        }
    }
    // Height the pending vidfast swap should pin. 0 = "let the player decide" (4K path).
    var vidfastPin by remember { mutableStateOf(0) }
    // Candidates minted DURING playback (vidfast rescue, vixsrc rescue, device sources). A growing
    // list, not a single slot: a slot made a second swap overwrite the first and hit null, and a blind
    // `attempt += 1` from [cinesrc, vixsrc] landed on vixsrc (index 1) rather than the appended
    // vidfast. Every swap now targets `allAttempts.lastIndex` (see pushCandidate).
    var extraCandidates by remember { mutableStateOf<List<EngineApi.Candidate>>(emptyList()) }
    val allAttempts = remember(attempts, extraCandidates) {
        attempts + extraCandidates.map {
            PlayAttempt(it.backend, it.url, it.referer ?: "https://vixsrc.to/", it.mimeType, it.headers)
        }
    }
    val currentAttempt = allAttempts.getOrNull(attempt)
    // Network reality check BEFORE the first frame: a 702-780 Mbps PHY link can still deliver only
    // ~3-4 Mbps (measured on the AFTMM LAN test). One tiny ranged probe of the opening stream seeds
    // ExoPlayer's bandwidth meter so the first chosen rendition is actually sustainable, instead of
    // forcing 4K and rebuffering forever.
    var linkProbeMbps by remember { mutableStateOf(0.0) }
    var linkProbeStage by remember { mutableStateOf(Str.checkingLink) }
    var linkProbeDone by remember { mutableStateOf(false) }
    // Which attempt/url the link probe + safe pre-cache completed for. Mid-play swaps (failover,
    // watchdog alternate, rescue fallback) open only after this matches the new attempt, so the
    // swapped source gets the same measured-link pre-cache before its first frame. Standby 4K
    // handoffs are already prefetched/decoded by SwapCoordinator and bypass this gate.
    var preparedAttempt by remember { mutableStateOf(-1) }
    var preparedUrl by remember { mutableStateOf("") }
    // Subtitles for the overlay MUST be local parsed cues (SubtitleStore). A remote side-loaded
    // subtitle configuration in the MediaItem is merged into the HLS MediaPeriod by Media3 1.5.1,
    // stalls video segment loading while it fetches, and feeds its slow transfer to the bandwidth
    // meter (measured movie 603: 4.18 s, meter 72 Mbps -> 187 kbps, rebuffer).
    var resolvedSubtitles by remember(request.subtitles) {
        mutableStateOf<List<SubtitleStore.LocalSubtitle>>(emptyList())
    }
    LaunchedEffect(attempt, currentAttempt?.url) {
        SubtitleStore.prefetchAsync(request.subtitles)
        val first = currentAttempt
        if (first == null) {
            preparedAttempt = attempt
            preparedUrl = ""
            linkProbeDone = true
            return@LaunchedEffect
        }
        // A standby handoff arrives decoded + prefetched by SwapCoordinator; never probe/pre-cache
        // again or the zero-blackout commit would wait behind the gate below.
        if (adoptedPlayer != null) {
            preparedAttempt = attempt
            preparedUrl = first.url
            linkProbeDone = true
            android.util.Log.i(
                "IvriirDiag",
                "linkprobe skip attempt=$attempt adopted=1 backend=${first.backend}",
            )
            return@LaunchedEffect
        }
        linkProbeDone = false
        preparedAttempt = -1
        preparedUrl = ""
        linkProbeStage = if (attempt == 0) Str.checkingLink else "PREPARING SOURCE\u2026"
        val ctxJob = currentCoroutineContext()[Job]
        val sample = withContext(Dispatchers.IO) {
            LinkProbe.probe(first.url, first.referer, first.headers)
        }
        if (!currentCoroutineContext().isActive) return@LaunchedEffect
        linkProbeMbps = sample?.mbps ?: 0.0
        android.util.Log.i(
            "IvriirDiag",
            "linkprobe done=${sample != null} mbps=${"%.2f".format(sample?.mbps ?: 0.0)} " +
                "host=${sample?.host ?: "-"} variant=${sample?.variantHeight ?: 0}p " +
                "bytes=${sample?.bytes ?: 0} ms=${sample?.ms ?: 0} " +
                "top=${sample?.topRung ?: 0}p rungs=${sample?.kbpsByRung?.keys?.sortedDescending() ?: emptyList<Int>()} " +
                "attempt=$attempt",
        )
        // Safe pre-cache: only the rung the link probe proved sustainable, through SWAP CACHE, so
        // load#1/segment0 is a local hit instead of a cold 14.5 MB 4K fetch. Never hardcode 4K:
        // a degraded link prefetches 480/720p; a healthy 45 Mbps link prefetches 2160p. Bounded to
        // 8 s and abortable mid-read so PLAY/swap can never hang on a cold CDN segment. Runs for
        // the opening attempt AND every failover/watchdog/fallback swapped attempt.
        if (sample != null && sample.mbps > 0.0 && sample.topRung > 0) {
            runCatching {
                val deviceCap = QualityMenuPolicy.deviceCapRung(
                    DeviceCapabilities.supportsUhd24("video/avc") ||
                        DeviceCapabilities.supportsUhd24("video/hevc"),
                )
                val pinHeight = if (request.qaPinHeight > 0) request.qaPinHeight else if (vidfastPin > 0) vidfastPin else 0
                val savedQuality = if (pinHeight > 0) pinHeight else PlayerPrefs.quality(context)
                val plan = QualityMenuPolicy.prefetchPlan(
                    measuredMbps = sample.mbps,
                    kbpsByRung = sample.kbpsByRung,
                    deviceCapRung = deviceCap,
                    savedPin = savedQuality,
                    contractRung = request.contractRung,
                    climbRung = request.climbRung,
                )
                val sustainable = plan?.sustainableRung ?: 0
                val maxRung = plan?.maxRung ?: 0
                val prefetchRung = plan?.prefetchRung
                val existing = LadderPrefetch.get(
                    request.tmdbId, request.type, request.season, request.episode, first.url,
                )
                if (prefetchRung != null && prefetchRung >= 480 && existing == null) {
                    linkProbeStage = "PREPARING " +
                        (if (prefetchRung >= 2160) "4K" else heightLabel(prefetchRung).uppercase()) + "\u2026"
                    val t0 = System.currentTimeMillis()
                    val deadline = android.os.SystemClock.elapsedRealtime() + 8_000L
                    val result = withContext(Dispatchers.IO) {
                        LadderPrefetch.prefetch(
                            context = context,
                            cacheKey = LadderPrefetch.key(
                                request.tmdbId, request.type, request.season, request.episode, first.url,
                            ),
                            masterUrl = first.url,
                            referer = first.referer ?: "",
                            extraHeaders = first.headers,
                            rung = prefetchRung,
                            shouldStop = {
                                PrefetchCancelPolicy.shouldStop(
                                    coroutineActive = ctxJob?.isActive == true,
                                    nowElapsedMs = android.os.SystemClock.elapsedRealtime(),
                                    deadlineElapsedMs = deadline,
                                )
                            },
                            segments = 1,
                        )
                    }
                    android.util.Log.i(
                        "IvriirDiag",
                        "linkprefetch rung=${prefetchRung}p ok=${result != null} " +
                            "ms=${System.currentTimeMillis() - t0} " +
                            "bytes=${result?.bytesRead ?: 0} cached=${result?.cachedBytes ?: 0} " +
                            "mbps=${"%.1f".format(sample.mbps)} sustainable=${sustainable}p max=$maxRung " +
                            "attempt=$attempt",
                    )
                } else {
                    android.util.Log.i(
                        "IvriirDiag",
                        "linkprefetch skip rung=${prefetchRung ?: 0}p " +
                            "existing=${existing?.rung ?: 0}p " +
                            "mbps=${"%.1f".format(sample.mbps)} sustainable=${sustainable}p max=$maxRung " +
                            "attempt=$attempt",
                    )
                }
            }.onFailure {
                android.util.Log.w("IvriirDiag", "linkprefetch failed: ${it.javaClass.simpleName}: ${it.message}")
            }
        }
        if (!currentCoroutineContext().isActive) return@LaunchedEffect
        val localSubs = withContext(Dispatchers.IO) {
            SubtitleStore.resolveLocal(context, request.subtitles)
        }
        resolvedSubtitles = localSubs
        android.util.Log.i(
            "IvriirDiag",
            "subtitles local=${localSubs.size}/${request.subtitles.size} " +
                "pending=${request.subtitles.size - localSubs.size}",
        )
        preparedAttempt = attempt
        preparedUrl = first.url
        linkProbeDone = true
    }
    val attemptPrepared = adoptedPlayer != null ||
        (linkProbeDone && preparedAttempt == attempt && preparedUrl == (currentAttempt?.url ?: ""))
    // Append [cand] and return its index in allAttempts. Dedupes identical backend+url so a
    // failing source cannot be appended over and over by watchdog/fallback retries.
    fun pushCandidate(cand: EngineApi.Candidate): Int {
        val existing = allAttempts.indexOfFirst { it.backend == cand.backend && it.url == cand.url }
        if (existing >= 0) return existing
        extraCandidates = extraCandidates + cand
        return SwapPolicy.targetedIndex(attempts.size, extraCandidates.size)
    }
    var status by remember {
        mutableStateOf(if (attempts.isEmpty()) Str.noPlayableSource() else Str.buffering)
    }

    /**
     * Mint VidfastDirect and swap to it, pinned to [height].
     *
     * Used both by the 4K path (height 2160) and by the cold-origin 1080p rescue: when cinesrc
     * cannot sustain the requested rendition, vidfast is a different CDN that can. The CURRENT
     * playback is left running while the mint happens, so the viewer never sees a spinner - the
     * swap only happens once a playable URL exists.
     */
    /**
     * Single-player fallback: hold A's current frame, swap on the attempt, drop the frame once the
     * new stream renders. Never a black gap, and never leaves the old picture on screen over new
     * audio.
     */
    fun runFallback(reason: String, cand: EngineApi.Candidate, handoffPos: Long) {
        android.util.Log.w(SwapTiming.TAG, "swap-fallback reason=$reason")
        if (allAttempts.any { it.backend == cand.backend && it.url == cand.url }) {
            android.util.Log.i("IvriirDiag", "swap-fallback skipped: source already tried backend=${cand.backend}")
            status = "source failed - staying on this source"
            return
        }
        // A standby player that failed must not keep its overlay or decoder.
        coordinator?.release()
        standbyPlayerState = null
        adoptedPlayer = null    // the plain path builds its own player
        val target = pushCandidate(cand)
        resumeAfterSwitchMs = handoffPos
        // Hold the current frame BEFORE incrementing the attempt: the surface goes black the moment
        // the new player is keyed in, so a copy issued after that has nothing to grab.
        val sv = primarySurface
        val handoff = {
            val t = swapTiming
            if (t != null) t.applied()
            // Jump straight to the appended candidate, not attempt+1 (which can be an older source).
            swapTargetAttempt = target
            attempt = target
            status = Str.sourceFoundPlaying
        }
        if (sv != null && android.os.Build.VERSION.SDK_INT >= 24 && sv.width > 0) {
            val bmp = android.graphics.Bitmap.createBitmap(
                sv.width, sv.height, android.graphics.Bitmap.Config.ARGB_8888,
            )
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            // ERROR_SOURCE_NO_DATA (3) happens when the copy races a producer reconnect, so retry a
            // few frames before giving up on the hold. The swap waits for the outcome.
            var tries = 0
            val attemptCopy = object : Runnable {
                override fun run() {
                    android.view.PixelCopy.request(
                        sv, bmp,
                        { result ->
                            if (result == android.view.PixelCopy.SUCCESS) {
                                heldFrameBitmap = bmp
                                android.util.Log.i(SwapTiming.TAG, "pixelcopy held ${bmp.width}x${bmp.height}")
                                handoff()
                            } else if (++tries < 4) {
                                handler.postDelayed(this, 60)
                            } else {
                                android.util.Log.w(SwapTiming.TAG, "pixelcopy result=$result")
                                handoff()
                            }
                        },
                        handler,
                    )
                }
            }
            handler.post(attemptCopy)
        } else {
            handoff()
        }
    }

    // Bounded retry state: once a vidfast switch target fails (probe tops out, standby rejects,
    // or mint fails) the watchdog must not keep re-minting/falling back to the same thing forever.
    var failedVidfastHeights by remember { mutableStateOf(setOf<Int>()) }

    fun startVidfastSwitch(requestedHeight: Int, trigger: String = "rescue") {
        if (vidfastSwitching) {
            android.util.Log.i(
                "IvriirDiag",
                "switch busy: ignoring trigger=$trigger asked=${requestedHeight}p (in-flight)",
            )
            return
        }
        if (trigger != "menu" && requestedHeight in failedVidfastHeights) {
            android.util.Log.i(
                "IvriirDiag",
                "switch skipped: target=${requestedHeight}p already failed (trigger=$trigger)",
            )
            return
        }
        // Clamp to what the mint proved: asking 2160 on a 1080-top title guarantees a blackout
        // and a "tops out" abort. The PlayRequest may predate the mint (PLAY pressed while it was
        // still spinning), so fall back to the process-wide cache entry when the request has no
        // value. This is also what stops the quality-drop watchdog from asking for 4K again after
        // Detail already learned the source tops out at 1080 (measured 2026-12-14).
        var height = requestedHeight
        val cacheTop = VidfastMintCache.peek(request.tmdbId, request.type, request.season, request.episode)
            ?.top ?: 0
        val knownTop = when {
            request.mintTopKnown > 0 -> request.mintTopKnown
            cacheTop > 0 -> qualityRung(cacheTop)
            else -> 0
        }
        if (knownTop in 480 until requestedHeight) {
            android.util.Log.i(
                "IvriirDiag",
                "switch clamp requested=${requestedHeight}p -> ${knownTop}p",
            )
            height = knownTop
        }
        // A vidfast source IS the vidfast source. Re-minting it for 4K when its own ceiling is
        // below 2160 can only fail and paints "FAILED 2160 (4K)" over a healthy 1080p stream
        // (measured 2026-12-14, The Simpsons S37E1: the stall watchdog asked 2160 on a vidfast
        // 1080p source). This is a choke point, so the watchdog, the quality menu and the rescue
        // path all inherit it.
        val currentUrl = allAttempts.getOrNull(attempt)?.url ?: ""
        val onVidfast = currentUrl.contains("goldenkite.top") || currentUrl.contains("rapidbrook.top")
        if (onVidfast && height >= 2160 &&
            (streamCeiling in 1 until 2160 || request.mintTopKnown in 1 until 2160)
        ) {
            android.util.Log.i(
                "IvriirDiag",
                "switch skipped: already vidfast at ${streamCeiling}p, asked=${height}p",
            )
            status = "1080p is this source's maximum"
            return
        }
        // The proactive upgrade must never override an explicit pin below 2160. Auto (null) and an
        // explicit 2160 both want the best available quality.
        if (trigger == "proactive" && height >= 2160 &&
            !QualityMenuPolicy.allowsBest4k(PlayerPrefs.quality(context))
        ) {
            android.util.Log.i("IvriirDiag", "proactive skipped: user pinned below 2160")
            return
        }
        // Defense in depth: a PROACTIVE upgrade to a rung the current source already holds only
        // costs the blackout and changes nothing. Do NOT apply this to an explicit rescue, watchdog
        // or menu source switch: switching CDN at the SAME rung (cold cinesrc 1080 -> vidfast 1080)
        // is the whole point. Measured 2026-12-16: a cold-cinesrc 1080p ask was skipped with
        // "source already 1080p", the origin then errored and the viewer fell to vixsrc 720p.
        if (trigger == "proactive" && (streamCeiling >= height || qualityRung(streamCeiling) >= height)) {
            android.util.Log.i(
                "IvriirDiag",
                "switch skipped: source already ${streamCeiling}p (target=${height}p)",
            )
            return
        }
        // Serialise: two callers (applyQuality's cold check and the quality-drop watchdog) can both
        // decide to rescue in the same second. One mint, one swap; the early guard above already
        // left an in-flight switch's UI untouched.
        vidfastSwitching = true
        // Provisional resume point; replaced by the pre-cue target once the window is known.
        resumeAfterSwitchMs = latestPos
        prefetchTargetMs = 0L
        // A previous swap's overlay player is now the adopted primary, so disown rather than release
        // it, then clear the overlay so this swap starts from a clean surface.
        if (standbyVisible) { standbyVisible = false; standbyPlayerState = null; coordinator?.disown(); coordinator = null }
        vidfastPin = height
        switchUi.value = SwitchUi(heightLabel(height), SwitchPhase.SWITCHING)
        status = if (height >= 2160) Str.resolving4k
                 else Str.resolvingSourceSwitch(heightLabel(height))
        val timing = SwapTiming(trigger)
        swapTiming = timing
        val triggerPos = latestPos
        scope.launch {
            try {
                val mintStart = android.os.SystemClock.elapsedRealtime()
                val got = mintVidfast(request.tmdbId, request.type, request.season, request.episode)
                timing.minted(android.os.SystemClock.elapsedRealtime() - mintStart)
                val s = got.stream
                if (s != null) {
                    switchUi.value = SwitchUi(heightLabel(height), SwitchPhase.PREPARING)
                    // Warm a few segments BEFORE tearing the old player down, otherwise the new one
                    // opens onto cold origin pulls and sits black (measured ~45 s of LOADING on a 4K
                    // swap). The current source is still playing while this runs.
                    status = "source found (${got.elapsedMs / 1000}s) - buffering..."
                    val pfStart = android.os.SystemClock.elapsedRealtime()
                    var prefetchFrom = 0
                    // What the mint actually delivered. A 'vidfast 4K' switch that opens at
                    // 720p is either a 720-top mirror or a pin that did not hold; this tells
                    // them apart without guessing.
                    // Probe the minted URL with its CAPTURED headers and classify the playlist.
                    // A header-less read returns nothing (measured: top=0p while the stream decoded
                    // 720p), and a media playlist has no RESOLUTION to read at all.
                    val probe = withContext(Dispatchers.IO) {
                        EngineApi.probeMaster(s.url, s.referer, s.headers)
                    }
                    android.util.Log.i(
                        "IvriirDiag",
                        "swap-mint asked=${height}p top=${probe.maxRung}p raw=${probe.maxWidth}x${probe.maxHeight} " +
                            "kind=${probe.kind} http=${probe.http}",
                    )
                    // Settle at the best RUNG the mint actually has instead of aborting: a 4K ask
                    // on a 1080-top title should still upgrade 720 -> 1080. A 1080 ask on a 720
                    // mirror has nothing to gain and falls through to the abort below. Compare
                    // normalized rungs (2076-height cinema 4K is 2160, 1996-wide 1080 is 1080).
                    val probeRung = probe.maxRung
                    val probeKnown = probe.kind == "master" || probe.kind == "media"
                    if (probeKnown && probeRung in 1080 until height) {
                        android.util.Log.i(
                            "IvriirDiag",
                            "swap-mint retarget asked=${height}p -> ${probeRung}p",
                        )
                        height = probeRung
                        vidfastPin = height
                        switchUi.value = SwitchUi(heightLabel(height), SwitchPhase.PREPARING)
                    }
                    // Fail BEFORE spinning up a standby decoder when the mint demonstrably cannot
                    // reach a useful rung. On a 1.75 GB box the decoder instances are precious.
                    // Covers single-rendition media too (probeMaster reads its SPS dimensions).
                    if (probeKnown && probeRung < height) {
                        switchUi.value = SwitchUi(
                            heightLabel(height),
                            SwitchPhase.FAILED,
                            message = if (probeRung > 0) "This source tops out at ${heightLabel(probeRung)} - staying on current"
                            else "This source quality could not be verified - staying on current",
                        )
                        status = if (probeRung > 0) "vidfast tops out at ${heightLabel(probeRung)} - staying on this source"
                        else "vidfast quality unknown - staying on this source"
                        android.util.Log.i(
                            "IvriirDiag",
                            "switch-failed reason=vidfast_max_${probeRung} asked=$height",
                        )
                        failedVidfastHeights = failedVidfastHeights + height
                        SwapTiming.emit(timing, "aborted")
                        swapTiming = null
                        return@launch
                    }
                    val variantUrl = EngineApi.renditionUrl(s.url, s.referer, height) ?: s.url
                    val pf = withContext(Dispatchers.IO) {
                        // fetchPlaylist resolves a master if it is handed one, so this is safe even
                        // when renditionUrl returns null.
                        val playlist = SegmentWarmer.fetchPlaylist(variantUrl, s.referer, height)
                        if (playlist == null) {
                            SegmentWarmer.PrefetchResult(0, 0, 0, 0)
                        } else {
                            // ALIGNED window around the live playhead (the old code always used 0).
                            val w = SwapPolicy.prefetchWindow(playlist, latestPos)
                            val cacheFactory = SwapCache.dataSourceFactory(
                                OkHttpDataSource.Factory(HttpEngine.client)
                                    .setDefaultRequestProperties(mapOf("Referer" to (s.referer ?: ""))),
                            )
                            // Fetch in the background and hand off as soon as B can start:
                            // waiting for the whole window meant the user sat through every
                            // segment before anything happened. The rest keeps filling behind it
                            // through the same cache.
                            val firstReady = kotlinx.coroutines.CompletableDeferred<Unit>()
                            prefetchFrom = w.first
                            val job = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                                SegmentWarmer.prefetch(
                                    variantUrl, s.referer,
                                    fromSegment = w.first,
                                    count = w.last - w.first + 1,
                                    cacheFactory = cacheFactory,
                                    firstReady = firstReady,
                                )
                            }
                            kotlinx.coroutines.withTimeoutOrNull(8_000) { firstReady.await() }
                        }
                    }
                    timing.prefetched(android.os.SystemClock.elapsedRealtime() - pfStart, 0)
                    val playheadSeg = prefetchFrom
                    android.util.Log.i(
                        SwapTiming.TAG,
                        "swap-prefetch from=$playheadSeg (handed off at first segment) " +
                            "targetMs=$prefetchTargetMs",
                    )
                    val cand = EngineApi.Candidate(
                        "vidfast-direct", s.url, s.referer,
                        "application/x-mpegURL", s.headers,
                    )
                    // Sample the resume point AT handoff, not at trigger: an ~8 s prefetch elapses in
                    // between and the old player keeps advancing, so a trigger-time value rewinds by
                    // the whole prefetch (measured pos_drift -8043 at baseline).
                    val handoffPos = latestPos
                    resumeAfterSwitchMs = handoffPos
                    timing.handoff(handoffPos)

                    // Try the zero-blackout standby first. It runs two decoders briefly, so it is
                    // gated on the probe; at 4K this box is marginal and may refuse.
                    // Size the gate from the SWITCH TARGET, not the saved preference: with a 4K
                    // preference and a 1080 mint, asking for two 3840x2160 decoders wrongly
                    // disabled standby and forced the 6 s full-restart fallback (measured
                    // 2026-12-14: 1080 mint on "Only Murders", blackout 6168 ms).
                    val h = if (height >= 2160) 2160 else 1080
                    val w = if (h >= 2160) 3840 else 1920
                    val instances = DeviceCapabilities.maxVideoInstances("video/avc", w, h)
                    // Two decoder instances at the TARGET size is the only requirement. The emulator
                    // has no 4K support but does run two 1080p instances, so requiring 4K-support
                    // would wrongly disable standby there.
                    val canStandby = instances >= 2 && !qaForceFallback
                    android.util.Log.i(
                        SwapTiming.TAG,
                        "swap-handoff ${w}x$h instances=$instances allowStandby=$canStandby",
                    )
                    // Pre-cue a little AHEAD of the live position, computed AT handoff (not at
                    // prefetch time, where an ~10 s prefetch leaves it stale and B would resume
                    // 10 s behind). 3.5 s is inside the warm window's forward margin.
                    val proposedTarget = handoffPos + SwapPolicy.PRECUE_AHEAD_MS

                    val coord = SwapCoordinator(
                        context = context,
                        allowStandby = canStandby,
                        dsFactoryFor = { c ->
                            OkHttpDataSource.Factory(HttpEngine.client)
                                .setDefaultRequestProperties(
                                    mapOf("Referer" to (c.referer ?: "")).plus(c.headers)
                                        .filterKeys { !it.equals("Host", true) && !it.equals("Content-Length", true) },
                                )
                        },
                        // Keep the side-loaded subtitle configurations on the standby source too:
                        // an automatic source switch (e.g. vixsrc 720 → vidfast 1080) used to build
                        // the new MediaItem with emptyList(), so currentTracks lost every text track
                        // and the SUBTITLES pill silently dropped to OFF (measured 2026-12-15:
                        // subsmenu n=0 tracks=[] on vidfast-direct after the switch).
                        mediaItemFor = { c -> buildMediaItem(c.url, c.mimeType) },
                        onCommitted = { b ->
                            // B has a frame: show it, start it, and release A. B is a bare player
                            // (no PlayerScreen), so the pin and audio are applied here.
                            b.volume = 1f
                            b.playWhenReady = true
                            if (height > 0) {
                                // A max-only pin lets ABR start at 480 and never climb (measured:
                                // a 1080p source switch stayed at 852x480 with max=1080). The floor
                                // is what forces the requested rendition; 4K keeps (0,0) so the
                                // 1080 segments it serves while climbing stay eligible.
                                val (floorW, floorH) = PlaybackPolicy.pinFloor(height)
                                b.trackSelectionParameters = b.trackSelectionParameters.buildUpon()
                                    .setMaxVideoSize(height * 8 / 3, height)
                                    .setMinVideoSize(floorW, floorH)
                                    .setMaxVideoBitrate(Int.MAX_VALUE)
                                    .build()
                            }
                            // The adopted player becomes the primary one, so the commit just needs to
                            // increment the key: that rebinds the primary SurfaceView to B and
                            // disposes A. No overlay is needed after the flip.
                            // Reveal the overlay FIRST: at this instant B's frame is already decoded
                            // and B is the visible source, so blackout starts from here (~0). Only
                            // then bump the key that rebuilds the player slot around B.
                            standbyVisible = true
                            adoptedPlayer = b
                            // Append once and jump to that exact index. A blind attempt+1 from
                            // [cinesrc, vixsrc] landed on vixsrc, and the pin then never bound.
                            val target = pushCandidate(cand)
                            standbyCandidate = cand
                            // Keep the pin for the adopted attempt so its NativePlayer does not clamp
                            // back to the source default (measured: it sat at 720p).
                            vidfastPin = height
                            swapTargetAttempt = target
                            // Re-arm the stall detector AND retire the cold ladder: B is a fresh
                            // player at a frozen position, and without this the ladder fires on B's
                            // own startup buffering and swaps away from the source that just
                            // committed (measured on the TV: commit ran, then a vixsrc swap).
                            stallPos = -1
                            stallSince = 0
                            coldTried = true
                            timing.applied()
                            attempt = target
                            switchUi.value = SwitchUi(heightLabel(height), SwitchPhase.READY, 1f)
                            status = Str.sourceFoundSec((got.elapsedMs / 1000).toInt())
                            // The adopted standby player already rendered its first frame before
                            // the new NativePlayer exists; without a re-seek the fresh diagnostics
                            // listener will not see another onRenderedFirstFrame, so settle the
                            // swap timing here instead of leaving the trigger line unemitted.
                            swapTiming?.let { t ->
                                t.firstFrame(b.currentPosition)
                                SwapTiming.emit(t, "committed")
                                swapTiming = null
                            }
                        },
                        onFallback = { reason -> runFallback(reason, cand, handoffPos) },
                        onRejected = { resolved ->
                            // B rendered, but below what was asked for: keep the current source
                            // playing and report a clean failure. Never leaves the user on the
                            // lower rung with the good player released.
                            standbyPlayerState = null
                            switchUi.value = SwitchUi(
                                heightLabel(height),
                                SwitchPhase.FAILED,
                                message = "This source only reached ${heightLabel(resolved)} - staying on current",
                            )
                            status = "source only reached ${heightLabel(resolved)} - staying on this source"
                            android.util.Log.i(
                                "IvriirDiag",
                                "switch-failed reason=standby_rung_${resolved} asked=$height",
                            )
                            failedVidfastHeights = failedVidfastHeights + height
                            SwapTiming.emit(timing, "aborted")
                            swapTiming = null
                        },
                    )
                    coordinator = coord
                    val ok = coord.startStandby(cand, proposedTarget, height)
                    standbyPlayerState = coord.standbyPlayer
                    if (!ok) {
                        runFallback("unavailable", cand, handoffPos)
                    } else {
                        // If B never renders, fall back rather than leave the picture on A forever
                        // while the user waits for a swap that will not come.
                        scope.launch {
                            // 90 s. A pinned 1080p standby must fetch 1080p segments, which on this
                            // link is slower than its 480p default; 60 s was beaten by the pinned
                            // first frame. The fallback holds the frame, so a long wait is cheap.
                            kotlinx.coroutines.delay(90_000)
                            if (swapTiming != null && standbyPlayerState != null) {
                                runFallback("timeout", cand, latestPos)
                            }
                        }
                    }
                } else {
                    // Nothing else to try: say so instead of leaving the viewer on a frozen picture.
                    // The host/exception detail goes to the developer log, never the OSD.
                    switchUi.value = SwitchUi(
                        heightLabel(height),
                        SwitchPhase.FAILED,
                        message = "Couldn't switch to ${heightLabel(height)} - staying on this source",
                    )
                    android.util.Log.i(
                        "IvriirDiag",
                        "switch-failed target=$height detail=${got.detail.take(160)}",
                    )
                    failedVidfastHeights = failedVidfastHeights + height
                    status = "no alternative source (${got.detail.take(40)})"
                    SwapTiming.emit(timing, "aborted")
                    swapTiming = null
                }
            } finally {
                vidfastSwitching = false
            }
        }
    }

    // QA hook: drive a menu swap without the D-pad, so both swap paths are measurable.
    LaunchedEffect(Unit) {
        if (request.qaSwapAfterMs > 0) {
            kotlinx.coroutines.delay(request.qaSwapAfterMs.toLong())
            android.util.Log.i("IvriirDiag", "qa: auto swap after ${request.qaSwapAfterMs} ms")
            startVidfastSwitch(PlayerPrefs.quality(context) ?: 1080, "qa-auto")
        }
    }

    // Up next. When an episode finishes we show a countdown and roll on to the next one, which is
    // what makes a series watchable without touching the remote. BACK cancels the countdown; OK
    // starts it immediately; a movie (or a finale) simply returns home.
    // Intro/recap/outro timestamps (IntroDB via the engine). Only for series; missing data means
    // no Skip Intro and no credits-time card, never an invented window.
    var introSeg by remember(request.tmdbId, request.season, request.episode) {
        mutableStateOf<EngineApi.Segment?>(null)
    }
    // "Previously on" recap from the same IntroDB payload; reuses the Skip Intro popup/OK path.
    var recapSeg by remember(request.tmdbId, request.season, request.episode) {
        mutableStateOf<EngineApi.Segment?>(null)
    }
    var outroSeg by remember(request.tmdbId, request.season, request.episode) {
        mutableStateOf<EngineApi.Segment?>(null)
    }
    LaunchedEffect(request.tmdbId, request.type, request.season, request.episode) {
        if (request.type == "tv") {
            val data = withContext(Dispatchers.IO) {
                EngineApi.intro(request.tmdbId, request.type, request.season, request.episode)
            }
            introSeg = data?.intro
            recapSeg = data?.recap
            outroSeg = data?.outro
            android.util.Log.i(
                "IvriirDiag",
                "intro tmdb=${request.tmdbId} s${request.season}e${request.episode} " +
                    "intro=${data?.intro?.startMs ?: -1}-${data?.intro?.endMs ?: -1} " +
                    "recap=${data?.recap?.startMs ?: -1}-${data?.recap?.endMs ?: -1} " +
                    "outro=${data?.outro?.startMs ?: -1}-${data?.outro?.endMs ?: -1} " +
                    "src=${if (data == null) "none" else "engine"}",
            )
        }
    }
    val next = request.next
    var ended by remember { mutableStateOf(false) }
    var creditsReached by remember(request.tmdbId, request.season, request.episode) {
        mutableStateOf(false)
    }
    var countdown by remember { mutableStateOf(UP_NEXT_SECONDS) }

    LaunchedEffect(ended) {
        if (!ended) return@LaunchedEffect
        if (next == null) {
            // Nothing to follow on: leave the finished video instead of parking on its last frame.
            onExit()
            return@LaunchedEffect
        }
        countdown = UP_NEXT_SECONDS
        while (countdown > 0) {
            kotlinx.coroutines.delay(1000)
            countdown -= 1
        }
        onNext(next)
    }
    // Cancel the countdown and stay on this (finished) episode.
    BackHandler(enabled = (ended || creditsReached) && next != null) {
        ended = false
        creditsReached = false
        countdown = UP_NEXT_SECONDS
    }

    // Registered BEFORE the player body so the in-player menu's BackHandler (composed later)
    // wins: the first BACK closes a menu, the next one exits the player.
    BackHandler { onExit() }

    // G6 next-episode warm: once the credits card appears (measured outro segment) or the episode
    // reaches ENDED, warm the next episode's vidfast mint in the parked WebView and, once it lands,
    // safely pre-cache its chosen opening segment/rung (LinkProbe + prefetchPlan + bounded 8 s
    // LadderPrefetch into SwapCache). Bounded and cancelled if the user backs out, leaves, or
    // presses Next (shouldStop reads this LaunchedEffect's job state per chunk). Only one segment
    // for the one next episode: no show-wide multi-MB churn, no hardcoded 4K.
    LaunchedEffect(creditsReached, ended, next?.season, next?.episode) {
        if ((!creditsReached && !ended) || request.type != "tv" || request.tmdbId <= 0) return@LaunchedEffect
        val n = next ?: return@LaunchedEffect
        val prefs = PlayerPrefs.quality(context)
        if (prefs == 720) return@LaunchedEffect
        val target = if (deviceSupports4k && QualityMenuPolicy.allowsBest4k(prefs)) 2160 else 1080
        val ctxJob = currentCoroutineContext()[Job]
        // Wait for any in-flight mint (e.g. this episode's own Detail mint on a deep link) to
        // finish: a warm must never supersede a real mint the player swap may be awaiting.
        var waited = 0
        while (VidfastMintCache.anyActive() && waited < 20_000) {
            kotlinx.coroutines.delay(500)
            waited += 500
            if (!currentCoroutineContext().isActive) return@LaunchedEffect
        }
        val already = VidfastMintCache.peek(request.tmdbId, request.type, n.season, n.episode)
        if (already == null) {
            if (VidfastMintCache.isActive(request.tmdbId, request.type, n.season, n.episode)) {
                return@LaunchedEffect
            }
            val activity = context.findActivity() ?: return@LaunchedEffect
            android.util.Log.i(
                "IvriirDiag",
                "warm-next tmdb=${request.tmdbId} ep=${n.season}/${n.episode} target=${target}p",
            )
            WebViewPrewarm.warm(activity)
            VidfastMintCache.warm(activity, request.tmdbId, request.type, n.season, n.episode, target, source = "next")
        }
        val entry = VidfastMintCache.await(
            request.tmdbId, request.type, n.season, n.episode, 25_000L,
        ) ?: return@LaunchedEffect
        if (!currentCoroutineContext().isActive) return@LaunchedEffect
        val sample = withContext(Dispatchers.IO) {
            LinkProbe.probe(entry.url, entry.referer, entry.headers)
        }
        if (!currentCoroutineContext().isActive) return@LaunchedEffect
        if (sample == null || sample.mbps <= 0.0 || sample.topRung <= 0) {
            android.util.Log.i(
                "IvriirDiag",
                "warm-next-prefetch ep=${n.season}/${n.episode} skip reason=probe",
            )
            return@LaunchedEffect
        }
        val deviceCap = QualityMenuPolicy.deviceCapRung(deviceSupports4k)
        val plan = QualityMenuPolicy.prefetchPlan(
            measuredMbps = sample.mbps,
            kbpsByRung = sample.kbpsByRung,
            deviceCapRung = deviceCap,
            savedPin = prefs,
            contractRung = 0,
            climbRung = target,
        )
        val rung = plan?.prefetchRung
        val existing = LadderPrefetch.get(
            request.tmdbId, request.type, n.season, n.episode, entry.url,
        )
        if (rung == null || rung < 480) {
            android.util.Log.i(
                "IvriirDiag",
                "warm-next-prefetch ep=${n.season}/${n.episode} skip rung=0 mbps=${"%.1f".format(sample.mbps)}",
            )
            return@LaunchedEffect
        }
        if (existing != null) {
            android.util.Log.i(
                "IvriirDiag",
                "warm-next-prefetch ep=${n.season}/${n.episode} skip existing=${existing.rung}p",
            )
            return@LaunchedEffect
        }
        val t0 = System.currentTimeMillis()
        val deadline = android.os.SystemClock.elapsedRealtime() + 8_000L
        val result = withContext(Dispatchers.IO) {
            LadderPrefetch.prefetch(
                context = context,
                cacheKey = LadderPrefetch.key(
                    request.tmdbId, request.type, n.season, n.episode, entry.url,
                ),
                masterUrl = entry.url,
                referer = entry.referer,
                extraHeaders = entry.headers,
                rung = rung,
                shouldStop = {
                    PrefetchCancelPolicy.shouldStop(
                        coroutineActive = ctxJob?.isActive == true,
                        nowElapsedMs = android.os.SystemClock.elapsedRealtime(),
                        deadlineElapsedMs = deadline,
                    )
                },
                segments = 1,
            )
        }
        android.util.Log.i(
            "IvriirDiag",
            "warm-next-prefetch ep=${n.season}/${n.episode} rung=${rung}p ok=${result != null} " +
                "ms=${System.currentTimeMillis() - t0} bytes=${result?.bytesRead ?: 0} " +
                "cached=${result?.cachedBytes ?: 0} mbps=${"%.1f".format(sample.mbps)} " +
                "sustainable=${plan?.sustainableRung ?: 0}p max=${plan?.maxRung ?: 0}",
        )
    }

    Column(Modifier.fillMaxSize().background(SG.bg)) {
        // Native playback is full-bleed and the OSD owns all chrome. With no native candidate or
        // after every native attempt failed, the error panel below owns the screen.
        // The player fills the rest of the screen; the up-next card sits on top of it.
        Box(Modifier.weight(1f).fillMaxWidth()) {
        if (!attemptPrepared) {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                SgLabel(linkProbeStage, color = SG.muted, size = ST.meta)
            }
        } else if (playbackError == null && currentAttempt != null) {
            val current = currentAttempt
            NativePlayer(
                initialLinkMbps = linkProbeMbps,
                hlsUrl = current.url,
                referer = current.referer,
                mimeType = current.mimeType,
                title = request.baseTitle,
                subtitle = if (request.type == "tv") "S${request.season} E${request.episode}" else "FILM",
                extraHeaders = current.headers,
                contractRung = request.contractRung,
                proactive4k = request.proactive4k,
                contractKbps = request.contractKbps,
                ladderVariants = request.ladderVariants,
                qaQualityAfterMs = request.qaQualityAfterMs,
                climbRung = request.climbRung,
                otherMaxRung = request.otherMaxRung,
                vidfastPin = vidfastPin,
                vidfastTopRung = maxOf(
                    request.mintTopKnown,
                    VidfastMintCache.peek(
                        request.tmdbId, request.type, request.season, request.episode,
                    )?.top ?: 0,
                ),
                adoptedPlayer = adoptedPlayer,
                standbyPlayer = standbyPlayerState,
                standbyVisible = standbyVisible,
                heldFrame = heldFrameBitmap,
                onSurface = { primarySurface = it },
                onStreamMax = { max ->
            if (max > 0) streamCeiling = max
                    // One plan, decided on Detail: switch to the mint target (1080 or 2160) when
                    // this source tops out below it. `allowProactive4k` remains only for the
                    // Continue Watching route, which never visits Detail.
                    val detailTarget = request.proactiveTarget
                    val fallback4k = if (request.allowProactive4k && deviceSupports4k &&
                        QualityMenuPolicy.allowsBest4k(PlayerPrefs.quality(context))
                    ) 2160 else 0
                    val target = when {
                        detailTarget >= 1080 && qualityRung(max) in 1 until detailTarget -> detailTarget
                        fallback4k == 2160 && qualityRung(max) in 1..1439 -> 2160
                        else -> 0
                    }
                    if (target >= 1080) {
                        if (target >= 2160) wants4k = true
                        if (vidfastTry == 0) {
                            vidfastTry = 1
                            // Shared path: it owns the status, timing, prefetch and swap.
                            startVidfastSwitch(target, "proactive")
                        }
                    }
                },
                alreadyVidfast = allAttempts.getOrNull(attempt)?.let { it.url.contains("goldenkite.top") || it.url.contains("rapidbrook.top") } ?: false,
                // Quality is never pinned to 2160 just because the source is vidfast: a vidfast
                // source's 4K ladder is real, but the link still has to carry 15.9 Mbps. The
                // bandwidth probe + ABR choose the opening rung; explicit QA / swap pins only.
                pinHeight = if (request.qaPinHeight > 0) request.qaPinHeight
                            else if (vidfastPin > 0) vidfastPin
                            else 0,
                warmJob = warmJob,
                switchUi = switchUi,
                diagBackend = current.backend,
                diagHost = (runCatching { android.net.Uri.parse(current.url).host }.getOrNull() ?: "-"),
                onFirstFrame = { pos ->
                    // Re-arm the watchdog clock at the first frame. Without this, the startup
                    // freeze (pos stayed 0 for ~13 s) carried into playback and the 3 s rule
                    // fired 0.16 s after the first frame, with 15.8 s buffered (measured
                    // AFTMM 01:37:36) - swapping away from a source that had just started.
                    sawFrame = true
                    stallPos = -1L
                    stallSince = 0L
                    // Completes the in-flight swap timing, but only when this player IS the swap
                    // target: the outgoing player keeps rendering and fires its own first frame.
                    if (swapTiming != null && attempt == swapTargetAttempt) {
                        swapTiming?.let { t ->
                            t.firstFrame(pos)
                            SwapTiming.emit(t, "committed")
                            swapTiming = null
                        }
                        // PixelCopy path: the new stream is up, so the held frame can go. Not
                        // recycled - Compose may read it once more this frame.
                        if (heldFrameBitmap != null) heldFrameBitmap = null
                    }
                },
                onRescueAt = { height ->
                    // Cold cinesrc cannot sustain `height`: mint vidfast (different CDN) pinned to
                    // it and swap. The current picture keeps playing until the swap lands.
                    if (vidfastTry != 2) {
                        vidfastTry = 2
                        startVidfastSwitch(height, "rescue")
                    }
                },
                onRequestVidfast = { want ->
                    // Quality Menu asked to switch source for an explicit height (1080 or 2160).
                    // An EXPLICIT user request must always act - it used to be gated on
                    // `vidfastTry == 0`, which meant a prior automatic attempt (or an earlier failed
                    // one) silently swallowed the tap. Measured in the sweep as "2160p does
                    // nothing": the row highlighted, the request was dropped.
                    vidfastTry = 2 // 2 = requested by the user; do not auto-retry afterwards
                    // Kill any in-flight warm first. A hung warm holds the OSD status for up to
                    // 90 s, so without this the switch appears frozen.
                    warmJob.value?.cancel()
                    warmJob.value = null
                    // Persist the choice like every other quality pick, so the next title honours it.
                    PlayerPrefs.setQuality(context, want)
                    // One mint path (prefetch + serialised) for all switch entry points.
                    startVidfastSwitch(want, "menu")
                },
                localSubtitles = resolvedSubtitles,
                // A source switch (Quality Menu -> 4K) resumes where the user was; 0 = start.
                startPositionMs = if (resumeAfterSwitchMs > 0) resumeAfterSwitchMs else request.startPositionMs,
                onReady = { status = "playing" },
                onProgress = { pos, dur, bufAhead, loadAgeMs, wanted ->
                    latestPos = pos
                    latestDur = dur
                    val now = System.currentTimeMillis()
                    if (now - lastSaveAt >= 5_000) {
                        lastSaveAt = now
                        saveProgress()
                    }
                    // ONE contract-aware watchdog (replaces the old 12 s stall4k path + the 10 s
                    // cold ladder). A transient 824 ms hiccup used to buy a 17 s WebView mint and a
                    // 1 360 ms blackout; the threshold is now a 3 s position freeze, and the target is
                    // always what the user/contract actually wants. Measured rule: a healthy segment
                    // fetch is well under 3 s even on a cold origin; a real freeze is not.
                    if (!watchdogFired) {
                        if (sawFrame && lastProgressPos >= 0 && pos > lastProgressPos) sawPlayback = true
                        if (pos > lastProgressPos) lastProgressPos = pos
                        val advanced = pos > stallPos
                        if (advanced) {
                            stallPos = pos
                            stallSince = now
                        }
                        val frozen = !advanced && PlaybackPolicy.stalled(
                            pos, stallPos, stallSince, now,
                            // Startup grace: before the first frame a cold origin legitimately
                            // takes 10-12 s, and a 3 s clock from player creation fired a 14 s
                            // vidfast mint 2 s BEFORE cinesrc's first load (measured AFTMM
                            // 00:58:15 mint vs 00:58:17 loadStart). Only a freeze AFTER playback
                            // started is a stall. The first frame alone is not enough: a 4K player
                            // fills its 10 s startup cushion after the frame renders.
                            // Measured: cold cinesrc startup 13 s on AFTMM -> 20 s grace.
                            if (sawPlayback) 3_000L else 20_000L,
                        )
                        // Predictive slow-segment failover: a segment fetch in flight for 8+ s while
                        // the buffer ahead is already <= 12 s is about to rebuffer. Measured on movie
                        // 603: cinesrc CDN segment playlist_002.jpeg stalled indefinitely (also 15 s
                        // timeout from PC at 1.8/4.4 MB); the old watchdog only fired 3 s AFTER the
                        // buffer ran dry, guaranteeing a visible rebuffer. Switch while pixels are
                        // still on screen instead. Paused playback and healthy deep buffers exempt.
                        val slowLoad = SlowLoadPolicy.shouldPreempt(
                            wanted = wanted,
                            sawPlayback = sawPlayback,
                            loadAgeMs = loadAgeMs,
                            bufferAheadMs = bufAhead,
                        )
                        if (frozen || slowLoad) {
                            watchdogFired = true
                            val asked = PlayerPrefs.quality(context)?.takeIf { it > 0 }
                                ?: request.contractRung
                            resumeAfterSwitchMs = pos
                            android.util.Log.i(
                                "IvriirDiag",
                                "watchdog trigger reason=${if (slowLoad) "slowload" else "frozen"} " +
                                    "loadAgeMs=$loadAgeMs frozen=${if (sawPlayback) 3 else 20}s asked=$asked attempt=$attempt " +
                                    "backend=${allAttempts.getOrNull(attempt)?.backend} buf=${bufAhead}ms",
                            )
                            // A >=1080 contract must never rescue to vixsrc (720 ceiling).
                            if (asked >= 1080) {
                                // Prefer a DIFFERENT native source before re-minting the one that
                                // just stalled. Measured 2026-12-09 18:52: vidfast 4K stalled on a
                                // 38.9 s segment (0.42 Mbps), the watchdog re-minted vidfast, the
                                // mint timed out after 30 s, and the viewer was left on 720p while
                                // cinesrc sat healthy in allAttempts. Re-minting a stalled origin is
                                // the one rescue least likely to work.
                                val stalledNow = allAttempts.getOrNull(attempt)?.backend
                                if (!stalledNow.isNullOrBlank()) {
                                    stalledBackends = stalledBackends + stalledNow
                                }
                                val alternate = PlaybackPolicy
                                    .watchdogAlternate(
                                        allAttempts.map { it.backend },
                                        attempt,
                                        stalledBackends,
                                    )
                                    ?.takeIf { allAttempts[it].url.isNotBlank() }
                                if (alternate != null) {
                                    android.util.Log.i(
                                        "IvriirDiag",
                                        "watchdog alternate attempt=$alternate " +
                                            "backend=${allAttempts[alternate].backend} from=${allAttempts.getOrNull(attempt)?.backend}",
                                    )
                                    status = Str.sourceStalledSwitching
                                    stallPos = -1
                                    stallSince = 0
                                    vidfastTry = 2
                                    attempt = alternate
                                } else {
                                    val currentBackend = allAttempts.getOrNull(attempt)?.backend
                                    val stuckOnVidfast = currentBackend == "vidfast-direct"
                                    if (asked in failedVidfastHeights || stuckOnVidfast || vidfastSwitching) {
                                        // Bounded retries: never loop re-minting the same failed
                                        // source/target forever. Stay on the healthy picture/rung.
                                        android.util.Log.i(
                                            "IvriirDiag",
                                            "watchdog bounded asked=$asked backend=$currentBackend " +
                                                "failed=$failedVidfastHeights switching=$vidfastSwitching",
                                        )
                                        status = "source stalled - staying on this source"
                                    } else {
                                        status = Str.sourceStalledResolving(heightLabel(asked))
                                        if (vidfastTry != 2) vidfastTry = 1
                                        startVidfastSwitch(asked, "watchdog")
                                    }
                                }
                            } else {
                                status = Str.sourceStalledVixsrc
                                // Never push a second vixsrc-direct after one was already added
                                // (initial list or earlier rescue): re-minting the same device
                                // source for a 720 ceiling cannot fix a frozen 720 stream and a
                                // stale stall clock made this fire every tick (attempts 1..23).
                                val vixsrcAlready = allAttempts.any { it.backend == "vixsrc-direct" }
                                if (vixsrcAlready) {
                                    android.util.Log.i(
                                        "IvriirDiag",
                                        "watchdog vixsrc already tried asked=$asked attempt=$attempt -> vidfast",
                                    )
                                    startVidfastSwitch(if (asked > 0) asked else 1080, "watchdog")
                                } else {
                                    scope.launch {
                                        val direct = withContext(Dispatchers.IO) {
                                            VixsrcDirect.resolve(
                                                request.tmdbId, request.type, request.season, request.episode,
                                                force = true,
                                            )
                                        }
                                        if (direct != null) {
                                            attempt = pushCandidate(
                                                EngineApi.Candidate(
                                                    "vixsrc-direct", direct.url, direct.referer,
                                                    "application/x-mpegURL",
                                                ),
                                            )
                                            status = Str.switchedToVixsrc
                                        } else {
                                            startVidfastSwitch(if (asked > 0) asked else 1080, "watchdog")
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                onError = { msg ->
                    // Move to the next backend natively; only give up when none are left.
                    if (attempt + 1 < allAttempts.size) {
                        attempt += 1
                        status = Str.sourceFailedNext
                    } else if (vidfastTry == 0 && wants4k) {
                        // 4K was asked for and every cached source failed. vidfast is the only 4K
                        // origin in this pipeline; minting it takes ~11-13 s on this box (measured),
                        // so the OSD says so rather than looking hung.
                        vidfastTry = 1
                        status = Str.resolving4k
                        scope.launch {
                            val got = withContext(Dispatchers.IO) {
                                VidfastDirect.resolveAttempt(
                                    context = context,
                                    tmdbId = request.tmdbId,
                                    type = request.type,
                                    season = request.season,
                                    episode = request.episode,
                                    timeoutMs = 20_000L, // generous: measured 11-13 s on this box
                                )
                            }
                            val s = got.stream
                            if (s != null) {
                                attempt = pushCandidate(EngineApi.Candidate(
                                    "vidfast-direct", s.url, s.referer,
                                    "application/x-mpegURL", s.headers,
                                ))
                                status = Str.source4kFound((got.elapsedMs / 1000).toInt())
                            } else {
                                status = Str.no4kAvailable(got.detail.take(60))
                                playbackError = status
                            }
                        }
                    } else if (deviceTry == 0) {
                        // Last native resort: mint a vixsrc stream from THIS device. Cached
                        // streams go stale (measured: a cached vidrift URL 403s now) and a
                        // WebView fallback shows the site's player at whatever quality it feels
                        // like - which is not our player at all.
                        deviceTry = 1
                        status = Str.cachedFailedResolving
                        scope.launch {
                            val direct = withContext(Dispatchers.IO) {
                                VixsrcDirect.resolve(
                                    request.tmdbId, request.type, request.season, request.episode,
                                    force = true,
                                )
                            }
                            if (direct != null) {
                                attempt = pushCandidate(EngineApi.Candidate(
                                    "vixsrc-direct", direct.url, direct.referer,
                                    "application/x-mpegURL",
                                ))
                                status = Str.deviceSourceRetry
                            } else if (vidfastTry == 0) {
                                // No vixsrc either: vidfast is the remaining native option, and it
                                // is the only one that can reach 2160p.
                                vidfastTry = 1
                                status = Str.resolving4k
                                val got = withContext(Dispatchers.IO) {
                                    VidfastDirect.resolveAttempt(
                                        context = context,
                                        tmdbId = request.tmdbId,
                                        type = request.type,
                                        season = request.season,
                                        episode = request.episode,
                                        timeoutMs = 20_000L,
                                    )
                                }
                                val s = got.stream
                                if (s != null) {
                                    attempt = pushCandidate(EngineApi.Candidate(
                                        "vidfast-direct", s.url, s.referer,
                                        "application/x-mpegURL", s.headers,
                                    ))
                                    status = Str.deviceSourceRetry
                                } else {
                                    status = Str.nativeFailed(msg)
                                    playbackError = status
                                }
                            } else {
                                status = Str.nativeFailed(msg)
                                playbackError = status
                            }
                        }
                    } else {
                        status = Str.nativeFailed(msg)
                        playbackError = status
                    }
                },
                onEnded = {
                    ended = true
                    status = "finished"
                },
                intro = introSeg,
                recap = recapSeg,
                outro = outroSeg,
                onCreditsStart = { creditsReached = true },
                playNext = if ((creditsReached || ended) && next != null) {
                    { onNext(next) }
                } else null,
                attemptKey = attempt,
            )
            if ((ended || creditsReached) && next != null) {
                // Countdown card over the video: it must be readable without the OSD. A polite live
                // region announces the card; OK on the video still triggers the same next action.
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color(0xF00B0B0F))
                        .padding(horizontal = 40.dp, vertical = 24.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                Str.upNextTitle(next.season, next.episode),
                                color = Color(0xFF7BD88F),
                                fontSize = 20.sp,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (ended) {
                                    Str.upNextPlaying(countdown)
                                } else {
                                    Str.upNextCredits
                                },
                                color = Color(0xFFB9B9CC),
                                fontSize = 15.sp,
                            )
                        }
                        OnVideoPill(Str.playNow, description = Str.playNowA11y) {
                            ended = false
                            onNext(next)
                        }
                    }
                }
            }
        } else {
            PlayerErrorPanel(
                title = request.baseTitle,
                subtitle = if (request.type == "tv") "S${request.season} E${request.episode}" else Str.film,
                detail = playbackError ?: Str.noPlayableSource(),
            )
        }
        }
    }
}

/**
 * Bitrate ceiling for the default ("Auto") quality. Measured on this Fire TV: the cinesrc CDN's
 * 1080p rendition is ~5.7 Mbps and the WiFi link cannot hold it, which produced constant ABR
 * flapping plus audio underruns. 4.5 Mbps keeps Auto on 720p for this catalogue while leaving
 * 480p/720p/1080p selectable in the quality menu.
 */
private const val AUTO_MAX_BITRATE = 4_500_000
/** Seconds the "up next" card waits before rolling on to the following episode. */
private const val UP_NEXT_SECONDS = 10

// ------------------------------------------------ Signal Guide (design language C)
// The locked Ivriir language (Ivriir/design/design-decision.md): instrument board, mono labels,
// one phosphor-green signal, hairline frames, 0 radius. Values are the DARK theme from
// utility/design-chooser/apps/ivriir/language/tokens.css - the 10-foot TV surface.
internal object SG {
    val bg = Color(0xFF080B0A)
    val panel = Color(0xFF0E1310)
    val ink = Color(0xFFD8E6DF)
    val muted = Color(0xFF6F857B)
    val line = Color(0xFF1D2A24)
    val signal = Color(0xFF3DDC84)
    val signalInk = Color(0xFF04150C)
    val amber = Color(0xFFE3A63C)
}

/**
 * Shared Signal Guide scale. **Home is the reference**: every page uses these values instead of
 * inventing its own type or control sizes. `display` is the biggest text on any page (hero,
 * page title, search field); `title` is the over-video title; the rest are the board's levels.
 */
internal object ST {
    const val display = 24
    const val title = 20
    const val body = 13
    const val value = 14
    const val section = 12
    const val label = 11
    const val meta = 10
    const val micro = 9
    val strip = 46.dp
    val control = 34.dp
    val controlSmall = 30.dp
    val row = 40.dp
    val artHero = 100.dp
    val artTile = 96.dp
    val artPoster = 120.dp
}

/** Mono label: every status, count and metadata line in this language is monospace. */
@Composable
private fun ReadinessPill(
    text: String,
    color: androidx.compose.ui.graphics.Color,
    busy: Boolean = false,
    /** True for the single source-status pill: changes are announced (resolving -> playable). */
    live: Boolean = false,
) {
    Box(
        Modifier
            .border(1.dp, color.copy(alpha = 0.45f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                SgSpinner(size = 11, color = color)
                Spacer(Modifier.width(6.dp))
            }
            SgLabel(
                text,
                color = color,
                size = ST.meta,
                modifier = if (live) Modifier.sgLiveRegion() else Modifier,
            )
        }
    }
}

/** One quality in the Detail readiness row: available, minting, or absent. */
@Composable
private fun QualityPill(label: String, available: Boolean, minting: Boolean) {
    val spinning = minting && !available
    ReadinessPill(
        text = when {
            available -> Str.qualityAvailable(label)
            spinning -> label
            else -> Str.qualityAbsent(label)
        },
        color = when {
            available -> SG.signal
            spinning -> SG.amber
            else -> SG.muted
        },
        busy = spinning,
    )
}

/**
 * First-principles spinner: a 280° arc turning once a second. The motion library's loader entries
 * are React packages (21st.dev loader-spinner), so none of them compile here; this is the only
 * animation on Detail and it stops as soon as the source state settles.
 */@Composable
private fun SgSpinner(size: Int = 14, color: androidx.compose.ui.graphics.Color = SG.signal) {
    val transition = rememberInfiniteTransition(label = "spinner")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1000, easing = LinearEasing)),
        label = "angle",
    )
    Canvas(Modifier.size(size.dp).graphicsLayer { rotationZ = angle }) {
        drawArc(
            color = color,
            startAngle = 0f,
            sweepAngle = 280f,
            useCenter = false,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

/** Mono label: every status, count and metadata line in this language is monospace. */
@Composable
internal fun SgLabel(
    text: String,
    color: Color = SG.muted,
    size: Int = 11,
    weight: FontWeight = FontWeight.Normal,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text,
        modifier = modifier,
        color = color,
        fontSize = size.sp,
        letterSpacing = 1.1.sp,
        fontWeight = weight,
        fontFamily = FontFamily.Monospace,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Hairline frame with the instrument-panel surface and no radius. */
@Composable
private fun SgFrame(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.border(1.dp, SG.line).background(SG.panel)) { content() }
}

/** The live status strip: mark, signal dot, count, and the two actions. */
@Composable
private fun SgStatusStrip(
    status: String,
    onUpdate: (() -> Unit)? = null,
    onSearch: () -> Unit,
    searchLabel: String = "SEARCH",
    /** RIGHT from SEARCH enters the navigation rail here. */
    railFocus: FocusRequester? = null,
) {
    Row(
        // heightIn, not height: at a large system font scale the chrome must grow instead of
        // clipping the labels (measured font_scale 2.0 baseline, G7).
        Modifier.fillMaxWidth().heightIn(min = ST.strip).background(SG.panel).border(1.dp, SG.line)
            .padding(horizontal = 18.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SgLabel(Str.appName, color = SG.ink, size = 13, weight = FontWeight.Bold)
        Spacer(Modifier.width(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(SG.signal, CircleShape))
            Spacer(Modifier.width(7.dp))
            SgLabel(Str.engineLive, color = SG.signal)
        }
        if (status.isNotEmpty()) {
            Spacer(Modifier.width(18.dp))
            // Search result counts / resolving / no-results are status changes worth announcing.
            SgLabel(status, modifier = Modifier.sgLiveRegion())
        }
        // ONE spacer owns all the free space. A weighted Box with fill=false used to reserve
        // half the width and leave it empty, so the actions stopped around 60% of the bar and
        // the user saw a dead gap after SEARCH (measured 2026-12-13).
        Spacer(Modifier.weight(1f))
        if (onUpdate != null) {
            SgButton(Str.update, onClick = onUpdate, go = false)
            Spacer(Modifier.width(8.dp))
        }
        SgButton(searchLabel, onClick = onSearch, go = true, rightFocus = railFocus)
    }
}

/** Solid signal primary action (OPEN / PLAY). Focus adds an ink ring inside the fill rather than
 *  tv-material3's white rounded ring. */
@Composable
internal fun SgPrimaryButton(
    label: String,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
    onFocused: (Boolean) -> Unit = {},
    /** False renders the disabled state AND makes the button inert: no click can start playback. */
    enabled: Boolean = true,
    /** Draws the spinner before the label; used by the single resolving state on Detail. */
    busy: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        // heightIn: large-text settings grow the button instead of clipping the bold label.
        Modifier.heightIn(min = ST.control)
            .onFocusChanged { focused = it.isFocused; onFocused(it.isFocused) }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .sgClearA11y(
                spokenLabel(label),
                state = if (busy) Str.loading else null,
                click = if (enabled) onClick else null,
                enabledState = enabled,
            )
            .background(if (enabled) SG.signal else SG.line)
            .border(2.dp, if (focused) SG.ink else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                SgSpinner(size = 12, color = if (enabled) SG.signalInk else SG.muted)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                label,
                color = if (enabled) SG.signalInk else SG.muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
            )
        }
    }
}

/** Square, hairline-bordered button. `go` is the signal outline used for the primary action.
 *  Focus is drawn here (signal fill) rather than left to tv-material3, whose default focus ring is
 *  a white rounded outline that does not belong to this 0-radius language. */
@Composable
internal fun SgButton(
    label: String,
    onClick: () -> Unit,
    go: Boolean = false,
    /** Where RIGHT goes from this button: the navigation rail's entry item. */
    rightFocus: FocusRequester? = null,
    /** Where DOWN goes from this button (e.g. the search field). */
    downFocus: FocusRequester? = null,
    /** Where UP goes from this button (profile action row returns to the selected card). */
    upFocus: FocusRequester? = null,
    /** Optional direct focus target (profile editor's Cancel button). */
    focusRequester: FocusRequester? = null,
    /** Accessibility label when the visible label carries a state symbol or is too terse. */
    a11y: String = spokenLabel(label),
    /** Selected/toggle state for TalkBack (e.g. My List saved, PIN on, Subtitles on). */
    selectedState: Boolean? = null,
    /** Extra spoken state (e.g. "Saved", "PIN on"). */
    state: String? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.heightIn(min = ST.controlSmall)
            .onFocusChanged { focused = it.isFocused }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .then(
                if (rightFocus != null || downFocus != null || upFocus != null) {
                    Modifier.focusProperties {
                        if (rightFocus != null) right = rightFocus
                        if (downFocus != null) down = downFocus
                        if (upFocus != null) up = upFocus
                    }
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick)
            .sgClearA11y(a11y, selectedState = selectedState, state = state, click = onClick)
            .background(if (focused) SG.signal else Color.Transparent)
            .border(1.dp, if (focused || go) SG.signal else SG.line)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        SgLabel(
            label,
            color = if (focused) SG.signalInk else if (go) SG.signal else SG.ink,
        )
    }
}

/** Set by the `forceFallback` QA extra: skip the standby handoff so the PixelCopy path runs. */
private var qaForceFallback = false

// ------------------------------------------------ navigation rail (page B — Labelled Rail)

private data class RailItem(
    val id: String,
    val label: String,
    val glyph: String,
    /** Home section this item jumps to; null for a real destination. */
    val target: String? = null,
)

private val RAIL_ITEMS = listOf(
    RailItem("home", Str.railHome, "\u2302"),
    RailItem("search", Str.railSearch, "\u2315"),
    RailItem("continue", Str.railContinue, "\u25b6", Str.targetContinue),
    RailItem("trending", Str.railTop10, "\u2197", Str.targetTopWeek),
    RailItem("popular", Str.railPopular, "\u25a4", Str.targetPopularMovies),
    RailItem("toprated", Str.railTopRated, "\u2605", Str.targetTopRated),
    RailItem("series", Str.railSeries, "\u25a6", Str.targetPopularSeries),
    RailItem("profiles", Str.railProfiles, "\u25c9"),
)

/** Page B — Labelled Rail: 150dp expanded, 50dp collapsed, right side, 0 radius. */
@Composable
private fun SgRail(
    collapsed: Boolean,
    activeId: String?,
    onToggle: () -> Unit,
    onNavigate: (RailItem) -> Unit,
    /** RIGHT from the content's SEARCH/HOME lands on the rail's Home item. */
    entryFocus: FocusRequester? = null,
) {
    val context = LocalContext.current
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "-"
    }
    // At large system font scales the expanded rail widens instead of ellipsizing every label
    // ("Cont…", "Popul…" at font_scale 2.0, measured G7); 1.0-1.3 keeps the locked 150 dp width.
    val fontScale = LocalDensity.current.fontScale
    val railWidth = if (collapsed) 50.dp else 150.dp * maxOf(1f, (fontScale * 0.75f).coerceAtMost(1.5f))
    Row(Modifier.width(railWidth).fillMaxHeight()) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(SG.line))
        Column(Modifier.weight(1f).fillMaxHeight().background(SG.panel)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 42.dp)
                    .padding(horizontal = if (collapsed) 5.dp else 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.End,
            ) {
                // The brand/page label is gone: it repeated the top navbar and made the collapsed
                // rail read as a stray "I". Only the collapse control remains.
                SgRailToggle(collapsed = collapsed, onClick = onToggle)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(SG.line))
            RAIL_ITEMS.forEach { item ->
                SgRailItem(
                    item = item,
                    collapsed = collapsed,
                    active = activeId == item.id,
                    onClick = { onNavigate(item) },
                    focusRequester = if (item.id == "home") entryFocus else null,
                )
            }
            Spacer(Modifier.weight(1f))
            if (!collapsed) {
                // Active profile is visible on every page: who is watching is never a guess.
                val profile = Profiles.active(context)
                // Tighter footer rhythm at large system fonts: with 8 dp padding the version
                // line fell off the bottom edge of the screen (measured G7 font_scale 2.0).
                val tightFooter = fontScale > 1.25f
                Box(Modifier.fillMaxWidth().height(1.dp).background(SG.line))
                Column(Modifier.padding(horizontal = 10.dp, vertical = if (tightFooter) 4.dp else 8.dp)) {
                    SgLabel(Str.railProfile, size = ST.micro)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            profile.avatarGlyph,
                            color = if (profile.capParam != null) SG.amber else SG.signal,
                            fontSize = 12.sp,
                            modifier = Modifier.sgDecorative(),
                        )
                        Spacer(Modifier.width(6.dp))
                        SgLabel(profile.name.uppercase(), color = SG.ink, size = ST.meta, maxLines = 1)
                    }
                    profile.capParam?.let { cap ->
                        Spacer(Modifier.height(2.dp))
                        SgLabel(
                            Str.tierPrefix(cap) + Profiles.capLabel(cap),
                            color = SG.amber,
                            size = ST.micro,
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(SG.line))
                SgLabel(
                    "v$version".uppercase(),
                    size = ST.micro,
                    modifier = Modifier.padding(
                        horizontal = 10.dp,
                        vertical = if (tightFooter) 3.dp else 8.dp,
                    ),
                )
            }
        }
    }
}

@Composable
private fun SgRailToggle(collapsed: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.sizeIn(minWidth = ST.controlSmall, minHeight = ST.controlSmall)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .sgClearA11y(if (collapsed) Str.railExpand else Str.railCollapse, click = onClick)
            .border(1.dp, if (focused) SG.signal else SG.line)
            .background(if (focused) SG.signal else Color.Transparent)
            .padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        SgLabel(
            if (collapsed) "\u00ab" else "\u00bb",
            color = if (focused) SG.signalInk else SG.muted,
            // 12 sp read as a speck next to the 22 sp rail glyphs.
            size = 16,
            modifier = Modifier.sgDecorative(),
        )
    }
}

@Composable
private fun SgRailItem(
    item: RailItem,
    collapsed: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        // heightIn so a large system font never clips the rail label vertically.
        Modifier.fillMaxWidth().heightIn(min = 36.dp)
            .onFocusChanged { focused = it.isFocused }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(onClick = onClick)
            .sgClearA11y(item.label, role = Role.Tab, selectedState = active, click = onClick)
            .background(if (focused) Color(0x143DDC84) else Color.Transparent),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Active and focused share the 2dp signal rule, so the rail reads like the scene.
        // Fixed 36 dp (the row's min height) rather than fillMaxHeight(): inside a heightIn row a
        // fillMaxHeight child expands the row to the whole rail column (measured G7 regression).
        Box(
            Modifier.width(2.dp).height(36.dp)
                .background(if (active || focused) SG.signal else Color.Transparent)
                .sgDecorative(),
        )
        Row(
            Modifier.weight(1f).padding(horizontal = if (collapsed) 0.dp else 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (collapsed) Arrangement.Center else Arrangement.Start,
        ) {
            // The glyph is decoration: hidden from TalkBack, which reads the item label + tab
            // state instead of a symbol character.
            SgLabel(
                item.glyph,
                color = if (active || focused) SG.signal else SG.muted,
                // 13 sp was invisible at the 50 dp collapsed width; 22 sp reads as an icon and
                // the expanded rail gets a slightly larger 16 sp glyph next to its label.
                size = if (collapsed) 22 else 16,
                modifier = Modifier.sgDecorative(),
            )
            if (!collapsed) {
                Spacer(Modifier.width(8.dp))
                SgLabel(
                    item.label,
                    color = if (active || focused) SG.signal else SG.muted,
                    size = ST.label,
                )
            }
        }
    }
}

/** Which in-player menu is open. */
private sealed interface PlayerMenu {
    data object Quality : PlayerMenu
    data object Subtitles : PlayerMenu
    data object Audio : PlayerMenu
}

/** One quality choice: a rendition height, or null for "Auto" (adaptive, 1080p cap). */
private data class QualityChoice(
    val height: Int?,
    val label: String,
    val selected: Boolean,
    /**
     * This entry is not a rendition of the current stream: it means "switch this title to
     * VidfastDirect and pin [height]". Offered when the current stream cannot supply that height.
     */
    val vidfast: Boolean = false,
)

/**
 * One subtitle choice: either an HLS text track indexable back into `Tracks.groups`, or our
 * locally cached side-loaded subtitle (localIndex >= 0) rendered by the Compose cue overlay.
 */
private data class SubtitleChoice(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val selected: Boolean,
    val localIndex: Int = -1,
)


/** One audio choice: an audio track, indexable back into `Tracks.groups`. */
private data class AudioChoice(val groupIndex: Int, val trackIndex: Int, val label: String, val selected: Boolean)

/** Human-facing quality-switch state for the OSD. Technical detail stays in `IvriirDiag`. */
private enum class SwitchPhase { SWITCHING, PREPARING, READY, FAILED }

private data class SwitchUi(
    val target: String,
    val phase: SwitchPhase,
    /** 0..1 for a determinate warm; null means indeterminate. */
    val progress: Float? = null,
    /** Human failure/success line; never a raw exception or host name. */
    val message: String? = null,
)

/**
 * The rung this box can actually hold, from the engine's ladder and the local decoder.
 *
 * The engine's `guaranteedRung` already applies the measured bitrate floor and the origin
 * check, but its `sourceKbps` is measured from the probe machine, so it may only raise
 * confidence in the LADDER, never the local link. The decoder is the other cap: a 4K AVC
 * rung needs a hardware AVC 4K decoder (the TV has one, the emulator does not).
 * Returns (rung, kbps); (0, 0) when the title has no stored ladder.
 */
private fun contractFor(pb: EngineApi.Playback): Pair<Int, Int> {
    // HIGHEST QUALITY FIRST: the contract is the TOP of the MEASURED ladder, capped by what this
    // device can decode. It used to be the engine's `guaranteedRung`, so a title whose ladder
    // includes 2160 still opened at 1080 (measured: The Odyssey ladder [2160,1080,720] opened
    // 1080 because the engine guaranteed only 1080).
    val top = pb.variants.maxByOrNull { it.rung } ?: return 0 to 0
    val ladderTop = top.rung
    if (ladderTop <= 0) return 0 to 0
    val avc = top.codecs.startsWith("avc", ignoreCase = true)
    val decoderCap = when {
        ladderTop < 2160 -> ladderTop
        avc -> if (DeviceCapabilities.supportsUhd24("video/avc")) ladderTop else 1080
        else -> if (DeviceCapabilities.supportsUhd24("video/hevc")) ladderTop else 1080
    }
    val rung = minOf(ladderTop, decoderCap)
    return rung to (pb.variants.firstOrNull { it.rung == rung }?.kbps
        ?: pb.variants.firstOrNull { it.rung == ladderTop }?.kbps ?: 0)
}

/** Highest rung this device can decode, so the ceiling can open above the contract and let
 * ABR climb naturally. A mid-play repin forces a buffer reset: HlsSampleStreamWrapper
 * compares the selection and sets forceReset=true (measured blip at the old 4 s release). */
private fun climbRungFor(pb: EngineApi.Playback): Int {
    val top = pb.variants.maxOfOrNull { it.rung } ?: 0
    if (top <= 0) return 0
    val codecs = pb.variants.firstOrNull { it.rung == top }?.codecs ?: ""
    val avc = codecs.startsWith("avc", ignoreCase = true)
    return when {
        top < 2160 -> top
        avc -> if (DeviceCapabilities.supportsUhd24("video/avc")) top else 1080
        else -> if (DeviceCapabilities.supportsUhd24("video/hevc")) top else 1080
    }
}

private fun heightLabel(h: Int): String = DebugOsdPolicy.heightLabel(h)

/**
 * Standard rung for a measured height. Masters are not always exactly 1080: vidfast serves
 * 1920x1040 for "Only Murders", which is 1080-class and must not read as 720p or as a failed
 * 1080 mint. Everything that compares a height to a target goes through this.
 */
private fun qualityRung(h: Int): Int = when {
    h >= 2160 -> 2160
    h >= 1440 -> 1440
    h >= 1000 -> 1080
    h >= 720 -> 720
    h >= 480 -> 480
    h >= 360 -> 360
    else -> h
}

/** Walk a ContextWrapper chain to the hosting Activity (Compose gives a themed wrapper). */
private fun android.content.Context.findActivity(): android.app.Activity? {
    var c: android.content.Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

/** The standard rung a decoded frame belongs to; see [PlaybackPolicy.standardRung]. */
/**
 * One playable source attempt. Carries extra headers because a device-minted source (vidfast) needs
 * the WebView's own Referer/Origin/User-Agent on every request, not just a referer.
 */

private data class PlayAttempt(
    /** Real backend name from the Candidate, so the OSD can name the source actually playing. */
    val backend: String,
    val url: String,
    val referer: String,
    val mimeType: String?,
    val headers: Map<String, String> = emptyMap(),
)

/** Media3/ExoPlayer in-app playback with our own TV controls overlay. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NativePlayer(
    hlsUrl: String,
    referer: String,
    mimeType: String?,
    /** Title shown in the lower-third OSD (the film, or the series name). */
    title: String = "",
    /** Episode / kind line under the title ("S2 E7" or "FILM"). */
    subtitle: String = "",
    /** Extra request headers a device-minted source needs, verbatim (vidfast). */
    extraHeaders: Map<String, String> = emptyMap(),
    /** Real delivered link throughput measured before the first frame (Mbps, 0 = unknown). */
    initialLinkMbps: Double = 0.0,
    /** The stream's real max rendition height, reported once known (0 when unknown). */
    onStreamMax: (Int) -> Unit = {},
    /** QA only: pin this rendition height for this playback, bypassing the saved preference. */
    pinHeight: Int = 0,
    /** The engine's guaranteed rung for this source (0 = unknown). Opens playback here. */
    contractRung: Int = 0,
    /** True while a 4K upgrade is expected on a source that tops out below it. */
    proactive4k: Boolean = false,
    /** That rung's measured bitrate, for the diagnostic line (0 = unknown). */
    contractKbps: Int = 0,
    /** The engine's stored ladder; the menu and clamp read it instead of fetching a master. */
    ladderVariants: List<EngineApi.Variant> = emptyList(),
    /** Highest rung the device can decode; the ceiling opens here so ABR can climb to it. */
    climbRung: Int = 0,
    /** Best rung another candidate offers; switch rows appear only when a source has it. */
    otherMaxRung: Int = 0,
    /** Height requested by a vidfast source switch (0 = none), used to trust an adopted 4K pin. */
    vidfastPin: Int = 0,
    /** Highest rung proven available via vidfast for this exact episode (0 = unknown). */
    vidfastTopRung: Int = 0,
    /** QA only: apply a 2160 switch N ms into playback, through applyQuality (rail path). */
    qaQualityAfterMs: Int = 0,
    /** Shared with PlayerScreen so the quality menu / 4K switch can cancel a hung warm. */
    warmJob: MutableState<Job?> = remember { mutableStateOf(null) },
    /** Human-facing quality-switch state shared with PlayerScreen. */
    switchUi: MutableState<SwitchUi?> = remember { mutableStateOf(null) },
    /**
     * Called when this source cannot sustain the requested quality and a different CDN should be
     * tried. The parent mints vidfast and swaps; this player keeps running meanwhile.
     */
    onRescueAt: ((Int) -> Unit)? = null,
    /** True when this playback is already running a VidfastDirect source. */
    alreadyVidfast: Boolean = false,
    /** Backend and host of the source on screen, for the `player` diagnostic line. */
    diagBackend: String = "-",
    diagHost: String = "-",
    /** Ask the parent to switch this title to VidfastDirect pinned at the given height (switch row). */
    onRequestVidfast: (Int) -> Unit = {},
    /** This player rendered its first frame, at the given position (completes swap timing). */
    onFirstFrame: (Long) -> Unit = {},
    /** A prepared standby player to adopt instead of building one (zero-blackout handoff). */
    adoptedPlayer: ExoPlayer? = null,
    /** Standby player to render in the overlay surface, if a handoff is in flight. */
    standbyPlayer: ExoPlayer? = null,
    standbyVisible: Boolean = false,
    heldFrame: android.graphics.Bitmap? = null,
    /** The primary surface was created/changed, so PixelCopy has a target. */
    onSurface: (android.view.SurfaceView?) -> Unit = {},
    /** Subtitles rendered by our own overlay from locally cached cues (never side-loaded into ExoPlayer). */
    localSubtitles: List<SubtitleStore.LocalSubtitle>,
    startPositionMs: Long,
    onReady: () -> Unit,
    // (position, duration, bufferedAheadMs, activeLoadAgeMs, wanted): the watchdog needs buffer
    // level + how long the current segment fetch has been in flight to tell a hung fetch from a
    // decoder stall, and "wanted" (playWhenReady && !userPaused) so paused playback never trips it.
    onProgress: (Long, Long, Long, Long, Boolean) -> Unit,
    onError: (String) -> Unit,
    onEnded: () -> Unit,
    /** Intro segment: the skip control is live while the playhead is inside it. */
    intro: EngineApi.Segment? = null,
    /** Recap ("previously on") segment: same popup and OK action as Skip Intro, labelled SKIP RECAP. */
    recap: EngineApi.Segment? = null,
    /** Outro segment: credits start, where the next-episode card appears. */
    outro: EngineApi.Segment? = null,
    /** Called once when the end credits start (outro marker). */
    onCreditsStart: () -> Unit = {},
    /** The visible next-episode action, or null when there is nothing to advance to. */
    playNext: (() -> Unit)? = null,
    attemptKey: Int,
) {
    val context = LocalContext.current
    val fontScale = LocalDensity.current.fontScale
    // TalkBack reads the OSD pills menu as real focus stops: when a spoken accessibility
    // service is active the OSD hands REAL Compose focus to the selected pill / menu row so the
    // accessibility focus follows it and every pill's label is announced (measured G7: with the
    // surface holding focus, D-pad arrows went to controlIndex and TalkBack stayed silent on
    // the surface node). Normal viewing keeps the surface-focus + controlIndex model untouched.
    val talkBackOn = remember {
        val am = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        am?.isEnabled == true && am.getEnabledAccessibilityServiceList(
            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_SPOKEN,
        ).isNotEmpty()
    }
    // Used to fetch/parse the master playlist when the quality menu opens.
    val scope = rememberCoroutineScope()
    // Explicit embedded-track subtitle choice survives source failover (attemptKey / standby).
    var subtitlePref by remember { mutableStateOf<SubtitlePref?>(null) }
    // Side-loaded subtitles are rendered by our Compose cue overlay from SubtitleStore's local
    // cache, never via MediaItem.SubtitleConfiguration (Media3 merges those into the HLS
    // MediaPeriod; while the subtitle loads, MergingMediaPeriod.isLoading halts video segment
    // loading for seconds and a slow subtitle transfer collapses the bandwidth meter).
    var localSubOn by remember { mutableStateOf(true) }
    var localSubLabel by remember(localSubtitles) {
        mutableStateOf(localSubtitles.firstOrNull()?.label ?: "")
    }
    val activeLocalSub = localSubtitles.firstOrNull { it.label == localSubLabel }
        ?: localSubtitles.firstOrNull()
    var localCueText by remember { mutableStateOf<String?>(null) }
    // Read once per player instance; changes go through applyQuality().
    // A QA pin wins for this playback only and is never persisted.
    val savedQuality = remember(attemptKey) { if (pinHeight > 0) pinHeight else PlayerPrefs.quality(context) }
    // The ceiling is the highest rung the DEVICE can decode. A saved preference is a cap, never a
    // promise: on a measured 4 Mbps link a saved 2160 must still open at a sustainable rung.
    val deviceBestCap = QualityMenuPolicy.deviceCapRung(
        DeviceCapabilities.supportsUhd24("video/avc") ||
            DeviceCapabilities.supportsUhd24("video/hevc"),
    )
    val pinRung = savedQuality?.coerceAtMost(deviceBestCap)
    val maxRung: Int? = if (pinRung != null) {
        pinRung
    } else {
        maxOf(contractRung, climbRung).takeIf { it > 0 }?.coerceAtMost(deviceBestCap) ?: deviceBestCap
    }
    // Measured link -> sustainable opening rung (conservative 0.55 link margin).
    val startRungFromLink = if (initialLinkMbps > 0.0) {
        QualityMenuPolicy.sustainableRung(initialLinkMbps, maxRung ?: deviceBestCap)
    } else 0
    val pinTooSlow = pinRung != null && startRungFromLink in 1 until pinRung
    // Cap this attempt at the measured-sustainable rung: ABR must not climb to 1080/4K mid-play
    // on a link that cannot carry it (measured 4.6 Mbps -> jumped 480 -> 1080 -> 4.9 s stall ->
    // back to 720 on the TV). The picker still lists real renditions and a manual pin / later
    // playback on a recovered link can use them.
    val ceilingRung = if (startRungFromLink > 0) {
        minOf(maxRung ?: deviceBestCap, startRungFromLink)
    } else minOf(maxRung ?: deviceBestCap, minOf(deviceBestCap, 1080))
    // The rung PLAY opens at (diagnostic only; ExoPlayer's bandwidth meter seeded with the probe
    // makes the real selection).
    val openRung: Int? = if (startRungFromLink > 0) startRungFromLink
        else (pinRung ?: contractRung.takeIf { it > 0 })
    // 2160p-class playback gets the shorter buffer window; a slow link opening at 720p keeps the
    // larger 720/1080 buffer even if the source's ceiling is 4K.
    val wantsUhd = ceilingRung >= 1440
    // Seed the meter with the measured link so the very first track choice is sustainable rather
    // than starting at a hardcoded 1-3 Mbps estimate or forcing the top rendition.
    val bwMeter = remember(attemptKey) {
        DefaultBandwidthMeter.Builder(context).apply {
            if (initialLinkMbps > 0.0) setInitialBitrateEstimate((initialLinkMbps * 1_000_000).toLong())
        }.build()
    }
    android.util.Log.i(
        "IvriirDiag",
        "qaHook player after=$qaQualityAfterMs",
    )
    val exoPlayer = remember(attemptKey) {
        // A standby commit already has a prepared, playing player - adopt it instead of building a
        // fresh one (which would drop the decoded frame the whole handoff exists to preserve).
        adoptedPlayer?.let { it }
            ?: ExoPlayer.Builder(context)
            .setBandwidthMeter(bwMeter)
            // Buffer generously. Measured on this Fire TV: the cinesrc CDN serves 8 s fMP4
            // segments at ~5.7 Mbps for 1080p, and the WiFi link sits right at that edge, so
            // the default 50 s buffer kept running dry and the ABR flapped 1080p<->720p (each
            // switch re-inits the decoder - the visible "stops, then continues"). A deeper
            // buffer rides out a slow segment instead of stalling on it.
            .setTrackSelector(
                // AdaptiveTrackSelection's hysteresis is constructor-only in 1.5.1, and its
                // defaults (upshift after 10 s of bandwidth, downshift after 25 s) with an
                // 8 s segment and zero headroom is exactly the 15 s flap measured on the TV.
                // Longer upshift hysteresis + a stricter bandwidth fraction stops the ping-pong.
                DefaultTrackSelector(
                    context,
                    // 0.8 = use 80% of ExoPlayer's bandwidth estimate. The opening rung is also
                    // capped by QualityMenuPolicy.sustainableRung (conservative 0.55 link margin),
                    // so ABR cannot jump to a rendition the measured link cannot hold.
                    AdaptiveTrackSelection.Factory(
                        12_000,  // min duration before a quality INCREASE
                        15_000,  // max duration before a quality DECREASE
                        20_000,  // min duration to retain after a discard
                        0.8f,    // bandwidthFraction
                    ),
                ),
            )
            .setLoadControl(
                DefaultLoadControl.Builder()
                    // 30/60 s at the ~3 Mbps target is ~11-22 MB: enough to ride out a slow
                    // 8 s segment without the 180 s / ~130 MB configuration, which on a 2 GB
                    // device kept the pipe saturated for minutes and left no memory headroom.
                    // 45/90 s: at the ~2.6 Mbps 720p rendition that is ~15-29 MB, and the
                    // measured stall (buffer hit 0 after the loader idled at the 60 s ceiling)
                    // came from too little reserve, not from slow segments - loads arrive at
                    // 100-160 Mbps.
                    // Buffer policy depends on the rendition: 90 s at 4K H.264 (~16 Mbps) is
                    // ~180 MB, which a 1.5 GB box cannot spare, so 4K gets a shorter, wider
                    // buffer while 720p/1080p keep the long one.
                    // 1080p: 40/60 s instead of 45/90. The long 45 s idle between "buffer full"
                    // and "resume loading" is what let connections go cold - the slow 13-17 s
                    // fetches arrive right after those gaps. A shorter gap keeps the pipe warm,
                    // and 60 s still covers the worst measured segment (17 s) four times over.
                    // Reserve enough to swallow the worst measured fetch (17.2 s) several
                    // times over. 60/90 s = 30 s of idle between refills (keeps connections
                    // warmish) with a 60 s cushion; 90 s at ~5.7 Mbps is ~64 MB, inside the
                    // 96 MiB byte cap.
                    // Keep the network WARM: with 90 s max and 60 s min the loader goes silent
                    // for 30 s, which is long enough for NAT/CDN to drop idle TCP state. 55 s max
                    // / 45 s min fetches a segment every few seconds and holds ~50 s of reserve.
                    // 60/90 s: a single cold-MISS segment can take ~24 s, and two in a row
                    // must still not empty the buffer. (The idle-gap theory was wrong: the slow
                    // fetches are cf=MISS origin pulls, not stale sockets - audio/video sockets
                    // come back reused=true.)
                    .setBufferDurationsMs(
                        if (wantsUhd) 30_000 else 60_000,
                        if (wantsUhd) 60_000 else 90_000,
                        // Startup cushion: 3 s for every tier. The old 10 s cushion for UHD/pins
                        // needed ~20 MB of 4K before any frame, which on a slow link looked like
                        // an eternal black/buffering screen. The probe now picks a rung the link
                        // sustains, so a small cushion starts playback promptly.
                        3_000,
                        5_000,
                    )
                    // Byte ceiling sized to hold that buffer at the chosen bitrate.
                    .setTargetBufferBytes(80 * 1024 * 1024)
                    // ALWAYS false (Media3's default): the byte cap must be binding. If time
                    // were prioritised, a mid-playback jump to 4K on the non-UHD profile would
                    // ignore the 64 MiB ceiling and buffer 45-90 s of 4K on the Java heap.
                    .setPrioritizeTimeOverSizeThresholds(false)
                    .build(),
            )
            // Fire TV powers the WiFi radio down aggressively; a power-save window looks exactly
            // like a CDN stall to ExoPlayer (and to the user).
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                playWhenReady = true
            // Providers serve the first audio track, which is often not English, and the HLS
            // playlist declares no language tags. English subtitles are always available from
            // the per-title endpoint, so attach them and select them by default.
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage("en")
                .setPreferredTextLanguage("en")
                // Our local subtitle overlay owns side-loaded captions; keep embedded text tracks
                // out of the renderer until the user explicitly selects one from the SUBTITLES menu.
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, localSubtitles.isNotEmpty() && localSubOn)
                // Prefer HEVC over H.264 when a source offers both: on this SoC (mt8695) HEVC is
                // the hardware-efficient path and 4K H.264 is the one that drops frames.
                // HEVC before H.264 only: this SoC has no hardware AV1 decoder, so listing AV1
                // would risk a software decode. (Note: DefaultTrackSelector compares MIME
                // preference BEFORE resolution, so this can prefer a lower-res HEVC track; the
                // size bounds below still apply.)
                .setPreferredVideoMimeTypes(
                    androidx.media3.common.MimeTypes.VIDEO_H265,
                    androidx.media3.common.MimeTypes.VIDEO_H264,
                )
                // Fire TV sticks choke on 4K H.264 (measured: "Dropping 410 frames" -> black
                // screen). Cap the rendition at 1080p; a quality menu can raise it later.
                // Also cap the bitrate: this CDN's 1080p rendition is ~5.7 Mbps and the WiFi
                // link sits at that edge, so the adaptive selector flipped between 1080p and
                // 720p every ~15 s (audible underruns, visible hitches). Excluding the heaviest
                // rendition makes Auto smooth by default; the quality menu still offers 1080p.
                // A quality the user pinned last time wins over the Auto default, so a device
                // that needed 720p keeps 720p for the next episode.
                // PIN the size. `setMaxVideoBitrate` compares the playlist's DECLARED
                // BANDWIDTH, and these CDNs under-declare it, so a bitrate cap alone let the
                // 5.7 Mbps 1080p rendition through and the selector kept flapping to it.
                // A 1280x720 ceiling is the only reliable way to stop that.
                // A ceiling with macroblock slack (PlaybackPolicy.ceilingFor): strict 1920x1080
                // rejects 1920x1088/2592x1080 encodes of the same class. Auto keeps the old
                // 1280x720 default only when there is no contract to open at.
                .setMaxVideoSize(
                    PlaybackPolicy.ceilingFor(ceilingRung).first,
                    PlaybackPolicy.ceilingFor(ceilingRung).second,
                )
                .setMaxVideoBitrate(Int.MAX_VALUE)
                // NEVER setForceHighestSupportedBitrate: that pinned 4K opened at 3840x2160 even
                // when the measured link was 3-4 Mbps (it needs 15.9 Mbps), producing permanent
                // rebuffering. The probe-seeded bandwidth meter + ABR choose the opening rung;
                // an explicit 4K preference sets the ceiling (2160), not the opening track.
                .setMinVideoSize(0, 0)
                // Start on the lightest rendition so the first segment downloads quickly, then
                // let the ABR climb (see onPlaybackStateChanged). NOTE: not measurably faster on
                // this CDN (measured 12.5 s -> 13 s), kept because it costs nothing and helps
                // when the lowest rendition really is the cheaper first fetch.
                // Do NOT start on the lowest rendition: with Auto (720p ceiling) this made
                // playback begin at 480p (measured rend=854x464) and ABR climbs slowly, which is
                // exactly the "quality is wack" complaint. Start at the ceiling instead - the
                // buffer and edge-warming handle the first segments, and ABR can still downshift.
                .setForceLowestBitrate(false)
                .build()
        }
    }
    // No startup MIN floor: the probe-seeded ABR picks the opening rung. A floor is only added
    // later by pin restore once healthy throughput proves it; that restore sets this flag so a
    // subsequent stall can release the floor again.
    var contractPinActive by remember(attemptKey) { mutableStateOf(false) }
    var pinStallTicks by remember(attemptKey) { mutableStateOf(0) }
    // Startup buffering is normal; the pin should only be dropped once playback has actually
    // started and THEN starves (measured: a 1.5 s startup buffer released the pin at t=0.7 s).
    var hasPlayed by remember(attemptKey) { mutableStateOf(false) }
    LaunchedEffect(attemptKey) {
        android.util.Log.i(
            "IvriirDiag",
            "contract rung=$contractRung kbps=$contractKbps link=${"%.2f".format(initialLinkMbps)}Mbps " +
                "open=${openRung ?: 0} ceiling=$ceilingRung climb=$climbRung max=${maxRung ?: 0} " +
                "pin=${savedQuality ?: 0} pinTooSlow=$pinTooSlow pinRung=${pinRung ?: 0}",
        )
    }
    var isPlaying by remember { mutableStateOf(true) }
    // Playback state, tracked separately from isPlaying.
    //
    // `ExoPlayer.isPlaying` is FALSE while buffering (it requires a non-buffering state), so the OSD
    // used to report "PAUSED" for a stream that was actively filling its buffer - measured on the
    // emulator: the picture was visibly moving (frame diff 0.09-0.19) while the OSD read PAUSED.
    // Reporting BUFFERING is both accurate and useful.
    var playerState by remember { mutableStateOf(Player.STATE_IDLE) }
    // True only while the USER has paused. Keyed on attemptKey so a source swap (which creates a
    // fresh player) starts un-paused instead of inheriting a stale "user paused" flag.
    var userPaused by remember(attemptKey) { mutableStateOf(false) }
    var lastUserPauseAt by remember(attemptKey) { mutableStateOf(0L) }
    // One-shot latch so the auto-resume fires once per stall, not on every 500 ms tick.
    var autoResumed by remember(attemptKey) { mutableStateOf(false) }
    // Throttle for the single harness-facing `player` line.
    var lastStatusLogAt by remember { mutableStateOf(0L) }
    var position by remember { mutableStateOf(0L) }
    var duration by remember { mutableStateOf(0L) }
    // Intro/next controls. The skip control is live only inside the measured intro; the credits
    // callback fires once when the playhead reaches the measured outro start (credits begin), not
    // when the file ends.
    val introActive = intro != null && position >= intro.startMs && position < intro.endMs
    // Recap precedes the intro on most series; if both windows ever overlap recap wins (its end
    // is earlier or equal in practice). Same measured-window rule as intro: no invented window.
    val recapActive = recap != null && position >= recap.startMs && position < recap.endMs
    var recapLogged by remember(attemptKey) { mutableStateOf(false) }
    LaunchedEffect(recapActive) {
        if (recapActive && !recapLogged) {
            recapLogged = true
            android.util.Log.i(
                "IvriirDiag",
                "recap active pos=${position}ms window=${recap?.startMs}-${recap?.endMs}ms",
            )
        }
    }
    var creditsFired by remember { mutableStateOf(false) }
    LaunchedEffect(position, outro) {
        if (!creditsFired && outro != null && position >= outro.startMs) {
            creditsFired = true
            android.util.Log.i(
                "IvriirDiag",
                "credits start pos=${position}ms outro=${outro.startMs}-${outro.endMs}ms",
            )
            onCreditsStart()
        }
    }
    // How far ahead the buffer has downloaded: the difference between "paused" and "about to
    // stall", and the fastest way for a user to see the link keeping up.
    var buffered by remember { mutableStateOf(0L) }
    var audioLang by remember { mutableStateOf("?") }
    var subsOn by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    val focusRequester = remember { FocusRequester() }
    // Per-pill / per-menu-row focus targets for the TalkBack path (see talkBackOn above).
    val pillFocus = remember { List(6) { FocusRequester() } }
    val menuRowFocus = remember { mutableMapOf<Int, FocusRequester>() }

    // In-player OSD state. Focus is handled explicitly (not by Compose focus traversal): the
    // video surface is a full-screen focusable node, so direction keys are interpreted here.
    // controlsActive = the OSD has the D-pad; menu = an option list is open on top of it.
    var menu by remember { mutableStateOf<PlayerMenu?>(null) }
    var controlsActive by remember { mutableStateOf(false) }
    var controlIndex by remember { mutableStateOf(0) }   // 0 = Subtitles, 1 = Quality
    // The credits-time UP NEXT card owns the screen: hide the OSD so its transport row cannot
    // bleed through the card text (measured emulator 2026-12-13).
    LaunchedEffect(playNext) {
        if (playNext != null) {
            showControls = false
            controlsActive = false
        }
    }
    var menuIndex by remember { mutableStateOf(0) }
    var currentQuality by remember(attemptKey) {
        // The TARGET for this attempt, not the raw saved preference. A 2160 preference on a source
        // whose contract tops at 1080 used to initialize this to 2160, and the settle check then
        // announced "FAILED 2160 (4K)" 12 s into healthy 1080p playback (measured 2026-12-14,
        // The Simpsons S37E1, vidfast 1080p). Clamp the initial target to the known contract.
        // When a saved pin (or initial 4K ask) cannot be carried by the measured link, start as
        // Auto so the quality rail's selected row matches what actually plays; a later fast link
        // can still climb to the pin via the ceiling.
        mutableStateOf(
            when {
                pinTooSlow -> null
                pinRung != null && contractRung in 1 until pinRung -> contractRung
                else -> pinRung
            },
        )
    }
    // The rendition actually being decoded. `currentQuality` is the pin/target; the footer shows
    // this, so "1080p requested" and "1080p playing" cannot be confused.
    var activeHeight by remember(attemptKey) { mutableStateOf<Int?>(null) }
    // A quality change the user asked for, shown in the footer until the rung lands.
    var applyTarget by remember(attemptKey) { mutableStateOf<Int?>(null) }
    var applyStartMs by remember(attemptKey) { mutableStateOf(0L) }
    var lastPinRestoreMs by remember(attemptKey) { mutableStateOf(0L) }
    var lastPinRestoreCount by remember(attemptKey) { mutableStateOf(0) }
    var applyLandedMs by remember(attemptKey) { mutableStateOf(0L) }
    val debugOsd = remember { PlayerPrefs.debugOsd(context) }
    // Split a manual switch into network time vs decoder time: -1 = no switch in flight.
    var switchClickMs by remember(attemptKey) { mutableStateOf(0L) }
    var prevPlaybackState by remember(attemptKey) { mutableStateOf(Player.STATE_IDLE) }
    // A rendition switch flushes/refills the buffer and can produce a single BUFFERING event
    // that is not a real stall. Ignore stalls shortly after a switch, otherwise picking 1080p
    // instantly "proves" 1080p is bad and steps itself back down (observed).
    var lastQualityChangeMs by remember(attemptKey) { mutableStateOf(System.currentTimeMillis()) }
    // Shown in the OSD while the edge cache is being warmed for a 1080p/4K promotion.
    var warming by remember(attemptKey) { mutableStateOf<String?>(null) }
    // The warm loop still speaks in raw progress strings. Turn them into the same human banner;
    // the raw string goes to the developer log and is never rendered.
    val warmNotice: SwitchUi? = remember(warming, savedQuality) {
        val w = warming
        val target = savedQuality?.let(::heightLabel) ?: "QUALITY"
        when {
            w == null -> null
            w.startsWith("warm ") -> {
                val rest = w.removePrefix("warm ")
                val parts = rest.split("/")
                val n = parts.getOrNull(0)?.toIntOrNull()
                val m = parts.getOrNull(1)?.toIntOrNull()
                if (n != null && m != null && m > 0) {
                    SwitchUi(target, SwitchPhase.PREPARING, n.toFloat() / m)
                } else {
                    SwitchUi(target, SwitchPhase.READY, 1f)
                }
            }
            w.startsWith("warming") -> SwitchUi(target, SwitchPhase.PREPARING)
            w.startsWith("origin") || w.contains("not ready") -> SwitchUi(
                target,
                SwitchPhase.FAILED,
                message = "Couldn't switch to $target - staying on the current source",
            )
            else -> null
        }
    }
    LaunchedEffect(warming) {
        warming?.let { android.util.Log.i("IvriirDiag", "warm-ui: $it") }
        val w = warming
        if (w != null && (w.startsWith("origin") || w.contains("not ready"))) {
            kotlinx.coroutines.delay(5_000)
            if (warming == w) warming = null
        }
    }
    LaunchedEffect(switchUi.value) {
        val ui = switchUi.value ?: return@LaunchedEffect
        // Debugging lives here now, not in the UI: every phase change is one logcat line.
        android.util.Log.i("IvriirDiag", "switch ui phase=${ui.phase} target=${ui.target}")
        when (ui.phase) {
            SwitchPhase.READY, SwitchPhase.FAILED -> {
                kotlinx.coroutines.delay(if (ui.phase == SwitchPhase.FAILED) 8_000 else 3_000)
                if (switchUi.value === ui) switchUi.value = null
            }
            SwitchPhase.SWITCHING, SwitchPhase.PREPARING -> {
                // A phase that never resolves must not outlive the switch. 25 s is above the
                // slowest measured 4K mint (~16 s) and below 'the user thinks it is broken'.
                kotlinx.coroutines.delay(25_000)
                if (switchUi.value === ui) {
                    android.util.Log.i("IvriirDiag", "switch ui timeout ${ui.phase} target=${ui.target}")
                    switchUi.value = null
                }
            }
        }
    }
    // The result must be seen even if the user was not touching the remote: bring the OSD up on
    // every switch phase, and let the auto-hide guard keep it there until the notice clears.
    LaunchedEffect(switchUi.value?.phase) {
        val phase = switchUi.value?.phase ?: return@LaunchedEffect
        if (phase == SwitchPhase.SWITCHING || phase == SwitchPhase.PREPARING ||
            phase == SwitchPhase.READY || phase == SwitchPhase.FAILED
        ) {
            showControls = true
        }
    }
    // A pin is a request, not a result. If the source settles on a rung below the requested one,
    // correct the pill to what is really decoding and say why once. Without this the OSD read
    // "QUALITY 2160p (4K)" over a 1080p picture (measured on the TV, Dune: Prophecy), which is
    // exactly what makes a 2160 selection look broken. `settleChecked` makes it one-shot per
    // attempt so a later ABR step-down cannot re-announce and a manual retry still works.
    var settleChecked by remember(attemptKey) { mutableStateOf(false) }
    LaunchedEffect(activeHeight, currentQuality, attemptKey) {
        val target = currentQuality ?: return@LaunchedEffect
        val first = activeHeight ?: return@LaunchedEffect
        if (settleChecked || first >= target) return@LaunchedEffect
        // A source switch (vidfast 1080/4K mint + handoff) can legitimately take ~20 s; never
        // paint FAILED 4K while that switch is still in flight.
        if (switchUi.value?.phase == SwitchPhase.SWITCHING ||
            switchUi.value?.phase == SwitchPhase.PREPARING
        ) return@LaunchedEffect
        var last = first
        var held = 0
        while (held < 12) {
            kotlinx.coroutines.delay(1_000)
            if (switchUi.value?.phase == SwitchPhase.SWITCHING ||
                switchUi.value?.phase == SwitchPhase.PREPARING ||
                switchUi.value?.phase == SwitchPhase.READY
            ) return@LaunchedEffect
            val now = activeHeight
            if (now == null || now >= target) return@LaunchedEffect
            // Only count healthy playback: a paused/buffering player cannot upshift.
            if (now == last && isPlaying) held++ else { last = now; held = 0 }
        }
        if (settleChecked) return@LaunchedEffect
        settleChecked = true
        currentQuality = last
        switchUi.value = SwitchUi(
            heightLabel(target),
            SwitchPhase.FAILED,
            message = Str.settleUnavailable(heightLabel(last), heightLabel(target)),
        )
        android.util.Log.i(
            "IvriirDiag",
            "switch-settle target=$target settled=${heightLabel(last)} held=${held}s",
        )
    }
    // Throughput of the most recent segment, in Mbps. Drives applyQuality's decision to warm or
    // pin immediately: a link delivering 91-126 Mbps has nothing to gain from a warm loop.
    var lastMbps by remember(attemptKey) { mutableStateOf(0.0) }
    // True once this attempt has asked the parent for a different-CDN rescue, so a slow link cannot
    // trigger the same mint twice.
    var rescueRequested by remember(attemptKey) { mutableStateOf(false) }
    // Variant playlist of the warmed rendition; when set, a background loop keeps the next ~45
    // segments warm in front of the playhead (a single batch only covers the episode's head).
    var warmVariant by remember(attemptKey) { mutableStateOf<String?>(null) }
    // ExoPlayer state is main-thread only: the warmer runs on IO, so it reads these snapshots
    // (updated by the 500 ms poll loop / the listener) instead of touching the player.
    val warmPosMs = remember(attemptKey) { java.util.concurrent.atomic.AtomicLong(0) }
    val warmEnded = remember(attemptKey) { java.util.concurrent.atomic.AtomicBoolean(false) }
    val warmAhead = remember(attemptKey) { java.util.concurrent.atomic.AtomicInteger(0) }
    // Segments of the target rendition that must be warm AHEAD of the playhead before switching.
    // Promoting after the first 20-segment batch while the warmer was still behind caused 11
    // rebuffers on a cold title (measured), so the switch waits for real lead.
    val promoteAt = 12

    // One live warmer at a time. warmLoop is a BLOCKING loop: cancelling its coroutine does not
    // interrupt it, and it only stops when shouldStop flips - but warmEnded is per-attempt, so a
    // changed warmVariant used to leave the previous loop running. Measured 2026-12-09: after a
    // source switch, `warm-ui: warm 1/12 ... 6/12 ... 1/12` restarted while old loops kept running,
    // the state writes and GC churn starved the main thread and the app froze mid-playback.
    val warmToken = remember(attemptKey) {
        java.util.concurrent.atomic.AtomicReference<java.util.concurrent.atomic.AtomicBoolean?>(null)
    }
    // Started at most once per attempt. The loop returns after 5 consecutive fetch failures, and a
    // restart merely re-runs those failures: measured 2026-12-09, 'warm 1/12 .. 6/12' repeated 287
    // times in two minutes, each cycle rewriting UI state until the main thread starved.
    var warmStarted by remember(attemptKey) { mutableStateOf(false) }
    var lastWarmWriteMs by remember(attemptKey) { mutableStateOf(0L) }
    LaunchedEffect(warmVariant) {
        warmToken.getAndSet(null)?.set(true)
        val variant = warmVariant ?: return@LaunchedEffect
        if (warmStarted) return@LaunchedEffect
        warmStarted = true
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        warmToken.set(stop)
        withContext(Dispatchers.IO) {
            SegmentWarmer.warmLoop(
                variantUrl = variant,
                referer = referer,
                headers = extraHeaders,
                positionMs = { warmPosMs.get() },
                shouldStop = { stop.get() || warmEnded.get() },
            ) { aheadNow ->
                if (warmToken.get() === stop) {
                    warmAhead.set(aheadNow)
                    // Throttle the UI write: progress is cosmetic and fires per segment.
                    val now = System.currentTimeMillis()
                    if (now - lastWarmWriteMs >= 500 || aheadNow >= promoteAt) {
                        lastWarmWriteMs = now
                        warming = "warm ${if (aheadNow < promoteAt) "$aheadNow/$promoteAt" else "ready"}"
                    }
                }
            }
        }
    }
    // True once the first frame is up and the "start on the lightest rendition" constraint has
    // been released (declared outside the player so a failover attempt resets it).
    var releasedStart by remember(attemptKey) { mutableStateOf(false) }
    var qualityChoices by remember { mutableStateOf<List<QualityChoice>>(emptyList()) }
    // Actual master renditions parsed for this attempt (rungs + kbps + codecs); used by the
    // quality picker so it only lists real variants of the stream being played.
    var parsedRenditionsState by remember(attemptKey) { mutableStateOf<List<EngineApi.Rendition>>(emptyList()) }
    var subtitleChoices by remember { mutableStateOf<List<SubtitleChoice>>(emptyList()) }
    var audioChoices by remember { mutableStateOf<List<AudioChoice>>(emptyList()) }
    val menuListState = rememberLazyListState()

    // Keep the highlighted option on screen while the D-pad walks a long subtitle list.
    LaunchedEffect(menu, menuIndex) {
        if (menu != null) {
            runCatching { menuListState.animateScrollToItem(menuIndex) }
            if (talkBackOn) {
                kotlinx.coroutines.delay(80)
                runCatching { menuRowFocus[menuIndex]?.requestFocus() }
            }
        }
    }
    // TalkBack: real focus follows the OSD state (surface when closed, pill 0 on open, menu row
    // when a menu opens) so the spoken focus stop always matches what the remote controls.
    LaunchedEffect(controlsActive, menu, talkBackOn) {
        if (!talkBackOn || menu != null) return@LaunchedEffect
        if (controlsActive) {
            kotlinx.coroutines.delay(80)
            runCatching { pillFocus[controlIndex.coerceIn(0, 5)].requestFocus() }
        } else {
            runCatching { focusRequester.requestFocus() }
        }
    }
    // Per-load throughput + rebuffer accounting, so stalls can be attributed instead of guessed.
    DisposableEffect(attemptKey) {
        val detach = PlaybackDiagnostics.attach(
            exoPlayer,
            "attempt$attemptKey",
            onThroughput = { mbps -> lastMbps = mbps },
            onFirstFrame = onFirstFrame,
        ) {
            // A pinned rendition has no ABR escape hatch (that is the point of pinning), so one
            // real stall steps down for this playback only: measured 720p = 1.00 vs 1080p = 0.72
            // on this link. The saved preference is left alone so the next title retries.
            // Measured: switching rendition mid-playback flushes the sample queue and causes
            // ~3 short BUFFERING events while it refills (throughput during that window is a
            // steady 150-225 Mbps, so it is the switch, not the network). Only a stall that
            // survives the settle window counts as evidence the rendition is too heavy.
            val sinceSwitch = System.currentTimeMillis() - lastQualityChangeMs
            if ((currentQuality ?: 0) >= 1080 && sinceSwitch > 40_000) {
                // Step down to 720p so the picture keeps moving, THEN fail over to the other CDN
                // pinned at the quality the user asked for.
                //
                // Stepping down alone was the old behaviour and it stranded the viewer at 720p
                // with no way back: measured on the TV, a pinned 1080p stream decoded 1920x1080,
                // drained (4250 -> 231 ms) and silently reverted, and the OSD read "quality: 720p"
                // from then on. The rendition is only too heavy for THIS origin; vidfast measured
                // 96-150 Mbps on the same titles, so it can carry 1080p. The 720p step-down stays
                // so the user is never frozen while the mint runs underneath.
                val askedFor = (currentQuality ?: 0)
                // Do NOT cap max to 720 and do NOT rewrite currentQuality: that made the step-down
                // permanent (measured 2026-12-09: a vidfast 4K stall left the session at 720p with
                // the good source healthy). Releasing the MIN floor lets ABR drop while the CDN is
                // bad and climb back by itself when it recovers; the source rescue runs underneath.
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setMinVideoSize(0, 0)
                    .setMaxVideoSize(
                        PlaybackPolicy.ceilingFor(askedFor.takeIf { it > 0 } ?: 2160).first,
                        PlaybackPolicy.ceilingFor(askedFor.takeIf { it > 0 } ?: 2160).second,
                    )
                    .setMaxVideoBitrate(Int.MAX_VALUE)
                    .build()
                if (onRescueAt != null && !rescueRequested && !alreadyVidfast) {
                    rescueRequested = true
                    onRescueAt(askedFor)
                }
            }
        }
        onDispose {
            detach()
            exoPlayer.release()
        }
    }

    LaunchedEffect(attemptKey, hlsUrl) {
        // The stream host 403s any request without a Referer (measured: plain HTTP + this
        // header returns 200 #EXTM3U). ExoPlayer must send it on every segment request.
        // DefaultMediaSourceFactory builds the HLS source AND merges our external subtitle
        // tracks; constructing HlsMediaSource directly silently drops them.
        // OkHttp (not DefaultHttpDataSource/HttpURLConnection): connection-pool keep-alive,
        // 3 s connect timeout, HTTP/2 pings, and per-call phase timing are all required to tell
        // a stale pooled socket apart from a slow CDN. Timeouts live on HttpEngine.client.
        // Headers: the referer always, plus anything the source captured from its WebView
        // (vidfast's CDN checks Referer, Origin and User-Agent together). Host and
        // Content-Length are dropped - they belong to the transport and break the request.
        val requestHeaders = LinkedHashMap<String, String>()
        requestHeaders["Referer"] = referer
        for ((k, v) in extraHeaders) {
            if (k.equals("Host", true) || k.equals("Content-Length", true)) continue
            // Referer already set above; do not let a captured one silently differ.
            if (k.equals("Referer", true)) continue
            requestHeaders[k] = v
        }
        val httpFactory = OkHttpDataSource.Factory(HttpEngine.client)
            .setDefaultRequestProperties(requestHeaders)
            .setUserAgent(
                "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
            )
        // Read through the shared swap cache: a prefetched segment is then a local HIT. Cache keys
        // are the segment URIs, which is also what the prefetch writes under.
        val cachedFactory = SwapCache.dataSourceFactory(httpFactory) ?: httpFactory
        val sourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(context, cachedFactory))
            // More retries than the default 3: the backends hiccup, and a retry is invisible to
            // the user, whereas a failed load tears down the player.
            .setLoadErrorHandlingPolicy(DefaultLoadErrorHandlingPolicy(5))
        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    onReady()
                    // First frame is up: let the adaptive selector choose freely again. A
                    // pinned quality (user picked one in the menu) is left alone.
                    if (!releasedStart && currentQuality == null) {
                        releasedStart = true
                        exoPlayer.trackSelectionParameters =
                            exoPlayer.trackSelectionParameters.buildUpon()
                                .setForceLowestBitrate(false)
                                .build()
                    }
                    restoreSubtitlePref(exoPlayer, subtitlePref)
                }
                // STATE_ENDED = the episode reached its last frame (not a failure).
                if (state == Player.STATE_ENDED) {
                    warmEnded.set(true)
                    onEnded()
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                // Source switches create/adopt a new player whose TrackSelectionParameters start
                // fresh; re-apply the user's explicit Off / track choice as soon as text tracks
                // exist. Idempotent (no-op when the desired selection is already active).
                restoreSubtitlePref(exoPlayer, subtitlePref)
            }

            override fun onPlayerError(error: PlaybackException) {
                onError(error.errorCodeName)
            }
        })
        // Adopted standby players already have tracks when the listener is attached.
        restoreSubtitlePref(exoPlayer, subtitlePref)
        if (adoptedPlayer == null) {
            // Adopted standby players already have their media source prepared and playing.
            exoPlayer.setMediaSource(sourceFactory.createMediaSource(buildMediaItem(hlsUrl, mimeType)))
            exoPlayer.prepare()
            // Direct proof that the master read is a local HIT (the prefetch wrote the same key).
            android.util.Log.i(
                "IvriirDiag",
                "masterCachedBytes=${SwapCache.cachedBytes(hlsUrl)} " +
                    "playlists=${SwapCache.playlistKeys().size} " +
                    "first=${SwapCache.playlistKeys().firstOrNull()?.takeLast(38)} " +
                    "tail=${hlsUrl.takeLast(38)}",
            )
        }

        // (Startup edge-warm loop removed: SegmentWarmer.warm read only headers and closed the
        // body, so it warmed nothing while firing up to 20 aborted GETs that competed with the
        // player — measured 2026-12-16 alongside the 4K pin rebuffer.)

        // The stream's real ceiling: from the recorded ladder when present (no extra fetch),
        // otherwise a master read. Reported upward ALWAYS, because the Detail-planned vidfast
        // switch (proactiveTarget >= 1080) must fire on Auto preference too; the clamp below is
        // what only applies to an explicit saved quality. On Auto without a Detail target this is
        // one background master read that does not block PLAY (prepare() already ran).
        // NOTE: must be off the main thread - a blocking fetch here throws
        // NetworkOnMainThreadException, which the helper swallows into an empty list, and
        // the clamp silently did nothing (measured: still flapping at 2160p bounds).
        // The engine ladder is the whole point of P2: when it is present, the clamp
        // must NOT fetch the master again (that fetch was one of the three PLAY-path
        // round trips). Fall back to the master only for a title never laddered.
        val rendered = if (ladderVariants.isEmpty()) {
            withContext(Dispatchers.IO) { EngineApi.renditions(hlsUrl, referer) }
        } else {
            emptyList()
        }
        parsedRenditionsState = rendered
        val streamMax = if (ladderVariants.isNotEmpty()) {
            ladderVariants.maxOf { it.rung }
        } else {
            rendered.maxOfOrNull {
                PlaybackPolicy.standardRung(it.width, it.height) ?: it.height
            } ?: 0
        }
        // Logged because an empty list is otherwise invisible: it means the master carried no
        // STREAM-INF variants (a bare media playlist) and every pin decision is skipped.
        android.util.Log.i(
            "IvriirDiag",
            "renditions attempt$attemptKey n=${rendered.size} " +
                "heights=${rendered.map { it.height }} " +
                "rungs=${rendered.map { PlaybackPolicy.standardRung(it.width, it.height) }} " +
                "streamMax=$streamMax saved=$savedQuality pin=$pinHeight",
        )
        // Report the stream's real ceiling upward: PlayerScreen decides whether vidfast is
        // worth its ~11-13 s mint (only when 4K is wanted AND this stream cannot supply it).
        onStreamMax(streamMax)
        // A saved quality is a PREFERENCE, not a promise: if the user last picked 4K and this
        // stream tops out at 1080p, honouring 2160p kept the ceiling at 3840x2160, enabled the
        // heavy rendition and made the selector flap (measured: ratio 0.94, 11 switches, 1
        // rebuffer on a 1080p-max source). Clamp to the stream's real maximum and persist it.
        if (savedQuality != null) {
            // The ladder in hand may belong to the PREVIOUS source: after a vidfast 4K swap the
            // rebuilt player still carries cinesrc's 1080 ladder, so the clamp 'proved' a 1080 top
            // on a minted master that is 2160 (measured: switch-clamp target=2160 streamMax=1080
            // right after a verified 2160 handoff). Trust the pin for that case.
            val adopted4k = vidfastPin >= 2160
            // A 1080-cached source with a 4K preference is NOT "this title has no 4K": the vidfast
            // mint is already running (or about to). Clamping here forced max=720 and painted a
            // FAILED "tops out at 1080p" while that upgrade was in flight, and a racing rescue then
            // swapped to vidfast at 1080p (measured). Defer to the upgrade instead.
            val awaiting4k = savedQuality >= 2160 && proactive4k
            if (streamMax > 0 && !adopted4k && !awaiting4k) {
                when {
                    // A UHD preference on a source that tops out below UHD means "4K isn't
                    // available here", so fall back to the smooth default rather than forcing
                    // the heaviest available rendition (1080p flaps on this link: ratio 0.88).
                    savedQuality >= 1440 && streamMax < 1440 -> {
                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                            .buildUpon()
                            .setMaxVideoSize(1280, 720)
                            .setMaxVideoBitrate(AUTO_MAX_BITRATE)
                            .build()
                        currentQuality = null
                        if (switchUi.value != null) {
                            switchUi.value = SwitchUi(
                                heightLabel(savedQuality),
                                SwitchPhase.FAILED,
                                message = "This source tops out at ${heightLabel(streamMax)} - playing ${heightLabel(streamMax)}",
                            )
                            android.util.Log.i(
                                "IvriirDiag",
                                "switch-clamp target=$savedQuality streamMax=$streamMax shown=${heightLabel(streamMax)}",
                            )
                        }
                        // NOTE: do NOT persist - the preference is the user's, the clamp is
                        // about this stream. Persisting it downgraded every later title
                        // (measured: a 1080p preference became a permanent 480p cap).
                    }
                    savedQuality > streamMax -> {
                        val nearest = streamMax
                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                            .buildUpon()
                            .setMaxVideoSize(nearest * 8 / 3, nearest)
                            .build()
                        currentQuality = nearest
                        if (switchUi.value != null && switchUi.value?.phase != SwitchPhase.FAILED) {
                            switchUi.value = SwitchUi(
                                heightLabel(savedQuality),
                                SwitchPhase.FAILED,
                                message = "This source tops out at ${heightLabel(nearest)} - playing ${heightLabel(nearest)}",
                            )
                            android.util.Log.i(
                                "IvriirDiag",
                                "switch-clamp target=$savedQuality streamMax=$streamMax nearest=$nearest",
                            )
                        }
                        // Same: per-playback clamp only, the saved preference stays intact.
                    }
                }
            }
        }
        // Continue Watching: ExoPlayer buffers a seek issued before the timeline is ready, so the
        // resume point is applied without waiting for STATE_READY. NEVER re-seek an adopted
        // standby player: it is already prepared, pre-cued and playing its visible first frame;
        // seeking it back to the handoff position flushed the decoder, forced a 2.6 s blackout and
        // on TV made the new attempt sit at buf=0 long enough for the 3 s watchdog to bounce away
        // from the source that had just committed (measured 2026-12-16).
        if (adoptedPlayer == null && startPositionMs > 0) exoPlayer.seekTo(startPositionMs)
    }

    // Poll player state for the overlay (Compose has no built-in player state).
    //
    // Keyed on attemptKey: the player itself is remember(attemptKey), so after a source swap this
    // loop MUST restart. As LaunchedEffect(Unit) it kept polling the RELEASED player forever, which
    // is what produced a second stream of `state=1 buf=0 rend=-` lines during every swap and made a
    // playing picture look stalled. Two players were reporting at once.
    LaunchedEffect(attemptKey) {
        while (true) {
            isPlaying = exoPlayer.isPlaying
            playerState = exoPlayer.playbackState
            // Logged because "PAUSED while the picture moves" was a real, confusing report. These
            // two are the whole truth: playbackState is STATE_BUFFERING during a stall, and
            // playWhenReady is false when the player has genuinely been told to stop.
            android.util.Log.i(
                "IvriirDiag",
                "pstate state=${exoPlayer.playbackState} pwr=${exoPlayer.playWhenReady} " +
                    "isPlaying=${exoPlayer.isPlaying} items=${exoPlayer.mediaItemCount} userPaused=$userPaused " +
                    "bufMs=${exoPlayer.bufferedPosition - exoPlayer.currentPosition}",
            )
            // The single line a harness can rely on.
            //
            // Everything a test needs in ONE predictable shape, emitted on EVERY tick rather than
            // only when a segment happens to load: `load#` lines only appear on fetches, so with a
            // 90 s buffer a log-only harness saw 90 s of silence and called it a stall.
            // Fields: attempt, backend, host, state, pwr, pos, buf, rend.
            if (System.currentTimeMillis() - lastStatusLogAt > 1_000) {
                lastStatusLogAt = System.currentTimeMillis()
                val f = exoPlayer.videoFormat
                android.util.Log.i(
                    "IvriirDiag",
                    "player attempt=$attemptKey backend=$diagBackend " +
                "bw=${bwMeter.bitrateEstimate / 1000}k " +
                        "host=${diagHost.ifEmpty { "-" }} " +
                        "state=${exoPlayer.playbackState} pwr=${exoPlayer.playWhenReady} " +
                        "pos=${exoPlayer.currentPosition} buf=${exoPlayer.bufferedPosition - exoPlayer.currentPosition} " +
                        "rend=${if (f == null) "-" else "${f.width}x${f.height}"}",
                )
            }
            position = exoPlayer.currentPosition.coerceAtLeast(0)
            val d = exoPlayer.duration
            duration = if (d == C.TIME_UNSET) 0 else d
            // Resume a playback that stopped itself.
            //
            // Measured two stopping shapes: after a cold-origin stall the player sits in STATE_READY
            // with playWhenReady FALSE and 90 s buffered, and after a source swap it sits in
            // STATE_IDLE with playWhenReady FALSE and an EMPTY buffer while the playlists themselves
            // load fine. Both look like the app froze.
            //
            // The gate is "no buffer at all" rather than "userPaused": with zero buffered bytes
            // nothing can be playing, so resuming cannot override a real pause. A user pause keeps
            // buffer in hand, so it is still respected.
            val noBuffer = (exoPlayer.bufferedPosition - exoPlayer.currentPosition) <= 0
            // Respect an explicit pause for a moment: give it 3 s before deciding it is a stall,
            // otherwise pressing OK at an empty buffer would be undone by the very next tick.
            val pausedLongEnough = !userPaused ||
                (System.currentTimeMillis() - lastUserPauseAt) > 3_000
            if (!exoPlayer.playWhenReady && exoPlayer.mediaItemCount > 0 &&
                (exoPlayer.playbackState == Player.STATE_IDLE || noBuffer) &&
                !autoResumed && pausedLongEnough
            ) {
                autoResumed = true
                android.util.Log.i(
                    "IvriirDiag",
                    "pstate auto-resume (state=${exoPlayer.playbackState} noBuffer=$noBuffer userPaused=$userPaused)",
                )
                exoPlayer.play()
            }
            // Re-arm once playback has actually started, so a later stall is recovered too.
            if (exoPlayer.playWhenReady && exoPlayer.isPlaying) autoResumed = false
            buffered = exoPlayer.bufferedPosition.coerceAtLeast(0)
            // Reactive contract release: only a REAL buffering episode while pinned drops the
            // floor. Happy-path playback keeps a one-track selection, so no queue reset.
            if (!hasPlayed && playerState == Player.STATE_READY && position > 0) hasPlayed = true
            if (contractPinActive) {
                pinStallTicks = if (hasPlayed && exoPlayer.playbackState == Player.STATE_BUFFERING) {
                    pinStallTicks + 1
                } else {
                    0
                }
                if (pinStallTicks >= 3) {
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                        .buildUpon()
                        .setMinVideoSize(0, 0)
                        .build()
                    contractPinActive = false
                    android.util.Log.i(
                        "IvriirDiag",
                        "contract pin released reactive buf=${exoPlayer.bufferedPosition - position}ms",
                    )
                }
            }
            warmPosMs.set(position)
            audioLang = currentAudioLanguage(exoPlayer)
            subsOn = currentSubtitlesOn(exoPlayer) || (localSubOn && activeLocalSub != null)
            val nowRend = PlaybackPolicy.standardRung(
                exoPlayer.videoFormat?.width,
                exoPlayer.videoFormat?.height,
            )
            applyTarget?.let { want ->
                // Equality, not >=: a DOWN-shift (2160 -> 720) satisfies rend >= want with the OLD
                // rung still decoding, so it reported 'done' in 36 ms and cleared the indicator
                // before anything changed (measured on AFTMM).
                if (nowRend != null && nowRend == want) {
                    if (applyLandedMs == 0L) {
                        applyLandedMs = System.currentTimeMillis()
                        android.util.Log.i(
                            "IvriirDiag",
                            "apply done want=$want rend=$nowRend dt=${applyLandedMs - applyStartMs}ms",
                        )
                    }
                    // Keep the footer line up briefly so a 400 ms switch is still readable.
                    if (System.currentTimeMillis() - applyLandedMs > 900) applyTarget = null
                } else if (System.currentTimeMillis() - applyStartMs > 12_000) {
                    android.util.Log.i("IvriirDiag", "apply timeout want=$want rend=$nowRend")
                    applyTarget = null
                }
            }
            if (switchClickMs > 0 && nowRend != activeHeight) {
                android.util.Log.i(
                    "IvriirDiag",
                    "switch rend from=${activeHeight ?: 0} to=${nowRend ?: 0} " +
                        "dt=${System.currentTimeMillis() - switchClickMs}ms " +
                        "buf=${exoPlayer.bufferedPosition - exoPlayer.currentPosition}ms",
                )
            }
            if (switchClickMs > 0 && prevPlaybackState == Player.STATE_BUFFERING &&
                exoPlayer.playbackState == Player.STATE_READY
            ) {
                android.util.Log.i(
                    "IvriirDiag",
                    "switch ready dt=${System.currentTimeMillis() - switchClickMs}ms rend=${nowRend ?: 0}",
                )
            }
            prevPlaybackState = exoPlayer.playbackState
            activeHeight = nowRend
            // The stall path releases the MIN floor so ABR can drop while the CDN is bad; nothing
            // used to put it back, so one dip left a pinned session on 720 for good (measured: a
            // 300 s run ended rend=1280x720 with the pin still 2160). Restore it when healthy.
            val pin = pinRung ?: 0
            // a restore forceResets the buffer; require the real link speed needed for this rung
            val needMbps = if (pin > 0) QualityMenuPolicy.requiredMbps(pin) else 0.0
            // Network estimate from ExoPlayer's meter (cache reads are correctly ignored there;
            // the old lastMbps was inflated to 100-1000 Mbps by local SwapCache hits). The meter
            // reports BITS PER SECOND, so convert to Mbps by 1_000_000 (not 1_000 — that compared
            // 4687 "Mbps" vs 18 and fired a pin restore on a 4.7 Mbps link, measured 2026-12-16).
            val netMbps = bwMeter.bitrateEstimate / 1_000_000.0
            // Restoring the floor IS a selection change: HlsSampleStreamWrapper sets forceReset and
            // clears mediaChunks, wiping the buffer. A 720p stream builds 20 s of buffer even on a
            // slow link, so require real headroom, cap the restores, and space them out.
            // Only pay the forceReset when ABR is still BELOW 1080. If it already recovered to
            // 1080/2160 by itself, re-imposing (1440,720) shrinks the track list 3 -> 2 and wipes
            // the buffer for zero benefit (ABR climbs 1080 -> 2160 on a segment boundary).
            if (pin >= 1080 && nowRend != null && nowRend < 1080 && nowRend < pin &&
                (buffered - position) > 20_000 && netMbps >= needMbps &&
                lastPinRestoreCount < 2 &&
                System.currentTimeMillis() - lastPinRestoreMs > 30_000
            ) {
                lastPinRestoreMs = System.currentTimeMillis()
                lastPinRestoreCount += 1
                val (fw, fh) = PlaybackPolicy.pinFloor(pin)
                val (cw, ch) = PlaybackPolicy.ceilingFor(pin)
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setMinVideoSize(fw, fh)
                    .setMaxVideoSize(cw, ch)
                    .setMaxVideoBitrate(Int.MAX_VALUE)
                    .build()
                contractPinActive = true
                android.util.Log.i(
                    "IvriirDiag",
                    "pin restore target=${pin}p rend=${nowRend}p net=${"%.2f".format(netMbps)}Mbps " +
                        "buf=${buffered - position}ms n=$lastPinRestoreCount",
                )
            }
            // NOTE: `currentQuality` is the PIN (null = Auto), never the decoded rung.
            // Overwriting it with ABR's current rung turned Auto into a pin (the rail then
            // highlighted 1080p as if chosen) and let a transient dip move the user's target.
            // Decoded state lives in `activeHeight`; the UI presents both.
            onProgress(
                position,
                duration,
                (buffered - position).coerceAtLeast(0),
                PlaybackDiagnostics.activeLoadAgeMs(exoPlayer),
                exoPlayer.playWhenReady && !userPaused,
            )
            kotlinx.coroutines.delay(500)
        }
    }

    // Cue overlay: side-loaded captions come from our local cache and are timed off the same
    // playhead. Ticker is 120 ms so captions land close to the frame without per-frame Compose
    // work; state only changes when the active cue text changes.
    LaunchedEffect(attemptKey, localSubOn, activeLocalSub?.url) {
        val sub = activeLocalSub
        if (!localSubOn || sub == null) {
            localCueText = null
            return@LaunchedEffect
        }
        while (true) {
            val txt = SubtitleStore.textAt(sub.cues, exoPlayer.currentPosition)
            if (txt != localCueText) localCueText = txt
            kotlinx.coroutines.delay(120)
        }
    }
    // Adopted standby players are built elsewhere; apply the same "local overlay owns captions"
    // state so embedded text tracks cannot double-render.
    LaunchedEffect(attemptKey) {
        if (localSubtitles.isNotEmpty() && localSubOn && (subtitlePref == null || subtitlePref?.off == true)) {
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }
    }

    // Auto-hide the OSD, but never while the D-pad is inside it or a menu is open.
    var interaction by remember { mutableStateOf(0) }
    // The OSD must hide on its own timer. It used to be gated on `activeNotice == null`, and a
    // stuck PREPARING phase (no timeout) pinned the controls on screen forever (measured on the
    // TV: 'PREPARING 2160P (4K)' stayed up after a committed switch).
    LaunchedEffect(showControls, interaction, menu, controlsActive) {
        // Keep the OSD up while a switch is in flight or its result is on screen. Hiding it after
        // 4 s made a 20 s mint look like the menu simply did nothing.
        // `controlsActive` used to block this: once the D-pad was on a pill, the OSD stayed up
        // forever (measured on the TV after a DOWN press). Focus returns to the video instead,
        // so the next key re-opens the OSD.
        if (showControls && menu == null && !debugOsd &&
            applyTarget == null && switchUi.value == null
        ) {
            kotlinx.coroutines.delay(4000)
            showControls = false
            controlsActive = false
            runCatching { focusRequester.requestFocus() }
        }
    }

    // The OSD's visibility is the thing being tuned, so it gets a logcat line: uiautomator
    // reads across a transition are unreliable on this box, and `osd show=` is exact.
    LaunchedEffect(showControls) {
        android.util.Log.i("IvriirDiag", "osd show=$showControls")
    }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    fun bump() {
        showControls = true
        interaction++
    }

    fun seekBy(deltaMs: Long) {
        val target = (exoPlayer.currentPosition + deltaMs).coerceIn(0, maxOf(duration, 0))
        exoPlayer.seekTo(target)
        bump()
    }

    /** OK on the video / on the first OSD pill. Decided on playWhenReady, not isPlaying: isPlaying
     *  is false while buffering, so one OK during a stall used to look like "playing" and PAUSE a
     *  stream that was already filling. */
    fun togglePlayPause() {
        if (exoPlayer.playWhenReady) {
            exoPlayer.pause(); userPaused = true
            lastUserPauseAt = System.currentTimeMillis()
        } else {
            exoPlayer.play(); userPaused = false
        }
        bump()
    }

    fun codecTagFor(codec: String, rung: Int): String = when {
        codec.contains("hvc1", true) || codec.contains("hev1", true) -> Str.codecHevcTag
        codec.contains("av01", true) -> Str.codecAv1Tag
        rung >= 2160 -> Str.codecAvcTag
        else -> ""
    }

    /**
     * Rebuild the quality picker from actual stream renditions + proven vidfast capabilities.
     * The saved preference/current pin is NEVER inserted into the rendition list: that produced
     * phantom 1080/4K rows and hid the 1080 upgrade row on vixsrc-only episodes.
     */
    fun rebuildQualityChoices() {
        val devCap = QualityMenuPolicy.deviceCapRung(
            DeviceCapabilities.supportsUhd24("video/avc") ||
                DeviceCapabilities.supportsUhd24("video/hevc"),
        )
        val nativeRungs = LinkedHashSet<Int>()
        val kbpsByRung = HashMap<Int, Int>()
        val codecByRung = HashMap<Int, String>()
        ladderVariants.forEach { v ->
            val rung = QualityMenuPolicy.normalizeRung(v.rung)
            if (rung > 0) {
                nativeRungs.add(rung)
                if (v.kbps > 0) kbpsByRung[rung] = v.kbps
                if (v.codecs.isNotBlank()) codecByRung[rung] = v.codecs
            }
        }
        parsedRenditionsState.forEach { r ->
            val rung = PlaybackPolicy.standardRung(r.width, r.height) ?: r.height
            if (rung > 0) {
                nativeRungs.add(rung)
                if (r.bitrateKbps > 0) kbpsByRung.putIfAbsent(rung, r.bitrateKbps)
                codecByRung[rung] = r.codecs
            }
        }
        for (group in exoPlayer.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                PlaybackPolicy.standardRung(f.width, f.height)?.let { nativeRungs.add(it) }
            }
        }
        val rows = QualityMenuPolicy.rows(
            streamRungs = nativeRungs,
            kbpsByRung = kbpsByRung,
            activeRung = activeHeight,
            currentPin = currentQuality,
            deviceCapRung = devCap,
            vidfastTopRung = vidfastTopRung,
            alreadyVidfast = alreadyVidfast,
        )
        val activeLabel = activeHeight?.let(::heightLabel)
        val menuLinkMbps = bwMeter.bitrateEstimate / 1_000_000.0
        qualityChoices = rows.map { spec ->
            val rung = spec.rung
            when {
                rung == null -> QualityChoice(
                    height = null,
                    label = Str.qualityAuto(activeLabel),
                    selected = spec.selected,
                )
                spec.switchViaVidfast -> QualityChoice(
                    height = rung,
                    label = QualityMenuPolicy.labelWithLinkHint(
                        if (rung >= 2160) Str.switchRow2160 else Str.switchRow1080,
                        rung,
                        menuLinkMbps,
                        kbpsByRung,
                    ),
                    selected = spec.selected,
                    vidfast = true,
                )
                else -> {
                    val codec = codecByRung[rung] ?: ""
                    val tag = codecTagFor(codec, rung)
                    val label = if (spec.kbps > 0) {
                        Str.qualityVariant(heightLabel(rung), tag, spec.kbps)
                    } else {
                        heightLabel(rung)
                    }
                    QualityChoice(
                        rung,
                        QualityMenuPolicy.labelWithLinkHint(label, rung, menuLinkMbps, kbpsByRung),
                        spec.selected,
                    )
                }
            }
        }
        val present = nativeRungs.map(QualityMenuPolicy::normalizeRung)
            .filter { it > 0 && it <= devCap }.distinct().sortedDescending()
        android.util.Log.i(
            "IvriirDiag",
            "qualitymenu present=$present vidfast=$alreadyVidfast " +
                "offers1080=${present.any { it >= 1080 }} cur=$currentQuality active=$activeHeight " +
                "vidfastTop=$vidfastTopRung labels=${qualityChoices.map { it.label }}",
        )
        menuIndex = qualityChoices.indexOfFirst { it.selected }.coerceAtLeast(0)
    }

    fun openQualityMenu() {
        subtitleChoices = emptyList()
        menu = PlayerMenu.Quality
        rebuildQualityChoices()
        bump()
        if (ladderVariants.isEmpty() && parsedRenditionsState.isEmpty()) {
            scope.launch {
                val parsed = withContext(Dispatchers.IO) {
                    EngineApi.renditions(hlsUrl, referer)
                }
                if (parsed.isNotEmpty()) {
                    parsedRenditionsState = parsed
                    if (menu == PlayerMenu.Quality) rebuildQualityChoices()
                }
            }
        }
    }
    fun openSubtitleMenu() {
        // Local side-loaded subtitle(s) first (cached cues rendered by the overlay), then any
        // text tracks the HLS source exposes in-manifest. Labels are language names + source
        // declared accessibility tags. "Off" is appended as the last row. Opens on the active
        // track (or Off), never blindly on row 0.
        val choices = ArrayList<SubtitleChoice>()
        localSubtitles.forEachIndexed { li, sub ->
            choices.add(
                SubtitleChoice(
                    groupIndex = -1,
                    trackIndex = li,
                    label = sub.label,
                    selected = localSubOn && activeLocalSub?.label == sub.label,
                    localIndex = li,
                ),
            )
        }
        val groups = exoPlayer.currentTracks.groups
        for ((g, group) in groups.withIndex()) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                choices.add(SubtitleChoice(g, i, trackLabel(f, text = true, index = i), group.isTrackSelected(i)))
            }
        }
        subtitleChoices = choices
        qualityChoices = emptyList()
        audioChoices = emptyList()
        menuIndex = choices.indexOfFirst { it.selected }.let { if (it >= 0) it else choices.size }
        menu = PlayerMenu.Subtitles
        android.util.Log.i(
            "IvriirDiag",
            "subsmenu n=${choices.size} on=${choices.any { it.selected }} menu=${choices.map { it.label }} " +
                "tracks=" + describeTracks(exoPlayer.currentTracks, C.TRACK_TYPE_TEXT),
        )
        bump()
    }

    fun openAudioMenu() {
        // Every audio track from the source; source-declared roles are surfaced as tags
        // (AD = audio description, COMMENTARY, DUB) so accessibility tracks are named, not hidden.
        val choices = ArrayList<AudioChoice>()
        val groups = exoPlayer.currentTracks.groups
        for ((g, group) in groups.withIndex()) {
            if (group.type != C.TRACK_TYPE_AUDIO) continue
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                choices.add(AudioChoice(g, i, trackLabel(f, text = false, index = i), group.isTrackSelected(i)))
            }
        }
        audioChoices = choices
        qualityChoices = emptyList()
        subtitleChoices = emptyList()
        menuIndex = choices.indexOfFirst { it.selected }.coerceAtLeast(0)
        menu = PlayerMenu.Audio
        android.util.Log.i(
            "IvriirDiag",
            "audiomenu n=${choices.size} menu=${choices.map { it.label }} " +
                "tracks=" + describeTracks(exoPlayer.currentTracks, C.TRACK_TYPE_AUDIO),
        )
        bump()
    }

    /** Selecting an option returns the D-pad to the video (OSD stays up for a few seconds). */
    fun closeMenus() {
        menu = null
        menuIndex = 0
        controlsActive = false
        bump()
    }
    /**
     * Pin the video rendition. "Auto" keeps the adaptive selector with the Fire TV safe 1080p
     * cap; a specific height constrains size AND bitrate to that rendition so the selector cannot
     * drift back up to a heavier one mid-playback.
     */
    /**
     * Apply a quality. For 1080p+ on a cold stream this first warms the rendition's segments at
     * the CDN edge (measured: cold origin pull 1.2-1.9 Mbps vs 100-200 Mbps when cached), so the
     * switch does not immediately stall and fall back. The OSD shows progress meanwhile.
     */
    fun applyQuality(height: Int?, warmFirst: Boolean = true) {
        // Already on vidfast: a 4K request is only impossible when THIS stream has no 2160
        // rendition. A vidfast 2160 source pinned down to 1080 must be able to climb back
        // (measured 2026-12-14, Bad Day on the TV: down to 1080 landed, up to 2160 did nothing
        // because this guard assumed vidfast == 1080). Check the stream's own tracks instead.
        val has2160Track = alreadyVidfast && exoPlayer.currentTracks.groups.any { group ->
            group.type == C.TRACK_TYPE_VIDEO && (0 until group.length).any { i ->
                val f = group.getTrackFormat(i)
                val rung = PlaybackPolicy.standardRung(f.width, f.height) ?: f.height
                qualityRung(rung) >= 2160
            }
        }
        if (height != null && height >= 2160 && alreadyVidfast &&
            (activeHeight ?: 0) < 2160 && !has2160Track
        ) {
            android.util.Log.i(
                "IvriirDiag",
                "applyQuality skipped: already vidfast at ${activeHeight}p, no 2160 track, asked=${height}p",
            )
            warming = "1080p is this source's maximum"
            closeMenus()
            return
        }
        // Warm only when the link actually needs it.
        //
        // The warm gate exists because a COLD origin serves ~1-2 Mbps, so switching straight to a
        // 4.7 Mbps rendition stalls. But it was applied unconditionally to every 1080p+ choice, so
        // a perfectly fast connection (measured 91-126 Mbps on Shawshank) still paid a 90 s warm
        // loop that could not finish and then silently dropped the switch.
        //
        // lastMbps is the throughput of the segment just fetched for the stream we are playing. If
        // it comfortably exceeds the target rendition, pin immediately: there is nothing to warm.
        // Use ExoPlayer's network estimate (cache reads excluded), not lastMbps which local
        // SwapCache hits inflated to hundreds of Mbps.
        val linkMbps = bwMeter.bitrateEstimate / 1_000_000.0
        val linkKnown = linkMbps > 0.0
        // With a measured link, the 45%-headroom sustainable rung is the gate. The old warm loop
        // required 2x the target bitrate (8.6 Mbps for 720p), so picking 720p on a 5.6 Mbps link
        // started a 20-segment full-body background warm that competed with playback. No warm is
        // needed once the link itself can carry the rung; only a too-slow link is refused.
        val fastEnough = if (linkKnown) true else PlaybackPolicy.fastEnoughFor(height, linkMbps)
        val tooCold = if (linkKnown && height != null) {
            linkMbps < QualityMenuPolicy.requiredMbps(height)
        } else PlaybackPolicy.tooColdFor(height, linkMbps)
        if (tooCold && height != null) {
            // Do NOT give up on the quality the user asked for. cinesrc is cold, but vidfast is a
            // DIFFERENT CDN - measured 96-150 Mbps there - so mint it pinned to the requested
            // height and swap while the current playback keeps running underneath.
            //
            // This replaced a message-and-return that left the viewer on 720p: measured on the cold
            // titles, Avatar Aang 1.39 Mbps and 12 Angry Men 2.11 Mbps both refused 1080p outright.
            // measured before this: the app had a working alternative and never tried it.
            if (onRescueAt != null && !rescueRequested && !alreadyVidfast) {
                // Cold cinesrc: hand the requested quality to the parent, which mints vidfast (a
                // DIFFERENT CDN) and swaps while this playback keeps running. Rescuing rather than
                // refusing is the whole point - measured: Avatar Aang 1.39 Mbps and 12 Angry Men
                // 2.11 Mbps both used to end on 720p with a message.
                rescueRequested = true
                onRescueAt(height!!)
            } else {
                val msg = QualityMenuPolicy.refusalMessage(height, linkMbps)
                warming = "origin only ${"%.1f".format(linkMbps)} Mbps - " +
                    "no alternative available"
                // A refused quality must say why (the footer banner shows FAILED messages briefly).
                switchUi.value = SwitchUi(heightLabel(height), SwitchPhase.FAILED, message = msg)
            }
            closeMenus()
            return
        }
        val needsWarm = warmFirst && height != null && height >= 1080 && !fastEnough
        if (needsWarm) {
            // Close the menu IMMEDIATELY, before the warm starts.
            //
            // The warm loop below can run for up to 90 s. Without closing first the quality menu
            // stayed on screen the whole time, so a second selection looked accepted (the row
            // highlighted) but was actually queued behind the first: measured in the sweep, where
            // choosing 1080p then 2160p left the user on 1080p's warm with the 4K row never
            // dispatched. Closing now makes the pending state visible and stops the double-select.
            closeMenus()
            scope.launch {
                warmJob.value?.cancel()                  // a new choice supersedes the old warm
                val job = currentCoroutineContext()[Job]
                warmJob.value = job
                val stored = ladderVariants.firstOrNull { it.rung == height }?.variantUrl
                val variant = stored ?: withContext(Dispatchers.IO) {
                    EngineApi.renditionUrl(hlsUrl, referer, height!!, extraHeaders)
                }
                if (variant != null) {
                    warming = "warming ${heightLabel(height)}"
                    warmVariant = variant            // starts the continuous loop
                    // Wait for real lead before switching, otherwise the switch lands on cold
                    // segments and stalls (measured: 11 rebuffers).
                    //
                    // BUT give up early when the warmer is clearly losing: on a cold origin
                    // (0.01-2.13 Mbps measured) it can never fill 12 segments ahead, and while it
                    // tries it competes with ExoPlayer for the same ~1 Mbps link — so the thing
                    // meant to help is what starves playback. Two consecutive 0-progress checks
                    // after 20 s mean it is not going to make it; stop, keep the current tier and
                    // say so, rather than burning 90 s and freezing the picture.
                    var waited = 0
                    var stalledWarms = 0
                    var lastAhead = -1
                    while (warmAhead.get() < promoteAt && waited < 90_000) {
                        kotlinx.coroutines.delay(500)
                        waited += 500
                        val ahead = warmAhead.get()
                        if (ahead <= lastAhead) stalledWarms++ else stalledWarms = 0
                        lastAhead = ahead
                        if (waited >= 20_000 && stalledWarms >= 8) {
                            warmVariant = null       // stop the loop: it is stealing the link
                            warming = "origin too slow for ${heightLabel(height)} - stopped warming"
                            return@launch
                        }
                    }
                    warming = null
                    // If the warm never reached the lead, say so and DO NOT pretend the switch
                    // happened. Measured: on a cold rendition (~1 Mbps origin) the target cannot
                    // reach 12 segments, so the loop ran the full 90 s and the OSD stayed on the
                    // old tier while the user's choice vanished. Pinning anyway is what produced 11
                    // rebuffers in the past; silently dropping it is what the sweep saw 15/15. The
                    // honest middle is to keep the current tier and tell the viewer why.
                    if (warmAhead.get() < promoteAt) {
                        // Do NOT persist the preference either: the tier was never applied, and a
                        // persisted 1080p/4K would cap the NEXT title at a rendition this link
                        // cannot sustain. The existing preference stays as it was.
                        warming = "${heightLabel(height!!)} not ready yet - staying on ${currentQuality?.let(::heightLabel) ?: "auto"}"
                        return@launch
                    }
                }
                applyQuality(height, warmFirst = false)
            }
            return
        }
        val params = exoPlayer.trackSelectionParameters.buildUpon()
        if (height == null) {
            // Auto = best available on this device, still capped by the measured link so returning
            // to Auto cannot reopen 1080/4K on a 5 Mbps TV link.
            val devCap = QualityMenuPolicy.deviceCapRung(
                DeviceCapabilities.supportsUhd24("video/avc") ||
                    DeviceCapabilities.supportsUhd24("video/hevc"),
            )
            val cap = if (linkKnown) QualityMenuPolicy.sustainableRung(linkMbps, devCap) else devCap
            val (cw, ch) = PlaybackPolicy.ceilingFor(cap)
            params.setMaxVideoSize(cw, ch)
                .setMinVideoSize(0, 0)
                .setMaxVideoBitrate(Int.MAX_VALUE)
        } else {
            // Pin the CEILING, not an exact size.
            //
            // This used to set min == max (setMinVideoSize(1920,1080)) to stop the ABR flapping.
            // That worked when a rendition's declared size matched its coded size, but cinesrc's
            // "1080p" variant decodes at ~1332x720 — the RESOLUTION in the master is 1920x1080
            // while the actual coded frame is smaller. A hard 1080 minimum therefore matched
            // NOTHING and the selector silently kept 720p: measured on Shawshank and Batman, both
            // with a fast network (83-130 Mbps), where 1080p "failed" 14/15 times.
            //
            // A small minimum keeps the intent (do not let the ABR drop to 480p mid-playback)
            // without demanding a size the stream cannot actually produce.
            params.setMaxVideoSize(height * 8 / 3, height)
                // A floor, not (0,0): the forceReset that a manual switch triggers re-selects
                // from scratch, and with no floor it re-opened at 720p (measured 3/3 on
                // AFTMM: 'switch rend ... to=720 ... switch ready rend=720' after asking 2160).
                // pinFloor is width-based (1440), so 720/480 are excluded but 1080 and 2160
                // stay selectable - the player lands at 1080 and climbs from there.
                .setMinVideoSize(
                    PlaybackPolicy.pinFloor(height).first,
                    PlaybackPolicy.pinFloor(height).second,
                )
                .setMaxVideoBitrate(Int.MAX_VALUE)
        }
        params.setForceLowestBitrate(false)
        if (height != null) {
            applyTarget = height
            applyStartMs = System.currentTimeMillis()
            showControls = true
            interaction++
            android.util.Log.i(
                "IvriirDiag",
                "apply ui target=$height from=${activeHeight ?: 0}",
            )
        }
        exoPlayer.trackSelectionParameters = params.build()
        currentQuality = height
        lastQualityChangeMs = System.currentTimeMillis()
        switchClickMs = System.currentTimeMillis()
        PlayerPrefs.setQuality(context, height)
        closeMenus()
    }

    // QA: exercise the SAME path the quality rail calls (applyQuality -> track selection /
    // stored variant URL), N ms in. adb cannot reliably open the rail, and the 1080 -> 2160
    // blackout has to be measured.
    LaunchedEffect(attemptKey) {
        if (qaQualityAfterMs > 0) {
            kotlinx.coroutines.delay(qaQualityAfterMs.toLong())
            android.util.Log.i("IvriirDiag", "qa quality switch to=2160 from=${activeHeight ?: 0}")
            applyQuality(2160, warmFirst = false)
        }
    }

    fun applySubtitle(choice: SubtitleChoice?) {
        val params = exoPlayer.trackSelectionParameters.buildUpon()
        if (choice == null) {
            localSubOn = false
            subtitlePref = SubtitlePref(off = true)
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else if (choice.localIndex >= 0) {
            val sub = localSubtitles.getOrNull(choice.localIndex)
            localSubOn = true
            if (sub != null) localSubLabel = sub.label
            // Overlay owns captions: keep embedded text tracks disabled across source switches.
            subtitlePref = SubtitlePref(off = true)
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            localSubOn = false
            val group = exoPlayer.currentTracks.groups[choice.groupIndex]
            val f = group.getTrackFormat(choice.trackIndex)
            // Remember enough to find this track again on another source: language + raw label +
            // the menu label/tags the user actually saw.
            subtitlePref = SubtitlePref(
                off = false,
                language = f.language,
                rawLabel = f.label,
                menuLabel = choice.label,
                tags = trackTags(f, true),
            )
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            // Media3 1.5 API: one override wins for a track type.
            params.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, choice.trackIndex))
        }
        exoPlayer.trackSelectionParameters = params.build()
        if (choice == null) {
            android.util.Log.i("IvriirDiag", "subs off")
        } else if (choice.localIndex >= 0) {
            android.util.Log.i("IvriirDiag", "subs select local label=${choice.label} index=${choice.localIndex}")
        } else {
            android.util.Log.i("IvriirDiag", "subs select label=${choice.label} group=${choice.groupIndex} track=${choice.trackIndex}")
        }
        closeMenus()
    }

    /** Select an audio track (the OSD's AUDIO pill opens this list). */
    fun applyAudio(choice: AudioChoice) {
        val params = exoPlayer.trackSelectionParameters.buildUpon()
        val group = exoPlayer.currentTracks.groups[choice.groupIndex]
        params.clearOverridesOfType(C.TRACK_TYPE_AUDIO)
        params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, choice.trackIndex))
        exoPlayer.trackSelectionParameters = params.build()
        android.util.Log.i("IvriirDiag", "audio select label=${choice.label} group=${choice.groupIndex} track=${choice.trackIndex}")
        closeMenus()
    }


    // The OK action is shared by the remote key handler and the accessibility onClick action on
    // the player surface (TalkBack's activate sends a click action, not a key event).
    fun onCenterAction() {
        val open = menu
        when {
            // The OK key doubles as the skip action while the measured recap or intro is
            // playing and the OSD is closed; it does not toggle pause.
            recapActive && open == null && !controlsActive -> recap?.let {
                android.util.Log.i("IvriirDiag", "skip-recap to=${it.endMs + 300}ms")
                exoPlayer.seekTo(it.endMs + 300)
                bump()
            }
            introActive && open == null && !controlsActive -> intro?.let {
                android.util.Log.i("IvriirDiag", "skip-intro to=${it.endMs + 300}ms")
                exoPlayer.seekTo(it.endMs + 300)
                bump()
            }
            playNext != null && open == null && !controlsActive -> {
                android.util.Log.i("IvriirDiag", "next-episode from=credits")
                playNext.invoke()
            }
            open == PlayerMenu.Quality ->
                qualityChoices.getOrNull(menuIndex)?.let { choice ->
                    // What the user actually picked. Without this, a rail OK that lands on the
                    // wrong row looks identical to a mint that silently no-ops.
                    android.util.Log.i(
                        "IvriirDiag",
                        "quality pick index=$menuIndex label=${choice.label} " +
                            "height=${choice.height} vidfast=${choice.vidfast}",
                    )
                    // A switch entry is not a rendition of this stream: it asks the parent to
                    // change the title's SOURCE and pin a height.
                    if (choice.vidfast) {
                        closeMenus()
                        onRequestVidfast(choice.height ?: 1080)
                    } else {
                        applyQuality(choice.height)
                    }
                }
            open == PlayerMenu.Subtitles ->
                if (menuIndex < subtitleChoices.size) {
                    applySubtitle(subtitleChoices[menuIndex])
                } else {
                    applySubtitle(null)  // "Off" row
                }
            open == PlayerMenu.Audio ->
                audioChoices.getOrNull(menuIndex)?.let { applyAudio(it) }
            controlsActive -> when (controlIndex) {
                0 -> togglePlayPause()
                1 -> seekBy(-10_000)
                2 -> seekBy(10_000)
                3 -> openSubtitleMenu()
                4 -> openAudioMenu()
                else -> openQualityMenu()
            }
            else -> togglePlayPause()
        }
    }

    // State summary shared by the player surface label (the focus stop when the OSD is hidden;
    // a polite live region so every state change is announced) and the OSD footer. The buffer
    // text is bucketed to healthy/low for TalkBack so it does not announce every second.
    val switchNow = switchUi.value
    val switchingNow = switchNow?.phase == SwitchPhase.SWITCHING ||
        switchNow?.phase == SwitchPhase.PREPARING
    val bufferingNow = !isPlaying && exoPlayer.playWhenReady
    val busyNow = switchingNow || applyTarget != null || bufferingNow
    val swTargetNow = switchNow?.target ?: ""
    val leadNow = when {
        switchingNow -> Str.switchingLead(
            when {
                swTargetNow.startsWith("2160p") -> "4K"
                swTargetNow.isNotEmpty() -> swTargetNow.substringBefore(" ").uppercase()
                else -> ""
            },
        )
        applyTarget != null -> {
            val h = applyTarget ?: 0
            Str.switchingLead(if (h == 2160) "4K" else heightLabel(h).uppercase())
        }
        bufferingNow -> Str.osdLoading
        isPlaying -> Str.osdPlaying
        else -> Str.osdPaused
    }
    val qualityNow = (activeHeight ?: currentQuality)?.let(::heightLabel)
    val aheadSecNow = ((buffered - position) / 1000).coerceAtLeast(0)
    val healthyNow = aheadSecNow >= 10
    val actionHintNow = when {
        controlsActive || menu != null ->
            if (exoPlayer.playWhenReady) Str.playerOkPause else Str.playerOkPlay
        recapActive -> Str.skipRecapA11y
        introActive -> Str.skipIntroA11y
        playNext != null -> Str.playerOkNext
        else -> if (exoPlayer.playWhenReady) Str.playerOkPause else Str.playerOkPlay
    }
    val playerA11yNow = Str.playerSurfaceA11y(
        title, subtitle, leadNow, qualityNow ?: Str.auto, diagBackend, healthyNow, actionHintNow,
    )

    // Full-bleed picture with the OSD drawn OVER it (page A "Bottom OSD"), not in a second row
    // that shrinks the video. The outer Box owns the remote key handler (preview phase, before
    // the OSD children); a transparent full-size clickable surface inside it is the single input
    // focus owner AND the accessible player control (TalkBack reads its state + activates OK).
    Box(
        modifier = Modifier
            .fillMaxSize()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) {
                        // Consume the key-UP of OK/ENTER too: the focused clickable surface would
                        // otherwise fire its onClick on release, calling onCenterAction twice
                        // (measured G7: the Quality menu opened and instantly picked its row).
                        return@onPreviewKeyEvent event.key == Key.DirectionCenter || event.key == Key.Enter
                    }
                    val open = menu
                    // TalkBack: the OSD pills and menu rows hold real COMPOSE focus, so arrows
                    // must reach the focused control (pills walk through PlayerTransportRow's
                    // row handler, menu rows through Compose focus traversal). Earlier this
                    // handler consumed RIGHT/LEFT and only moved the visual controlIndex while
                    // TalkBack's focus stayed on pill 0 (measured G7 gk104).
                    if (talkBackOn && (controlsActive || open != null) &&
                        (event.key == Key.DirectionLeft || event.key == Key.DirectionRight ||
                            event.key == Key.DirectionUp || event.key == Key.DirectionDown)
                    ) {
                        return@onPreviewKeyEvent false
                    }
                    when (event.key) {
                        Key.DirectionCenter, Key.Enter -> {
                            onCenterAction()
                            true
                        }
                        Key.DirectionLeft -> {
                            when {
                                open != null -> true
                                controlsActive -> { controlIndex = (controlIndex - 1).coerceIn(0, 5); true }
                                else -> { seekBy(-10_000); true }
                            }
                        }
                        Key.DirectionRight -> {
                            when {
                                open != null -> true
                                controlsActive -> { controlIndex = (controlIndex + 1).coerceIn(0, 5); true }
                                else -> { seekBy(10_000); true }
                            }
                        }
                        Key.DirectionDown -> {
                            when {
                                // The credits card owns the screen; do not reopen the OSD over it.
                                playNext != null -> true
                                open == PlayerMenu.Quality -> {
                                    menuIndex = (menuIndex + 1).coerceAtMost(qualityChoices.lastIndex.coerceAtLeast(0))
                                    true
                                }
                                open == PlayerMenu.Subtitles -> {
                                    // Last row is always "Off".
                                    menuIndex = (menuIndex + 1).coerceAtMost(subtitleChoices.size)
                                    true
                                }
                                open == PlayerMenu.Audio -> {
                                    menuIndex = (menuIndex + 1).coerceAtMost(audioChoices.lastIndex.coerceAtLeast(0))
                                    true
                                }
                                controlsActive -> true
                                else -> {
                                    // Enter the OSD from the video.
                                    showControls = true
                                    interaction++
                                    controlsActive = true
                                    controlIndex = 0
                                    true
                                }
                            }
                        }
                        Key.DirectionUp -> {
                            when {
                                open == PlayerMenu.Quality ->
                                    menuIndex = (menuIndex - 1).coerceAtLeast(0)
                                open == PlayerMenu.Subtitles ->
                                    menuIndex = (menuIndex - 1).coerceAtLeast(0)
                                open == PlayerMenu.Audio ->
                                    menuIndex = (menuIndex - 1).coerceAtLeast(0)
                                controlsActive -> controlsActive = false
                                else -> Unit
                            }
                            bump()
                            true
                        }
                        Key.MediaPlayPause -> {
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            true
                        }
                        else -> { bump(); false }
                    }
                },
    ) {
            // Primary (A) surface. A SurfaceView is used directly rather than a PlayerView so the
            // coordinator can PixelCopy from it, and so a standby player can sit in front of it
            // with its own z-order instead of relying on View.alpha (which does not composite a
            // SurfaceView - an "invisible" SurfaceView still punches through).
            //
            // A is only re-keyed when the attempt changes, and a standby commit adopts its player
            // without changing the key, so a normal standby swap never tears this view down.
            // Primary (A). PlayerView, not a bare SurfaceView: it owns the aspect handling (a bare
            // SurfaceView stretched the picture into a 242 px band). PixelCopy targets its
            // underlying video SurfaceView.
            key(attemptKey) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            (videoSurfaceView as? android.view.SurfaceView)?.let { onSurface(it) }
                        }
                    },
                    update = { view ->
                        // Detach the primary while the standby overlay owns B, otherwise two views
                        // both attach to the one player and the picture goes black.
                        view.player = if (standbyVisible) null else exoPlayer
                    },
                )
            }
            // Standby (B) overlay. A PlayerView (it handles its own surface/aspect); alpha 0 until B
            // renders so it never shows a black rectangle over the playing picture.
            //
            // alpha, not INVISIBLE: an INVISIBLE SurfaceView never gets its surface created, so B
            // could never render its first frame (measured: state=READY, firstFrame never fired,
            // 20 s timeout -> fallback every time).
            val b = standbyPlayer
            if (b != null) {
                // matchParentSize (inside a Box) is what forces the AndroidView to the parent's size.
                // A plain fillMaxSize here let it measure to the content, which came out 242 px tall
                // (the overlay picture rendered as a small strip).
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                    AndroidView(
                        modifier = Modifier.matchParentSize(),
                        factory = { ctx ->
                        // AndroidView gives wrap-content, which let the overlay render small.
                        // Host the PlayerView in a MATCH_PARENT FrameLayout so it fills exactly
                        // like the primary does.
                        android.widget.FrameLayout(ctx).apply {
                            layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            alpha = 0f
                            val pv = PlayerView(ctx).apply {
                                useController = false
                                layoutParams = android.widget.FrameLayout.LayoutParams(
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                (videoSurfaceView as? android.view.SurfaceView)?.setZOrderMediaOverlay(true)
                                player = b
                            }
                            addView(pv)
                        }
                    },
                    update = { view ->
                        view.alpha = if (standbyVisible) 1f else 0f
                        (view as? android.widget.FrameLayout)
                            ?.getChildAt(0)?.let { c ->
                                val pv = c as? PlayerView
                                if (pv != null && pv.player !== b) pv.player = b
                            }
                    },
                )
                }
            }
            // Held frame for the PixelCopy path, over everything.
            heldFrame?.let { bmp ->
                androidx.compose.foundation.Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        // The accessible player surface + live region sit AFTER the picture AndroidViews in the
        // Box: Compose accessibility hides semantics nodes that are drawn behind an AndroidView,
        // so when the OSD is hidden these MUST be above PlayerView (measured G7: the overlay did
        // not appear in uiautomator until moved here). They are below the OSD in z-order, and the
        // overlay is a sibling of the OSD so its clearAndSetSemantics cannot hide the pills.
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(focusRequester)
                .clickable(onClick = { onCenterAction() })
                .sgClearA11y(playerA11yNow, click = { onCenterAction() }),
        )
        // ONE polite live region for the player: state transitions (loading / playing / paused /
        // switching), the measured skip prompt and the credits card are announced once, without
        // stealing input focus or announcing every buffer second.
        val liveNow = when {
            !showControls && playNext != null -> Str.playerOkNext
            !showControls && recapActive -> Str.skipRecapA11y
            !showControls && introActive -> Str.skipIntroA11y
            else -> "$leadNow. ${qualityNow ?: Str.auto}, $diagBackend, buffer " +
                "${if (healthyNow) "healthy" else "low"}."
        }
        Box(Modifier.size(1.dp).sgLive(liveNow))

        // ---- OSD: Signal Guide page A "Bottom OSD" ----
        // Lower third over the full-frame picture: title/episode, scrubber, transport pills,
        // status + hint. Over-video text is light on dark in both themes (never inverted).
        if (showControls) {
            // Scrim: clear at the top, near-black at the bottom. Keeps the lower third readable
            // on a bright frame without dimming the whole picture.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0.42f to Color.Transparent,
                        0.70f to Color(0x99040806),
                        1f to Color(0xE6040806),
                    ),
                ),
            )
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(start = 28.dp, end = 28.dp, top = 18.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                // Switch/warm feedback is DELIBERATELY not drawn here any more: a committed
                // switch left 'PREPARING 2160P (4K)' on screen and (with the old hide gate) kept
                // the whole OSD from hiding. It is still fully debuggable - `switch ui phase=`,
                // `switch rend`, `switch ready` and `swap trigger=` all land in `IvriirDiag`.
                // Only FAILED switch messages are drawn (self-clearing after 8 s). A refused
                // quality must explain itself ("4K needs ~29 Mbps - link 5.1 Mbps"); PREPARING/
                // READY banners used to stay up and block OSD auto-hide, so those stay hidden.
                val banner: SwitchUi? = switchUi.value?.takeIf {
                    it.phase == SwitchPhase.FAILED && !it.message.isNullOrBlank()
                }
                banner?.let { ui ->
                    Row(
                        Modifier.fillMaxWidth()
                            .background(Color(0xB30A0E0C))
                            .border(1.dp, if (ui.phase == SwitchPhase.FAILED) SG.amber else Color(0x47FFFFFF))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(7.dp).background(
                                if (ui.phase == SwitchPhase.FAILED) SG.amber else SG.signal,
                                CircleShape,
                            ),
                        )
                        Spacer(Modifier.width(8.dp))
                        SgLabel(
                            when (ui.phase) {
                                SwitchPhase.SWITCHING -> "${Str.osdSwitchingTo} ${ui.target.uppercase()}"
                                SwitchPhase.PREPARING -> "${Str.osdPreparing} ${ui.target.uppercase()}"
                                SwitchPhase.READY -> "${ui.target.uppercase()} ${Str.osdSourceActive}"
                                SwitchPhase.FAILED -> (ui.message ?: Str.switchFailedFor(ui.target)).uppercase()
                            },
                            color = if (ui.phase == SwitchPhase.FAILED) SG.amber else SG.signal,
                            size = ST.meta,
                        )
                        Spacer(Modifier.weight(1f))
                        when {
                            ui.phase == SwitchPhase.PREPARING && ui.progress != null -> {
                                Box(Modifier.width(140.dp).height(4.dp).background(Color(0x47FFFFFF))) {
                                    Box(
                                        Modifier.fillMaxWidth(ui.progress.coerceIn(0f, 1f))
                                            .height(4.dp).background(SG.signal),
                                    )
                                }
                            }
                            ui.phase == SwitchPhase.SWITCHING ->
                                SgLabel(Str.osdResolving, color = Color(0xFF93A89B), size = ST.micro)
                            else -> Unit
                        }
                    }
                }

                // Menu rail (quality / subtitles / audio) above the transport row.
                menu?.let { open ->
                    VideoMenuPanel(
                        open = open,
                        fontScale = fontScale,
                        menuListState = menuListState,
                        qualityChoices = qualityChoices,
                        subtitleChoices = subtitleChoices,
                        audioChoices = audioChoices,
                        subsOn = subsOn,
                        menuIndex = menuIndex,
                        talkBackOn = talkBackOn,
                        menuRowFocus = menuRowFocus,
                        onRowFocus = { menuIndex = it },
                        onQualityPick = { choice ->
                            if (choice.vidfast) onRequestVidfast(choice.height ?: 1080)
                            else applyQuality(choice.height)
                        },
                        onSubtitlePick = { choice -> applySubtitle(choice) },
                        onAudioPick = { choice -> applyAudio(choice) },
                    )
                }

                // Title + episode line: the one place the picture names itself.
                Column {
                    Text(
                        title,
                        color = Color.White,
                        fontSize = ST.title.sp,
                        letterSpacing = (-0.4).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    SgLabel(
                        subtitle,
                        color = Color(0xFFB9D3C6),
                        size = ST.micro,
                    )
                }

                // Scrubber: buffered-but-unplayed is dim, the played span is signal.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SgLabel(fmt(position), color = Color(0xFFE7EFE9), size = ST.micro)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f).height(3.dp).background(Color(0x47FFFFFF))) {
                        val played = if (duration > 0) (position.toFloat() / duration) else 0f
                        val ahead = if (duration > 0) (buffered.toFloat() / duration) else 0f
                        Box(
                            Modifier.fillMaxWidth(ahead.coerceIn(0f, 1f)).height(3.dp)
                                .background(Color(0x663DDC84)),
                        )
                        Box(
                            Modifier.fillMaxWidth(played.coerceIn(0f, 1f)).height(3.dp)
                                .background(SG.signal),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    SgLabel(fmt(duration), color = Color(0xFFE7EFE9), size = ST.micro)
                }

                // Transport row: six bordered pills, D-pad walks left/right, OK activates. Each
                // pill carries its own accessibility label + state (TalkBack focus stops).
                // Extracted to PlayerTransportRow to keep NativePlayer under the ART verifier's
                // register limit (measured gk100: VerifyError on API 28 when pills lived inline).
                PlayerTransportRow(
                    pills = listOf(
                        PillSpec(
                            if (exoPlayer.playWhenReady) Str.pausePill else Str.playPillLabel,
                            Str.pauseA11y(!exoPlayer.playWhenReady),
                        ) { togglePlayPause() },
                        PillSpec(Str.back10, Str.back10A11y) { seekBy(-10_000) },
                        PillSpec(Str.fwd10, Str.fwd10A11y) { seekBy(10_000) },
                        PillSpec(Str.subtitlesPillLabel(subsOn), Str.subtitlesA11y(subsOn)) { openSubtitleMenu() },
                        PillSpec(Str.audioPillLabel(audioLang), Str.audioA11y(audioLang)) { openAudioMenu() },
                        // The pill names what is DECODING, not the saved preference: on a 1080p
                        // device the saved 2160 preference read "QUALITY 2160p (4K)" over a 1080p
                        // picture (measured emulator 2026-12-11). The footer still shows the
                        // preference separately.
                        PillSpec(Str.qualityPillLabel(qualityNow), Str.qualityA11y(qualityNow)) { openQualityMenu() },
                    ),
                    controlsActive = controlsActive,
                    controlIndex = controlIndex,
                    talkBackOn = talkBackOn,
                    pillFocus = pillFocus,
                    onPillFocus = { if (talkBackOn) controlIndex = it },
                    onExitRow = { controlsActive = false; bump() },
                    onInteract = { bump() },
                )

                // Footer: live status on the left, the remote legend on the right. ONE line in every
                // state: the status is weighted and single-line with ellipsis (it used to wrap when
                // the switch phase text grew), and the switch state is a fixed-width spinner + a
                // short word instead of animated dots that changed the text length every 350 ms
                // (measured 2026-12-14: the footer flipped between one and two lines while switching).
                // FlowRow + SpaceBetween: one line at normal scale (status left, legend right);
                // at large system fonts the legend wraps under the status instead of squeezing
                // the live status into an ellipsis that dropped "BUF HEALTHY" (measured G7
                // font_scale 2.0).
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (busyNow) {
                            SgSpinner(size = 9, color = SG.signal)
                        } else {
                            Box(Modifier.size(7.dp).background(SG.signal, CircleShape).sgDecorative())
                        }
                        Spacer(Modifier.width(7.dp))
                        SgLabel(
                            // Visible tokens are uppercase (PLAYING · 1080P · VIDFAST-DIRECT ·
                            // BUF HEALTHY); TalkBack reads the cleaner sentence in sgA11yText.
                            Str.osdFooterVisible(
                                leadNow,
                                (qualityNow ?: Str.auto).uppercase(),
                                diagBackend.uppercase(),
                                aheadSecNow,
                            ),
                            color = Color(0xFFE7EFE9),
                            size = ST.micro,
                            modifier = Modifier.sgA11yText(
                                Str.osdFooterA11y(
                                    leadNow,
                                    qualityNow ?: Str.auto,
                                    diagBackend,
                                    healthyNow,
                                ),
                            ),
                            maxLines = 1,
                        )
                    }
                    SgLabel(
                        Str.osdLegend,
                        color = Color(0xFF93A89B),
                        size = ST.micro,
                        maxLines = 1,
                        modifier = Modifier.sgDecorative(),
                    )
                }
            }
        }
        // Screen-level Skip Recap / Skip Intro: visible whenever the measured window is live,
        // independently of the OSD. It sits above the OSD when the controls are open and at the
        // lower-right when they are hidden. OK on the video skips while the OSD is hidden; while a
        // menu panel is open OK selects menu rows instead, so the popup hides then (it also shared
        // the same bottom-right corner as the menu panel and overlapped it — measured 2026-12-15).
        if ((recapActive || introActive) && menu == null) {
            Box(
                Modifier.align(Alignment.BottomEnd)
                    // At large text scale the OSD is ~280 dp tall; lift the skip prompt clear of it.
                    .padding(
                        end = 28.dp,
                        bottom = if (showControls) {
                            if (fontScale > 1.25f) 330.dp else 176.dp
                        } else 28.dp,
                    )
                    .background(Color(0xE60A0E0C))
                    .border(1.dp, SG.signal)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Column {
                    SgLabel(if (recapActive) Str.skipRecap else Str.skipIntro, color = SG.signal, size = ST.meta)
                    if (!showControls) SgLabel(Str.ok, color = SG.muted, size = ST.micro)
                }
            }
        }
        // QA mode is explicit on screen: a run that pins the OSD must be distinguishable from
        // normal viewing. Normal launches clear the flag (onCreate), so this badge only appears
        // when the harness (or a deliberate debug launch) asked for it.
        if (debugOsd) {
            Box(
                Modifier.align(Alignment.TopStart)
                    .padding(28.dp)
                    .background(Color(0xE60A0E0C))
                    .border(1.dp, SG.amber)
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            ) {
                Column(Modifier.sgDecorative()) {
                    SgLabel(Str.qaOsdPinned, color = SG.amber, size = ST.micro)
                    val osd = DebugOsdPolicy.texts(
                        initialLinkMbps = initialLinkMbps,
                        ceilingRung = ceilingRung,
                        pinRung = pinRung,
                        pinTooSlow = pinTooSlow,
                        activeHeight = activeHeight,
                        backend = diagBackend,
                        aheadSec = aheadSecNow,
                    )
                    SgLabel(osd.linkLine, color = SG.ink, size = ST.micro)
                    SgLabel(osd.activeLine, color = SG.signal, size = ST.micro)
                    // Static advice moved off the footer so the live status never competes with it.
                    SgLabel(Str.qaRebufferHint, color = SG.muted, size = ST.micro)
                }
            }
        }
        // Side-loaded subtitles: locally cached VTT cues rendered over the picture. Drawn AFTER
        // the OSD scrim so they stay bright when controls are up; bottom padding clears the OSD
        // (or an open menu) instead of letting the scrim dim or the pills cover the cue.
        val cueText = if (localSubOn) localCueText else null
        if (!cueText.isNullOrBlank()) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(horizontal = 56.dp)
                    .padding(
                        bottom = when {
                            menu != null -> 260.dp
                            showControls -> 150.dp
                            else -> 44.dp
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    cueText,
                    color = Color.White,
                    fontSize = 22.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    style = TextStyle(shadow = Shadow(Color.Black, Offset(0f, 2f), 6f)),
                    modifier = Modifier
                        .background(Color(0xB3040806), RoundedCornerShape(4.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }

    // BACK closes an open menu, then leaves the OSD, then (via PlayerScreen's handler) exits.
    BackHandler(enabled = menu != null) { closeMenus() }
    BackHandler(enabled = menu == null && controlsActive) {
        controlsActive = false
        bump()
    }
}

/** One OSD transport pill: visible label, spoken description and its action. */
private data class PillSpec(
    val label: String,
    val description: String,
    val onClick: () -> Unit,
)

/**
 * The OSD transport row: six pills in a FlowRow (wraps at large system fonts). Extracted from
 * NativePlayer so the composable stays within the ART method verifier's register budget
 * (measured G7 gk100: VerifyError on API 28 when this block was inlined).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlayerTransportRow(
    pills: List<PillSpec>,
    controlsActive: Boolean,
    controlIndex: Int,
    talkBackOn: Boolean,
    pillFocus: List<FocusRequester>,
    onPillFocus: (Int) -> Unit,
    onExitRow: () -> Unit,
    onInteract: () -> Unit,
) {
    fun moveTo(n: Int, key: String) {
        val target = n.coerceIn(0, pills.lastIndex)
        val res = runCatching { pillFocus[target].requestFocus() }
        android.util.Log.i(
            "IvriirDiag",
            "tb pill $key from=$controlIndex to=$target ok=${res.isSuccess} err=${res.exceptionOrNull()?.message}",
        )
        onPillFocus(target)
        onInteract()
    }
    FlowRow(
        // TalkBack path only: the pills hold REAL Compose focus, and geometry-based focus
        // search from a pill picked the full-screen surface behind it (measured G7: RIGHT from
        // PLAY jumped back to the video node). Handle LEFT/RIGHT/UP on the row so the remote
        // walks pill 0..5 and UP returns to the video; normal viewing never reaches this
        // handler because the surface owns focus there.
        modifier = Modifier.onPreviewKeyEvent { event ->
            if (!talkBackOn || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (event.key) {
                Key.DirectionRight -> { moveTo(controlIndex + 1, "right"); true }
                Key.DirectionLeft -> { moveTo(controlIndex - 1, "left"); true }
                Key.DirectionUp -> { onExitRow(); true }
                Key.DirectionDown -> true
                else -> false
            }
        },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        pills.forEachIndexed { i, pill ->
            OnVideoPill(
                pill.label,
                description = pill.description,
                focused = controlsActive && controlIndex == i,
                modifier = Modifier.focusRequester(pillFocus[i.coerceIn(0, pillFocus.lastIndex)]),
                onFocusChanged = {
                    if (it && talkBackOn) {
                        android.util.Log.i("IvriirDiag", "tb pill focus index=$i")
                        onPillFocus(i)
                    }
                },
            ) { pill.onClick() }
        }
    }
}

/**
 * The OSD option panel (quality / subtitles / audio): right-aligned list above the transport
 * row. Rows are focusable controls; under TalkBack each row is a real Compose focus target so
 * the accessibility focus (and spoken label) follows the highlighted row.
 */
@Composable
private fun VideoMenuPanel(
    open: PlayerMenu,
    fontScale: Float,
    menuListState: LazyListState,
    qualityChoices: List<QualityChoice>,
    subtitleChoices: List<SubtitleChoice>,
    audioChoices: List<AudioChoice>,
    subsOn: Boolean,
    menuIndex: Int,
    talkBackOn: Boolean,
    menuRowFocus: MutableMap<Int, FocusRequester>,
    onRowFocus: (Int) -> Unit,
    onQualityPick: (QualityChoice) -> Unit,
    onSubtitlePick: (SubtitleChoice?) -> Unit,
    onAudioPick: (AudioChoice) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Column(
            // Wider at large system fonts so a row like "1080p (6062 kbps)" stays on one line
            // instead of wrapping and pushing the menu off-screen. 460 dp keeps
            // "2160P (4K) AVC (15957 KBPS)" on one line, so the whole OSD (menu + footer legend)
            // stays inside 1080 px (measured G7 font_scale 2.0).
            Modifier.width(if (fontScale > 1.25f) 460.dp else 300.dp)
                .background(Color(0xF20A0E0C))
                .border(1.dp, Color(0x47FFFFFF))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            SgLabel(
                when (open) {
                    PlayerMenu.Quality -> Str.osdQuality
                    PlayerMenu.Subtitles -> Str.osdSubtitles
                    PlayerMenu.Audio -> Str.osdAudio
                },
                color = SG.signal,
                size = 9,
            )
            Spacer(Modifier.height(6.dp))
            LazyColumn(
                state = menuListState,
                modifier = Modifier.heightIn(max = if (fontScale > 1.25f) 300.dp else 240.dp),
            ) {
                if (open == PlayerMenu.Quality) {
                    itemsIndexed(qualityChoices) { index, choice ->
                        OnVideoMenuRow(
                            label = choice.label,
                            selected = choice.selected,
                            highlighted = menuIndex == index,
                            modifier = Modifier.focusRequester(
                                menuRowFocus.getOrPut(index) { FocusRequester() },
                            ),
                            onFocusChanged = { if (it && talkBackOn) onRowFocus(index) },
                        ) { onQualityPick(choice) }
                    }
                } else if (open == PlayerMenu.Subtitles) {
                    itemsIndexed(subtitleChoices) { index, choice ->
                        OnVideoMenuRow(
                            label = choice.label,
                            selected = choice.selected,
                            highlighted = menuIndex == index,
                            modifier = Modifier.focusRequester(
                                menuRowFocus.getOrPut(index) { FocusRequester() },
                            ),
                            onFocusChanged = { if (it && talkBackOn) onRowFocus(index) },
                        ) { onSubtitlePick(choice) }
                    }
                    item {
                        val offIndex = subtitleChoices.size
                        OnVideoMenuRow(
                            label = Str.off,
                            selected = !subsOn,
                            highlighted = menuIndex == offIndex,
                            modifier = Modifier.focusRequester(
                                menuRowFocus.getOrPut(offIndex) { FocusRequester() },
                            ),
                            onFocusChanged = { if (it && talkBackOn) onRowFocus(offIndex) },
                        ) { onSubtitlePick(null) }
                    }
                } else {
                    itemsIndexed(audioChoices) { index, choice ->
                        OnVideoMenuRow(
                            label = choice.label,
                            selected = choice.selected,
                            highlighted = menuIndex == index,
                            modifier = Modifier.focusRequester(
                                menuRowFocus.getOrPut(index) { FocusRequester() },
                            ),
                            onFocusChanged = { if (it && talkBackOn) onRowFocus(index) },
                        ) { onAudioPick(choice) }
                    }
                }
            }
        }
    }
}

/**
 * One transport pill on the player's lower third: hairline border, signal when D-pad-focused.
 * [label] is the visible text (uppercased here so every pill follows the mono label voice);
 * [description] is the spoken label TalkBack reads for this focus stop.
 */
@Composable
private fun OnVideoPill(
    label: String,
    focused: Boolean = false,
    description: String = spokenLabel(label),
    modifier: Modifier = Modifier,
    onFocusChanged: (Boolean) -> Unit = {},
    onClick: () -> Unit,
) {
    Box(
        Modifier.heightIn(min = ST.controlSmall)
            .then(modifier)
            .onFocusChanged { onFocusChanged(it.isFocused) }
            .background(if (focused) SG.signal else Color(0x990A0E0C))
            .border(1.dp, if (focused) SG.signal else Color(0x47FFFFFF))
            .clickable(onClick = onClick)
            .sgClearA11y(description, click = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        SgLabel(label.uppercase(), color = if (focused) SG.signalInk else Color(0xFFEEF5F0), size = ST.label)
    }
}

/** One row in the player's menu rail: signal marker on the current choice. */
@Composable
private fun OnVideoMenuRow(
    label: String,
    selected: Boolean,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onFocusChanged: (Boolean) -> Unit = {},
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(modifier)
            .onFocusChanged { onFocusChanged(it.isFocused) }
            // Custom focusable + preview-key (not .clickable): the focusable node keeps the
            // visible label as a Text child (QA reads `text="Auto ..."` rows) while its own
            // content-desc + onClick action give TalkBack one clean labelled control.
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionCenter || event.key == Key.Enter)
                ) {
                    onClick()
                    true
                } else {
                    false
                }
            }
            .sgA11y(Str.menuRowA11y(label), selectedState = selected, click = onClick)
            .background(if (highlighted) Color(0x333DDC84) else Color.Transparent)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.width(2.dp).height(14.dp)
                .background(if (highlighted) SG.signal else Color.Transparent)
                .sgDecorative(),
        )
        Spacer(Modifier.width(8.dp))
        SgLabel(
            // Visible menu rows use the uppercase label voice; the log keeps the original
            // label (QA parses `qualitymenu labels=` / `quality pick label=`).
            label.uppercase(),
            color = if (highlighted) SG.signal else Color(0xFFE7EFE9),
            size = 10,
            modifier = Modifier.weight(1f),
        )
        if (selected) SgLabel("\u25cf", color = SG.signal, size = 9, modifier = Modifier.sgDecorative())
    }
}

/**
 * Build the MediaItem for the HLS stream only.
 *
 * Side-loaded subtitles are deliberately NOT attached via SubtitleConfiguration: Media3 1.5.1
 * merges them into the HLS MediaPeriod (MergingMediaPeriod.isLoading blocks the next video segment
 * until the subtitle load finishes, even for a local file, and the slow transfer collapses the
 * bandwidth meter). The player renders our locally cached cues in a Compose overlay instead.
 */
private fun buildMediaItem(hlsUrl: String, mimeType: String? = null): MediaItem {
    val builder = MediaItem.Builder().setUri(hlsUrl)
    if (mimeType != null) builder.setMimeType(mimeType)
    return builder.build()
}

private fun fmt(ms: Long): String {
    if (ms <= 0) return "--:--"
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/**
 * Human language name for an ISO code: "en" → "ENGLISH", "pt-BR" → "PORTUGUESE".
 * Empty when the track declares no usable language ("und"/empty).
 */
private fun trackLanguageName(lang: String?): String {
    val code = lang?.trim().orEmpty()
    if (code.isEmpty() || code.equals("und", true)) return ""
    return try {
        val loc = java.util.Locale.forLanguageTag(code.replace('_', '-'))
        val name = loc.getDisplayLanguage(java.util.Locale.ENGLISH)
        if (name.isBlank()) code.uppercase(java.util.Locale.ROOT) else name.uppercase(java.util.Locale.ROOT)
    } catch (_: Exception) {
        code.uppercase(java.util.Locale.ROOT)
    }
}

/**
 * Accessibility / semantic tags the SOURCE declared on a track. HLS CHARACTERISTICS map to
 * Media3 roleFlags (public.accessibility.describes-video → ROLE_FLAG_DESCRIBES_VIDEO, etc.), so
 * these tags are measured from the manifest, never guessed from a track title.
 */
private fun trackTags(f: androidx.media3.common.Format, text: Boolean): String {
    val tags = ArrayList<String>()
    val rf = f.roleFlags
    if (rf and C.ROLE_FLAG_DESCRIBES_VIDEO != 0) tags.add("AD")
    if (rf and C.ROLE_FLAG_COMMENTARY != 0) tags.add("COMMENTARY")
    if (rf and C.ROLE_FLAG_DUB != 0) tags.add("DUB")
    // Side-loaded engine subtitles (and any default-flagged source track) carry SELECTION_FLAG_DEFAULT.
    // Tagging it tells the two bare "ENGLISH" rows apart: the in-manifest English track vs the
    // default side-loaded English track (measured: vixsrc master exposed Italian [Forced], Italian,
    // English, English [CC] plus the engine's default English).
    if (f.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0) tags.add("DEFAULT")
    if (text) {
        val sdh = (rf and C.ROLE_FLAG_TRANSCRIBES_DIALOG != 0) ||
            (rf and C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND != 0)
        if (sdh) tags.add("SDH")
        if ((rf and C.ROLE_FLAG_CAPTION != 0) && !sdh) tags.add("CC")
        if ((f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) || (rf and C.ROLE_FLAG_SIGN != 0)) {
            tags.add("FORCED")
        }
    }
    return tags.joinToString(" \u00b7 ")
}

/** One readable mono label for a source track: language, extra source label, declared tags. */
private fun trackLabel(f: androidx.media3.common.Format, text: Boolean, index: Int): String {
    val lang = trackLanguageName(f.language)
    val raw = f.label?.trim().orEmpty()
    val rawUpper = raw.uppercase(java.util.Locale.ROOT)
    val langCode = f.language?.trim()?.uppercase(java.util.Locale.ROOT).orEmpty()
    val base = when {
        lang.isEmpty() && rawUpper.isEmpty() -> "TRACK ${index + 1}"
        lang.isEmpty() -> rawUpper
        rawUpper.isEmpty() || rawUpper == lang || rawUpper == langCode -> lang
        rawUpper.startsWith(lang) -> rawUpper
        else -> "$lang \u00b7 $rawUpper"
    }
    val tags = trackTags(f, text)
    return if (tags.isEmpty()) base else "$base \u00b7 $tags"
}

/** Compact inventory of tracks of one type for the menu log (lang / source label / role flags). */
private fun describeTracks(tracks: androidx.media3.common.Tracks, type: Int): List<String> {
    val out = ArrayList<String>()
    for ((g, group) in tracks.groups.withIndex()) {
        if (group.type != type) continue
        for (i in 0 until group.length) {
            val f = group.getTrackFormat(i)
            out.add(
                "{g=$g i=$i lang=${f.language ?: "-"} label=${f.label ?: "-"} " +
                    "role=${f.roleFlags} selFlags=${f.selectionFlags} sel=${group.isTrackSelected(i)}}",
            )
        }
    }
    return out
}

/** Whether a text (subtitle) track is currently selected. */
private fun currentSubtitlesOn(player: ExoPlayer): Boolean {
    for (group in player.currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_TEXT) continue
        for (i in 0 until group.length) {
            if (group.isTrackSelected(i)) return true
        }
    }
    return false
}

/**
 * Re-apply an explicit subtitle choice to [player] once its text tracks are known.
 * Matching ladder: exact raw label -> exact menu label -> same language + same tags -> same
 * language -> fall back to the default selector (never keep a stale override from the old source
 * and never leave text stuck off when an explicit language track simply is not offered here).
 * Idempotent so the onTracksChanged fired by our own parameter write cannot loop or re-log.
 */
private fun restoreSubtitlePref(player: ExoPlayer, pref: SubtitlePref?) {
    if (pref == null) return
    val params = player.trackSelectionParameters
    if (pref.off) {
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) return
        player.trackSelectionParameters = params.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
        android.util.Log.i("IvriirDiag", "subs restore off")
        return
    }
    val groups = player.currentTracks.groups
    val cands = ArrayList<SubtitleCandidate>()
    for ((g, group) in groups.withIndex()) {
        if (group.type != C.TRACK_TYPE_TEXT) continue
        for (i in 0 until group.length) {
            val f = group.getTrackFormat(i)
            cands.add(
                SubtitleCandidate(
                    groupIndex = g,
                    trackIndex = i,
                    language = f.language,
                    rawLabel = f.label,
                    menuLabel = normSubtitleText(trackLabel(f, true, i)),
                    tags = trackTags(f, true),
                ),
            )
        }
    }
    if (cands.isEmpty()) return
    val targetIdx = chooseSubtitleCandidateIndex(cands, pref)
    if (targetIdx == null) {
        // Not offered on the new source: restore default selector selection.
        if (!params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
            val selectedAny = groups.any { g ->
                g.type == C.TRACK_TYPE_TEXT && (0 until g.length).any { g.isTrackSelected(it) }
            }
            if (selectedAny) return
        }
        player.trackSelectionParameters = params.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .build()
        android.util.Log.i("IvriirDiag", "subs restore unavailable lang=${pref.language ?: "-"} -> auto")
        return
    }
    val target = cands[targetIdx]
    val g = groups[target.groupIndex]
    if (!params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT) && g.isTrackSelected(target.trackIndex)) return
    player.trackSelectionParameters = params.buildUpon()
        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, target.trackIndex))
        .build()
    android.util.Log.i(
        "IvriirDiag",
        "subs restore label=${pref.menuLabel ?: pref.rawLabel ?: "-"} -> g=${target.groupIndex} " +
            "t=${target.trackIndex} lang=${target.language ?: "-"} sel=${target.menuLabel}",
    )
}

/** Which audio language the player actually selected (proof that we forced English). */
private fun currentAudioLanguage(player: ExoPlayer): String {
    val groups = player.currentTracks.groups
    for (group in groups) {
        if (group.type != C.TRACK_TYPE_AUDIO) continue
        for (i in 0 until group.length) {
            if (group.isTrackSelected(i)) {
                val lang = group.getTrackFormat(i).language
                return if (lang.isNullOrEmpty() || lang == "und") "default" else lang
            }
        }
    }
    return "?"
}

/**
 * Honest dead end for native-only playback: no dead 7movies WebView fallback. The old site's
 * player is gone (boot http 403) and a WebView cannot offer our player chrome or exit. Shows the
 * title, what failed and BACK = HOME (App's BackHandler returns to Home). A polite live region
 * announces the failure once for TalkBack.
 */
@Composable
private fun PlayerErrorPanel(title: String, subtitle: String, detail: String) {
    Box(
        Modifier.fillMaxSize().background(SG.bg).padding(42.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 860.dp).border(1.dp, SG.line).background(SG.panel)
                .sgLive("Playback unavailable. $title. $detail")
                .padding(horizontal = 30.dp, vertical = 24.dp),
        ) {
            SgLabel(Str.playbackUnavailable, color = SG.amber, size = ST.meta)
            Spacer(Modifier.height(10.dp))
            Text(
                title,
                color = SG.ink,
                fontSize = ST.display.sp,
                lineHeight = (ST.display + 2).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                SgLabel(subtitle, color = SG.muted, size = ST.micro)
            }
            Spacer(Modifier.height(16.dp))
            SgLabel(detail.uppercase(), color = SG.signal, size = ST.label, maxLines = 3)
            Spacer(Modifier.height(18.dp))
            SgLabel(Str.backHome, color = SG.muted, size = ST.micro)
        }
    }
}
