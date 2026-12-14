# Polish report — Ivriir quality pills, 1080 mint, in-flight swap

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — Detail readiness pills, `start()`, player mint/swap path
- Viewport(s): 1920×1080 (Fire TV layout, emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator, windowed `-gpu off`
- Persisted state or fixture: Auto quality (0), Only Murders in the Building S2E1 (vixsrc 720, vidfast 1040)
- Workflow: Polish Your Product — five passes, in order
- Related evidence: `qa/runs/s2-spin.png`, `qa/runs/detail-focus.png`,
  `qa/runs/inflight-v2.png`; logcat `premint consumed`, `swap trigger=proactive`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad only); **motion** beyond the existing
  resolve spinner (nothing new animates).

## 1. Break UI — worst-case data

- Worst cases: a 720-only source with a 1080 mint running; the same after the mint; a cached 1080
  source; a title whose vidfast ceiling is 1040 (not exactly 1080); pressing PLAY mid-mint.
- Cases exercised on the real Search → Detail → season dropdown → PLAY path.

| Before | After | Why |
|---|---|---|
| `✓ PLAYABLE · 4K —` — no height evidence for the user | `✓ 720P · ✓ 1080P · 4K —` | one pill per quality, each driven by the contract rung, the parsed vixsrc master, or the mint's real top |
| vixsrc-only 720 titles stayed at 720 | 1080 mint consumes and swaps to vidfast **1920×1040** | vidfast carries 1080-class for these titles; Detail now targets it |
| PLAY waited for the mint (or never upgraded) | PLAY opens the current 720 source and swaps when the mint lands | `premint peek → open contract, swap when it lands`; measured blackout **2656 ms** |
| a 1920×1040 master read as “not 1080” and the mint pill flipped to `1080P —` | rung normalization: 1040 → 1080-class | heights are compared via `qualityRung`, never raw |
| 4K was proven absent but the watchdog still asked 2160 (`FAILED target=2160p`) | switch clamp to the known top; a 2160 request on a 1080 source is skipped | no wasted blackout or fake 4K attempt |
| a saved 2160 preference on a 1080 source initialized the quality target to 2160, and the 12 s settle check announced `FAILED 2160 (4K)` over healthy 1080p | the target starts at the source's contract (1080); 2160 requests are clamped or refused | the OSD stays `1080p` with no failure banner (The Simpsons S37E1) |
| every re-open or episode switch re-minted (10–20 s) | the minted URL is kept for the session (6-entry LRU, 20 min TTL); `take()` no longer clears it | re-selecting S5 logged `detail mint season=5 state=2` with no `premint start` |
| standby gate sized from the saved 4K preference → `allowStandby=false`, 6.2 s fallback | sized from the switch target (1080) → `allowStandby=true`, 2.66 s | minimal blackout for a 1080 upgrade |

## 2. Layout shift

- The pill row is still one row: three pills (`720P`, `1080P`, `4K`) vs the old two
  (`PLAYABLE`, `4K —`); the height is unchanged and nothing reflows when the mint completes.
- The spinner occupies the pill's existing left padding; no width jump beyond the label text.
- No content below the pills moved in any capture (poster, title, PLAY, shelf).

| Before | After | Why |
|---|---|---|
| two pills, one generic | three pills, fixed slots | predictable row; state changes swap text only |
| spinner appears inside the pill | same padding, text swaps | no layout shift |

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface. Touch was used only by the test harness.

## 4. Motion review

- No new motion. The resolve spinner (280° arc, 1 s linear) already exists and is reused by the
  minting pill; it stops when the mint settles.
- The in-flight swap uses the existing standby handoff; no new animation was added.

## 5. Design engineering details

- One mint target replaces the 4K-only gate: `mintTarget` is 2160 when 4K is wanted, 1080 when the
  source tops out below 1080, else 0. The mint reports the true ceiling and every consumer reads it.
- `VixsrcDirect` now parses `RESOLUTION=` from the master it already fetches, so the Detail knows a
  vixsrc title's real top (720) without an extra request.
- `qualityRung` normalizes 1920×1040 to 1080-class for pills, targets, the mint cache acceptance,
  the switch clamp and the ceiling guard.
- `PlayRequest` carries `proactiveTarget` and `mintTopKnown`; `allowProactive4k` is false whenever
  Detail ran the mint, so the player cannot start a second one.
- `currentQuality` starts at the source's contract when the saved preference is higher, so the
  12 s settle check cannot fail a 2160 target that this source never had. `applyQuality` refuses a
  4K request on an already-vidfast 1080 source, and `startVidfastSwitch` clamps to the cache's
  real top.
- `VidfastMintCache` is a 6-entry LRU with a 20-minute TTL: a completed mint is kept after PLAY and
  across Detail visits, so re-opening the same episode skips the WebView entirely. Expired entries
  are dropped so a stale token is never handed to the player.
- `startVidfastSwitch` clamps any request above the known top, and retargets a 4K ask to a
  1080-class mint instead of aborting when the mint proves 1040/1080.
- The standby decoder gate now sizes from the switch target, not the saved preference.

## Evidence

- User path driven: Search → “only murders” → Only Murders → season dropdown → S2 → PLAY while
  the mint spinner was running.
- Persisted state seeded: Auto quality (`quality_height=0`) and a Continue Watching entry for
  Only Murders S1E1 on the installed release build (emulator data, not a fresh install).
- Screenshots inspected and presented: `s2-spin.png` (720 ✓, 1080 spinner, 4K —),
  `detail-focus.png` (720 ✓, 1080 ✓, 4K —), `inflight-v2.png` (vidfast 1920×1040 playing) —
  presented natively in the session reply.
- Runtime evidence: logcat `premint consumed by swap top=1040p`;
  `swap-mint asked=1080p top=1040p kind=master http=200`;
  `swap-handoff 1920x1080 instances=32 allowStandby=true`;
  `swap trigger=proactive ... blackout_ms=2656 total_swap_ms=13369 outcome=committed`.
- Report linked from session and current-state: `memory/Ivriir/session-2026-12-13-1227.md` and
  `memory/Ivriir/current-state.md` link this file.
- Build: `assembleRelease` green; installed on the emulator.
- No new visual direction: correction inside the locked C — Signal Guide language, so no new
  language study.
