# Visual proof - Ivriir profile maturity tiers (PG-13), PIN-gated create, subtitle failover

- Date: 2026-12-15
- Harness/driver: adb D-pad key events + uiautomator XML + `screencap -p`/`adb pull` + logcat `IvriirDiag`; emulator-5554 (Android 9 / API 28) and Fire TV AFTMM 192.168.1.195:5555 (Fire OS 7.1.2 / API 25)
- App URL: native Android TV app `com.ivriir.tv` (no browser URL)
- User viewport: emulator 1920x1080 Fire TV layout (960x540 dp, density 2.0), `font_scale` 1.0 and 2.0; TV AFTMM 1920x1080 layout (native 3840x2160 capture)
- Persisted state seeded: emulator `pm clear` then YOU + TEEN profile created through UI, TEEN My List Dark Knight tmdb 155; TV living-room main YOU preserved, PIN 1111 set, TEEN created via PIN gate, deleted via edit/delete UI, PIN cleared, Home restored
- Runtime driver: adb / uiautomator / logcat (Chrome DevTools does not apply to a native TV app)

## Acceptance path

> From Profiles with PIN ON, click `+ NEW PROFILE` -> expect `ENTER PIN TO CREATE A PROFILE`; wrong PIN 2222 -> expect `WRONG PIN`, correct 1111 -> expect `NEW PROFILE` editor; click MATURITY twice -> expect `TEEN · MOVIES ≤ PG-13 · SERIES ≤ TV-14` and auto name TEEN; click SAVE -> expect TEEN card `TEEN · PG-13 / TV-14`; switch to TEEN -> expect `cap=pg13` Home rows, Search "the dark knight" 7 results, Dark Knight Detail PG-13 with MY LIST add in TEEN only; on player, click SUBTITLES -> OFF, trigger automatic vixsrc→vidfast source switch -> expect Off still selected and log `subs restore off`.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Emulator NEW PROFILE editor, MATURITY on KIDS | 1920x1080 | Name KIDS, amber `KIDS · MOVIES ≤ PG · SERIES ≤ TV-PG`, SAVE PROFILE/CANCEL, no clipping | `qa/runs/g15-01-editor-kids-tier.png` | PASS |
| 2 | Emulator NEW PROFILE editor, MATURITY on TEEN | 1920x1080 | Name TEEN, amber `TEEN · MOVIES ≤ PG-13 · SERIES ≤ TV-14` fully inside panel | `qa/runs/g15-02-editor-teen-tier.png` | PASS |
| 3 | Emulator Profiles after saving TEEN (first build, pre-width-fix) | 1920x1080 | Baseline defect: TEEN card label truncated `TEEN · PG-13 / TV-...` | `qa/runs/g15-03-profiles-teen-card.png` | FAIL (baseline, fixed) |
| 4 | Emulator Profiles YOU + TEEN after width fix | 1920x1080 | Full `TEEN · PG-13 / TV-14` amber metadata, contextual actions `EDIT · YOU`, `+ NEW PROFILE`, `PIN · OFF`, full footnote | `qa/runs/g15-04-profiles-you-and-teen.png` | PASS |
| 5 | Emulator TEEN Home | 1920x1080 | `TOP 10 FOR KIDS` capped rows, rail footer `TEEN` + `TEEN · PG-13 / TV-14`, no main Continue | `qa/runs/g15-05-home-teen.png` | PASS |
| 6 | Emulator TEEN Search "the dark knight" | 1920x1080 | 7 RESULTS, kid/teen-safe results (The Dark Knight, Rises, etc.), TEEN footer | `qa/runs/g15-06-teen-search-dark-knight.png` | PASS |
| 7 | Emulator Dark Knight Detail in TEEN, MY LIST added | 1920x1080 | PG-13 cert allowed, PLAY/TRAILER/`✓ MY LIST` visible, TEEN footer | `qa/runs/g15-08-teen-detail-mylist-added.png` | PASS |
| 8 | Emulator main Home after switching back from TEEN | 1920x1080 | Main rows, My List absent (size=0), no TEEN data leak | `qa/runs/g15-10-home-main-no-teen-mylist.png` | PASS |
| 9 | Emulator PIN-gated create pad | 1920x1080 | Amber `ENTER PIN TO CREATE A PROFILE`, 4 slots, keypad, Digit 1 focus | `qa/runs/g15-11-pin-create-pad.png` | PASS |
| 10 | Emulator PIN create wrong PIN | 1920x1080 | `WRONG PIN` shown, entry reset, editor not opened | `qa/runs/g15-12-pin-create-wrong.png` | PASS |
| 11 | Emulator PIN create correct 1111 | 1920x1080 | NEW PROFILE editor opens (avatar focus, MATURITY ADULT · NO CAP) | `qa/runs/g15-13-pin-create-editor.png` | PASS |
| 12 | Emulator TEEN Home My List after adding Dark Knight | 1920x1080 | `MY LIST 1` row with The Dark Knight, TEEN footer, main My List unaffected | `qa/runs/g15-14-home-teen-mylist.png` | PASS |
| 13 | Emulator Profiles at font_scale 2.0 | 1920x1080, 2.0 | YOU + TEEN cards with full metadata, action row, short footnote fully visible inside 1080 | `qa/runs/g15-15b-font2-profiles-teen.png` | PASS |
| 14 | Emulator Edit TEEN at font_scale 2.0 | 1920x1080, 2.0 | Editor shows TEEN tier text wrapped cleanly, SAVE CHANGES/CANCEL/DELETE PROFILE visible, no clipped hint | `qa/runs/g15-16-font2-editor-teen.png` | PASS |
| 15 | TV AFTMM PIN-gated create pad | 1920x1080 layout (4K capture) | `ENTER PIN TO CREATE A PROFILE`, Digit 1 focused | `qa/runs/tv-g15-01-pin-create-pad.png` | PASS |
| 16 | TV AFTMM NEW PROFILE editor TEEN | 1920x1080 layout (4K capture) | Name TEEN, `MATURITY TEEN · MOVIES ≤ PG-13 · SERIES ≤ TV-14`, SAVE PROFILE/CANCEL | `qa/runs/tv-g15-02-editor-teen.png` | PASS |
| 17 | TV AFTMM Profiles YOU + TEEN, PIN ON | 1920x1080 layout (4K capture) | Full TEEN card metadata, `EDIT · TEEN`, `DELETE · TEEN`, `PIN · ON`, KIDS/TEEN footnote | `qa/runs/tv-g15-03-profiles-teen.png` | PASS |
| 18 | TV AFTMM Profiles after TEEN delete + PIN clear | 1920x1080 layout (4K capture) | Only YOU card, `EDIT · YOU`, `+ NEW PROFILE`, `PIN · OFF` (baseline restored) | `qa/runs/tv-g15-04-profiles-restored.png` | PASS |
| 19 | TV AFTMM Home restored | 1920x1080 layout (4K capture) | Home main YOU, original 5 Continue entries unchanged, My List 0 | `qa/runs/tv-g15-05-home-restored.png` | PASS |
| 20 | Emulator player after automatic vixsrc->vidfast failover | 1920x1080 | SUBTITLES menu open on vidfast-direct 1080p with `OFF` selected dot and `ENGLISH · DEFAULT` unselected (sel=false) | `qa/runs/g16-subs-off-after-failover.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Emulator tier create/cycle | logcat `profile add ... name=KIDS kids=true cap=pg avatar=1`, `profile add ... name=TEEN kids=false cap=pg13 avatar=1`; no Ivriir FATAL | local profiles | focused `Maturity: Adult...` -> `Maturity: Kids...` -> `Maturity: Teen...`; `Teen profile TEEN. Press OK to switch.` | PASS |
| 2 | Emulator TEEN cap rows/search/detail | logcat `profile switch ... cap=pg13`, `home profile=... kids=false cap=pg13 rows=Top 10 for kids:10, Kids movies:12, Kids series:12, Family top rated:11`, `nav detail tmdb=155`, `detail info tmdb=155 ... cert=PG-13`; no Ivriir FATAL | engine `/v1/search?cap=pg13` returned 7 results; detail normal | Search XML `7 RESULTS`; Detail content-desc `PLAY`, `MY LIST`; no blocked notice | PASS |
| 3 | Emulator per-profile My List | logcat `mylist toggle tmdb=155 in=true`, TEEN `home myList size=1 ids=movie:155`, main `home myList size=0 ids=`; no Ivriir FATAL | local My List | `g15-14` shows `MY LIST 1` Dark Knight; `g15-10` main has no My List row | PASS |
| 4 | Emulator PIN-gated create | logcat `profile pin set`, `profile create request pin=true`, `profile pin cleared`; no Ivriir FATAL | local | focused `Digit 1` on `ENTER PIN TO CREATE A PROFILE`; wrong PIN shows `WRONG PIN` and resets; correct 1111 opens `NEW PROFILE` editor | PASS |
| 5 | Emulator font_scale 2.0 | logcat `ui fontScale=2.0 density=2.0`; no Ivriir FATAL | local | grid cards show full `TEEN · PG-13 / TV-14`; short footnote ends inside 1080; editor tier wraps two lines and DELETE visible | PASS |
| 6 | TV AFTMM PIN-gated create TEEN | logcat `profile pin set`, `profile create request pin=true`, `profile add id=pmxp6rqcj name=TEEN kids=false cap=pg13 avatar=1`; no TV FATAL/ANR | local | focused path Digit 1 -> Avatar -> Maturity Adult -> Teen -> SAVE PROFILE; TEEN card `Teen profile TEEN. Press OK to switch.` | PASS |
| 7 | TV AFTMM TEEN edit/delete + PIN clear | logcat `profile edit request id=pmxp6rqcj pin=true`, `profile purge id=pmxp6rqcj keys=0`, `profile delete ... name=TEEN ok=true remaining=1`, `profile pin cleared`, `home profile=main kids=false cap=none ...`, `home myList size=0`; no TV FATAL/ANR | normal engine rows | focused `Cancel delete` then `Delete profile TEEN. Permanent.` -> `Profile YOU, active...`; final XML Continue descs match baseline 5 entries | PASS |
| 8 | Emulator subtitle Off across automatic source failover | logcat `subs off` (20:53:14), `standby commit enter/done` (20:53:38.017), `subs restore off` (20:53:38.409), `player attempt=1 backend=vidfast-direct ... rend=1920x1040`, `subsmenu n=1 on=false menu=[ENGLISH · DEFAULT] tracks=[... sel=false]`; no Ivriir FATAL | vixsrc-direct 720p -> vidfast-direct 1920x1040 stream | uiautomator menu texts `ENGLISH · DEFAULT`, `OFF`; screenshot shows OFF selected dot after switch | PASS |
| 9 | Emulator explicit embedded track across failover | logcat vixsrc `subsmenu n=5 on=true menu=[ITALIAN [FORCED], ITALIAN, ENGLISH, ENGLISH [CC], ENGLISH · DEFAULT]`; `subs select label=ENGLISH [CC] group=6 track=0`; standby commit; `player attempt=1 backend=vidfast-direct` | vixsrc 720p -> vidfast 1920x1040 | vidfast-direct exposes only one side-loaded English text track, already selected; desired language `en` therefore matched without needing an override change (no `subs restore` line because state was already satisfied) | PASS (language carried; exact-label path seen only by code) |

## What I saw

- Entry: TV Home main YOU with 5 living-room Continue entries; Profiles baseline only YOU with `EDIT · YOU`, `+ NEW PROFILE`, `PIN · OFF`, footnote.
- Result: Editor maturity row cycles amber KIDS then TEEN copy with auto name KIDS/TEEN; TEEN card shows full amber `TEEN · PG-13 / TV-14` at 1.0 and 2.0; TEEN Home uses capped rows and TEEN rail footer; Search "the dark knight" returns 7 results; Dark Knight Detail shows PG-13 and allows MY LIST; TEEN Home shows `MY LIST 1`, main Home shows no My List; PIN create gate requires 1111 (2222 shows `WRONG PIN`); TV AFTMM created TEEN through PIN gate, deleted TEEN through edit/delete with `purge keys=0 remaining=1`, cleared PIN and restored Home main YOU with 5 Continue entries unchanged. After automatic vixsrc->vidfast switch while subtitles were Off, `subs restore off` logged and SUBTITLES menu kept `OFF` selected with English track unselected.
- Mobile/dark (if relevant): Not applicable - Android TV dark Signal Guide (language C), D-pad only; no touch/browser.
- Console/network: no Ivriir FATAL/ANR on TV or emulator; emulator logcat had one unrelated `com.android.tv` Live TV DVR SQLite FATAL (system process PID 8075, `AsyncDvrDbTask-0`, missing `failed_reason` column) while the player exited; normal engine rows/search/detail and vixsrc/vidfast streams; no new endpoint.
- Defects found: (1) TEEN label truncated in 158 dp card (first build) -> card base 190 dp, responsive 0.86x scale. (2) Longer two-tier footnote clipped at 2.0 -> short footnote above 1.25 scale. (3) Create bypassed PIN -> PIN gate `create` mode with wrong-PIN reset. (4) Explicit subtitle Off/track lost across source failover -> `SubtitlePref` + idempotent restore on tracks/ready; verified Off restore on real automatic failover.

## Fixes made

- `app/app/src/main/java/com/ivriir/tv/Profiles.kt`: `CAP_PG13`, `Profile.cap` + JSON `cap` with legacy `kids` fallback and rollback mirror, `add`/`update` cap parameter and KIDS/TEEN default names, `certAllowed` pg13 rules, `capLabel`.
- `app/app/src/main/java/com/ivriir/tv/ProfileScreens.kt`: maturity cycle editor row (`tier`, `onTierCycle`, `tierFocus`, `tierLocked`), `requestCreate` PIN gate + `"create"` pin branch, 190 dp/0.86x card width, short footnote >1.25, card/footer strings/logs with cap.
- `app/app/src/main/java/com/ivriir/tv/Strings.kt`: tier copy/prefix/a11y, `pinCreateTitle`, `defaultProfileNameForTier`, `profilesFootnoteShort`, fixed `profileCardA11y` active suffix.
- `app/app/src/main/java/com/ivriir/tv/MainActivity.kt`: `railTargetTitle(capped)`, rail footer any-cap tier label; `SubtitlePref` data class, `subtitlePref` in NativePlayer, `applySubtitle` records pref, `restoreSubtitlePref` on `onTracksChanged`/`STATE_READY`/adoption, idempotent matching ladder.

## Evidence to present

- `qa/runs/g15-01-editor-kids-tier.png`, `qa/runs/g15-02-editor-teen-tier.png`, `qa/runs/g15-03-profiles-teen-card.png`, `qa/runs/g15-04-profiles-you-and-teen.png`, `qa/runs/g15-05-home-teen.png`, `qa/runs/g15-06-teen-search-dark-knight.png`, `qa/runs/g15-08-teen-detail-mylist-added.png`, `qa/runs/g15-10-home-main-no-teen-mylist.png`, `qa/runs/g15-11-pin-create-pad.png`, `qa/runs/g15-12-pin-create-wrong.png`, `qa/runs/g15-13-pin-create-editor.png`, `qa/runs/g15-14-home-teen-mylist.png`, `qa/runs/g15-15b-font2-profiles-teen.png`, `qa/runs/g15-16-font2-editor-teen.png`, `qa/runs/g16-subs-off-after-failover.png`.
- TV: `qa/runs/tv-g15-01-pin-create-pad.png`, `qa/runs/tv-g15-02-editor-teen.png`, `qa/runs/tv-g15-03-profiles-teen.png`, `qa/runs/tv-g15-04-profiles-restored.png`, `qa/runs/tv-g15-05-home-restored.png`.

## Remaining gaps

- Per-profile saved quality preference live UI check not exercised this pass (My List isolation was verified live: TEEN size=1 vs main size=0; quality keys are scoped via the same `Profiles.scopedKey` path tested earlier in code, but no UI evidence of different pinned qualities per profile).
- TV AFTMM pass for this change created/deleted TEEN through the UI and checked the card/editor; switching into TEEN and playing on TV was not re-run (TEEN Home/Search/Detail/My List verified on emulator; TV G4 KIDS full flow signed off on gk113).
- Subtitle failover: explicit Off restore verified on a real automatic vixsrc->vidfast standby swap; the exact embedded-label match path (e.g. English [CC]) could not be observed on a second source with multiple tracks because vidfast exposes only one side-loaded English track (language fallback matched it, already selected); the fallback PixelCopy swap path uses the same `NativePlayer` restore hook but was not separately re-run for subtitles.
- Emulator system `com.android.tv` Live TV DVR crash is unrelated to Ivriir and was not investigated.
- TalkBack spoken audio remains untestable on Fire OS (no package); emulator semantics/uiautomator descriptions verified.
- 20-character profile name button width and very long translated tier strings were not screenshot-exercised.
