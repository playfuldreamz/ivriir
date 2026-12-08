package com.ivriir.tv

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.media3.common.C
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ivriir TV client (MVP).
 *
 * Flow: Search -> pick a title -> engine returns ranked play options -> auto-play the first
 * playable one in a WebView. The user never sees a provider list unless they ask for it.
 */
class MainActivity : ComponentActivity() {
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
        // --ei forceFallback 1: force the PixelCopy single-player swap so that path is exercised on
        // demand instead of only when a device happens to reject a second decoder.
        qaForceFallback = (intent?.getIntExtra("forceFallback", 0) ?: 0) > 0
        // --es updateUrl <url>: point the self-update check at a local releases JSON (emulator QA).
        UpdateClient.qaReleasesUrl = intent?.getStringExtra("updateUrl")
        if (qaVidfastPlay > 0) {
            runVidfastPlay(qaVidfastPlay, qaType, qaSeason, qaEpisode)
            return
        }
        // Once per process: what this box can really decode (4K is codec-dependent here).
        DeviceCapabilities.log()
        // One shared swap cache for the whole process; the player reads through it so a prefetch is
        // a local HIT rather than a re-fetch. Installed once, cleared on every title change.
        SwapCache.install(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                App(qaTmdb, qaType, qaSeason, qaEpisode, qaStartMs, qaHls, qaRef, qaSwapAfterMs)
            }
        }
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
                                        embedUrl = s.referer,
                                        watchUrl = null,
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
    val embedUrl: String,
    val watchUrl: String?,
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
    /** Resume point; 0 = start from the beginning. */
    val startPositionMs: Long = 0L,
    /** QA only: auto-trigger a menu swap this many ms into playback. 0 = normal. */
    val qaSwapAfterMs: Int = 0,
    /** Next episode to offer when this one ends (null = series finale or a movie). */
    val next: EpisodeRef? = null,
)

private sealed interface Screen {
    data object Home : Screen
    data object Search : Screen
    data class Detail(
        val item: EngineApi.RowItem,
        val initialSeason: Int = 1,
        val initialEpisode: Int = 1,
        /** Resume point handed straight to the player (Continue Watching). */
        val initialPositionMs: Long = 0L,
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
) {
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    val search = remember { SearchState() }
    BackHandler(enabled = screen !is Screen.Home) {
        screen = when (screen) {
            is Screen.Player -> Screen.Home
            else -> Screen.Home
        }
    }

    LaunchedEffect(qaHls) {
        if (!qaHls.isNullOrEmpty()) {
            screen = Screen.Player(
                PlayRequest(
                    tmdbId = 0,
                    type = "movie",
                    title = "qa stream",
                    baseTitle = "qa stream",
                    season = 0,
                    episode = 0,
                    poster = null,
                    backdrop = null,
                    embedUrl = qaHls,
                    watchUrl = null,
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
                                embedUrl = best.embedUrl,
                                watchUrl = pb.watchUrl,
                                hlsUrl = pb.hlsUrl ?: best.hlsUrl,
                                hlsReferer = pb.hlsReferer,
                                hlsMimeType = pb.hlsMimeType,
                                candidates = pb.candidates,
                                subtitles = pb.subtitles,
                                provider = best.provider,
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

    when (val s = screen) {
        Screen.Home -> HomeScreen(
            onOpen = { screen = Screen.Detail(it) },
            onSearch = { screen = Screen.Search },
            onResume = { entry ->
                // Jump straight back into the episode: the picker is preselected and the player
                // seeks to the saved position, so "continue" is one button press.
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
        )
        Screen.Search -> SearchScreen(
            state = search,
            onPlay = { request -> screen = Screen.Player(request) },
            onOpenDetail = { screen = Screen.Detail(it) },
        )
        is Screen.Detail -> DetailScreen(
            item = s.item,
            initialSeason = s.initialSeason,
            initialEpisode = s.initialEpisode,
            initialPositionMs = s.initialPositionMs,
            autoStart = s.autoStart,
            onPlay = { request -> screen = Screen.Player(request) },
        )
        is Screen.Player -> PlayerScreen(
            request = s.request,
            onExit = { screen = Screen.Home },
            onNext = { next ->
                // Auto-advance reuses the whole Detail path (engine cache -> device vixsrc ->
                // queue -> fallback), so a new episode resolves exactly like a first play.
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

// ---------------------------------------------------------------- home

@Composable
private fun HomeScreen(
    onOpen: (EngineApi.RowItem) -> Unit,
    onSearch: () -> Unit,
    onResume: (ContinueWatching.Entry) -> Unit,
) {
    val context = LocalContext.current
    var rows by remember { mutableStateOf<List<EngineApi.Row>>(emptyList()) }
    var resume by remember { mutableStateOf<List<ContinueWatching.Entry>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    val firstCard = remember { FocusRequester() }
    // Owned here so a row can scroll itself fully into view when it takes focus.
    val listState = rememberLazyListState()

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

    fun startDownload(info: UpdateClient.Check.Available) {
        updateScope.launch {
            updateState = UpdateUiState.Downloading(info.versionName, 0)
            val apk = UpdateClient.download(context, info.assetUrl, info.versionCode) { pct ->
                updateState = UpdateUiState.Downloading(info.versionName, pct)
            }
            if (apk == null) {
                updateState = UpdateUiState.Failed("download failed")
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
                updateState = UpdateUiState.Failed("allow installs from Ivriir, then Update again")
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

    LaunchedEffect(Unit) {
        // Reloaded every time Home is composed, so a position saved by the player shows up as
        // soon as the user backs out.
        resume = withContext(Dispatchers.IO) { ContinueWatching.list(context) }
        try {
            rows = withContext(Dispatchers.IO) { EngineApi.rows() }
        } catch (e: Exception) {
            error = e.message
        } finally {
            loading = false
        }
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
            runCatching { firstCard.requestFocus() }
            focusGranted = true
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF0B0B0F)).padding(top = 28.dp, bottom = 20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("IVRIIR", style = MaterialTheme.typography.displaySmall, color = Color(0xFFE8E8F0))
            Spacer(Modifier.width(24.dp))
            Text(
                if (loading) "loading..." else "Search once. It plays.",
                color = Color(0xFF8A8AA0),
                fontSize = 16.sp,
            )
            Spacer(Modifier.weight(1f))
            // Update first, then Search: the badge is only meaningful when there is one, and an
            // explicit check is always available.
            UpdateBadge(updateState, onCheck = { checkForUpdate(verbose = true) })
            Spacer(Modifier.width(16.dp))
            TvButton("Search") { onSearch() }
        }
        // Update prompt sits under the header, over the rows.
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
            Text("Engine: $it", color = Color(0xFFFF8A80), fontSize = 15.sp, modifier = Modifier.padding(horizontal = 48.dp))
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
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(18.dp),
            // Bottom padding must leave room for a WHOLE row beneath the last one.
            //
            // Without it the list runs out of scrollable content at the final row, so
            // animateScrollToItem is clamped there and that row's label stays tucked under the
            // fixed header - measured: "Popular series" clipped while every earlier row was fine.
            // 300 dp is about one poster card, which is exactly the room the last row needs to
            // scroll clear of the header.
            contentPadding = PaddingValues(bottom = 300.dp),
            state = listState,
        ) {
            if (resume.isNotEmpty()) {
                item(key = "resume-label") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Continue watching", color = Color(0xFFB9B9CC), fontSize = 19.sp)
                        Spacer(Modifier.width(16.dp))
                        Text("MENU = remove", color = Color(0xFF6F6F85), fontSize = 13.sp)
                    }
                }
                item(key = "resume-row") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        contentPadding = PaddingValues(horizontal = 48.dp),
                    ) {
                        itemsIndexed(resume) { index, entry ->
                            ResumeCard(
                                entry = entry,
                                focusRequester = if (index == 0) firstCard else null,
                                onClick = { onResume(entry) },
                                onRemove = { forget(entry) },
                            )
                        }
                    }
                }
            }

            itemsIndexed(rows) { rowIndex, row ->
                // Scroll the whole row into view when focus enters it.
                //
                // WHY: a LazyColumn only keeps the FOCUSED ITEM visible, and the focused item here
                // is a card inside a LazyRow - so a row could hold focus while its poster bottom and
                // its own label sat off-screen (measured: the "Popular series" label clipped and
                // Breaking Bad's title cut off at the bottom edge). animateScrollToItem is used
                // rather than bring-into-view because it addresses the ROW (label included) by
                // index, which is exactly the unit that must fit.
                var rowFocused by remember { mutableStateOf(false) }
                LaunchedEffect(rowFocused) {
                    if (rowFocused) {
                        // -1 accounts for the optional Continue-watching entries above the rows, so
                        // the index matches what the LazyColumn actually holds.
                        val offset = if (resume.isNotEmpty()) 2 else 0
                        // scrollOffset must leave room for the fixed header (title + Search), or
                        // aligning to the top tucks the row's own label underneath it. Measured:
                        // "Popular series" was clipped at the top with offset 0. 96 px is the
                        // header block plus a small breathing gap.
                        runCatching { listState.animateScrollToItem(rowIndex + offset, scrollOffset = -96) }
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { rowFocused = it.hasFocus },
                ) {
                    Text(
                        row.title,
                        color = Color(0xFFB9B9CC),
                        fontSize = 19.sp,
                        modifier = Modifier.padding(horizontal = 48.dp, vertical = 4.dp),
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        // Vertical inset so a focused card's scale-up does not paint over the row
                        // label. tv-material3 scales a focused Card by 1.1, so the card grows ~5%
                        // beyond its layout bounds on every side: on a ~341 dp card that is ~17 dp.
                        // Measured before this: "Popular series" was fully on screen (uiautomator
                        // y=278..322) yet looked clipped, because the focused poster was drawn on
                        // top of it. This padding gives the scale somewhere to go.
                        contentPadding = PaddingValues(horizontal = 48.dp, vertical = 20.dp),
                    ) {
                        itemsIndexed(row.items) { itemIndex, item ->
                            PosterCard(
                                item = item,
                                focusRequester = if (resume.isEmpty() && rowIndex == 0 && itemIndex == 0 && !focusGranted) {
                                    firstCard
                                } else {
                                    null
                                },
                                onClick = { onOpen(item) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** "Continue watching" card: artwork, episode label, remaining time and a progress bar. */
@Composable
private fun ResumeCard(
    entry: ContinueWatching.Entry,
    focusRequester: FocusRequester?,
    onClick: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.colors(containerColor = Color(0xFF14141C)),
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
                            .background(Color(0xFF7BD88F)),
                    )
                }
            }
            Text(
                entry.title,
                color = Color(0xFFF2F2F8),
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
            Text(
                buildString {
                    if (entry.isTv) append("S${entry.season} E${entry.episode}  -  ")
                    append("${fmt(entry.remainingMs)} left")
                },
                color = Color(0xFF8A8AA0),
                fontSize = 12.sp,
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
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.colors(containerColor = Color(0xFF14141C)),
        modifier = Modifier
            .width(190.dp)
            // A stable handle for automated tests.
            //
            // uiautomator reports the FOCUSED Compose node as the header, so a harness had to open
            // cards one by one and read the Detail screen to learn what it had selected - a ~7 min
            // walk with blind BACK -> sleep -> RIGHT steps. This tag makes the card addressable
            // directly: "card:<tmdbId>". contentDescription carries the title for the same reason.
            .semantics(mergeDescendants = true) {
                testTag = "card:${item.tmdbId}"
                contentDescription = item.title
            }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
    ) {
        Column {
            // Poster artwork at a true 2:3 ratio (190 x 285) rather than a fixed 270 dp height.
            //
            // The old 270 dp image + 2-line title + padding came to ~326 dp per card. With the
            // header and Continue watching above it that overflowed the 540 dp screen by 174 dp,
            // so the bottom of every card - including its title - was permanently cut off.
            // aspectRatio keeps the poster correct at any card width instead of hard-coding one.
            AsyncImage(
                model = item.poster,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f),
            )
            Text(
                item.title,
                color = Color(0xFFF2F2F8),
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

// -------------------------------------------------------------- detail

@Composable
private fun DetailScreen(
    item: EngineApi.RowItem,
    initialSeason: Int = 1,
    initialEpisode: Int = 1,
    initialPositionMs: Long = 0L,
    autoStart: Boolean = false,
    onPlay: (PlayRequest) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var queued by remember { mutableStateOf<String?>(null) }
    val playFocus = remember { FocusRequester() }
    val isTv = item.type == "tv"

    // Episode picker. The season list is TMDB metadata, so it exists even when no provider has
    // been probed for this show yet. Selections are read inside start() so a click always uses
    // the latest values instead of whatever the composition captured.
    var tvInfo by remember(item.tmdbId) { mutableStateOf<EngineApi.TvInfo?>(null) }
    var tvError by remember(item.tmdbId) { mutableStateOf<String?>(null) }
    var seasonIdx by remember(item.tmdbId) { mutableStateOf(0) }
    var episode by remember(item.tmdbId) { mutableStateOf(1) }

    LaunchedEffect(item.tmdbId) {
        if (isTv) {
            runCatching { withContext(Dispatchers.IO) { EngineApi.tvInfo(item.tmdbId) } }
                .onSuccess { info ->
                    tvInfo = info
                    // Honour a deep-linked season/episode (QA hook) and keep the picker consistent
                    // with what PLAY will send.
                    val index = info.seasons.indexOfFirst { it.number == initialSeason }
                    if (index >= 0) {
                        seasonIdx = index
                        episode = initialEpisode.coerceIn(1, maxOf(info.seasons[index].episodes, 1))
                    }
                }
                .onFailure { tvError = it.message }
        }
    }

    LaunchedEffect(Unit) { runCatching { playFocus.requestFocus() } }

    // Scoped WebView pre-warm: ONLY when the user's saved quality is 4K. The first WebView in a
    // process costs ~20 s on this box (provider load), which is what made a cold 4K mint take
    // 22-27 s instead of ~12 s. Warming here rather than at app launch keeps the renderer alive
    // across the gap that matters (Detail -> PLAY); Android reaps an idle empty webview_service,
    // so a launch-time warm-up could be gone by the time anyone presses PLAY.
    // An Auto/1080p user never reaches this branch and never initialises a WebView at all.
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        val activity = ctx.findActivity()
        val hasPrefs = ctx.getSharedPreferences("ivriir_player", android.content.Context.MODE_PRIVATE)
            .getInt("quality_height", 0)
        android.util.Log.i(
            "IvriirDiag",
            "prewarm-gate: quality=${hasPrefs} wants4k=${WebViewPrewarm.wants4k(ctx)}",
        )
        if (WebViewPrewarm.wants4k(ctx)) {
            when (val a = activity) {
                null -> android.util.Log.w("IvriirDiag", "prewarm-gate: no Activity, cannot warm")
                else -> WebViewPrewarm.warm(a)
            }
        }
    }

    fun start() {
        val seasonNumber = tvInfo?.seasons?.getOrNull(seasonIdx)?.number ?: 1
        val episodeNumber = if (isTv) episode else 1
        val label = if (isTv) "${item.title}  S$seasonNumber E$episodeNumber" else item.title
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
            try {
                var pb = withContext(Dispatchers.IO) {
                    EngineApi.playback(item.tmdbId, item.type, seasonNumber, episodeNumber)
                }
                var best = pb.options.firstOrNull { it.playable } ?: pb.options.firstOrNull()
                if (best == null) {
                    error = "no playable source"
                } else {
                    var native = pb.hlsUrl ?: best.hlsUrl
                    // The cloud runner cannot mint a vixsrc token that works here (its tokens are
                    // IP-bound), so ask vixsrc from this device first: ~2 s instead of a WebView.
                    var direct: VixsrcDirect.Stream? = null
                    if (native == null) {
                        direct = withContext(Dispatchers.IO) {
                            VixsrcDirect.resolve(item.tmdbId, item.type, seasonNumber, episodeNumber)
                        }
                        native = direct?.url
                    }
                    if (native == null) {
                        // First time this title/episode is played: ask the engine to resolve it and
                        // wait briefly, so it plays natively instead of falling back. The runner
                        // needs ~30-90 s, so do not stall the user that long: after ~20 s play the
                        // fallback and let the cache fill for the next attempt.
                        withContext(Dispatchers.IO) {
                            EngineApi.requestTitle(item.tmdbId, item.type, item.title, seasonNumber, episodeNumber)
                        }
                        queued = "preparing this title (first time only)..."
                        repeat(4) { attempt ->
                            kotlinx.coroutines.delay(5000)
                            pb = withContext(Dispatchers.IO) {
                                EngineApi.playback(item.tmdbId, item.type, seasonNumber, episodeNumber)
                            }
                            native = pb.hlsUrl
                            if (native != null) {
                                queued = "ready"
                                return@repeat
                            }
                            if (attempt >= 3) {
                                queued = "still preparing - playing the fallback now"
                            }
                        }
                        best = pb.options.firstOrNull { it.playable } ?: best
                    }
                    val referer = direct?.referer ?: pb.hlsReferer
                    val mime = if (direct != null) "application/x-mpegURL" else pb.hlsMimeType
                    // Prefer the cached source that can deliver the best rendition.
                    val ranked = withContext(Dispatchers.IO) { EngineApi.rankCandidates(pb.candidates) }
                    val candidates = buildList {
                        direct?.let {
                            // Try the device-minted stream first; the engine's cached backends are
                            // the failover, not the other way round.
                            add(EngineApi.Candidate("vixsrc-direct", it.url, it.referer, "application/x-mpegURL"))
                        }
                        addAll(ranked)
                    }
                    // For a series the fallback must be the embed (it carries the episode in its
                    // query string); the provider's bare watch page would show S1E1 instead.
                    val fallbackWatch = if (isTv) null else pb.watchUrl
                    val provider = if (direct != null) "vixsrc (device)" else best.provider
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
                            embedUrl = best.embedUrl,
                            watchUrl = fallbackWatch,
                            hlsUrl = native,
                            hlsReferer = referer,
                            hlsMimeType = mime,
                            candidates = candidates,
                            subtitles = pb.subtitles,
                            provider = provider,
                            startPositionMs = initialPositionMs,
                            next = nextEpisode,
                        ),
                    )
                }
            } catch (e: Exception) {
                error = e.message
            } finally {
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

    Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0F))) {
        item.backdrop?.let {
            AsyncImage(
                model = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // Dimmer than before: the text below is the content, and at 0.35 the artwork was
                // bright enough that the description, the stepper labels and the hint all had to
                // compete with it (measured on Breaking Bad: every line sat on a lit desert).
                alpha = 0.22f,
                modifier = Modifier.fillMaxSize(),
            )
        }
        // Scrim behind the text column.
        //
        // WHY: the detail screen had NO scrim, so all copy rendered straight onto the backdrop.
        // On a bright image (Breaking Bad's desert, Shawshank's poster) the description, the
        // SEASON/EPISODE labels and "UP = episodes - BACK = home" were all low-contrast, and the
        // hint next to PLAY read as clutter rather than a hint. A left-to-right gradient is the
        // standard TV pattern: the text side is opaque enough for legibility while the right side
        // still shows the artwork.
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        // Wide solid-to-transparent ramp so long descriptions stay readable all the
                        // way to the 0.75f width they are constrained to.
                        0f to Color(0xF20B0B0F),
                        0.55f to Color(0xD90B0B0F),
                        0.78f to Color(0x000B0B0F),
                    ),
                ),
        )
        // Scrollable so a long synopsis plus the episode picker can never crowd PLAY out of reach.
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(56.dp),
        ) {
            Text(item.title, color = Color(0xFFF5F5FA), fontSize = 40.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Text(
                listOfNotNull(item.year, item.type.uppercase(), item.rating?.let { "rated $it" }).joinToString("   -   "),
                color = Color(0xFFB9B9CC),
                fontSize = 17.sp,
            )
            Spacer(Modifier.height(18.dp))
            item.description?.let {
                Text(it, color = Color(0xFFD6D6E2), fontSize = 17.sp, maxLines = 5, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(0.75f))
                Spacer(Modifier.height(20.dp))
            }
            if (isTv) {
                val seasons = tvInfo?.seasons ?: emptyList()
                val season = seasons.getOrNull(seasonIdx)
                when {
                    tvInfo == null && tvError == null -> {
                        Text("loading episodes...", color = Color(0xFF8A8AA0), fontSize = 15.sp)
                    }
                    season == null -> {
                        Text(
                            "no episode list for this show" + (tvError?.let { " ($it)" } ?: ""),
                            color = Color(0xFFFF8A80),
                            fontSize = 15.sp,
                        )
                    }
                    else -> {
                        val s = season
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Stepper(
                                label = "SEASON",
                                value = "S${s.number}",
                                canPrev = seasonIdx > 0,
                                canNext = seasonIdx + 1 < seasons.size,
                                onPrev = { seasonIdx -= 1; episode = 1 },
                                onNext = { seasonIdx += 1; episode = 1 },
                            )
                            Spacer(Modifier.width(24.dp))
                            Stepper(
                                label = "EPISODE",
                                value = "E$episode",
                                canPrev = episode > 1,
                                canNext = episode < s.episodes,
                                onPrev = { episode -= 1 },
                                onNext = { episode += 1 },
                            )
                            Spacer(Modifier.width(20.dp))
                            Text(
                                if (s.episodes > 0) "${s.episodes} episodes in season ${s.number}" else "",
                                color = Color(0xFF8A8AA0),
                                fontSize = 15.sp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(26.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Card(
                    onClick = { start() },
                    colors = CardDefaults.colors(containerColor = Color(0xFF7BD88F)),
                    modifier = Modifier.focusRequester(playFocus),
                ) {
                    Box(Modifier.padding(horizontal = 40.dp, vertical = 18.dp)) {
                        Text(if (loading) "WORKING..." else "PLAY", color = Color(0xFF0B0B0F), fontSize = 20.sp)
                    }
                }
            }
            // Hint moved out of the PLAY row and onto its own line.
            //
            // It used to sit directly beside the button, where it read as clutter crowding PLAY and
            // shared the same line as the primary action. As a quiet line underneath it is legible
            // without competing: on a TV the D-pad hints belong below the action, not next to it.
            Spacer(Modifier.height(14.dp))
            Text(
                if (isTv) "UP = episodes   -   BACK = home" else "BACK = home",
                color = Color(0xFF8A8AA0),
                fontSize = 14.sp,
            )
            error?.let {
                Spacer(Modifier.height(12.dp))
                Text("Engine: $it", color = Color(0xFFFF8A80), fontSize = 15.sp)
            }
            queued?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = Color(0xFF7BD88F), fontSize = 15.sp)
            }
        }
    }
}

/** A labelled -/<value>/- stepper that is fully reachable with the D-pad. */
@Composable
private fun Stepper(
    label: String,
    value: String,
    canPrev: Boolean,
    canNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
) {
    Column {
        Text(label, color = Color(0xFF7A7A90), fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            StepButton("<", enabled = canPrev, onClick = onPrev)
            Box(Modifier.width(76.dp), contentAlignment = Alignment.Center) {
                Text(value, color = Color(0xFFF2F2F8), fontSize = 21.sp)
            }
            StepButton(">", enabled = canNext, onClick = onNext)
        }
    }
}

/**
 * Step arrow. Disabled arrows are plain (non-focusable) text so the D-pad cannot land on a
 * button that would do nothing.
 */
@Composable
private fun StepButton(glyph: String, enabled: Boolean, onClick: () -> Unit) {
    if (enabled) {
        Card(
            onClick = onClick,
            colors = CardDefaults.colors(containerColor = Color(0xFF1E1E2A)),
        ) {
            Box(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
                Text(glyph, color = Color(0xFFE8E8F0), fontSize = 19.sp)
            }
        }
    } else {
        Box(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
            Text(glyph, color = Color(0xFF45454F), fontSize = 19.sp)
        }
    }
}

@Composable
private fun SearchScreen(
    state: SearchState,
    onPlay: (PlayRequest) -> Unit,
    onOpenDetail: (EngineApi.RowItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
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
        val q = raw.trim().ifEmpty { "dune" }
        scope.launch {
            loading = true
            error = null
            queuedHint = null
            try {
                results = withContext(Dispatchers.IO) { EngineApi.search(q) }
                state.loaded = true
            } catch (e: Exception) {
                error = e.message ?: "search failed"
                results = emptyList()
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
                        queuedHint = "resolving in background - this may use the fallback player"
                    }
                    val candidates = buildList {
                        direct?.let {
                            add(EngineApi.Candidate("vixsrc-direct", it.url, it.referer, "application/x-mpegURL"))
                        }
                        addAll(opts.candidates)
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
                            embedUrl = best.embedUrl,
                            watchUrl = opts.watchUrl,
                            hlsUrl = nativeUrl,
                            hlsReferer = direct?.referer ?: opts.hlsReferer,
                            hlsMimeType = if (direct != null) "application/x-mpegURL" else opts.hlsMimeType,
                            candidates = candidates,
                            subtitles = opts.subtitles,
                            provider = if (direct != null) "vixsrc (device)" else best.provider,
                        ),
                    )
                } else {
                    error = "no playable source for ${item.title}"
                }
            } catch (e: Exception) {
                error = e.message
            } finally {
                loading = false
            }
        }
    }

    // Only fetch the default list on a genuinely fresh screen; returning from the player keeps
    // the previous query and results.
    LaunchedEffect(Unit) {
        if (!state.loaded && state.query.isBlank()) doSearch("dune")
        else if (state.results.isEmpty() && state.query.isNotBlank()) doSearch(state.query)
    }

    // Search as you type. Relying on the IME "search" action is fragile with a TV remote
    // (adb/remote ENTER can insert a newline instead), so debounce the query instead.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length >= 2 && q != "dune") {
            kotlinx.coroutines.delay(650)
            doSearch(q)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0B0B0F)).padding(48.dp)
    ) {
        Text("IVRIIR", style = MaterialTheme.typography.displaySmall, color = Color(0xFFE8E8F0))
        Spacer(Modifier.height(4.dp))
        Text(
            "Search once. It plays. No provider lists.",
            style = MaterialTheme.typography.bodyMedium,
            color = Color(0xFF8A8AA0),
        )
        Spacer(Modifier.height(28.dp))

        BasicTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 22.sp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { doSearch(query) }),
            modifier = Modifier
                .fillMaxWidth()
                // A plain text field traps D-pad focus on TV: pressing Down moves the caret,
                // not the selection, so the user can never reach the results. Hand Down/Up
                // back to the focus system instead.
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown
                        && (event.key == Key.DirectionDown || event.key == Key.DirectionUp)
                    ) {
                        focusManager.moveFocus(
                            if (event.key == Key.DirectionDown) FocusDirection.Down else FocusDirection.Up,
                        )
                        true
                    } else {
                        false
                    }
                }
                .background(Color(0xFF16161F))
                .padding(horizontal = 20.dp, vertical = 16.dp),
        )
        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton("Search") { doSearch(query) }
            TvButton(if (loading) "Working..." else "Refresh") { doSearch(query) }
        }

        Spacer(Modifier.height(20.dp))
        error?.let {
            Text("Engine: $it", color = Color(0xFFFF8A80), fontSize = 16.sp)
            Spacer(Modifier.height(12.dp))
        }
        queuedHint?.let {
            Text(it, color = Color(0xFF7BD88F), fontSize = 15.sp)
            Spacer(Modifier.height(12.dp))
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(results) { item ->
                ResultRow(item) {
                    // A series needs a season/episode choice first; a movie still plays instantly.
                    if (item.type == "tv") onOpenDetail(item.asRowItem()) else play(item)
                }
            }
        }
    }
}

@Composable
private fun TvButton(label: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.colors(containerColor = Color(0xFF1E1E2A)),
        modifier = Modifier.width(180.dp),
    ) {
        Box(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Text(label, color = Color(0xFFE8E8F0), fontSize = 18.sp)
        }
    }
}

@Composable
private fun ResultRow(item: EngineApi.Item, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.colors(containerColor = Color(0xFF14141C)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    color = Color(0xFFF2F2F8),
                    fontSize = 22.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                listOfNotNull(item.year, item.type.uppercase(), item.rating?.let { "rated $it" })
                    .joinToString("  -  "),
                    color = Color(0xFF8A8AA0),
                    fontSize = 15.sp,
                )
            }
            Text(if (item.type == "tv") "EPISODES" else "PLAY", color = Color(0xFF7BD88F), fontSize = 16.sp)
        }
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PlayerScreen(request: PlayRequest, onExit: () -> Unit, onNext: (EpisodeRef) -> Unit) {
    // Native first (Media3 renders inside this activity - no external app, no Intent).
    // Fall back to the vendor's WebView player only if the cached HLS URL fails.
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
    LaunchedEffect(request.tmdbId) { SwapCache.clear() }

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
    var fallbackToWeb by remember { mutableStateOf(attempts.isEmpty()) }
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
    // Position to resume at after a source switch, so asking for 4K from the Quality Menu does not
    // restart the title (the player is recreated with a new attempt key).
    var resumeAfterSwitchMs by remember { mutableStateOf(0L) }
    // Stall detector feeding the 4K trigger: last position and the moment it last advanced.
    var stallPos by remember { mutableStateOf(-1L) }
    var stallSince by remember { mutableStateOf(0L) }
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
        withContext(Dispatchers.IO) {
            VidfastDirect.resolveAttempt(
                context = context,
                tmdbId = tmdb,
                type = t,
                season = se,
                episode = ep,
                timeoutMs = 20_000L, // generous: measured 11-13 s on this box
            )
        }
    }
    // 4K is "wanted" when the user explicitly picked 2160p, or the engine says this stream has a
    // 2160p rendition. Recomputed once the rendition list is known (see the clamp block below).
    var wants4k by remember { mutableStateOf((PlayerPrefs.quality(context) ?: 0) >= 2160) }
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
    // Append [cand] and return its index in allAttempts. The caller sets `attempt` to this.
    fun pushCandidate(cand: EngineApi.Candidate): Int {
        extraCandidates = extraCandidates + cand
        return SwapPolicy.targetedIndex(attempts.size, extraCandidates.size)
    }
    var status by remember {
        mutableStateOf(if (attempts.isEmpty()) "not cached yet - queued - fallback player" else "buffering...")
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
            status = "source found - playing..."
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

    fun startVidfastSwitch(height: Int, trigger: String = "rescue") {
        // Provisional resume point; replaced by the pre-cue target once the window is known.
        resumeAfterSwitchMs = latestPos
        prefetchTargetMs = 0L
        // A previous swap's overlay player is now the adopted primary, so disown rather than release
        // it, then clear the overlay so this swap starts from a clean surface.
        if (standbyVisible) { standbyVisible = false; standbyPlayerState = null; coordinator?.disown(); coordinator = null }
        vidfastPin = height
        status = if (height >= 2160) "Resolving 4K (~12s)..."
                 else "resolving ${heightLabel(height)} source (~12s)..."
        // Serialise: two separate callers (applyQuality's <6 Mbps check and the quality-drop
        // watchdog) can both decide to rescue in the same second. One mint, one swap.
        if (vidfastSwitching) return
        vidfastSwitching = true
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
                    // Warm a few segments BEFORE tearing the old player down, otherwise the new one
                    // opens onto cold origin pulls and sits black (measured ~45 s of LOADING on a 4K
                    // swap). The current source is still playing while this runs.
                    status = "source found (${got.elapsedMs / 1000}s) - buffering..."
                    val pfStart = android.os.SystemClock.elapsedRealtime()
                    var prefetchFrom = 0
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
                    val want = PlayerPrefs.quality(context) ?: height
                    val w = if (want >= 2160) 3840 else 1920
                    val h = if (want >= 2160) 2160 else 1080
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
                        mediaItemFor = { c -> buildMediaItem(c.url, emptyList(), c.mimeType) },
                        onCommitted = { b ->
                            // B has a frame: show it, start it, and release A. B is a bare player
                            // (no PlayerScreen), so the pin and audio are applied here.
                            b.volume = 1f
                            b.playWhenReady = true
                            if (height > 0) {
                                b.trackSelectionParameters = b.trackSelectionParameters.buildUpon()
                                    .setMaxVideoSize(height * 16 / 9, height)
                                    .setMinVideoSize(0, 0)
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
                            status = "source found (${got.elapsedMs / 1000}s) - playing..."
                        },
                        onFallback = { reason -> runFallback(reason, cand, handoffPos) },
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
    val next = request.next
    var ended by remember { mutableStateOf(false) }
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
    BackHandler(enabled = ended && next != null) {
        ended = false
        countdown = UP_NEXT_SECONDS
    }

    // Registered BEFORE the player body so the in-player menu's BackHandler (composed later)
    // wins: the first BACK closes a menu, the next one exits the player.
    BackHandler { onExit() }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(request.title, color = Color(0xFFE8E8F0), fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            Text(status, color = Color(0xFF8A8AA0), fontSize = 14.sp)
            Spacer(Modifier.width(16.dp))
            Text(
                // The provider shown must be the one ACTUALLY playing, so it is read from the
                // Candidate that is on screen right now.
                //
                // This used to be inferred: anything resolving to `extraCandidate` was labelled
                // "vidfast-direct", which mislabelled every vixsrc rescue - measured on the
                // emulator, the OSD read "via vidfast-direct / vixsrc.to" while vixsrc was clearly
                // the source. A Candidate already carries its real backend, so use it.
                "via " + (allAttempts.getOrNull(attempt)?.backend ?: request.provider) +
                    (allAttempts.getOrNull(attempt)?.url?.let { u ->
                        runCatching { android.net.Uri.parse(u).host }.getOrNull()?.let { " / $it" }
                    } ?: ""),
                color = Color(0xFF6F6F85),
                fontSize = 14.sp,
            )
            Spacer(Modifier.width(16.dp))
            Text("BACK = exit", color = Color(0xFF6F6F85), fontSize = 14.sp)
        }

        // The player fills the rest of the screen; the up-next card sits on top of it.
        Box(Modifier.weight(1f).fillMaxWidth()) {
        if (!fallbackToWeb && attempt < allAttempts.size) {
            val current = allAttempts[attempt]
            NativePlayer(
                hlsUrl = current.url,
                referer = current.referer,
                mimeType = current.mimeType,
                extraHeaders = current.headers,
                adoptedPlayer = adoptedPlayer,
                standbyPlayer = standbyPlayerState,
                standbyVisible = standbyVisible,
                heldFrame = heldFrameBitmap,
                onSurface = { primarySurface = it },
                onStreamMax = { max ->
                    // 4K is worth the vidfast mint when the user asked for it and the cached
                    // source cannot deliver it. Two ways to act on that:
                    //  - onError (below) when the cached source actually fails;
                    //  - PROACTIVELY here, because a 1080p stream plays "fine" and never errors,
                    //    which used to mean a 2160p preference silently played 1080p forever.
                    if (max in 1..1439 && (PlayerPrefs.quality(context) ?: 0) >= 2160) {
                        wants4k = true
                        if (vidfastTry == 0) {
                            vidfastTry = 1
                            // Shared path: it owns the status, timing, prefetch and swap. This used
                            // to be an inline copy that skipped all of them.
                            startVidfastSwitch(2160, "proactive4k")
                        }
                    }
                },
                alreadyVidfast = allAttempts.getOrNull(attempt)?.let { it.url.contains("goldenkite.top") || it.url.contains("rapidbrook.top") } ?: false,
                // A vidfast source IS the 4K source: start it pinned at 2160p so it does not climb
                // 480p -> 1080p -> 2160p over ~50 s first. Auto on other sources is untouched.
                // Pin the rendition for this attempt:
                //   QA hook > explicit vidfast swap height > 2160 for a vidfast source > Auto.
                // The explicit swap height is what lets a cold-origin 1080p rescue land on 1080p
                // instead of climbing 480p -> 720p -> 1080p over ~50 s.
                pinHeight = if (request.qaPinHeight > 0) request.qaPinHeight
                            else if (vidfastPin > 0) vidfastPin
                            else if (allAttempts.getOrNull(attempt)?.url?.let { u -> u.contains("goldenkite.top") || u.contains("rapidbrook.top") } == true) 2160
                            else 0,
                warmJob = warmJob,
                diagBackend = current.backend,
                diagHost = (runCatching { android.net.Uri.parse(current.url).host }.getOrNull() ?: "-"),
                onFirstFrame = { pos ->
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
                subtitles = request.subtitles,
                // A source switch (Quality Menu -> 4K) resumes where the user was; 0 = start.
                startPositionMs = if (resumeAfterSwitchMs > 0) resumeAfterSwitchMs else request.startPositionMs,
                onReady = { status = "playing" },
                onProgress = { pos, dur ->
                    latestPos = pos
                    latestDur = dur
                    val now = System.currentTimeMillis()
                    if (now - lastSaveAt >= 5_000) {
                        lastSaveAt = now
                        saveProgress()
                    }
                    // Stall-based 4K trigger.
                    //
                    // onStreamMax only fires once the player has parsed the master and reported the
                    // max rendition. On a cold cinesrc title the stream can stall BEFORE that ever
                    // happens, so the proactive 4K path never ran and 4K was unreachable exactly on
                    // the worst titles. If the position has not moved for 12 s while the user wants
                    // 4K, mint it now: a stalling 720p source is the strongest possible signal that
                    // this title needs the other source.
                    if (wants4k && vidfastTry == 0) {
                        if (pos > stallPos) {
                            stallPos = pos
                            stallSince = now
                        } else if (PlaybackPolicy.stalled(pos, stallPos, stallSince, now, 12_000)) {
                            vidfastTry = 1
                            // Shared path owns status, timing, prefetch and swap.
                            startVidfastSwitch(2160, "stall4k")
                        }
                    } else if (!coldTried && !vidfastSwitching &&
                               !(allAttempts.getOrNull(attempt)?.backend == "vidfast-direct") &&
                               attempt + 1 >= allAttempts.size) {
                        // Cold-source rescue, at whatever quality is in force.
                        //
                        // A starving cinesrc stream (0.01-2.1 Mbps) leaves a frozen picture while a
                        // working alternative exists. Try the FAST rescue first - vixsrc on the
                        // device's own IP, ~2-3 s, 720p - because it is quick and needs no WebView.
                        // If that fails, vidfast (a different CDN, 96-150 Mbps measured) carrying the
                        // quality the user actually asked for.
                        //
                        // Gated on `coldTried`, NOT `vidfastTry`: the 4K paths set vidfastTry=1, so
                        // keying the ladder on it silently disabled the Auto rescue for every title
                        // where 4K had been considered. `coldTried` bounds it to one ladder run, so
                        // it cannot ping-pong between sources.
                        //
                        // 15 s was too slow on a genuinely cold origin - measured on the TV, a
                        // cinesrc title sat state=1 buf=0 well past that. 10 s while the position
                        // is frozen is still far beyond a healthy segment fetch.
                        if (pos > stallPos) {
                            stallPos = pos
                            stallSince = now
                        } else if (PlaybackPolicy.stalled(pos, stallPos, stallSince, now)) {
                            coldTried = true
                            // Do not clobber an explicit user 4K request (2); only mark the auto
                            // attempt when nothing better is pending.
                            if (vidfastTry != 2) vidfastTry = 1
                            resumeAfterSwitchMs = pos
                            // An EXPLICIT 1080p+ ask must not be downgraded to vixsrc, which tops out
                            // at 720p (measured ladder: Auto/720p/480p only). On the TV that walked
                            // a requested 1080p back down to 854x462. Go straight to vidfast at the
                            // asked height - it carries 1080p AND 2160p. Only an Auto request takes
                            // the quick vixsrc rescue (its whole point is speed at 720p).
                            val asked = PlayerPrefs.quality(context) ?: 0
                            if (PlaybackPolicy.coldRescue(asked) == PlaybackPolicy.ColdRescue.VIDFAST) {
                                status = "source stalled - resolving ${heightLabel(asked)} source..."
                                startVidfastSwitch(asked, "watchdog")
                            } else {
                                status = "source stalled - trying vixsrc..."
                                scope.launch {
                                    val direct = withContext(Dispatchers.IO) {
                                        VixsrcDirect.resolve(
                                            request.tmdbId, request.type, request.season, request.episode,
                                        )
                                    }
                                    if (direct != null) {
                                        attempt = pushCandidate(EngineApi.Candidate(
                                            "vixsrc-direct", direct.url, direct.referer,
                                            "application/x-mpegURL",
                                        ))
                                        status = "switched to vixsrc - playing..."
                                    } else {
                                        // vixsrc has nothing: fall back to the vidfast CDN at the
                                        // requested quality rather than leaving it frozen.
                                        startVidfastSwitch(if (asked > 0) asked else 1080, "watchdog")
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
                        status = "source failed - trying next backend..."
                    } else if (vidfastTry == 0 && wants4k) {
                        // 4K was asked for and every cached source failed. vidfast is the only 4K
                        // origin in this pipeline; minting it takes ~11-13 s on this box (measured),
                        // so the OSD says so rather than looking hung.
                        vidfastTry = 1
                        status = "Resolving 4K (~12s)..."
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
                                status = "4K source found (${got.elapsedMs / 1000}s) - playing..."
                            } else {
                                status = "4K unavailable (${got.detail.take(60)}) - fallback player"
                                fallbackToWeb = true
                            }
                        }
                    } else if (deviceTry == 0) {
                        // Last native resort: mint a vixsrc stream from THIS device. Cached
                        // streams go stale (measured: a cached vidrift URL 403s now) and a
                        // WebView fallback shows the site's player at whatever quality it feels
                        // like - which is not our player at all.
                        deviceTry = 1
                        status = "cached source failed - resolving on this device..."
                        scope.launch {
                            val direct = withContext(Dispatchers.IO) {
                                VixsrcDirect.resolve(
                                    request.tmdbId, request.type, request.season, request.episode,
                                )
                            }
                            if (direct != null) {
                                attempt = pushCandidate(EngineApi.Candidate(
                                    "vixsrc-direct", direct.url, direct.referer,
                                    "application/x-mpegURL",
                                ))
                                status = "device source found - retrying natively..."
                            } else if (vidfastTry == 0) {
                                // No vixsrc either: vidfast is the remaining native option, and it
                                // is the only one that can reach 2160p.
                                vidfastTry = 1
                                status = "Resolving 4K (~12s)..."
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
                                    status = "device source found - retrying natively..."
                                } else {
                                    status = "native failed ($msg) - fallback player"
                                    fallbackToWeb = true
                                }
                            } else {
                                status = "native failed ($msg) - fallback player"
                                fallbackToWeb = true
                            }
                        }
                    } else {
                        status = "native failed ($msg) - fallback player"
                        fallbackToWeb = true
                    }
                },
                onEnded = {
                    ended = true
                    status = "finished"
                },
                attemptKey = attempt,
            )
            if (ended && next != null) {
                // Countdown card over the video: it must be readable without the OSD.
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
                                "UP NEXT  -  S${next.season} E${next.episode}",
                                color = Color(0xFF7BD88F),
                                fontSize = 20.sp,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "playing in ${countdown}s  -  OK = play now  -  BACK = stay here",
                                color = Color(0xFFB9B9CC),
                                fontSize = 15.sp,
                            )
                        }
                        PlayerButton("Play now") {
                            ended = false
                            onNext(next)
                        }
                    }
                }
            }
        } else {
            WebPlayer(request.watchUrl ?: request.embedUrl)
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

/** Set by the `forceFallback` QA extra: skip the standby handoff so the PixelCopy path runs. */
private var qaForceFallback = false

/** Which in-player menu is open. */
private sealed interface PlayerMenu {
    data object Quality : PlayerMenu
    data object Subtitles : PlayerMenu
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

private const val LABEL_SWITCH_1080 = "1080p - switch source (~12s)"
private const val LABEL_SWITCH_2160 = "2160p - experimental (switch source, ~12s)"

/** One subtitle choice: a text track, indexable back into `Tracks.groups`. */
private data class SubtitleChoice(val groupIndex: Int, val trackIndex: Int, val label: String, val selected: Boolean)

private fun heightLabel(h: Int): String = when (h) {
    2160 -> "2160p (4K)"
    1440 -> "1440p"
    1080 -> "1080p"
    720 -> "720p"
    480 -> "480p"
    360 -> "360p"
    else -> "${h}p"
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
@Composable
private fun NativePlayer(
    hlsUrl: String,
    referer: String,
    mimeType: String?,
    /** Extra request headers a device-minted source needs, verbatim (vidfast). */
    extraHeaders: Map<String, String> = emptyMap(),
    /** The stream's real max rendition height, reported once known (0 when unknown). */
    onStreamMax: (Int) -> Unit = {},
    /** QA only: pin this rendition height for this playback, bypassing the saved preference. */
    pinHeight: Int = 0,
    /** Shared with PlayerScreen so the quality menu / 4K switch can cancel a hung warm. */
    warmJob: MutableState<Job?> = remember { mutableStateOf(null) },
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
    subtitles: List<EngineApi.Subtitle>,
    startPositionMs: Long,
    onReady: () -> Unit,
    onProgress: (Long, Long) -> Unit,
    onError: (String) -> Unit,
    onEnded: () -> Unit,
    attemptKey: Int,
) {
    val context = LocalContext.current
    // Used to fetch/parse the master playlist when the quality menu opens.
    val scope = rememberCoroutineScope()
    // Read once per player instance; changes go through applyQuality().
    // A QA pin wins for this playback only and is never persisted.
    val savedQuality = remember(attemptKey) { if (pinHeight > 0) pinHeight else PlayerPrefs.quality(context) }
    // 2160p-class playback needs different buffer/decoder treatment than 720p.
    val wantsUhd = (savedQuality ?: 0) >= 1440
    val exoPlayer = remember(attemptKey) {
        // A standby commit already has a prepared, playing player - adopt it instead of building a
        // fresh one (which would drop the decoded frame the whole handoff exists to preserve).
        adoptedPlayer?.let { it }
            ?: ExoPlayer.Builder(context)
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
                    AdaptiveTrackSelection.Factory(
                        20_000,  // min duration before a quality INCREASE
                        40_000,  // max duration before a quality DECREASE
                        40_000,  // min duration to retain after a discard
                        0.6f,    // bandwidthFraction: require 60% headroom, not 70%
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
                        // Startup cushion. 3 s was the actual cause of "1080p buffers a lot":
                        // the player began at 5.7 Mbps with 3.4 s in hand, one slow side-load
                        // (a 1.1 s subtitle fetch) drained it and it stalled, which then looked
                        // like the rendition being too heavy. Measured throughput at 1080p is
                        // 125+ Mbps, so the fix is a real cushion, not a lower rendition.
                        if (wantsUhd || savedQuality != null) 10_000 else 3_000,
                        8_000,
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
                .setMaxVideoSize(
                    if (savedQuality != null) savedQuality * 16 / 9 else 1280,
                    savedQuality ?: 720,
                )
                .setMaxVideoBitrate(savedQuality?.let { Int.MAX_VALUE } ?: AUTO_MAX_BITRATE)
                // An explicit pin also sets a MIN floor. Without it ABR downshifted a pinned 1080p
                // to 720p the instant the player re-buffered after a swap (measured on the TV: the
                // standby rendered 1080, then a buffering blip left it on 720 for good).
                .apply {
                    // MIN floor only for 1080p-class pins (see PlaybackPolicy.pinFloor): a 4K target
                    // gets (0,0) so the 1080 segments it serves while climbing stay eligible.
                    if (savedQuality != null) {
                        val (fw, fh) = PlaybackPolicy.pinFloor(savedQuality)
                        setMinVideoSize(fw, fh)
                    }
                }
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
    // How far ahead the buffer has downloaded: the difference between "paused" and "about to
    // stall", and the fastest way for a user to see the link keeping up.
    var buffered by remember { mutableStateOf(0L) }
    var audioLang by remember { mutableStateOf("?") }
    var subsOn by remember { mutableStateOf(false) }
    var showControls by remember { mutableStateOf(true) }
    val focusRequester = remember { FocusRequester() }

    // In-player OSD state. Focus is handled explicitly (not by Compose focus traversal): the
    // video surface is a full-screen focusable node, so direction keys are interpreted here.
    // controlsActive = the OSD has the D-pad; menu = an option list is open on top of it.
    var menu by remember { mutableStateOf<PlayerMenu?>(null) }
    var controlsActive by remember { mutableStateOf(false) }
    var controlIndex by remember { mutableStateOf(0) }   // 0 = Subtitles, 1 = Quality
    var menuIndex by remember { mutableStateOf(0) }
    var currentQuality by remember(attemptKey) { mutableStateOf(savedQuality) }
    // A rendition switch flushes/refills the buffer and can produce a single BUFFERING event
    // that is not a real stall. Ignore stalls shortly after a switch, otherwise picking 1080p
    // instantly "proves" 1080p is bad and steps itself back down (observed).
    var lastQualityChangeMs by remember(attemptKey) { mutableStateOf(0L) }
    // Shown in the OSD while the edge cache is being warmed for a 1080p/4K promotion.
    var warming by remember(attemptKey) { mutableStateOf<String?>(null) }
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

    LaunchedEffect(warmVariant) {
        val variant = warmVariant ?: return@LaunchedEffect
        withContext(Dispatchers.IO) {
            SegmentWarmer.warmLoop(
                variantUrl = variant,
                referer = referer,
                positionMs = { warmPosMs.get() },
                shouldStop = { warmEnded.get() },
            ) { aheadNow ->
                warmAhead.set(aheadNow)
                warming = "warm ${if (aheadNow < promoteAt) "$aheadNow/$promoteAt" else "ready"}"
            }
        }
    }
    // True once the first frame is up and the "start on the lightest rendition" constraint has
    // been released (declared outside the player so a failover attempt resets it).
    var releasedStart by remember(attemptKey) { mutableStateOf(false) }
    var qualityChoices by remember { mutableStateOf<List<QualityChoice>>(emptyList()) }
    var subtitleChoices by remember { mutableStateOf<List<SubtitleChoice>>(emptyList()) }
    val menuListState = rememberLazyListState()

    // Keep the highlighted option on screen while the D-pad walks a long subtitle list.
    LaunchedEffect(menu, menuIndex) {
        if (menu != null) runCatching { menuListState.animateScrollToItem(menuIndex) }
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
                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                    .buildUpon()
                    .setMinVideoSize(0, 0)
                    .setMaxVideoSize(1280, 720)
                    .build()
                currentQuality = 720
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
                }
                // STATE_ENDED = the episode reached its last frame (not a failure).
                if (state == Player.STATE_ENDED) {
                    warmEnded.set(true)
                    onEnded()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                onError(error.errorCodeName)
            }
        })
        if (adoptedPlayer == null) {
            // Adopted standby players already have their media source prepared and playing.
            exoPlayer.setMediaSource(sourceFactory.createMediaSource(buildMediaItem(hlsUrl, subtitles, mimeType)))
            exoPlayer.prepare()
        }

        // A saved 1080p/4K preference starts on that rendition, which on a cold CDN is exactly
        // the case that used to stall. Warm its segments in the background immediately, so the
        // buffer fills from the edge instead of from a 1.2-1.9 Mbps origin pull.
        if ((savedQuality ?: 0) >= 1080) {
            scope.launch {
                val variant = withContext(Dispatchers.IO) {
                    EngineApi.renditionUrl(hlsUrl, referer, savedQuality!!)
                }
                if (variant != null) {
                    // Only warm a link that could plausibly sustain it, and warm it CO-OPERATIVELY.
                    //
                    // The old unconditional warm competed with ExoPlayer for the same origin and
                    // made a cold title worse, not better. SegmentWarmer here is a single batch that
                    // stops as soon as a stall is observed, so a starving link does not get a second
                    // consumer.
                    withContext(Dispatchers.IO) {
                        SegmentWarmer.warm(
                            variantUrl = variant,
                            referer = referer,
                            fromSegment = (startPositionMs / 4_000L).toInt(),
                            shouldStop = { lastMbps in 0.01..1.5 },
                        ) { n -> warming = "warming ${heightLabel(savedQuality!!)} $n/${SegmentWarmer.TARGET_AHEAD}" }
                    }
                    warming = null
                    if (lastMbps !in 0.01..1.5) warmVariant = variant
                }
            }
        }

        // A saved quality is a PREFERENCE, not a promise: if the user last picked 4K and this
        // stream tops out at 1080p, honouring 2160p kept the ceiling at 3840x2160, enabled the
        // heavy rendition and made the selector flap (measured: ratio 0.94, 11 switches, 1
        // rebuffer on a 1080p-max source). Clamp to the stream's real maximum and persist it.
        if (savedQuality != null) {
            // NOTE: must be off the main thread - a blocking fetch here throws
            // NetworkOnMainThreadException, which the helper swallows into an empty list, and
            // the clamp silently did nothing (measured: still flapping at 2160p bounds).
            val rendered = withContext(Dispatchers.IO) {
                EngineApi.renditions(hlsUrl, referer)
            }
            val streamMax = rendered.maxOfOrNull { it.height } ?: 0
            // Logged because an empty list is otherwise invisible: it means the master carried no
            // STREAM-INF variants (a bare media playlist) and every pin decision is skipped.
            android.util.Log.i(
                "IvriirDiag",
                "renditions attempt$attemptKey n=${rendered.size} " +
                    "heights=${rendered.map { it.height }} streamMax=$streamMax saved=$savedQuality pin=$pinHeight",
            )
            // Report the stream's real ceiling upward: PlayerScreen decides whether vidfast is
            // worth its ~11-13 s mint (only when 4K is wanted AND this stream cannot supply it).
            onStreamMax(streamMax)
            if (streamMax > 0) {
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
                        // NOTE: do NOT persist - the preference is the user's, the clamp is
                        // about this stream. Persisting it downgraded every later title
                        // (measured: a 1080p preference became a permanent 480p cap).
                    }
                    savedQuality > streamMax -> {
                        val nearest = streamMax
                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                            .buildUpon()
                            .setMaxVideoSize(nearest * 16 / 9, nearest)
                            .build()
                        currentQuality = nearest
                        // Same: per-playback clamp only, the saved preference stays intact.
                    }
                }
            }
        }
        // Continue Watching: ExoPlayer buffers a seek issued before the timeline is ready, so the
        // resume point is applied without waiting for STATE_READY.
        if (startPositionMs > 0) exoPlayer.seekTo(startPositionMs)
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
            warmPosMs.set(position)
            audioLang = currentAudioLanguage(exoPlayer)
            subsOn = currentSubtitlesOn(exoPlayer)
            onProgress(position, duration)
            kotlinx.coroutines.delay(500)
        }
    }

    // Auto-hide the OSD, but never while the D-pad is inside it or a menu is open.
    var interaction by remember { mutableStateOf(0) }
    LaunchedEffect(showControls, interaction, menu, controlsActive) {
        if (showControls && menu == null && !controlsActive) {
            kotlinx.coroutines.delay(4000)
            showControls = false
        }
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

    fun openQualityMenu() {
        // Show what the STREAM actually has, parsed from its master playlist. A fixed ladder
        // advertised 4K on sources that top out at 1080p, and selecting it silently played
        // 1080p. Heights are still merged in from Tracks as a fallback.
        val present = sortedSetOf<Int>()
        for (group in exoPlayer.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                if (f.height > 0) present.add(f.height)
            }
        }
        val auto = QualityChoice(null, "Auto (720p - smoothest on WiFi)", currentQuality == null)
        qualityChoices = listOf(auto) + present.sortedDescending().map {
            QualityChoice(it, heightLabel(it), currentQuality == it)
        }
        // 1080p switch row, for the same reason as the 4K one below: a source that tops out at 720p
        // (vixsrc) has NO 1080p rung, so a 1080 preference was unreachable - measured on the TV, the
        // menu listed only Auto/720p/480p/2160p and there was nothing to pick for 1080.
        //
        // Condition keys on the ROWS already listed, not on ExoPlayer's tracks: tracks report what
        // the DECODER can do (a 1080 format is present even on a 720p vixsrc stream), so a tracks
        // check hid this row exactly where it was needed. No listed height >= 1080 means this stream
        // genuinely cannot offer one.
        val offers1080 = present.any { it >= 1080 }
        android.util.Log.i("IvriirDiag", "qualitymenu present=$present vidfast=$alreadyVidfast offers1080=$offers1080 cur=$currentQuality")
        if (!alreadyVidfast && !offers1080 && currentQuality != 2160) {
            qualityChoices = qualityChoices + QualityChoice(
                1080,
                LABEL_SWITCH_1080,
                false,
                vidfast = true,
            )
        }
        // The 4K row must be present IMMEDIATELY, not only after the master playlist parses.
        //
        // WHY: the row used to be appended inside the `if (parsed.isNotEmpty())` branch below, so a
        // slow or failed renditions() call meant the menu never offered 4K at all - measured in the
        // sweep as "2160p unreachable" on titles whose master fetch was slow. 4K comes from a
        // DIFFERENT source (VidfastDirect), so it does not depend on this stream's variants and
        // has no business waiting for them. Shown whenever we are not already on 4K.
        if (!alreadyVidfast && currentQuality != 2160) {
            qualityChoices = qualityChoices + QualityChoice(
                2160,
                LABEL_SWITCH_2160,
                false,
                vidfast = true,
            )
        }
        subtitleChoices = emptyList()
        menuIndex = 0
        menu = PlayerMenu.Quality
        bump()
        // Replace the provisional list with the parsed one as soon as the master arrives.
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                EngineApi.renditions(hlsUrl, referer)
            }
            if (parsed.isNotEmpty()) {
                val entries = parsed.map { r ->
                    val tag = when {
                        r.codecs.contains("hvc1", true) || r.codecs.contains("hev1", true) -> " HEVC"
                        r.codecs.contains("av01", true) -> " AV1"
                        // A 2160p AVC rendition is the marginal path on this SoC: it decodes (measured
                        // 180 s, 0 rebuffers, 0 dropped frames) but it is the heaviest ladder entry
                        // and there is no HEVC 4K in this pipeline, so say so rather than imply 4K
                        // is free. Auto stays at 720p regardless.
                        r.height >= 2160 -> " - experimental"
                        else -> ""
                    }
                    QualityChoice(r.height, "${heightLabel(r.height)}$tag (${r.bitrateKbps} kbps)",
                        currentQuality == r.height)
                }.toMutableList()
                // Re-append the switch rows. They are source switches, not variants, so they stay
                // available even when this stream tops out lower - and they must be re-added here
                // because this block REPLACES the provisional list built above.
                if (!alreadyVidfast && currentQuality != 2160) {
                    if (entries.none { (it.height ?: 0) >= 1080 }) {
                        entries += QualityChoice(1080, LABEL_SWITCH_1080, false, vidfast = true)
                    }
                    if (entries.none { (it.height ?: 0) >= 2160 }) {
                        entries += QualityChoice(2160, LABEL_SWITCH_2160, false, vidfast = true)
                    }
                }
                qualityChoices = listOf(auto) + entries
            }
        }
    }

    fun openSubtitleMenu() {
        val choices = ArrayList<SubtitleChoice>()
        val groups = exoPlayer.currentTracks.groups
        for ((g, group) in groups.withIndex()) {
            if (group.type != C.TRACK_TYPE_TEXT) continue
            for (i in 0 until group.length) {
                val f = group.getTrackFormat(i)
                val lang = if (f.language.isNullOrEmpty() || f.language == "und") "" else " (${f.language})"
                val label = (f.label ?: "Track ${i + 1}") + lang
                choices.add(SubtitleChoice(g, i, label, group.isTrackSelected(i)))
            }
        }
        subtitleChoices = choices
        qualityChoices = emptyList()
        menuIndex = 0
        menu = PlayerMenu.Subtitles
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
        // Warm only when the link actually needs it.
        //
        // The warm gate exists because a COLD origin serves ~1-2 Mbps, so switching straight to a
        // 4.7 Mbps rendition stalls. But it was applied unconditionally to every 1080p+ choice, so
        // a perfectly fast connection (measured 91-126 Mbps on Shawshank) still paid a 90 s warm
        // loop that could not finish and then silently dropped the switch.
        //
        // lastMbps is the throughput of the segment just fetched for the stream we are playing. If
        // it comfortably exceeds the target rendition, pin immediately: there is nothing to warm.
        val targetKbps = if (height != null) height * 6 else 0   // ~rough AVC kbps per line
        val fastEnough = PlaybackPolicy.fastEnoughFor(height, lastMbps)
        // Cold link: the origin cannot sustain the target at all. Warming would starve playback
        // (it competes for the same ~1-2 Mbps) and pinning cannot help either, because there is no
        // data to decode at that quality.
        //
        // Threshold is an explicit 6 Mbps for 1080p-class asks rather than the derived ~6.5: a
        // measured 1692 kbps cinesrc origin is nowhere near 1080p, and the TV run showed the pin
        // decoding 1080 then draining straight back to 720. Anything under 6 Mbps is the same
        // situation. (4K keeps the derived target, which is far higher anyway.)
        val tooCold = PlaybackPolicy.tooColdFor(height, lastMbps)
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
                warming = "origin only ${"%.1f".format(lastMbps)} Mbps - " +
                    "no alternative available"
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
                val variant = withContext(Dispatchers.IO) {
                    EngineApi.renditionUrl(hlsUrl, referer, height!!)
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
            params.setMaxVideoSize(1920, 1080).setMaxVideoBitrate(AUTO_MAX_BITRATE)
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
            params.setMaxVideoSize(height * 16 / 9, height)
                .setMinVideoSize(0, 0)
                .setMaxVideoBitrate(Int.MAX_VALUE)
        }
        params.setForceLowestBitrate(false)
        exoPlayer.trackSelectionParameters = params.build()
        currentQuality = height
        lastQualityChangeMs = System.currentTimeMillis()
        PlayerPrefs.setQuality(context, height)
        closeMenus()
    }

    fun applySubtitle(choice: SubtitleChoice?) {
        val params = exoPlayer.trackSelectionParameters.buildUpon()
        if (choice == null) {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            params.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            val group = exoPlayer.currentTracks.groups[choice.groupIndex]
            // Media3 1.5 API: one override wins for a track type.
            params.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            params.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, choice.trackIndex))
        }
        exoPlayer.trackSelectionParameters = params.build()
        closeMenus()
    }


    // Controls sit BELOW the video surface in the layout (not drawn over it): a full-screen
    // focusable Box swallows direction keys, so DOWN could never reach the buttons. The controls
    // auto-hide and the video reclaims the space.
    Column(Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val open = menu
                    when (event.key) {
                        Key.DirectionCenter, Key.Enter -> {
                            when {
                                open == PlayerMenu.Quality ->
                                    qualityChoices.getOrNull(menuIndex)?.let { choice ->
                                        // A switch entry is not a rendition of this stream: it asks
                                        // the parent to change the title's SOURCE and pin a height.
                                        if (choice.vidfast) {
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
                                controlsActive ->
                                    if (controlIndex == 0) openSubtitleMenu() else openQualityMenu()
                                else -> {
                                    // Decided on playWhenReady, not isPlaying: isPlaying is false
                                    // while buffering, so one OK during a stall used to look like
                                    // "playing" and PAUSE a stream that was already filling.
                                    if (exoPlayer.playWhenReady) {
                                        exoPlayer.pause(); userPaused = true
                                        lastUserPauseAt = System.currentTimeMillis()
                                    } else { exoPlayer.play(); userPaused = false }
                                    bump()
                                }
                            }
                            true
                        }
                        Key.DirectionLeft -> {
                            when {
                                open != null -> true
                                controlsActive -> { controlIndex = 0; true }
                                else -> { seekBy(-10_000); true }
                            }
                        }
                        Key.DirectionRight -> {
                            when {
                                open != null -> true
                                controlsActive -> { controlIndex = 1; true }
                                else -> { seekBy(10_000); true }
                            }
                        }
                        Key.DirectionDown -> {
                            when {
                                open == PlayerMenu.Quality -> {
                                    menuIndex = (menuIndex + 1).coerceAtMost(qualityChoices.lastIndex.coerceAtLeast(0))
                                    true
                                }
                                open == PlayerMenu.Subtitles -> {
                                    // Last row is always "Off".
                                    menuIndex = (menuIndex + 1).coerceAtMost(subtitleChoices.size)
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
        }

        if (showControls) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xCC000000))
                    .padding(horizontal = 40.dp, vertical = 16.dp),
            ) {
                Text(
                    (warming ?: "") + (if (warming != null) "  -  " else "") +
                        // Three distinct states, because "PAUSED" covered two of them wrongly:
                        //   * isPlaying           -> genuinely rendering frames
                        //   * playWhenReady, idle -> wants to play but has nothing buffered yet
                        //                            (measured after a source swap: the OSD said
                        //                            PAUSED while the next frame was loading)
                        //   * otherwise           -> actually paused
                        "${if (isPlaying) "PLAYING" else if (exoPlayer.playWhenReady) "LOADING" else "PAUSED"}  -  subs: ${if (subsOn) "on" else "off"}" +
                        "  -  audio: $audioLang  -  quality: ${currentQuality?.let(::heightLabel) ?: "auto"}" +
                        "  -  left/right = 10s  -  OK = play/pause  -  down = controls",
                    color = Color(0xFFE8E8F0),
                    fontSize = 15.sp,
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmt(position), color = Color(0xFFB9B9CC), fontSize = 14.sp)
                    Spacer(Modifier.width(12.dp))
                    Box(
                        Modifier
                            .weight(1f)
                            .height(6.dp)
                            .background(Color(0xFF33333F)),
                    ) {
                        val played = if (duration > 0) (position.toFloat() / duration) else 0f
                        val ahead = if (duration > 0) (buffered.toFloat() / duration) else 0f
                        // Buffered-but-not-played shows dim, so a starving buffer is visible.
                        Box(
                            Modifier
                                .fillMaxWidth(ahead.coerceIn(0f, 1f))
                                .height(6.dp)
                                .background(Color(0xFF2F5A3C)),
                        )
                        Box(
                            Modifier
                                .fillMaxWidth(played.coerceIn(0f, 1f))
                                .height(6.dp)
                                .background(Color(0xFF7BD88F)),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(fmt(duration), color = Color(0xFFB9B9CC), fontSize = 14.sp)
                }

                // Option list for the open menu (quality or subtitles), above the buttons.
                menu?.let { open ->
                    Spacer(Modifier.height(14.dp))
                    Text(
                        if (open == PlayerMenu.Quality) "QUALITY" else "SUBTITLES",
                        color = Color(0xFF8A8AA0),
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(
                        state = menuListState,
                        modifier = Modifier.heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (open == PlayerMenu.Quality) {
                            itemsIndexed(qualityChoices) { index, choice ->
                                MenuRow(
                                    label = choice.label,
                                    selected = choice.selected,
                                    highlighted = menuIndex == index,
                                ) { if (choice.vidfast) onRequestVidfast(choice.height ?: 1080) else applyQuality(choice.height) }
                            }
                        } else {
                            itemsIndexed(subtitleChoices) { index, choice ->
                                MenuRow(
                                    label = choice.label,
                                    selected = choice.selected,
                                    highlighted = menuIndex == index,
                                ) { applySubtitle(choice) }
                            }
                            item {
                                MenuRow(
                                    label = "Off",
                                    selected = !subsOn,
                                    highlighted = menuIndex == subtitleChoices.size,
                                ) { applySubtitle(null) }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlayerButton(
                        label = "Subtitles: ${if (subsOn) "on" else "off"}",
                        highlighted = controlsActive && controlIndex == 0,
                    ) { openSubtitleMenu() }
                    Spacer(Modifier.width(12.dp))
                    PlayerButton(
                        label = "Quality: ${currentQuality?.let(::heightLabel) ?: "auto"}",
                        highlighted = controlsActive && controlIndex == 1,
                    ) { openQualityMenu() }
                    Spacer(Modifier.width(20.dp))
                    Text(
                        "UP = video   -   BACK = exit   -   1080p/4K can re-buffer on WiFi",
                        color = Color(0xFF7A7A90),
                        fontSize = 13.sp,
                    )
                }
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

/** Small pill button in the player's control bar. */
@Composable
private fun PlayerButton(label: String, highlighted: Boolean = false, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.colors(
            containerColor = if (highlighted) Color(0xFF3C5A46) else Color(0xFF2A2A36),
        ),
    ) {
        Box(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
            Text(label, color = Color(0xFFE8E8F0), fontSize = 15.sp)
        }
    }
}

/** One row in a player menu: label plus a marker for the current choice. */
@Composable
private fun MenuRow(
    label: String,
    selected: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.colors(
            containerColor = if (highlighted) Color(0xFF3C5A46) else if (selected) Color(0xFF26402E) else Color(0xFF1A1A24),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = if (selected) Color(0xFF7BD88F) else Color(0xFFE8E8F0), fontSize = 15.sp)
            Spacer(Modifier.weight(1f))
            if (selected) Text("selected", color = Color(0xFF7BD88F), fontSize = 13.sp)
        }
    }
}

/** Build the MediaItem with external subtitle tracks attached. */
private fun buildMediaItem(hlsUrl: String, subtitles: List<EngineApi.Subtitle>, mimeType: String? = null): MediaItem {
    val builder = MediaItem.Builder().setUri(hlsUrl)
    if (mimeType != null) builder.setMimeType(mimeType)
    if (subtitles.isNotEmpty()) {
        val configs = subtitles.map { s ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s.url))
                .setMimeType(if (s.mimeType == "text/vtt") MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP)
                .setLanguage(s.lang)
                .setLabel(s.label)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }
        builder.setSubtitleConfigurations(configs)
    }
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebPlayer(embedUrl: String) {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.userAgentString =
                    "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                webViewClient = WebViewClient()
                loadUrl(
                    embedUrl,
                    mapOf("Referer" to "https://7movies.ws/", "Origin" to "https://7movies.ws"),
                )
            }
        },
    )
}