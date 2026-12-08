# Design decision — Search

- Study: `ivriir-search` (`utility/design-chooser/studies/ivriir-search/`)
- App: **Ivriir** (`ivriir`)
- Locked language: Signal Guide (C)
- Chosen: **B — Oversized Query**
- Date: 2026-12-07
- Mode: structure
- Role: premium

## Why this direction

Oversized Query makes the field the unmistakable hero, which matters most on a TV remote: typing is
the expensive action, so the field should own the screen and results should stay quiet beneath it.
It beat the plain list on focus and the table on approachability.

## What to keep from the others

| Direction | Keep |
|---|---|
| A Query + List | The plain dense result rows for large result sets. |
| C Query Rail | The live status line ("resolving in background"). |
| D Best Match | The emphasis treatment for the top hit. |
| E Poster Wall | The poster grid when the query is broad. |
| F Result Table | The tabbed filters (All / Films / Series / 4K). |

## Visual contract

Inherits `apps/ivriir/language/tokens.css` (Signal Guide). No new palette or type.

- Layout: oversized field (~28px text) centered in a 940px column; results in a two-up grid below.
- Field: bordered surface, mono value, blinking signal caret.
- Results: 32px art, title + mono meta, quality tag right.
- Mobile: single-column grid, 24px padding.

## Implementation notes

- Stack: Compose for TV (later). Scene: `directions/b.tsx` + `b.css`.
- Risks: the field must not push results off-screen on short viewports; debounce stays.
- Deviations: none.

## Evidence

- Scene: `studies/ivriir-search/directions/b.tsx`
- Screenshots: `studies/ivriir-search/evidence/b-{desktop,mobile}-{light,dark}.png`
- Verified 24/24.
