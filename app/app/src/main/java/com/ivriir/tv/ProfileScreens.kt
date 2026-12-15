package com.ivriir.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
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
 * "Who's watching" ? local profile picker + creator/editor + optional PIN pad + delete confirm,
 * inside the locked C ? Signal Guide language (bordered cards, mono labels, one signal green,
 * amber for the kids cap and warnings). No account, no network: everything is on this device.
 *
 * Selecting a different profile switches immediately when no PIN is set, otherwise the 4-digit
 * PIN pad gates the switch. The action row below the cards reflects the highlighted card: EDIT
 * (name/avatar/maturity, PIN-gated when a PIN is set) and DELETE (non-main, non-active profiles,
 * PIN-gated and confirmed; purges the profile's scoped data). The editor creates or updates
 * profiles; the maturity row cycles ADULT (no cap) -> KIDS (movies <= PG, series <= TV-PG) ->
 * TEEN (movies <= PG-13, series <= TV-14) and shows the exact cap before saving; creating a
 * profile asks the PIN when one is set. The main profile stays uncapped and cannot be deleted.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfilesScreen(
    onProfileSwitched: () -> Unit,
    onProfileEdited: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val fontScale = LocalDensity.current.fontScale
    var profiles by remember { mutableStateOf(Profiles.list(ctx)) }
    var activeId by remember { mutableStateOf(Profiles.activeId(ctx)) }
    var hasPin by remember { mutableStateOf(Profiles.hasPin(ctx)) }
    var selectedId by remember { mutableStateOf(activeId) }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    fun requester(id: String): FocusRequester = requesters.getOrPut(id) { FocusRequester() }

    var creating by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }
    var editName by remember { mutableStateOf("") }
    var nameCustom by remember { mutableStateOf(false) }
    var editAvatar by remember { mutableStateOf(0) }
    var editCap by remember { mutableStateOf<String?>(null) }
    val nameFocus = remember { FocusRequester() }
    val avatarFocus = remember { FocusRequester() }
    val tierFocus = remember { FocusRequester() }
    val saveFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val digitFocus = remember { FocusRequester() }
    val deleteCancelFocus = remember { FocusRequester() }
    val deleteConfirmFocus = remember { FocusRequester() }
    val editActionFocus = remember { FocusRequester() }
    var pendingFocusId by remember { mutableStateOf<String?>(null) }

    // PIN pad: "set" (create a PIN), "clear" (verify then turn it off), "switch" (verify then switch),
    // "edit" (verify before editing/deleting a profile), "create" (verify before adding a profile).
    var pinMode by remember { mutableStateOf<String?>(null) }
    var pinEntry by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var pendingSwitchId by remember { mutableStateOf<String?>(null) }
    var pendingEditId by remember { mutableStateOf<String?>(null) }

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

    fun openEditor(id: String?) {
        confirmDeleteId = null
        if (id == null) {
            editingId = null
            creating = true
            editName = Str.defaultProfileName(profiles.size + 1)
            nameCustom = false
            editAvatar = profiles.size % Profiles.AVATARS.size
            editCap = null
        } else {
            val p = profiles.firstOrNull { it.id == id } ?: return
            creating = false
            editingId = p.id
            editName = p.name
            nameCustom = true
            editAvatar = p.avatar
            editCap = p.cap
        }
    }

    fun requestEdit(id: String) {
        val target = profiles.firstOrNull { it.id == id } ?: return
        if (Profiles.hasPin(ctx)) {
            pendingEditId = target.id
            pinEntry = ""
            pinError = null
            pinMode = "edit"
            android.util.Log.i("IvriirDiag", "profile edit request id=${target.id} pin=true")
        } else {
            android.util.Log.i("IvriirDiag", "profile edit request id=${target.id} pin=false")
            openEditor(target.id)
        }
    }

    fun requestCreate() {
        if (Profiles.hasPin(ctx)) {
            pendingEditId = null
            pinEntry = ""
            pinError = null
            pinMode = "create"
            android.util.Log.i("IvriirDiag", "profile create request pin=true")
        } else {
            android.util.Log.i("IvriirDiag", "profile create request pin=false")
            openEditor(null)
        }
    }

    fun requestDelete(id: String) {
        if (!Profiles.canDelete(id, activeId)) return
        confirmDeleteId = id
    }

    fun closeOverlays() {
        creating = false
        editingId = null
        confirmDeleteId = null
        pinMode = null
        pinEntry = ""
        pinError = null
        pendingSwitchId = null
        pendingEditId = null
        pendingFocusId = selectedId
    }

    val overlayOpen = creating || editingId != null || confirmDeleteId != null || pinMode != null

    // BACK closes the editor / delete confirm / PIN pad first; only a second BACK leaves the screen.
    BackHandler(enabled = overlayOpen) {
        if (confirmDeleteId != null) confirmDeleteId = null else closeOverlays()
    }

    // Focus follows the open state: active card on entry, avatar on edit, CANCEL on delete confirm,
    // digit 1 on the PIN pad, the newly created/edited card after save, and the selected card after
    // closing an overlay.
    LaunchedEffect(creating, editingId, confirmDeleteId, pinMode, profiles.size) {
        delay(160)
        when {
            pinMode != null -> runCatching { digitFocus.requestFocus() }
            confirmDeleteId != null -> runCatching { deleteCancelFocus.requestFocus() }
            creating || editingId != null -> runCatching { avatarFocus.requestFocus() }
            pendingFocusId != null -> {
                val id = pendingFocusId
                pendingFocusId = null
                runCatching { requester(id ?: activeId).requestFocus() }
            }
            else -> runCatching { requester(selectedId).requestFocus() }
        }
    }

    fun saveNew() {
        val p = Profiles.add(ctx, editName, editAvatar, editCap)
        profiles = Profiles.list(ctx)
        selectedId = p.id
        creating = false
        pendingFocusId = p.id
        android.util.Log.i(
            "IvriirDiag",
            "profile add id=${p.id} name=${p.name} kids=${p.kids} cap=${p.capParam ?: "none"} avatar=${p.avatar}",
        )
    }

    fun saveEdit() {
        val id = editingId ?: return
        val wasActive = id == activeId
        val p = Profiles.update(ctx, id, editName, editAvatar, editCap) ?: return
        profiles = Profiles.list(ctx)
        selectedId = p.id
        editingId = null
        creating = false
        pendingFocusId = p.id
        android.util.Log.i(
            "IvriirDiag",
            "profile edit id=${p.id} name=${p.name} kids=${p.kids} cap=${p.capParam ?: "none"} " +
                "avatar=${p.avatar} active=$wasActive",
        )
        if (wasActive) onProfileEdited()
    }

    fun confirmDelete() {
        val id = confirmDeleteId ?: return
        val target = profiles.firstOrNull { it.id == id } ?: return
        val ok = Profiles.delete(ctx, id)
        if (ok) {
            profiles = Profiles.list(ctx)
            android.util.Log.i(
                "IvriirDiag",
                "profile delete id=${target.id} name=${target.name} ok=true remaining=${profiles.size}",
            )
        } else {
            android.util.Log.i("IvriirDiag", "profile delete id=${target.id} name=${target.name} ok=false")
        }
        confirmDeleteId = null
        editingId = null
        creating = false
        selectedId = activeId
        pendingFocusId = activeId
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
                pendingFocusId = selectedId
            }
            "clear" -> {
                if (Profiles.checkPin(ctx, pinEntry)) {
                    Profiles.clearPin(ctx)
                    hasPin = false
                    android.util.Log.i("IvriirDiag", "profile pin cleared")
                    pinMode = null
                    pinEntry = ""
                    pendingFocusId = selectedId
                } else {
                    pinError = Str.wrongPin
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
                    pinError = Str.wrongPin
                    pinEntry = ""
                }
            }
            "edit" -> {
                val target = pendingEditId
                if (target != null && Profiles.checkPin(ctx, pinEntry)) {
                    pinMode = null
                    pinEntry = ""
                    pendingEditId = null
                    pendingFocusId = target
                    openEditor(target)
                } else {
                    pinError = Str.wrongPin
                    pinEntry = ""
                }
            }
            "create" -> {
                if (Profiles.checkPin(ctx, pinEntry)) {
                    pinMode = null
                    pinEntry = ""
                    pendingEditId = null
                    openEditor(null)
                } else {
                    pinError = Str.wrongPin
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
        if (overlayOpen) {
            // An overlay owns the page: the profile grid was scrolled half under the top bar
            // when focus jumped to the avatar / first digit (measured G7 font_scale 2.0), and
            // the footnote was clipped to a sliver under the editor. One task at a time.
            when {
                pinMode != null -> {
                    val title = when (pinMode) {
                        "set" -> Str.pinNewTitle
                        "clear" -> Str.pinClearTitle
                        "edit" -> {
                            val target = profiles.firstOrNull { it.id == pendingEditId }
                            Str.pinEditTitle(target?.name ?: Str.railProfile)
                        }
                        "create" -> Str.pinCreateTitle
                        else -> {
                            val target = profiles.firstOrNull { it.id == pendingSwitchId }
                            Str.pinSwitchTitle(target?.name ?: Str.railProfile)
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
                }
                confirmDeleteId != null -> {
                    val target = profiles.firstOrNull { it.id == confirmDeleteId }
                    if (target != null) {
                        DeleteConfirm(
                            profileName = target.name,
                            cancelFocus = deleteCancelFocus,
                            confirmFocus = deleteConfirmFocus,
                            onCancel = { confirmDeleteId = null },
                            onConfirm = { confirmDelete() },
                        )
                    }
                }
                else -> {
                    val editing = profiles.firstOrNull { it.id == editingId }
                    val editingMain = !creating && editingId == Profiles.MAIN_ID
                    ProfileEditor(
                        title = if (creating) Str.newProfile else Str.editProfile,
                        name = editName,
                        onName = {
                            editName = it.replace("\n", " ").take(20)
                            nameCustom = true
                        },
                        avatar = editAvatar,
                        onAvatarCycle = { editAvatar = (editAvatar + 1) % Profiles.AVATARS.size },
                        tier = editCap,
                        onTierCycle = {
                            // One OK from adult -> kids (preserves the one-press kids flow), then teen.
                            editCap = when (editCap) {
                                null -> Profiles.CAP_PG
                                Profiles.CAP_PG -> Profiles.CAP_PG13
                                else -> null
                            }
                            if (!nameCustom && creating) editName =
                                Str.defaultProfileNameForTier(editCap, profiles.size + 1)
                        },
                        tierLocked = editingMain,
                        nameFocus = nameFocus,
                        avatarFocus = avatarFocus,
                        tierFocus = tierFocus,
                        saveFocus = saveFocus,
                        cancelFocus = cancelFocus,
                        saveLabel = if (creating) Str.saveProfile else Str.saveChanges,
                        onSave = { if (creating) saveNew() else saveEdit() },
                        onCancel = { closeOverlays() },
                        onDelete = if (!creating && editing != null && Profiles.canDelete(editing.id, activeId)) {
                            { requestDelete(editing.id) }
                        } else {
                            null
                        },
                    )
                }
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SgLabel("\u25b8", color = SG.signal, size = 12, modifier = Modifier.sgDecorative())
                SgLabel(Str.whosWatching, color = SG.ink, size = ST.section)
                SgLabel(Str.profilesLocal, size = ST.micro)
            }
            Spacer(Modifier.height(14.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                profiles.forEach { p ->
                    ProfileCard(
                        profile = p,
                        active = p.id == activeId,
                        selected = p.id == selectedId,
                        focusRequester = requester(p.id),
                        downFocus = editActionFocus,
                        onFocused = { selectedId = p.id },
                        onClick = {
                            selectedId = p.id
                            trySwitch(p.id)
                        },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            val selected = profiles.firstOrNull { it.id == selectedId } ?: profiles.firstOrNull()
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selected != null) {
                    val selectedRequester = requester(selected.id)
                    SgButton(
                        label = Str.editProfileButton(selected.name),
                        onClick = { requestEdit(selected.id) },
                        a11y = Str.editProfileA11y(selected.name),
                        focusRequester = editActionFocus,
                        upFocus = selectedRequester,
                    )
                    if (Profiles.canDelete(selected.id, activeId)) {
                        SgButton(
                            label = Str.deleteProfileButton(selected.name),
                            onClick = { requestDelete(selected.id) },
                            a11y = Str.deleteProfileA11y(selected.name),
                            upFocus = selectedRequester,
                        )
                    }
                    SgButton(
                        label = Str.newProfileButton,
                        onClick = { requestCreate() },
                        upFocus = selectedRequester,
                    )
                    SgButton(
                        label = if (hasPin) Str.pinOn else Str.pinOff,
                        go = hasPin,
                        selectedState = hasPin,
                        upFocus = selectedRequester,
                        onClick = {
                            pinEntry = ""
                            pinError = null
                            pinMode = if (hasPin) "clear" else "set"
                        },
                    )
                }
                SgLabel(
                    if (hasPin) Str.pinHintOn else Str.pinHintOff,
                    size = ST.micro,
                )
                // At 200% text the extra hint line pushes the footnote below the TV viewport;
                // the contextual EDIT/DELETE labels already name the highlighted profile.
                if (fontScale <= 1.25f) SgLabel(Str.profilesActionHint, size = ST.micro)
                SgLabel(Str.profilesFooterHint, size = ST.micro)
            }
            Spacer(Modifier.height(14.dp))
            SgLabel(
                // The full tier sentence is 4 lines at 200% and runs past the TV viewport; the
                // cards and editor already state each tier's exact cap.
                if (fontScale <= 1.25f) Str.profilesFootnote else Str.profilesFootnoteShort,
                size = ST.micro,
                maxLines = 4,
            )
        }
    }
}

@Composable
private fun ProfileCard(
    profile: Profiles.Profile,
    active: Boolean,
    selected: Boolean,
    focusRequester: FocusRequester,
    downFocus: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val fontScale = LocalDensity.current.fontScale
    // 190 dp fits the longest tier line ("TEEN · PG-13 / TV-14") at 1.0; larger text scales
    // widen the card (326 dp at 2.0) so metadata and the status line stay on one line (G7/G4).
    val cardWidth = if (fontScale <= 1.15f) 190.dp
        else 190.dp * (fontScale.coerceAtMost(2f) * 0.86f).coerceAtLeast(1f)
    Box(
        Modifier.width(cardWidth)
            .border(2.dp, if (focused) SG.signal else if (selected) SG.muted else Color.Transparent)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .focusProperties { down = downFocus }
            .focusRequester(focusRequester)
            .clickable(onClick = onClick)
            .sgClearA11y(
                Str.profileCardA11y(profile.name, profile.capParam, active),
                selectedState = active,
                testTagValue = "profile:${profile.id}",
                click = onClick,
            )
            .padding(2.dp),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .border(1.dp, if (focused) SG.signal else if (selected) SG.muted else SG.line)
                .background(if (focused) SG.panel else SG.bg)
                .padding(14.dp),
        ) {
            Box(
                Modifier.size(64.dp).border(1.dp, SG.line).background(SG.panel),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    profile.avatarGlyph,
                    color = if (profile.capParam != null) SG.amber else SG.signal,
                    fontSize = 26.sp,
                )
            }
            Spacer(Modifier.height(10.dp))
            SgLabel(
                profile.name.uppercase(),
                color = SG.ink,
                size = ST.section,
                maxLines = if (fontScale <= 1.15f) 1 else 2,
            )
            Spacer(Modifier.height(3.dp))
            val cap = profile.capParam
            if (cap != null) {
                SgLabel(
                    Str.tierPrefix(cap) + Profiles.capLabel(cap),
                    color = SG.amber,
                    size = ST.micro,
                    maxLines = 1,
                )
            } else {
                SgLabel(Str.adultNoCap, color = SG.muted, size = ST.micro, maxLines = 1)
            }
            Spacer(Modifier.height(6.dp))
            SgLabel(
                if (active) Str.activeDot else Str.okSwitch,
                color = if (active) SG.signal else SG.muted,
                size = ST.micro,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileEditor(
    title: String,
    name: String,
    onName: (String) -> Unit,
    avatar: Int,
    onAvatarCycle: () -> Unit,
    tier: String?,
    onTierCycle: () -> Unit,
    tierLocked: Boolean,
    nameFocus: FocusRequester,
    avatarFocus: FocusRequester,
    tierFocus: FocusRequester,
    saveFocus: FocusRequester,
    cancelFocus: FocusRequester,
    saveLabel: String,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    val focusManager = LocalFocusManager.current
    val deleteFocus = remember { FocusRequester() }
    val fontScale = LocalDensity.current.fontScale
    // At large system font scales the editor wraps into rows and the name field widens instead
    // of crushing its text against the fixed 340 dp column (measured font_scale 2.0, G7).
    val nameWidth = if (fontScale <= 1.15f) 340.dp
        else 340.dp * (fontScale.coerceAtMost(2f) * 0.75f).coerceAtLeast(1f)
    Column(Modifier.fillMaxWidth().border(1.dp, SG.line).background(SG.panel).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgLabel("\u25b8", color = SG.signal, size = 12, modifier = Modifier.sgDecorative())
            Spacer(Modifier.width(6.dp))
            SgLabel(title, color = SG.ink, size = ST.section)
            Spacer(Modifier.weight(1f))
            SgLabel(Str.backCancel, size = ST.micro)
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            var avatarFocused by remember { mutableStateOf(false) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.heightIn(min = 64.dp).widthIn(min = 64.dp)
                        .border(2.dp, if (avatarFocused) SG.signal else SG.line)
                        .background(SG.bg)
                        .onFocusChanged { avatarFocused = it.isFocused }
                        .focusProperties {
                            right = nameFocus
                            down = if (tierLocked) saveFocus else tierFocus
                        }
                        .focusRequester(avatarFocus)
                        .clickable(onClick = onAvatarCycle)
                        .sgClearA11y(Str.avatarA11y, click = onAvatarCycle),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        Profiles.AVATARS[avatar.coerceIn(0, Profiles.AVATARS.size - 1)],
                        color = SG.signal,
                        fontSize = 26.sp,
                        modifier = Modifier.sgDecorative(),
                    )
                }
                Spacer(Modifier.height(4.dp))
                SgLabel(Str.avatarHint, size = ST.micro)
            }
            Column(Modifier.width(nameWidth)) {
                SgLabel(Str.nameLabel, size = ST.micro)
                Spacer(Modifier.height(4.dp))
                var nameFocused by remember { mutableStateOf(false) }
                Box(
                    Modifier.fillMaxWidth()
                        .border(1.dp, if (nameFocused) SG.signal else SG.line)
                        .background(SG.bg)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    if (name.isEmpty()) SgLabel(Str.nameLabel, color = SG.muted, size = ST.meta)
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
                                right = if (tierLocked) saveFocus else tierFocus
                                down = if (tierLocked) saveFocus else tierFocus
                            }
                            .focusRequester(nameFocus)
                            .onFocusChanged { nameFocused = it.isFocused }
                            .semantics { contentDescription = Str.nameFieldA11y },
                    )
                }
                Spacer(Modifier.height(10.dp))
                if (tierLocked) {
                    // Main profile stays adult/no-cap (it is the device anchor and cannot be deleted).
                    Row(
                        Modifier.border(1.dp, SG.line).padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SgLabel(Str.mainProfileNoCap, color = SG.muted, size = ST.micro, maxLines = 2)
                    }
                } else {
                    var tierFocused by remember { mutableStateOf(false) }
                    Row(
                        Modifier.border(1.dp, if (tierFocused) SG.signal else SG.line)
                            .background(if (tier != null) SG.panel else Color.Transparent)
                            .onFocusChanged { tierFocused = it.isFocused }
                            .focusProperties {
                                left = nameFocus
                                up = nameFocus
                                right = saveFocus
                                down = saveFocus
                            }
                            .focusRequester(tierFocus)
                            .clickable(onClick = onTierCycle)
                            .sgClearA11y(
                                Str.tierToggleA11y(tier),
                                role = Role.Switch,
                                selectedState = tier != null,
                                click = onTierCycle,
                            )
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SgLabel(
                            Str.maturityProfile,
                            color = if (tier != null) SG.amber else SG.ink,
                            size = ST.meta,
                        )
                        Spacer(Modifier.width(12.dp))
                        SgLabel(
                            Str.tierText(tier),
                            color = if (tier != null) SG.amber else SG.muted,
                            size = ST.micro,
                            maxLines = 2,
                        )
                    }
                }
            }
            Column {
                SgPrimaryButton(label = saveLabel, onClick = onSave, focusRequester = saveFocus)
                Spacer(Modifier.height(8.dp))
                SgButton(
                    Str.cancel,
                    onClick = onCancel,
                    focusRequester = cancelFocus,
                    downFocus = if (onDelete != null) deleteFocus else null,
                )
                if (onDelete != null) {
                    Spacer(Modifier.height(8.dp))
                    SgButton(
                        Str.deleteProfile,
                        onClick = onDelete,
                        focusRequester = deleteFocus,
                        upFocus = cancelFocus,
                        a11y = Str.deleteProfile,
                    )
                }
            }
        }
        if (onDelete != null) {
            // At 200% text the hint below DELETE PROFILE falls past the TV viewport; the delete
            // confirmation still states the same consequence before anything is removed.
            if (fontScale <= 1.25f) {
                Spacer(Modifier.height(8.dp))
                SgLabel(Str.deleteHint, color = SG.amber, size = ST.micro, maxLines = 2)
            }
        } else if (tierLocked) {
            Spacer(Modifier.height(8.dp))
            SgLabel(Str.mainProfileNote, size = ST.micro, maxLines = 2)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeleteConfirm(
    profileName: String,
    cancelFocus: FocusRequester,
    confirmFocus: FocusRequester,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Column(Modifier.widthIn(max = 620.dp).border(1.dp, SG.amber).background(SG.panel).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SgLabel("\u25b8", color = SG.amber, size = 12, modifier = Modifier.sgDecorative())
            Spacer(Modifier.width(6.dp))
            SgLabel(
                Str.deleteConfirmTitle(profileName),
                color = SG.ink,
                size = ST.section,
                maxLines = 2,
                modifier = Modifier.sgLiveRegion(),
            )
        }
        Spacer(Modifier.height(10.dp))
        SgLabel(Str.deleteWarning, color = SG.amber, size = ST.meta, maxLines = 4)
        Spacer(Modifier.height(12.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SgButton(
                label = Str.cancel,
                onClick = onCancel,
                focusRequester = cancelFocus,
                a11y = "Cancel delete",
            )
            SgButton(
                label = Str.deleteProfile,
                onClick = onConfirm,
                focusRequester = confirmFocus,
                a11y = "Delete profile $profileName. Permanent.",
            )
            SgLabel(Str.backCancel, size = ST.micro)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
            SgLabel("\u25b8", color = SG.amber, size = 12, modifier = Modifier.sgDecorative())
            Spacer(Modifier.width(6.dp))
            SgLabel(title, color = SG.ink, size = ST.section, maxLines = 2, modifier = Modifier.sgLiveRegion())
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // One spoken summary for the 4 slots instead of four "black circle" glyphs.
            Row(
                Modifier.sgA11yText(Str.pinEntryA11y(title, entry.length, error)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                repeat(4) { i ->
                    Box(
                        Modifier.width(34.dp).heightIn(min = 40.dp)
                            .border(1.dp, if (i < entry.length) SG.signal else SG.line)
                            .background(SG.bg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (i < entry.length) "\u25cf" else "\u2013",
                            color = if (i < entry.length) SG.signal else SG.muted,
                            fontSize = 14.sp,
                            modifier = Modifier.sgDecorative(),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
            }
            Spacer(Modifier.width(8.dp))
            SgLabel(
                error ?: Str.pinDigitsHint,
                color = if (error != null) SG.amber else SG.muted,
                size = ST.micro,
                modifier = if (error != null) Modifier.sgLiveRegion() else Modifier,
            )
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9").chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { k ->
                        PinKey(
                            label = k,
                            description = Str.pinDigitA11y(k),
                            focusRequester = if (k == "1") digitFocus else null,
                            onClick = { onDigit(k[0]) },
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PinKey(label = Str.pinDelete, description = Str.pinDeleteA11y, onClick = onDelete)
                PinKey(label = "0", description = Str.pin0A11y, onClick = { onDigit('0') })
                PinKey(label = Str.pinCancel, description = Str.pinCancelA11y, onClick = onCancel)
            }
        }
    }
}

@Composable
private fun PinKey(
    label: String,
    description: String = label,
    focusRequester: FocusRequester? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier.widthIn(min = 88.dp).heightIn(min = ST.control)
            .onFocusChanged { focused = it.isFocused }
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(onClick = onClick)
            .sgClearA11y(description, click = onClick)
            .background(if (focused) SG.signal else Color.Transparent)
            .border(1.dp, if (focused) SG.signal else SG.line)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        SgLabel(
            label,
            color = if (focused) SG.signalInk else SG.ink,
            size = if (label.length > 1) ST.micro else ST.meta,
        )
    }
}
