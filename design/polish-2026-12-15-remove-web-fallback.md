# Polish report - remove dead 7movies WebView fallback, native error panel

- Date: 2026-12-15
- Repo / route(s): `Ivriir/` - Player failure states (zero-candidate, all-native-attempts-failed), Detail autoStart guard, Search play guard
- Viewport(s): 1920x1080 Fire TV layout (960x540 dp, density 2.0)
- Theme(s): dark (C - Signal Guide, locked `ivriir-player` study)
- Device: Android TV emulator (`emulator-5554`, Android 9 / API 28, software decode)
- Persisted state or fixture: fresh app data (`pm clear`); zero-candidate via `--ei tmdb 680 --es type movie` diagnostic; native failure via unreachable `--es hls https://127.0.0.1:1/nope.m3u8 --es title "FAIL TEST"`; autoStart race via `--ei tmdb 259166 --es type tv --ei detail 1 --ei startAt 1000`; normal flow Search "game of thrones" -> Detail 1399 -> PLAY
- Workflow: Polish Your Product - five passes in order (break-ui -> fix-layout-shift -> mobile-native -> review-animations -> emil-design-eng)
- Related evidence: `design/visual-proof-2026-12-15-remove-web-fallback.md`; screenshots `qa/runs/g8-01-error-empty.png`, `qa/runs/g8-02-error-native-failed.png`, `qa/runs/g8-03-detail-autostart-guard.png`, `qa/runs/g8-04-normal-player-osd.png`; XML `qa/runs/g8-01-error-empty.xml`, `qa/runs/g8-02-error-native-failed.xml`

## Verdict

- Ready for emulator sign-off; no P0/P1 on the removed fallback and new dead-end states. The dead
  7movies WebView is no longer reachable from any Player request state.
- Passes not applicable: none skipped. Motion has no new animation. "Mobile native" is read as
  10-foot TV remote ergonomics (BACK returns Home, no touch/zoom).

## 1. Break UI - worst-case data

- Demo data / worst-case toggle path: zero native candidates with fallback engine options still
  present (`tmdb 680` diagnostic: options=2, candidates=0); all native attempts fail plus rescue
  paths (unreachable HLS URL, default 4K preference asks vidfast rescue, times out 20 s); series
  Detail autoStart (Continue Watching resume shape) for uncached title 259166; long title
  "FAIL TEST" and long technical reason line (4K unavailable ... 20000ms ...); normal over-video
  OSD on Game of Thrones S1 E1 1080p.
- Cases exercised: no candidate, all attempts failed, Detail resume race with no source, long
  reason text, BACK from error panel, normal native playback.
- Fixes:

| Before | After | Why |
|---|---|---|
| Zero-candidate PlayerScreen immediately loaded dead 7movies watch page in a WebView (`boot http 403`), with a top strip and no way to retry native | Centered Signal Guide card: amber PLAYBACK UNAVAILABLE, title, kind, green reason, BACK = HOME (`qa/runs/g8-01-error-empty.png`) | Dead site gave a blank/broken page; an honest state tells the user what happened and how to leave |
| Native failure cascade set `fallbackToWeb = true` and opened the same dead WebView | Same error panel with failure reason; NativePlayer is removed from composition; BACK -> Home (`qa/runs/g8-02-error-native-failed.png`) | No code path should route to a known-dead fallback |
| Detail autoStart (resume/race) called onPlay with candidates empty when only non-native options existed, creating a zero-candidate Player | Detail stays on screen with RESOLVING SOURCE + ENGINE: NO PLAYABLE SOURCE, logs `play unavailable ... no native candidate`, never `nav play` (`qa/runs/g8-03-detail-autostart-guard.png`) | Resume should fail where context and BACK live, not jump into a dead player |
| Strings said "native failed (...) - fallback player" / "4K unavailable (...) - fallback player" | `playback failed (<msg>)` / `4K unavailable (<detail>)`; added PLAYBACK UNAVAILABLE | Wording must not promise a fallback that no longer exists |

## 2. Layout shift

- Shifts checked on load and after input: error panel is a static centered card inside a padded full
  screen; no focus/transform; OSD playback regression unchanged (qa/runs/g8-04-normal-player-osd.png).
- Before/after evidence per fix: qa/runs/g8-01-error-empty.png (26705 bytes, 1920x1080) panel card width
  405 px centered; qa/runs/g8-02-error-native-failed.png long reason fits one line within 860 dp max width
  (Text upper single line visible, no wrap overlap observed); qa/runs/g8-03 detail layout unchanged from
  normal Detail.
- CLS or measured shift values: native Compose, no browser CLS. Panel uses widthIn(max=860.dp) and
  Text maxLines=2 for title; reason SgLabel maxLines=3; no overlap seen at 1920x1080.

| Before | After | Why |
|---|---|---|
| WebView fallback added a 40 dp top strip above the vendor page; zero-candidate state had `notCachedQueued` status in strip | No strip; single centered panel owns the full screen; no OSD focus surface on error state | Remove vendor chrome and dead controls; one clear state |

## 3. Mobile native

- Inputs do not zoom the page: n/a (Android TV remote; no touch input).
- Safe areas / home indicator / notch respected: n/a; panel has 42 dp outer padding and 30 dp inner
  horizontal padding on 1920x1080; all text within bounds.
- Hover styles gated: n/a; no hover; BACK key exits via App BackHandler. Error panel exposes a
  polite live-region description `Playback unavailable. <title>. <detail>` in uiautomator XML for
  TalkBack.
- Touch targets, scroll locking, keyboard avoidance, sticky hovers: n/a; no interactive controls on
  the panel (BACK = HOME hint communicates the remote action). Native OSD pills/keys unchanged.
- Real-device caveat: emulator software decode only; no decode/WebView-internals/Fire OS lifecycle
  change in this fix (removing a WebView path keeps the native player untouched). TV AFTMM remains
  on gk107 and is not updated.
- Fixes:

| Before | After | Why |
|---|---|---|
| Dead WebView page loaded JavaScript/DOM storage/database, JS enabled, mixed content, vendor iframe; TalkBack had no meaningful state beyond strip text | Removed WebPlayer completely; zero WebView creation on error routes; panel announced via live region + visible text | Fewer moving parts on 1.79 GB TV, no dead network/JS, accessible state |

## 4. Motion review

- Easing: no new motion; error panel is static; existing player OSD/spinner unchanged.
- Duration: unchanged; no animation added.
- Origin: n/a.
- Interruptibility: n/a; state is deterministic from attempts/onError.
- Reduced motion: no movement; static panel.
- Keyboard-initiated actions: not animated.
- Fixes:

| Before | After | Why |
|---|---|---|
| No new animation needed; old WebView could play arbitrary page animations/ads | Static Signal Guide error panel only | Failure state should be calm and readable |

## 5. Design engineering details

- Press / active states: n/a on error panel (no controls; BACK handled by App). Normal player OSD
  unchanged (PAUSE focused state verified in qa/runs/g8-04-normal-player-osd.png).
- Tooltip delays and instant subsequent hovers: n/a.
- Alignment, spacing, optical corrections: panel reuses locked SG.bg/SG.panel/SG.line/SG.ink/amber/
  signal and ST.meta/display/label/micro scale; title uses ST.display with lineHeight ST.display+2;
  subtitle kind line `FILM` or `S1 E1`; reason is green signal in mono uppercase; BACK = HOME hint in
  muted micro.
- Other invisible details: `playbackError` state replaces boolean `fallbackToWeb`;
  `attempts.isEmpty()` shows the panel immediately with `NO PLAYABLE SOURCE`; all native onError
  final branches set `playbackError = status`; Detail start guard logs `play unavailable tmdb=...
  type=... season=... ep=... no native candidate` before any onPlay; Search play guard mirrors it;
  removed client `PlayRequest.embedUrl/watchUrl`, `PlayOption.embedUrl`, `Playback.watchUrl` while
  engine keeps legacy response fields for API compatibility. Engine unchanged, no deploy.

| Before | After | Why |
|---|---|---|
| `WebPlayer(request.watchUrl ?: request.embedUrl)` loaded 7movies watch page with 7movies Referer/Origin | `PlayerErrorPanel(title, subtitle, detail)` with no URL/WebView reference | Task: dead 7movies fallback replace or remove; native-only product |
| Client parsed/forwarded embedUrl/watchUrl through Detail, Search, QA paths and PlayRequest | Removed from PlayRequest and EngineApi PlayOption/Playback; call sites updated | No dead fallback plumbing left in app |

## Evidence

- User path driven: emulator-5554 gk109. Error routes via targeted adb launches (tmdb 680
  zero-candidate, unreachable QA HLS failure, tv 259166 autoStart detail) and normal real flow
  Search -> typed "game of thrones" -> BACK -> DOWN -> OK Detail tmdb 1399 -> OK PLAY -> DOWN OSD.
- Persisted state seeded: fresh app data (`pm clear`) before each route; normal flow also cleared
  before start; app force-stopped and data cleared at end. Quality default 4K preference unset
  triggered vidfast rescue timeout on the QA HLS failure path.
- Screenshots inspected and presented: `qa/runs/g8-01-error-empty.png`,
  `qa/runs/g8-02-error-native-failed.png`, `qa/runs/g8-03-detail-autostart-guard.png`,
  `qa/runs/g8-04-normal-player-osd.png` were opened and inspected; error panel and normal OSD are
  presented inline in the reply.
- Runtime evidence: logcat `IvriirDiag`: `play unavailable tmdb=259166 type=tv season=1 ep=1 no
  native candidate` (no `nav play`), normal flow `player attempt=0 backend=vidfast-direct ...
  state=3 ... rend=1920x1080`; no `FATAL`, no `7movies` lines. uiautomator XML:
  `qa/runs/g8-01-error-empty.xml` (`Playback unavailable. tmdb:680. no playable source`),
  `qa/runs/g8-02-error-native-failed.xml` (`Playback unavailable. FAIL TEST. 4K unavailable (...)`)
  with text PLAYBACK UNAVAILABLE / title / FILM / reason / BACK = HOME; BACK -> Home (`home
  profile=main`, activity com.ivriir.tv/.MainActivity).
- Axe / accessibility: n/a (native TV); panel has `sgLive` content-desc + visible text; TalkBack
  audio not captured.
- Unit / integration / build: Gradle `assembleRelease --no-daemon` exit 0 (gk109); installed on
  emulator-5554; normal PLAY regression verified. No engine changes, no deploy.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` (G8
  checkpoints/closing) and `memory/Ivriir/current-state.md`; visual proof
  `design/visual-proof-2026-12-15-remove-web-fallback.md`.

## Research

Not applicable - no new visual direction, palette, typeface or component recipe: the error panel
reuses the already locked Signal Guide (C) tokens/type from the `ivriir-player` study (same
research recorded for G7). Anti-reuse call: no world/palette/type borrowed from other
`utility/design-chooser/apps/*`; no motion added.
