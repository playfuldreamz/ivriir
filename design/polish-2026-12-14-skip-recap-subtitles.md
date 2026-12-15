# Polish report — Ivriir Skip Recap + subtitle/audio depth (G5)

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — Player screen: Skip Recap popup/OK action, SUBTITLES and AUDIO menus,
  side-loaded subtitle retention across source switches
- Viewport(s): 1920×1080 (Fire TV layout; emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator (`emulator-5554`)
- Persisted state or fixture: main profile; Only Murders in the Building S3E1 (tmdb 107113)
  played via Search → Detail → Season 3 → PLAY and via QA `startAt` diagnostics for mid-window
  checks; IntroDB recap `0–55000`, intro `369707–415124`, outro `2185030–2244260`
- Workflow: Polish Your Product — five passes, in order (break-ui → fix-layout-shift →
  mobile-native → review-animations → emil-design-eng)
- Related evidence: `qa/runs/g5-search.png`, `qa/runs/g5-detail-s3.png`,
  `qa/runs/g5-recap-popup.png`, `qa/runs/g5-recap-after-skip.png`,
  `qa/runs/g5-player-intro.png`, `qa/runs/g5-player-after-intro.png`, `qa/runs/g5-next-card.png`,
  `qa/runs/g5-subs-menu-final.png`, `qa/runs/g5-subs-menu.png`,
  `qa/runs/g5-player-subs-off.png`, `qa/runs/g5-player-subs-on.png`,
  `qa/runs/g5-audio-menu-vixsrc.png`, `qa/runs/g5-osd-pill-focus.png`;
  `design/visual-proof-2026-12-14-skip-recap-subtitles.md`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad surface); **motion** — no new
  animation (popup/menu show-hide is instant, same as Skip Intro).

## 1. Break UI — worst-case data

- Worst case in the Skip popup is the label switch between `SKIP RECAP` and `SKIP INTRO` at the
  same bottom-right anchor; both are 10-char mono labels in the same bordered box, so the box does
  not resize or jump. Missing/overlapping segments: recap wins when both windows overlap; no
  segment means no popup (measured GoT 1399 S2E1 and Breaking Bad 1396 S3E1 both `recap=-`).
- Worst case in the SUBTITLES menu is a source with many tracks + long labels: vixsrc-direct S3E1
  exposes 4 in-manifest tracks (Italian [Forced], Italian, English, English [CC]) plus the engine's
  side-loaded English = 5 rows + Off; rows sit in a 300 dp-wide panel with `heightIn(max = 240.dp)`
  scrolling list, labels ellipsize? (single-line `SgLabel` in `OnVideoMenuRow`) — all 5 rows +
  Off were visible and legible in `qa/runs/g5-subs-menu-final.png`.
- Audio menu on vidfast-direct has no language metadata: honest `TRACK 1` row instead of a fake
  language.

| Before | After | Why |
|---|---|---|
| IntroDB's `recap` segment was already fetched and parsed by `EngineApi.Intro` but never reached the player; only Skip Intro and the credits card existed | `recapSeg` loaded per episode, passed to the native player; a measured `recapActive` window shows the same screen popup labelled `SKIP RECAP` (OK hint when the OSD is hidden); OK on the video skips to `recap.endMs + 300` (`skip-recap to=…` log); recap checked before intro | parity with top apps' "Skip Recap" button; reuses the measured-window rule (no invented timings) |
| Subtitle labels were raw `Track N (xx)` or `label (xx)` with duplicate bare `ENGLISH`; accessibility roles in the manifest were not surfaced; menu always opened on row 0 | Labels built from the source track: language display name + source label when it adds info + tags from source role/selection flags (`AD`, `SDH`, `CC`, `FORCED`, `COMMENTARY`, `DUB`, `DEFAULT`); menu opens on the selected track (or Off); menu open/select/off logged with the raw source inventory | makes the list match the source and lets SDH/CC/AD tracks be named, not hidden |
| An automatic source switch rebuilt the standby MediaItem with `emptyList()` subtitles, so after vixsrc 720p → vidfast 1080p the text tracks vanished (`subsmenu n=0 on=false tracks=[]`) and subtitles turned OFF silently | `mediaItemFor` passes `request.subtitles`, so the side-loaded subtitle configuration survives the switch (`subsmenu n=1 on=true menu=[ENGLISH]` on vidfast-direct) | subtitles must not disappear when the player swaps to a better source |
| The SKIP popup shared the bottom-right corner with the open menu panel and overlapped it | popup hides while a menu is open (OK selects menu rows then, not skip) | no overlapping panels; OK semantics stay consistent |

## 2. Layout shift

- Skip popup: same anchor and padding as before (`BottomEnd`, bottom 176 dp with OSD / 28 dp without);
  label swap does not change the box height; it is simply omitted while `menu != null`.
- Subtitle/audio menu: unchanged panel geometry; longer labels are single-line rows in the existing
  scrollable `LazyColumn` (max 240 dp) — 5 rows + Off fit; audio menu has one row.
- No playback layout changes; OSD transport row (`SUBTITLES ON`, `AUDIO EN/DEFAULT`) is unchanged
  apart from reflecting real state.

## 3. Mobile native

- Not applicable: Android TV / D-pad surface. Verified key paths: OK on video while popup visible
  skips (recap first, then intro), OK when OSD active selects transport pills, RIGHT ×3 reaches
  SUBTITLES and RIGHT ×4 reaches AUDIO, UP/DOWN moves menu rows, ENTER selects (including `Off`),
  BACK closes menus. The OSD auto-hides after inactivity, so menu keys were exercised inside the
  active window.

## 4. Motion review

- No new animation: popup and menu appear/disappear instantly as before. Motion search: n/a — no
  motion added.

## 5. Design engineering details

- `MainActivity.kt`:
  - `PlayerScreen`: new `recapSeg` state from `EngineApi.intro(...).recap`; intro log now includes
    `recap=start-end`; passes `recap = recapSeg` into the native player.
  - Native player: `recap` param; `recapActive = recap != null && position in [start, end)`;
    one-shot `LaunchedEffect(recapActive)` log `recap active pos=… window=…`; OK handler branch
    before intro (`skip-recap to=…` + `exoPlayer.seekTo(endMs + 300)`); screen popup label
    `if (recapActive) "SKIP RECAP" else "SKIP INTRO"` and only when `menu == null`.
  - Track helpers: `trackLanguageName` (Locale display language, uppercased), `trackTags`
    (C.ROLE_FLAG_DESCRIBES_VIDEO→AD, TRANSCRIBES_DIALOG/DESCRIBES_MUSIC_AND_SOUND→SDH,
    CAPTION→CC, FORCED/SIGN→FORCED, COMMENTARY, DUB, SELECTION_FLAG_DEFAULT→DEFAULT),
    `trackLabel`, `describeTracks`.
  - `openSubtitleMenu`/`openAudioMenu`: use `trackLabel`, log `subsmenu n=… on=… menu=[…] tracks=[…]`
    and `audiomenu n=… menu=[…] tracks=[…]`, initial `menuIndex` on selected row (Off when none).
  - `applySubtitle` logs `subs select label=… group=… track=…` / `subs off`; `applyAudio` logs
    `audio select label=…`.
  - Standby source switch: `mediaItemFor = { c -> buildMediaItem(c.url, request.subtitles, c.mimeType) }`.
- No engine change; no new dependencies; `assembleRelease` green.

## Evidence

- User path driven: Search "only murders in the building" → first result Detail → DOWN season
  selector → OK season grid → RIGHT×2 → S3 → OK → PLAY S3 E1 → recap popup → OK (skip recap);
  plus QA `startAt` launches for intro window (`380500`/`380000`), outro window (`2184000`) and
  recap window (`1`), and the 720p→1080p source-switch scenario (`368500`).
- Persisted state seeded: main profile, existing Continue Watching for S3E1 (used by the flow);
  intro segments fetched live by the app (`intro tmdb=107113 s3e1 …`).
- Screenshots inspected and presented: `qa/runs/g5-search.png`, `qa/runs/g5-detail-s3.png`,
  `qa/runs/g5-recap-popup.png`, `qa/runs/g5-recap-after-skip.png`,
  `qa/runs/g5-player-intro.png`, `qa/runs/g5-player-after-intro.png`, `qa/runs/g5-next-card.png`,
  `qa/runs/g5-subs-menu-final.png`, `qa/runs/g5-subs-menu.png`,
  `qa/runs/g5-player-subs-off.png`, `qa/runs/g5-player-subs-on.png`,
  `qa/runs/g5-audio-menu-vixsrc.png`, `qa/runs/g5-osd-pill-focus.png`.
- Runtime evidence: logcat `intro tmdb=107113 s3e1 intro=369707-415124 recap=0-55000
  outro=2185030-2244260 src=engine`, `recap active pos=0ms window=0-55000ms`,
  `skip-recap to=55300ms`, `skip-intro to=415424ms`, `credits start pos=2185486ms …`,
  `subsmenu n=5 on=true menu=[ITALIAN [FORCED], ITALIAN, ENGLISH, ENGLISH [CC], ENGLISH · DEFAULT]`,
  `subs off`, `subs select label=ENGLISH group=7 track=0`, `subsmenu n=1 on=true menu=[ENGLISH]`
  after switch to vidfast-direct, `audiomenu n=1 menu=[TRACK 1]` with `lang=- label=- role=0`;
  0 FATAL EXCEPTION. Engine probes: `/v1/intro` and `/v1/play` subtitle payload (1 English VTT).
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` and
  `memory/Ivriir/current-state.md`.
- Build: `assembleRelease` green; installed on emulator-5554; reports validated clean.
- No new visual direction: Skip Recap reuses the existing SKIP INTRO popup/anchor/border; menu
  labels reuse the existing menu panel and mono label voice; research recorded below.

## Research

Live references inspected 2026-12-14 (also recorded in the session memory `## Research` table):

| # | Source | URL | Saw | Adopt / reject |
|---|---|---|---|---|
| 1 | Mashable — Now you can skip the opening credits while watching Netflix | https://mashable.com/article/netflix-skip-intro-button | Netflix's "Skip recap" is folded into the same prompt as "Skip Intro"; auto-skips recaps after several consecutive episodes on desktop | Adopt: one contextual popup that reads SKIP RECAP during the measured recap window and SKIP INTRO during the intro window; manual only. Reject: automatic skipping by default |
| 2 | Apple Support — Turn on closed captions and SDH on Apple TV 4K | https://support.apple.com/guide/tv/turn-on-closed-captions-sdh-apple-tv-4k-atvb1d61ca06/tvos | CC/SDH indicators when browsing; a Closed Captions and SDH setting; "Not all videos include closed captions"; caption style customisation | Adopt: name CC/SDH in the subtitle menu from source metadata/tags and keep an explicit Off. Reject: full caption-style editor (system-level) and implying every title has CC |
| 3 | W3C WAI — Making Audio and Video Media Accessible (outside product category: accessibility standard) | https://www.w3.org/WAI/media/av/ | Captions for Deaf and hard-of-hearing viewers; audio description for blind and low-vision viewers; the media player must support accessibility features | Adopt: surface source-declared AD/SDH/CC roles and never hide accessibility tracks; report absence as a source-bound gap. Reject: transcripts / sign language (no data path) |
| 4 | Streaming Video Pause — Netflix keyboard shortcuts | https://streamingvideopause.com/blog/netflix-keyboard-shortcuts | Skip Intro / Skip Recap overlay is visible only during the intro/recap window; outside the window the skip action does nothing | Adopt: skip actions exist only inside measured IntroDB windows (no invented windows). Reject: keyboard shortcuts (TV remote uses OK) |

Anti-reuse call: the SKIP RECAP popup reuses Ivriir's own SKIP INTRO box (same signal border,
bottom-right anchor, mono label) and the subtitle/audio lists reuse the existing over-video menu
panel; no other design-chooser app's world, palette, type pairing or card recipe was reused.
