package com.ivriir.tv

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag

/**
 * Strip decorative leading glyphs from a visible label so TalkBack never reads a symbol name
 * ("black right-pointing triangle", "horizontal ellipsis") before the words.
 */
internal fun spokenLabel(visible: String): String =
    visible.trim()
        .trimStart(
            '\u25b6', '\u25b8', '\u2026', '\u2713', '+', '\u2016', '\u25cf', '\u2116',
            '\u00ab', '\u00bb', '\u2190', '\u2192', '\u2191', '\u2193',
        )
        .trim()

/**
 * Attach an explicit accessibility label + role to a focusable/clickable control WITHOUT merging
 * descendants. The visible text stays in the accessibility node tree (the QA harness reads it for
 * geometry and OCR), while TalkBack reads [label] for the focused control. For custom-focusable
 * controls without `clickable`, pass [click] so accessibility activation performs the same action.
 */
internal fun Modifier.sgA11y(
    label: String,
    role: Role = Role.Button,
    selectedState: Boolean? = null,
    state: String? = null,
    click: (() -> Unit)? = null,
    live: Boolean = false,
): Modifier = this.semantics {
    contentDescription = label
    this.role = role
    if (selectedState != null) selected = selectedState
    if (state != null) stateDescription = state
    if (click != null) onClick { click(); true }
    if (live) liveRegion = LiveRegionMode.Polite
}

/**
 * Replace child semantics with one clean spoken label — for cards/badges/icon boxes whose visual
 * children (glyphs, poster art, rank badges, meta) would otherwise be read as a pile of symbols.
 * Keep the clickable modifier BEFORE this one so pointer/D-pad input still reaches it, and pass
 * [click] so accessibility activation has an explicit action even though child semantics are gone.
 */
internal fun Modifier.sgClearA11y(
    label: String,
    role: Role = Role.Button,
    selectedState: Boolean? = null,
    state: String? = null,
    testTagValue: String? = null,
    click: (() -> Unit)? = null,
    enabledState: Boolean = true,
): Modifier = this.clearAndSetSemantics {
    contentDescription = label
    this.role = role
    if (selectedState != null) selected = selectedState
    if (state != null) stateDescription = state
    if (testTagValue != null) testTag = testTagValue
    if (click != null) onClick { click(); true }
    if (!enabledState) disabled()
}

/** Polite live region: TalkBack announces when [text] changes, without stealing input focus. */
internal fun Modifier.sgLive(text: String): Modifier = this.semantics {
    liveRegion = LiveRegionMode.Polite
    contentDescription = text
}

/** Spoken description on a non-interactive text node (e.g. the player state footer). */
internal fun Modifier.sgA11yText(label: String): Modifier = this.semantics {
    contentDescription = label
}

/** Polite live region on a text node: announces the node's own text when it changes. */
internal fun Modifier.sgLiveRegion(): Modifier = this.semantics {
    liveRegion = LiveRegionMode.Polite
}

/**
 * Hide a purely decorative glyph/box from the accessibility tree (it still draws normally).
 * TalkBack stops reading symbol characters like "▸", "⌂", "↗" or a progress bar as content.
 */
internal fun Modifier.sgDecorative(): Modifier = this.clearAndSetSemantics { }
