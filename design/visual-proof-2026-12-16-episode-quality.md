# Visual proof - From series episode quality tiles, best source playback, fixed quality picker

- Date: 2026-12-16
- Harness/driver: adb (`emulator-5554`, Android 9 / API 28, 1920x1080 density 2.0) + uiautomator XML + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no browser URL)
- User viewport: 1920x1080 Fire TV layout
- Persisted state seeded: fresh app data (`pm clear`), default/Auto quality preference, real app Search flow for "From" (TMDB 124364), Season 3 selected
- Runtime driver: adb input keys + screencap + uiautomator dump + logcat (native TV app; Chrome DevTools does not apply)

## Acceptance path

> From Home -> Search, click/type "From", click the From (2022) result to open Detail and expect episode tiles with small 720/1080/4K badges and an amber spinner while checking; click Season 3, then click Episode 4 and expect the spinner on its tile while its own vidfast mint is promoted, then expect playback to start on vidfast-direct at the best decodable rung (1920x1080 on this emulator; 3840x2160 on a 4K TV), not vixsrc; click QUALITY and expect real renditions only (Auto, 1080p, 720p, 480p on emulator; 4K/1080/720/480 plus missing-rung vidfast upgrade rows where proven on TV), never a phantom 2160 tag on a 720-only stream.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Before: From S3E4 old quality picker (Auto pref, vixsrc-only 480/720) | 1920x1080 | Menu shows Auto/720p/480p/2160p vidfast but no 1080p (reproduced bug) | `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png` | PASS (bug reproduced) |
| 2 | After: From Detail Season 3 tiles during checking | 1920x1080 | Each of E01-E05 shows amber spinner + dim 720/1080/4K chips; Season 3 selected; no top quality pill row | `qa/runs/from-prefetch-check-20261216-075844/s3_switch_2s.png` | PASS |
| 3 | After: From Detail Season 1 tiles after concurrent prefetch settles | 1920x1080 | Episode rows show small ✓720 ✓1080 ✓4K chips (per-episode proven capability), row layout stable | `qa/runs/from-episode-prefetch-20261216-074422/05-detail_4s_spinners.png` | PASS |
| 4 | After: From S3E4 playing + quality picker | 1920x1080 | Native 1920x1080 picture, OSD shows S3 E4, PLAYING 1080P VIDFAST-DIRECT BUF HEALTHY; menu shows Auto · 1080p, 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps), 1080p selected | `qa/runs/from-final-e4-20261216-082059/e4_playing_later.png` | PASS |
| 5 | After: final verify build S3E5 playing (extra regression) | 1920x1080 | `player attempt=0 backend=vidfast-direct ... rend=1920x1080`; menu labels Auto · 1080p, 1080p/720p/480p | `qa/runs/from-final-verify-20261216-081614/04-s3e4_playing_final.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Old S3E4 menu (before fix) | no FATAL; logcat `qualitymenu present=[480, 720] ... labels=[Auto · 480p, 720p..., 480p, 2160p (4K) - vidfast]` | engine /v1/play S3E4 empty; vixsrc master 720/480; vidfast S3E4 mint top 2160 after 21.7s | uiautomator texts show QUALITY rows without 1080p while 2160p listed | FAIL (reproduced) |
| 2 | New Detail Season 3 checking | no FATAL; `premint start ... ep=3/1 ... slot=1` after `premint preempt season=3 victim=2/2`; workers 3 slots | vidfast WebView mints 3 concurrently; engine probes and vixsrc fallback queued | screenshot shows amber spinner + 720/1080/4K chips on every visible S3 episode tile; season selector SEASON 3 | PASS |
| 3 | New Detail Season 1 prefetch settles | logcat `premint start` x3 same second, `premint done ... top=2160p rungs=2160/1080/720/480`; `episode quality ... top=2160p src=vidfast-direct`; 0 failed/top0 in fresh run | engine `/v1/play` S1E1 cinesrc 1080; vidfast S1E1 mint top 2160 | screenshot shows ✓720 ✓1080 ✓4K on E01-E04/E06; S1E5 dim until its mint resolves; no top pill row | PASS |
| 4 | New S3E4 playback + menu (final build) | logcat no FATAL/watchdog/settle; `premint done ... ep=3/4 top=2160p rungs=2160/1080/720/480 dt=11652ms`; `play tap ... ep=3/4 tvBest=1 vidfast=2160p ... candidates=[vidfast-direct, vixsrc-direct]`; `player attempt=0 backend=vidfast-direct ... rend=1920x1080` | vidfast master 2160/1080/720/480; cinesrc/engine 0; vixsrc 720 fallback last; no vixsrc playback | screenshot shows playing S3E4 picture, footer PLAYING 1080P VIDFAST-DIRECT BUF HEALTHY; menu log `qualitymenu present=[1080, 720, 480] vidfast=true offers1080=true cur=1080 active=1080 vidfastTop=2160 labels=[Auto · 1080p, 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps)]` | PASS |
| 5 | Final verify build S3E5 playback | no FATAL; play tap ep=3/5 tvBest=1; player attempt 0 vidfast-direct rend=1920x1080 | vidfast master parsed 4 rungs; menu labels Auto · 1080p, 1080p/720p/480p | screenshot footer PLAYING 1080P VIDFAST-DIRECT BUF HEALTHY | PASS |

## What I saw

- Entry: Emulator-5554 fresh app data; real Search "From" -> result card -> Detail; Season selector changed to 3; episode tiles show spinners then checks; E4 tapped while background prefetch still running.
- Result: Episode tiles carry small 720/1080/4K chips and an amber spinner while checking; Season 3 selection preempts a warm job so the selected season starts promptly; tapping E4 promotes its own mint, waits with spinner, then plays vidfast-direct at 1920x1080 on the emulator's software decoder; quality picker lists actual vidfast renditions with 1080p row present and selected; no missing rows, no phantom rows, no infinite retry.
- Mobile/dark (if relevant): n/a mobile; dark Signal Guide theme throughout on a 1920x1080 TV layout.
- Console/network: logcat `IvriirDiag` has no FATAL/ANR; concurrent prefetch log shows 3 slots (`slot=0`, `slot=1`, `slot=2`) minting different episodes simultaneously; fresh prefetch check 40s had 0 failures and 0 top=0; final playback 22+ s stable at `state=3 rend=1920x1080` with no watchdog/settle lines.
- Defects found: old single top pill row described S1E1/E1 not tapped E4; `mintTop` stale triggered phantom 4K; picker `present` included saved pin 2160, omitted 1080 switch row (`otherMaxRung=0`), appended 4K unconditionally; watchdog/fallback looped same vidfast 2160 forever when standby unavailable/stalled; default playback opened vixsrc 480/720 despite vidfast S3E4 mint having 2160/1080/720/480.

## Fixes made

- Per-episode quality model `EpisodeQuality` + `EpisodeQualityBadges`: series top pill row removed; every episode tile shows spinner + dim small badges while checking, ✓ badges when proven.
- Show-wide prefetch: Detail queues every episode of every season into a 3-worker concurrent `VidfastMintCache` queue; episodes of the visible season are prioritized; 160-entry LRU; current episode tap promotes/preempts.
- Best-quality playback: new `startTvEpisode` resolves per-episode vidfast first (candidates `[vidfast-direct, engine..., vixsrc]`), awaits mint that was started concurrently, never carries selected-E1 state; default/Auto opens best device-decodable rung; movie default maxRung fixed to device cap (Bad Day 720p -> 1920x1080).
- Picker rebuild: `QualityMenuPolicy.rows` + `rebuildQualityChoices` use actual ladder/parsed master/tracks and proven `vidfastTopRung`; missing 1080/4K vidfast switch rows are offered only when proven and device-capable; saved pin never inserted as a fake row; `applyQuality(null)` clears cluster cap to device cap.
- Concurrency/retry guards: `VidfastDirect` 3-slot parked WebView pool ignores stale playlist before new page starts; zero-rung probes fail/skip cache; switch busy guard, failed target set, duplicate fallback skip, watchdog bounded.

## Evidence to present

- `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png` - before: missing 1080p, phantom 4K listed.
- `qa/runs/from-prefetch-check-20261216-075844/s3_switch_2s.png` - after: per-episode spinners + small 720/1080/4K chips.
- `qa/runs/from-episode-prefetch-20261216-074422/05-detail_4s_spinners.png` - after: checked episode tiles.
- `qa/runs/from-final-e4-20261216-082059/e4_playing_later.png` - after: From S3E4 playing vidfast-direct 1080p with fixed picker.
- `qa/runs/from-final-e4-20261216-082059/04-e4_menu.png` - fixed picker close-up from final build.

## Remaining gaps

- Emulator software decoder caps playback at 1080p; actual 3840x2160 decode of From S3E4 on the Fire TV AFTMM is not verified in this pass because the living-room TV was not touched after the prior explicit TV sign-off session. TV hardware verification is the natural next sign-off step.
- Concurrent 3-slot prefetch of a 40-episode show takes ~4-5 minutes to cover every episode on emulator (3 x ~21 s mints per batch); a tapped episode preempts the queue and its own tile shows a spinner for ~12-20 s first time, then is cached for 20 min.
- No browser/DOM evidence applies (native Compose TV app); UI evidence is screencap + uiautomator + logcat as above.
