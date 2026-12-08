package com.ivriir.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/** What the Home header shows about updates. */
sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data object UpToDate : UpdateUiState
    data class Available(val versionName: String, val notes: String, val size: Long?) : UpdateUiState
    data class Downloading(val versionName: String, val percent: Int) : UpdateUiState
    data class Ready(val versionName: String) : UpdateUiState
    data class Failed(val reason: String) : UpdateUiState
}

/**
 * D-pad overlay for an available update: release notes, size, Update / Later.
 *
 * Uses the workspace-wide Signal Guide surface, scale and buttons — the old rounded pills and
 * ad-hoc colors belonged to the pre-lock skin. BACK is handled by the caller (same as Later).
 */
@Composable
fun UpdatePrompt(
    versionName: String,
    notes: String,
    size: Long?,
    percent: Int?,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
) {
    // Focus starts on Update now and must not escape: without a requester the D-pad walked out of
    // the prompt into the catalogue behind it and OK did nothing (measured on the Fire TV).
    // Home requests focus on its first card only after the rows finish loading, which can be
    // seconds later, so keep retrying until the button actually holds focus, then stop.
    val first = remember { FocusRequester() }
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repeat(30) {
            if (held) return@LaunchedEffect
            delay(100)
            runCatching { first.requestFocus() }
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            // Solid backing so the rows behind do not show through the notes.
            .background(SG.panel)
            .border(1.dp, SG.line)
            .padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SgLabel("UPDATE AVAILABLE", color = SG.signal, size = ST.meta)
        Text(
            "Update to $versionName",
            color = SG.ink,
            fontSize = ST.display.sp,
            letterSpacing = (-0.5).sp,
        )
        val sub = buildString {
            if (size != null && size > 0) append("${size / 1024 / 1024} MB  \u00b7  ")
            append("downloads, then the TV installer opens")
        }
        Text(sub, color = SG.muted, fontSize = ST.body.sp)
        if (percent != null) {
            Text(
                "Downloading $percent%",
                color = SG.signal,
                fontSize = ST.value.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(4.dp))
        }
        if (notes.isNotBlank()) {
            Text(
                notes.trim(),
                color = SG.ink,
                fontSize = ST.body.sp,
                maxLines = 10,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .height(190.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            SgPrimaryButton(
                label = "UPDATE NOW",
                onClick = onUpdate,
                focusRequester = first,
                onFocused = { held = it },
            )
            SgButton("LATER", onClick = onLater)
        }
    }
}
