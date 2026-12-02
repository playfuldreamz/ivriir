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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.tv.material3.darkColorScheme
import kotlinx.coroutines.Dispatchers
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
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                App()
            }
        }
    }
}

private sealed interface Screen {
    data object Search : Screen
    data class Player(val title: String, val embedUrl: String, val provider: String) : Screen
}

@Composable
private fun App() {
    var screen by remember { mutableStateOf<Screen>(Screen.Search) }
    BackHandler(enabled = screen is Screen.Player) { screen = Screen.Search }

    when (val s = screen) {
        Screen.Search -> SearchScreen(onPlay = { title, url, provider ->
            screen = Screen.Player(title, url, provider)
        })
        is Screen.Player -> PlayerScreen(s.title, s.embedUrl, s.provider) { screen = Screen.Search }
    }
}

@Composable
private fun SearchScreen(onPlay: (String, String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<EngineApi.Item>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun doSearch(raw: String) {
        val q = raw.trim().ifEmpty { "dune" }
        scope.launch {
            loading = true
            error = null
            try {
                results = withContext(Dispatchers.IO) { EngineApi.search(q) }
            } catch (e: Exception) {
                error = e.message ?: "search failed"
                results = emptyList()
            } finally {
                loading = false
            }
        }
    }

    fun play(item: EngineApi.Item) {
        scope.launch {
            loading = true
            error = null
            try {
                val opts = withContext(Dispatchers.IO) {
                    EngineApi.playOptions(item.tmdbId, item.type)
                }
                val best = opts.firstOrNull { it.playable } ?: opts.firstOrNull()
                if (best != null) onPlay(item.title, best.embedUrl, best.provider)
                else error = "no playable source for ${item.title}"
            } catch (e: Exception) {
                error = e.message
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { doSearch("dune") }   // start with something on screen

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
            TvButton(if (loading) "Working…" else "Refresh") { doSearch(query) }
        }

        Spacer(Modifier.height(20.dp))
        error?.let {
            Text("Engine: $it", color = Color(0xFFFF8A80), fontSize = 16.sp)
            Spacer(Modifier.height(12.dp))
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(results) { item ->
                ResultRow(item) { play(item) }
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
                    listOfNotNull(item.year, item.type.uppercase(), item.rating?.let { "★ $it" })
                        .joinToString("  ·  "),
                    color = Color(0xFF8A8AA0),
                    fontSize = 15.sp,
                )
            }
            Text("PLAY", color = Color(0xFF7BD88F), fontSize = 16.sp)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PlayerScreen(
    title: String,
    embedUrl: String,
    provider: String,
    onExit: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = Color(0xFFE8E8F0), fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            Text("via $provider", color = Color(0xFF6F6F85), fontSize = 14.sp)
            Spacer(Modifier.width(16.dp))
            Text("BACK = exit", color = Color(0xFF6F6F85), fontSize = 14.sp)
        }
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
                    // The player gates some requests on the parent origin, which a bare
                    // WebView load does not send.
                    loadUrl(
                        embedUrl,
                        mapOf(
                            "Referer" to "https://7movies.ws/",
                            "Origin" to "https://7movies.ws",
                        ),
                    )
                }
            },
        )
    }
    BackHandler { onExit() }
}
