# Visual proof - From series episode quality tiles, best source playback, fixed quality picker

- Date: 2026-12-16
- Harness/driver: adb on Fire TV AFTMM (`192.168.1.195:5555`, API 25, 1920x1080, real 4K decoder) and Android TV emulator (`emulator-5554`, API 28, 1920x1080 density 2.0, software decode 1080p max) + uiautomator XML + logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no browser URL; installed on TV with `adb install -r`, existing data preserved, no pm clear)
- User viewport: 1920x1080 Fire TV layout
- Persisted state seeded: TV existing profile/Continue preserved; real app Search flow for "From" (TMDB 124364), Season 3 selected; default/Auto quality. Emulator fresh `pm clear`.
- Runtime driver: adb input keys + screencap + uiautomator dump + logcat (native TV app; Chrome DevTools does not apply)

## Acceptance path

> From Home -> Search, click/type "From", click the From (2022) result to open Detail and expect episode tiles with small 720/1080/4K badges and an amber spinner while checking. On the 1080p-capped emulator finished tiles show `✓720 ✓1080` with `4K` dim and no 4K picker row; on the 4K Fire TV finished tiles show `✓720 ✓1080 ✓4K`. Click Season 3, then click Episode 4 and expect best-quality playback on vidfast-direct: 1920x1080 on emulator; 3840x2160 (4K) with `✓4K`/2160p picker row selected on TV. Expect no vixsrc default, no phantom rows, no unbounded retry.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Before: From S3E4 old quality picker (Auto pref, vixsrc-only 480/720) | 1920x1080 | Menu shows Auto/720p/480p/2160p vidfast but no 1080p (reproduced bug) | `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png` | PASS (bug reproduced) |
| 2 | Emulator corrected: From Detail Season 1 tiles after first batch of concurrent prefetch | 1920x1080 | E01-E03 show `✓720 ✓1080` with `4K` dim (deviceCap 1080); E04-E05 spinner + dim chips | `qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png` | PASS |
| 3 | Emulator corrected: From S3E4 playing + picker | 1920x1080 | Native 1920x1080 vidfast-direct playback; menu Auto · 1080p / 1080p / 720p / 480p, 1080p selected; no unplayable 4K row | `qa/runs/from-consistent-fix-20261216-084616/05-s3e4_playing_menu_fixed.png` | PASS |
| 4 | TV: From Detail Season 1 tiles after 3-slot concurrent prefetch (60s budget) | 1920x1080 | E01-E05 show `✓720 ✓1080 ✓4K` (TV deviceCap=2160); no top pill row | `qa/runs/tv-from4k-final-20261216-105112/01-s1-tiles.png` | PASS |
| 5 | TV: From Detail Season 3 tiles while checking | 1920x1080 | Every visible S3 episode shows amber spinner + dim 720/1080/4K; E04 focused/next | `qa/runs/tv-from4k-final-20261216-105112/02-s3-spinners.png` | PASS |
| 6 | TV: From S3E4 playing 4K (vidfast-direct) | 1920x1080 | Actual 4K picture, OSD FROM S3 E4 0:01, PLAYING · 2160P (4K) · VIDFAST-DIRECT · BUF HEALTHY; log `rend=3840x2160 state=3 pos>0` | `qa/runs/tv-from4k-final-20261216-105112/04-playing-4k.png` | PASS |
| 7 | TV: From S3E4 quality picker with 4K selected | 1920x1080 | Menu Auto · 2160p (4K), 2160p (4K) AVC (15879 kbps) selected, 1080p, 720p, 480p; picture playing 4K at 0:25 | `qa/runs/tv-from4k-final-20261216-105112/05-quality-menu-4k.png` | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Old S3E4 menu (before fix) | no FATAL; `qualitymenu present=[480, 720] ... labels=[Auto · 480p, 720p..., 480p, 2160p (4K) - vidfast]` | engine /v1/play S3E4 empty; vixsrc master 720/480; vidfast S3E4 mint top 2160 after 21.7s | uiautomator texts show QUALITY rows without 1080p while 2160p listed | FAIL (reproduced) |
| 2 | Emulator corrected tiles + S3E4 playback | logcat `premint start` x3 same second; `episode quality ... top=2160p`; `play tap ... ep=3/4 tvBest=1 vidfast=2160p`; `player attempt=0 backend=vidfast-direct`; menu `present=[1080, 720, 480]` labels Auto/1080p/720p/480p; no loop | engine S3E4 empty; vidfast master 2160/1080/720/480; vixsrc fallback last; deviceCap=1080 | screenshots show ✓720 ✓1080 + 4K dim on emulator tiles; S3E4 plays 1080p vidfast-direct; picker has 1080p row selected and no 4K | PASS |
| 3 | TV: Detail prefetch tiles | no FATAL; 3 concurrent show mints `slot=0/1/2`; `premint done ... top=2160p rungs=2160/1080/720/480 dt=37042ms`; `episode quality ... top=2160p src=vidfast-direct` | vidfast WebView mints top 2160 on TV 4K decoder; early 25s budget proved too short on TV (failed ep1/2-1/4 to vixsrc 720) so show window raised to 60s | screenshot `qa/runs/tv-from4k-final-20261216-105112/01-s1-tiles.png` shows E01-E05 ✓720 ✓1080 ✓4K; S3 screenshot `qa/runs/tv-from4k-final-20261216-105112/02-s3-spinners.png` shows amber spinner + dim 720/1080/4K while selected season prep is still checking | PASS |
| 4 | TV: S3E4 playback + quality picker | no FATAL/watchdog loop/switch-settle; `premint done ... ep=3/4 top=2160p rungs=2160/1080/720/480 dt=14078ms`; `play tap ... ep=3/4 tvBest=1 vidfast=2160p ... candidates=[vidfast-direct, vixsrc-direct]`; `player attempt=0 backend=vidfast-direct ... state=3 pos=... rend=3840x2160`; menu `qualitymenu present=[2160, 1080, 720, 480] vidfast=true offers1080=true cur=2160 active=2160 labels=[Auto · 2160p (4K), 2160p (4K) AVC (15879 kbps), 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps)]` | TV link in final run sustained buffer healthy through 25s at 4K (~15.9 Mbps bitrate); earlier run on ~5 Mbps link opened 4K then rebuffered once after ~17s | screenshots show tv S3E4 playing 2160P (4K) VIDFAST-DIRECT BUF HEALTHY and picker with 2160p row selected; log confirms `rend=3840x2160 state=3 pos>0` | PASS |

## What I saw

- Entry: Fire TV AFTMM updated with `adb install -r` (data preserved, no pm clear): real Search "From" -> result card -> Detail; Season 1 tiles checked; Season 3 selected and Episode 4 tapped while background prefetch was still running. Same flow on emulator for the corrected 1080p-cap display.
- Result: TV episode tiles show `✓720 ✓1080 ✓4K` after concurrent prefetch; tapping S3E4 promotes/awaits its own vidfast mint (~14s) then plays actual 3840x2160 4K picture (`state=3`, pos advances, BUF HEALTHY) with picker showing `Auto · 2160p (4K)` and `2160p (4K) AVC (15879 kbps)` selected. Emulator consistently shows `✓720 ✓1080`, 4K dim, 1080p playback, and no 4K picker row that the device cannot decode.
- Mobile/dark (if relevant): n/a mobile; dark Signal Guide theme throughout on 1920x1080 TV layouts on both devices.
- Console/network: TV logcat no FATAL/ANR/watchdog loop; 3-slot prefetch took ~37s per batch on TV CPU and succeeded with 60s budget (previously failed at 25s). Emulator logcat no FATAL/ANR; prefetch 3-slot concurrent and corrected cap gating verified. TV final 4K run buffer stayed healthy; earlier TV run on ~5 Mbps link had one rebuffer after 17s at 4K, expected for 15.9 Mbps 4K on a slow link.
- Defects found and fixed during verification: (1) tile ✓4K was source-only on 1080-capped emulator, contradicting 1080p player/picker -> gated `EpisodeQuality.has(rung)` on deviceCap; (2) TV 3-slot show prefetch hit 25s timeout and fell back to vixsrc 720 -> show-prefetch budget raised to 60s (play/tap keeps 25s, preempts pool, mints in ~12-14s); (3) earlier stale E1/4K loop and missing 1080 picker rows fixed in feature commit `cfd0185`.

## Fixes made

- Per-episode quality model `EpisodeQuality` + `EpisodeQualityBadges`: series top pill row removed; every episode tile shows spinner + dim small badges while checking, ✓ badges only when both source top and device capability support the rung; emulator ✓720/✓1080 + dim 4K, TV ✓720/✓1080/✓4K.
- Show-wide prefetch: Detail queues every episode of every season into a 3-worker concurrent `VidfastMintCache` queue; visible season prioritized; 160-entry LRU; tapped episode promotes/preempts; TV show-prefetch timeout 60s vs play 25s.
- Best-quality playback: `startTvEpisode` builds fresh per-episode request, promotes/awaits tapped episode vidfast mint, candidate order vidfast -> engine -> vixsrc; TV deviceCap opens 2160p, emulator 1080p; movie default maxRung fixed to device cap (Bad Day 720p -> 1920x1080).
- Picker rebuild: `QualityMenuPolicy.rows` + `rebuildQualityChoices` use actual ladder/parsed master/tracks + proven `vidfastTopRung`, filtered to deviceCap; no phantom pin rows; `applyQuality(null)` clears to device ceiling.
- Concurrency/retry guards: `VidfastDirect` 3-slot parked WebView pool ignores stale playlist before new page starts; zero-rung probes fail/skip cache; switch busy guard, failed target set, duplicate fallback skip, watchdog bounded.

## Evidence to present

- `qa/runs/tv-from4k-final-20261216-105112/01-s1-tiles.png` - TV tiles `✓720 ✓1080 ✓4K`.
- `qa/runs/tv-from4k-final-20261216-105112/02-s3-spinners.png` - TV Season 3 tiles with amber spinner + dim badges while checking.
- `qa/runs/tv-from4k-final-20261216-105112/04-playing-4k.png` - TV S3E4 playing 2160P (4K) VIDFAST-DIRECT BUF HEALTHY.
- `qa/runs/tv-from4k-final-20261216-105112/05-quality-menu-4k.png` - TV picker with `2160p (4K) AVC (15879 kbps)` selected.
- `qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png` - emulator corrected tiles (✓720/✓1080, 4K dim).
- `qa/runs/from-consistent-fix-20261216-084616/05-s3e4_playing_menu_fixed.png` - emulator corrected 1080p playback + picker.
- `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png` - before-fix bug menu.

## Remaining gaps

- TV link throughput varies: earlier TV 4K run on ~5 Mbps link opened 4K then rebuffered once after ~17s; final run buffered healthy through 25s. 4K bitrate ~15.9 Mbps vs 1080p ~6.0 Mbps; if the TV WiFi link is slow, the user can pick 1080p from the now-complete picker.
- Full 40-episode, 4-season prefetch on TV with 3 concurrent WebViews takes ~8 minutes in background (3 jobs x ~37s per batch); selected season is prioritized immediately, and a tapped episode preempts and mints in ~12-14s.
- No browser/DOM evidence applies (native Compose TV app); UI evidence is TV/emulator screencap + uiautomator + logcat above.
