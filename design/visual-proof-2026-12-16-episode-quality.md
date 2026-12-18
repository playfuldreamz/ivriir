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

## Follow-up matrix 2026-12-16 - debug OSD, cast single row, bounded spinner, link-aware quality

All player screenshots below were launched with `--ei debugOsd 1` per KF-006; the OSD in the screenshot is the visual assertion.

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| F1 | TV: From Detail cast + S3 tiles after mints (Detail has no debug HUD) | 1920x1080 | Cast is a single horizontal row, no wrapped second row; tiles settled from spinner to proven badges; no eternal spinner | `qa/runs/tv-osd-linkaware-20261216-1149/02-tv-detail-cast-single-row.png`, `qa/runs/tv-osd-linkaware-20261216-1149/03-tv-detail-tiles-after-mints.png` | PASS |
| F2 | TV: From S3E7 playback with debug OSD | 1920x1080 | OSD shows `QA ? OSD PINNED`, `LINK 5.6 Mbps CEIL 720p PIN 2160p (4K) > LINK`, `ACTIVE 720p vidfast-direct BUF 14s`; footer PLAYING 720P VIDFAST-DIRECT BUF HEALTHY; no rebuffer | `qa/runs/tv-osd-linkaware-20261216-1149/01-tv-play-720-auto-osd.png` | PASS |
| F3 | Emulator: From S3E4 playback with debug OSD | 1920x1080 | OSD shows `QA ? OSD PINNED`, `LINK 13.6 Mbps CEIL 1080p AUTO`, `ACTIVE 720p vidfast-direct BUF 17s`; no rebuffer, no vixsrc default | `qa/runs/emu-osd-linkaware-20261216-1151/01-emu-play-osd.png` | PASS |
| F4 | TV: From S3E6 fresh episode with low link (log-only runtime proof) | 1920x1080 | link 5.13 Mbps -> ceiling 480p; 480p plays with 0 rebuffers, buffer grows to 60 s, steady 2.2-5.2 Mbps loads | `qa/runs/tv-rebuffer-fix4-20261216-1144/play_log.txt` (log; no player screenshot claimed) | PASS (runtime log) |

### Runtime evidence follow-up

- TV Detail: 40 `episode check` lines completed in ~11 s (longest 4/3 at 11:52:24); no tile stayed checking; mint completions (3/1..3/4, dt 26-34 s) updated tiles to `?720 ?1080 ?4K` (`tv_detail_log.txt`).
- TV player F2: `netprobe ... mbps=5.59 ... sustainable=720p`; `linkprobe done=true mbps=5.59`; `contract ... link=5.59Mbps open=720 ceiling=720 max=2160 pin=2160 pinTooSlow=true`; `downstreamFormat 1280x720`; `player attempt=0 backend=vidfast-direct state=3 pos=26175 buf=15638 rend=1280x720`; 0 `rebufferStart` lines. OSD visible in screenshot F2.
- Emulator F3: `netprobe ... mbps=13.62 ... sustainable=1080p`; `contract ... link=13.62Mbps open=1080 ceiling=1080 max=1080 pin=0 pinTooSlow=false`; started 1920x1080 then ABR settled to 720p with buffer 17 s; 0 rebuffer lines; OSD shows ACTIVE 720p and CEIL 1080p AUTO.
- TV F4: `netprobe ... mbps=5.13 ... sustainable=480p`; `contract ... open=480 ceiling=480 max=2160 pin=2160 pinTooSlow=true`; `downstreamFormat 852x480`; 20 loads 2.2-5.2 Mbps; buffer grew to 60 s; 0 `rebufferStart` lines, `watchdog trigger` none, `pin restore` none.

## What I saw (follow-up)

- The cast block in `qa/runs/tv-osd-linkaware-20261216-1149/02-tv-detail-cast-single-row.png` is one horizontal row of all 8 cast members; no second row.
- The S3 tile row in `qa/runs/tv-osd-linkaware-20261216-1149/03-tv-detail-tiles-after-mints.png` shows S3E1 with `?720 ?1080 ?4K` and no spinner; earlier S3 tiles had settled to dim/proven badges without waiting for the 40-episode queue.
- The TV player screenshot `qa/runs/tv-osd-linkaware-20261216-1149/01-tv-play-720-auto-osd.png` visibly shows the pinned debug OSD with `LINK 5.6 Mbps CEIL 720p PIN 2160p (4K) > LINK` and `ACTIVE 720p vidfast-direct BUF 14s`, and footer `PLAYING ? 720P ? VIDFAST-DIRECT ? BUF HEALTHY`.
- The emulator player screenshot `qa/runs/emu-osd-linkaware-20261216-1151/01-emu-play-osd.png` visibly shows `LINK 13.6 Mbps CEIL 1080p AUTO`, `ACTIVE 720p vidfast-direct BUF 17s`, and footer `PLAYING ? 720P ? VIDFAST-DIRECT ? BUF HEALTHY`.

## Network check (TV AFTMM) and limits

- Sustained TCP TV <- PC LAN (toybox nc, Python HTTP server): 8 MiB in 19 s = 3.5 Mbps; 4 parallel 8 MiB streams = 33.5 MiB in 49 s = 5.5 Mbps aggregate; 4 MiB in 9-10 s = 3.2-3.7 Mbps. PC same router 6 GHz: Cloudflare 10 MB 268 Mbps, gateway ping avg 1 ms.
- TV gateway ping idle: min 1.7 ms, avg 26 ms, max 105 ms, with spikes; under load up to 3.0 s (avg 1.395 s, 0% loss).
- TV WiFi info: 5 GHz ch36 BSSID ...88:11, RSSI -56 dBm, noise ~-92, link 702-780 Mbps. Driver `wifi_log_levels`: txper 5%, rxcrc 3.8%, rxdrop growing, tx_ok 67% / tx_fail 33% sample, tx_retry 23%, TX MCS9 PER 12-18% with BW80; channel busy 8-25% idle; scan shows multiple neighbour APs at -49/-62 on 5180-5220. High-perf WifiLock acquired (`Locks held: WifiLock{ivriir:stream}`) did not improve throughput; `wifi_sleep_policy=0` test reverted to 1. Conclusion: TV receive path/RF is the bottleneck; 4K cannot be sustained until HDMI extender/Ethernet/router channel/band fix. App now caps to measured link and never forces 4K.

## Fixes made (follow-up)

- Cast strip single horizontal `LazyRow` of all cast; bounded 8 s quick-check; tile non-checking immediately; background mint updates tile; missing tile renders dim failed; `VidfastDirect` slot-token guard; play mint timeout 35 s.
- Link-aware playback: `LinkProbe.kt` + `QualityMenuPolicy.sustainableRung` (45% headroom; 480/720/1080/2160 thresholds 2.36/5.56/10.96/28.87 Mbps); ceiling capped to measured rung; pin too slow -> Auto (picker matches playback); bandwidth meter seeded with body-rate sample; remove force-highest/min-floor/10 s startup; startup cushion 3 s; pin restore uses bps->Mbps correctly; `sawPlayback` requires first frame + advance; applyQuality uses network estimate; refused quality shows FAILED OSD message; removed broken startup warm loop and background 4K prefetch; SegmentWarmer drains bodies with captured headers; debug OSD shows LINK/CEIL/PIN/ACTIVE/BACKEND/BUF.
- Rules hardened: `KF-006` open -> verified after this run; root `AGENTS.md` debug overlay rule; `Ivriir/AGENTS.md` Device verification + Playback verification require `--ei debugOsd 1` for player screenshots.

## Final build verification 2026-12-16 12:00 local (APK built 11:57:07)

- TV AFTMM `lastUpdateTime` from final install; TV-safe `adb install -r` (no pm clear, existing data preserved). Detail: `qa/runs/tv-osd-final-20261216-1158/02-tv-detail-cast.png` (single-row cast) and `qa/runs/tv-osd-final-20261216-1158/03-tv-detail-tiles.png` (no spinner; checked `?720 ?1080 ?4K`). Player S3E8 launched with `--ei debugOsd 1`: screenshot `qa/runs/tv-osd-final-20261216-1158/01-tv-play-osd.png` visibly shows `QA ? OSD PINNED`, `LINK 5.5 Mbps CEIL 480p PIN 2160p (4K) > LINK`, `ACTIVE 480p vidfast-direct BUF 50s`, footer `PLAYING ? 480P ? VIDFAST-DIRECT ? BUF HEALTHY`. Log `qa/runs/tv-osd-final-20261216-1158/tv_play_log.txt`: `netprobe ... mbps=5.50 ... sustainable=480p`, `contract ... link=5.50Mbps open=480 ceiling=480 max=2160 pin=2160 pinTooSlow=true`, `downstreamFormat 852x480`, `player attempt=0 ... state=3 pos=30438 buf=72495 rend=852x480`, 0 `rebufferStart`, no watchdog/pin restore.
- Emulator clean data (pm clear) final build: `qa/runs/emu-osd-final-20261216-1158/01-emu-play-osd.png` visibly shows `QA ? OSD PINNED`, `LINK 3.4 Mbps CEIL 480p AUTO`, `ACTIVE 480p vidfast-direct BUF 20s`, footer `PLAYING ? 480P ? VIDFAST-DIRECT ? BUF HEALTHY`; 0 rebuffers. On the earlier run same day emulator link probed 13.6 Mbps and OSD showed `CEIL 1080p AUTO`, active settled 720p with buffer 17 s (`qa/runs/emu-osd-linkaware-20261216-1151/01-emu-play-osd.png`) ? the cap adapts to the measured link, not a fixed cap.
- Unit tests final build: `EpisodeQualityPolicyTest` 13, `PlaybackPolicyTest` 25, plus RungMemory 4, SubtitlePrefs 6, SwapPolicy 18, SwapTiming 7, UpdatePolicy 14 = 87 pass, 0 fail; `assembleRelease` BUILD SUCCESSFUL. Reports re-validated PASS with `check-design-evidence.py`. Rules: KF-006 verified; root + repo AGENTS require debugOsd=1 for player QA screenshots.

## Recovery proof 2026-12-16 12:40 local (TV Wi-Fi RX rate restored)

- Before the Fire TV Wi-Fi reconnect/restart, driver `wifi_log_levels` reported `lastrxrate=NSS2_MCS0_BW20` (RX MCS0/BW20, ~4 Mbps LAN). After the reconnect/restart: `lastrxrate=NSS2_MCS9_BW80`, `RXRATE=NSS2_MCS9, BW80, SGI, VHT, LDPC PERCNT=90%`, ping 3-5 ms, LAN 64 MiB TV<-PC in 2.56 s = **209.5 Mbps** (user TV speed test 268.24 Mbps).
- Clean final APK (`lastUpdateTime` 2026-12-16 12:39:39 local) S3E9 with `--ei debugOsd 1`: screenshot `qa/runs/tv-osd-4k-recovered-20261216-1241/01-tv-4k-recovered-osd.png` visibly shows `QA ? OSD PINNED`, `LINK 45.6 Mbps CEIL 2160p (4K) PIN 2160p (4K)`, `ACTIVE 2160p (4K) vidfast-direct BUF 35s`, footer `PLAYING ? 2160P (4K) ? VIDFAST-DIRECT ? BUF HEALTHY`. Log `qa/runs/tv-osd-4k-recovered-20261216-1241/tv_4k_log.txt`: `netprobe ... mbps=45.59 sustainable=2160p`, `contract ... link=45.59Mbps open=2160 ceiling=2160 max=2160 pin=2160 pinTooSlow=false`, `downstreamFormat 3840x2160`, `player attempt=0 ... state=3 pos=31136 buf=40936 rend=3840x2160`; **0 rebufferStart**, no watchdog/pin restore. TV left Home main normal launch 12:41:16 local, data preserved.
- This closes the real-4K outcome: the app's adaptive cap chose 480/720p with 0 rebuffers when the link was degraded and automatically chose 2160p 4K with 0 rebuffers once the TV link recovered. Root cause of the degraded phase was the TV Wi-Fi RX rate stuck at MCS0/BW20; a Wi-Fi reconnect/restart cleared it (and resetting the connection initially dropped adb until ADB debugging was toggled/restarted).

## Detail rail focus return fix 2026-12-16 (TV AFTMM + emulator)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| R1 | Before fix: movie Detail 603, RIGHT x3 to rail CONTINUE, LEFT | 1920x1080 | LEFT should land on a Detail control; old build leaves focus on invisible empty root `[0,92][1620,1080]`, no focus ring, UP/DOWN dead | `qa/runs/detail-rail-focus-20261216-1345/02-tv-before-stuck-after-left.png` | FAIL reproduced |
| R2 | After fix: LEFT from rail | 1920x1080 | PLAY focused (visible signal focus frame), page interactive; DOWN moves into More-like-this and scrolls; UP returns to PLAY | `qa/runs/detail-rail-focus-20261216-1345/03-tv-after-focus-play.png` | PASS |
| R3 | After fix: DOWN from PLAY | 1920x1080 | More-like-this card focused (green focus border) and scrolled into view | `qa/runs/detail-rail-focus-20261216-1345/04-tv-after-down-card.png` | PASS |

Runtime evidence: TV/emulator `uiautomator` focused node before = `android.view.View '' bounds=[0,92][1620,1080]`; after LEFT = `android.widget.Button 'PLAY' [332,343][497,439]`; after DOWN = `'The Matrix Resurrections, film, 2021, rated 6.3. Press OK to open.'`; logcat `detail root focus ready=true armed=true canRetry=false`. Fix in `MainActivity.kt` Detail root `onFocusChanged` redirect; no visual style/layout change. Final TV APK `lastUpdateTime` 2026-12-16 20:46:15 local (data preserved, no pm clear), both devices left Home main.

## Link-aware pre-cache verification 2026-12-16 21:04 local

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| P1 | TV AFTMM: From S3E9 `--ei debugOsd 1` after safe pre-cache | 1920x1080 | OSD shows LINK 80.7 Mbps CEIL 2160p (4K) PIN 2160p (4K), ACTIVE 2160p (4K) vidfast-direct BUF 41s; logs show `prefetch rung=2160 ... bytes=13537809 ... ms=1252`, `masterCachedBytes=833`, `load#3` 14.5MB in 533ms, 0 rebuffers | `qa/runs/tv-4k-precache-20261216-2104/01-tv-series-4k-precached.png` | PASS |
| P2 | TV AFTMM: movie 603 autoStart (engine cinesrc 1080p) | 1920x1080 | Prefetch chosen rung 1080 (`prefetch rung=1080 ... bytes=4581412 ms=788`), master cache populated (`masterCachedBytes=200`), load#3 4.88MB in 304ms | `qa/runs/tv-4k-precache-20261216-2104/tv_movie_precache.log` (log-only runtime) | PASS |

Runtime evidence: TV series log `qa/runs/tv-4k-precache-20261216-2104/tv_series_precache.log`: `netprobe ... mbps=80.66 top=2160p rungs=[2160, 1080, 720, 480] sustainable=2160p`, `linkprefetch rung=2160p ok=true ms=1256`, `masterCachedBytes=833`, `load#3 host=ivoryroom.top type=media bytes=14530453 ms=533 mbps=218.09`, `player attempt=0 ... rend=3840x2160`, 0 `rebufferStart`. Movie log `tv_movie_precache.log`: `prefetch rung=1080 variant=1920x1080 bytes=4581412 cached=0 ms=788`, `linkprefetch rung=1080p ok=true ms=789`, `masterCachedBytes=200`, `load#3 host=nebula.bright67.online type=media bytes=4878232 ms=304 mbps=128.37`. Safe bound proven in code: LinkProbe sustainable rung + 8s `shouldStop` checked per chunk; no 4K prefetch on degraded link. Final TV APK `lastUpdateTime` 2026-12-16 21:03:06 local, data preserved, left Home main 21:05:19; emulator final build clean Home main 21:05:26 (local emulator clock 02:05:26).

## Movie rebuffer fix + local subtitle overlay 2026-12-16 22:36 local (TV AFTMM)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| M1 | TV AFTMM: movie 603, startAt 48000, `--ei debugOsd 1`, final build 22:33:53 local | 1920x1080 | Local cached subtitle cue renders as bright white overlay (`TRINITY : Is everything in place? / CYPHER : You're not to relieve me.`) while OSD shows `LINK 139.8 Mbps CEIL 2160p (4K) PIN 2160p (4K)` and `ACTIVE 1080p cinesrc BUF 24s`; `SUBTITLES ON`; logs `subtitles local=1/1 pending=0` with no ExoPlayer subtitle load | `qa/runs/tv-movie-rebuffer-fix-20261216-2158/11-subtitle-overlay-final2.png` | PASS |
| M2 | TV AFTMM: movie 603 from 0, `--ei debugOsd 1`, final build 22:33:53 local | 1920x1080 | Slow cinesrc segment pre-empted at 8 s (`watchdog trigger reason=slowload loadAgeMs=8492 ... buf=9979ms`) before rebuffer; alternate vidlink keeps picture; pre-mint swaps to 4K vidfast (`swap trigger=proactive ... blackout_ms=0 outcome=committed`); 0 `rebufferStart`; OSD `ACTIVE 2160p (4K) vidfast-direct BUF 29s` | `qa/runs/tv-movie-rebuffer-fix-20261216-2158/12-movie-final-4k.png` | PASS |

Runtime evidence: `qa/runs/tv-movie-rebuffer-fix-20261216-2158/pass10_movie_final.log` (0 rebufferStart, slowload trigger, proactive 4K swap, `player attempt=2 backend=vidfast-direct ... rend=3840x2160`), `pass9_subtitle_final.log`, `pass8_subtitle_final.log`, `pass6_slowload.log`; old failure evidence `qa/runs/tv-4k-precache-20261216-2104/tv_movie_precache.log` (`load#4 embed.vidrift.net 84421B 4178ms`, `bw=72315k -> 187k`, `rebufferStart count=1`). SubtitleStore parser unit tests 4 pass; total 91 unit tests pass; release build exit 0. Root causes: Media3 merged side-loaded subtitle stalled HLS loading + collapsed bandwidth meter; cinesrc CDN segment `playlist_002 (jpeg segment)` stalls upstream (PC 15 s timeout at 1.83/4.45 MB) and next segment 404s.

## Goal 2 acceptance + regressions 2026-12-16 23:22 local (TV AFTMM final build 23:04:29)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| A1 | TV AFTMM final build: `qa/app_flow.py --keep-data --visual --title Wildwood --soak-seconds 300` | 1920x1080 | Real Search -> results -> Detail -> PLAY -> QUALITY rail 2160p switch -> 300 s soak; 12 screenshots, 0 incidents, switch landed 267 ms, decode 3840x1600; OSD shows `LINK 123.4 Mbps CEIL 2160p (4K) PIN 2160p (4K)`, `ACTIVE 2160p (4K) vidfast-direct BUF 33s`, footer `PLAYING 2160P (4K) VIDFAST-DIRECT BUF HEALTHY` | `qa/runs/acceptance-visual-20261216-2313-wildwood/12-soak-end.png` | PASS (verify_run PASS) |
| A2 | TV AFTMM final build: Detail 603 -> RIGHT x3 -> LEFT | 1920x1080 | Focus returns to PLAY button instead of invisible root: `uiautomator` focused `android.widget.Button` content-desc `PLAY`; log `detail root focus ready=true armed=true canRetry=false` | `qa/runs/detail-rail-focus-final-20261216-2323/after_left.xml` (view hierarchy; runtime evidence) | PASS |
| A3 | TV AFTMM final build: series S3E9 `--ei debugOsd 1` pre-cache regression | 1920x1080 | Log `prefetch rung=2160 variant=3840x2160 bytes=13537809 ms=1779`, `linkprefetch rung=2160p ok=true ms=1783`, `subtitles local=1/1 pending=0`, `masterCachedBytes=833`, `load#1` 833B 21ms, `load#3` 14.5MB 762ms, 0 `rebufferStart`; OSD shows LINK/CEIL/ACTIVE/BUF and 2160p vidfast-direct | `qa/runs/tv-precache-regress-final-20261216-2305/01-tv-osd-precache.png` | PASS |

Runtime evidence: acceptance report `qa/runs/acceptance-visual-20261216-2313-wildwood/report.json` (`result PASS`, soak incidents all 0, `rend=3840x1600`, `switch landed=True indicator=True want=2160 rend=2160 dt=267`, evidence shots=12 ocr_lines=76) verified by `qa/verify_run.py` (`PASS - acceptance-grade run`). Pre-cache/focus logs in `qa/runs/tv-precache-regress-final-20261216-2305/tv_precache_regress.log` and `qa/runs/detail-rail-focus-final-20261216-2323/after_left.xml`; 99 unit tests pass, `qa/test_regressions.py` 3 pass, `qa/test_nav.py` 5 pass. Earlier random-title runs: 22:43 `How to Rob a Bank` had 0 incidents/4K landed but dark production-logo frame failed pixelcheck; 23:05 `The Hunger Games: Sunrise on the Reaping` cleanly refused 4K with no rail row (1080p title); final pinned Wildwood is verifier-clean.

## Goal 3 pre-cache on swaps + next-episode credits warm 2026-12-16 23:34 local (TV AFTMM)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| S1 | TV AFTMM: movie 603 slowload swap attempt 0 cinesrc -> attempt 1 vidlink | 1920x1080 | Swapped attempt probe runs before player opens (`linkprobe done ... attempt=1`), `subtitles local=1/1`; bare media playlist has no ladder (top=0 rungs=[]); first frame 1.29 s; proactive 4K standby swap commits blackout 7 ms; 0 rebufferStart | `qa/runs/tv-precache-swap-next-20261216-2332/01-movie-swap-precache.png` | PASS |
| S2 | TV AFTMM final build: S3E9 startAt 3370000 debugOsd=1 -> credits -> next episode warm | 1920x1080 | At credits onset next ep S3E10 warms (`premint done ... src=next`), LinkProbe + prefetchPlan picks 2160p on 123.4 Mbps, ONE segment pre-cached (`prefetch rung=2160 variant=3840x2160 bytes=13535052 ms=2099`), `warm-next-prefetch ep=3/10 rung=2160p ok=true ... sustainable=2160p max=2160`; 0 rebufferStart; OSD `LINK 58.3 Mbps CEIL 2160p (4K) PIN 2160p (4K) ACTIVE 2160p (4K) vidfast-direct BUF 41s` with UP NEXT S3 E10 card | `qa/runs/tv-precache-swap-next-20261216-2332/02-next-warm-osd.png` | PASS |

Runtime evidence: `qa/runs/tv-precache-swap-next-20261216-2332/movie_swap_precache.log` (0 rebufferStart; linkprobe attempt=1; swap trigger proactive blackout_ms=7) and `next_warm.log` (credits start, premint done ep=3/10 src=next, prefetch rung=2160 bytes=13535052 ms=2099, warm-next-prefetch ep=3/10 rung=2160p ok=true ms=2101). Cancellation gate tested by `PrefetchCancelPolicy` unit test (inactive job or deadline -> abort); next-episode prefetch uses segments=1 and 8 s deadline. 100 unit tests pass, `qa/test_regressions.py` 4 pass, reports validated PASS.

## Goal 4 manual quality rail on slow link + required-Mbps hints 2026-12-16 23:47 local

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| Q1 | Emulator-5554 throttled (`network speed 5000`), S3E9 vidfast-direct 480p, D-pad DOWN/RIGHTx5/CENTER opens QUALITY rail | 1920x1080 | Rail lists Auto + 1080/720/480 with needed Mbps for unreachable rows (`1080p ... ? needs ~11 Mbps`, `720p ... ? needs ~6 Mbps`); OSD `ACTIVE 480p vidfast-direct BUF 1s`; `qualitymenu ... labels` logged | `qa/runs/emu-quality-rail-slowlink-20261216-2340/04-rail-open-hints.png` | PASS |
| Q2 | Emulator same state: D-pad DOWN to 1080p row + CENTER | 1920x1080 | Selection refused with visible amber banner `1080P NEEDS ~11 MBPS - LINK 0.1 MBPS`, picture stays on 480p; logs `quality pick index=1 ... height=1080` + `switch ui phase=FAILED target=1080p` | `qa/runs/emu-quality-rail-slowlink-20261216-2340/05-rail-refusal-banner.png` | PASS |
| Q3 | TV AFTMM final build 23:46:38 local: S3E9 `--ei debugOsd 1`, D-pad opens QUALITY on fast link | 1920x1080 | OSD `LINK 69.9 Mbps CEIL 2160p (4K) PIN 2160p (4K) ACTIVE 2160p (4K) vidfast-direct BUF 34s`; rail rows 2160p/1080p/720p/480p with no needs-hints (link 69.9 >= 28.9); subtitle overlay visible; log linkprefetch rung=2160p ok=true, rend=3840x2160 | `qa/runs/tv-quality-rail-final-20261216-2347/01-tv-quality-rail-final.png` | PASS |

Runtime evidence: `qa/runs/emu-quality-rail-slowlink-20261216-2340/04-rail-open-hints.png`, `qa/runs/emu-quality-rail-slowlink-20261216-2340/05-rail-refusal-banner.png`, `banner_log.txt`, `banner_window.log`, `slowlink_playing.log`; `qa/runs/tv-quality-rail-final-20261216-2347/tv_quality_rail.log`. Unit tests 102 pass (incl exact 4K refusal message `2160p (4K) needs ~29 Mbps - link 5.5 Mbps` and link-hint labels). Emulator network restored full; TV left Home main; emulator final build clean Home main.

## Focusable cast tiles + cast slice 15 2026-12-17 00:12 local (TV AFTMM final build 00:11:43)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| C1 | TV AFTMM final build: Detail 603, engine cast 15, initial state | 1920x1080 | CAST badge 15, one horizontal row, PLAY focused; log `detail info tmdb=603 ... cast=15`; engine live `/v1/detail` cast count 15 | `qa/runs/tv-cast-focus-20261217-0007/01-detail-cast15-initial.png` | PASS |
| C2 | TV AFTMM: DOWN from PLAY into cast row | 1920x1080 | Focus lands on a cast tile with green ring + green label/photo border; uiautomator focused node content-desc `Laurence Fishburne, Morpheus`; log `detail cast focus index=1 name=Laurence Fishburne` | `qa/runs/tv-cast-focus-20261217-0007/05-final-cast-focused.png` | PASS |
| C3 | TV AFTMM: RIGHT x5 in cast row | 1920x1080 | Focus walks indices 2..6 (log) and row scrolls horizontally to keep focused tile visible; focused tile Marcus Chong in view with ring, visible cast names shift to Marcus Chong..David Aston | `qa/runs/tv-cast-focus-20261217-0007/06-final-cast-scrolled.png` | PASS |

Runtime evidence: `qa/runs/tv-cast-focus-20261217-0007/final_down_cast.xml` focused node `content-desc="Laurence Fishburne, Morpheus" focused="true"`; `right_cast.xml` visible cast names include Marcus Chong, Julian Arahanga, Matt Doran, Belinda McClory, Anthony Ray Parker, Paul Goddard, Robert Taylor, David Aston; `qa/runs/tv-cast-focus-20261217-0007/04-down-from-cast.png` + `final_up_from_cast.xml` show UP focuses TRAILER and DOWN from cast focuses `Terminator Salvation, film, 2009...`; logs `detail cast focus index=2..6`. Engine deploy version `3ed15991-eeda-4f35-8a15-67ee41455d64`; app build 2026-12-17 00:10:59 local; 102 unit tests pass; reports validated PASS.

## Lovecraft Country Detail prewarm 2026-12-17 01:10 local (TV AFTMM final build 01:05:37)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| P1 | TV AFTMM final build: Detail Lovecraft Country S1 after prewarm settles, D-pad DOWN x2 focuses SEASON 1 | 1920x1080 | All visible E1-E5 show green proven `?720` badges; `OK = PLAY EPISODE` visible; focused node is `SEASON 1. Press OK to choose a season.`; logs show E1/E5 vidfast 360p + vixsrc 720, E2/E4 vidfast 720, E3 vixsrc 720 | `qa/runs/tv-lovecraft-prewarm-final-20261217-0105/02-lovecraft-episodes-1-5.png` | PASS |
| P2 | TV AFTMM: D-pad DOWN x6 from SEASON 1 (focus Episode 6, Meet Me in Daegu) | 1920x1080 | Focus ring on Episode 6 row; E4-E10 visible with proven badges: E4-E6/E8-E10 `?720`, E7 `?720 ?1080`; MORE LIKE THIS footer visible; focused node content-desc `Episode 6, Meet Me in Daegu, 58 minutes. Press OK to play.` | `qa/runs/tv-lovecraft-prewarm-final-20261217-0105/03-lovecraft-episodes-4-10.png` | PASS |

Runtime evidence: `qa/runs/tv-lovecraft-prewarm-final-20261217-0105/lovecraft_final.log` (premint done/failed/retry + episode quality/mint lines; all 10 settled by 01:10:33 local; E3/E8/E10 vidfast upstream 500 after retry -> vixsrc 720); `lovecraft_episodes_1_5.xml` focused Season 1; `lovecraft_episodes_4_10.xml` focused Episode 6; `lovecraft_tap_ep1.log` shows tap E1 candidates `[vixsrc-direct:..., vidfast-direct:...]` and `player attempt=0 backend=vixsrc-direct` (low 360p vidfast never primary over 720p); `tv_home.xml` + `emu_home.xml` show clean Home main after normal launch. Build `lastUpdateTime` TV 2026-12-17 01:05:37 local (APK 01:04:45); 106 unit tests pass; qa/test_regressions.py 4 pass; reports validated PASS.

## Fast uncached-show prewarm 2026-12-17 09:54 local (TV AFTMM final build 09:53:49)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| F1 | TV AFTMM final build: fresh Lovecraft Country Detail, D-pad DOWN x2 focuses SEASON 1 | 1920x1080 | All 10 episode badges settle from parallel vixsrc checks in 3.18 s (logs 09:53:56.393 -> 09:53:59.577; first 09:53:58.016); E1-E5 visible with ?720 | `qa/runs/tv-lovecraft-prewarm-fast-final-20261217-0953/01-episodes-1-5.png` | PASS |
| F2 | TV AFTMM: D-pad DOWN x6 from SEASON 1 focuses Episode 6 | 1920x1080 | Focus ring on Episode 6; E4-E10 all show ?720 with no waiting; MORE LIKE THIS footer visible; focused node `Episode 6, Meet Me in Daegu, 58 minutes. Press OK to play.` | `qa/runs/tv-lovecraft-prewarm-fast-final-20261217-0953/02-episodes-4-10.png` | PASS |

Runtime evidence: `qa/runs/tv-lovecraft-prewarm-fast-final-20261217-0953/fast_badges.log` (10 `episode check ... top=720p src=vixsrc-direct` lines within 3.18 s; first 1.62 s after `premint start`); `fast_background.log` (background vidfast upgrade `premint done ep=1/1 top=360p dt=29232ms` + `episode mint ... top=720p ... mint=360p`); `fast_tap_ep1_uncached.log` (tap E1 while mint running -> `play tap ... vidfast=0p ... vix=720p candidates=[vixsrc-direct:...]`, `premint cancel (dropped=10 keep=-)`, `nav play` in 1.5 s); `fast_tap_ep2.log` (cached vidfast E2 tap -> `play tap ... vidfast=720p ... candidates=[vidfast-direct:..., vixsrc-direct:...]`, `nav play` 1.58 s); `episodes_4_10.xml` focus Episode 6; `tv_home.xml` + `emu_home.xml` clean Home main. 106 unit tests pass; `qa/test_regressions.py` 4 pass; reports validated PASS.

## 1080p TV episode proof 2026-12-17 11:32 local (TV AFTMM)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| H1 | TV AFTMM: Alcatraz Detail left open ~105s after fresh launch (background vidfast prewarm) | 1920x1080 | E3 proves 1080p via vidfast and row shows `?720 ?1080`; E1/2/4/5 remain `?720`; logs `premint done ep=1/3 top=1080p rungs=1080/720/360 dt=22409ms` + `episode mint ... mint=1080p` | `qa/runs/tv-alcatraz-1080-detail-20261217-1125/01-alcatraz-episodes.png` | PASS |
| H2 | TV AFTMM final build, Alcatraz S1E3 fresh: D-pad tap E3 -> vixsrc 720 starts, proactive player mint -> 1080p swap | 1920x1080 | Tap -> nav play 2.02s; vixsrc 720 plays while mint runs; `swap-mint asked=2160p top=1080p raw=1920x1080 kind=master` -> retarget 1080p -> `swap trigger=proactive ... blackout_ms=1 ... total_swap_ms=33752 outcome=committed`; OSD pinned `ACTIVE 1080p vidfast-direct BUF 30s`, footer `PLAYING ? 1080P ? VIDFAST-DIRECT ? BUF HEALTHY`; `player attempt=1 backend=vidfast-direct ... rend=1920x1080` | `qa/runs/tv-alcatraz-1080-swap2-20261217-1132/01-player-osd.png` | PASS |

Runtime evidence: `qa/runs/tv-alcatraz-1080-detail-20261217-1125/detail_prewarm.log`; `qa/runs/tv-alcatraz-1080-swap2-20261217-1132/swap2.log`+`ep3_focus.xml`; `qa/runs/tv-alcatraz-720-abort-20261217-1138/e1_swap.log` (E1 720-only: `switch-failed reason=vidfast_max_720 asked=2160`, `outcome=aborted`, stays vixsrc 720). `EngineApi.probeMaster` media-SPS validation + `proactiveTarget` fast-start plan + 45s/50s playback mint budget; 106 unit tests pass; `qa/test_regressions.py` 4 pass; reports validated PASS.

## Selected-season/focused warming 2026-12-17 15:05 local (emulator-5554 only)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| S1 | Emulator-5554: fresh Elementary Detail (tmdb=1415), D-pad DOWN x2 focuses SEASON 1 | 1920x1080 | 24 season-1 episode badges settle (logs: 24 premint queued, 24 season-1 checks, 0 other seasons); E1-E5 visible with ?720; focus node SEASON 1 | `qa/runs/emu-selected-season-20261217-1505/01-elementary-s1.png` | PASS |

Runtime evidence: `qa/runs/emu-selected-season-20261217-1505/badges.log` (Elementary S1 24 jobs, 24 checks, 0 other seasons), `focus.log` (`premint focus ... ep=1/2..1/6`, next `premint start ep=1/6`, ep1 top=1080p dt=20735ms, ep6 top=1080p dt=9817ms), `longmire_s2.log` (Longmire season 2 only: 13 queued/13 checks, season 1 = 0), `elementary_s1.xml` focus Season 1. Engine batch endpoints validated locally via wrangler dev (season request/status + alreadyResolved/missing); production deploy pending approval, app logs `season prewarm unavailable` until then. 106 app unit tests pass; probe pytest 62 passed/1 skipped; engine typecheck exit 0; reports validated PASS.

## Engine-cached 1080p badges + immediate 1080p playback 2026-12-17 16:01 local (TV AFTMM)

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| E1 | TV AFTMM final build: fresh Elementary Detail, D-pad DOWN x5 focuses Episode 3 | 1920x1080 | All visible E1-E8 show `?720 ?1080` badges (engine cached, 24/24 `engine=1080p` within ~3s; first at 2.67s); focused node `Episode 3, Child Predator, 43 minutes. Press OK to play.` | `qa/runs/tv-engine-primary-20261217-1601/05-detail-episodes-1080.png` | PASS |
| E2 | TV AFTMM: tap PLAY S1E1 from Detail (debugOsd pinned) | 1920x1080 | Engine cinesrc primary (equal-rung vidfast tie stays on engine cache); OSD `ACTIVE 1080p cinesrc BUF 6s`, footer `SWITCHING 4K ? 1080P ? CINESRC ? BUF 6S`; log `player attempt=0 backend=cinesrc ... rend=1920x1080` | `qa/runs/tv-engine-primary-20261217-1601/02-play-16s.png` | PASS |

Runtime evidence: `qa/runs/tv-engine-primary-20261217-1601/detail_14s.log` (24/24 `episode check ... top=1080p src=cached engine=1080p`; first at 16:01:18.747, 2.67s after premint start 16:01:16.080); `play_16s.log` (`play tap ... engine=1080p ... candidates=[cinesrc:...]`, `contract rung=1080`, `player attempt=0 backend=cinesrc`, `load#3 ... bytes=7184148 ms=674 ... rend=1920x1080`, buffer 7936ms, no loadError/rebuffer); `detail_episodes.xml` focus nodes; `qa/runs/tv-engine-ladder-20261217-1557/01-elementary-18s.png` earlier badge proof. Engine lazy ladder + app device probe + `preferVidfast` strict-improvement policy; app 106 unit tests pass; probe pytest 63 passed 1 skipped; engine typecheck exit 0; deploy `d6745f39-eab0-4cd6-8019-863ab753df79`; reports validated PASS.

## Final emulator acceptance + vidfast validation 2026-12-17 20:12 local

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| A1 | Emulator-5554 final APK: real app flow Search -> Clayface -> Detail -> PLAY -> 300s soak | 1920x1080 | `qa/verify_run.py` PASS - acceptance-grade (300s, 10 screenshots, decode 1080p); 0 incidents; OSD `ACTIVE 1080p cinesrc BUF 60s`, footer `PLAYING ? 1080P ? CINESRC ? BUF HEALTHY` | `qa/runs/acceptance-20261217-final/06-soak-end.png` | PASS |
| A2 | Emulator-5554: quality rail 1080p -> 720p switch | 1920x1080 | Rail switch landed 720/720 in 1097ms indicator True; OSD `ACTIVE 720p cinesrc`, footer loading 720P cinesrc | `qa/runs/acceptance-20261217-final/10-switching.png` | PASS |

Runtime evidence: `qa/runs/acceptance-20261217-final/report.json` (result PASS, soak incidents all 0, last player line `backend=cinesrc ... rend=1920x1080`, rail labels include `1080p (4192 kbps) - needs ~8 Mbps`, switch want/rend 720/720 dt=1097ms indicator/logged/landed true, OCR 84 lines); `qa/verify_run.py qa/runs/acceptance-20261217-final` -> PASS. Vidfast validation: `VidfastHealthPolicyTest` 2 tests; 108 app tests pass; `assembleRelease` exit 0; TV Suits S1E1 mint with validation `premint done ... top=1080p dt=16607ms` (`qa/runs/tv-vidfast-validate-20261217-2005/mint_22s.log`). Reports validated PASS.
