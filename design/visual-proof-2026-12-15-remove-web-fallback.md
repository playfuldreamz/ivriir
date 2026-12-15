# Visual proof - remove dead 7movies WebView fallback, honest native-only error panel

- Date: 2026-12-15
- Harness/driver: adb (`emulator-5554`, Android 9 / API 28, 1920x1080 density 2.0) + uiautomator XML + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no browser URL)
- User viewport: 1920x1080 Fire TV layout
- Persisted state seeded: fresh app data (`pm clear`) for QA; normal playback regression on main profile after clear; no saved quality override (default 4K ask -> Auto reached after teardown)
- Runtime driver: adb input/screencap/uiautomator/logcat (Chrome DevTools does not apply to a native TV app)

## Acceptance path

> From the zero-candidate player route (no native candidate), click/press BACK and expect to land
> on Home, and expect the screen to show the **PLAYBACK UNAVAILABLE** panel with the title, the
> reason and **BACK = HOME** - never the dead 7movies WebView (the old site boots http 403). From a
> native failure (all native attempts fail), expect the same panel with the failure reason instead
> of any WebView. From a Continue Watching resume/race with no native source, expect Detail to stay
> on screen with an honest error (no Player screen, no `nav play`). From Search click Game of Thrones
> -> click PLAY -> expect the native player OSD as before (no regression).

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Zero-candidate player route (`--ei tmdb 680 --es type movie` diagnostic; engine options non-empty, candidates=0) | 1920x1080 | Centered Signal Guide panel: amber `PLAYBACK UNAVAILABLE`, title `tmdb:680`, `FILM`, green `NO PLAYABLE SOURCE`, `BACK = HOME`; no WebView, no 7movies | `qa/runs/g8-01-error-empty.png` | PASS |
| 2 | Native failure after all native attempts (`--es hls https://127.0.0.1:1/nope.m3u8 --es title "FAIL TEST"` diagnostic) | 1920x1080 | Same panel with `PLAYBACK UNAVAILABLE`, `FAIL TEST`, `FILM`, green failure reason and `BACK = HOME`; no WebView fallback | `qa/runs/g8-02-error-native-failed.png` | PASS |
| 3 | Continue Watching/resume race with no native candidate (`--ei tmdb 259166 --es type tv --ei detail 1 --ei startAt 1000` diagnostic) | 1920x1080 | Detail stays; RESOLVING SOURCE pill + `ENGINE: NO PLAYABLE SOURCE`; log `play unavailable tmdb=259166 ... no native candidate`; no `nav play`; no Player screen/WebView | `qa/runs/g8-03-detail-autostart-guard.png` | PASS |
| 4 | Normal playback regression: Search "game of thrones" -> Detail 1399 -> PLAY -> OSD DOWN (real app flow) | 1920x1080 | Native player OSD: Game of Thrones S1 E1, 0:06, PAUSE focused, six transport pills, `PLAYING . 1080P . VIDFAST-DIRECT . BUF HEALTHY`; no error panel | `qa/runs/g8-04-normal-player-osd.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Zero-candidate error panel | logcat: no FATAL, no 7movies line, no WebViewFactory/chromium player logs | no 7movies.ws request (no WebView); engine `/v1/play?id=680` known candidates=0 options=2 | `qa/runs/g8-01-error-empty.xml`: View content-desc `Playback unavailable. tmdb:680. no playable source`; TextViews PLAYBACK UNAVAILABLE / tmdb:680 / FILM / NO PLAYABLE SOURCE / BACK = HOME; BACK -> `home profile=main` (Home activity resumed) | PASS |
| 2 | Native-failure error panel | logcat: no FATAL, no 7movies line; vidfast rescue timed out at 20 s (`no media request within 20000ms`) | no WebView fallback load | `qa/runs/g8-02-error-native-failed.xml`: panel nodes `Playback unavailable. FAIL TEST. 4K unavailable (no media request within 20000ms (stage=loaded))`; BACK -> Home (`home profile=main` at 11:52:30) | PASS |
| 3 | Detail autoStart guard | logcat `play tap tmdb=259166 type=tv ep=1/1 ...`; `detail vixsrc ... hit=false`; `resolve queued tmdb=259166 season=1 ep=1`; `play unavailable tmdb=259166 type=tv season=1 ep=1 no native candidate`; NO `nav play`; no FATAL | engine playback 259166 options=2 candidates=0 hls=false; no engine resolution arrived in 20 s | `mResumedActivity` stays `com.ivriir.tv/.MainActivity`; screenshot shows Detail with RESOLVING SOURCE + ENGINE: NO PLAYABLE SOURCE and episode shelf; no WebView | PASS |
| 4 | Normal playback regression (gk109) | logcat `play tap tmdb=1399 type=tv ep=1/1 ...`; later `player attempt=0 backend=vidfast-direct ... state=3 ... rend=1920x1080`; no FATAL | vidfast-direct playback via pre-mint; no 7movies fallback | screenshot shows OSD PLAYING with six pills; Detail/Search real flow completed; app force-stopped and data cleared after run | PASS |

## What I saw

- Entry: fresh gk109 on emulator-5554. Three targeted routes exercised the removed fallback
  boundaries: (a) zero-candidate Player route via the app's tmdb diagnostic, (b) native failure
  via an unreachable QA HLS URL, (c) series Detail autoStart (Continue Watching resume shape) on an
  uncached TV title. Then the real Search -> Detail -> PLAY flow on Game of Thrones for regression.
- Result: the dead 7movies WebView never appears. Zero-candidate and failed-native states show a
  centered dark Signal Guide card with amber PLAYBACK UNAVAILABLE, the title/subtitle, a green
  reason line and BACK = HOME; BACK returns to Home. Detail autoStart with no native candidate
  stays on Detail (RESOLVING SOURCE ... ENGINE: NO PLAYABLE SOURCE) and never enters a Player
  screen. Normal Game of Thrones playback shows the unchanged native OSD, first 0:06, PLAYING 1080P
  VIDFAST-DIRECT BUF HEALTHY.
- Console/network: no FATAL or 7movies request in any logcat; the only network on the error routes
  is the normal engine `/v1/play` diagnostic; qaHls failure route has no WebView load. XML confirms
  the panel live-region description `Playback unavailable. ...` for TalkBack.
- Defects found: old PlayerScreen initialised `fallbackToWeb = attempts.isEmpty()` and routed
  zero-candidate requests to `WebPlayer(request.watchUrl ?: request.embedUrl)` (7movies watch page);
  Detail autoStart could call `onPlay` with candidates empty when engine options existed but no
  native candidate survived; NativePlayer error cascade ended in the same dead WebView. Detail/
  Search play also carried unused embedUrl/watchUrl fields for that path.

## Fixes made

- Removed `WebPlayer` composable and all `fallbackToWeb` routing from `MainActivity.kt`; removed
  `embedUrl`/`watchUrl` from `PlayRequest`, `EngineApi.PlayOption` and `EngineApi.Playback` (the
  engine `/v1/play` still emits them as legacy fields for other clients; app ignores them).
- Added `PlayerErrorPanel(title, subtitle, detail)` (locked Signal Guide tokens; `sgLive` polite
  description) shown when `allAttempts` is empty or every native attempt/rescue fails; native
  onError branches now set `playbackError = status` instead of `fallbackToWeb = true`. BACK returns
  to Home via the existing App BackHandler.
- Detail `start()`: when `native == null && candidates.isEmpty()` after resolve/queue/retry, sets
  `error = Str.noPlayableSource()`, `startingPlayback = false`, logs `play unavailable tmdb=... no
  native candidate`, and stays on Detail (never onPlay). Search `play()` has the same guard.
- Strings: `nativeFailed(message)` now `"playback failed ($message)"`, `no4kAvailable(detail)` no
  longer says "fallback player"; added `playbackUnavailable = "PLAYBACK UNAVAILABLE"`.

## Evidence to present

- `qa/runs/g8-01-error-empty.png` - zero-candidate error panel.
- `qa/runs/g8-02-error-native-failed.png` - native-failure error panel.
- `qa/runs/g8-03-detail-autostart-guard.png` - Detail stays with honest error on autoStart race.
- `qa/runs/g8-04-normal-player-osd.png` - normal player OSD regression on gk109.

## Remaining gaps

- Emulator-only (gk109 built and verified on emulator-5554); TV AFTMM remains on gk107 and was not
  updated for this non-playback-path change. Install gk109 on the next TV pass.
- TalkBack spoken wording of the error panel is not audibly captured; the live-region content-desc
  is verified in uiautomator XML.
- The qaHls diagnostic shows the 4K rescue timeout reason (`4K unavailable (no media request within
  20000ms ...)`) because the default quality preference asks for 4K when unset; a generic native
  playback failure displays `playback failed (<msg>)`. Both use the same panel.
- Engine `/v1/play` still returns legacy `watchUrl` (7movies watch page) and `embedUrl` fields for
  API compatibility; the app no longer reads them. No engine deploy was made.
- No unit test covers PlayerErrorPanel (Compose UI); verified by targeted adb routes + uiautomator
  XML + normal-flow regression.
