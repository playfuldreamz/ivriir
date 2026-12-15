# Polish report - Ivriir profile edit/delete UI + G4 TV hardware flow

- Date: 2026-12-15
- Repo / route(s): `Ivriir/` - Profiles screen (selected-profile action row, edit mode, delete confirmation, PIN edit gate); TV Home/Profiles/Search/Detail/Player G4 flow
- Viewport(s): 1920x1080 Fire TV layout (emulator 960x540 dp, density 2.0); TV AFTMM 3840x2160 native capture (1920x1080 layout at 2x); system `font_scale` 1.0 and 2.0
- Theme(s): dark (C - Signal Guide, locked `ivriir` language)
- Device: Android TV emulator (`emulator-5554`, API 28) + Fire TV AFTMM (`192.168.1.195:5555`, Fire OS 7.1.2 / API 25)
- Persisted state or fixture: emulator fresh `pm clear` then profiles/PIN created in-app; TV living-room main profile YOU with 5 Continue entries preserved throughout; temporary KIDS profile + PIN 1111 created in-app, switched via PIN, Bluey S1E1 played to 47 s (KIDS Continue 11%), deleted via the new edit/delete UI (purged 1 scoped key), PIN cleared, Home main YOU restored
- Workflow: Polish Your Product - five passes in order (break-ui -> fix-layout-shift -> mobile-native -> review-animations -> emil-design-eng)
- Related evidence: `design/visual-proof-2026-12-15-profile-edit-delete.md`; screenshots `qa/runs/g14-17-editor-edit-main.png`, `qa/runs/g14-18b-font2-profiles.png`, `qa/runs/g14-19b-font2-editor-kids.png`, `qa/runs/g14-20-font2-delete-confirm.png`, `qa/runs/tv-g14-05-profiles-pin-on.png`, `qa/runs/tv-g14-06-home-kids.png`, `qa/runs/tv-g14-13-kids-home-continue.png`, `qa/runs/tv-g14-16-edit-kids.png`, `qa/runs/tv-g14-17-delete-confirm.png`, `qa/runs/tv-g14-18-profiles-after-delete.png`, `qa/runs/tv-g14-19-profiles-restored.png`, `qa/runs/tv-g14-20-home-restored.png`

## Verdict

- Ready. No P0/P1.
- Passes not applicable and why: mobile native is reinterpreted for a 10-foot TV surface as remote/D-pad ergonomics (no touch input, soft keyboard zoom or browser viewport); motion - nothing new animates, focus/selection borders are instant.

## 1. Break UI - worst-case data

- Demo data / worst-case toggle path: two profiles + main, 20-char name cap enforced in `Profiles.add`/`Profiles.update` and `take(20)` in the field, PIN on/off/wrong/correct, edit active vs non-active, delete main/active absent, delete confirm cancel/confirm, populated vs empty scoped data purge (`keys=1` on TV, `keys=0` on emulator), and system `font_scale` 2.0 on Profiles grid, edit editor and delete confirmation.
- Cases exercised: 2 profiles (YOU + KIDS), active KIDS and active YOU, PIN on/off, wrong PIN retry, edit save on emulator, delete cancel and confirm on emulator + TV, D-pad path at 1.0 and 2.0, short labels. 20-char name button width was not screenshot-exercised (noted as gap in visual proof).
- Fixes:

| Before | After | Why |
|---|---|---|
| DOWN from the KIDS card jumped to `+ NEW PROFILE` (nearest geometry), opening a third-profile editor instead of editing KIDS | Each card's DOWN targets the contextual `EDIT · <NAME>` action via `FocusRequester`; UP on every action returns to the selected card. Verified `DOWN -> Edit profile KIDS` -> `EDIT PROFILE` editor on emulator and TV | D-pad focus must match the highlighted card; nearest-center geometry picked the wrong button |
| `DELETE PROFILE` in the editor was unreachable from the remote: CANCEL DOWN looped back to the KIDS toggle | DELETE sits in the right button column under CANCEL with explicit CANCEL-down -> DELETE and DELETE-up -> CANCEL focus; `qa/runs/tv-g14-16-edit-kids.png` shows it on screen and DOWN4 focused `DELETE PROFILE` | Destructive action must be reachable and discoverable with 4 D-pad directions |
| font_scale 2.0: KIDS card metadata truncated to `KIDS · PG / TV...`, action hint line pushed the footnote below the 1080 viewport, and the delete hint under the editor clipped off-screen | Profile card width scales at 0.9x (284 dp at 2.0) so `KIDS · PG / TV-PG` fits; `profilesActionHint` and editor `deleteHint` are omitted above 1.25 scale (contextual labels already name the profile and the confirmation repeats the warning). `qa/runs/g14-18b-font2-profiles.png`, `qa/runs/g14-19b-font2-editor-kids.png` show full text and DELETE visible | 200% text must not clip information or controls on a TV |
| Editing the active KIDS profile could turn KIDS OFF without knowing the PIN, bypassing the switch PIN | Edit and delete request the PIN when set (`ENTER PIN TO EDIT <NAME>` pad, wrong PIN rejects); main profile is locked to `MAIN PROFILE · NO CAP`, cannot be deleted and shows `MAIN PROFILE CANNOT BE DELETED OR SET TO KIDS` | PIN must protect profile changes, not only switching; main is the device anchor profile |
| Deleting a profile removed only its JSON entry, leaving `__<id>` Continue Watching / My List / saved-quality keys orphaned in SharedPreferences | `Profiles.delete` purges matching `__<id>` keys across `ivriir_continue`, `ivriir_mylist` and `ivriir_player`; TV log `profile purge id=pmxowens1 keys=1` after Bluey Continue existed for KIDS | Deleting a profile must remove its data as the confirmation states |
| Editing the active profile could leave cached Search results from the old maturity cap | `onProfileEdited` clears the Search cache; Home reloads on next entry with the edited profile | No stale cap-filtered/unfiltered results after an edit |

## 2. Layout shift

- Native Compose; no browser CLS. Shifts checked on open, focus moves and overlay transitions.
- Card borders stay fixed 2 dp outer + 1 dp inner; selection only changes border color. The action row wraps via FlowRow; selected KIDS button labels are the same width (YOU/KIDS are the same length) and the grid itself does not reflow.
- Editor and delete confirmation replace the grid as the single page content, so focus never scrolls the grid under the top bar; delete confirmation defaults to CANCEL and fits inside the 1080 viewport at 1.0 and 2.0.
- No hard shift values applicable (native TV screens); evidence screenshots listed above.

| Before | After | Why |
|---|---|---|
| Editor/grid content could clip at 2.0 (footnote/hint cut at bottom edge) | At 2.0 grid footnote ends inside 1080 (three lines visible) and editor ends at DELETE PROFILE (hint hidden); confirmation panel fully visible | Focus bring-into-view cannot scroll focusable elements below a non-scrollable footnote; reduce auxiliary lines at 2.0 |
| Selected-profile actions changed meaning without a visible link to the highlighted card once focus moved down | Action labels include the profile name (`EDIT · KIDS`, `DELETE · KIDS`); highlighted card keeps a muted 2 dp selection border when the action button has focus | The user must see which profile EDIT/DELETE will affect |

## 3. Mobile native

- Not a touch/mobile web surface: Android TV / Fire TV D-pad. 10-foot ergonomics checked instead:
  - Profiles grid: active card focused on entry; LEFT/RIGHT moves between cards and updates the action row; DOWN targets EDIT of the selected card; action row UP returns to the selected card.
  - Editor: avatar focused on open; DOWN -> kids toggle -> SAVE CHANGES -> CANCEL -> DELETE PROFILE (when deletable); main profile replaces the kids toggle with static `MAIN PROFILE · NO CAP`.
  - Delete confirmation: CANCEL focused by default; RIGHT -> DELETE PROFILE; BACK returns to the editor; BACK again returns to the grid.
  - PIN pad: Digit 1 focused on open; D-pad moves between keys; OK enters digits; 4 digits validate or reject and reset.
- Targets: SgButton/ST.controlSmall, PinKey heightIn(ST.control), cards keep 158 dp minimum and expand at large text.
- Real-device caveat: Fire TV AFTMM is Android 7.1.2 API 25; emulator is API 28; both flows verified separately as recorded below.

## 4. Motion review

- Easing/duration/origin: no new animation. Focus borders/fills and dialog replacement are instant; existing OSD/launcher animations unchanged.
- Reduced motion: no movement added; instant state changes.
- Motion search: `python workspace/motion/search-motion.py "confirmation dialog overlay focus"` returned SmoothUI Dialog (web React component); rejected as not applicable to native Compose TV panels and no animation needed. Motion is n/a for this change.
- Keyboard/D-pad actions not animated.

## 5. Design engineering details

- `Profiles.kt`: `update()` (trim/20-char cap, avatar clamp, main forced adult), `canDelete(id, activeId)` (never main/active), `delete()` purges scoped keys and logs `profile purge id=... keys=N`.
- `ProfileScreens.kt`: `selectedId` tracks highlighted card; contextual EDIT/DELETE labels; `editingId`/`creating` share `ProfileEditor` with title/saveLabel/kidsLocked/onDelete; PIN mode `edit`; `DeleteConfirm` amber panel with full consequence copy; `onProfileEdited` callback; responsive width 158 dp -> 284 dp at 2.0; auxiliary hints hidden above 1.25 scale.
- `Strings.kt`: all new copy centralised (`editProfile`, `deleteProfile`, `saveChanges`, `editProfileButton`, `deleteProfileButton`, `deleteConfirmTitle`, `deleteWarning`, `deleteHint`, `mainProfileNoCap`, `mainProfileNote`, `profilesActionHint`, `pinEditTitle`).
- `MainActivity.kt`: `SgButton` gains `upFocus`; Profiles call passes `onProfileEdited` to clear Search cache; Home reloads from current profile on recomposition.
- Alignment/spacing/optical corrections: DELETE PROFILE sits in the right action column under CANCEL (keeps SAVE CHANGES at top-right on 1.0; wraps below avatar/name at 2.0); amber hint below the editor panel at 1.0 only. No new colours, fonts, dependencies or visual language outside Signal Guide.
- Build: release `assembleRelease --no-daemon` BUILD SUCCESSFUL (APK installed on emulator-5554 and TV AFTMM). No new automated unit test; device flows + uiautomator + logcat are the evidence.

## Evidence

- User path driven: TV AFTMM - Home main YOU -> rail PROFILES -> `+ NEW PROFILE` -> KIDS ON -> SAVE -> `PIN · OFF` -> 1111 -> KIDS card OK -> PIN 1111 -> KIDS Home -> Search "game of thrones" (NO RESULTS) -> Search "bluey" (7 RESULTS) -> Bluey Detail TV-Y -> PLAY S1E1 to 47 s -> BACK/relaunch -> KIDS Continue Bluey 11% + Because you watched Bluey -> rail PROFILES -> YOU card OK -> PIN 1111 -> main Home unchanged -> rail PROFILES -> KIDS card -> DOWN `EDIT · KIDS` -> PIN 1111 -> `EDIT PROFILE` -> DOWN x4 `DELETE PROFILE` -> `DELETE KIDS?` -> RIGHT `DELETE PROFILE` -> confirmed only YOU remains (purge keys=1) -> `PIN · ON` -> 1111 clears PIN -> BACK Home main YOU with 5 living-room Continue entries unchanged. Emulator: fresh clear -> create KIDS/edit avatar save -> PIN 1111 + wrong PIN -> edit gate -> delete cancel/confirm -> main editor locked -> PIN clear -> font_scale 2.0 grid/editor/confirm.
- Persisted state seeded: emulator `pm clear` then all state via UI; TV preserved living-room state (main YOU, 5 Continue entries, My List 0) and created/removed the temporary KIDS profile + PIN via UI; no `pm clear` on TV.
- Screenshots inspected and presented: yes - emulator `qa/runs/g14-17-editor-edit-main.png`, `qa/runs/g14-18b-font2-profiles.png`, `qa/runs/g14-19b-font2-editor-kids.png`, `qa/runs/g14-20-font2-delete-confirm.png`; TV `qa/runs/tv-g14-01-home-main-before.png`, `qa/runs/tv-g14-05-profiles-pin-on.png`, `qa/runs/tv-g14-06-home-kids.png`, `qa/runs/tv-g14-11-bluey-detail.png`, `qa/runs/tv-g14-13-kids-home-continue.png`, `qa/runs/tv-g14-16-edit-kids.png`, `qa/runs/tv-g14-17-delete-confirm.png`, `qa/runs/tv-g14-18-profiles-after-delete.png`, `qa/runs/tv-g14-19-profiles-restored.png`, `qa/runs/tv-g14-20-home-restored.png` (all inspected as rendered screenshots; TV PNGs are 3840x2160 native captures resized for review).
- Runtime evidence: logcat `IvriirDiag` - emulator `profile add id=pmxowens1 name=KIDS kids=true avatar=1`, `profile edit request ... pin=false`, `profile edit ... avatar=2 active=false`, `profile edit request ... pin=true`, `profile pin set/cleared`, `profile delete ... ok=true remaining=1`, `profile purge ... keys=0`; TV `profile add id=pmxowens1 name=KIDS kids=true avatar=1`, `profile pin set`, `profile switch ... cap=pg`, `home profile=pmxowens1 ... cap=pg rows=Top 10 for kids:10, Kids movies:12, Kids series:12, Family top rated:11`, `player attempt=0 backend=vixsrc-direct ... rend=1280x720` pos 47154, `home forYou seed=tv:82728 row=Because you watched Bluey`, `profile switch id=main ... cap=none`, `profile purge id=pmxowens1 keys=1`, `profile delete ... remaining=1`, `profile pin cleared`, final `home profile=main ...` and 5 Continue descs unchanged; no FATAL/ANR.
- Axe / accessibility: not applicable (native Compose); new controls carry content-desc/role/state through sgClearA11y (e.g. `Edit profile KIDS`, `Delete profile KIDS. Permanent.`, `Cancel delete`) and uiautomator focused nodes confirmed D-pad focus on emulator and TV. TalkBack spoken audio still unavailable on Fire OS.
- Unit / integration / build: `assembleRelease --no-daemon` BUILD SUCCESSFUL; device verification on `emulator-5554` (API 28) and `192.168.1.195:5555` (AFTMM API 25); no unit test suite for Profiles.kt.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` (G4 follow-up section) and `memory/Ivriir/current-state.md` (G4 follow-up bullet).
