package com.ivriir.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay

/**
 * "Who's watching" — local profile picker + creator + optional PIN pad, inside the locked
 * C — Signal Guide language (bordered cards, mono labels, one signal green, amber for the kids
 * cap and warnings). No account, no network: everything is on this device.
 *
 * Selecting a different profile switches immediately when no PIN is set, otherwise the 4-digit
 * PIN pad gates the switch. A profile editor creates name/avatar/kids profiles; the kids toggle
 * shows the exact maturity cap (movies <= PG, series <= TV-PG) before saving.
 */
@Composable
internal fun ProfilesScreen(
    onProfileSwitched: () -> Unit,
) {
    val ctx = LocalContext.current
    var profiles by remember { mutableStateOf(Profiles.list(ctx)) }
    var activeId by remember { mutableStateOf(Profiles.activeId(ctx)) }
    var hasPin by remember { mutableStateOf(Profiles.hasPin(ctx)) }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requester(id: String): FocusRequester = requesters.getOrPut(id) { FocusRequester() }

    var creating by remember { mutableStateOf(false) }
    var editName by remember { mutableStateOf("") }
    var nameCustom by remember { mutableStateOf(false) }
    var editAvatar by remember { mutableStateOf(0) }
    var editKids by remember { mutableStateOf(false) }
    val nameFocus = remember { FocusRequester() }
    val avatarFocus = remember { FocusRequester() }
    val kidsFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val digitFocus = remember { FocusRequester() }
    var pendingFocusId by remember { mutableStateOf<String?>(null) }

    // PIN pad: "set" (create a PIN), "clear" (verify then turn it off), "switch" (verify then switch).
    var pinMode by remember { mutableStateOf<String?>(null) }
    var pinEntry by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var pendingSwitchId by remember { mutableStateOf<String?>(null) }

    fun switchNow(id: String) {
        val target = profiles.firstOrNull { it.id == id } ?: return
        Profiles.setActive(ctx, id)
        activeId = id
        android.util.Log.i(
            "IvriirDiag",
            "profile switch id=${target.id} name=${target.name} kids=${target.kids} cap=${target.capParam ?: "none"}",
        )
        onProfileSwitched()
    }

    fun trySwitch(id: String) {
        if (id == activeId) return
        if (Profiles.hasPin(ctx)) {
            pendingSwitchId = id
            pinEntry = ""
            pinError = null
            pinMode = "switch"
        } else {
            switchNow(id)
        }
    }

    fun closeOverlays() {
        creating = false
        pinMode = null
        pinEntry = ""
        pinError = null
        pendingSwitchId = null
        pendingFocusId = activeId
    }

    // BACK closes the editor / PIN pad first; only a second BACK leaves the screen (App handler).
    BackHandler(enabled = creating || pinMode != null) { closeOverlays() }

    // Focus follows the open state: active card on entry, avatar on edit, digit 1 on the PIN pad,
    // the newly created card after save, and back to the active card after closing an overlay.
    LaunchedEffect(creating, pinMode, profiles.size) {
        delay(160)
        when {
            creating -> runCatching { avatarFocus.requestFocus() }
            pinMode != null -> runCatching { digitFocus.requestFocus() }
            pendingFocusId != null -> {
                val id = pendingFocusId
                pendingFocusId = null
                runCatching { requester(id ?: activeId).requestFocus() }
            }
            else -> runCatching { requester(activeId).requestFocus() }
        }
    }

    fun saveNew() {
        val p = Profiles.add(ctx, editName, editAvatar, editKids)
        profiles = Profiles.list(ctx)
        creating = false
        pendingFocusId = p.id
        android.util.Log.i(
            "IvriirDiag",
            "profile add id=${p.id} name=${p.name} kids=${p.kids} avatar=${p.avatar}",
        )
    }

    fun onPinDigit(d: Char) {
        if (pinEntry.length >= 4) return
        pinEntry += d
        pinError = null
        if (pinEntry.length < 4) return
        when (pinMode) {
            "set" -> {
                Profiles.setPin(ctx, pinEntry)
                hasPin = true
                android.util.Log.i("IvriirDiag", "profile pin set")
                pinMode = null
                pinEntry = ""
                pendingFocusId = activeId
            }
            "clear" -> {
                if (Profiles.checkPin(ctx, pinEntry)) {
                    Profiles.clearPin(ctx)
                    hasPin = false
                    android.util.Log.i("IvriirDiag", "profile pin cleared")
                    pinMode = null
                    pinEntry = ""
                    pendingFocusId = activeId
                } else {
                    pinError = "WRONG PIN"
                    pinEntry = ""
                }
            }
            "switch" -> {
                val target = pendingSwitchId
                if (target != null && Profiles.checkPin(ctx, pinEntry)) {
                    pinMode = null
                    pinEntry = ""
                    pendingSwitchId = null
                    switchNow(target)
                } else {
                    pinError = "WRONG PIN"
                    pinEntry = ""
                }
            }
        }
    }

    Column(
        Modifier.fillMaxSize().background(SG.bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgLabel("\u25b8", color = SG.signal, size = 12)
            Spacer(Modifier.width(6.dp))
            SgLabel("WHO'S WATCHING", color = SG.ink, size = ST.section)
            Spacer(Modifier.width(12.dp))
            SgLabel("PROFILES STAY ON THIS DEVICE", size = ST.micro)
        }
        Spacer(Modifier.height(14.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            profiles.forEach { p ->
                ProfileCard(
                    profile = p,
                    active = p.id == activeId,
                    focusRequester = requester(p.id),
                    onClick = { trySwitch(p.id) },
                )
            }
        }
        Spacer(Modifier.height(16.dp))

        if (creating) {
            ProfileEditor(
                name = editName,
                onName = {
                    editName = it.replace("\n", " ").take(20)
                    nameCustom = true
                },
                avatar = editAvatar,
                onAvatarCycle = { editAvatar = (editAvatar + 1) % Profiles.AVATARS.size },
                kids = editKids,
                onKidsToggle = {
                    editKids = !editKids
                    if (!nameCustom) editName = if (editKids) "KIDS" else "PROFILE ${profiles.size + 1}"
                },
                nameFocus = nameFocus,
                avatarFocus = avatarFocus,
                kidsFocus = kidsFocus,
                saveFocus = saveFocus,
                cancelFocus = cancelFocus,
                onSave = { saveNew() },
                onCancel = { closeOverlays() },
            )
        } else if (pinMode != null) {
            val title = when (pinMode) {
                "set" -> "SET A NEW 4-DIGIT PIN"
                "clear" -> "ENTER PIN TO TURN THE PIN OFF"
                else -> {
                    val target = profiles.firstOrNull { it.id == pendingSwitchId }
                    "ENTER PIN TO SWITCH TO ${(target?.name ?: "PROFILE").uppercase()}"
                }
            }
            PinPad(
                title = title,
                entry = pinEntry,
                error = pinError,
                digitFocus = digitFocus,
                onDigit = { onPinDigit(it) },
                onDelete = { pinEntry = pinEntry.dropLast(1) },
                onCancel = { closeOverlays() },
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SgButton(
                    label = "+ NEW PROFILE",
                    onClick = {
                        editName = "PROFILE ${profiles.size + 1}"
                        nameCustom = false
                        editAvatar = profiles.size % Profiles.AVATARS.size
                        editKids = false
                        creating = true
                    },
                )
                Spacer(Modifier.width(10.dp))
                SgButton(
                    label = if (hasPin) "PIN \u00b7 ON" else "PIN \u00b7 OFF",
                    go = hasPin,
                    onClick = {
                        pinEntry = ""
                        pinError = null
                        pinMode = if (hasPin) "clear" else "set"
                    },
                )
                Spacer(Modifier.width(10.dp))
                SgLabel(
                    if (hasPin) "OK ON PIN = TURN OFF (ASKS PIN)" else "OK ON PIN = SET 4-DIGIT PIN",
                    size = ST.micro,
                )
                Spacer(Modifier.width(16.dp))
                SgLabel("OK = SWITCH PROFILE   \u00b7   BACK = HOME", size = ST.micro)
            }
        }
        Spacer(Modifier.height(14.dp))
        SgLabel(
            "KIDS PROFILES ONLY SHOW MOVIES UP TO PG AND SERIES UP TO TV-PG; EACH PROFILE KEEPS ITS OWN CONTINUE WATCHING, MY LIST AND SAVED QUALITY.",
            size = ST.micro,
            maxLines = 2,
        )
    }
}

@Composable
private fun ProfileCard(
    profile: Profiles.Profile,
    active: Boolean,
    focusRequester: FocusRequester,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.width(158.dp)
            .border(2.dp, if (focused) SG.signal else Color.Transparent)
            .onFocusChanged { focused = it.isFocused }
            .focusRequester(focusRequester)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                testTag = "profile:${profile.id}"
                contentDescription = (if (profile.kids) "Kids profile " else "Profile ") + profile.name
            }
            .padding(2.dp),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .border(1.dp, if (focused) SG.signal else SG.line)
                .background(if (focused) SG.panel else SG.bg)
                .padding(14.dp),
        ) {
            Box(
                Modifier.size(64.dp).border(1.dp, SG.line).background(SG.panel),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    profile.avatarGlyph,
                    color = if (profile.kids) SG.amber else SG.signal,
                    fontSize = 26.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            SgLabel(profile.name.uppercase(), color = SG.ink, size = ST.section, maxLines = 1)
            Spacer(Modifier.height(3.dp))
            if (profile.kids) {
                SgLabel("KIDS \u00b7 " + Profiles.capLabel(Profiles.CAP_PG), color = SG.amber, size = ST.micro, maxLines = 1)
            } else {
                SgLabel("ADULT \u00b7 NO CAP", color = SG.muted, size = ST.micro, maxLines = 1)
            }
            Spacer(Modifier.height(6.dp))
            SgLabel(
                if (active) "\u25cf ACTIVE" else "OK = SWITCH",
                color = if (active) SG.signal else SG.muted,
                size = ST.micro,
            )
        }
    }
}

@Composable
private fun ProfileEditor(
    name: String,
    onName: (String) -> Unit,
    avatar: Int,
    onAvatarCycle: () -> Unit,
    kids: Boolean,
    onKidsToggle: () -> Unit,
    nameFocus: FocusRequester,
    avatarFocus: FocusRequester,
    kidsFocus: FocusRequester,
    saveFocus: FocusRequester,
    cancelFocus: FocusRequester,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().border(1.dp, SG.line).background(SG.panel).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgLabel("\u25b8", color = SG.signal, size = 12)
            Spacer(Modifier.width(6.dp))
            SgLabel("NEW PROFILE", color = SG.ink, size = ST.section)
            Spacer(Modifier.weight(1f))
            SgLabel("BACK = CANCEL", size = ST.micro)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            var avatarFocused by remember { mutableStateOf(false) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(64.dp)
                        .border(2.dp, if (avatarFocused) SG.signal else SG.line)
                        .background(SG.bg)
                        .onFocusChanged { avatarFocused = it.isFocused }
                        .focusProperties {
                            right = nameFocus
                            down = kidsFocus
                        }
                        .focusRequester(avatarFocus)
                        .clickable(onClick = onAvatarCycle),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        Profiles.AVATARS[avatar.coerceIn(0, Profiles.AVATARS.size - 1)],
                        color = SG.signal,
                        fontSize = 26.sp,
                    )
                }
                Spacer(Modifier.height(4.dp))
                SgLabel("AVATAR \u00b7 OK = NEXT", size = ST.micro)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.width(340.dp)) {
                SgLabel("NAME", size = ST.micro)
                Spacer(Modifier.height(4.dp))
                var nameFocused by remember { mutableStateOf(false) }
                Box(
                    Modifier.fillMaxWidth()
                        .border(1.dp, if (nameFocused) SG.signal else SG.line)
                        .background(SG.bg)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    if (name.isEmpty()) SgLabel("NAME", color = SG.muted, size = ST.meta)
                    BasicTextField(
                        value = name,
                        onValueChange = onName,
                        singleLine = true,
                        textStyle = TextStyle(color = SG.ink, fontSize = 16.sp, fontFamily = FontFamily.Monospace),
                        cursorBrush = SolidColor(SG.signal),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        modifier = Modifier.fillMaxWidth()
                            .focusProperties {
                                left = avatarFocus
                                right = kidsFocus
                                down = kidsFocus
                            }
                            .focusRequester(nameFocus)
                            .onFocusChanged { nameFocused = it.isFocused },
                    )
                }
                Spacer(Modifier.height(10.dp))
                var kidsFocused by remember { mutableStateOf(false) }
                Row(
                    Modifier.border(1.dp, if (kidsFocused) SG.signal else SG.line)
                        .background(if (kids) SG.panel else Color.Transparent)
                        .onFocusChanged { kidsFocused = it.isFocused }
                        .focusProperties {
                            left = nameFocus
                            up = nameFocus
                            right = saveFocus
                            down = saveFocus
                        }
                        .focusRequester(kidsFocus)
                        .clickable(onClick = onKidsToggle)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SgLabel("KIDS PROFILE", color = if (kids) SG.amber else SG.ink, size = ST.meta)
                    Spacer(Modifier.width(12.dp))
                    SgLabel(
                        if (kids) "ON \u00b7 MOVIES \u2264 PG \u00b7 SERIES \u2264 TV-PG" else "OFF \u00b7 NO CAP",
                        color = if (kids) SG.amber else SG.muted,
                        size = ST.micro,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(24.dp))
            Column {
                SgPrimaryButton(label = "SAVE PROFILE", onClick = onSave, focusRequester = saveFocus)
                Spacer(Modifier.height(8.dp))
                SgButton("CANCEL", onClick = onCancel, focusRequester = cancelFocus)
            }
        }
    }
}

@Composable
private fun PinPad(
    title: String,
    entry: String,
    error: String?,
    digitFocus: FocusRequester,
    onDigit: (Char) -> Unit,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.width(440.dp).border(1.dp, SG.amber).background(SG.panel).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgLabel("\u25b8", color = SG.amber, size = 12)
            Spacer(Modifier.width(6.dp))
            SgLabel(title, color = SG.ink, size = ST.section, maxLines = 1)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            repeat(4) { i ->
                Box(
                    Modifier.width(34.dp).height(40.dp)
                        .border(1.dp, if (i < entry.length) SG.signal else SG.line)
                        .background(SG.bg),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (i < entry.length) "\u25cf" else "\u2013",
                        color = if (i < entry.length) SG.signal else SG.muted,
                        fontSize = 14.sp,
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
            Spacer(Modifier.width(8.dp))
            SgLabel(error ?: "4 DIGITS", color = if (error != null) SG.amber else SG.muted, size = ST.micro)
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9").chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { k ->
                        PinKey(
                            label = k,
                            focusRequester = if (k == "1") digitFocus else null,
                            onClick = { onDigit(k[0]) },
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PinKey(label = "DEL", onClick = onDelete)
                PinKey(label = "0", onClick = { onDigit('0') })
                PinKey(label = "CANCEL", onClick = onCancel)
            }
        }
    }
}

@Composable
private fun PinKey(
    label: String,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.width(88.dp).height(ST.control)
            .onFocusChanged { focused = it.isFocused }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(onClick = onClick)
            .background(if (focused) SG.signal else Color.Transparent)
            .border(1.dp, if (focused) SG.signal else SG.line),
        contentAlignment = Alignment.Center,
    ) {
        SgLabel(
            label,
            color = if (focused) SG.signalInk else SG.ink,
            size = if (label.length > 1) ST.micro else ST.meta,
        )
    }
}
