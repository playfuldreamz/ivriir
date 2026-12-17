# Polish report - series episode quality tiles, best-quality playback, fixed quality picker

- Date: 2026-12-16
- Repo / route(s): `Ivriir/` - Series Detail episode shelf, show-wide quality prefetch, Player quality picker, best-quality default playback
- Viewport(s): 1920x1080 Fire TV layout (960x540 dp, density 2.0)
- Theme(s): dark (Signal Guide, locked `ivriir-detail` / `ivriir-player`)
- Device: Android TV emulator (`emulator-5554`, API 28, software decode capped 1080p) and Fire TV AFTMM (`192.168.1.195:5555`, API 25, real 4K decoder)
- Persisted state or fixture: fresh app data on emulator; TV kept existing data (no pm clear, install -r only): real Search "From" -> Detail -> Season 1 tiles -> Season 3 -> Episode 4; default/Auto quality preference; TV decoder deviceCap=2160, emulator deviceCap=1080
- Workflow: Polish Your Product - five passes in order (break-ui -> fix-layout-shift -> mobile-native -> review-animations -> emil-design-eng)
- Related evidence: `design/visual-proof-2026-12-16-episode-quality.md`; emulator `qa/runs/from-consistent-fix-20261216-084616/`; TV `qa/runs/tv-from4k-final-20261216-105112/`, `qa/runs/tv-from4k-20261216-103635/`

## Verdict

- Ready for emulator + Fire TV hardware sign-off. Every series episode tile shows small 720/1080/4K badges with an amber spinner while checking; **✓ appears only for rungs this device can decode**. On the 1080p-capped emulator, tiles show `✓720 ✓1080` with `4K` dim, playback is vidfast-direct 1920x1080, and the picker lists only `Auto · 1080p, 1080p, 720p, 480p`. On the Fire TV AFTMM, tiles show `✓720 ✓1080 ✓4K`, S3E4 plays vidfast-direct **3840x2160** (`state=3`, position advancing, buffer healthy), and the picker shows `Auto · 2160p (4K)`, `2160p (4K) AVC (15879 kbps)` selected, `1080p`, `720p`, `480p`.
- Remaining P0/P1: none on UI/playback behavior. TV link note: one earlier TV run on a ~5 Mbps link opened 4K then rebuffered after ~17 s of playback; the final TV run buffered cleanly and played 25 s at 4K. 4K bitrate is ~15.9 Mbps vs a 1080p row at ~6.0 Mbps, so a slow WiFi link can still need the 1080p picker row; that is network/hardware, not an unbounded retry (watchdog is bounded).
- Passes not applicable and why: none skipped. Mobile-native is read as 10-foot TV remote ergonomics (D-pad focus, no touch/zoom). No new palette/type was introduced.

## 1. Break UI - worst-case data

- Demo data / worst-case toggle path: `From` TV series (TMDB 124364), 4 seasons x 10 episodes = 40 episodes; Season 3 selected, Episode 4 opened while prefetch still running; S3E1..E10 tiles; missing/failed vidfast mint falls back to vixsrc 720; 3840x1600/3840x2076 cinema 4K normalized through standardRung; 720-only vixsrc source before vidfast mint settles; emulator 1080 cap vs TV 2160 hardware.
- Cases exercised: 40-episode show, quick season switch, tap E4 before its mint completed (preempt + spinner + await), S3E4 quality menu with Auto pref, long episode names/overviews ellipsized, unavailable rung dim badges, emulator 1080 cap vs TV 2160 verified, 3 concurrent show-prefetch mints under TV load (37 s under 60 s budget), no quality found.
- Fixes:

| Before | After | Why |
|---|---|---|
| One top-of-Detail 1080P/4K pill row described S1E1/S3E1 while the tapped episode was E4; stale mintTop=2160 leaked into playback and auto-started a doomed 4K switch on vixsrc 720 | Series Detail has no top quality row; every episode tile shows its own small 720/1080/4K badges and amber spinner while checking (TV S3 spinners `qa/runs/tv-from4k-final-20261216-105112/02-s3-spinners.png`; TV checked tiles `qa/runs/tv-from4k-final-20261216-105112/01-s1-tiles.png`) | Quality is per episode; one header row cannot represent a 40-episode show and stale state broke E4 playback |
| Tile initially lit `✓4K` from source capability even on the 1080p-capped emulator while player capped at 1080p and picker omitted 4K (self-contradictory screenshot) | `EpisodeQuality.has(rung)` requires both source top AND deviceCap >= rung: emulator shows `✓720 ✓1080`, `4K` dim (`qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png`); TV deviceCap=2160 shows `✓720 ✓1080 ✓4K` (`qa/runs/tv-from4k-final-20261216-105112/01-s1-tiles.png`) | UI never promises a quality the device cannot decode; TV shows and plays 4K |
| Quality picker listed 4K but omitted 1080p on vixsrc-only S3E4 (and could insert saved/current 2160 as a fake rendition) | Picker rebuilt from actual master/ladder/tracks + proven vidfast top; emulator shows real rungs Auto/1080p/720p/480p; TV S3E4 menu shows `Auto · 2160p (4K)`, `2160p (4K) AVC (15879 kbps)` selected, `1080p`, `720p`, `480p` (`qa/runs/tv-from4k-final-20261216-105112/05-quality-menu-4k.png`) | Users see every playable rendition and every proven upgrade source, never phantom pin rows |
| Series E4 opened vixsrc 480/720 first, then manual/automatic 4K retries looped forever on vidfast standby/fallback failures | Tap E4 promotes/awaits its own mint then opens vidfast-direct first (vidfast -> engine -> vixsrc); TV plays vidfast-direct 3840x2160, emulator plays 1920x1080; watchdog/fallback bounded with failed-target set and duplicate skip | Best quality by default and no infinite 4K retry |
| TV 3-slot show prefetch hit 25s timeout (TV CPU under 3 concurrent WebViews) and tiles E2-E4 fell back to vixsrc 720 | Show-wide prefetch timeout raised to 60s; TV 3 concurrent mints completed in ~37s with `top=2160p rungs=2160/1080/720/480`, tiles show `✓720 ✓1080 ✓4K`; tapped episode still preempts and mints in ~12-14s | TV CPU is slower than emulator; background prefetch must not mislabel 4K episodes as 720-only |

## 2. Layout shift

- Shifts checked on load and after clicks: episode rows keep fixed thumbnail/number/title/runtime columns; three badges are fixed-height bordered mono chips (720/1080/4K) inside the row; a 10dp spinner occupies the same slot before checks appear. No row reflow when a badge changes from dim to `✓`.
- Before/after evidence per fix: emulator `qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png` (checked with 4K dim), `qa/runs/from-consistent-fix-20261216-084616/04-s3_tiles_before_play_fixed.png` (spinner); TV `qa/runs/tv-from4k-final-20261216-105112/01-s1-tiles.png` (all ✓ including 4K), `qa/runs/tv-from4k-final-20261216-105112/02-s3-spinners.png` (spinner + dim badges); row heights and focus rectangle remain stable.
- CLS or measured shift values: native Compose TV, no browser CLS; row grid remains 1920x1080 density 2.0; focus ring stays a constant 2dp border.

| Before | After | Why |
|---|---|---|
| No per-episode quality indicators; top pill row changed width as status text changed | Constant-width small badges (720/1080/4K) + fixed spinner slot in each row; no row height change | Predictable scan across all episode tiles without layout jumps |
| Large top pill row consumed vertical header space for series with one inaccurate promise | Removed for series; header is tighter; episodes carry the state | Reduce misleading header chrome and give episodes the information |

## 3. Mobile native

- Inputs do not zoom the page: n/a for native Android TV remote; no touch input or browser zoom.
- Safe areas / home indicator / notch respected: n/a; existing 22dp horizontal detail padding retained; all badges stay inside row bounds at 1920x1080.
- Hover styles gated: n/a; TV D-pad focus only.
- Touch targets, scroll locking, keyboard avoidance, sticky hovers: n/a; episode row remains the single OK target (2dp signal focus border); badge row exposes a content description (`Checking qualities` / device-playable qualities only).
- Real-device caveat (verified): TV AFTMM has real 3840x2160 decoder (`deviceCap=2160`); TV S3E4 hit `state=3 pos>0 rend=3840x2160` and menu selected 2160p. TV show prefetch under 3 concurrent WebViews takes ~37s per batch; single tapped episode preempts and mints ~12-14s. Emulator caps at 1080p.
- Fixes:

| Before | After | Why |
|---|---|---|
| Series sheet showed checks only above episodes; D-pad browsing episodes gave no quality feedback per tile | Each episode tile shows amber spinner then small `✓720`/`✓1080`/`✓4K` on TV (or 4K dim on 1080-capped emulator); TalkBack content-desc lists playable qualities | 10-foot scanability and consistency with what the device actually plays |
| Row tap launched immediately with stale E1 state and no visible waiting state | Tapped tile shows spinner while its own mint is promoted/awaited; button shows resolving state; then best source opens | User sees progress instead of broken/hung playback |

## 4. Motion review

- Easing: reused existing `SgSpinner` (linear 1000 ms 280-degree arc) only while an episode is checking; no new easing curves.
- Duration: spinner runs per episode until its own quality state resolves; check badges are static (no animation); switch-phase timeout remains 25s with bounded retry.
- Origin: n/a (inline status in the episode row).
- Interruptibility: leaving Detail cancels/drops background show prefetch; tapping an episode preempts warm jobs; pausing/backing out cancels pending work.
- Reduced motion: motion is limited to the 10dp arc spinner; state changes are opacity/colour/text only. No user motion preference toggle exists in the native TV app.
- Keyboard-initiated actions: not animated beyond the existing D-pad focus border.
- Fixes:

| Before | After | Why |
|---|---|---|
| Silent mint/switch wait read as a hang; settle check fired FAILED while a source switch was still in flight | Per-episode spinner + `switchUi` pending phases suppress premature FAILED settle; bounded watchdog stops repeated same-source retries | Progress is visible and failure is honest, not a loop |

## 5. Design engineering details

- Press / active states: existing episode row focus ring and selected signal bar preserved; badges use Signal Guide line/signal/muted tokens with signal-tinted background for available rungs.
- Tooltip delays and instant subsequent hovers: n/a.
- Alignment, spacing, optical corrections: chips use 3dp gaps, 3dp horizontal / 1dp vertical padding, 8sp monospace labels, aligned with runtime column; compact row rhythm retained.
- Other invisible details: `DeviceCapabilities` drives `EpisodeQuality.deviceCapRung` so tile checks agree with player/picker; `tvPlaybackPending` stops other prefetch fallbacks competing with playback; `QualityMenuPolicy` pure-tested (11 tests); `VidfastMintCache` dedupes requests, drops zero-rung probes, and uses 60s timeout for show-wide prefetch vs 25s for preempting play mints; `VidfastDirect` ignores stale playlist requests until the new page starts.
- Fixes:

| Before | After | Why |
|---|---|---|
| `openQualityMenu` merged `currentQuality`/pref into `present` and appended 4K unconditionally; after async parse it could delete even the 4K row | `QualityMenuPolicy.rows` separates actual stream variants from proven vidfast source switches; `rebuildQualityChoices` logs `qualitymenu present=... vidfastTop=... labels=...`; parsed master updates in place | Picker state derives only from measurable, device-playable facts |
| Tile checks used source capability only (showed ✓4K on a 1080p-capped device) | `EpisodeQuality.has(rung)` = sourceTop >= rung AND deviceCap >= rung; emulator shows ✓720/✓1080 with 4K dim; TV verified ✓720/✓1080/✓4K and 4K playback/picker | Screenshot and player never disagree |
| Mint cache had one WebView/active job (6-entry LRU), serializing a whole show for minutes; stale probe could cache top=0 | 3-slot parked WebView pool + concurrent 3-worker priority queue + 160-entry LRU + `preferSeason` + preempt/exclude stale page requests; all seasons/episodes queued | Concurrent check/pre-mint without one WebView per episode or memory blow-up |
| E4 playback used stale Detail `mintTop`/`mintTarget` and auto-switched 4K; watchdog re-added identical vidfast attempts forever | `startTvEpisode` builds fresh per-episode request; candidate list vidfast first; failed target set + busy guard + duplicate fallback skip + bounded watchdog + settle suppressed during switch | Removes stale state and unbounded retry |

## Evidence

- User path driven: real app flow Search "From" -> From (2026) Detail -> Season 1 tiles -> Season 3 -> Episode 4 on both emulator and TV AFTMM.
- TV evidence (`qa/runs/tv-from4k-final-20261216-105112`): S1 tiles `✓720 ✓1080 ✓4K` (`qa/runs/tv-from4k-final-20261216-105112/01-s1-tiles.png`); S3 checking spinners (`qa/runs/tv-from4k-final-20261216-105112/02-s3-spinners.png`); S3E4 `premint done ep=3/4 top=2160p rungs=2160/1080/720/480 dt=14078ms`, `play tap ... tvBest=1 vidfast=2160p`, `player attempt=0 backend=vidfast-direct ... state=3 pos=... rend=3840x2160`, menu `present=[2160,1080,720,480] ... labels=[Auto · 2160p (4K), 2160p (4K) AVC (15879 kbps), 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps)]`; screenshots `qa/runs/tv-from4k-final-20261216-105112/04-playing-4k.png` (PLAYING 2160P (4K) VIDFAST-DIRECT BUF HEALTHY at 0:01), `qa/runs/tv-from4k-final-20261216-105112/05-quality-menu-4k.png` (4K row selected, picture at 0:25). TV show prefetch 3 concurrent mints completed ~37s each under 60s budget; TV left Home main (`home profile=main` at 10:53:39), no pm clear.
- Emulator evidence (`qa/runs/from-consistent-fix-20261216-084616`): corrected tiles `✓720 ✓1080` with 4K dim (`qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png`), S3 spinners (`qa/runs/from-consistent-fix-20261216-084616/04-s3_tiles_before_play_fixed.png`), S3E4 playing 1080p vidfast-direct + picker `Auto · 1080p, 1080p, 720p, 480p` (`qa/runs/from-consistent-fix-20261216-084616/05-s3e4_playing_menu_fixed.png`); earlier bug repro `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png`.
- Persisted state seeded: emulator `pm clear` fresh data; TV existing data preserved (`install -r`, no pm clear), default/Auto quality; TV menu also showed explicit 2160p row selected from default best-quality open.
- Screenshots inspected and presented: TV `qa/runs/tv-from4k-final-20261216-105112/01-s1-tiles.png`, `qa/runs/tv-from4k-final-20261216-105112/02-s3-spinners.png`, `qa/runs/tv-from4k-final-20261216-105112/04-playing-4k.png`, `qa/runs/tv-from4k-final-20261216-105112/05-quality-menu-4k.png` from `qa/runs/tv-from4k-final-20261216-105112/`; emulator `qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png`, `qa/runs/from-consistent-fix-20261216-084616/04-s3_tiles_before_play_fixed.png`, `qa/runs/from-consistent-fix-20261216-084616/05-s3e4_playing_menu_fixed.png` from `qa/runs/from-consistent-fix-20261216-084616/`; before-fix menu `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png`.
- Runtime evidence: TV logcat `IvriirDiag` concurrent `premint start ... src=show slot=0/1/2`, `premint done ... top=2160p rungs=2160/1080/720/480 dt=37042ms`, `episode quality ... top=2160p src=vidfast-direct`, TV S3E4 `play tap ... tvBest=1 vidfast=2160p`, `player attempt=0 backend=vidfast-direct ... state=3 ... rend=3840x2160`, no watchdog loop; TV menu `qualitymenu present=[2160, 1080, 720, 480] ... cur=2160 active=2160`. Emulator logs show devCap=1080 path (✓720/✓1080, 4K dim; menu 1080/720/480). First TV run on ~5 Mbps link had one rebuffer after 17s (4K bitrate 15.9 Mbps); final TV run buffer healthy through 25s. `qa/test_nav.py` 5 pass; `EpisodeQualityPolicyTest` 11 pass + existing suite; Bad Day movie real flow `rend=1920x1080`.
- Axe / accessibility: n/a for native Compose; TalkBack content-desc on badge row announces only device-playable qualities plus existing live-region strings.
- Unit / integration / build: `gradle testReleaseUnitTest assembleRelease` BUILD SUCCESSFUL; emulator lastUpdateTime 2026-12-16 13:45:57 local; TV install lastUpdateTime 2026-12-16 10:44:15 local (`install -r`, data preserved); no deploy.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md`, `memory/Ivriir/current-state.md`.

## Follow-up 2026-12-16 - cast single row, bounded episode check spinner, link-aware 4K fix

- User reports after the 4K sign-off: cast row wrapped onto multiple lines; show Detail spinner kept spinning; 4K always rebuffered, with a demand to run a real network check and drill to a solution rather than say "check WiFi". Also called out that player QA screenshots were taken without the debug OSD; rule hardened in root `AGENTS.md` + `Ivriir/AGENTS.md` + `KF-006`.
- Cast: `CastStrip` is now one horizontal `LazyRow` of every cast member (engine returns 8); no `FlowRow` wrapping at any font scale. TV screenshot: `qa/runs/tv-osd-final-20261216-1158/02-tv-detail-cast.png` (all cast on one row; engine returns 8).
- Spinner: series episode tiles now spin only for the bounded quick check (engine + vixsrc, 8 s timeout) and settle to proven/dim badges immediately; the background vidfast mint updates the tile later without holding the spinner. A missing map entry renders dim failed badges, never an eternal spinner. TV: all 40 episode checks finished in ~11 s; S3 tiles settled without spinners and updated to `?720 ?1080 ?4K` when mints landed (`qa/runs/tv-osd-final-20261216-1158/03-tv-detail-tiles.png`, S3E1 shows `?720 ?1080 ?4K`, no spinner).
- Network check / 4K root cause (TV AFTMM): sustained LAN TCP to the TV was 3.2-3.7 Mbps single flow (8 MiB in 19 s), 5.5 Mbps over four parallel flows; PC on the same router got 268 Mbps from Cloudflare and 1 ms to gateway. TV gateway ping spiked to 75-105 ms idle and ~3 s under load. WiFi PHY reported 702-780 Mbps at RSSI -56 dBm, but driver `wifi_log_levels` showed txper 5%, rx FCS ~21-33%, tx_fail 33% in sample, TX MCS9 PER 12-18%, channel busy only 8-25%; TV scan shows multiple neighbour APs on 5180/5220. High-perf WifiLock and `wifi_sleep_policy=0` did not improve throughput (reverted). 4K needs 15.9 Mbps and 720p ~3.1 Mbps; the link cannot carry 4K (or reliable cold 720p) until the RF/link issue is fixed (HDMI extender/position, Ethernet adapter, router channel/band).
- App fixes for the part in app control: default unset pref is Auto/best (not an explicit 4K pin); vidfast sources are no longer auto-pinned to 2160; `LinkProbe` reads a bounded 256 KiB ranged chunk of the 720p ladder (TTFB excluded) before the first frame and seeds ExoPlayer's bandwidth meter; `QualityMenuPolicy.sustainableRung` requires 45% headroom (5.6 Mbps for 720p, 11.0 for 1080p, 28.9 for 4K), caps the attempt ceiling to that rung, and clears a pin that the link cannot carry so the picker shows Auto matching playback; no `forceHighestSupportedBitrate`, no startup min floor, 3 s startup cushion; pins that are too slow log `pinTooSlow=true` and refuse with an OSD FAILED message (`<rung> needs ~X Mbps - link Y Mbps`). Removed the broken startup `SegmentWarmer.warm` loop (it closed bodies without reading) and the background 4K segment prefetch that raced the player; fixed `SegmentWarmer.warmLoop` to drain bodies with captured headers. Fixed `VidfastDirect` slot-token guard so a cancelled show mint's about:blank cleanup cannot clobber a promoted play mint; play/detail mint timeout 35 s. Fixed `sawPlayback` watchdog (resume pos>0 is not proof of playback; requires first frame + advancing position) and `bwMeter.bitrateEstimate` unit conversion (bps?Mbps).
- Evidence: TV S3E6 fresh episode with link 5.13 Mbps -> ceiling 480p, played 480p with **0 rebuffers**, buffer grew to 60 s, loads 2.2-5.2 Mbps steady (`qa/runs/tv-rebuffer-fix4-20261216-1144/play_log.txt`). Final TV build E8 with debugOsd=1: OSD `LINK 5.5 Mbps CEIL 480p PIN 2160p (4K) > LINK`, `ACTIVE 480p vidfast-direct BUF 50s`, footer `PLAYING ? 480P ? VIDFAST-DIRECT ? BUF HEALTHY`, 0 rebuffers (`qa/runs/tv-osd-final-20261216-1158/01-tv-play-osd.png`, log `qa/runs/tv-osd-final-20261216-1158/tv_play_log.txt`). Earlier debugOsd=1 TV E7 run on the same build family showed `LINK 5.6 Mbps CEIL 720p PIN 2160p (4K) > LINK`, `ACTIVE 720p`, 0 rebuffers (`qa/runs/tv-osd-linkaware-20261216-1149/01-tv-play-720-auto-osd.png`). Final emulator E5 with debugOsd=1: OSD `LINK 3.4 Mbps CEIL 480p AUTO`, `ACTIVE 480p vidfast-direct BUF 20s`, 0 rebuffers (`qa/runs/emu-osd-final-20261216-1158/01-emu-play-osd.png`).
- Hardening: KF-006 added and root/repo AGENTS require `--ei debugOsd 1` for every player QA screenshot; debug OSD now shows `LINK`, `CEIL`, `PIN/AUTO > LINK`, `ACTIVE`, backend and buffer. No deploy; no engine change.

## Recovery verification 2026-12-16 12:40 local - TV link restored, 4K auto-selected

- After the TV Wi-Fi reconnect / Fire TV restart, the driver RX rate recovered from `NSS2_MCS0_BW20` to `NSS2_MCS9_BW80` (100% of RX frames), RSSI -53 dBm, ping 3-5 ms. Own LAN test: 64 MiB TV<-PC in 2.56 s = **209.5 Mbps** (user TV speed test 268.24 Mbps).
- Clean final APK (12:39:39 local) on TV, S3E9 with `--ei debugOsd 1`: `netprobe ... bodyMs=46 mbps=45.59 sustainable=2160p`; `contract ... link=45.59Mbps open=2160 ceiling=2160 pin=2160 pinTooSlow=false`; `downstreamFormat 3840x2160`; `player attempt=0 backend=vidfast-direct ... state=3 pos=31136 buf=40936 rend=3840x2160`; **0 rebuffers**, no watchdog/pin restore. OSD visibly reads `QA ? OSD PINNED`, `LINK 45.6 Mbps CEIL 2160p (4K) PIN 2160p (4K)`, `ACTIVE 2160p (4K) vidfast-direct BUF 35s`, footer `PLAYING ? 2160P (4K) ? VIDFAST-DIRECT ? BUF HEALTHY` (`qa/runs/tv-osd-4k-recovered-20261216-1241/01-tv-4k-recovered-osd.png`, log `qa/runs/tv-osd-4k-recovered-20261216-1241/tv_4k_log.txt`).
- The link-aware cap is therefore verified in both directions: on the degraded ~5 Mbps link it opened 480/720p with 0 rebuffers; on the restored ~210 Mbps link it automatically opened 2160p 4K with 0 rebuffers. No code change was needed for the recovery. TV left Home main normal launch 12:41:16 local (debugOsd cleared), data preserved (no pm clear).

## Follow-up 2026-12-16 - Movie Detail: LEFT from the rail must return focus to the page

- User report: opening a movie Detail and moving RIGHT to the sidebar, then LEFT back, never returns usable focus to Detail, so UP/DOWN can't scroll/navigate the page.
- Cause: `DetailScreen` has a viewport-sized `Box` with `.focusRequester(detailFocus).focusable()` (a deliberate safe focus fallback while PLAY is resolving). When the rail item (e.g. CONTINUE) received LEFT, geometric focus search landed on that invisible root Box (`bounds [0,92][1620,1080]`) instead of PLAY. UP/DOWN from the root leaf did nothing; reproduced on emulator and TV with `uiautomator` showing focused empty View after LEFT.
- Fix: `onFocusChanged` on the Detail root redirects focus to `playFocus` as soon as the primary action is ready/armed (or CHECK AGAIN when that is the retry state), logging `detail root focus ready=... armed=... canRetry=...`. The root still swallows ENTER while PLAY is disabled exactly as before.
- Verified TV AFTMM (clean final APK `lastUpdateTime` 2026-12-16 20:46:15 local, `adb install -r`, data preserved): QA Detail 603 -> RIGHT x3 lands rail CONTINUE -> LEFT: `uiautomator` focused PLAY `[332,343][497,439]`; DOWN focuses the More-like-this card and scrolls it into view; UP returns to PLAY. Screenshots: before stuck root `qa/runs/detail-rail-focus-20261216-1345/02-tv-before-stuck-after-left.png`; after LEFT focus PLAY `qa/runs/detail-rail-focus-20261216-1345/03-tv-after-focus-play.png`; after DOWN card `qa/runs/detail-rail-focus-20261216-1345/04-tv-after-down-card.png`; log `detail root focus ready=true armed=true canRetry=false`.
- Emulator-5554 final build: same sequence after LEFT -> PLAY, DOWN -> More-like-this card, UP -> PLAY; left from PLAY stays PLAY (no accidental exit), right from PLAY goes TRAILER. `gradle testReleaseUnitTest assembleRelease` exit 0 (87 unit tests), reports revalidated PASS. Both devices left Home main, data preserved.

