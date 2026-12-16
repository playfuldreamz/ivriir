# Polish report - series episode quality tiles, best-quality playback, fixed quality picker

- Date: 2026-12-16
- Repo / route(s): `Ivriir/` - Series Detail episode shelf, show-wide quality prefetch, Player quality picker, best-quality default playback
- Viewport(s): 1920x1080 Fire TV layout (960x540 dp, density 2.0)
- Theme(s): dark (Signal Guide, locked `ivriir-detail` / `ivriir-player`)
- Device: Android TV emulator (`emulator-5554`, Android 9 / API 28, software decode, 1080p max); living-room TV untouched
- Persisted state or fixture: fresh app data (`pm clear`), real Search "From" -> Detail -> Season 3 -> Episode 4; default/Auto quality preference; emulator software decoder caps actual playback at 1080p while vidfast source capability is 2160p
- Workflow: Polish Your Product - five passes in order (break-ui -> fix-layout-shift -> mobile-native -> review-animations -> emil-design-eng)
- Related evidence: `design/visual-proof-2026-12-16-episode-quality.md`; corrected screenshots `qa/runs/from-consistent-fix-20261216-084616/`, plus `qa/runs/from-prefetch-check-20261216-075844/`, `qa/runs/from-s3e4-exact-20261216-070455/`

## Verdict

- Ready for emulator sign-off (and TV hardware verification of 2160p decode). Each series episode tile shows small 720/1080/4K badges with an amber spinner while checking; **✓ appears only for rungs this device can actually decode**. On the 1080p-capped emulator S3E4 therefore shows `✓720 ✓1080` with `4K` dim, the player plays vidfast-direct 1920x1080, and the picker lists `Auto · 1080p, 1080p, 720p, 480p` with no phantom/unplayable 4K. On a 4K-capable TV the same logic uses `deviceCap=2160`, lights `✓4K`, pins 2160p and lists 2160p; that TV hardware pass is still pending.
- Remaining P0/P1: none on emulator. The earlier inconsistency (a checked ✓4K tile while the emulator could only play 1080p and picker lacked 4K) is fixed by gating tile checks on `deviceCapRung` as well as source capability. TV AFTMM hardware verification of 3840x2160 on this build remains to be run.
- Passes not applicable and why: none skipped. Mobile-native is read as 10-foot TV remote ergonomics (D-pad focus, no touch/zoom). No new palette/type was introduced.

## 1. Break UI - worst-case data

- Demo data / worst-case toggle path: `From` TV series (TMDB 124364), 4 seasons x 10 episodes = 40 episodes; Season 3 selected, Episode 4 opened while prefetch still running; S3E1..E10 tiles; missing/failed vidfast mint falls back to vixsrc 720; 3840x1600/3840x2076 cinema 4K normalized through standardRung; 720-only vixsrc source before vidfast mint settles; 4K-capable vs 1080p-capped device behavior.
- Cases exercised: 40-episode show, quick season switch, tap E4 before its mint completed (preempt + spinner + await), S3E4 quality menu with Auto pref, long episode names/overviews ellipsized, unavailable rung dim badges, emulator 1080 cap vs TV 2160 logic, no quality found.
- Fixes:

| Before | After | Why |
|---|---|---|
| One top-of-Detail 1080P/4K pill row described S1E1/S3E1 while the tapped episode was E4; stale mintTop=2160 leaked into playback and auto-started a doomed 4K switch on vixsrc 720 | Series Detail has no top quality row; every episode tile shows its own small 720/1080/4K badges and amber spinner while checking (`qa/runs/from-consistent-fix-20261216-084616/04-s3_tiles_before_play_fixed.png`) | Quality is per episode; one header row cannot represent a 40-episode show and stale state broke E4 playback |
| Tile initially lit `✓4K` from source capability even on the 1080p-capped emulator while player capped at 1080p and picker omitted 4K (self-contradictory screenshot) | `EpisodeQuality.has(rung)` requires both source top AND deviceCap >= rung: corrected S1 tiles show `✓720 ✓1080`, `4K` dim (`qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png`); emulator plays 1080p with picker `Auto · 1080p, 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps)` (`qa/runs/from-consistent-fix-20261216-084616/05-s3e4_playing_menu_fixed.png`) | UI must never promise a quality the device cannot decode/select; TV deviceCap=2160 is the path that shows/plays 4K |
| Quality picker listed 4K but omitted 1080p on vixsrc-only S3E4 (and could insert saved/current 2160 as a fake rendition) | Picker rebuilt from actual master/ladder/tracks + proven vidfast top; emulator shows real rungs Auto/1080p/720p/480p; TV path adds 2160p + 1080p vidfast switch rows when missing/proven | Users must see every playable rendition and every proven upgrade source, never phantom pin rows |
| Series E4 opened vixsrc 480/720 first, then manual/automatic 4K retries looped forever on vidfast standby/fallback failures | Tap E4 promotes/awaits its own mint then opens vidfast-direct first (candidate order vidfast -> engine -> vixsrc); emulator plays `rend=1920x1080` at 6030 kbps; TV deviceCap opens 2160p; watchdog/fallback bounded with failed-target set and duplicate skip | User asked for best quality by default and no infinite 4K retry; failed sources must not loop |

## 2. Layout shift

- Shifts checked on load and after clicks: episode rows keep fixed thumbnail/number/title/runtime columns; three badges are fixed-height bordered mono chips (720/1080/4K) inside the row; a 10dp spinner occupies the same slot before checks appear. No row reflow when a badge changes from dim to `✓`.
- Before/after evidence per fix: `qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png` (checked state with 4K dim), `qa/runs/from-consistent-fix-20261216-084616/04-s3_tiles_before_play_fixed.png` (spinner state on S3 tiles); row heights and focus rectangle remain stable; title column still ellipsizes one line cleanly.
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
- Real-device caveat: emulator software decoder caps playback at 1920x1080; 3840x2160 vidfast playback and `✓4K`/2160p picker rows require a 4K-capable TV (deviceCap=2160) and still need TV hardware pass.
- Fixes:

| Before | After | Why |
|---|---|---|
| Series sheet showed checks only above episodes; D-pad browsing episodes gave no quality feedback per tile | Each episode tile shows amber spinner then small `✓720`/`✓1080` and dim `4K` on this 1080-capped emulator; TV deviceCap=2160 lights `✓4K`; TalkBack content-desc lists playable qualities | 10-foot scanability and consistency with what the device will actually play |
| Row tap launched immediately with stale E1 state and no visible waiting state | Tapped tile shows spinner while its own mint is promoted/awaited; button shows resolving state; then best source opens | User sees progress instead of broken/hung playback |

## 4. Motion review

- Easing: reused existing `SgSpinner` (linear 1000 ms 280-degree arc) only while an episode is checking; no new easing curves.
- Duration: spinner runs per episode until its own quality state resolves; check badges are static (no animation); switch-phase timeout remains 25s with bounded retry.
- Origin: n/a (inline status in the episode row).
- Interruptibility: leaving Detail cancels or drops background show prefetch; tapping an episode preempts warm jobs; pausing/backing out cancels pending work.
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
- Other invisible details: `DeviceCapabilities` drives `EpisodeQuality.deviceCapRung` so tile checks agree with player/picker; `tvPlaybackPending` stops other prefetch fallbacks competing with playback; `QualityMenuPolicy` pure-tested (11 tests); `VidfastMintCache` dedupes requests and drops zero-rung probes; `VidfastDirect` ignores stale playlist requests until the new page starts.
- Fixes:

| Before | After | Why |
|---|---|---|
| `openQualityMenu` merged `currentQuality`/pref into `present` and appended 4K unconditionally; after async parse it could delete even the 4K row | `QualityMenuPolicy.rows` separates actual stream variants from proven vidfast source switches; `rebuildQualityChoices` logs `qualitymenu present=... vidfastTop=... labels=...`; parsed master updates in place | Picker state derives only from measurable, device-playable facts |
| Tile checks used source capability only (showed ✓4K on a 1080p-capped device) | `EpisodeQuality.has(rung)` = sourceTop >= rung AND deviceCap >= rung; emulator shows ✓720/✓1080 with 4K dim; TV deviceCap=2160 path unchanged | The screenshot must never claim a quality that cannot play |
| Mint cache had one WebView/active job (6-entry LRU), serializing a whole show for minutes; stale probe could cache top=0 | 3-slot parked WebView pool + concurrent 3-worker priority queue + 160-entry LRU + `preferSeason` + preempt/exclude stale page requests; all seasons/episodes queued | Concurrent check/pre-mint without one WebView per episode or memory blow-up |
| E4 playback used stale Detail `mintTop`/`mintTarget` and auto-switched 4K; watchdog re-added identical vidfast attempts forever | `startTvEpisode` builds fresh per-episode request; candidate list vidfast first; failed target set + busy guard + duplicate fallback skip + bounded watchdog + settle suppressed during switch | Removes stale state and unbounded retry |

## Evidence

- User path driven: real app flow `qa/app_flow.py` Search "From" -> From (2026) Detail -> Season 1 tiles -> Season 3 -> Episode 4; captured in `qa/runs/from-consistent-fix-20261216-084616/` (S1 concurrent prefetch logs + corrected tiles; `premint done ... ep=3/4 top=2160p rungs=2160/1080/720/480 dt=7091ms`, `play tap ... tvBest=1 vidfast=2160p`, `player attempt=0 backend=vidfast-direct ...`, menu `Auto · 1080p, 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps)`).
- Persisted state seeded: `pm clear` fresh app data, default/Auto quality, Season 3 selected; all 40 From episodes seeded checking then prefetched; emulator deviceCap=1080.
- Screenshots inspected and presented: `qa/runs/from-consistent-fix-20261216-084616/03-s1_tiles_checked_fixed.png`, `qa/runs/from-consistent-fix-20261216-084616/04-s3_tiles_before_play_fixed.png`, `qa/runs/from-consistent-fix-20261216-084616/05-s3e4_playing_menu_fixed.png`; before-fix menu `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png`.
- Runtime evidence: logcat `IvriirDiag` shows concurrent `premint start ... src=show slot=0/1/2` same second; `episode quality ... top=2160p src=vidfast-direct`; corrected tiles show ✓720/✓1080 and dim 4K because deviceCap=1080; final S3E4 play `backend=vidfast-direct`, menu no 4K row because devCap=1080; no watchdog/settle loop. `qa/test_nav.py` 5 pass; `EpisodeQualityPolicyTest` 11 pass + existing suite; Bad Day movie real flow `rend=1920x1080`.
- Axe / accessibility: n/a for native Compose; TalkBack content-desc on badge row only announces device-playable qualities plus existing live-region strings.
- Unit / integration / build: `gradle testReleaseUnitTest assembleRelease` BUILD SUCCESSFUL; emulator install lastUpdateTime 2026-12-16 13:45:57 local (`emulator-5554` only).
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md`, `memory/Ivriir/current-state.md`.
