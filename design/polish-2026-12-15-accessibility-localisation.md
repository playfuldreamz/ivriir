# Polish report - Ivriir G7 accessibility + localisation polish

- Date: 2026-12-15
- Repo / route(s): `Ivriir/` - Compose TV app: rail, Home, Search, Detail, Player OSD/menus, Profiles/editor/PIN, Update prompt, shared strings and semantics helpers
- Viewport(s): 1920x1080 Fire TV layout (960x540 dp, density 2.0); system font_scale 1.0, 1.3 and 2.0
- Theme(s): dark (C - Signal Guide, locked `ivriir-player` study)
- Device: Android TV emulator (`emulator-5554`, Android 9 / API 28, software decode)
- Persisted state or fixture: fresh app data (`pm clear`) on the main profile; main profile YOU; Game of Thrones tmdb 1399 searched and played via the real Search -> Detail -> PLAY path; font_scale toggled with `adb shell settings put system font_scale` and deleted afterwards; TalkBack enabled/disabled for the walkthrough; quality pref returned to Auto
- Workflow: Polish Your Product - five passes in order (break-ui -> fix-layout-shift -> mobile-native -> review-animations -> emil-design-eng)
- Related evidence: `design/visual-proof-2026-12-15-accessibility-localisation.md`; screenshots `qa/runs/g7-before-font2-search.png`, `qa/runs/g7-before-font2-detail.png`, `qa/runs/g7-font2-home-fixed.png`, `qa/runs/g7-font2-results.png`, `qa/runs/g7-font2-detail-fixed.png`, `qa/runs/g7-font2-player-osd-fixed.png`, `qa/runs/g7-font2-quality-menu-fixed.png`, `qa/runs/g7-font2-profiles-fixed.png`, `qa/runs/g7-font2-profile-editor-fixed.png`, `qa/runs/g7-font2-pinpad-fixed.png`, `qa/runs/g7-font13-home.png`, `qa/runs/g7-font13-results.png`, `qa/runs/g7-font13-detail.png`, `qa/runs/g7-font13-player-osd.png`, `qa/runs/g7-font10-home.png`, `qa/runs/g7-font10-detail.png`, `qa/runs/g7-font10-quality-menu.png`, `qa/runs/g7-font10-profiles.png`, `qa/runs/g7-font10-profile-editor.png`, `qa/runs/g7-font10-pinpad.png`, `qa/runs/g7-final-player-osd.png`, `qa/runs/g7-tb-final-pills.png`, `qa/runs/g7-tb-42-pill0.png`; uiautomator XML dumps `qa/runs/g7-fx-home.xml`, `qa/runs/g7-g-results.xml`, `qa/runs/g7-h-detail.xml`, `qa/runs/g7-o-player-osd.xml`, `qa/runs/g7-fx-player-osd.xml`, `qa/runs/g7-fx-quality-menu2.xml`, `qa/runs/g7-fx-profiles.xml`, `qa/runs/g7-fx-editor.xml`, `qa/runs/g7-fx-pinpad.xml`, `qa/runs/g7-tb-01..58*.xml`, `qa/runs/g7-tb-final-pills.xml`

## Verdict

- Ready; no P0/P1 left on the emulator surfaces covered. TV AFTMM sign-off for G1-G7 completed on
  gk107 (Fire OS 7.1.2 / API 25): real-flow 4K playback + 3.04 s warm start, 1080-class 2.94 s warm
  start, SKIP RECAP + 1080p playback, My List add/persist/remove, Profiles/editor/PIN layout, and
  font_scale 2.0 on Home/Search/Detail all verified on hardware (see plan 09 TV sign-off bullet).
  Remaining gaps are recorded in the visual proof: TalkBack spoken audio not captured (Fire OS has
  no TalkBack package; emulator-only), Search field editable-node description caveat, 2-line
  synopsis cap at font_scale 2.0, and 1920x1080-only testing; G4 kids/PIN flows and G5 subtitle/audio
  menu depth were not re-run on the TV.
- Passes not applicable and why: none skipped; "mobile native" is reinterpreted for a 10-foot TV
  surface as remote/D-pad ergonomics because there is no touch input or browser viewport.

## 1. Break UI - worst-case data

- Demo data / worst-case toggle path: real catalogue data (Game of Thrones S1E1 Detail with 8 cast,
  3 genres, TV-MA; 20-result search grid; 4-rung quality ladder 2160/1080/720/480 plus Auto); empty
  search field and recents state; Profile editor and PIN pad opened from the default profile; the
  worst case exercised for this goal is system `font_scale` 2.0 (200 percent text) on every main
  surface, plus 1.3 as an incremental step. Also exercised: long result titles ("Game of Thrones -
  Conquest & Rebellion: An Animated History..."), long synopsis, wrapped genre line, six transport
  pills, quality rows with bitrates, long profile metadata ("ADULT . NO CAP").
- Cases exercised: long titles, long synopsis, long labels, six pills at 2x text, menu rows with
  bitrates, profile card metadata, empty field placeholder, 20 results grid, editor/PIN overlays,
  and the player with TalkBack focus on pills and menu rows.
- Fixes:

| Before | After | Why |
|---|---|---|
| font_scale 2.0 rail truncated to "Cont.../Popul.../Top r..." (`qa/runs/g7-before-font2-search.png`) | Rail widens up to 225 dp at 2.0 and all labels read in full (`qa/runs/g7-font2-home-fixed.png`) | Android TV guidance says layouts must rearrange at larger text scales; fixed 150 dp labels cannot hold 200% mono text |
| Home hero title clipped in half at the top after focus scroll at 2.0 | Hero title/meta/spec/synopsis/OPEN all visible at scroll 0 (`qa/runs/g7-font2-home-fixed.png`) | Focus bring-into-view scrolled the LazyColumn 154 px; post-focus `scrollToItem(0)` returns to top while OPEN stays visible at 2.0 |
| Detail at 2.0 opened scrolled 325 px down: title and pills off-screen and unreachable by D-pad (`qa/runs/g7-before-font2-detail.png`) | Compact header at >1.25 scale (8 dp vertical padding, 2-line synopsis cap) + always scrollTo(0); Detail shows meta/pills/title/synopsis/genres/PLAY/MY LIST/hint at top (`qa/runs/g7-font2-detail-fixed.png`) | The focused PLAY must stay visible at scroll 0 and the header must fit one viewport so the title is reachable without touch scrolling |
| Player OSD at 2.0 pushed the QUALITY pill off the right edge and ellipsized the footer to "VIDFAST-DIRECT ..." losing BUF HEALTHY | Transport pills wrap to a second row; footer FlowRow shows full status and moves legend to a second line (`qa/runs/g7-font2-player-osd-fixed.png`) | Status is information; controls must not disappear at large text |
| Quality menu at 2.0 wrapped "2160P (4K) AVC (15957 KBPS)" onto two lines and pushed the footer legend off screen | Menu panel 460 dp at >1.25: every row single line and footer status + legend both visible (`qa/runs/g7-font2-quality-menu-fixed.png`) | Menu rows are fixed-label mono controls; widths must scale with text |
| Profile card truncated "ADULT . NO CAP" to "ADULT . ..."; editor/PIN scrolled the grid under the top bar and clipped the footnote | Responsive card width (237 dp at 2.0) keeps full metadata; editor/PIN open as the page's only content with no clipped background or footnote sliver (`qa/runs/g7-font2-profiles-fixed.png`, `qa/runs/g7-font2-profile-editor-fixed.png`, `qa/runs/g7-font2-pinpad-fixed.png`) | One task per screen while an overlay is open; text containers resize with text |
| Rail version line clipped at the bottom edge at 2.0 | Tighter footer padding at >1.25; V0.2.2-TVPASS ends at y=1074 | Footer text must stay inside 1080 px at 200% |

## 2. Layout shift

- Shifts checked on load and after input/focus moves: rail focus/active rule, button focus
  indicators, pill focus fill, detail action row, OSD auto-hide, search field border.
- Before/after evidence: `qa/runs/g7-fx-home.xml` vs baseline bounds; `qa/runs/g7-fx-detail.xml`
  (PLAY [332,706]-[769,802]); `qa/runs/g7-fx-player-osd.xml` (Quality pill [56,844]-[525,940],
  footer status [84,944]-[1436,986]); fixed 36 dp rail indicator (gk94) removed the filled HOME row
  expanding to the full rail height.
- CLS or measured shift values: native Compose, no browser CLS. Measured layout values: rail row
  height 72 px at 2.0 (36 dp), Detail header 952 px bottom of hint below top bar at 2.0 (fits 1080),
  OSD footer status width 1353 px (no ellipsis) vs previously clipped at 1103 px, quality menu rows
  71-72 px each (all single-line).

| Before | After | Why |
|---|---|---|
| Rail indicator `fillMaxHeight()` inside `heightIn(min=36.dp)` made focused HOME cover y 166-1022 (gk94) | Indicator fixed 36 dp; rows uniform 72 px at 2.0 | A fillMaxHeight child in a heightIn row reports unbounded remaining height |
| OSD pill focus moved between pages without any focus ring on the surface; OK press could activate surface on key-up (gk96) | Surface consumes key-up of OK/Enter as well; pill focus clear; no double activation | One physical OK press must equal one action |
| Profiles editor focused avatar while grid remained above, scrolling the grid 180 px under the top bar and clipping footnote to y=1080 | Editor/PIN replaces grid; content starts at y=160 under the top bar; footnote hidden only while overlay is open | Focus target scrolled a page whose top context was no longer relevant |

## 3. Mobile native

- Inputs do not zoom the page: n/a (Android TV remote; no touch, no soft-web zoom). Text scaling is
  the system `font_scale` setting, and every tested scale fits the 1920x1080 layout.
- Safe areas / home indicator / notch respected: n/a; TV uses full 1080 px with consistent 18-28 dp
  edge padding; verified rail version ends at y=1074 and bottom controls end above y=1036 at 2.0.
- Hover styles gated: n/a; focus is D-pad focus, drawn as 1-2 dp signal border/fill.
- Touch targets, scroll locking, keyboard avoidance, sticky hovers: D-pad targets stay >= 30 dp
  (pills/buttons) and >= 36 dp (rail rows); the OSD auto-hide is disabled while a menu is open, and
  under TalkBack pill navigation calls `bump()` so the OSD stays alive while the remote walks pills.
- Real-device caveat: emulator software decode only; TV AFTMM hardware decode / Fire OS WebView were
  not part of this UI change and remain to be signed off on the TV.
- Fixes:

| Before | After | Why |
|---|---|---|
| Search field BasicTextField produced an editable node with no label on the focused node | Field carries contentDescription "Search field. Type a title." on its semantics wrapper (child View under the EditText in uiautomator) | TalkBack should name the field, not just "edit box" (exact spoken wording remains a noted gap) |
| Result rows and episode rows were custom-focusable with only preview-key Enter handling, no accessibility role/label | Merged/cleared accessible rows with role Button, rich content-desc and click action; visible text kept where QA reads geometry | D-pad OK and TalkBack activate the same action |
| Player surface was a plain focusable Box; pills/menu rows had no roles/labels; surface/live region were hidden behind PlayerView | Surface Button content-desc includes title/episode, state, quality/backend/buffer and OK hint; one polite live region; pills are Buttons; menu rows checkable/selected; all placed above the AndroidView | TalkBack focus stops must be meaningful and announce state changes |

## 4. Motion review

- Easing: no new motion; existing spinner uses LinearEasing rotation (deterministic, 1 s); no new
  animation added by the accessibility work.
- Duration: unchanged; OSD auto-hide 4 s is not animated; focus ring changes are instant colour/border.
- Origin: n/a; no popovers/transforms introduced.
- Interruptibility: live-region description updates follow state changes; `rememberInfiniteTransition`
  spinner stops when Detail settles; no new coroutine timers beyond the existing `LaunchedEffect`s.
- Reduced motion: no new movement; live-region text does not animate; existing spinner is the only
  animation and was present before G7.
- Keyboard-initiated actions: not animated.
- Fixes:

| Before | After | Why |
|---|---|---|
| Player OSD state changes were silent for TalkBack (no live region) | One polite live region (1 dp Box) above PlayerView carries the player state/skip/credits sentence; footer keeps its own readable text | TalkBack announces loading/playing/paused/switching without stealing focus or spamming every buffer tick |
| Menu navigation under TalkBack relied on controlIndex visuals only; focus stayed on the surface | Pills/menu rows take real Compose focus under TalkBack; menu focus follows menuIndex scroll | Motion of the focus ring must match the focus stop that TalkBack announces |

## 5. Design engineering details

- Press / active states: rail active row = Role.Tab + selected; pills/menu rows keep signal fill for
  the highlighted item; menu rows expose selected state plus content-desc; profile card exposes
  active state; Kids toggle exposes Role.Switch + stateDescription; PIN keys are Buttons.
- Tooltip delays and instant subsequent hovers: n/a (TV).
- Alignment, spacing, optical corrections: uppercase label voice applied at the display layer only
  (rail labels, transport pills, menu rows, OSD footer tokens, Up Next hints) while log-only labels
  stay parse-compatible; strings centralised in `Strings.kt` (`Str`) with spoken builders; `A11y.kt`
  centralises spokenLabel/sgA11y/sgClearA11y/sgLive/sgLiveRegion/sgDecorative; decorative glyphs and
  legends are hidden from TalkBack (`sgDecorative`); navigation hint remains visible but is a
  non-focusable label.
- Other invisible details: font_scale is logged once per Activity (`ui fontScale=... density=...`);
  Detail large-text threshold is 1.25; Profile card and editor name field use the same responsive
  curve; `Music`/none. TalkBack OSD pill movement was separated from the normal `controlIndex` key
  handler (outer Box lets arrows pass to the focused pill when TalkBack is on, normal mode keeps the
  surface-key model). NativePlayer was split (PlayerTransportRow + VideoMenuPanel) to stay below the
  ART method-verifier register limit on API 28. QA harness updated: `wait_for_play` accepts
  content-desc PLAY..., `smoke_check._rows` is case-insensitive, `_geom` counts only card boxes.

| Before | After | Why |
|---|---|---|
| Visible labels mixed case ("Back 10s", "Current", "Playing . 1080p") and strings scattered across MainActivity/ProfileScreens/UpdateUi | One `Str` catalogue; displayed tokens uppercase (rail, pills, menu, OSD footer, Up Next hints), log labels unchanged | Consistent label voice and a single place for future localisation; QA log regexes keep working |
| TalkBack read glyphs as "\u2302", "\u25b6", "\u2315" and whole cards as a pile of title/year/rating/badge fragments | Cards/rail/buttons expose one clear sentence; glyphs/legend/QR badge decorative | Screen-reader users should hear purpose and state, not symbols |
| TalkBack player OSD arrows moved only visual controlIndex; pills unreachable (gk103 diagnostics "tb pill right" never fired) | Under TalkBack: outer Box lets arrows reach focused pills/menu rows; PlayerTransportRow walks pills 0..5 via FocusRequester; logs show `tb pill focus index=0..2`, `tb pill right from=0 to=1 ok=true`, uiautomator focused node "Forward 10 seconds" on gk107 | Focus must be operable, not just labelled |

## Evidence

- User path driven: emulator-5554, real app flow Search -> typed "game of thrones" -> BACK -> DOWN
  -> OK Detail tmdb 1399 -> OK PLAY (premint hit top=2160p, vidfast-direct 1080p, firstFrame
  ttffMs=2250 on gk107 normal run) -> DOWN OSD -> pause/quality menu pick 480p (`apply done
  want=480 rend=480 dt=1092ms`) -> reopened quality menu and picked Auto (index=0); Profiles ->
  NEW PROFILE editor -> PIN pad; repeated at font_scale 1.3 and 2.0; TalkBack walkthrough on
  gk101/gk105/gk107 with focus dumps on Home, Search, Detail, player surface, pills and subtitle
  menu rows; final build gk107 TalkBack pill walk captured in `qa/runs/g7-tb-final-pills.png` and
  `qa/runs/g7-tb-final-pills.xml`.
- Persisted state seeded: fresh app data (`pm clear com.ivriir.tv`) on main profile; font_scale
  1.0 (deleted), 1.3 and 2.0 set/reset via `settings put system font_scale`/`delete`; TalkBack
  service enabled/disabled via secure settings; quality pref returned to Auto and app data cleared
  again after the runs.
- Screenshots inspected and presented: all screenshots listed in Related evidence and the visual
  proof were opened and inspected; the final reply presents the key 2.0 before/after set, the 1.3
  set, the normal-scale final OSD and the final TalkBack pill screenshot inline. Baseline before
  shots (`qa/runs/g7-before-font2-search.png`, `qa/runs/g7-before-font2-detail.png`) were compared
  against fixed shots.
- Runtime evidence: logcat `IvriirDiag`: `ui fontScale=2.0 density=2.0`, `nav detail tmdb=1399`,
  `premint hit tmdb=1399 top=2160p`, `firstFrame ttffMs=2250`, `qualitymenu present=[480,720,1080,2160]`,
  `quality pick index=4 ...`, `apply ui target=480 from=1080`, `apply done want=480 rend=480
  dt=1092ms`, `subsmenu n=1 on=true`, `subs off`, `tb pill focus index=0..2`,
  `tb pill right from=0 to=1 ok=true`; uiautomator XML dumps listed in Related evidence; QA harness
  `python qa/test_nav.py` Ran 5 tests OK and `py_compile` exit 0 for app_flow/smoke_check/harness.
- Axe / accessibility: n/a for axe (native TV); TalkBack on emulator with Google TTS bound; focused
  node content-desc verified for rail items, hero/card buttons, Search results, Detail PLAY/TRAILER/
  MY LIST, player surface, six transport pills, subtitle menu rows; TalkBack speech audio not
  captured (see visual proof Remaining gaps).
- Unit / integration / build: Gradle `assembleRelease --no-daemon` exit 0 (gk107); installed on
  emulator-5554; normal-mode flow verified on gk107; TalkBack pill walk verified on gk107; gk100
  VerifyError caught and fixed by extracting PlayerTransportRow/VideoMenuPanel (gk101+ clean);
  `python qa/test_nav.py` OK; `qa/app_flow.py`, `qa/smoke_check.py`, `qa/harness.py` py_compile OK.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` (G7
  closing checkpoint) and `memory/Ivriir/current-state.md` (G7 bullet) link this report and
  `design/visual-proof-2026-12-15-accessibility-localisation.md`.

## Research

Live sources inspected 2026-12-15 (webfetch):

| Source | What I saw | Adopt / reject |
|---|---|---|
| Android Developers - Accessibility on Android TV, https://developer.android.com/training/tv/accessibility | TV-specific text scaling section: respect user FONT_SCALE, use wrap_content, layouts must rearrange and still fit on screen at larger text scales; shows `settings put system font_scale`. Also covers TalkBack importance for content discovery and audio description preference. | Adopted: test at 1.3/2.0, log fontScale, FlowRow/heightIn/responsive widths, TV-sized touch-free controls. Rejected: Android 13-only audio-description API for this minSdk 25 app. |
| Android Developers - Semantics in Compose, https://developer.android.com/develop/ui/compose/accessibility/semantics | Role, stateDescription, liveRegion (Polite for most alerts, Assertive sparingly, never on frequent timers), custom actions, merged vs unmerged semantics tree. | Adopted: Role.Button/Role.Tab/Role.Switch, selected/stateDescription/disabled, one polite live region for player state, single clean content-desc per control. Rejected: assertive live regions (buffer tick spam would overwhelm) and custom action menus (not needed for six pills). |
| Android Developers - Merging and clearing semantics, https://developer.android.com/develop/ui/compose/accessibility/merging-clearing | `clearAndSetSemantics` clears descendants and ordering matters; clickable merges descendants; hide/clear decorative elements; services use the unmerged tree and apply their own merging. | Adopted: `sgClearA11y` on leaf buttons/cards/rail with explicit role/selected/click; `sgA11y` (no clear) on custom-focusable result/episode/menu rows to keep visible Text for QA geometry; `sgDecorative` on glyphs/legend. Rejected: clearing interactive parents with child controls (empirically created nested empty nodes in gk92/gk93). |
| W3C WAI - Understanding WCAG 2.2 SC 1.4.4 Resize Text, https://www.w3.org/WAI/WCAG22/Understanding/resize-text.html (outside product category: web accessibility standards) | Text must be resizable up to 200% without loss of content or functionality; failure F69 is clipped/truncated/obscured text or controls; incremental steps between 100% and 200% must also hold. | Adopted: 2.0 as the target with 1.3 as the incremental check; no clipped headline/rail/action/pill and no overlapping footer/menu. Rejected: relying on ellipsis truncation for primary controls; the only accepted shortening is the secondary synopsis cap on Detail at 2.0 (recorded as a deliberate trade-off/gap). |

Anti-reuse call: G7 changes no visual world - it keeps the locked Signal Guide (C) tokens/type
from `ivriir-player` and the 2026-12-14 G5/G6 page decisions; it reintroduces no other app's palette,
type pairing or card recipe from `utility/design-chooser/apps/*`, and adds no new component skin.
No motion components were introduced (Motion search: n/a - no motion change; existing spinner
unchanged).
