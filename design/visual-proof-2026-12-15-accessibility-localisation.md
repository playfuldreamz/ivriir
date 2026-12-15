# Visual proof - Ivriir G7 accessibility + localisation polish

- Date: 2026-12-15
- Harness/driver: adb (`emulator-5554`, Android 9 / API 28, 1920x1080, density 2.0) + real app D-pad flow + uiautomator XML + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no browser URL)
- User viewport: 1920x1080 Fire TV layout (960x540 dp, density 2.0); `font_scale` 1.0, 1.3 and 2.0
- Persisted state seeded: fresh app data (`pm clear`) on the main profile; font_scale set via
  `settings put system font_scale 1.3|2.0` (deleted back to 1.0 afterwards); TalkBack enabled via
  `settings put secure enabled_accessibility_services com.google.android.marvin.talkback/...TalkBackService`
  and `accessibility_enabled 1` for the walkthrough, then disabled; quality preference returned to Auto
- Runtime driver: adb input / screencap / uiautomator dump / logcat `IvriirDiag` (Chrome DevTools
  does not apply to a native TV app)

## Acceptance path

> From Search, click (D-pad OK) the first result "Game of Thrones" -> expect Detail with title,
> 720P/1080P/4K readiness pills, PLAY S1 E1 focused and fully on screen at font_scale 2.0 -> click
> PLAY -> expect the player with the OSD on DOWN; with TalkBack enabled, expect the focused node
> on Home, Search results, Detail actions, the player surface, the OSD transport pills and the
> quality/subtitle/audio menu rows to carry meaningful descriptions (for example "Forward 10
> seconds"), expect the status footer to keep its full text at font_scale 2.0, and expect no
> clipped headline, rail label, action or transport pill at 1.3 or 2.0 text scale.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Before: Search at font_scale 2.0 (baseline gk92) | 1920x1080, font_scale 2.0 | Baseline defect recorded: rail labels truncate to "Cont.../Popul.../Top r...", result title cuts to "Game of Thr..." | `qa/runs/g7-before-font2-search.png` | FAIL (baseline) |
| 2 | Before: Detail at font_scale 2.0 (baseline gk92) | 1920x1080, font_scale 2.0 | Baseline defect recorded: action row pushed off-screen, hint squeezed vertically, genres truncated | `qa/runs/g7-before-font2-detail.png` | FAIL (baseline) |
| 3 | Home at font_scale 2.0 (fixed layout, gk97 family) | 1920x1080, font_scale 2.0 | Hero meta/title/synopsis completely visible, OPEN focused and on screen, rail labels and version line not clipped | `qa/runs/g7-font2-home-fixed.png` | PASS |
| 4 | Search results "game of thrones" at font_scale 2.0 | 1920x1080, font_scale 2.0 | 2-column rows wrap titles to 2 lines with ellipsis instead of hard clipping; 20 RESULTS and footer hint visible; rail labels complete | `qa/runs/g7-font2-results.png` | PASS |
| 5 | Detail at font_scale 2.0 (gk98 is the final header fix) | 1920x1080, font_scale 2.0 | Opens at scroll top: 2011/TV/8.476 meta, 720P/1080P/4K pills, title, 2-line synopsis, cert/genres wrapped, PLAY S1 E1 focused, TRAILER, MY LIST, hint and CAST heading visible | `qa/runs/g7-font2-detail-fixed.png` | PASS |
| 6 | Player OSD at font_scale 2.0 | 1920x1080, font_scale 2.0 | Six transport pills wrap to a second row (QUALITY 1080P fully visible); footer status shows "PLAYING . 1080P . VIDFAST-DIRECT . BUF HEALTHY" in full with legend wrapped below | `qa/runs/g7-font2-player-osd-fixed.png` | PASS |
| 7 | Quality menu at font_scale 2.0 | 1920x1080, font_scale 2.0 | Menu panel widened: AUTO . 1080P, 2160P (4K) AVC (15957 KBPS), 1080P selected, 720P, 480P each on one line; OSD footer + legend still on screen | `qa/runs/g7-font2-quality-menu-fixed.png` | PASS |
| 8 | Profiles at font_scale 2.0 | 1920x1080, font_scale 2.0 | Card widens so "ADULT . NO CAP" and ACTIVE stay on one line; NEW PROFILE / PIN . OFF and footnote remain fully visible | `qa/runs/g7-font2-profiles-fixed.png` | PASS |
| 9 | Profile editor at font_scale 2.0 | 1920x1080, font_scale 2.0 | Overlay replaces the grid: NEW PROFILE panel from the top, avatar focused, wide name field, KIDS toggle, SAVE PROFILE and CANCEL visible, no clipped background card or footnote sliver | `qa/runs/g7-font2-profile-editor-fixed.png` | PASS |
| 10 | PIN pad at font_scale 2.0 | 1920x1080, font_scale 2.0 | Overlay replaces the grid: SET A NEW 4-DIGIT PIN, four slots, 4x3 keypad with digit 1 focused, no clipped background text | `qa/runs/g7-font2-pinpad-fixed.png` | PASS |
| 11 | Home at font_scale 1.3 | 1920x1080, font_scale 1.3 | Rail widened modestly; all labels, hero and shelf cards legible; no clipping | `qa/runs/g7-font13-home.png` | PASS |
| 12 | Search results at font_scale 1.3 | 1920x1080, font_scale 1.3 | Titles wrap cleanly, rating stays inline, footer visible | `qa/runs/g7-font13-results.png` | PASS |
| 13 | Detail at font_scale 1.3 | 1920x1080, font_scale 1.3 | Full header fits: 4-line synopsis cap -> compact 2-line cap, pills, title, PLAY focused, CAST strip starts below | `qa/runs/g7-font13-detail.png` | PASS |
| 14 | Player OSD at font_scale 1.3 | 1920x1080, font_scale 1.3 | Six pills still on one row, footer one line (status left, legend right) | `qa/runs/g7-font13-player-osd.png` | PASS |
| 15 | Home at font_scale 1.0 | 1920x1080, font_scale 1.0 | Locked Signal Guide layout unchanged: full hero, cards, rail 150 dp | `qa/runs/g7-font10-home.png` | PASS |
| 16 | Detail at font_scale 1.0 | 1920x1080, font_scale 1.0 | 4-line synopsis restored, all actions on one row, PLAY focused at top | `qa/runs/g7-font10-detail.png` | PASS |
| 17 | Quality menu at font_scale 1.0 | 1920x1080, font_scale 1.0 | Menu rows in uppercase label voice, selected 1080P row marked, footer full | `qa/runs/g7-font10-quality-menu.png` | PASS |
| 18 | Profiles / editor / PIN at font_scale 1.0 | 1920x1080, font_scale 1.0 | Main grid, editor overlay and PIN overlay all clean with the new single-task overlay layout | `qa/runs/g7-font10-profiles.png`, `qa/runs/g7-font10-profile-editor.png`, `qa/runs/g7-font10-pinpad.png` | PASS |
| 19 | Final build gk107 normal mode: Player OSD after real Search -> Detail -> PLAY | 1920x1080, font_scale 1.0, TalkBack off | OSD shows PAUSE focused, all six pills, PLAYING . 1080P . VIDFAST-DIRECT . BUF HEALTHY; no regression from the TalkBack focus path | `qa/runs/g7-final-player-osd.png` | PASS |
| 20 | Final build gk107 with TalkBack enabled: OSD transport pills | 1920x1080, font_scale 1.0, TalkBack on | TalkBack focus outline + green fill both land on FWD 10S; uiautomator focused node is the "Forward 10 seconds" Button; logcat shows pill focus 0 -> 1 -> 2 and requestFocus ok=true | `qa/runs/g7-tb-final-pills.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Home, font_scale 2.0 (gk97) | logcat `ui fontScale=2.0 density=2.0`; no FATAL | engine rows loaded (home profile lines) | `qa/runs/g7-fx-home.xml`: "Dune: Part Three" bounds [296,255][799,340] fully below top bar; OPEN Button content-desc=OPEN focused=true; rail items content-desc HOME..PROFILES; V0.2.2-TVPASS bounds end at y=1074 | PASS |
| 2 | Search empty + results (gk94/gk96) | no FATAL | search API returned 20 results; warm-search mint logged | `qa/runs/g7-f-search-empty.xml`: EditText text="game of thrones"; active rail SEARCH selected=true not clickable; `qa/runs/g7-g-results.xml`: result row content-desc "Game of Thrones, series, 2011, rated 8.5. Press OK to open." clickable=true focusable=true; children Texts retained for QA geometry | PASS |
| 3 | Detail (gk94/gk107) | nav detail tmdb=1399; detail info genres=3 cert=TV-MA cast=8 | vixsrc hit / premint hit top=2160p | `qa/runs/g7-h-detail.xml`: PLAY S1 E1, TRAILER, MY LIST Button nodes with content-desc; PLAY focused=true; `qa/runs/g7-fx-detail.xml` font_scale 2.0: title y=248, description y=347..475, PLAY y=706..802 focused=true, hint y=905..952 | PASS |
| 4 | Player surface + OSD (gk95/gk98) | premint hit; firstFrame ttffMs=2016 (gk96) / 2250 (gk107 normal run) | vidfast-direct 1080p playing, buffer healthy | `qa/runs/g7-o-player-osd.xml`: surface Button content-desc "Game of Thrones, S1 E1. PLAYING. 1080p, vidfast-direct, buffer healthy. Press OK to pause. Up for video controls."; pills Pause / Back 10 seconds / Forward 10 seconds / Subtitles, on / Audio, default / Quality, 1080p; live region View content-desc "PLAYING. 1080p, vidfast-direct, buffer healthy."; footer TextView keeps text="PLAYING . 1080P . VIDFAST-DIRECT . BUF HEALTHY" | PASS |
| 5 | OSD at font_scale 2.0 (gk98/gk99) | ui fontScale=2.0 density=2.0 | same stream | `qa/runs/g7-fx-player-osd.xml`: Quality pill Button bounds [56,844][525,940], footer status TextView bounds [84,944][1437,986]; `qa/runs/g7-fx-quality-menu2.xml`: each menu row height ~71 px, width 872 px | PASS |
| 6 | Quality menu pick (normal D-pad, gk96 + gk107 final) | logcat: qualitymenu present=[480, 720, 1080, 2160] labels=[Auto . 1080p, ...]; quality pick index=4 label=480p (1305 kbps) height=480; apply ui target=480 from=1080; apply done want=480 rend=480 dt=1092ms | rendition switch applied | menu opened from focused pill only after consuming OK key-up (gk96 fix); selection log labels unchanged so qa/app_flow.py parsing stays compatible | PASS |
| 7 | Profiles / editor / PIN at font_scale 2.0 (gk99) | ui fontScale=2.0 density=2.0 | local profiles | `qa/runs/g7-fx-profiles.xml`: Profile YOU, active Button bounds [44,221][518,599]; `qa/runs/g7-fx-editor.xml`: profile grid absent while editor open, Avatar focused=true, SAVE PROFILE and CANCEL nodes; `qa/runs/g7-fx-pinpad.xml`: SET A NEW 4-DIGIT PIN summary + Digit 1..9/Delete/Cancel Buttons, Digit 1 focused=true | PASS |
| 8 | TalkBack Home + Search + Detail (gk101/gk105) | TalkBack service enabled, Google TTS bound; logcat SpeechController audio focus requests; no FATAL | search/warm same as normal | `qa/runs/g7-tb-02-home-right.xml` focused content-desc=SEARCH; `g7-tb-03-home-right2.xml` rail HOME; `g7-tb-04-home-down.xml` rail SEARCH; `g7-tb-07-search-screen.xml` focused EditText; `g7-tb-09-search-after-back.xml` EditText text="game of thrones"; `g7-tb-10-result1.xml` focused result content-desc "Game of Thrones, series, 2011, rated 8.5. Press OK to open."; `g7-tb-27-detail-series.xml` / `g7-tb-40-detail.xml` focused PLAY S1 E1 | PASS with search-field caveat below |
| 9 | TalkBack player surface + pills (final gk107) | logcat: play tap tmdb=1399; firstFrame ttffMs=1573; tb pill focus index=0; tb pill right from=0 to=1 ok=true; tb pill right from=1 to=2 ok=true | vidfast-direct 1080p | `qa/runs/g7-tb-final-pills.xml`: focused node class=android.widget.Button content-desc="Forward 10 seconds" clickable=true focusable=true focused=true; `g7-tb-41-surface.xml`: surface Button desc "Game of Thrones, S1 E1. PLAYING. 1080p, vidfast-direct, buffer healthy. Press OK to pause. Up for video controls."; `g7-tb-42-pill0.xml` / `qa/runs/g7-tb-30-player-pill0.png`: Play pill focused after OK pause + DOWN | PASS |
| 10 | TalkBack subtitle menu rows (gk105) | subsmenu n=1 on=true menu=[ENGLISH . DEFAULT]; ENTER on Off row logs "subs off"; BACK restores surface focus | track list from HLS | `qa/runs/g7-tb-57-menu-open.xml` focused content-desc="ENGLISH . DEFAULT" class=android.view.View checkable=true checked=true clickable=true focusable=true; `qa/runs/g7-tb-58-menu-off.xml` after DOWN focused content-desc="Off"; logcat "subs off" after ENTER; `g7-tb-54-menu-down.xml` same Off focus on gk105 | PASS |
| 11 | QA harness compatibility | `python -m py_compile qa/app_flow.py qa/smoke_check.py qa/harness.py` exit 0 | n/a | `python qa/test_nav.py`: Ran 5 tests OK; `qa/app_flow.py` wait_for_play accepts legacy text PLAY or accessible content-desc PLAY...; `qa/smoke_check.py` `_rows` is case-insensitive and PLAY check matches text or content-desc; `qa/harness.py` `_geom` filters to poster-card boxes so rail/top-bar content-desc nodes do not skew focus pitch | PASS |

## What I saw

- Entry: Fresh install on emulator-5554; normal flow Search -> typed "game of thrones" -> BACK hides IME
  -> DOWN focused first result -> OK opened Detail tmdb 1399 -> OK PLAY -> firstFrame 2.25 s
  (vidfast-direct 1080p) -> DOWN raised the OSD. A second walkthrough enabled TalkBack and used the
  same Search -> Detail -> Player path (plus the Detail deep-link diagnostic on the final build for
  the pill-focus capture), then font_scale 1.3 and 2.0 runs repeated Home, Search, Detail, Player,
  Quality menu, Profiles, Profile editor and PIN pad at each scale.
- Result: At font_scale 2.0 the baseline clipping is gone in every captured surface. Home opens with
  the hero title/spec block fully visible; Search result titles wrap to two lines; Detail opens at
  scroll top with pills, title, synopsis, wrapped genres and the focused PLAY button all on screen;
  the OSD wraps the transport into two rows and the footer shows the full status with the legend on a
  second line; the widened quality menu keeps every row on one line; Profiles/editor/PIN are clean.
  At 1.3 and 1.0 the locked Signal Guide layout is unchanged apart from the intentional rail widening
  at >1.15 and uppercase pill/menu labels. TalkBack focus stops show clean single nodes on Home
  cards/rail, Search results, Detail actions, player surface, OSD pills (including the final build
  walking Play -> Back 10 seconds -> Forward 10 seconds with the focus outline and green fill on the
  same pill) and menu rows (English . Default -> Off), and activating Off logged "subs off".
- Mobile/dark: Not applicable - Android TV dark Signal Guide (language C, `ivriir-player` study);
  "mobile native" is read as 10-foot D-pad ergonomics: focus order, remote OK/BACK, no touch zoom.
  All screenshots are the dark TV surface.
- Console/network: No app crash/FATAL in any run after gk101; one ART VerifyError was caught and
  fixed by extracting the OSD transport row and menu panel into smaller composables (gk100 -> gk101).
  Network calls are the normal engine `/v1/search`, `/v1/detail`, `/v1/play` plus the premint/stream
  requests; no new endpoint was added.
- Defects found: (1) gk94 rail focus indicator used fillMaxHeight inside a heightIn row, expanding
  HOME to the whole rail; fixed to fixed 36 dp. (2) gk95 player surface/live region were drawn behind
  the AndroidView so accessibility hid them; moved above the PlayerView as a sibling of the OSD.
  (3) gk96 OK key-up reached the focused clickable surface after onPreviewKeyEvent opened the quality
  menu, instantly selecting the current row; key-up is now consumed too. (4) font_scale 2.0: Home
  hero title clipped by focus bring-into-view scroll (fixed with a post-focus scrollToItem(0)); Detail
  opened scrolled 325 px down with title/pills unreachable by D-pad (compact header + scrollTo(0));
  Player OSD pushed the Quality pill off-screen and ellipsized the footer (FlowRow transport + FlowRow
  footer); quality menu wrapped "2160P (4K) AVC ..." to two lines and pushed the footer legend off
  screen (panel widened to 460 dp); Profiles card truncated "ADULT . NO CAP" (responsive card width);
  editor/PIN scrolled the profile grid half under the top bar and clipped the footnote (overlay owns
  the page); rail version line clipped at the bottom edge (tighter footer padding). (5) TalkBack: the
  player surface consumed D-pad arrows for controlIndex while accessibility focus stayed on the
  surface, pills were unreachable (TalkBack now gets real Compose focus on pills/menu rows with a
  dedicated row handler); gk100 NativePlayer VerifyError fixed by extraction.

## Fixes made

- `app/app/src/main/java/com/ivriir/tv/Strings.kt` (new): all visible UI copy centralised in
  `internal object Str` (uppercase rail/pill/menu labels and prose strings) plus spoken-description
  builders; log-only labels (`Auto . 1080p`, `720p - switch source (~12s)`) intentionally keep their
  parse-compatible form while display surfaces uppercase them.
- `app/app/src/main/java/com/ivriir/tv/A11y.kt` (new): `spokenLabel`, `sgA11y`, `sgClearA11y`
  (role/selected/state/disabled/testTag/click), `sgLive`, `sgA11yText`, `sgLiveRegion`, `sgDecorative`.
- `MainActivity.kt`: roles + labels on SgLabel/SgButton/SgPrimaryButton/rail items (Role.Tab +
  selected)/rail toggle; PosterCard rich spoken label + testTag; Detail pills/blocked live region/
  resume toggle/cast/episodes semantics; Search field label, recent/clear rows, merged result rows
  with visible text retained; Player accessible surface + one polite live region above the PlayerView,
  OSD pill/menu-row descriptions and state, uppercase pill/menu/footer tokens, TalkBack real-focus
  path for pills and menu rows, key-up consumption; FlowRow/heightIn/responsive width fixes for 2.0;
  Detail/Home initial scroll fixes; font_scale log.
- `ProfileScreens.kt`: strings via Str, FlowRows, responsive ProfileCard width, merged profile card /
  avatar / Kids switch / PIN key semantics with descriptions, overlay owns the page while editor or
  PIN pad is open.
- `UpdateUi.kt`: update prompt strings via Str.
- `qa/app_flow.py`: `wait_for_play` accepts the accessible `PLAY...` content-desc; `qa/smoke_check.py`:
  quality-row regex case-insensitive, PLAY checks text or content-desc; `qa/harness.py`: `_geom`
  counts only poster-card content-desc boxes.

## Evidence to present

- Baseline vs fixed at font_scale 2.0: `qa/runs/g7-before-font2-search.png`,
  `qa/runs/g7-before-font2-detail.png`, `qa/runs/g7-font2-home-fixed.png`,
  `qa/runs/g7-font2-detail-fixed.png`, `qa/runs/g7-font2-player-osd-fixed.png`,
  `qa/runs/g7-font2-quality-menu-fixed.png`, `qa/runs/g7-font2-profiles-fixed.png`,
  `qa/runs/g7-font2-profile-editor-fixed.png`, `qa/runs/g7-font2-pinpad-fixed.png`.
- Intermediate scale: `qa/runs/g7-font13-home.png`, `qa/runs/g7-font13-results.png`,
  `qa/runs/g7-font13-detail.png`, `qa/runs/g7-font13-player-osd.png`.
- Normal scale and final build: `qa/runs/g7-font10-home.png`, `qa/runs/g7-font10-detail.png`,
  `qa/runs/g7-font10-quality-menu.png`, `qa/runs/g7-final-player-osd.png`.
- TalkBack: `qa/runs/g7-tb-final-pills.png` (final build, focused Forward 10 seconds pill with
  focus outline + green fill), `qa/runs/g7-tb-42-pill0.png` (Play pill focused),
  `qa/runs/g7-tb-30-player-pill0.png`.

## Remaining gaps

- TV sign-off (AFTMM `192.168.1.195:5555`, Fire OS 7.1.2 / API 25, gk107 APK installed over gk89,
  2026-12-15) completed after the emulator runs: real-flow Search -> Detail -> PLAY on TV verified
  4K playback (`rend=3840x2160`, state=3; GoT PLAY->firstFrame 3.04 s: tap 05:03:16.925, premint hit
  17.697, firstFrame 19.962 `ttffMs=1807`), 1080-class Only Murders S3E1 PLAY->firstFrame 2.94 s
  (`ttffMs=1557`), SKIP RECAP + `skip-recap to=55300ms`, My List persistence/removal, Profiles/
  editor/PIN layout, and font_scale 2.0 on Home, Search results and Detail
  (`qa/runs/tv-g7-25-font2-home.png`, `qa/runs/tv-g7-26-font2-results.png`,
  `qa/runs/tv-g7-27-font2-detail.png`). Fire OS has no Google TalkBack/VoiceView package, so the
  TalkBack walkthrough stays emulator-API-28 evidence; the 2.0 Player OSD screenshot stays emulator
  evidence (TV 2.0 run covered Home/Search/Detail). TV was left at font_scale 1.0, accessibility off,
  My List 0, pref Auto, main profile.
- TalkBack speech audio is not captured in this headless emulator run: TalkBack was confirmed enabled
  (`enabled_accessibility_services` + TTS bound + SpeechController audio-focus requests) and every
  focus stop was proved with uiautomator `focused="true"` content-desc dumps, but the audible wording
  was not recorded. In particular the Search field's focused EditText node has an empty
  `content-desc` attribute in uiautomator while its child View carries "Search field. Type a title.";
  the exact wording TalkBack speaks for that field is unverified (all action controls, cards, rail
  items, pills and menu rows have non-empty content-desc on the focused node).
- Detail at font_scale 2.0 shows a 2-line synopsis with ellipsis (full synopsis at normal scale) to
  keep the title, readiness pills and PLAY inside one viewport; this is a deliberate large-text
  trade-off, not a clipping bug, and secondary synopsis text is the only content shortened.
- At font_scale 2.0 the quality menu panel is 460 dp wide and the transport wraps to two rows; this
  is verified on 1920x1080 only. Other resolutions/densities were not tested.
- Auto-hide on the player OSD is 4 s; under TalkBack the emulator's adb key latency (about 1 s per
  injected key) makes scripted multi-step menu walks timing-sensitive, so the final build's automated
  TalkBack proof covers the pill walk; menu-row focus activation was proved on gk105/gk106 (identical
  menu code) with XML + "subs off" log.
