# Visual proof — Ivriir quality pills and the in-flight 1080 mint

- Date: 2026-12-14
- Harness/driver: adb (`emulator-5554`) + the app's own D-pad flow; logcat `IvriirDiag`
- App URL: native Android TV app `com.ivriir.tv` (no URL)
- User viewport: 1920×1080, Fire TV layout, windowed emulator `-gpu off`
- Persisted state seeded: Auto quality (`quality_height=0`), Continue Watching entry for
  Only Murders S1E1
- Runtime driver: adb input + `uiautomator`/screencap + logcat (Chrome DevTools does not apply to a
  native Compose app)

## Acceptance path

> From **Search**, click **Only Murders in the Building**, click the **season dropdown** and pick
> **S2**, then click **PLAY** while the 1080 pill is still spinning: expect the picture to start on
> the 720 source, swap to vidfast 1080-class with a short blackout, and the Detail pills to read
> `✓ 720P · ✓ 1080P · 4K —` with no 4K attempt.

## Visual matrix

| # | Path / state | Viewport | Expected | Screenshot | Result |
|---|---|---|---|---|---|
| 1 | Detail S2E1 while the 1080 mint runs | 1920×1080 | `✓ 720P`, spinner `1080P`, `4K —` | `qa/runs/s2-spin.png` | PASS |
| 2 | Detail S1E1, engine-cached 1080 | 1920×1080 | `✓ 720P`, `✓ 1080P`, `4K —` | `qa/runs/detail-focus.png` | PASS |
| 3 | PLAY pressed mid-mint | 1920×1080 | 720 starts, then 1920×1040 plays | `qa/runs/inflight-v2.png` | PASS |
| 4 | Swap timing and no 4K retry | logcat | `premint consumed`, `blackout_ms=2656`, no `asked=2160` | `qa/runs/inflight-v2.png` (log excerpt in Runtime evidence) | PASS |

## Runtime evidence

| # | Page / state | Console | Network | DOM/state assertion | Result |
|---|---|---|---|---|---|
| 1 | Detail S2E1, minting | native (logcat) errors: 0 | `/v1/play` → vixsrc 720; mint to vidfast | `detail mint target=1080p state=2 top=1040p` | PASS |
| 2 | Detail S1E1 cached | errors: 0 | `/v1/play` contract 1080 | `contract detail rung=1080 kbps=5692` | PASS |
| 3 | Player after swap | errors: 0 | vidfast `master.m3u8` | `player attempt=1 backend=vidfast-direct rend=1920x1040` | PASS |
| 4 | Swap bookkeeping | n/a | prefetch 2550 ms | `swap trigger=proactive mint_ms=6045 blackout_ms=2656 outcome=committed` | PASS |

## What I saw

- Entry: Search → Only Murders → Detail showed `✓ 720P`, a spinning `1080P` pill and `4K —` while
  the mint ran; PLAY kept the white focus ring.
- Result: pressing PLAY started the 720 vixsrc source, then the player switched to
  **vidfast 1920×1040** with a **2.66 s** blackout and no second mint (the Detail mint was consumed).
- Mobile/dark: dark C — Signal Guide; Android TV only.
- Console/network: no app errors; the mint used the existing WebView capture and the switch used
  the standby handoff (`instances=32 allowStandby=true`).
- Defects found: a 1920×1040 master initially read as “not 1080”; the standby gate sized from the
  4K preference instead of the 1080 target; the watchdog asked for 2160 after 4K was proven absent.
  All three fixed and re-verified.

## Fixes made

- Added `qualityRung` and used it for pills, targets, mint acceptance, the switch clamp and the
  ceiling guard (1040 counts as 1080-class).
- Detail now picks one mint target (1080/2160) and starts it as soon as the source is known; PLAY
  no longer waits for it.
- `PlayRequest` carries `proactiveTarget`/`mintTopKnown`; the player consumes the same mint and
  swaps; `allowProactive4k` is false when Detail ran the mint.
- `startVidfastSwitch` clamps requests above the known top, and retargets a 4K ask to the mint's
  1080-class top instead of aborting.
- The standby gate sizes from the switch target, not the saved preference.

## Evidence to present

- `qa/runs/s2-spin.png` — pills while minting.
- `qa/runs/detail-focus.png` — 720 + 1080 both checked on a cached title.
- `qa/runs/inflight-v2.png` — vidfast 1920×1040 playing after the in-flight swap.

## Remaining gaps

- The 2.66 s blackout is the existing standby handoff; no attempt was made to shorten it further.
- The 4K preference path (mint proves 1040) was exercised only through the watchdog clamp logic,
  not on a title with a real 2160 source.
