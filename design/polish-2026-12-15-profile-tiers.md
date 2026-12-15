# Polish report - Ivriir profile maturity tiers (PG-13) + PIN-gated create

- Date: 2026-12-15
- Repo / route(s): `Ivriir/` - Profiles screen (cards, editor maturity row, PIN create gate), rail footer, Home/Search/Detail cap behavior, player subtitle failover preference
- Viewport(s): 1920x1080 Fire TV layout (emulator 960x540 dp, density 2.0); TV AFTMM 3840x2160 native capture (1920x1080 layout at 2x); system `font_scale` 1.0 and 2.0
- Theme(s): dark (C - Signal Guide, locked `ivriir` language)
- Device: Android TV emulator (`emulator-5554`, API 28) + Fire TV AFTMM (`192.168.1.195:5555`, Fire OS 7.1.2 / API 25)
- Persisted state or fixture: emulator fresh `pm clear` then YOU + TEEN profile created in-app (TEEN My List Dark Knight tmdb 155); TV living-room main YOU preserved (no `pm clear`), PIN 1111 set, TEEN created through PIN-gated editor, TEEN deleted via edit/delete UI (`remaining=1`), PIN cleared, Home main restored
- Workflow: Polish Your Product - five passes in order (break-ui -> fix-layout-shift -> mobile-native -> review-animations -> emil-design-eng)
- Related evidence: `design/visual-proof-2026-12-15-profile-tiers.md`; screenshots `qa/runs/g15-01-editor-kids-tier.png`, `qa/runs/g15-02-editor-teen-tier.png`, `qa/runs/g15-03-profiles-teen-card.png`, `qa/runs/g15-04-profiles-you-and-teen.png`, `qa/runs/g15-05-home-teen.png`, `qa/runs/g15-06-teen-search-dark-knight.png`, `qa/runs/g15-08-teen-detail-mylist-added.png`, `qa/runs/g15-10-home-main-no-teen-mylist.png`, `qa/runs/g15-11-pin-create-pad.png`, `qa/runs/g15-12-pin-create-wrong.png`, `qa/runs/g15-13-pin-create-editor.png`, `qa/runs/g15-14-home-teen-mylist.png`, `qa/runs/g15-15b-font2-profiles-teen.png`, `qa/runs/g15-16-font2-editor-teen.png`, `qa/runs/g16-subs-off-after-failover.png`, `qa/runs/tv-g15-01-pin-create-pad.png`, `qa/runs/tv-g15-02-editor-teen.png`, `qa/runs/tv-g15-03-profiles-teen.png`, `qa/runs/tv-g15-04-profiles-restored.png`, `qa/runs/tv-g15-05-home-restored.png`

## Verdict

- Ready for the emulator surfaces and TV AFTMM profile flow. No P0/P1.
- Passes not applicable and why: mobile native is reinterpreted for a 10-foot TV surface as remote/D-pad ergonomics (no touch/browser viewport); motion - no animation added, focus/selection borders are instant.

## 1. Break UI - worst-case data

- Demo data / worst-case toggle path: three maturity tiers (ADULT no cap, KIDS PG/TV-PG, TEEN PG-13/TV-14), cycle order Adult -> Kids -> Teen -> Adult (one OK from Adult still yields KIDS, preserving the G4 one-press flow), PIN on/off/wrong/correct, create/delete/edit with PIN, 20-char name cap, TEEN My List isolation, 200% font scale.
- Cases exercised: Fresh emulator create KIDS (OK1) and TEEN (OK2) with auto names; TEEN card at 1.0 and 2.0; TEEN Home/Search ("the dark knight" 7 results)/Detail PG-13 + My List add; main Home no TEEN My List; PIN create gate wrong 2222 -> WRONG PIN, 1111 -> NEW PROFILE editor; TV AFTMM PIN-gated create TEEN, delete TEEN (PIN edit gate), PIN clear, Home restored; player subtitle OFF across automatic source failover.
- Fixes:

| Before | After | Why |
|---|---|---|
| Profiles supported only ADULT (no cap) and KIDS (PG/TV-PG); engine `pg13` cap was unreachable from UI | Editor maturity row cycles ADULT -> KIDS (PG/TV-PG) -> TEEN (PG-13/TV-14) with exact cap copy; TEEN card/footer show amber `TEEN · PG-13 / TV-14`; `Profiles.certAllowed` mirrors engine pg13 (movies G/PG/PG-13, TV up to TV-14); Home/Search/Detail pass `cap=pg13` and rail jumps use capped rows (`g15-01`, `g15-02`, `g15-05`) | Age-appropriate middle tier (13+) without exposing full adult catalogue; engine already filtered it |
| First build: TEEN card label ellipsized to `TEEN · PG-13 / TV-...` in the fixed 158 dp card (`qa/runs/g15-03-profiles-teen-card.png`) | Base card width 190 dp (fits longest tier line at 1.0); large-text width scales 0.86x to 326 dp at 2.0, full `TEEN · PG-13 / TV-14` visible (`g15-04`, `g15-15b`) | All tier labels must be readable, especially on the screen that explains restrictions |
| `+ NEW PROFILE` opened the editor with no PIN even when PIN protection was ON | `+ NEW PROFILE` requests PIN first (`ENTER PIN TO CREATE A PROFILE`), wrong PIN resets with `WRONG PIN`, correct PIN opens NEW PROFILE (`g15-11`, `g15-12`, `g15-13`, `tv-g15-01`) | PIN must protect profile creation as well as switch/edit/delete; prevents a child adding unreachable profiles |
| At font_scale 2.0 the longer two-tier footnote ran past the 1080 viewport (4th line clipped) and editor tier copy overflowed | At >1.25 scale the grid uses `profilesFootnoteShort` (per-profile storage sentence only, 2 lines) while cards/editor still state each tier's cap; editor tier row wraps to two lines inside the 220 dp panel width (`g15-15b`, `g15-16`) | 200% text must stay fully inside the TV viewport |
| Profile JSON only stored `kids: boolean`; older encoded profiles could be misread after adding a tier | `Profile.cap` (`"pg"`, `"pg13"`, null) is written; legacy rows without `cap` derive `CAP_PG` from `kids=true`; `kids` boolean is still mirrored for rollback; main forced uncapped | Backward-compatible device migration with no lost profile data |
| Actual subtitle Off/selected track was kept only in the old ExoPlayer's TrackSelectionParameters, so a source failover silently returned to default English/On | `SubtitlePref` (OFF or language/raw label/menu label/tags) lives in NativePlayer across `attemptKey` changes and standby adoption; re-applied idempotently on tracks/ready with matching ladder and auto fallback; log `subs restore off` / `subs restore label=...`; verified `subs off` -> standby commit -> `subs restore off` -> `subsmenu n=1 on=false ... sel=false` (`qa/runs/g16-subs-off-after-failover.png`) | An explicit user choice (Off or a track) must survive automatic source switches, not silently reset to default English |

## 2. Layout shift

- Native Compose; no browser CLS. Checked on focus moves and overlay transitions.
- Card borders fixed 2 dp outer + 1 dp inner; selection only changes border colour; action row FlowRow wraps, no grid reflow on selecting cards.
- Editor maturity row uses same fixed border/padding as the former kids toggle; tier text maxLines=2 and the 1.0 panel fits three columns; at 2.0 the action column wraps below avatar/name as before and DELETE stays visible.
- Picker/footer text at 1.0 and 2.0 verified inside 1080: `g15-15b` shows footnote end `AND SAVED QUALITY.` above the rail version line; `g15-16` ends at DELETE PROFILE inside viewport.
- No numeric CLS (native surface); layout evidence is the screenshot set above.

| Before | After | Why |
|---|---|---|
| TEEN launcher card grew taller/truncated when label wrapped? (first build ellipsized) | 190 dp base keeps tier metadata single-line at 1.0; responsive 326 dp at 2.0 keeps it single-line | Fixed reserved width prevents card-to-card mismatch between ADULT/KIDS/TEEN |
| 2.0 footnote clipped at bottom edge | Short footnote at >1.25 fits two lines above rail footer | Auxiliary explanation yields; tier caps remain on cards/editor |

## 3. Mobile native

- Android TV / Fire TV D-pad only; no touch/soft keyboard zoom. 10-foot paths checked:
  - Profiles grid: active card focus; LEFT/RIGHT selects card; DOWN -> EDIT; action row UP -> selected card.
  - Editor: avatar focus; DOWN -> MATURITY row; OK cycles ADULT -> KIDS -> TEEN; RIGHT -> SAVE; DOWN chain -> SAVE CHANGES -> CANCEL -> DELETE PROFILE (when editable); main shows static `MAIN PROFILE · NO CAP` and note.
  - PIN pad: Digit 1 focus; D-pad moves keys; OK enters; 4 digits validate; wrong PIN resets and keeps pad; CANCEL/BACK closes to selected card.
- Targets: ST.controlSmall/ST.control and 64 dp avatar box unchanged; card 190 dp minimum.
- Real-device caveat: TV AFTMM API 25 exercised PIN-gated create TEEN, delete TEEN, PIN clear, restore Home; TEEN switch/playback was emulator-only this pass (TV G4 KIDS full flow already signed off on gk113).

## 4. Motion review

- Easing/duration/origin: no new animation; focus/selection borders and dialog/overlay replacement are instant.
- Reduced motion: no movement added.
- Motion search: n/a - no motion added (previous search Dialog SmoothUI rejected for native Compose TV).
- Keyboard/D-pad actions not animated.

## 5. Design engineering details

- `Profiles.kt`: `CAP_PG13`, `safeCap`, `Profile.cap` + derived `kids`/`teen`, JSON `cap` with legacy `kids` fallback and rollback mirror, `add`/`update` cap-aware defaults (`KIDS`/`TEEN`), `certAllowed` pg13 rules (movies G/PG/PG-13, TV-Y/TV-Y7/TV-Y7-FV/TV-G/TV-PG/TV-14), `capLabel` `PG-13 / TV-14`.
- `Strings.kt`: tier copy (`tierText`, `tierToggleA11y`, `tierPrefix`, `defaultProfileNameForTier`, `pinCreateTitle`, `profilesFootnoteShort`, updated `profileCardA11y` fix for active suffix).
- `ProfileScreens.kt`: editor `tier`/`onTierCycle` cycle, `requestCreate` PIN gate + `"create"` pad branch, 190 dp/responsive card, shortened footnote >1.25, main lock unchanged.
- `MainActivity.kt`: `railTargetTitle` takes `capped` (any cap), rail footer shows amber tier label for any cap; G5 fix `SubtitlePref` + `restoreSubtitlePref` (match exact raw label -> exact menu label -> same language+tags -> same language -> auto fallback), listener `onTracksChanged` + `STATE_READY`, idempotent to avoid loops.
- No new colors, fonts, dependencies or visual worlds; Signal Guide only. Build `assembleRelease --no-daemon` BUILD SUCCESSFUL; installed on emulator-5554 and TV AFTMM.

## Evidence

- User path driven: emulator fresh clear -> Profiles -> `+ NEW PROFILE` -> MATURITY cycle KIDS/TEEN -> SAVE -> TEEN Home (`cap=pg13`) -> Search "the dark knight" 7 RESULTS -> Dark Knight Detail PG-13 -> MY LIST add -> main Home no TEEN My List -> TEEN Home MY LIST 1 -> PIN 1111 set -> `+ NEW PROFILE` -> `ENTER PIN TO CREATE A PROFILE` -> 2222 WRONG PIN -> 1111 NEW PROFILE editor -> cancel -> PIN clear -> 2.0 grid/editor. TV AFTMM: Home main YOU baseline -> Profiles -> PIN 1111 set -> `+ NEW PROFILE` -> PIN pad 1111 -> NEW PROFILE -> MATURITY TEEN -> SAVE -> TEEN card -> EDIT TEEN PIN 1111 -> DELETE PROFILE -> `DELETE TEEN?` -> confirm -> only YOU remains (`profile purge keys=0 remaining=1`) -> PIN clear 1111 -> BACK Home main YOU with original 5 Continue entries. Player: diagnostic launch Only Murders S3E1 on vixsrc-direct -> SUBTITLES OFF (`subs off`) -> automatic standby switch to vidfast-direct 1080p -> `subs restore off` -> menu `subsmenu n=1 on=false ... sel=false`.
- Persisted state seeded: emulator `pm clear` then profiles/My List via UI; TV preserved living-room main YOU + 5 Continue entries and temporary PIN/TEEN created+deleted via UI (no `pm clear` on TV).
- Screenshots inspected and presented: yes - emulator `qa/runs/g15-01-editor-kids-tier.png`, `qa/runs/g15-02-editor-teen-tier.png`, `qa/runs/g15-03-profiles-teen-card.png`, `qa/runs/g15-04-profiles-you-and-teen.png`, `qa/runs/g15-05-home-teen.png`, `qa/runs/g15-06-teen-search-dark-knight.png`, `qa/runs/g15-08-teen-detail-mylist-added.png`, `qa/runs/g15-10-home-main-no-teen-mylist.png`, `qa/runs/g15-11-pin-create-pad.png`, `qa/runs/g15-12-pin-create-wrong.png`, `qa/runs/g15-13-pin-create-editor.png`, `qa/runs/g15-14-home-teen-mylist.png`, `qa/runs/g15-15b-font2-profiles-teen.png`, `qa/runs/g15-16-font2-editor-teen.png`, `qa/runs/g16-subs-off-after-failover.png`; TV `qa/runs/tv-g15-01-pin-create-pad.png`, `qa/runs/tv-g15-02-editor-teen.png`, `qa/runs/tv-g15-03-profiles-teen.png`, `qa/runs/tv-g15-04-profiles-restored.png`, `qa/runs/tv-g15-05-home-restored.png` (all inspected as rendered screenshots; TV PNGs 3840x2160 resized for review).
- Runtime evidence: logcat `IvriirDiag` - emulator `profile add ... name=KIDS cap=pg`, `profile add ... name=TEEN kids=false cap=pg13 avatar=1`, `profile switch ... cap=pg13`, `home profile=... cap=pg13 rows=Top 10 for kids:10, Kids movies:12, Kids series:12, Family top rated:11`, `detail info tmdb=155 ... cert=PG-13`, `mylist toggle tmdb=155 in=true`, `home myList size=1 ids=movie:155` (TEEN) vs `home myList size=0 ids=` (main), `profile pin set`, `profile create request pin=true`, `profile pin cleared`; TV `profile pin set`, `profile create request pin=true`, `profile add id=pmxp6rqcj name=TEEN kids=false cap=pg13 avatar=1`, `profile edit request ... pin=true`, `profile purge ... keys=0`, `profile delete ... remaining=1`, `profile pin cleared`, final `home profile=main kids=false cap=none ...` and 5 Continue descs unchanged; subtitle failover `subs off` -> `standby commit enter/done` -> `subs restore off` -> `subsmenu n=1 on=false ... sel=false`; TV no FATAL/ANR; emulator only unrelated `com.android.tv` system Live TV DVR SQLite crash (not Ivriir) observed while player exited.
- Axe / accessibility: native Compose; new/renamed controls expose content-desc via sgClearA11y (`Maturity: Teen. Movies up to PG-13, series up to TV-14. Press OK to change.`, `Teen profile TEEN. Press OK to switch.`), uiautomator focused nodes confirmed D-pad focus on emulator and TV. TalkBack spoken audio unavailable on Fire OS.
- Unit / integration / build: `assembleRelease --no-daemon` BUILD SUCCESSFUL; device verification on emulator-5554 (API 28) and TV AFTMM 192.168.1.195:5555 (API 25); no automated Profiles unit tests; subtitle failover planner helper is compiled into release but exercised on device via diagnostic launch Only Murders S3E1 (real automatic vixsrc->vidfast standby switch), not a unit test.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` (go on section) and `memory/Ivriir/current-state.md` (G4 tiers + G5 failover bullets).
