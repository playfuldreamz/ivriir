# Visual proof - Ivriir profile edit/delete UI + G4 TV hardware flow

- Date: 2026-12-15
- Harness/driver: adb D-pad key events (`input keyevent`) + uiautomator XML dumps + `screencap -p` / `adb pull` + logcat `IvriirDiag`; emulator-5554 (Android 9 / API 28) and Fire TV AFTMM 192.168.1.195:5555 (Fire OS 7.1.2 / API 25)
- App URL: native Android TV app `com.ivriir.tv` (no browser URL)
- User viewport: emulator 1920x1080 Fire TV layout (960x540 dp, density 2.0); TV AFTMM 1920x1080 layout (native 3840x2160 capture); system `font_scale` 1.0 and 2.0
- Persisted state seeded: emulator `pm clear` then profiles/PIN created through the UI; TV living-room main profile YOU with 5 Continue entries preserved (no `pm clear`); temporary KIDS profile + PIN 1111 created through the UI, Bluey S1E1 played to 47 s for KIDS Continue, KIDS deleted through the new UI, PIN cleared, main Home restored
- Runtime driver: adb / uiautomator / logcat (Chrome DevTools does not apply to a native TV app)

## Acceptance path

> From Home main YOU, click (D-pad) the rail **PROFILES**, expect `WHO'S WATCHING` with the YOU card and contextual `EDIT · YOU` / `+ NEW PROFILE` / `PIN · OFF`; click `+ NEW PROFILE`, toggle KIDS ON, click SAVE, set PIN 1111, click the KIDS card and enter 1111, expect KIDS-capped Home/Search/Detail and an isolated Continue row; click the YOU card and enter 1111, expect living-room Continue unchanged; highlight KIDS, click `EDIT · KIDS`, enter 1111, click `DELETE PROFILE` -> `DELETE PROFILE` on `DELETE KIDS?`, expect only YOU remains with `profile purge ... keys=1`; click `PIN · ON`, enter 1111 to clear, click BACK, expect Home main YOU with the original 5 Continue entries.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | TV Home main YOU before (baseline living-room state) | 1920x1080 layout (4K capture) | Profile YOU, Continue 5 entries (Wheel of Time 26%, Game of Thrones 0%, Only Murders 7%, Witcher 16%, Bad Day 94%), My List 0 | `qa/runs/tv-g14-01-home-main-before.png` | PASS (baseline) |
| 2 | TV Profiles with 2 cards, PIN ON, KIDS highlighted | 1920x1080 layout (4K capture) | YOU + KIDS cards, KIDS card `KIDS · PG / TV-PG`, action row `EDIT · KIDS`, `DELETE · KIDS`, `+ NEW PROFILE`, `PIN · ON` | `qa/runs/tv-g14-05-profiles-pin-on.png` | PASS |
| 3 | TV KIDS Home after PIN switch | 1920x1080 layout (4K capture) | Kids rows (`TOP 10 FOR KIDS`), rail footer `KIDS` + `KIDS · PG / TV-PG`, no living-room Continue | `qa/runs/tv-g14-06-home-kids.png` | PASS |
| 4 | TV KIDS Search "game of thrones" | 1920x1080 layout (4K capture) | `NO RESULTS` / `NO MATCHES FOR "GAME OF THRONES"`, KIDS footer | `qa/runs/tv-g14-08-kids-search-blocked.png` | PASS |
| 5 | TV KIDS Search "bluey" | 1920x1080 layout (4K capture) | `7 RESULTS` kid-safe titles (Bluey, Bluey Minisodes, etc.) | `qa/runs/tv-g14-09-kids-search-bluey.png` | PASS |
| 6 | TV Bluey Detail in KIDS | 1920x1080 layout (4K capture) | TV-Y cert, PLAY S1 E1 focused, cast/episodes visible, KIDS footer | `qa/runs/tv-g14-11-bluey-detail.png` | PASS |
| 7 | TV KIDS Home after playback + app relaunch | 1920x1080 layout (4K capture) | Continue `Bluey S1E1 11% 6:29`, `BECAUSE YOU WATCHED BLUEY`, KIDS footer persists | `qa/runs/tv-g14-13-kids-home-continue.png` | PASS |
| 8 | TV Home main YOU after PIN-switch back | 1920x1080 layout (4K capture) | Main rows, original 5 Continue entries, no Bluey, My List 0 | `qa/runs/tv-g14-14-home-main-after-switch.png` | PASS |
| 9 | TV Edit Profile KIDS (after PIN 1111) | 1920x1080 layout (4K capture) | `EDIT PROFILE`, name KIDS, kids ON cap, `SAVE CHANGES`, `CANCEL`, `DELETE PROFILE`, amber hint, no clipping | `qa/runs/tv-g14-16-edit-kids.png` | PASS |
| 10 | TV Delete confirmation `DELETE KIDS?` | 1920x1080 layout (4K capture) | Amber panel, full consequence copy, CANCEL focused by default, DELETE PROFILE next | `qa/runs/tv-g14-17-delete-confirm.png` | PASS |
| 11 | TV Profiles after KIDS deletion | 1920x1080 layout (4K capture) | Only YOU card, `EDIT · YOU`, `+ NEW PROFILE`, `PIN · ON` (PIN still on) | `qa/runs/tv-g14-18-profiles-after-delete.png` | PASS |
| 12 | TV Profiles after PIN clear | 1920x1080 layout (4K capture) | Only YOU card, `PIN · OFF`, restored baseline Profiles screen | `qa/runs/tv-g14-19-profiles-restored.png` | PASS |
| 13 | TV Home main YOU restored | 1920x1080 layout (4K capture) | Home main YOU, Continue 5 entries identical to baseline, My List 0 | `qa/runs/tv-g14-20-home-restored.png` | PASS |
| 14 | Emulator main editor (PIN passed) | 1920x1080 emulator | `EDIT PROFILE` YOU, static `MAIN PROFILE · NO CAP`, note `MAIN PROFILE CANNOT BE DELETED OR SET TO KIDS`, no DELETE, SAVE CHANGES top-right | `qa/runs/g14-17-editor-edit-main.png` | PASS |
| 15 | Emulator Profiles at font_scale 2.0 | 1920x1080 emulator, 2.0 | YOU + KIDS cards with full `KIDS · PG / TV-PG` metadata, action row and full 3-line footnote inside 1080 | `qa/runs/g14-18b-font2-profiles.png` | PASS |
| 16 | Emulator Edit Profile KIDS at font_scale 2.0 | 1920x1080 emulator, 2.0 | Editor wraps cleanly; avatar/name/kids toggle/SAVE CHANGES/CANCEL/DELETE PROFILE all visible; no clipped hint | `qa/runs/g14-19b-font2-editor-kids.png` | PASS |
| 17 | Emulator Delete KIDS? at font_scale 2.0 | 1920x1080 emulator, 2.0 | Amber confirm panel wraps warning in 3 lines; CANCEL focused, DELETE PROFILE visible, `BACK = CANCEL` | `qa/runs/g14-20-font2-delete-confirm.png` | PASS |
| 18 | Emulator PIN edit pad | 1920x1080 emulator | `ENTER PIN TO EDIT KIDS`, 4 slots, keypad with Digit 1 focused, KIDS footer behind | `qa/runs/g14-12-pin-edit-pad.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Emulator create/edit/delete flow | logcat `IvriirDiag`: `profile add id=pmxovspyb name=KIDS kids=true avatar=1`, `profile edit request id=... pin=false`, `profile edit id=... name=KIDS kids=true avatar=2 active=false`, `profile delete id=... name=KIDS ok=true remaining=1`, `profile purge id=... keys=0`; no FATAL | local profiles; no network call for edit/delete | uiautomator focused nodes: `Profile YOU, active` -> `Edit profile YOU` -> `NEW PROFILE` -> `Avatar...` -> `Kids profile, on...` -> `SAVE PROFILE` -> `Kids profile KIDS. Press OK to switch.` -> `DELETE PROFILE` -> `Cancel delete` -> `Delete profile KIDS. Permanent.` -> `Profile YOU, active` | PASS |
| 2 | Emulator PIN/edit gate | logcat `profile pin set`, `profile edit request ... pin=true`, `profile pin cleared`; no FATAL | local | focused `Digit 1` on `ENTER PIN TO EDIT KIDS`; wrong PIN resets and stays; correct PIN opens editor; CANCEL on confirm returns to editor | PASS |
| 3 | TV AFTMM G4 creation + PIN + switch | logcat `profile add id=pmxowens1 name=KIDS kids=true avatar=1`, `profile pin set`; no FATAL/ANR | local profile storage | focused `Kids profile KIDS. Press OK to switch.`; KIDS Home logged `home profile=pmxowens1 kids=true cap=pg rows=Top 10 for kids:10, Kids movies:12, Kids series:12, Family top rated:11` | PASS |
| 4 | TV KIDS cap filtering + playback | logcat `nav detail tmdb=82728 type=tv`, `detail info tmdb=82728 ... cert=TV-Y`, `nav play tmdb=82728 from=detail`, `player attempt=0 backend=vixsrc-direct ... state=3 ... rend=1280x720` pos 47154; no FATAL | engine `/v1/search`, `/v1/detail`, `/v1/play` normal; vixsrc-direct 720p stream played | Search game of thrones -> `NO RESULTS`; bluey -> `7 RESULTS`; Bluey Detail TV-Y with PLAY S1 E1; after relaunch `home forYou seed=tv:82728 row=Because you watched Bluey`; uiautomator `Bluey, S1 E1, 11% watched, 6:29 left` | PASS |
| 5 | TV PIN switch back to main + isolation | logcat `profile switch id=main name=YOU kids=false cap=none`, `home profile=main kids=false cap=none rows=Top 10 this week:10, New releases:20, Popular movies:20, Top rated:20, Popular series:20`, `home myList size=0`; no FATAL | normal engine rows | uiautomator Continue descs: Wheel of Time 26%, Game of Thrones 0%, Only Murders 7%, Witcher 16%, Bad Day 94%; no Bluey | PASS |
| 6 | TV edit gate + delete KIDS + purge | logcat `profile edit request id=pmxowens1 pin=true`, `profile purge id=pmxowens1 keys=1`, `profile delete id=pmxowens1 name=KIDS ok=true remaining=1`; no FATAL | local | focused `Digit 1`, then `Avatar...`, DOWN1 kids toggle, DOWN2 SAVE CHANGES, DOWN3 CANCEL, DOWN4 DELETE PROFILE, OK -> `Cancel delete`, RIGHT -> `Delete profile KIDS. Permanent.`, OK -> `Profile YOU, active` | PASS |
| 7 | TV PIN clear + restore Home | logcat `profile pin cleared`, `home profile=main kids=false cap=none ...`, `home forYou seed=tv:71914 row=Because you watched The Wheel of Time items=14`; no FATAL/ANR | normal engine rows | focused `Profile YOU, active`; final uiautomator 5 Continue descs identical to baseline; Profile strip YOU, My List 0 | PASS |
| 8 | Emulator font_scale 2.0 | logcat `ui fontScale=2.0 density=2.0`; no FATAL | local | focused nodes remain readable; D-pad reaches DELETE PROFILE at 2.0; screenshots show no truncation/clipping | PASS |

## What I saw

- Entry: TV Home main YOU with Avengers hero, Continue list of 5 living-room entries, Profile YOU; rail expanded; Profiles baseline only YOU with `EDIT · YOU`, `+ NEW PROFILE`, `PIN · OFF`.
- Result: KIDS profile created via `+ NEW PROFILE`; PIN ON; KIDS Home showed `TOP 10 FOR KIDS` and KIDS amber footer; "game of thrones" returned NO RESULTS; "bluey" returned 7 kid-safe results; Bluey Detail showed TV-Y and PLAY S1 E1; playback logged vixsrc-direct 720p to 47 s; after relaunch KIDS Home showed Bluey Continue 11% and Because you watched Bluey; main profile after PIN switch showed the original 5 Continue entries unchanged (no Bluey); edit/delete flow showed EDIT PROFILE with DELETE PROFILE, DELETE KIDS? confirm with CANCEL focused, then only YOU remained with PIN ON and purge keys=1; after PIN 1111 cleared, Profiles matched baseline and Home main YOU matched baseline with all 5 Continue entries. Emulator main editor, 2.0 grid/editor/confirm and PIN edit pad rendered cleanly.
- Mobile/dark (if relevant): Not applicable - Android TV dark Signal Guide (language C); no touch/browser; 10-foot D-pad ergonomics verified.
- Console/network: no FATAL/ANR in TV or emulator logcat; Bluey streamed via vixsrc-direct 720p; no failed engine requests reported by the app; no new endpoint added.
- Defects found: (1) DOWN from a card initially landed on `+ NEW PROFILE` instead of EDIT (geometry nearest-center); fixed with explicit card-down -> EDIT / action-up -> selected-card focus. (2) DELETE PROFILE was unreachable from editor D-pad; moved into the right button column under CANCEL with explicit down/up focus. (3) At font_scale 2.0 KIDS metadata truncated, footnote clipped below 1080 and the editor delete hint clipped; widened card scaling to 0.9x at large text and hid auxiliary action/delete hints above 1.25 scale. (4) PIN did not gate editing/deleting a profile; added `edit` PIN mode and main-profile lock. (5) Delete left scoped keys orphaned; added purge (`keys=1` on TV). (6) Active profile edit could leave stale Search cache; added `onProfileEdited` clear.

## Fixes made

- `app/app/src/main/java/com/ivriir/tv/Profiles.kt`: add `update()`, `canDelete()`, scoped-key purge in `delete()`, main profile stays uncapped.
- `app/app/src/main/java/com/ivriir/tv/ProfileScreens.kt`: contextual selected-profile action row, focus routing card-down/action-up, edit mode editor with PIN gate and main lock, DeleteConfirm overlay with safe default focus, responsive card width 0.9x at >1.15, hint omissions above 1.25, new logs `profile edit`, `profile delete`, `profile purge`.
- `app/app/src/main/java/com/ivriir/tv/Strings.kt`: centralised edit/delete/main profile/PIN edit strings.
- `app/app/src/main/java/com/ivriir/tv/MainActivity.kt`: `SgButton` `upFocus`; `onProfileEdited` clears Search cache.

## Evidence to present

- `qa/runs/tv-g14-01-home-main-before.png`, `qa/runs/tv-g14-05-profiles-pin-on.png`, `qa/runs/tv-g14-06-home-kids.png`, `qa/runs/tv-g14-08-kids-search-blocked.png`, `qa/runs/tv-g14-09-kids-search-bluey.png`, `qa/runs/tv-g14-11-bluey-detail.png`, `qa/runs/tv-g14-13-kids-home-continue.png`, `qa/runs/tv-g14-16-edit-kids.png`, `qa/runs/tv-g14-17-delete-confirm.png`, `qa/runs/tv-g14-18-profiles-after-delete.png`, `qa/runs/tv-g14-19-profiles-restored.png`, `qa/runs/tv-g14-20-home-restored.png`.
- Emulator: `qa/runs/g14-17-editor-edit-main.png`, `qa/runs/g14-18b-font2-profiles.png`, `qa/runs/g14-19b-font2-editor-kids.png`, `qa/runs/g14-20-font2-delete-confirm.png`, `qa/runs/g14-12-pin-edit-pad.png`.

## Remaining gaps

- PG-13 maturity tier is supported by the engine but still not exposed in the Profile UI (single KIDS cap tier PG / TV-PG).
- Editing an existing profile's name/avatar and saving was exercised on emulator only, not re-run on TV AFTMM (TV exercised the editor UI, PIN gate, focus path and delete).
- 20-character profile name button width/navigation was not screenshot-exercised; input and `Profiles.update` enforce the 20-char cap and action row wraps via FlowRow.
- PIN is required to edit/delete/switch when set, not to create a profile (switching to a newly created profile still requires PIN; user can create an unreachable profile).
- Per-profile My List and saved-quality isolation were not separately exercised on TV this pass; Continue Watching isolation was exercised (Bluey only in KIDS, 5 living-room entries intact in main).
- TalkBack spoken audio remains untestable on Fire OS (no TalkBack package); semantics/uiautomator node descriptions verified; emulator API 28 TalkBack evidence stands from G7.
