# Visual proof — Ivriir Skip Recap + subtitle/audio depth (G5)

- Date: 2026-12-14 (host; emulator clock 2026-12-15 03:04–03:35)
- Harness/driver: adb (`emulator-5554`) + app D-pad flow + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no URL)
- User viewport: 1920×1080, Fire TV layout
- Persisted state seeded: main profile; Only Murders in the Building S3E1 (tmdb 107113) opened
  through real Search → Detail → season grid → S3 → PLAY once, and via the app's QA deep-link
  extras (`--ei tmdb 107113 --es type tv --ei season 3 --ei episode 1 --ei startAt N`) for
  mid-window diagnostics (logged `diag deeplink launch`)
- Runtime driver: adb input/screencap/logcat (Chrome DevTools does not apply to a native app)

## Acceptance path

> From **Search**, click Only Murders in the Building, switch Season to **S3**, click **PLAY S3 E1**
> during the "Previously On…" recap: expect a **SKIP RECAP** popup and OK jumping past the recap
> (`0:00` → `0:55`). In the intro window expect **SKIP INTRO** and OK jumping past the intro.
> At the credits expect the **UP NEXT - S3 E2** card. Open the OSD → **SUBTITLES** and expect a
> language list that matches the tracks the source exposes plus **Off**; selecting Off/English
> works and survives an automatic 720p → 1080p source switch. Open **AUDIO** and expect the
> source's audio tracks with declared language/tags (or an honest `TRACK 1` when the manifest
> declares none).

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Real flow: Search "only murders in the building" | 1920×1080 | 12 results, series (2021) first | `qa/runs/g5-search.png` | PASS |
| 2 | Real flow: Detail S3 selected | 1920×1080 | `SEASON 3`, `PLAY S3 E1`, 10 episodes with stills/overviews | `qa/runs/g5-detail-s3.png` | PASS |
| 3 | Recap playing (final build) | 1920×1080 | "Previously On…" with `SKIP RECAP` + `OK` popup bottom-right | `qa/runs/g5-recap-popup.png` | PASS |
| 4 | After OK on SKIP RECAP (final build) | 1920×1080 | OSD shows `1:14`, episode content playing, subtitles visible, no SKIP RECAP popup | `qa/runs/g5-recap-after-skip.png` | PASS |
| 5 | Intro playing (final build) | 1920×1080 | `SKIP INTRO` popup, OSD shows `6:20`, `SUBTITLES ON`, `AUDIO EN` | `qa/runs/g5-player-intro.png` | PASS |
| 6 | After OK on SKIP INTRO (final build) | 1920×1080 | `6:55` (intro ended at 415 124 ms), no skip popup, playing | `qa/runs/g5-player-after-intro.png` | PASS |
| 7 | Credits-time next episode (final build) | 1920×1080 | Bottom card `UP NEXT - S3 E2`, `credits are rolling - OK = next episode - BACK = keep watching`, `PLAY NOW` | `qa/runs/g5-next-card.png` | PASS |
| 8 | Subtitles menu, vixsrc-direct (final build) | 1920×1080 | Five source tracks + Off: `ITALIAN [FORCED]`, `ITALIAN`, `ENGLISH`, `ENGLISH [CC]`, `ENGLISH · DEFAULT` (selected), `Off`; skip popup hidden while menu open | `qa/runs/g5-subs-menu-final.png` | PASS |
| 9 | Subtitles menu after auto switch to vidfast-direct | 1920×1080 | One row `ENGLISH` (selected) + `Off`; pill `SUBTITLES ON` (side-loaded English survives the source switch) | `qa/runs/g5-subs-menu.png` | PASS |
| 10 | Subtitle Off selected | 1920×1080 | Pill `SUBTITLES` (no ON), no subtitle text, menu closed | `qa/runs/g5-player-subs-off.png` | PASS |
| 11 | English selected again | 1920×1080 | Pill `SUBTITLES ON`, no menu | `qa/runs/g5-player-subs-on.png` | PASS |
| 12 | Audio menu (final build, vidfast-direct) | 1920×1080 | `AUDIO` panel with one row `TRACK 1` (selected); pill `AUDIO DEFAULT` — manifest declares no language/label/role | `qa/runs/g5-audio-menu-vixsrc.png` | PASS |
| 13 | OSD pill focus | 1920×1080 | `SUBTITLES` pill focused (signal fill) above transport row | `qa/runs/g5-osd-pill-focus.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Engine `/v1/intro` for 107113 s3e1 | n/a (engine probe, no console) | HTTP 200 | `intro=369707-415124 recap=0-55000 outro=2185030-2244260 src=introdb`; also GoT 1399 s2e1 `recap=-` (no invented window) | PASS |
| 2 | Real-flow PLAY S3 E1 | logcat: `intro tmdb=107113 s3e1 intro=369707-415124 recap=0-55000 outro=2185030-2244260 src=engine`, `recap active pos=0ms window=0-55000ms` | vidfast-direct 1920×1040 | "Previously On…" + `SKIP RECAP / OK` popup; OK → `skip-recap to=55300ms`; pos advanced 73865 → 74880 past 55 300 ms | PASS |
| 3 | Final build: recap popup + OK | logcat: `recap active pos=0ms window=0-55000ms`, `skip-recap to=55300ms`; 1 s later `player attempt=0 backend=vixsrc-direct state=3 pwr=true pos=55317` | vixsrc-direct 1280×720 | popup shown then gone; playback at `1:14` | PASS |
| 4 | Final build: intro popup + OK | logcat: `intro tmdb=107113 s3e1 …`; OK → `skip-intro to=415424ms`; `player attempt=0 … pos=415424` | vixsrc-direct 1280×720 | `SKIP INTRO` shown at `6:20`, gone at `6:55` | PASS |
| 5 | Final build: Next Episode card | logcat: `credits start pos=2185486ms outro=2185030-2244260ms` | vidfast-direct 1920×1040 | `UP NEXT - S3 E2` card + `PLAY NOW` rendered at outro start | PASS |
| 6 | Final build: subtitles menu on vixsrc-direct | logcat: `subsmenu n=5 on=true menu=[ITALIAN [FORCED], ITALIAN, ENGLISH, ENGLISH [CC], ENGLISH · DEFAULT] tracks=[{g=3 i=0 lang=forced-ita label=Italian [Forced] role=0 selFlags=0 sel=false}, {g=4 i=0 lang=it label=Italian …}, {g=5 i=0 lang=en label=English …}, {g=6 i=0 lang=en label=English [CC] …}, {g=7 i=0 lang=en label=English role=0 selFlags=1 sel=true}]` | vixsrc-direct master (HLS) + engine side-loaded `en/English/text/vtt` | menu rows equal the 5 tracks + Off; selecting Off → `subs off` | PASS |
| 7 | After automatic 720p → 1080p switch | logcat (build with the `mediaItemFor` fix): `player attempt=1 backend=vidfast-direct … rend=1920x1040`, `subsmenu n=1 on=true menu=[ENGLISH] tracks=[{g=2 i=0 lang=en label=English role=0 selFlags=1 sel=true}]` | vidfast-direct 1920×1040 | one side-loaded English track + Off; pill `SUBTITLES ON` (before the fix this logged `subsmenu n=0 on=false menu=[] tracks=[]`) | PASS |
| 8 | Subtitle on/off | logcat: `subs off`; reopen → UP → OK → `subs select label=ENGLISH group=2 track=0` | none | pill toggles `SUBTITLES` ↔ `SUBTITLES ON`; subtitle text visible when on, gone when off | PASS |
| 9 | Audio menu on vidfast-direct | logcat: `audiomenu n=1 menu=[TRACK 1] tracks=[{g=1 i=0 lang=- label=- role=0 selFlags=0 sel=true}]` | vidfast-direct HLS | one audio row `TRACK 1`, pill `AUDIO DEFAULT`; on vixsrc-direct the pill showed `AUDIO EN` (source declares `en`) | PASS |
| 10 | Engine `/v1/play` subtitle payload | n/a (engine probe, no console) | HTTP 200 | 107113 s3e1: `subtitles count=1: en/English/text/vtt …/api/subtitles/tv/107113/3/1/en`; 1399 s1e1 also count=1 (English only) | PASS |
| 11 | Errors | logcat: 0 FATAL EXCEPTION across the runs | n/a (no network call for this row) | 0 incidents observed | PASS |

## What I saw

- Entry: Only Murders S3E1 played via vixsrc-direct 720p then auto-switched to vidfast-direct 1080p.
  The recap segment starts at 0 ms; the screen showed "Previously On…" with the signal-bordered
  `SKIP RECAP / OK` popup at the lower right (same anatomy as SKIP INTRO). Pressing OK while the
  OSD was closed sought to 55 300 ms: the popup disappeared and the episode resumed at `1:14` with
  the English subtitle visible.
- Result: SKIP RECAP appeared during "Previously On…" and OK jumped from `0:00` to `1:14`; SKIP
  INTRO, the `UP NEXT - S3 E2` card and the subtitle/audio menus all rendered and acted on the
  expected tracks.
- Skip Intro regression: at `6:20` the same popup read `SKIP INTRO`; OK logged
  `skip-intro to=415424ms` and the player jumped to `6:55` (intro window `369707–415124`). Next
  Episode regression: at outro start (`2185030`) the `UP NEXT - S3 E2` card appeared with the
  `PLAY NOW` action and the rolling-credits hint.
- Subtitles: on vixsrc-direct the SUBTITLES menu listed exactly the five text tracks the stream
  exposed, in order — `ITALIAN [FORCED]`, `ITALIAN`, `ENGLISH`, `ENGLISH [CC]` (both in-manifest
  English/Italian tracks) and `ENGLISH · DEFAULT` (the engine's side-loaded English VTT, selected
  and flagged default) — plus `Off`. With the menu open the skip popup is hidden (it used to share
  the bottom-right corner with the menu panel). Choosing `Off` turned the pill to `SUBTITLES` and
  removed the subtitle; choosing English turned it back to `SUBTITLES ON`.
- After the automatic 1080p source switch (vidfast-direct) the subtitle menu still lists the
  side-loaded `ENGLISH` track (log `subsmenu n=1 on=true`), so subtitles no longer vanish on a
  source switch. The vidfast-direct manifest itself exposes no text tracks and a single audio track
  with no language/label/role metadata, so the AUDIO menu honestly shows `TRACK 1` and the pill
  says `AUDIO DEFAULT`; on vixsrc-direct the pill showed `AUDIO EN`.
- Mobile/dark: dark C — Signal Guide; over-video popup and menus only; no palette or type change.
- Console/network: 0 FATAL EXCEPTION.
- Defects found during the pass: (1) the standby source switch built the new MediaItem with
  `emptyList()` subtitles, so an automatic switch dropped every text track (`subsmenu n=0 on=false
  tracks=[]` after switching to vidfast-direct) — fixed by passing `request.subtitles`; (2) the
  subtitle labels were raw `Track N (xx)` / duplicated bare `ENGLISH`, and accessibility roles
  were not surfaced — fixed with language names, source labels and AD/SDH/CC/FORCED/COMMENTARY/
  DUB/DEFAULT tags from the source's role/selection flags; (3) the SKIP popup overlapped the open
  menu panel — now hidden while a menu is open.

## Fixes made

- `MainActivity.kt` (PlayerScreen): loads `recap` from the existing `/v1/intro` payload
  (`recapSeg`), logs `recap=…` in the intro line, passes `recap` to the native player; `recapActive`
  window + one-shot `recap active pos=…` log; OK-on-video skips recap first (`skip-recap to=end+300`
  log + seek), then intro as before; screen popup shows `SKIP RECAP` / `SKIP INTRO` with `OK` hint
  when the OSD is hidden; popup hidden while a menu is open.
- `MainActivity.kt` (menu): `trackLanguageName`, `trackTags`, `trackLabel`, `describeTracks`
  helpers; `openSubtitleMenu` / `openAudioMenu` build labels from the live source tracks, log
  `subsmenu … tracks=[…]` / `audiomenu … tracks=[…]`, and open on the active track (or Off);
  `applySubtitle` / `applyAudio` log `subs select/off`, `audio select`; standby source switch
  (`mediaItemFor`) keeps `request.subtitles`.
- No engine change was needed (IntroDB recap and `/v1/play` subtitles were already returned).
- Reports: `design/polish-2026-12-14-skip-recap-subtitles.md`,
  `design/visual-proof-2026-12-14-skip-recap-subtitles.md`.

## Evidence to present

- `qa/runs/g5-recap-popup.png` — SKIP RECAP popup during "Previously On…".
- `qa/runs/g5-recap-after-skip.png` — after OK, episode at 1:14 past the recap.
- `qa/runs/g5-player-intro.png` — SKIP INTRO popup at 6:20.
- `qa/runs/g5-player-after-intro.png` — after OK, 6:55 past the intro.
- `qa/runs/g5-next-card.png` — UP NEXT - S3 E2 card at credits.
- `qa/runs/g5-subs-menu-final.png` — five source subtitle tracks + Off.
- `qa/runs/g5-subs-menu.png` — after auto switch to vidfast-direct: ENGLISH + Off.
- `qa/runs/g5-player-subs-off.png` / `qa/runs/g5-player-subs-on.png` — subtitle off/on.
- `qa/runs/g5-audio-menu-vixsrc.png` — audio menu (`TRACK 1`) on vidfast-direct.

## Remaining gaps

- Verified on `emulator-5554` only; no Fire TV pass for G5.
- **Source-bound accessibility gaps (measured):** the engine exposes only ONE side-loaded subtitle
  (`en`, vidrift VTT) for every title, so other languages exist only when the HLS master carries
  them (vixsrc-direct did: Italian [Forced], Italian, English, English [CC]; vidfast-direct carried
  none). No measured source declared an audio-description track or SDH role flags (`role=0`,
  single audio track); the source's own `[CC]`/`[Forced]` label text is shown as-is. AD/SDH tags
  are implemented and will render only if a source declares
  `ROLE_FLAG_DESCRIBES_VIDEO` / `ROLE_FLAG_TRANSCRIBES_DIALOG` / `ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND`.
  vidfast-direct declares no audio language at all (`TRACK 1`); vixsrc-direct declares `en`.
- The user's subtitle on/off choice is not re-applied across an automatic source switch (the
  adopted standby player starts from its default selection; side-loaded English is default).
- Screenshots `qa/runs/g5-subs-menu.png`, `qa/runs/g5-player-subs-off.png`,
  `qa/runs/g5-player-subs-on.png` were captured on the build with the `mediaItemFor` fix before the
  final label-tag / popup-overlap polish; the final build re-verified the labels
  (`qa/runs/g5-subs-menu-final.png`) and `subs off` via logcat.
- Skip recap skipped from the start of the recap window to `end + 300 ms`; if IntroDB has no recap
  segment for an episode nothing is shown (e.g. GoT 1399 S2E1 answered `recap=-`).
- QA deep-link launches (`startAt`) were used for mid-window intro/outro diagnostics; the recap
  popup/OK was also verified through the real Search → Detail → season grid → PLAY flow.
- The subtitle sync/timing pipeline researched separately in `plans/10-subtitle-sync.md`
  (another session) is out of scope here.
