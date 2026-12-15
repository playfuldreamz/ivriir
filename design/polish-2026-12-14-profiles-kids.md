# Polish report — Ivriir Profiles + Kids mode (G4)

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — Profiles screen (rail entry), rail profile footer, kids-filtered
  Home/Search/Detail, PIN pad, per-profile Continue Watching / My List / saved quality
- Viewport(s): 1920×1080 (Fire TV layout; emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator (`emulator-5554`)
- Persisted state or fixture: `pm clear com.ivriir.tv`; KIDS profile created in-app; PIN 1111 set
  in-app; Continue Watching created by playing Bluey S1E1 past 30 s in KIDS; force-stop/relaunch
  checks while KIDS active and while YOU (main) active
- Workflow: Polish Your Product — five passes, in order (break-ui → fix-layout-shift →
  mobile-native → review-animations → emil-design-eng)
- Related evidence: `qa/runs/g4-home-main.png`, `qa/runs/g4-profiles-screen.png`,
  `qa/runs/g4-profile-editor.png`, `qa/runs/g4-profile-editor-kids-on.png`,
  `qa/runs/g4-profile-editor-save-focus.png`, `qa/runs/g4-profiles-2-cards.png`,
  `qa/runs/g4-home-kids.png`, `qa/runs/g4-kids-search-blocked.png`,
  `qa/runs/g4-kids-search-bluey.png`, `qa/runs/g4-kids-detail-allowed.png`,
  `qa/runs/g4-kids-detail-blocked.png`, `qa/runs/g4-kids-continue.png`,
  `qa/runs/g4-profiles-kids-active.png`, `qa/runs/g4-profiles-actions-focus.png`,
  `qa/runs/g4-pin-set-pad.png`, `qa/runs/g4-pin-set-done.png`, `qa/runs/g4-pin-switch-pad.png`,
  `qa/runs/g4-pin-wrong.png`, `qa/runs/g4-home-main-after-pin.png`,
  `qa/runs/g4-profiles-main-active.png`, `qa/runs/g4-pin-switch-kids-pad.png`,
  `qa/runs/g4-kids-continue-after-restart.png`;
  `design/visual-proof-2026-12-14-profiles-kids.md`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad surface); **motion** — nothing new
  animates (instant focus/selection borders, static cards).

## 1. Break UI — worst-case data

- Worst case is many profiles: cards sit in a non-scrolling `Row` with 158 dp width; with 2
  profiles exercised (YOU + KIDS) and a 20-char profile-name cap in `Profiles.add`; long names
  ellipsize via `maxLines = 1`. A long kids label (`KIDS · PG / TV-PG`) fits the card width.
- Editor long content: NAME is capped at 20 chars, KIDS label `ON · MOVIES ≤ PG · SERIES ≤ TV-PG`
  is single-line inside a 340 dp column.
- Detail with a blocked title: amber notice wraps the reason (`TV-MA IS ABOVE THE KIDS PROFILE
  LIMIT (PG / TV-PG)`), the pill reads `BLOCKED`, and PLAY/TRAILER/episodes/More like this are not
  rendered; long certifications still fit one line.
- Cases exercised: fresh install one profile, create kids profile, toggle on/off, save, switch,
  set PIN, wrong PIN, correct PIN, switch back, restart in both profiles, restricted and allowed
  search queries, allowed Detail and blocked Detail, kids Continue Watching + Because you watched.

| Before | After | Why |
|---|---|---|
| One implicit local user; no way to separate a child's viewing or restrict mature titles | Rail `Profiles` entry → `WHO'S WATCHING` screen with profile cards (avatar glyph, name, `ADULT · NO CAP` / amber `KIDS · PG / TV-PG`, `● ACTIVE` / `OK = SWITCH`), `+ NEW PROFILE` editor (avatar cycle, name, KIDS toggle), rail footer shows the active profile on every page | top apps all make "who is watching" explicit; a child can be handed a kids profile without leaving the living-room app |
| Home/Search/Detail/recs served the same uncapped catalogue to everyone | Kids profile passes `cap=pg` to `/v1/rows`, `/v1/search`, `/v1/detail` (More like this) and `/v1/for-you`; engine builds kids rows from exact-certification TMDB discover, verifies every row item's US certification fail-closed, filters search/recs; Detail fails closed with an amber `BLOCKED IN KIDS PROFILE` box and never resolves/queues/mints | restricted titles do not appear in rows or search and cannot be opened; unknown ratings are blocked rather than shown |
| Continue Watching, My List and saved quality were global | Storage keys are scoped per profile (`entries` for main, `entries__<id>` for others; PlayerPrefs quality likewise); switching profiles clears the Search cache and reloads Home; KIDS keeps Bluey's Continue Watching, main never sees it | each profile keeps its own state across restarts |
| Any profile could be switched into freely | Optional 4-digit PIN (`PIN · OFF` → pad → `PIN · ON`, SHA-256 hash stored locally); switching prompts `ENTER PIN TO SWITCH TO <NAME>`, wrong PIN shows amber `WRONG PIN` and resets, turning the PIN off asks for the current PIN | a PIN is what stops a child leaving the kids profile; optional so single-user setups stay one press |

## 2. Layout shift

- Profile cards use a constant 2 dp border (signal when focused, transparent otherwise) with 2 dp
  padding, so focus does not change card size; editor fields and PIN keys are fixed-height
  (`ST.control`, 64 dp avatar box, 40 dp PIN slots), so toggling kids / entering digits does not
  reflow the panel.
- The rail footer reserves the `PROFILE` block only when the rail is expanded (same place above
  the version label); collapsed rail is unchanged.
- Detail blocked state replaces the action row with the amber notice; the page opens at scroll 0
  via the existing initial-focus reset; no spinner runs while blocked.

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface. Focus paths verified:
  - Profiles: active card focused on entry; DOWN from card reaches the action row; LEFT/RIGHT moves
    between cards.
  - Editor: avatar focused on open; DOWN → KIDS toggle; RIGHT → name field then KIDS; KIDS RIGHT →
    SAVE; SAVE/CANCEL column; BACK closes the editor before leaving the screen.
  - PIN pad: digit 1 focused on open; D-pad grid navigation; OK enters digits; DEL/CANCEL keys.
  - Search/Settings keyboards: the name field opens the IME like Search; BACK hides it.

## 4. Motion review

- No new animation: focus/selection changes are immediate border/fill changes; no spinner added.
  Motion search: n/a — no motion added.

## 5. Design engineering details

- Engine (`440d8a49-bd46-443d-b8ad-b92b2e82ba66`): `CAPS` rules for `pg` / `pg13`; `fetchCert`
  (cached 6 h; standalone `/release_dates` & `/content_ratings` responses wrapped for the shared
  parsers); `filterByCap` (batches of up to 16, fail closed); `/v1/rows?cap=` builds exact-cert
  discover lists (`Top 10 for kids`, `Kids movies`, `Kids series`, `Family top rated`) and
  verifies each candidate's certification before returning; `/v1/search?cap=` filters up to 28
  candidates to 20 allowed; `/v1/detail?cap=` and `/v1/for-you?cap=` filter their lists.
- Client: `Profiles.kt` (profiles JSON, active cache, pinned ids, SHA-256 PIN, `scopedKey`,
  `certAllowed`, `capLabel`, 6 avatar glyphs); `ProfileScreens.kt` (Profiles screen, editor, PIN
  pad, `profile:<id>` test tags); `MainActivity.kt` (`Screen.Profiles`, rail item/footer,
  `onProfileSwitched`, `railTargetTitle` for kids rows, Detail cap gating + blocked UI);
  `EngineApi.kt` `cap` parameters; `ContinueWatching`/`MyList`/`PlayerPrefs` scoped keys.
- `SgButton` gained an optional `focusRequester` (used for the editor's Cancel button); no visual
  change to existing call sites.
- No new dependencies; `assembleRelease` green; engine typecheck clean.

## Evidence

- User path driven: Home (rail) → Profiles → NEW PROFILE → DOWN to KIDS toggle → OK (ON, name
  KIDS) → RIGHT → SAVE → ENTER on KIDS card → kids Home → Search "game of thrones" (none) →
  Search "bluey" → Detail → PLAY (Bluey played to 34 s) → force-stop/relaunch (KIDS Continue +
  Because you watched Bluey) → rail Profiles → DOWN → PIN · OFF → 1111 (PIN · ON) → LEFT on YOU →
  ENTER → PIN pad → 2222 (WRONG PIN) → 1111 → main Home (no Continue row) → force-stop/relaunch
  (main still has no Continue) → rail Profiles → KIDS card → PIN pad → 1111 → kids Home (Bluey
  Continue still there). Blocked Detail checked via QA deep link for tmdb 1399.
- Persisted state seeded: `pm clear` then all state created through the UI; restarts exercised in
  both profiles.
- Screenshots inspected and presented: `qa/runs/g4-home-main.png`,
  `qa/runs/g4-profiles-screen.png`, `qa/runs/g4-profile-editor.png`,
  `qa/runs/g4-profile-editor-kids-on.png`, `qa/runs/g4-profile-editor-save-focus.png`,
  `qa/runs/g4-profiles-2-cards.png`, `qa/runs/g4-home-kids.png`,
  `qa/runs/g4-kids-search-blocked.png`, `qa/runs/g4-kids-search-bluey.png`,
  `qa/runs/g4-kids-detail-allowed.png`, `qa/runs/g4-kids-detail-blocked.png`,
  `qa/runs/g4-kids-continue.png`, `qa/runs/g4-profiles-kids-active.png`,
  `qa/runs/g4-profiles-actions-focus.png`, `qa/runs/g4-pin-set-pad.png`,
  `qa/runs/g4-pin-set-done.png`, `qa/runs/g4-pin-switch-pad.png`, `qa/runs/g4-pin-wrong.png`,
  `qa/runs/g4-home-main-after-pin.png`, `qa/runs/g4-profiles-main-active.png`,
  `qa/runs/g4-pin-switch-kids-pad.png`, `qa/runs/g4-kids-continue-after-restart.png`.
- Runtime evidence: logcat `profile add id=pmxo38tkw name=KIDS kids=true avatar=1`,
  `profile switch … kids=true cap=pg`, `home profile=… cap=pg rows=Top 10 for kids:10, Kids
  movies:12, Kids series:12, Family top rated:11`, `detail blocked tmdb=1399 profile=… cert=TV-MA`
  with no resolve/mint lines, `profile pin set`, `WRONG PIN` → no switch, `profile switch id=main
  name=YOU kids=false cap=none`, `home forYou seed=null:null row=none` in main after restart,
  `home forYou seed=tv:82728 row=Because you watched Bluey items=12` in KIDS after restart; 0 FATAL
  EXCEPTION. Engine live probes in `design/visual-proof-2026-12-14-profiles-kids.md`.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` and
  `memory/Ivriir/current-state.md`.
- Build: `assembleRelease` green; installed on emulator-5554; reports validated clean.
- No new visual direction: Profiles/editor/PIN reuse the locked C — Signal Guide language
  (bordered cards, mono labels, signal green, amber for the kids cap and warnings, existing
  SgButton/SgPrimaryButton); research recorded below and in session memory.

## Research

Live references inspected 2026-12-14 (also recorded in the session memory `## Research` table):

| # | Source | URL | Saw | Adopt / reject |
|---|---|---|---|---|
| 1 | Netflix Help Center — Parental controls on Netflix | https://help.netflix.com/en/node/264 | Create a profile for kids; set profile maturity ratings or block titles; lock profiles with a PIN; require a PIN for adding profiles | Adopt: kids profile with a maturity cap and a PIN gating profile changes. Reject: per-title block lists and account-level PIN/web-only controls (out of scope for a local TV app) |
| 2 | Apple Support — Switch profiles in Control Center on Apple TV 4K | https://support.apple.com/guide/tv/switch-profiles-atvb5f549664/tvos | Switching to another profile refreshes the TV/Music apps with the new profile's unique watchlist, video collections and recommendations; a profiles tab lists profiles and Add Profile | Adopt: a dedicated Profiles surface reachable from the rail, per-profile watchlist/Continue/quality refreshed on switch. Reject: Apple Account family suggestions/sign-in |
| 3 | MakeUseOf — How to Use Samsung Galaxy's Kids Mode (outside product category: mobile OS feature) | https://www.makeuseof.com/how-to-use-samsung-galaxy-kids-mode | Samsung Kids gives the child a constrained environment and requires a 4-digit PIN to exit / open parental settings | Adopt: 4-digit PIN gate to leave kids mode (switch profile) and to turn the PIN off. Reject: device-level app locking, screen-time limits and launcher replacement |
| 4 | Technobezz — Disney Plus Parental Controls for Every Profile | https://www.technobezz.com/how-to-set-up-parental-controls-on-disney-plus | A Profile PIN stops a child opening an adult profile; controls set per profile; Junior Mode picks the catalog | Adopt: PIN on switching to an adult profile; approval of one simple kids cap (`PG / TV-PG`) shown in the editor (similar to a curated kids catalog). Reject: account password prompts and multiple modes |

Anti-reuse call: the Profiles screen, editor and PIN pad reuse Ivriir's own Signal Guide cards,
borders, mono labels and buttons; no other design-chooser app's world, palette, type pairing or
card recipe was reused.
