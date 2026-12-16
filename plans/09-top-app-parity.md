# Plan 09 — Top-app parity goals (Netflix / Apple TV / HBO Max)

Created 2026-12-14. Seven goals, in priority order. Each has an acceptance test so "done" is
measurable on the emulator and the Fire TV.

## G1 — Search relevance (P0, S)
Rank results so the canonical title is first: exact normalized title match > prefix > contains,
weighted by popularity/vote count; movie/series matches over documentaries/specials of the same
name when the query is the bare title. Add recent searches to the Search screen.
**Acceptance:** searching "game of thrones" puts the 2011 series first; "only murders in the
building" puts the series first; a movie query (e.g. "the dark knight") puts the film first.
Recent searches persist across launches and can be cleared.

## G2 — Discovery + Detail enrichment (P0, M)
Detail: "More like this" (TMDB recommendations/similar), cast, genres, maturity rating, episode
stills/descriptions, trailer entry. Home: "Because you watched…" from Continue Watching genres,
a Top 10 row with rank badges, New badges on recently added/updated rows.
**Acceptance:** Detail shows cast/genres/certification/similar titles; Home shows the new rows;
artwork and text are real (no placeholder rows); navigation into each new row works with D-pad.

## G3 — My List (P1, S)
Local watchlist: add/remove from Detail (button + focus path), persisted; "My List" row on Home;
survives app restart; remove when empty. No account needed.
**Acceptance:** add two titles, see them in My List on Home, restart the app, still there;
remove works; empty list hides the row.

## G4 — Profiles + Kids mode (P1, M)
Local profiles (name + avatar choice), switch from the rail; kids profile with a maturity cap
(TMDB certification) filtering Home rows, Search results and Detail (blocked titles explain why);
optional PIN for profile changes. Per-profile Continue Watching and saved quality.
**Acceptance:** create a kids profile; restricted titles do not appear in rows/search and cannot
be opened; Continue Watching is separate per profile across app restarts.

## G5 — Playback polish: Skip Recap + subtitle/audio depth (P2, S–M)
Skip Recap via IntroDB recap segments (reuse the Skip Intro screen popup); subtitle language list
from the source plus on/off; audio description where available; check whether source tracks offer
SDH; document gaps that are source-bound.
**Acceptance:** a title with a recap segment shows SKIP RECAP and OK jumps past it; subtitle
languages list matches the source; no regression to Skip Intro or the Next Episode card.

## G6 — Instant start: vidfast mint latency (P2, M)
Cut first-play 1080/4K latency from 10–27 s. Levers from the 2026-12-14 speed analysis:
self-hosted GitHub runner for the queue (minutes → seconds), warm-on-search (queue the top
uncached search results), persistent browser. Also revisit the session mint cache coverage.
**Acceptance:** an uncached title that needs vidfast reaches 1080/4K in <5 s on the TV with no
regression to the 0.2–1 s cached/vixsrc paths; zero soak incidents.

## G7 — Accessibility + localisation polish (P2, S)
TalkBack content descriptions and focus labels on rail, cards, transport pills and OSD state;
larger-text check; consistent uppercase labels; UI strings centralised so localisation is
possible later.
**Acceptance:** TalkBack reads meaningful labels on every focus stop of Search → Detail → Player;
no unlabeled icon-only controls; visual pass shows no clipping at the largest text setting.

## Status
- G1: **done** (2026-12-15).
  - Ranking: engine `/v1/search` merges TMDB multi-search with the upstream, dedupes on
    tmdbId+type, and ranks exact title > prefix > contains with popularity and rating tie-breaks.
    Deployed `50a92380-e5b7-407f-a347-ebe36a9a9405`. Live: "game of thrones" → Game of Thrones
    (tmdb 1399, tv 2011) first; "only murders in the building" → 107113 first; "the dark knight" →
    155 first; "breaking bad" → 1396 first.
  - Recent searches: `SearchRecents` (local SharedPreferences, max 6, newest first, case-insensitive
    dedupe, recorded on result open and IME search — never on debounced keystrokes). RECENT block
    under the Search field with focusable query rows and an amber CLEAR RECENT SEARCHES row;
    backspacing to empty returns to RECENT and drops stale results; focus-aware footer
    (`OK = SEARCH AGAIN`, `OK = CLEAR`, `OK = TYPE · DOWN = RECENT`). Evidence: emulator
    `qa/runs/recents-1-empty.png` … `recents-10-clear-persisted.png`; reports
    `design/polish-2026-12-14-search-recents.md`,
    `design/visual-proof-2026-12-14-search-recents.md` (validated). Commit in Ivriir with
    `Design-Study: ivriir-search`.
- G2: **done** (2026-12-15). Engine `9a24599f-c52b-4693-ad66-023fea6114db`: `/v1/rows` adds
  `Top 10 this week` (rank 1..10) and `New releases`, plus `isNew` from release/first-air dates
  (60-day window); new `/v1/detail` (TMDB `append_to_response`: credits, videos, recommendations,
  similar, release_dates/content_ratings) and `/v1/for-you` (recommendations for the device's most
  recent Continue Watching title; `{row:null}` when none). Live: detail TV 1399 430 ms (3 genres,
  TV-MA, 8 cast, trailer KPLWWIOCOOQ, 12 similar); detail movie 155 72 ms (PG-13, 152 min, 8 cast,
  12 similar); for-you 1399 103 ms (16 items); rows: top10 10 ranked (7 new), new-releases 20
  (all new), popular-movies 20 (13 new). Client: Home shows the ranked Top 10 with signal `#1..#10`
  tags + amber `NEW` tags, `New releases`, and `Because you watched <seed>` under Continue (hidden
  when no history / no recommendations — no placeholders); Detail adds certification box, genres,
  runtime, `▶ TRAILER` (external Intent; amber note when no handler), `CAST` strip (8 real TMDB
  headshots), episode 16:9 stills + one-line overviews, and `MORE LIKE THIS` poster row opening
  that title's Detail; rail item renamed Top 10; Detail opens at scroll 0 with pills visible (focus
  bring-into-view auto-scroll fixed). Evidence: emulator `qa/runs/g2-*.png`; reports
  `design/polish-2026-12-14-discovery-detail.md`,
  `design/visual-proof-2026-12-14-discovery-detail.md` (validated). Emulator-only; TV not run.
- G3: **done** (2026-12-15). Local watchlist in `MyList.kt` (SharedPreferences
  `ivriir_mylist/entries`, full catalogue cards, newest first, one per type:tmdbId, max 100, local
  only). Detail action row gains `+ MY LIST` ↔ `✓ MY LIST` (SgButton; signal outline when saved)
  initialised from disk and toggled with immediate feedback (logcat `mylist toggle tmdb=… in=…`).
  Home renders `MY LIST [n]` (PosterCard shelf, `MENU = REMOVE` hint) directly under the hero/Continue
  and before Because you watched, only when non-empty; remote MENU on a focused card removes it in
  place; rail jumps / shelf auto-scroll indices account for the shelf. Acceptance verified on
  emulator-5554: clean install Home has no MY LIST row (`home myList size=0`); added Game of
  Thrones (tv:1399) and The Dark Knight (movie:155) via Detail → Home `MY LIST [2]` newest first
  (`home myList size=2 ids=movie:155,tv:1399`); force-stop + relaunch still size=2; D-pad focus +
  MENU removed GoT (`mylist remove tmdb=1399 size=1`); reopened The Dark Knight showed `✓ MY LIST`
  and toggle-off removed it (`mylist toggle tmdb=155 in=false`); Home row hidden with size=0 and
  after relaunch. Evidence `qa/runs/mylist-*.png`; reports
  `design/polish-2026-12-14-mylist.md`, `design/visual-proof-2026-12-14-mylist.md` (validated).
  Emulator-only; TV not run.
- G4: **done** (2026-12-15). Engine `440d8a49-bd46-443d-b8ad-b92b2e82ba66`: `cap=pg|pg13` on
  `/v1/rows` (exact-certification TMDB discover rows `Top 10 for kids` / `Kids movies` /
  `Kids series` / `Family top rated`, every returned item verified fail-closed against US
  certification; measured 668 ms cold / 55–122 ms warm, all items G/PG or TV-Y/TV-Y7/TV-G/TV-PG),
  `/v1/search` (cert-filtered candidates; "game of thrones" → 0, "bluey" → 7, "the dark knight"
  pg → 0 / pg13 → 7), `/v1/detail` (similar filtered) and `/v1/for-you` (recs filtered). Client:
  `Profiles.kt` (local profiles, 6 avatar glyphs, optional SHA-256 PIN, `scopedKey`, `certAllowed`);
  `ProfileScreens.kt` (rail `Profiles` entry → `WHO'S WATCHING` cards, `+ NEW PROFILE` editor with
  name/avatar/KIDS toggle showing `MOVIES ≤ PG · SERIES ≤ TV-PG`, PIN pad for set/clear/switch);
  rail footer shows active profile; `Screen.Profiles`; switching clears Search cache + reloads Home;
  Home/Search pass cap; kids rows mapped for rail jumps; Detail fails closed with amber
  `BLOCKED IN KIDS PROFILE` box and never resolves/queues/mints; Continue Watching / My List /
  PlayerPrefs quality keys scoped per profile (main keeps legacy keys). Emulator-5554 verified:
  created KIDS profile (`profile add … kids=true`), kids Home rows, kids search restriction + allowed
  Bluey, blocked GoT Detail (`detail blocked … cert=TV-MA`, no resolve/mint), Bluey Continue
  Watching in KIDS across restart, PIN set/wrong/correct, main never sees Bluey's Continue
  Watching across restart, KIDS Continue intact after PIN switch + restart; 0 FATAL. Evidence
  `qa/runs/g4-*.png`; reports `design/polish-2026-12-14-profiles-kids.md`,
  `design/visual-proof-2026-12-14-profiles-kids.md` (validated). Emulator-only at G4; full TV
  hardware flow + profile edit/delete UI added 2026-12-15 (see G4 follow-up below).
- G5: **done** (2026-12-15). `MainActivity.kt` (PlayerScreen): loads the IntroDB **recap**
  segment already returned by `/v1/intro` (`recapSeg`, logged in the `intro tmdb=…` line), passes it
  to the native player, and shows the existing screen popup as **SKIP RECAP** while the playhead is
  inside `[recap.startMs, recap.endMs)`; OK on the video (OSD closed) skips to `endMs + 300` first
  (`skip-recap to=…`), then intro as before (`skip-intro`). Popup hides while a menu panel is open.
  Subtitle/audio menus rebuilt from live source tracks: language display names + source label +
  source-declared tags (`AD`, `SDH`, `CC`, `FORCED`, `COMMENTARY`, `DUB`, `DEFAULT`), opens on the
  active track (or Off), logs `subsmenu n=… menu=[…] tracks=[…]` / `audiomenu …`, `subs select/off`,
  `audio select`. Standby source switch (`mediaItemFor`) now keeps `request.subtitles` — before
  the fix an automatic vixsrc 720 → vidfast 1080 switch dropped all text tracks (`subsmenu n=0`);
  after the fix `subsmenu n=1 on=true menu=[ENGLISH]` on vidfast-direct. Verified emulator-5554 on
  Only Murders S3E1 (tmdb 107113): IntroDB `intro=369707-415124 recap=0-55000
  outro=2185030-2244260`; real-flow PLAY showed "Previously On…" + SKIP RECAP/OK, OK →
  `skip-recap to=55300ms` pos 55317; intro window → SKIP INTRO, OK → `skip-intro to=415424ms`;
  outro → `credits start pos=2185486ms` + `UP NEXT - S3 E2` card; vixsrc-direct subtitle menu =
  5 tracks `[ITALIAN [FORCED], ITALIAN, ENGLISH, ENGLISH [CC], ENGLISH · DEFAULT]` + Off (matches
  the logged source tracks), `subs off` / `subs select label=ENGLISH …`; audio on vidfast-direct =
  `TRACK 1` (manifest declares no language/label/role), vixsrc pill `AUDIO EN`; engine `/v1/play`
  returns 1 English VTT only; no measured source declares AD/SDH role flags (source-bound gap
  documented). Evidence `qa/runs/g5-*.png`; reports
  `design/polish-2026-12-14-skip-recap-subtitles.md`,
  `design/visual-proof-2026-12-14-skip-recap-subtitles.md` (validated). Emulator-only; TV not run.
- G6: **done** (2026-12-15). No engine change. Client (`VidfastDirect.kt`, `WebViewPrewarm.kt`,
  `LadderPrefetch.kt`, `MainActivity.kt`):
  - **Persistent parked WebView**: one 1x1 INVISIBLE WebView reused across mints (`VidfastDirect.warm`/
    `ensureView`; `WebViewPrewarm` delegates to it instead of building a separate empty WebView).
    After capture/timeout it unloads to `about:blank` (caught it streaming the old video in the
    background: `vidfast-req …seg-79…` every 6 s). `resolveAttempt` gained cooperative `cancel`
    (polled 250 ms).
  - **Warm-on-search**: after results settle (450 ms) the top result's `/v1/play` is checked and a
    vidfast mint is warmed when the source cannot deliver 1080/4K (uncached counts as below 1080);
    skipped on pref 720. Detail promotes a same-key warm, supersedes another title's warm; a warm
    never supersedes a priority mint; single-flight `VidfastMintCache` (generation cancel + lastJob
    join, 6-slot 20-min LRU, target-aware cache skip via `requested`, `isActive`/`anyActive`/
    `cancelWarm`, sources search/detail/player/next). Player mints route through the cache too
    (source=player), so the parked WebView has one owner. Detail adopts a pre-mint for autoStart
    (Next Episode/Continue Watching) via `prefNow != 720` since `mintTarget` is not computed yet.
  - **Instant-start prefetch**: when a mint finishes, `LadderPrefetch.prefetch(..., segments = 1)`
    writes the master, variant playlist, init and first segment into `SwapCache` with the captured
    headers; PlayerScreen's `SwapCache.clear()` skips a minted episode. Detail's `start()` resolves
    vixsrc in parallel with `/v1/play` when a pre-mint is ready.
  - **Mint cache coverage**: next episode is warmed at `creditsReached` (`warm-next`, source=next;
    waits for any active mint first) → Next Episode/auto-advance adopts the entry. `requested`
    target stops re-minting a proved 1080 top; 4K player start skips when any entry exists.
  - **Watchdog startup grace fix**: `sawPlayback` (position > 0) now gates the 3 s rule; first frame
    alone is not enough because a 4K player fills its 10 s startup cushion after the frame renders.
  - **Auto preference fix (found on the TV)**: `renditions`/`onStreamMax` now run for Auto too (the
    clamp stays gated on an explicit saved quality); before, Auto skipped `onStreamMax` so a
    Detail-planned vidfast switch never fired when the mint was not ready at PLAY.
  - **TV sign-off (AFTMM `192.168.1.195:5555`, gk89)**: GoT S1E1 (tmdb 1399, uncached in engine,
    vixsrc 720 only) via Search → Detail → PLAY. Warm path: `warm-search` 00:26:26.217 → `premint
    done top=2160p dt=12480ms` 38.706 → `prefetch rung=2160 variant=3840x2160 bytes=8565670
    ms=1052` → Detail 44.939 (`premint cache age=8500ms`) → `play tap` 48.986 → `premint hit`
    49.756 (0.77 s) → attached 50.188 → `firstFrame` 52.238 (`ttffMs=2049`) = **3.25 s after PLAY**,
    `rend=3840x2160` (4K), READY (state=3) 56.351 (7.4 s, 10 s startup cushion), 0 incidents
    (playback continued 4K at 70–125 Mbps). Screenshots `qa/runs/g6-tv5-2300ms.png` (LOADING ·
    2160p (4K) · vidfast-direct), `g6-tv5-4100ms.png` (4K picture on screen). Earlier warm run
    gk88: 3.28 s tap→firstFrame; gk86 (1-seg prefetch): 3.45 s. TV mint itself: 12–18 s (CPU-bound
    `_protection/v3`: page 4 s, protection 8.8 s; persistent WebView cut cold 19.5–20.7 s to
    12–14.6 s first mint). Hurried path (PLAY at 1.6 s into the mint, gk89 TV): `premint peek not
    ready -> open contract, swap when it lands` → vixsrc-direct plays (~6–7 s cold start on TV),
    mint done at 18.15 s → `premint consumed by swap` → vidfast 1080 committed 17.2 s after PLAY
    (`swap trigger=proactive … blackout_ms=1346`); honest gap: a user who rushes PLAY faster than
    the TV mint cannot have 4K in <5 s (TV protection JS is the floor) — fallback plays meanwhile.
  - Emulator (gk89): warm path GoT: `warm-search` 05:28:18.216 → mint dt=7667 ms → `prefetch
    rung=1080 bytes=3444393 ms=2127` → `play tap` 34.863 → `premint hit` 35.917 → `firstFrame`
    39.687 (4.82 s tap→first frame) → `state=3 rend=1920x1080` 40.354 (5.5 s); 70 s playback, 0
    incidents. Next Episode (Only Murders S3E1→S3E2, gk85 emulator): `warm-next ep=3/2` →
    `premint done top=1040p src=next` → after OK `premint hit top=1040p` → vidfast-direct attempt=0,
    firstFrame 3.5 s after tap (1920x1040). Cached path non-regression: Only Murders S1E1 (cinesrc
    1080 cached) search → no `warm-search`/`premint`/`vidfast warm` lines, Detail no mint, PLAY
    firstFrame 1525 ms TTFF (2–4 s tap→state=3, emulator variance), no WebView created. Pref 720
    (gk85): no warm/no mint, vixsrc-direct 1280x720 (firstFrame ttffMs=2803). Emulator 132 s soak
    on vidfast 1080p: 0 incident lines (rebufferStart/playerError/watchdog/swap/FATAL/ANR).
  - Gaps: TV mint stays 12–18 s (hardware-bound protection JS); hurried PLAY gets vixsrc 720 first
    and swaps when the mint lands (not <5 s); READY/state=3 on 4K TV comes ~7 s after PLAY because
    of the 10 s startup cushion (picture/firstFrame is at 3.25 s); emulator is software decode;
    self-hosted GitHub runner / engine `requestTitle` on search not implemented (runner infra is a
    separate deployment; search warm only warms the on-device vidfast mint; engine `requestTitle`
    resets attempts and fires Browser Rendering, so it was not added to warm-on-search). Parked
    WebView costs ~55 MB PSS (emulator: 54 MB search → 108 MB after a mint, 198 MB during vidfast
    playback; TV 4K playback 188 MB PSS) and stays for the session. No new UI/design surface →
    commit carries `Design-Exemption: non-visual`.
- G7: **done** (2026-12-15). New `Strings.kt` (`internal object Str`) centralises all UI copy
  (uppercase rail/pill/menu/footer tokens, prose strings, spoken-description builders) and keeps
  log-only quality labels parse-compatible; new `A11y.kt` (`spokenLabel`, `sgA11y`, `sgClearA11y`
  with role/selected/state/disabled/testTag/click, `sgLive`, `sgA11yText`, `sgLiveRegion`,
  `sgDecorative`). Semantics: rail items Role.Tab + selected/click; SgButton/SgPrimaryButton
  role+label; PosterCard rich label + testTag; Search field contentDescription, recent/clear rows,
  accessible result rows (visible Text retained for QA geometry); Detail pills/blocked live region/
  resume toggle/CAST/episode rows; Profile card/avatar/Kids switch/PIN keys; Player surface Button
  content-desc (title/episode, state, quality/backend/buffer, OK hint), one polite live region above
  the AndroidView, transport pills as Buttons, menu rows selected/checkable, footer keeps text +
  spoken sentence; TalkBack gets real Compose focus on pills/menu rows (row handler walks pills
  0..5, outer Box lets arrows pass, ENTER selects row; logs `tb pill focus index=...`,
  `tb pill right from=.. to=.. ok=true`); OSD confirms OK key-up consumed (no double activation).
  Larger text: tested font_scale 1.0/1.3/2.0 on emulator-5554 (API 28). Fixes: rail widens at
  >1.15 and footer pads tighten at 2.0; Home returns to scroll 0 after initial focus; Detail compact
  header at >1.25 (2-line synopsis cap, 8 dp padding) + always scrollTo(0) keeps title/pills/PLAY
  on screen; OSD transport + footer FlowRow; quality menu 460 dp/300 dp height at >1.25 so rows stay
  one line; Profiles card responsive width and editor/PIN replace the grid while open; font_scale
  logged (`ui fontScale=... density=...`). Evidence (emulator gk107 final): 2.0 screenshots
  `qa/runs/g7-font2-home-fixed.png`, `g7-font2-results.png`, `g7-font2-detail-fixed.png`,
  `g7-font2-player-osd-fixed.png`, `g7-font2-quality-menu-fixed.png`, `g7-font2-profiles-fixed.png`,
  `g7-font2-profile-editor-fixed.png`, `g7-font2-pinpad-fixed.png`; 1.3 `qa/runs/g7-font13-*.png`;
  1.0 `qa/runs/g7-font10-*.png`, `g7-final-player-osd.png`; TalkBack focus dumps
  `qa/runs/g7-tb-*.xml`, final pill focus `qa/runs/g7-tb-final-pills.png` + `.xml` (focused node
  "Forward 10 seconds", log pill focus 0->1->2); baseline before `g7-before-font2-search.png`,
  `g7-before-font2-detail.png`. Normal-mode gk107 re-check: Search "game of thrones" 20 results ->
  Detail 1399 -> PLAY premint hit top=2160p, firstFrame ttffMs=2250, OSD DOWN -> Quality menu pick
  480p (`quality pick index=4`, `apply done want=480 rend=480 dt=1092ms`) -> Auto pick index=0.
  QA harness: `qa/app_flow.py` `wait_for_play` accepts accessible `PLAY...` desc; `qa/smoke_check.py`
  quality rows case-insensitive + PLAY text/content-desc; `qa/harness.py` `_geom` filters to poster
  card boxes; `python qa/test_nav.py` Ran 5 OK; py_compile OK. Reports
  `design/polish-2026-12-15-accessibility-localisation.md`,
  `design/visual-proof-2026-12-15-accessibility-localisation.md` (strict validator PASS).
  Gaps at G7 commit: TalkBack speech audio not captured, Search field focused EditText node has
  empty content-desc while its child/wrapper View carries "Search field. Type a title." (exact
  spoken wording unverified); 2-line synopsis cap at 2.0 is a deliberate large-text trade-off;
  1920x1080 only. Commit carries `Design-Study: ivriir-player`.
- TV sign-off (AFTMM `192.168.1.195:5555`, Fire OS 7.1.2 / API 25, gk107 APK installed over gk89;
  2026-12-15): existing data kept (main profile YOU, quality pref Auto untouched). G1: Search
  "game of thrones" -> 20 RESULTS, Game of Thrones (series, 2011, 8.5) first + focused; Search
  "only murders in the building" (input typo "sbuilding") -> 12 RESULTS, Only Murders in the
  Building (2021) first; after relaunch Search empty showed RECENT rows (Game of Thrones, Only
  Murders..., Game of Thrones, Bad Day) + CLEAR RECENT SEARCHES. G2: Detail 1399 showed 720P/
  1080P/4K pills, RESUME 32:35, title, synopsis, TV-MA + 3 genres, PLAY S1 E1 / TRAILER / + MY
  LIST / hint, CAST 8; `detail info genres=3 cert=TV-MA cast=8 trailer=KPLWWIOCOOQ similar=12`.
  G3: Detail + MY LIST -> `mylist toggle tmdb=1399 in=true`; Home showed `MY LIST [1]`; after
  force-stop + relaunch `home myList size=1 ids=tv:1399` (persisted); toggled off ->
  `mylist toggle tmdb=1399 in=false`, Home `home myList size=0`. G4: Profiles screen, NEW
  PROFILE editor and PIN pad all render/focus correctly on TV (screenshots); kids creation/cap,
  PIN correctness and per-profile Continue were NOT re-run on TV (would leave extra profile/PIN on
  the living-room device; verified emulator G4 session) -> gap. G5 (real flow Search -> Detail ->
  DOWN season selector S3 -> DOWN episode 1 -> OK): `intro s3e1 recap=0-55000`, `recap active`,
  SKIP RECAP popup; OK -> `skip-recap to=55300ms`, playback state=3 rend=1920x1040 vidfast-direct,
  side-loaded subtitles visible, OSD PLAYING · 1080P · VIDFAST-DIRECT · BUF HEALTHY; subtitle/
  audio menu depth NOT re-run on TV (emulator G5) -> gap. G6: GoT warm-search `premint done
  top=2160p dt=12723ms`, `prefetch rung=2160 bytes=8565670 ms=1845`; GoT PLAY 05:03:16.925 ->
  premint hit 17.697 -> firstFrame 19.962 (`ttffMs=1807`, 3.04 s after tap) -> live playback
  `player attempt=0 backend=vidfast-direct ... rend=3840x2160` state=3 (~138 Mbps, 4K on gk107).
  Only Murders S3E1 PLAY: `play tap 04:59:45.711` -> `premint hit 46.613` -> `firstFrame 48.655`
  (`ttffMs=1557`, 2.94 s after tap), state=3 rend=1920x1040. No FATAL/crash on TV. G7 large
  text on Fire OS: `settings put system font_scale 2.0` accepted (`ui fontScale=2.0 density=2.0`);
  Home (`tv-g7-25-font2-home.png`), Search results (`tv-g7-26-font2-results.png`) and Detail
  (`tv-g7-27-font2-detail.png`) render without clipped headline/rail/actions/pills (title, OPEN,
  rail labels, 2-line synopsis, wrapped genres, PLAY/TRAILER/MY LIST stack, hint all visible).
  Fire OS has no Google TalkBack/VoiceView package (`pm list packages` matched none;
  accessibility_enabled=0) -> TalkBack speech/focus wording is emulator-only (gap). TV restored:
  font_scale 1.0, accessibility off, My List 0, app on Home, pref Auto; side effects: Only
  Murders S3E1 added to Continue Watching (~7%) and GoT S1E1 progress was reset to 0% by the
  fresh-play test. Evidence `qa/runs/tv-g7-*.png` (local, ignored).
- Resolve-effect hygiene (2026-12-15, gk108, emulator-5554; non-visual, `Design-Exemption`):
  DetailScreen resolve `LaunchedEffect` now waits for `tvInfo`/`tvError` before resolving a series
  (both are keys), so it no longer guesses season 1, starts `/v1/play` + vixsrc, gets cancelled as
  `tvInfo` lands and restarts; `catch (CancellationException)` is rethrown instead of logging
  `detail resolve failed: The coroutine scope left the composition` / writing stale
  `resolveState=2` + `contractRung=0`; `EngineApi.requestTitle` is deduped per
  `(tmdbId, type, season, episode, resolveRetry)` within a Detail visit with the key written before
  the POST (explicit CHECK AGAIN retry still re-queues because `resolveRetry` is in the key); the
  detail-info, tvInfo/ContinueWatching and season-episodes effects also rethrow
  `CancellationException` instead of logging "detail info failed" or setting stale state on leave.
  Verified gk108 emulator: GoT 1399 Detail -> single `detail vixsrc hit=true` (no failure lines);
  leave during tvInfo/info load -> only `nav detail` + `home profile`, zero
  `detail info failed`/`detail resolve failed`; uncached TV title 259166 (The Last Watch,
  `detail vixsrc hit=false`) -> exactly one `resolve queued tmdb=259166 season=1 ep=1`, 0 skip, 0
  failed; leave mid-poll -> no failure log; normal GoT PLAY regression `play tap` 39.349 ->
  `premint hit` 40.271 -> `firstFrame ttffMs=3517` -> `rend=1920x1080` state=3. Build
  `assembleRelease` exit 0. No playback/visual code change beyond the Detail resolve effect.
- P6 breadth table (2026-12-15, gk108 `280419c`, emulator-5554): `qa/p6_breadth.py` updated
  (dynamic uncached classics + current engine-covered movies, `--serial` default emulator per QA
  contract, `--reuse`, ladder/decode/source/switch columns, TABLE.md) and published as
  `qa/P6-BREADTH.md` with raw run dirs `qa/runs/p6-breadth-20261215/` (9 cases, real app flow
  `--allow-short` 25 s soak, 720p down-switch; manifest cases.json). Results: 5 uncached classics
  (Pulp Fiction, Fight Club, GoodFellas, Se7en, The Silence of the Lambs) all PASS via device
  vidfast-direct pre-mint (4 at 1920x1080, Silence 1328x720; engine ladder `none (device-only)` -
  no /v1/request needed; 0 incidents). 4 cached engine movies all decoded 1920x1080 cinesrc
  (ladder `720/1080`, g=1080 or g=720; no portable 2160 in sample): Demon Slayer PASS,
  Clayface PASS; Avengers: Doomsday FAIL on 720 switch only (cinesrc source is a 1:00 countdown
  promo clip "is not out until December 18, 2026" that ended during switch, playback 1080p clean
  0 incidents); Bad Day FAIL on 720 switch only (healthy 1920x1080 cinesrc, 0 incidents, no
  apply ui target=720 landed in window; `--visual` trial `qa/runs/p6-trial3` was PASS/clean 2160
  refusal). Engine coverage snapshot at run start (perRow=20): 68 titles, 13 covered 19.1%,
  21 device-only, playablePct 50, ladderTitles 22, with1080Titles 9, with2160Titles 0, q1080Pct
  13.2, q2160Pct 0. Harness fixes shipped with it: `app_flow.py` requires RESULTS after typing
  (G1 empty Search), 6 dump retries + no directional key on failed dump, card_index_at ignores
  focused EditText query text, matches title LEFT edge (long titles), IME-hidden check; `qa/test_nav.py`
  5/5 OK; `py_compile` OK. Emulator-only + no UHD decoder (4K is TV sign-off evidence); TV
  AFTMM untouched on gk107. `qa/p6_breadth.py` + `qa/P6-BREADTH.md` tracked via .gitignore
  negations and qa/README section.
- Dead 7movies WebView fallback removed (2026-12-15, gk109, emulator-5554): PlayerScreen no longer
  renders `WebPlayer(request.watchUrl ?: request.embedUrl)` (7movies watch page boot http 403); the
  `WebPlayer` composable, `fallbackToWeb` routing, `PlayRequest.embedUrl/watchUrl`, and client
  `EngineApi.PlayOption.embedUrl` / `Playback.watchUrl` are gone (engine `/v1/play` still emits the
  legacy fields for other clients, untouched/no deploy). New `PlayerErrorPanel` (Signal Guide card:
  PLAYBACK UNAVAILABLE, title, kind, reason, BACK = HOME, polite `sgLive` description) shows when
  `allAttempts` is empty or native onError/rescue exhausts all try/fallback paths; BACK returns Home.
  Detail `start()` now guards `native == null && candidates.isEmpty()` after queue/retry, sets
  `error = noPlayableSource`, `startingPlayback = false`, logs `play unavailable tmdb=... type=...
  season=... ep=... no native candidate`, and stays on Detail (no `nav play`, no zero-candidate
  Player); Search `play()` mirrors the guard. Strings drop "fallback player" from nativeFailed/
  no4kAvailable; added `playbackUnavailable`. Verified emulator-5554 gk109: tmdb 680 zero-candidate
  diagnostic -> error panel `Playback unavailable. tmdb:680. no playable source` + BACK -> Home, no
  WebView/FATAL/7movies; unreachable qaHls URL -> native failure panel with reason + BACK -> Home;
  tv 259166 Detail autoStart (`--ei detail 1 --ei startAt 1000`) -> `play tap`, `detail vixsrc
  hit=false`, `resolve queued`, 20 s later `play unavailable ... no native candidate`, no `nav play`,
  stays Detail; normal real flow Search -> Detail 1399 -> PLAY -> OSD shows PLAYING 1080P
  VIDFAST-DIRECT BUF HEALTHY, `player attempt=0 ... state=3 rend=1920x1080`, no regression. Reports
  `design/polish-2026-12-15-remove-web-fallback.md`,
  `design/visual-proof-2026-12-15-remove-web-fallback.md` (strict validator PASS). Emulator-only;
  TV AFTMM still gk107 (not touched; install gk109 on next TV pass). Build `assembleRelease` exit 0.
- G6 follow-ups (2026-12-15; gk110 emulator; Oracle trial rolled back): Search warm-on-search
  now queues the top uncached result via `EngineApi.requestTitle` (only when `/v1/play` has
  `hlsUrl == null && candidates.isEmpty()`; deduped in `SearchState.lastWarmQueuedKey`; launched in
  screen scope so an unreachable engine cannot delay the on-device vidfast mint). Verified
  emulator-5554 gk110 (`assembleRelease` exit 0): fresh Search "pulp fiction" -> `warm-search
  tmdb=680 ... target=1080p knownTop=0p` -> `warm-search queue tmdb=680 type=movie ep=1/1` once
  across 22 s; `/v1/play?id=680` hls=false/candidates=0 -> hls=true/candidates=1 cinesrc; cached
  re-search logged `warm-search` with zero queue lines; normal Search -> Detail 1399 -> PLAY ->
  `player attempt=0 ... state=3 ... rend=1920x1080`. GitHub-hosted Actions is free/unlimited on
  this public repo (cost not restriction) but hosted jobs are ephemeral (measured `probe-queue`
  92-222 s total; full probe 390-422 s every 30 min) and GitHub docs warn against self-hosted
  runners on public repos. Added `probe.py --queue-loop [--poll-seconds] [--once]` (limit 10 /
  120 s batch, ingest runner `queue-worker`), tests 58 passed 1 skipped, real local HTTP smoke,
  `tools/probe/queue-worker.service`, README guide.
  - **Oracle deployment + rollback (2026-12-15):** user chose Oracle; A1 `VM.Standard.A1.Flex`
    1 OCPU/6 GB returned `Out of capacity` in AD-3/AD-1/AD-2, so created the second Always Free
    `VM.Standard.E2.1.Micro` `ivriir-queue` (Ubuntu 24.04 Minimal x86_64, AD-3 FD-3, 46.6 GB boot,
    2 GB swap, public IPv4 `141.148.10.217`, private `10.0.0.55`, VCN `vcn-20250101-1823` / subnet
    `subnet-20250110-2312`, key `ivriir-oracle`, OCID `ocid1.instance.oc1.iad.anuwcljt4pg27dactc2nneorl4z5a7xkvbpurigfho76b43tj76dtfln2wuq`;
    existing `vite-react-app` untouched). Installed `/opt/ivriir/venv` curl_cffi 0.17.1, Node
    **v22.24.0** under `/opt/node` (apt Node 18.19 fails puppeteer-core 25 ESM with
    `ERR_REQUIRE_ESM`), Chrome **159.0.8154.58**, puppeteer-core; `/etc/ivriir-queue.env`
    root:ivriir 0640 with only the 48-char ingest token; systemd `ivriir-queue-worker` with
    `HOME=/tmp`, `NODE_BIN`, `CHROME_PATH`, `IVRIIR_BACKEND_TIMEOUT=55`. Kept optimizations:
    `browser_resolve.js` `--disable-gpu` (cinesrc resolve on E2.1.Micro 35s/70s -> 22.5s/32.4s)
    and `IVRIIR_BACKEND_TIMEOUT` env override (default 40s GitHub).
  - **Regression caught and rolled back:** Worker deploy `56a1b4d4-6851-4489-b4fe-859187d3622f`
    initially set `QUEUE_DAEMON="1"` so `/v1/request` delegated (`delegated:true, dispatched:false`)
    and skipped Browser Run/GitHub. Live 155 request took 42 s to resolve via cinesrc + ingest
    (1 portable stream), `/v1/play` hls=true at ~46 s; 278 pre-tuning took 124 s. Cloudflare
    Browser Run was ~8 s and historical GitHub queue ~26 s, so exclusive E2.1.Micro delegation made
    the app's on-demand cache fill slower. Rolled back: Worker redeployed
    **`3e14fac7-ed85-416d-a1d1-791af2fac648`** with `QUEUE_DAEMON="0"`; VM service disabled/
    inactive; live `POST /v1/request` 550 (Fight Club) returned `queued:true dispatched:true
    delegated:false` and `/v1/play` hls=true/candidates=1 in **8.4 s** (Browser Run restored).
    Micro VM was then **terminated and its attached boot volume permanently deleted** (user
    signed in; console Terminate instance + "Permanently delete the attached boot volume";
    instance/boot volume state Terminated, TCP/22 unreachable; existing `vite-react-app` left
    Running/untouched). Do not re-enable delegation unless a worker beats ~8 s. A1 capacity
    still unavailable; PAYG upgrade is a user billing decision; Always Free idle-reclaim caveat.
- Parked WebView memory/release policy (2026-12-15, gk111, emulator + AFTMM hardware check): `VidfastDirect` now destroys the parked vidfast WebView on Activity `onStop` (`ui_stopped`), on `onTrimMemory(level >= TRIM_MEMORY_RUNNING_MODERATE)` (`trim_memory_<level>`), on `onLowMemory`, on Activity `onDestroy` (`explicit`), and after a **30-minute idle timeout** with no mint (QA diagnostic `--ei webviewIdleMs` override, logged in diag extras; normal flow unaffected). `activeMints` tracks in-flight captures: a lifecycle/trim release during a mint is deferred (`vidfast release deferred reason=... active=N`) until that mint's cleanup so the capture is never broken; cleanup schedules the idle timer only when no mints remain; `warmed` becomes false after release and `WebViewPrewarm` exposes `releaseIfIdle`/QA override. Verified emulator-5554 gk111 (`assembleRelease` exit 0): Search "goodfellas" -> `premint done top=2160p dt=9319ms` -> 10 s QA idle -> `vidfast release reason=idle_timeout (parked WebView destroyed)`; same process new search "se7en" recreated WebView (`vidfast warm: webview ready`) -> `premint done top=2160p dt=6491ms`; Search "forrest gump" parked PSS app 88,788 KB + WebView sandbox 54,215 KB (~143 MB sum) -> `am send-trim-memory ... 10` -> `vidfast release reason=trim_memory_10`, sandbox process gone, app 89,890 KB (~53 MB process sum freed); trim during active mint -> `vidfast release deferred reason=trim_memory_10 active=1` then release and `premint done top=2160p dt=6536ms`; HOME background -> release `trim_memory_20` and sandbox gone; no FATAL. TV AFTMM (Fire OS 7.1.2/API25) gk111: normal Home launch/state preserved; targeted diagnostic Search with `webviewIdleMs=15000` -> `premint done tmdb=274 top=2160p dt=12039ms`, `vidfast release reason=idle_timeout` ~15 s after capture, no FATAL; TV restored to Home normal main profile. TV hardware PSS was noisy/not isolated (Home baseline 75,682 KB, parked app 102,956 KB, post-release Search app 113,916 KB incl. Search UI/image cache); emulator process-sum drop is the clean memory evidence, TV confirms Fire OS create/destroy lifecycle + no crash. TV check used diagnostic Search launch (not acceptance flow), no data clear.
- vixsrc token reuse (2026-12-15, gk112, emulator-5554): `VixsrcDirect` now keeps an in-memory LRU
  (16 entries) keyed `(tmdbId,type,season,episode)` with `Stream.expiresAtMs` parsed from the embed
  page's `masterPlaylist.expires`, reusing a token while `expiresAtMs - now > 5 min` skew. Concurrent
  resolves for the same episode are single-flight (`inFlight` + `CountDownLatch`) so Detail/PLAY
  share one mint; LRU evicts stale entries. `resolve(..., force=true)` bypasses/invalidates the
  cache and is used by PlayerScreen's watchdog stall rescue and onError device-source fallback so a
  token that just failed/stalled is re-minted instead of replayed. Logs `vixsrc mint tmdb=... top=...
  ms=... ttl_s=... force=...` and `vixsrc cache hit tmdb=... top=... ttl_s=...` on `IvriirDiag`.
  Measured live: API `src` token expires ~10s but embed playlist token `expires` is ~60 days
  (5,184,000s) and the playlist stayed 200 after 15s; fresh mint ~788-958ms. Verified emulator-5554
  gk112 (`assembleRelease` exit 0): real flow Search "interstellar" -> Detail 157336 (vixsrc 720)
  logged `vixsrc mint ... top=720 ms=958 ttl_s=5184002` + `detail vixsrc hit=true ms=983`; PLAY
  logged `vixsrc cache hit ... ttl_s=5183985` (~1ms reuse instead of ~0.96s re-mint) and played
  (pref 720 flow with no premint: Detail mint `ms=788 ttl_s=5184002`, PLAY cache hit
  `ttl_s=5183994`, `player attempt=0 backend=vixsrc-direct state=2->3 rend=1280x534
  firstFrame ttffMs=2902`); no FATAL. Emulator reset clean; TV remains gk111 (not touched; install
  gk112 on next TV pass).
- TV AFTMM gk112 pass ? G5 subtitle/audio depth verified; G4 creation gap remains (2026-12-15):
  installed gk112 over gk111 via `adb install -r` (data preserved). TV was found at normal Home
  main profile `YOU` with living-room Continue Watching (Wheel of Time S1E1 26%, GoT S1E1 0%,
  Only Murders S3E1 7%, Witcher S1E3 16%, Bad Day 94%) - not cleared. **G5 hardware depth passed:**
  used a fresh vixsrc master for Only Murders S3E1 (tmdb 107113; playlist carries 2 audio tags +
  4 subtitles tags) via QA diagnostic `--es hls <master> --es ref <embed> --es title ...` (tmdbId
  0 so ContinueWatching.save skips; logged `diag deeplink launch hls`). TV played
  `player attempt=0 backend=qa ... state=3 rend=1280x720`; OSD SUBTITLES menu listed
  `ITALIAN [FORCED], ITALIAN, ENGLISH, ENGLISH [CC]` + `Off` (initial ENGLISH selected; tracks
  groups g=3..6, role=0 -> source declares no AD flags / SDH only in label `[CC]`); selected
  `ENGLISH [CC]` (`subs select label=ENGLISH [CC] group=6 track=0`), selected `OFF` (`subs off`,
  menu on=false), reopened and selected `ENGLISH [CC]` again; AUDIO menu listed
  `ITALIAN` + `ENGLISH ? DEFAULT` (2 tracks, English selected), selected ITALIAN (`audio select
  label=ITALIAN group=1 track=0`) then ENGLISH ? DEFAULT (`audio select label=ENGLISH ? DEFAULT
  group=2 track=0`); screenshots `qa/runs/tv-g13-05-subs-menu.png`,
  `tv-g13-08-audio-menu.png`; no FATAL. Diagnostic vixsrc 720 stream logged 4 `rebufferStart`
  over ~3.5 min (including audio switch) - menu depth evidence, not a soak. **G7:** Fire OS
  `accessibility_enabled=0`, `enabled_accessibility_services=null`, 0 packages matching
  talkback/voiceview/accessibility -> TalkBack unavailable on this hardware. **G4 hardware
  creation NOT run:** no profile-delete UI (`Profiles.delete` unused) and TV has active
  living-room data/Continue state, so creating a kids profile/PIN would leave permanent test
  data; full G4 create/switch/cap/PIN/per-profile Continue remains a hardware gap (Profiles/
  editor/PIN render was verified on gk107; full flow verified on emulator). Restored normal app
  Home main `YOU`; Continue list unchanged (no QA entry; screenshot `tv-g13-09-home-restored.png`);
  TV now gk112; emulator reset clean.
- Oracle cleanup done (2026-12-15): after user sign-in, `ivriir-queue` was terminated with its
  attached boot volume via Oracle console (state Terminated; TCP/22/HTTP unreachable; boot volume
  state Terminated); `vite-react-app` remains Running untouched. Worker `3e14fac7` Browser Run +
  GitHub queue path remains active (`QUEUE_DAEMON="0"`). See G4 follow-up below for the TV
  hardware flow + profile edit/delete UI; remaining optional gaps are documented there. No code
  changes in this cleanup.

- G4 follow-up - profile edit/delete UI + TV hardware flow (2026-12-15): `Profiles.kt` adds
  `update()` (trim/20-char cap, main stays uncapped), `canDelete(id, activeId)` (never main or
  active), and scoped-key purge in `delete()` across `ivriir_continue`, `ivriir_mylist`,
  `ivriir_player` (`profile purge id=... keys=N`). `ProfileScreens.kt` keeps cards as single
  focus stops, shows contextual `EDIT ? <NAME>` / `DELETE ? <NAME>` for the highlighted card
  (cards DOWN -> EDIT; action UP -> selected card), reuses `ProfileEditor` for edit
  (`EDIT PROFILE`, `SAVE CHANGES`, static `MAIN PROFILE ? NO CAP` + `MAIN PROFILE CANNOT BE
  DELETED OR SET TO KIDS` on main, `DELETE PROFILE` in the right button column under CANCEL),
  gates edit/delete behind the PIN pad when a PIN is set (`ENTER PIN TO EDIT <NAME>`; mode
  `edit`), and adds an amber `DELETE <NAME>?` confirmation with full consequence copy and CANCEL
  focused by default. Delete only target non-main/non-active profiles. Card width scales 0.9x at
  font_scale >1.15 (KIDS metadata full at 2.0); action/delete hints omitted above 1.25 scale so
  footnote/editor fit 1080. `MainActivity.kt`: `SgButton` gained `upFocus`; `onProfileEdited`
  clears Search cache on active-profile edits. **Emulator-5554:** fresh clear -> create KIDS,
  edit avatar + SAVE CHANGES (`profile edit ... avatar=2 active=false`), set PIN 1111, wrong PIN
  retry, PIN-gated edit (`profile edit request ... pin=true`), delete cancel -> editor ->
  confirm (`profile delete ... remaining=1`, purge keys=0), main editor locked, PIN clear, all
  at font_scale 1.0 and 2.0; no FATAL. **TV AFTMM hardware G4 flow (final build installed -r,
  living-room data preserved, no pm clear):** created KIDS + PIN 1111 in-app; PIN switch to KIDS
  -> `profile switch ... kids=true cap=pg`, `home profile=... cap=pg rows=Top 10 for kids:10,
  Kids movies:12, Kids series:12, Family top rated:11`; Search "game of thrones" NO RESULTS,
  Search "bluey" 7 RESULTS, Bluey Detail tmdb 82728 cert=TV-Y -> PLAY S1E1 real flow
  (`player attempt=0 backend=vixsrc-direct ... state=3 rend=1280x720`, pos 47 s) -> app
  exit/relaunch persisted KIDS Continue `Bluey S1E1 11% 6:29` + `BECAUSE YOU WATCHED BLUEY`;
  PIN switch back to main -> original living-room Continue unchanged (Wheel of Time 26%, GoT 0%,
  Only Murders 7%, Witcher 16%, Bad Day 94%), no Bluey, My List 0; highlight KIDS -> DOWN
  EDIT ? KIDS -> PIN 1111 -> EDIT PROFILE -> DOWN4 DELETE PROFILE -> `DELETE KIDS?` (CANCEL
  default) -> RIGHT DELETE PROFILE -> `profile purge id=... keys=1`, `profile delete ... ok=true
  remaining=1`; cleared PIN 1111 -> only YOU + `PIN ? OFF`; BACK Home main YOU, 5 Continue
  entries identical, My List 0; 0 FATAL/ANR. Evidence `qa/runs/tv-g14-*.png`, `qa/runs/g14-*.png`;
  reports `design/polish-2026-12-15-profile-edit-delete.md`,
  `design/visual-proof-2026-12-15-profile-edit-delete.md` (validated). PG-13 tier UI, PIN gate on
  create, live per-profile My List check and subtitle Off failover were then completed in the
  next bullet; remaining optional gaps: per-profile saved-quality live check, TV TEEN switch/play,
  20-char name width, G7 TalkBack unavailable on Fire OS, G5 AD/SDH role flags absent at sources,
  separate subtitle-sync plan 10 Phase 0, earlier low-priority playback/analytics items.

- G4 tier polish + G5 subtitle failover (2026-12-15, gk114): `Profiles.Profile` now carries
  `cap` (`"pg"` / `"pg13"` / null) with JSON `cap` + legacy `kids` fallback and rollback mirror;
  main stays uncapped. Engine already supported `cap=pg13` (movies G/PG/PG-13, TV up to TV-14);
  `Profiles.certAllowed` mirrors it and `capLabel` shows `PG-13 / TV-14`. `ProfileScreens` editor
  MATURITY row cycles ADULT -> KIDS (`MOVIES <= PG ? SERIES <= TV-PG`) -> TEEN (`MOVIES <= PG-13 ?
  SERIES <= TV-14`) with auto names KIDS/TEEN; cards show amber tier line, base width 190 dp
  (326 dp at 2.0) so `TEEN ? PG-13 / TV-14` never truncates; grid uses `profilesFootnoteShort`
  above 1.25 scale; `+ NEW PROFILE` is PIN-gated when a PIN is set (`ENTER PIN TO CREATE A
  PROFILE`, `"create"` PIN branch, wrong PIN resets); rail footer shows any-cap tier label and
  rail jumps map capped rows. Emulator-5554: fresh clear -> create KIDS/TEEN, TEEN Home `cap=pg13`
  rows (`Top 10 for kids:10, Kids movies:12, Kids series:12, Family top rated:11`), Search "the
  dark knight" 7 RESULTS, Dark Knight Detail tmdb 155 cert=PG-13, MY LIST add -> TEEN Home
  `home myList size=1 ids=movie:155`, main `home myList size=0`; PIN create gate wrong 2222
  `WRONG PIN`, 1111 -> editor; font_scale 2.0 grid/editor clean; reset clean. TV AFTMM (final APK
  -r, living data preserved): PIN 1111 + `+ NEW PROFILE` -> PIN pad create -> TEEN editor ->
  `profile add id=pmxp6rqcj name=TEEN kids=false cap=pg13 avatar=1`; EDIT TEEN (PIN) ->
  DELETE PROFILE -> `DELETE TEEN?` -> `profile purge ... keys=0`, `profile delete ... remaining=1`;
  PIN cleared 1111 -> only YOU, `PIN ? OFF`; BACK Home main YOU with 5 living-room Continue
  entries identical; 0 FATAL/ANR. G5 failover: `SubtitlePref` hoisted in NativePlayer (survives
  attemptKey switch + standby adoption), `restoreSubtitlePref` re-applies explicit OFF / track
  (exact raw label -> menu label -> same language+tags -> same language -> auto fallback),
  idempotent on `onTracksChanged`/`STATE_READY`/adoption. Diagnostic launch Only Murders S3E1 on
  vixsrc-direct (`subs off`), automatic standby switch to vidfast-direct 1080p: `standby commit`
  -> `subs restore off` -> menu `subsmenu n=1 on=false ... sel=false`; explicit ENGLISH [CC]
  selection on vixsrc carried `en` across switch (single side-loaded ENGLISH already selected).
  Evidence `qa/runs/g15-*.png`, `qa/runs/tv-g15-*.png`, `qa/runs/tv-g16-*.png`, `qa/runs/g16-*.png`;
  reports `design/polish-2026-12-15-profile-tiers.md`,
  `design/visual-proof-2026-12-15-profile-tiers.md` (validated).
- G4/G5 verification follow-up (2026-12-15, docs/evidence only; no code change): (a) per-profile
  saved quality isolated: main seeded 480, KIDS seeded 720 (QA `setQuality`), KIDS diagnostic
  playback `renditions attempt0 ... saved=720 pin=0`, main `renditions ... saved=480 pin=0`;
  (b) subtitle Off restored on PixelCopy fallback too: `subs off` -> `swap-handoff ... allowStandby=false`
  -> `swap-fallback reason=unavailable` -> `subs restore off` (22:52:07.204); (c) TV AFTMM TEEN
  switch/Home/Search/Detail: `profile switch ... cap=pg13`, `home profile=... cap=pg13 rows=Top 10
  for kids:10, Kids movies:12, Kids series:12, Family top rated:11`; Search "the dark knight" 7
  RESULTS; Detail tmdb 123025 cert=PG-13 allowed; switched back main, deleted TEEN (`purge ...
  keys=0`, `remaining=1`), Home main YOU with 5 Continue entries unchanged; 0 TV FATAL/ANR;
  (d) 20-char name `PRABCDEFGHIJKLMNOPQR` saved, card ellipsis + full labels on action row fit
  one row at 1.0 (`qa/runs/g15-20chars-editor.png`, `g15-21-profiles-20chars.png`). (e) cinesrc
  720p quality switch + watchdog loop fixed 2026-12-15: picking 720p on cinesrc Only Murders
  S1E1 hit a dead cinesrc 720 variant (HTTP 530) and exposed stale `stallPos`/`stallSince` not
  keyed on `attempt`, so each fresh rescue attempt fired the watchdog within one tick and
  pushed vixsrc-direct repeatedly (attempts 1..23 in ~8 s). Fix: key stall clock on `attempt`
  and never push a second vixsrc-direct candidate when one is already in `allAttempts`
  (`watchdog vixsrc already tried -> vidfast` fallback). Verified emulator real flow: cinesrc
  opened at 1080p; pick 720 -> single `watchdog trigger frozen=3s asked=720 attempt=0
  backend=cinesrc` 23:29:01.720 -> `vixsrc mint ... top=720 ms=791 force=true` -> `attempt=1
  backend=vixsrc-direct ... state=3 rend=1280x720` from 23:29:14.703, advancing healthy through
  35 s (`g17-quality-fix720-playing.png`: OSD `QUALITY 720P`, `PLAYING ? 720P ? VIXSRC-DIRECT ?
  BUF HEALTHY`); no loop, no Ivriir FATAL. cinesrc's 720 variant remains source-side HTTP 530.
  TV AFTMM updated to gk115 via install -r (Home main YOU, 5 Continue unchanged, only YOU, PIN
  off; no TV playback test for the 720 fix itself). **TV TEEN playback verified 2026-12-15:**
  created TEEN, switched (`profile switch ... cap=pg13`), Search bluey -> Bluey Detail TV-Y ->
  PLAY S1E1 real flow (`player attempt=0 backend=vixsrc-direct ... state=3 rend=1280x720` pos
  33.6 s) -> TEEN Home Continue `Bluey S1E1 7% 6:43` + `BECAUSE YOU WATCHED BLUEY`; switched
  main -> original 5 Continue entries unchanged; deleted TEEN (`profile purge ... keys=1`,
  `remaining=1`), Home main YOU restored; no TV FATAL/ANR (`tv-g17-03-teen-continue.png`).
  Remaining gaps: exact embedded-label match on second multi-track source; cinesrc 720 variant
  dead CDN-side (client rescues once); subtitle-sync Phase 0 embedded-track capture + labels +
  full-runtime sweep; G7 TalkBack unavailable on Fire OS; G5 AD/SDH source-bound; plan 10
  Phase 1/licensing.

- Subtitle-sync Phase 0 baseline harness v0 (2026-12-15): new `tools/subtitle_sync/`
  (`baseline.py`, `canary.json` 25 titles, `requirements.txt`, `README.md`, `test_baseline.py`
  7 unit tests passing, `PHASE0_BASELINE.md`). No app/engine change. Harness: engine `/v1/play`
  -> vidrift EN VTT + cached portable candidate (vidlink/cinesrc; ffmpeg needs
  `-extension_picky 0 -allowed_extensions ALL -allowed_segment_extensions ALL` plus `Referer`
  and `Origin` for cinesrc HLS with `.jpg/.png/.jpeg` segments) -> 16 kHz mono clip (default
  limit 120 s; supports 0 = full) -> WebRTC VAD (auto energy fallback) -> cue onset x speech
  onset FFT xcorr -> global offset (sign: add to cue times) + sliding-window local lags ->
  affine slope / residual p95 / max / piecewise flag / matched-cue ratio / fail-closed gate
  estimate (>=60% matched, >=2 windows, p95<=150 ms, max<=300 ms, no piecewise). Optional
  ground_truth fields exist for calibration but are unpopulated. Initial live slice: 4 of 25
  canary titles, 300 s clips (`--only 603,27205,155,1399 --max-seconds 300 --window-seconds 60`):
  Matrix 603 (vidlink) measured offset +1394.4 ms, slope +2.41 ms/min, local residual p95 66.3 ms,
  matched 0.806, gate estimate pass; Inception 27205 (cinesrc) offset +177 ms, slope -258.13
  ms/min, residual p95 364.9 ms, matched 0.6, piecewise suspected, gate fail; Dark Knight 155
  (cinesrc) matched 0.08 -> insufficient (no offset); Game of Thrones 1399 S1E1 (cinesrc) matched
  0.353, piecewise -> insufficient. These are self-consistency estimates, not ground truth;
  embedded vixsrc tracks (IP-bound device mint), full-runtime runs, labels/false-pass/reject
  calibration, and licensing review remain open. Local VTT/audio under gitignored
  `qa/runs/subtitle-sync-phase0/`; no signed URLs committed. Capability index check: 126 entry
  points up to date (tool lives under `Ivriir/tools/subtitle_sync/`).

- D1 analytics history normalization + retention (2026-12-15, code committed, deploy pending
  user request): `engine/src/worker.ts` ingest used `new Date().toISOString()` (T/Z) while cron
  rows default to `datetime('now')` (space format) and queries compare `checked_at >=
  datetime('now', '-24 hours')` / '-7 days'; mixed formats broke lexicographic comparisons and
  index range scans (test reproduces old ISO row wrongly included). Added `sqliteNow()` used for
  ingest `checked_at`, `HISTORY_RETENTION_DAYS=30` + `pruneHistory(env)` in scheduled cron
  (deletes probe_history/backend_history older than 30 days); migration
  `engine/migrations/009-history-normalize-retention.sql` normalizes legacy ISO `checked_at` in
  probe_history/backend_history/stream_cache/stream_variants/title_capability/origin_sample/
  intro_cache; added missing `title_capability` table to `engine/schema.sql` (schema drift from
  migration 006). Tests: new `tools/probe/tests/test_engine_history.py` (3 SQLite tests);
  `pytest tools/probe/tests tools/subtitle_sync/test_baseline.py -q` -> 70 passed, 1 skipped;
  `pnpm run typecheck` clean. Not deployed/migrated remotely (no user deploy request; deploy
  pending).
- Subtitle-sync Phase 0 harness follow-up (2026-12-15): added offline mode `--vtt`/`--audio`
  for embedded/device-captured tracks with `--offline-title` and `--label-offset-ms` weighted
  calibration (`offset_error_ms`, `false_pass`/`false_reject`, summary calibration counts; canary
  entries also accept ground_truth fields). `tools/subtitle_sync/test_baseline.py` now 9 tests
  passed (adds calibration and offline WAV+VTT end-to-end); README/PHASE0_BASELINE updated.
  Embedded vixsrc auto-capture, populated labels/full-runtime 25-title sweep and licensing review
  remain open.

- D1 history deploy + Dec 15 analytics + PHM check (2026-12-15/16 UTC): explicit user
  "fire away" -> applied `engine/migrations/009-history-normalize-retention.sql` to remote D1
  (wrangler: changes=23411, rows_written=46812, size 6,070,272 B) and deployed Worker version
  `f853294f-9852-4949-b651-853c99267b02`. Verified remote: iso_probe=0, iso_backend=0,
  iso_streams=0 (total probe 37,085 / backend 2,961); old (>30d) rows 0; live `/v1/registry` ok,
  `/v1/play?id=603` options=2 cands=2 subs=1; `QUEUE_DAEMON=0` preserved. Full-day Dec 15 UTC
  `ivriir` D1 analytics (GraphQL, at 23:58 UTC): **588,317 rows_read / 14,901 rows_written**
  (~11.8% of 5M cap; Dec 14 4,626,613) - index fix holding, normalization/retention live.
  Project Hail Mary (687163): live `/v1/play` now returns 0 candidates/options playable=false
  (old 1-cached-candidate no-load defect no longer reproducible; close unless recached).
  Broad Phase 0 attempt (10 cached canary titles, 300 s clips): 603 subtitle URL returned 404
  this run; 7 measured (2 fail: 27205 piecewise slope -258 ms/min p95 365 ms; 238 piecewise
  slope +426 ms/min p95 1231 ms; 5 insufficient incl. 157336 offset +238 ms p95 58 ms matched
  .492; 155/550 low-match; 680/278/13/1399 piecewise/large offsets); confirms need for labelled
  ground truth, embedded-track capture and robust cinesrc/edition checks before Phase 1.

- Subtitle Phase 0 embedded proxy capture + exact-label matcher tests (2026-12-15/16, gk116):
  (a) new `tools/subtitle_sync/fetch_embedded.py` reuses host-side vixsrc mint
  (`tools/probe/backends.py` VixsrcBackend, curl_cffi), fetches master + embedded subtitle VTTs
  + English audio rendition via ffmpeg, runs offline estimator per English rendition; secret
  URLs not printed/saved; tracks/audio local gitignored. Initial embedded proxy slice Only
  Murders S3E1 120 s audio: embedded English offset +112.4 ms, slope -19.05 ms/min, residual
  p95 16.1 ms, matched .976, gate pass; embedded English [CC] +106.6 ms, -9.27 ms/min, p95
  16.7 ms, matched .961, pass; side-loaded vidrift EN +143.4 ms, -81.21 ms/min, p95 9.0 ms,
  matched .979, pass (self-consistency proxy only, 120 s clip, no labels; VAD onset bias
  possible). `analyze_alignment` matched-cue ratio now uses cue/speech interval overlap >= max
  (100 ms, 20% cue) instead of near-onset-only (was undercounting continuous dialogue).
  (b) exact embedded-label multi-track matcher extracted to `SubtitlePrefs.kt`
  (`SubtitlePref`, `SubtitleCandidate`, `chooseSubtitleCandidateIndex`) with matching ladder
  exact raw label (disambiguate duplicate raw labels via menu label/tags) -> menu label ->
  same language+tags -> same language -> null (auto fallback); `MainActivity.restoreSubtitlePref`
  uses it; new `app/src/test/.../SubtitlePrefsTest.kt` 6 tests (CC vs default vs dialogue,
  menu match, tags disambiguation, unavailable language, off/empty, normalization). `gradle
  testReleaseUnitTest` -> 72 tests pass; release APK built + installed on emulator-5554 (clean
  main) and TV AFTMM (Home main YOU, only YOU, PIN off, 5 Continue unchanged) = gk116.
  (c) Accepted defaults: no vidrift re-hosting (baseline/verification only), embedded proxy +
  optional local ASR reference (canary labels still unpopulated), Fire OS TalkBack N/A,
  G5 AD/SDH source-bound N/A.
- Subtitle Phase 1 offline groundwork (2026-12-15/16): new `tools/subtitle_sync/vtt_transform.py`
  (WebVTT parse/emit canonical HH:MM:SS.mmm, 42-char word wrap, affine `t' = slope * t +
  offset_ms` rewrite preserving text, dropping invalid cues) + CLI; `baseline.py --rewrite-out`
  measures an offline pair and writes the corrected VTT in one pass with rewrite metadata in
  baseline.json. Tests `test_vtt_transform.py` (5) + rewrite-loop integration in `test_baseline.py`
  -> pytest `tools/subtitle_sync` + `tools/probe/tests` 77 passed, 1 skipped. Embedded proxy loop
  Only Murders S3E1 120 s: pass1 +112.4 ms/-19.05 ms/min p95 16.1 -> rewrite 759/759 cues ->
  pass2 +33.1 ms/+32.51 ms/min p95 10.5, matched .976, gate pass (proxy only, 120 s noise).
  Local-only; no artifact serving/re-hosting (accepted default).
- Subtitle Phase 0 ASR cross-check (2026-12-15/16): new optional `tools/subtitle_sync/asr_crosscheck.py`
  (faster-whisper 1.2.1 tiny.en CPU int8, `requirements-asr.txt`; word-timestamp cue-text token
  matching, skipped-cue accounting, implied correction = -median(cue-word delta), slope/residual,
  optional baseline.json diff) + `test_asr_crosscheck.py` 6 tests. pytest tools/subtitle_sync +
  tools/probe/tests -> 84 passed, 1 skipped. Capability search "subtitle speech recognition whisper
  asr alignment" -> NO MATCH (new script). Only Murders S3E1 120 s: embedded English matched
  39/41 .951, median delta -153 ms -> implied +153 ms vs VAD +112.4 ms (diff +40.6); English [CC]
  37/51 .725, -145 -> +145 vs VAD +106.6 (+38.4); vidrift EN 35/48 .729, -153 -> +153 vs VAD
  +143.4 (+9.6); embedded rewritten 38/41 .927, -57 -> +57 vs VAD pass2 +33.1 (+23.9). Median
  agreement 10-41 ms corroborates offset + rewrite; tiny.en slope/p95 noisy; proxy only, no labels.
- Subtitle embedded/ASR breadth (2026-12-16): `fetch_embedded.py` defaults to English-only
  renditions (new `--all-langs` for others; avoids fetching 30 movie tracks). 300 s Only Murders
  S3E1 embedded English: 95 cues, +86.0 ms, slope -6.75 ms/min, p95 107.7, matched 1.000, pass;
  English [CC]: 113 cues, +81.6 ms, -5.73, p95 94.4, matched .973, pass. Rewrite loop English:
  pass1 +86.0/-6.75/p95 107.7 -> corrected 759/759 cues -> pass2 +18.0/-2.39/p95 99.5, matched
  1.000, pass. ASR tiny.en 300 s: English 91/95 .958 implied +102.0 vs VAD +86.0 (diff +16.0),
  slope -5.36 vs -6.75 (diff +1.39); CC 90/113 .796 implied +99.0 vs VAD +81.6 (+17.4), slope
  -13.25 vs -5.73; rewritten English 86/95 .905 implied +16.5 vs VAD +18.0 (diff -1.5). Movie
  120 s embedded English [CC]: Interstellar 157336 14 cues +38.2/p95 28.9/matched .929 pass (ASR
  sparse 8/14 .571 implied +112.5 diff +74.3, 71 words); Matrix 603 22 cues +358.7/p95 584.0/
  matched 1.0 GATE FAIL, ASR 14/22 .636 implied +459.5 diff +100.8 -> embedded renditions are
  candidates, gating required. Proxy/self-consistency + tiny.en ASR only, not human labels;
  slope/p95 noisy on short slices; no serving/re-hosting.
- Subtitle Phase 1 offline artifact gate (2026-12-16): new `tools/subtitle_sync/artifact.py`
  (measure -> gate pass -> rewrite -> verification gate pass AND |verification offset| <=
  |analysis offset| + 25 ms -> corrected.vtt + manifest with hashes/metrics/decision, no URLs;
  clip-scoped `scope: "clip"` when audio shorter than VTT; candidate deleted on rejection; CLI
  exit 1 on rejection) + `test_artifact.py` 4 tests. pytest tools/subtitle_sync + tools/probe/tests
  -> 88 passed, 1 skipped. Live checks (`qa/runs/subtitle-sync-embedded/artifacts2/`): Only Murders
  S3E1 300 s embedded English pass gate_pass_verified scope clip (analysis +86.0/-6.75/p95 107.7
  -> 95/95 clip cues -> corrected.vtt 6,103 B -> verification +18.0/-2.39/p95 99.5 pass); Matrix
  603 120 s embedded [CC] rejected gate_fail (+358.7/p95 584.0, no artifact); Interstellar 157336
  120 s embedded [CC] analysis gate pass (+38.2/-153.37/p95 28.9) but verification offset +225.0
  > |38.2|+25 -> rejected verification_offset_worse (noisy short-clip slope caught; full-track
  needed). Local-only offline pipeline; no engine serving/re-hosting.
- Subtitle Phase 0/1 full-episode artifact + verified-window estimator (2026-12-16): user "let knock
  out the next thing on the queue" -> full-track artifact run. (a) `fetch_embedded.py` now
  downloads HLS audio segments in parallel (8 workers via curl_cffi, local AES-128 key+m3u8 cache
  deleted after decode) and `--audio-seconds 0` extracts full rendition; Only Murders S3E1 full
  2244.2 s WAV (562 segs, 71.8 MB) captured in 92.6 s. (b) `baseline.py` verified-window revision:
  windows with score >=0.5 and cues >=4 verified; low-score/low-cue windows recorded in
  `unverified_windows`, excluded from fit/residual/piecewise/gate (plan 10.2); >=2 verified windows
  required; new `partition_windows`/`fit_windows` tests; rewrites use fitted `affine_intercept_ms`
  at t=0 rather than global mean lag (artifact offset guard uses original global offset +25 ms);
  pytest tools/subtitle_sync + tools/probe/tests -> 90 passed, 1 skipped. (c) First full-scope
  artifacts (`artifacts-full-v3`): English full 759 cues analysis +93.4 ms (intercept +118.4),
  slope -1.13, p95 91.3, max 139.7, matched .996, 64/72 verified pass -> corrected.vtt 47,834 B ->
  verification -4.7 ms / +0.10 / p95 89.9, matched .996 pass; English [CC] 871 cues +90.8
  (intercept +116.0), -1.17, p95 99.0, max 131.6, matched .974, 68/73 pass -> corrected 55,216 B ->
  verification -2.4/+0.16/p95 95.1/.974 pass. (d) Updated slices: 120s eng +112.4/+5.6/p95 6.8,
  rewrite pass2 -0.5/-1.2/p95 1.3; 300s eng +86.0/-10.53/p95 107.4, artifact clip verify -11.8/
  +2.27/p95 104.1; Interstellar 120s [CC] 0/3 verified -> gate insufficient (rejected); Matrix
  120s [CC] 3/4 verified +358.7 (intercept +491.9)/-108.9/p95 14.0 pass -> artifact clip verify
  +8.7/p95 10.8 (low-confidence alias window excluded). (e) Full ASR tiny.en: original 700/759
  .922 implied +132.5 vs VAD +93.4 (diff 39.1); rewritten 701/759 .924 implied +47.0 vs VAD -4.7
  (diff 51.7); ASR-implied cut 85.5 ms, VAD 98.1 ms; proxy bias ~40-50 ms; not human labels.
  Local-only offline; no serving/re-hosting; device gk116 unchanged.
- Subtitle full-runtime sweep round 2 (2026-12-16): user "agreed" -> full Interstellar movie + second
  full TV episode. `fetch_embedded.py` per-segment retry (3 attempts, backoff). Captures: The Office
  S1E1 (2316) 351 segs, 12 workers, 42.8 s -> 44.8 MB/1400.5 s WAV, 577-cue English [CC]; Interstellar
  157336 full 1268 segs, 16 workers, 106 s -> 324.4 MB/10138.8 s WAV, 2102-cue English [CC]. Both
  full artifacts (`artifacts-full-v3/`) REJECTED gate_fail, no corrected.vtt/candidate: The Office
  offset +71.7 (intercept -339.5), slope +32.12 ms/min, p95 1361.4, max 1602.9, matched .995,
  verified 41/45, piecewise true; ASR tiny.en 2932 words 489/577 .847 implied +87.0 ms/slope +19.9
  (tok>=4 n=314 median -12 ms/slope +19.0) vs VAD +71.7 (diff +15.3); affine rewrite probe pass2
  p95 1309/piecewise still fail. Interstellar offset +63.7 (intercept +137.9), slope -0.96, p95
  210.7, max 1274.1, matched .976, verified 222/293, piecewise true; localized outliers (4170 s
  +1345.5 score .825; 8610-8640 s -727/-688; 9120 s -911); ASR full 8309 words 304.6 s only
  982/2102 .467 matched (sparse/music), implied +140.5 ms/slope -1.63 vs VAD +63.7/-0.96 (diff
  +76.8); affine probe pass2 p95 225.2/max 1277/piecewise fail. Fail-closed intentional; Phase 2
  structural DP/robust windows needed. pytest tools/subtitle_sync + tools/probe/tests -> 90 passed,
  1 skipped. Offline only; no serving/re-hosting; gk116 unchanged.
- Subtitle Phase 2 (2026-12-16): user "go on to Phase 2 structural DP / robust window gating / edition
  check". (a) `baseline.py` robust gating: Theil-Sen seed + trim outliers >300 ms; gate fail if
  outlier ratio >0.15; fields robust_inliers/outliers/ratio + all_windows_p95_ms; 3 new tests.
  Only Murders full English/CC still pass; Office inlier p95 172.2 // 9/41 outliers .22 fail;
  Interstellar inlier p95 164.4 // 7/222 outliers .032 fail; Matrix pass verify -10.2/p95 17.8.
  (b) new `structural.py`: segmented DP with split penalty 150000 ms2, min 6 windows/240 s per
  segment, per-segment affine only >=8 windows & >=480 s, outlier cap 300, structural gate requires
  >=2 segments, outlier ratio <=0.15, every segment p95<=150/max<=300, >=25% p95 improvement over
  single untrimmed fit; apply_segment_rewrite per-segment affine; artifact integrates structural
  repair when single gate fails, records strategy+structural, still verifies + offset guard;
  synthetic 600 s +100/+800 ms step passes structural artifact (verify 0.0 ms/p95 0.0/corrected
  11,857 B); Office structural candidate rejected outlier ratio .195; Interstellar rejected
  segment_0 p95 156.6>150; 6 structural tests + 1 artifact structural test. (c) `asr_crosscheck.py`
  edition check: token_match_ratio, dialogue_cues, skipped_no_text/no_match, no_match_with_nearby_asr,
  edition verdicts match/mismatch_suspected/sparse_or_unverified/partial/no_dialogue_text; live
  Only Murders 300s match (token .906/matched .958), Office full match (.802/.876 -> edition right,
  timing wrong), Interstellar 120s partial (.479/.727, 29 wpm); 2 new tests. (d) new `sweep.py`:
  content-key grouping; candidate ranking full > clip then dialogue > CC > side-loaded then
  residual/offset; fallback selection; per-title verified/unavailable status + backfill_queue with
  recommended_action; live artifacts-phase2 sweep 4 titles/5 candidates -> 2 verified (Only
  Murders S3E1 English full + CC alt; Matrix clip), 2 queued unavailable (Interstellar, Office
  structural_dp_or_edition_review); 5 tests. (e) reran canonical artifacts-phase2: Only Murders
  full English verify -4.2 ms/p95 89.5, CC verify -3.7/p95 93.9; Office/Interstellar rejected
  gate_fail with structural details; Matrix pass. pytest tools/subtitle_sync + tools/probe/tests
  -> 106 passed, 1 skipped. Offline only; no serving/re-hosting; app/TV gk116 unchanged.
- Subtitle Phase 2 follow-up (2026-12-16): user "go on" -> alias-resistant local lag estimation +
  edition-aware queue. (a) `baseline.py`: `_xcorr_peaks_ms` (top 6 local peaks >=20% max >=250ms
  apart) + Viterbi `stabilize_window_lags` (emission peak score, transition 0.0005*abs(delta_ms));
  windows n_peaks/ambiguous; test avoids 1200 alias/follows 100->700 shift. Refreshed
  artifacts-phase2: Only Murders full English/CC pass unchanged; Matrix pass; Office 40 verified
  range -633..+465 robust p95 193.7 (outliers 4/40 .10, all 352.0) gate fail; structural p95
  200.0/segment0 243.9/improvement .432/outlier .025 -> rejected p95; Interstellar 221 verified
  robust p95 168.4 (outliers 4/221 .018, all 186.3) fail; structural p95 157.0/segment0 157.7/
  improvement .157 -> rejected p95+improvement; both remain fail-closed without alias jumps.
  (b) `sweep.py --edition-dir` loads ASR edition JSONs by content key, attaches edition_checks/
  verdicts, mismatch overrides action find_alternate_edition_candidate; live sweep 4 titles/5
  candidates -> 2 verified (Only Murders S3E1 English full + CC alt edition match; Matrix clip),
  2 queued (Interstellar partial; Office match -> timing/structure failure);
  test_sweep.py 6. pytest tools/subtitle_sync + tools/probe/tests -> 109 passed, 1 skipped.
  Offline only; no serving/re-hosting; gk116 unchanged.
- Subtitle Phase 2 residual-scatter diagnosis (2026-12-16): user "go on" -> finer resolution + gap
  aware piecewise. Tested window widths 45..300 s (Office/Interstellar fail short 45-180 s; Office
  only passes 240 s+ -> keep 60 s per plan <=2 min) and frame/sigma grid (30 ms/2.5 best calibrated;
  30/3.0 dropped synthetic score below .5). baseline local peaks default frame_ms=30 sigma=2.5;
  fit_windows piecewise now only time-adjacent jumps <=120 s >300 ms or residual_max >300 ms
  (removed res_global>300 & residual_max>200 rule; new gap-jump test). Synthetic artifact test
  offset tolerance 15 ms. Current artifacts-phase2: Only Murders full English verify -1.9/p95
  84.6/.996, CC -2.1/101.0/.974; **Interstellar full CC PASS affine** analysis +63.7/intercept
  +118.7/slope -0.67/p95 139.7/max 256.8/matched .976/189 verified/0 outliers -> rewrite 2102 cues
  -> verify -6.9/+0.02/p95 137.3/max 274.8/.976 pass (ASR full proxy weak matched .467; 120s
  edition partial); Office rejected gate_fail p95 208.8/max 219.7/34 verified/1 outlier, structural
  no split; Matrix clip pass verify -5.3/p95 0.0. Sweep: 3 verified (Only Murders S3E1 English full
  + CC alt; Interstellar full CC; Matrix clip), 1 queued (Office edition match
  structural_dp_or_edition_review). pytest tools/subtitle_sync + tools/probe/tests -> 110 passed,
  1 skipped. Offline only; no serving/re-hosting; gk116 unchanged.
- Device checks (2026-12-16, emulator-5554): (a) Cold-title failover: Avatar Aang 980431 uncached real
  flow PASS ttff 1535 ms (attempt0 vidfast-direct 1728x720, 0 incidents, run
  check-cold-avatar-20261216-2047); `qa/app_flow.py` result_rows digit-title filter fixed so
  "12 Angry Men" cards parse (test_nav 5 pass). 12 Angry Men 389 opened via query "Twelve Angry Men"
  (no search-warm pre-mint) -> attempt0 cinesrc 1080p; picking 1080p on cold cinesrc revealed rescue
  skip bug: `startVidfastSwitch` guard `streamCeiling >= height` now only for trigger=="proactive".
  Rebuilt APK (gradle testReleaseUnitTest assembleRelease success) installed emulator only; rerun:
  rescue fires -> `swap-mint asked=1080p top=2076p` -> `swap-handoff 1920x1080 instances=32
  allowStandby=true` -> `standby rejected resolved=720p target=1080p - keeping current player` ->
  `switch-failed reason=standby_rung_720 asked=1080` (emulator decoder can't decode vidfast
  1996x1080; fail-closed; falls back to vixsrc 720). TV sign-off needed for committed 1080p rescue.
  Also observed `qualityRung(2076)=1080` height-only bug aborting vidfast 2160 menu swap
  (`vidfast_max_2076`); not fixed. (b) Standby ~2.6 s blackout trim: not measurable on emulator
  (no committed standby swap; vidfast 1080/4K decode rejected). Code inspection points at
  `NativePlayer` `seekTo(startPositionMs)` on adopted standby also; trim (skip seek for adoptedPlayer
  + stamp/emit SwapTiming at onCommitted) left unimplemented pending TV verification. Emulator reset
  to clean Home main; TV untouched gk116; new APK gk117 on emulator only.
- TV hardware signoff + wide-aspect rung/standby trim (2026-12-15/16 local): (a) qualityRung(2076) bug
  fixed (commit 8c6d8a7): EngineApi.MasterProbe carries maxWidth/maxRung normalized via
  PlaybackPolicy.standardRung (3840x2076 -> 2160, 1996x1080 -> 1080); startVidfastSwitch uses
  probe.maxRung; SwapCoordinator standby pin uses ceilingFor(height) so wide encodes
  (1996x1080/1332x720) are eligible; 2 new PlaybackPolicyTest cases; gradle tests+assembleRelease
  pass. (b) 12 Angry Men TV rescue: cold cinesrc 1080p (query "Twelve Angry Men", cinesrc attempt0
  1808x1080) -> 1080p ask triggers rescue -> `swap-mint asked=1080p top=2160p raw=3840x2076
  kind=master http=200` -> `swap-handoff 1920x1080 instances=5 allowStandby=true` -> `standby
  firstFrame resolved=1080p target=1080p size=(1996,1080)` commit. Before trim, adopted-player
  re-seek caused buf=0 -> `watchdog trigger frozen=3s` alternate cinesrc and a second swap (no
  `swap trigger=` timing emitted). Trim implemented: NativePlayer skips `seekTo(startPositionMs)`
  when `adoptedPlayer != null`; onCommitted stamps/emits `SwapTiming.firstFrame(b.currentPosition)`
  at commit. Re-verified TV (`tv-signoff-rescue4-20261216-2245`): `swap trigger=rescue
  mint_ms=18973 prefetch_ms=9803 handoff_ms=28781 blackout_ms=0 pos_drift_ms=3500 total_swap_ms=40181
  outcome=committed`, `switch ui phase=READY target=1080p`; no watchdog/rebuffer in 28 s capture
  window (later driver reset_quality key presses hit 2160 row and caused test-harness churn only).
  (c) Spider-Man 4K rail recheck: first TV run exposed mint cache top raw 1600p for 3840x1600 4K
  (VidfastDirect topHeight height-only threshold >=1800), so 2160 menu row clamped to 1440 and
  renditionUrl(1440) picked 1728x720 -> standby rejected resolved 720 target 1440. Fixed:
  VidfastDirect.probe returns `rungs` via standardRung(W,H), new `topRung`; MintCache uses
  topRung. Re-ran (`tv-signoff-spiderman4-20261216-2330`): Detail pre-mint opened `attempt=0
  backend=vidfast-direct rend=3840x1600` 4K; watchdog rescue standby committed 4K: `swap-mint
  asked=2160p top=2160p raw=3840x1600 kind=master http=200`, `swap-handoff 3840x2160 instances=5
  allowStandby=true`, `standby firstFrame resolved=2160p target=2160p size=(3840,1600)`, `swap
  trigger=watchdog ... blackout_ms=0 pos_drift_ms=3500 ... outcome=committed`; quality rail log
  `qualitymenu present=[480,720,1080,2160] vidfast=true cur=2160 active=2160 labels=[Auto ?
  2160p (4K), 2160p (4K), 1080p ? playing 2160p (4K), 720p ? playing 2160p (4K), 480p ? playing
  2160p (4K)]` -> 4K row present/active (driver's own later Auto/2160 key sequence caused test
  menu churn). (d) TV left Home main YOU (home profile=main kids=false cap=none; app
  lastUpdateTime 22:17:05 local with final build; emulator-5554 clean Home main with same final APK
  lastUpdateTime 03:26:47 UTC). Playing 12 Angry Men/Spider-Man added history/Continue
  ('BECAUSE YOU WATCHED SPIDER-MAN: BRAND NEW DAY'); no pm clear on TV. Older 300 s 4K TV
  verifier soak not run. No deploy; subtitles untouched/parked.

### 2026-12-16 - Series per-episode quality tiles + show-wide concurrent prefetch + best-quality playback + picker fix

- From S3E4 bug fix (user directive: best quality, per-episode check marks, concurrent all episodes/seasons, fixed picker):
  - Series Detail removes the single top quality pill row; every episode tile shows small 720/1080/4K badges with an amber spinner while checking, then check marks for proven rungs. New `EpisodeQuality.kt` + `EpisodeQualityPolicyTest.kt` (10 tests).
  - `VidfastDirect.kt`: 3-slot parked WebView pool (MAX_SLOTS=3), per-slot resolveAttempt; ignores stale playlist before new page starts.
  - `VidfastMintCache.kt`: 3-worker concurrent priority queue; all seasons/episodes queued on Detail, visible season prioritized (`preferSeason`), user/play requests preempt warm jobs, dedupe by episode, 160-entry LRU, zero-rung probes rejected, `cancelAllExcept`; show prefetch skips segment cache.
  - `startTvEpisode` in `MainActivity.kt`: promotes/awaits the tapped episode's own mint with spinner; builds fresh PlayRequest with vidfast-direct candidate first, engine cached sources next, vixsrc fallback last; no stale E1 state; default/Auto targets best device-decodable rung.
  - Player quality picker rewritten (`QualityMenuPolicy.rows` + `rebuildQualityChoices`): actual ladder/parsed master/tracks + proven `vidfastTopRung` only; 1080p and 4K vidfast source-switch rows both appear when missing/proven and device-capable; saved/current pin never inserted as fake row; `applyQuality(null)` clears to device ceiling. Auto/default opens best quality; explicit lower pin respected.
  - Watchdog/fallback bounded: `failedVidfastHeights`, busy guard before UI reset, duplicate fallback skip, watchdog stops on failed target/already vidfast/in-flight switch; settle FAILED suppressed while source switch pending.
  - Emulator evidence (emulator-5554 only; TV untouched): concurrent prefetch 3 slots (`from-prefetch-check-20261216-075844`, 0 failed/top0 in 40s; spinners screenshot `s3_switch_2s.png`; checked tiles screenshot `from-episode-prefetch-20261216-074422/05-detail_4s_spinners.png`); final real-flow S3E4 (`from-final-e4-20261216-082059`): `premint done ... ep=3/4 top=2160p rungs=2160/1080/720/480 dt=11652ms`, `play tap ... tvBest=1 vidfast=2160p`, `player attempt=0 backend=vidfast-direct ... rend=1920x1080` (emulator software cap; TV deviceCap=2160), menu `[Auto ? 1080p, 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps)]`, screenshot `e4_playing_later.png`. Movie regression Bad Day manual real flow now `rend=1920x1080` (was 720p).
  - Reports: `design/polish-2026-12-16-episode-quality.md`, `design/visual-proof-2026-12-16-episode-quality.md` (both validate PASS). No deploy; TV AFTMM untouched (TV hardware 4K decode of this build remains the next sign-off pass).
- Correction (same day, user caught inconsistent screenshot): tile ? marks now require BOTH source top and deviceCap (EpisodeQuality.deviceCapRung); 1080p-capped emulator shows ?720/?1080 with 4K dim, plays vidfast-direct 1080p, picker lists Auto/1080p/720p/480p only (run `from-consistent-fix-20261216-084616`); 4K TV path (deviceCap=2160) still needs TV hardware verification; no TV touch yet. Tests now 11 pass; reports updated and revalidated.
- TV hardware verification (2026-12-16, user handed TV over): installed final APK on AFTMM with `adb install -r` (no pm clear; data preserved), real Search From -> Detail -> Season 3 -> Episode 4. TV show-wide 3-slot prefetch initially hit 25s page budget (ep1/2..1/4 timed out to vixsrc 720); raised show-prefetch timeout to 60s (`VidfastMintCache`), re-verified: 3 concurrent show mints done ~37s each, S1 tiles show `?720 ?1080 ?4K` (`qa/runs/tv-from4k-final-20261216-105112/01-s1-tiles.png`), S3 tiles spinner/dim while checking (`02-s3-spinners.png`). TV S3E4: `premint done ep=3/4 top=2160p rungs=2160/1080/720/480 dt=14078ms`, `play tap ... tvBest=1 vidfast=2160p`, `player attempt=0 backend=vidfast-direct state=3 pos>0 rend=3840x2160`; TV menu `present=[2160,1080,720,480] ... labels=[Auto ? 2160p (4K), 2160p (4K) AVC (15879 kbps), 1080p, 720p, 480p]`; screenshots `04-playing-4k.png` (PLAYING 2160P (4K) VIDFAST-DIRECT BUF HEALTHY) and `05-quality-menu-4k.png`. Earlier run on ~5 Mbps link opened 4K and rebuffered once after 17s; final run buffered healthy through 25s. Emulator corrected tiles/menu verified `from-consistent-fix-20261216-084616` (?720/?1080, 4K dim, 1080p play + picker). TV left Home main at 10:53:39 (`home profile=main`), no pm clear, app final lastUpdateTime 10:44:15 local. Reports updated/validated (polish + visual-proof).

