# Polish report — Ivriir Detail source readiness

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — Detail (movie and series), PLAY button, readiness pills
- Viewport(s): 1920×1080 (Fire TV layout, emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator, windowed `-gpu off`
- Persisted state or fixture: normal launch, Search → title → Detail
- Workflow: Polish Your Product — five passes
- Related evidence: `qa/runs/detail-playable.png`, `qa/runs/nosource-3s.png`,
  `qa/runs/nosource-retry.png`, `qa/runs/play-vixsrc2.png`, `qa/runs/detail-cached.png`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad only); **motion** (no animation
  added — the pill changes state instantly).

## Why this pass exists

A Detail page for a title the engine has not cached sat on `… CHECKING SOURCES` for the full
180 s, then said `NO CACHED SOURCE`. Measured on the emulator 2026-12-14:

- `/v1/play` itself is fast: 135-354 ms from the host, and the app's first call lands in the same
  range. The engine is not the slow part.
- "Watch What Happens Live" (tmdb 22980): vixsrc answers 404 in 405 ms, cinesrc's page answers 200
  but no media is captured, and the GitHub runner delivered nothing after 180 s
  (`resolve done tmdb=22980 waited=180s hls=false candidates=0 rung=0`). There was never a source
  to load.
- Worse: Detail never asked vixsrc, even though vixsrc answers from the device in 0.2-0.8 s. The
  Dark Knight (155) was marked `NO CACHED SOURCE` and its PLAY button could only ever say
  `CHECK AGAIN` — while `start()` would have played it through `vixsrc-direct`.

## 1. Break UI — worst-case data

- Worst cases: an uncached movie that vixsrc carries, an uncached 24-season series that nothing
  carries, and a cached series. All three captured.
- The 24-season series is the stress case: long title, stepper row, 22-episode shelf. Adding a
  third pill (`⟳ RESOLVING`) must not wrap or push the play row.

| Before | After | Why |
|---|---|---|
| `… CHECKING SOURCES` for 180 s, then `NO CACHED SOURCE` | `NO CACHED SOURCE` + `⟳ RESOLVING` as soon as the device check and queue POST return (~1.5 s), CHECK AGAIN live | the truth was available immediately; the poll stays in the background |
| The Dark Knight / Game of Thrones / Breaking Bad: `NO CACHED SOURCE`, PLAY unreachable | `✓ PLAYABLE` in 776-793 ms, PLAY opens `vixsrc-direct` | Detail now asks vixsrc from the device before declaring the title missing |
| Cached series (HOTD): unchanged | unchanged — `PLAY S1 E1`, cinesrc 1080p | the device check only runs when the engine has no master or candidate |
| CHECK AGAIN pulled focus and scrolled the poster out of view | focus stays on the page; ENTER retries; D-pad can still reach the button | the jump happened the moment the uncached state appeared, ~2 s in |

## 2. Layout shift

- The pill row is one row of three; adding `⟳ RESOLVING` does not change its height.
- The Detail column no longer scrolls when the uncached state appears (the focus jump is gone), so
  the poster, title and spec stack stay where the user opened them.
- Cached titles keep the existing behaviour: PLAY takes focus once armed.

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface.

## 4. Motion review

- No motion added. The pill swaps text instantly; no spinner was introduced (the amber `⟳` is a
  static glyph, consistent with the rail's `4K —` pills).

## 5. Design engineering details

- The device source is only attempted when `/v1/play` returns no master, no candidate and no stored
  ladder, so a cached title pays no extra round trip.
- `start()` now resolves vixsrc before the "no option row" bail and treats `best` as nullable
  (`best?.embedUrl`, `best?.provider`), so a title with an empty options list can still play.
- `resolvePolling` is separate from `resolveState`, so the badge can say "nothing cached" and
  "still resolving" at the same time and flip to PLAYABLE without a re-press.
- ENTER on the page retries via `onKeyEvent` (bubbled), so a focused stepper or button keeps its own
  ENTER; the retry no longer needs focus.

## Evidence

- User path driven: Search → title → Detail → PLAY, for The Dark Knight (vixsrc), House of the
  Dragon (cached cinesrc) and Watch What Happens Live (no source).
- Screenshots inspected and presented: `detail-playable.png`, `nosource-3s.png`,
  `nosource-retry.png`, `play-vixsrc2.png`, `detail-cached.png`.
- Logs: `detail vixsrc tmdb=155 ... hit=true ms=776`; `player attempt=0 backend=vixsrc-direct ...
  state=3 rend=1280x534`; `detail vixsrc tmdb=22980 ... hit=false ms=405`;
  `resolve done tmdb=22980 waited=180s hls=false`.
- Build: `assembleRelease` green; installed on the emulator.
- No new visual direction: correction inside the locked C — Signal Guide language, so no new
  language study. No motion-list entry applies because nothing animates.
