package com.ivriir.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text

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
 * BACK is handled by the caller (it closes this, same as Later).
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
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xF00B0B0F))
            .padding(horizontal = 56.dp, vertical = 40.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Update to $versionName", color = Color(0xFFE8E8F0), fontSize = 30.sp)
        val sub = buildString {
            if (size != null && size > 0) append("${size / 1024 / 1024} MB  -  ")
            append("downloads, then the TV installer opens")
        }
        Text(sub, color = Color(0xFF8A8AA0), fontSize = 16.sp)
        if (percent != null) {
            Text("Downloading $percent%", color = Color(0xFF9CE0A0), fontSize = 18.sp)
            Spacer(Modifier.height(4.dp))
        }
        if (notes.isNotBlank()) {
            Text(
                notes.trim(),
                color = Color(0xFFB9B9CC),
                fontSize = 15.sp,
                maxLines = 10,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .height(190.dp)
                    .verticalScroll(rememberScrollState()),
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            PromptButton("Update now", onUpdate)
            PromptButton("Later", onLater)
        }
    }
}

/** Focusable pill button (TvButton is private to MainActivity, so this is self-contained). */
@Composable
private fun PromptButton(label: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Text(
        label,
        color = if (focused) Color(0xFF0B0B0F) else Color(0xFFE8E8F0),
        fontSize = 18.sp,
        modifier = Modifier
            .background(if (focused) Color(0xFF9CE0A0) else Color(0xFF1C1C26), RoundedCornerShape(22.dp))
            .focusable()
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown &&
                    (e.key == Key.DirectionCenter || e.key == Key.Enter)
                ) { onClick(); true } else false
            }
            .padding(horizontal = 22.dp, vertical = 12.dp),
    )
}

/** Small header badge: only drawn when there is something to say. */
@Composable
fun UpdateBadge(state: UpdateUiState, onCheck: () -> Unit) {
    when (state) {
        UpdateUiState.Idle -> Text(
            "Check for update",
            color = Color(0xFF8A8AA0),
            fontSize = 14.sp,
            modifier = Modifier
                .background(Color(0xFF1C1C26), RoundedCornerShape(16.dp))
                .clickable { onCheck() }
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
        UpdateUiState.Checking -> Text("checking...", color = Color(0xFF8A8AA0), fontSize = 14.sp)
        UpdateUiState.UpToDate -> Text("up to date", color = Color(0xFF6F6F85), fontSize = 14.sp)
        is UpdateUiState.Available ->
            Text(
                "UPDATE ${state.versionName}",
                color = Color(0xFF0B0B0F),
                fontSize = 14.sp,
                modifier = Modifier
                    .background(Color(0xFF9CE0A0), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        is UpdateUiState.Downloading -> Text("downloading ${state.percent}%", color = Color(0xFF9CE0A0), fontSize = 14.sp)
        is UpdateUiState.Ready -> Text("ready to install", color = Color(0xFF9CE0A0), fontSize = 14.sp)
        is UpdateUiState.Failed -> Text("update: ${state.reason}", color = Color(0xFFFF8A80), fontSize = 13.sp)
    }
}
