# Polish report - series episode quality tiles, best-quality playback, fixed quality picker

- Date: 2026-12-16
- Repo / route(s): `Ivriir/` - Series Detail episode shelf, show-wide quality prefetch, Player quality picker, best-quality default playback
- Viewport(s): 1920x1080 Fire TV layout (960x540 dp, density 2.0)
- Theme(s): dark (Signal Guide, locked `ivriir-detail` / `ivriir-player`)
- Device: Android TV emulator (`emulator-5554`, Android 9 / API 28, software decode); living-room TV untouched for this pass
- Persisted state or fixture: fresh app data (`pm clear`), real Search "From" -> Detail -> Season 3 -> Episode 4; default/Auto quality preference; emulator software decoder caps actual playback at 1080p while source capability is 2160p
- Workflow: Polish Your Product - five passes in order (break-ui -> fix-layout-shift -> mobile-native -> review-animations -> emil-design-eng)
- Related evidence: `design/visual-proof-2026-12-16-episode-quality.md`; `qa/runs/from-prefetch-check-20261216-075844/`, `qa/runs/from-final-e4-20261216-082059/`, `qa/runs/from-s3e4-exact-20261216-070455/`, `qa/runs/from-episode-prefetch-20261216-074422/`

## Verdict

- Ready for emulator sign-off (and TV hardware verification of 2160p decode). Every series episode tile carries its own small 720/1080/4K badges with an amber spinner while its sources are checked, all episodes of all seasons are queued through a 3-worker vidfast mint pool, tapping an episode opens its proven best source (vidfast-direct first, never vixsrc while vidfast has 1080/4K), and the quality picker lists only real stream renditions plus proven source-switch rows.
- Remaining P0/P1: none on emulator. TV AFTMM 4K hardware decode of this build still needs the final TV pass; TV was not touched in this session.
- Passes not applicable and why: none skipped. Mobile-native is read as 10-foot TV remote ergonomics (D-pad focus, no touch/zoom). No new palette/type was introduced.

## 1. Break UI - worst-case data

- Demo data / worst-case toggle path: `From` TV series (TMDB 124364), 4 seasons x 10 episodes = 40 episodes; Season 3 selected, Episode 4 opened immediately while prefetch still running; S3E1/S3E2/S3E3/S3E5 earlier episodes; missing/failed vidfast mint falls back to vixsrc 720; 3840x1600/3840x2076 cinema 4K normalized through standardRung; 720-only vixsrc source before vidfast mint settles.
- Cases exercised: 40-episode show, quick season switch, tap E4 before its mint completed (preempt + spinner + await), s3e4 quality menu with Auto pref, long episode names/overviews still ellipsized, unavailable rung dim badges, low-quality fallback source, emulator 1080 cap.
- Fixes:

| Before | After | Why |
|---|---|---|
| One top-of-Detail 1080P/4K pill row described S1E1/S3E1 while the tapped episode was E4; stale mintTop=2160 leaked into playback and auto-started a doomed 4K switch on vixsrc 720 | Series Detail has no top quality row; every episode tile in the season shows its own small 720/1080/4K badges and amber spinner while checking (`qa/runs/from-prefetch-check-20261216-075844/s3_switch_2s.png`) | Quality is per episode; one header row cannot represent a 40-episode show and stale state broke E4 playback |
| Quality picker listed 4K but omitted 1080p on vixsrc-only S3E4 (and could insert saved/current 2160 as a fake rendition) | Picker rebuilt from actual master/ladder/tracks + proven vidfast top: emulator `Auto · 1080p, 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps)`; TV device adds 2160p (4K) and 1080p vidfast switch rows when missing (`qa/runs/from-final-e4-20261216-082059/e4_playing_later.png`) | Users must see every playable rendition and every proven upgrade source, never phantom pin rows |
| Series E4 opened vixsrc 480/720 first, then manual/automatic 4K retries looped forever on vidfast standby/fallback failures | Tap E4 promotes/awaits its own mint then opens vidfast-direct first (candidate order vidfast -> engine -> vixsrc); emulator plays `rend=1920x1080` at 6030 kbps; TV deviceCap opens 2160p; watchdog/fallback bounded with failed-target set and duplicate skip | User asked for best quality by default and no infinite 4K retry; failed sources must not loop |

## 2. Layout shift

- Shifts checked on load and after clicks: episode rows keep their fixed thumbnail/number/title/runtime columns; the three badges are fixed-height bordered mono chips (720/1080/4K) inside the row; a 10dp spinner occupies the same slot before checks appear. No row reflow when a badge changes from dim to `✓`.
- Before/after evidence per fix: `qa/runs/from-prefetch-check-20261216-075844/s3_switch_2s.png` (spinner state) and `qa/runs/from-episode-prefetch-20261216-074422/05-detail_4s_spinners.png` (checked state); row heights and focus rectangle remain stable; title column still ellipsizes one line cleanly.
- CLS or measured shift values: native Compose TV, no browser CLS; row grid remains 1920x1080 density 2.0; focus ring stays a constant 2dp border.

| Before | After | Why |
|---|---|---|
| No per-episode quality indicators; top pill row changed width as status text changed | Constant-width small badges (720/1080/4K) + fixed spinner slot in each row; no row height change | Predictable scan across all episode tiles without layout jumps |
| Large top pill row consumed vertical header space for series with one inaccurate promise | Removed for series; header is tighter; episodes carry the state | Reduce misleading header chrome and give episodes the information |

## 3. Mobile native

- Inputs do not zoom the page: n/a for native Android TV remote; no touch input or browser zoom.
- Safe areas / home indicator / notch respected: n/a; existing 22dp horizontal detail padding retained; all badges stay inside the row bounds at 1920x1080.
- Hover styles gated: n/a; TV D-pad focus only.
- Touch targets, scroll locking, keyboard avoidance, sticky hovers: n/a; episode row remains the single OK target (2dp signal focus border); badges expose a content description (`Checking qualities` / `720p, 1080p, 4K`).
- Real-device caveat: emulator software decoder caps playback at 1920x1080; 3840x2160 vidfast playback is architecture-verified by deviceCap=2160 pin logic but needs TV hardware pass.
- Fixes:

| Before | After | Why |
|---|---|---|
| Series sheet showed checks only above episodes; D-pad browsing episodes gave no quality feedback per tile | Each episode tile shows amber spinner then small ✓720/✓1080/✓4K icons; TalkBack content-desc names qualities | 10-foot scanability and parity with player capabilities |
| Row tap launched immediately with stale E1 state and no visible waiting state | Tapped tile shows spinner while its own mint is promoted/awaited; button shows resolving state; then best source opens | User sees progress instead of a broken/hung playback |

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
| Long silent mint/switch wait read as a hang; settle check fired FAILED while a source switch was still in flight | Per-episode spinner + `switchUi` pending phases suppress premature FAILED settle; bounded watchdog stops repeated same-source retries | Progress is visible and failure is honest, not a loop |

## 5. Design engineering details

- Press / active states: existing episode row focus ring and selected signal bar preserved; badges use Signal Guide line/signal/muted tokens with signal-tinted background for available rungs.
- Tooltip delays and instant subsequent hovers: n/a.
- Alignment, spacing, optical corrections: chips use 3dp gaps, 3dp horizontal / 1dp vertical padding, 8sp monospace labels, aligned with the runtime column; row compact rhythm retained.
- Other invisible details: `tvPlaybackPending` stops other prefetch fallbacks from competing with playback; `QualityMenuPolicy` is pure-tested (10 tests); `VidfastMintCache` dedupes requests and drops zero-rung probes; `VidfastDirect` ignores stale playlist requests until the new page starts.
- Fixes:

| Before | After | Why |
|---|---|---|
| `openQualityMenu` merged `currentQuality`/pref into `present` and appended 4K unconditionally; after async parse it could delete even the 4K row | `QualityMenuPolicy.rows` separates actual stream variants from proven vidfast source switches; `rebuildQualityChoices` logs `qualitymenu present=... vidfastTop=... labels=...`; parsed master updates in place | Picker state derives only from measurable facts |
| Mint cache had one WebView/active job (6-entry LRU), serializing a whole show for minutes; stale probe could cache top=0 | 3-slot parked WebView pool + concurrent 3-worker priority queue + 160-entry LRU + `preferSeason` + preempt/exclude stale page requests; all 4 seasons/40 episodes queued at once | Meets concurrent check/pre-mint requirement without one WebView per episode or memory blow-up |
| E4 playback used stale Detail `mintTop`/`mintTarget` and auto-switched 4K; watchdog re-added identical vidfast attempts forever | `startTvEpisode` builds fresh per-episode request; candidate list vidfast first; failed target set + busy guard + duplicate fallback skip + bounded watchdog + settle suppressed during switch | Removes lie/stale state and unbounded retry |

## Evidence

- User path driven: real app flow `qa/app_flow.py` Search "From" -> From (2026) Detail -> Season 3 -> Episode 4/5; captured in `qa/runs/from-final-e4-20261216-082059/` (mint done `ep=3/4 top=2160p rungs=2160/1080/720/480 dt=11652ms`, `play tap ... tvBest=1 vidfast=2160p`, `player attempt=0 backend=vidfast-direct ... rend=1920x1080`, quality menu labels `Auto · 1080p, 1080p (6030 kbps), 720p (3057 kbps), 480p (1298 kbps)`).
- Persisted state seeded: `pm clear` fresh app data, default quality (Auto/unset), no tv_ force; Season 3 selected; all 40 From episodes seeded checking then prefetched.
- Screenshots inspected and presented: `qa/runs/from-s3e4-exact-20261216-070455/04-s3e4_auto_menu.png` (old broken menu), `qa/runs/from-prefetch-check-20261216-075844/s3_switch_2s.png` and `qa/runs/from-prefetch-check-20261216-075844/s3_switch_20s.png` (per-episode spinners, S3 tiles), `qa/runs/from-episode-prefetch-20261216-074422/05-detail_4s_spinners.png` (checked tile icons), `qa/runs/from-final-e4-20261216-082059/e4_playing_later.png` (From S3E4 playing vidfast-direct 1080p and fixed menu).
- Runtime evidence: device logcat `IvriirDiag` shows concurrent `premint start ... src=show slot=0/1/2` at the same second, `premint preempt season=3`, `premint done ... top=2160p rungs=2160/1080/720/480`, zero failures/top0 in fresh prefetch run `from-prefetch-check-20261216-075844`, no watchdog/settle loop in final playback log; `qa/test_nav.py` 5 pass; unit tests `EpisodeQualityPolicyTest` 10 pass plus existing suite; Bad Day movie real-flow moved from 720p to `rend=1920x1080` after best-preference fix.
- Axe / accessibility: n/a for native Compose; TalkBack semantics added on badge row (`Checking qualities` / quality list) and existing live-region strings preserved.
- Unit / integration / build: `gradle testReleaseUnitTest assembleRelease` BUILD SUCCESSFUL; emulator install lastUpdateTime 2026-12-16 13:20:37 local (`emulator-5554` only).
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md`, `memory/Ivriir/current-state.md`.
