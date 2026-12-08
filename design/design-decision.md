# Design decision — Search-and-play home (Ivriir language)

- Study: `ivriir-home` (`utility/design-chooser/studies/ivriir-home/`)
- Chosen: `c` — Signal Guide
- Date: `2026-12-07`
- Mode: `identity`
- Reviewer: workspace owner

## Why this direction

Signal Guide won because Ivriir's actual promise is operational, not theatrical: it only shows what
the engine says is playable, and it fails over silently. A live instrument board — status strip,
readable rows with explicit progress and remaining time, small quality indicators — tells the truth
at a glance and gives a couch user the fastest path to "resume" without decoration competing for the
D-pad. It beat the two safe shelves (A, F) on honesty and information, and beat the filmic B on
scan speed.

## What to keep from the others

| Direction | Keep |
|---|---|
| a | The billboard's restrained warmth; the amber accent as a secondary signal. |
| b | The confidence of a single hero focus at 10 feet; large, legible title type. |
| c | (chosen) |
| d | The humane spacing and strong text hierarchy; not the light surface as the default. |
| e | The tab/channel rail as an optional secondary nav idea for the catalogue. |
| f | Strict alignment and equal-weight comparison when a shelf is about scanning, not drama. |

## Visual contract

### Type

- Display: system sans (ui-sans-serif), heavy for titles, tight tracking.
- Text: system sans, 13–15px body.
- Mono: ui-monospace for all labels, status, counts, metadata, timestamps.
- Scale: 11 / 12 / 13 / 14 / 20 / 30 / 34 (board, not magazine).
- **TV mapping (implemented 2026-12-08):** the web scene scale is in px at 1440; Compose uses
  the shared `ST` object — display **24sp**, over-video title **20sp**, value **14sp**, body
  **13sp**, section **12sp**, label **11sp**, meta **10sp**, micro **9sp**. **Home is the
  reference**; every page uses these values, and art sizes are role-based (`artHero` 100dp,
  `artTile` 96dp, `artPoster` 120dp). Do not reintroduce per-screen sizes.

### Color — light

- Page: `#f5f7f6`
- Surface: `#ffffff`
- Text: `#0e1512`
- Muted: `#5b6b64`
- Border: `#d7e0db`
- Accent (signal): `#0b6a3f` (AA on white ≤ 4.5 in bold/text uses `#0b6a3f`)
- Status: live = signal green; warning = amber `#8a4e08`.

### Color — dark

- Page: `#080b0a`
- Surface: `#0e1310`
- Text: `#d8e6df`
- Muted: `#6f857b`
- Border: `#1d2a24`
- Accent (signal): `#3ddc84`, ink on signal `#04150c`
- Status: warning = `#e3a63c`.

### Space, radius, elevation

- Spacing rhythm: 8-point (4 / 8 / 12 / 16 / 24).
- Radius: 0 — hard instrument edges.
- Elevation: hairlines and surface lightness only; no shadows.

### Motion

- Principles: state changes only; a live dot pulse on the status strip.
- Duration/easing: 120–160ms ease.
- Reduced motion: freeze the pulse, no transitions.

### Components and patterns

- Navigation: persistent status strip (mark, live state, counts, UPDATE, SEARCH); channel index.
- Primary action: PLAY / LAUNCH — a solid signal block.
- Data display: timetable rows with meter bars and remaining time; grid of posters with quality tags.
- Forms: none on Home.
- Empty/loading/error: dashed bordered slot with mono copy; live engine error line.

## Implementation notes

- Stack: Compose for TV (later). This scene is the web-fidelity contract.
- Files: `apps/ivriir/language/tokens.css`; page studies under `studies/ivriir-<page>/`.
- Risks: dark-only bias (light must stay legible); mono at 10 feet needs measured sizes; glow
  fatigue — keep the signal to one hue.
- Deviations from the scene (and why): none at the language level.

## Evidence

- Scene: `studies/ivriir-home/directions/c.tsx` (+ `.css`)
- Viewer state: verified 24/24 across all six; chosen 2026-12-07.
- Screenshots: `studies/ivriir-home/evidence/c-{desktop,mobile}-{light,dark}.png`
- Parity diff: **all five pages implemented 2026-12-08** — Home (C), Search (B), Player (A),
  Navbar (B, collapsible, never on Player), Detail (A, Poster + Spec + real episode shelf);
  the Detail primary action also uses the signal button. Evidence in `qa/design-2026-12-08/`
  and `design/polish-2026-12-08.md`.
