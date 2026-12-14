# Polish report — Ivriir shared top navbar

- Date: 2026-12-13
- Repo / route(s): `Ivriir/` — Home, Search, Detail, Player
- Viewport(s): 1920×1080 (Fire TV layout, emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator, windowed `-gpu off`
- Persisted state or fixture: normal launch (no QA OSD), From S1E1 for the player
- Workflow: Polish Your Product — five passes
- Related evidence: `qa/runs/navbar-home.png`, `navbar-search.png`, `navbar-detail.png`,
  `navbar-player.png`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad only); **motion** (no animation
  added).

## 1. Break UI — worst-case data

- The old status strip lived inside the Home content column, so the rail width read as dead space
  after `SEARCH`; the `80 TITLES` count was noise. Search and Detail had different strips.
- Now one `SgStatusStrip` is hoisted above the content+rail row and spans the **full width** on
  every page except the Player. Home has no title count; Search keeps its useful result count.
- Worst cases: Search with 23 results, Search empty, Detail for a series, Player. All shown.

| Before | After | Why |
|---|---|---|
| `navbar-home` old layout: count `80 TITLES`; actions ended at the content edge with the rail's width after them | full-width bar, `ENGINE LIVE` only, `UPDATE / SEARCH` at the far right | one navbar, no dead gap, no count |
| Search had its own `IVRIIR SEARCH … HOME` strip | same shared bar, `23 RESULTS`, action becomes `HOME` | one grammar across pages; the Search result count is still visible |
| Player had no bar | unchanged: no bar on the Player | full-bleed picture; the OSD owns the screen |

## 2. Layout shift

- The bar is above the content+rail row; it does not reflow page content. No measured shift.
- No page content was resized; the Player is untouched.

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface.

## 4. Motion review

- No motion added; the bar is a static strip.

## 5. Design engineering details

- The bar's actions are right-aligned (`UPDATE` then `SEARCH`/`HOME`) with the same 18 dp padding;
  the previous post-Search dead space was the rail's width, not a control gap.
- `SEARCH` becomes `HOME` on the Search page (it returns Home); on Home/Detail it opens Search.
- `UPDATE` on a non-Home page returns Home and triggers the Home update check there, so the
  existing update prompt/download flow is reused rather than duplicated.
- The Home title count is removed; the Search result count stays in the bar.

## Evidence

- User path driven: normal launch → Home; Search with `from`; Detail for From S1E1; Player at the
  intro.
- Screenshots inspected and presented: `navbar-home.png`, `navbar-search.png`,
  `navbar-detail.png`, `navbar-player.png`.
- Build: `assembleRelease` green; installed on the emulator.
- Axe: not applicable (native Compose TV).
