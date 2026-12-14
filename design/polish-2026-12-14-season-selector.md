# Polish report — Ivriir season selector and one resolving state

- Date: 2026-12-14
- Repo / route(s): `Ivriir/` — Detail (series), readiness pill, PLAY button
- Viewport(s): 1920×1080 (Fire TV layout, emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator, windowed `-gpu off`
- Persisted state or fixture: normal launch, Search → series → Detail
- Workflow: Polish Your Product — five passes
- Related evidence: `qa/runs/loading-4s.png`, `loading-10s.png`, `season-menu.png`,
  `season-2.png`, `hotd-menu.png`, `hotd-s3.png`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad only).

## 1. Break UI — worst-case data

- Worst case for a season picker is a 24-season daily show with three-digit episode counts
  (Watch What Happens Live, tmdb 22980: S12 206, S13-S18 208-209, S24 1).
- Worst case for the resolving state is a title with no source anywhere (same show).
- Both captured; House of the Dragon (3 seasons) is the small case.

| Before | After | Why |
|---|---|---|
| SEASON `‹ S1 ›` + EPISODE `‹ E1 ›` boxes (two steppers, "OF 24" each) | `SEASON 1 ▾` control in the shelf header, `OK = SELECT · BACK = CLOSE` | the episode shelf already is the episode picker; the steppers duplicated it and took the space a season picker needs |
| 24 seasons in the old stepper meant 23 presses | 6-column grid, S1-S24 in 4 rows | one screen, no scrolling for 24 seasons |
| `206 EP` wrapped to two lines in the 6th column (fixed 128 dp cells + gaps exceeded the panel, so `Row` measured the last cell with the leftover width) | weighted cells: six slots per row, each `weight(1f)` | the last column can never be squeezed at any width; partial rows are padded with weighted spacers so short season lists stay aligned |
| `… CHECKING SOURCES` → `NO CACHED SOURCE` + `CHECK AGAIN` → `✓ PLAYABLE` | `⟳ RESOLVING SOURCE · Ns` (spinner) → `✓ PLAYABLE` | one loading state; CHECK AGAIN only after the wait actually expires |

## 2. Layout shift

- Removing the stepper row and the "N EPISODES IN SEASON" line moves PLAY up by ~94 dp; the page
  is shorter and the shelf header now carries the season, count and hint in one row.
- The season grid expands in place (no overlay), so opening it pushes the episode rows down by
  its height; closing it restores the exact prior layout. No measured jitter.
- Opening the picker focus-scrolls the selected cell into view; BACK returns focus to the control.

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface.

## 4. Motion review

- One animation added: a 280° arc rotating once per second, used in the resolving pill and inside
  the disabled PLAY button. It stops as soon as the state leaves resolving.
- Master motion list search: `python workspace/motion/search-motion.py "spinner loader loading"`
  returns React component libraries (closest: 21st.dev loader-spinner). None compile in Compose for
  TV, so the spinner is drawn locally from first principles (Canvas + rotation), matching the
  signal palette and 1 px strokes.

## 5. Design engineering details

- Season state is owned by Detail (`seasonIdx`), the picker is local (`menuOpen`), and BACK closes
  the picker before it leaves the page (`BackHandler(enabled = menuOpen)`).
- The grid uses weighted cells and a fixed six slots per row (missing cells become weighted
  spacers). A fixed dp width is what let the last column collapse in the first build; width now
  comes from the row, not from a constant.
- Opening via ENTER requests focus on the current season cell (verified S1 and S3); opening via a
  touch tap leaves focus on the header because the tap re-focuses the touched node — touch is not a
  TV input, so this is accepted.
- `Stepper` and `StepButton` were deleted (no other callers).
- The resolve sequence is engine (`/v1/play`, 135-354 ms) → vixsrc on device (405 ms miss,
  776-823 ms hit) → runner queue with a 3 s poll to 180 s. The app never shows CHECK AGAIN while
  the poll is alive; only an expired wait does.

## Evidence

- User path driven: Search → Watch What Happens Live → resolve (spinner 2s → 9s) → open the season
  picker → S2 (29 episodes) and S3 (8 episodes); Search → House of the Dragon → PLAY S1 E1 cached,
  picker S1/S2/S3, S3 selected at 823 ms.
- Screenshots inspected and presented: `loading-4s.png`, `loading-10s.png`,
  `season-grid-final.png` (24 seasons, equal columns), `season-2.png`, `hotd-menu.png`,
  `hotd-s3.png`. `season-menu.png` is the pre-fix build and is kept only as the before image.
- Logs: `detail vixsrc tmdb=94997 season=3 ep=1 hit=true ms=823`; `season menu open=true`;
  `contract detail rung=1080 kbps=4692 season=1 ep=1`.
- Build: `assembleRelease` green; installed on the emulator.
- No new visual direction: correction inside the locked C — Signal Guide language, so no new
  language study.
