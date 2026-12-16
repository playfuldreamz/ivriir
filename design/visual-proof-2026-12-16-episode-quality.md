# Visual proof - From series episode quality tiles, best source playback, fixed quality picker

- Date: 2026-12-16
- Harness/driver: adb (`emulator-5554`, Android 9 / API 28, 1920x1080 density 2.0) + uiautomator XML + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no browser URL)
- User viewport: 1920x1080 Fire TV layout
- Persisted state seeded: fresh app data (`pm clear`), default/Auto quality preference, real app Search flow for "From" (TMDB 124364), Season 3 selected; emulator deviceCap=1080 (software decoder)
- Runtime driver: adb input keys + screencap + uiautomator dump + logcat (native TV app; Chrome DevTools does not apply)

## Acceptance path

> From Home -> Search, click/type "From", click the From (2022) result to open Detail and expect episode tiles with small 720/1080/4K badges and an amber spinner while checking; on this 1080p-capped emulator finished tiles show `✓720 ✓1080` with `4K` dim (no false 4K promise), and on a 4K TV the same logic uses deviceCap=2160 to show `✓4K`. Click Season 3, then click Episode 4 and expect playback on vidfast-direct at the best decodable rung (1920x1080 on emulator; 3840x2160 on a 4K TV), not vixsrc; click QUALITY and expect only real, device-playable renditions (Auto · 1080p, 1080p, 720p, 480p on emulator; 2160p/1080p/720p/480p plus missing-rung vidfast upgrade rows when proven on TV).

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Before: From S3E4 old quality picker (Auto pref, vixsrc-only 480/720) | 1920x1080 | Menu shows Auto/720p/480p/2160p vidfast but no 1080p (reproduced bug) | `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png` | PASS (bug reproduced) |
| 2 | After: From Detail Season 1 tiles after first batch of concurrent prefetch | 1920x1080 | E01-E03 show `✓720 ✓1080` with `4K` dim (deviceCap 1080); E04-E05 show amber spinner + dim 720/1080/4K while still checking | `qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png` | PASS |
| 3 | After: From Detail Season 3 tiles while checking | 1920x1080 | Visible S3 episodes show amber spinner + dim 720/1080/4K chips; E04 focused; no top quality pill row | `qa/runs/from-consistent-fix-20261216-084616/04-s3_tiles_before_play_fixed.png` | PASS |
| 4 | After: From S3E4 playing + quality picker (final build) | 1920x1080 | Native 1920x1080 picture, OSD shows S3 E4, PLAYING 1080P VIDFAST-DIRECT BUF HEALTHY; menu shows Auto · 1080p, 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps), 1080p selected; no unplayable 4K row | `qa/runs/from-consistent-fix-20261216-084616/05-s3e4_playing_menu_fixed.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Old S3E4 menu (before fix) | no FATAL; logcat `qualitymenu present=[480, 720] ... labels=[Auto · 480p, 720p..., 480p, 2160p (4K) - vidfast]` | engine /v1/play S3E4 empty; vixsrc master 720/480; vidfast S3E4 mint top 2160 after 21.7s | uiautomator texts show QUALITY rows without 1080p while 2160p listed | FAIL (reproduced) |
| 2 | Corrected Detail Season 1 tiles | logcat `premint start` x3 same second; `premint done ... top=2160p rungs=2160/1080/720/480`; `episode quality ... top=2160p src=vidfast-direct`; no failed/top0 | engine `/v1/play` S1E1 cinesrc 1080; vidfast S1E1 mint top 2160; deviceCap=1080 from emulator `supportsUhd24=false` | screenshot shows E01-E03 `✓720 ✓1080` with 4K dim; E04-E05 spinner + dim chips; no top pill row | PASS |
| 3 | Corrected Detail Season 3 checking | no FATAL; prefetch jobs prioritized/preempted for selected season; 3 slots active; S3E4 queued/running | vidfast WebView mints 3 concurrently; engine probes and vixsrc fallback semaphore 4 | screenshot shows S3 E01-E09 amber spinners + dim 720/1080/4K; E04 focused | PASS |
| 4 | Corrected S3E4 playback + menu (final build) | logcat no FATAL/watchdog/settle; `premint done ... ep=3/4 top=2160p rungs=2160/1080/720/480 dt=7091ms`; `play tap ... ep=3/4 tvBest=1 vidfast=2160p ... candidates=[vidfast-direct, vixsrc-direct]`; `player attempt=0 backend=vidfast-direct ...` | vidfast master 2160/1080/720/480; engine 0; vixsrc 720 fallback last; no vixsrc playback | screenshot shows S3 E4 picture 0:02, PLAYING 1080P VIDFAST-DIRECT BUF HEALTHY; menu log `qualitymenu present=[1080, 720, 480] vidfast=true offers1080=true cur=1080 active=1080 vidfastTop=2160 labels=[Auto · 1080p, 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps)]`; no 4K row because deviceCap=1080 | PASS |

## What I saw

- Entry: Emulator-5554 fresh app data; real Search "From" -> result card -> Detail; Season 1 tiles observed after first concurrent mint batch; Season 3 selected and Episode 4 opened while background prefetch still running.
- Result: Episode tiles carry small 720/1080/4K badges and amber spinner while checking; corrected tiles on the 1080p-capped emulator show `✓720 ✓1080` with `4K` dim, never a false ✓4K; tapping E4 promotes its own mint, waits with spinner, then plays vidfast-direct at 1920x1080; quality picker lists actual vidfast renditions with 1080p present and selected; no missing rows, no phantom rows, no infinite retry.
- Mobile/dark (if relevant): n/a mobile; dark Signal Guide theme throughout on a 1920x1080 TV layout.
- Console/network: logcat `IvriirDiag` has no FATAL/ANR; concurrent prefetch logs 3 slots (`slot=0`, `slot=1`, `slot=2`) minting different episodes simultaneously; corrected emulator run 3 episodes done at ~26s; `player attempt=0 backend=vidfast-direct` plays 1920x1080; no watchdog/settle loop.
- Defects found: earlier screenshots lit ✓4K from source capability on a 1080-capped emulator while player/picker correctly capped at 1080p (self-contradictory UI); old single top pill row described S1E1/E1 not tapped E4; `mintTop` stale triggered phantom 4K; picker `present` included saved pin 2160, omitted 1080 switch row (`otherMaxRung=0`), appended 4K unconditionally; watchdog/fallback looped same vidfast 2160 forever when standby unavailable/stalled; default playback opened vixsrc 480/720 despite vidfast S3E4 mint having 2160/1080/720/480.

## Fixes made

- Per-episode quality model `EpisodeQuality` + `EpisodeQualityBadges`: series top pill row removed; every episode tile shows spinner + dim small badges while checking, ✓ badges only when both source top and device capability support the rung (`has(rung) = !checking && topRung >= rung && deviceCapRung >= rung`); corrected emulator tiles show ✓720/✓1080 with 4K dim.
- Show-wide prefetch: Detail queues every episode of every season into a 3-worker concurrent `VidfastMintCache` queue; episodes of the visible season are prioritized; 160-entry LRU; current episode tap promotes/preempts.
- Best-quality playback: new `startTvEpisode` resolves per-episode vidfast first (candidates `[vidfast-direct, engine..., vixsrc]`), awaits mint that was started concurrently, never carries selected-E1 state; default/Auto opens best device-decodable rung; movie default maxRung fixed to device cap (Bad Day 720p -> 1920x1080).
- Picker rebuild: `QualityMenuPolicy.rows` + `rebuildQualityChoices` use actual ladder/parsed master/tracks and proven `vidfastTopRung`; missing 1080/4K vidfast switch rows are offered only when proven and device-capable; saved pin never inserted as a fake row; `applyQuality(null)` clears cluster cap to device cap.
- Concurrency/retry guards: `VidfastDirect` 3-slot parked WebView pool ignores stale playlist before new page starts; zero-rung probes fail/skip cache; switch busy guard, failed target set, duplicate fallback skip, watchdog bounded.

## Evidence to present

- `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png` - before: missing 1080p, phantom 4K listed.
- `qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png` - after: S1 episode tiles show ✓720 ✓1080 and 4K dim on 1080-capped emulator; next rows still spinning.
- `qa/runs/from-consistent-fix-20261216-084616/04-s3_tiles_before_play_fixed.png` - after: Season 3 tiles with amber spinner + dim 720/1080/4K.
- `qa/runs/from-consistent-fix-20261216-084616/05-s3e4_playing_menu_fixed.png` - after: From S3E4 playing vidfast-direct 1080p with fixed picker (Auto/1080p/720p/480p, no false 4K).
- `qa/runs/from-consistent-fix-20261216-084616/` logs - concurrent prefetch + play tap + qualitymenu proof.

## Remaining gaps

- Emulator software decoder caps playback at 1080p; actual 3840x2160 decode of From S3E4 on the Fire TV AFTMM is not verified in this pass because the living-room TV was not touched (TV currently running another app). TV verification is the remaining step to prove `✓4K`, `rend=3840x2160`, and the 2160p picker row on hardware.
- Concurrent 3-slot prefetch of a 40-episode show takes ~4-5 minutes to cover every episode on emulator (3 x ~21 s mints per batch); a tapped episode preempts the queue and its own tile shows a spinner for ~7-20 s first time, then is cached for 20 min.
- No browser/DOM evidence applies (native Compose TV app); UI evidence is screencap + uiautomator + logcat as above.
