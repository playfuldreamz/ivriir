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

- Stack: Compose for TV. Scene: `directions/b.tsx` + `b.css`.
- Risks: the field must not push results off-screen on short viewports; debounce stays.
- Deviations: one, recorded under Implementation (2026-12-08) — the right-hand tag.

### Implementation (2026-12-08)

- `SearchScreen` in `app/app/src/main/java/com/ivriir/tv/MainActivity.kt`: SG top bar
  (`IVRIIR / SEARCH / count / HOME`), 630dp centered column, signal eyebrow, bordered 24sp
  field with a signal caret, two-up result grid (22×33 art, 13sp title, 10sp mono meta, tag),
  2dp signal focus border on the focused row, `NO MATCHES FOR “…”` empty state.
- The default query is written into the field (`dune`) so the screen never shows results for an
  empty query. DOWN from the field is deterministic: it focuses the **first** result.
- QA route for visual checks: `adb shell am start -n com.ivriir.tv/.MainActivity --es screen search`.
- TV keyboard behavior (measured on AFTMM): the leanback keyboard is modal, reports no IME
  inset, and swallows DOWN. When the field loses focus after BACK, the screen hands focus to the
  first result (UP out of the field opts out); the top bar HOME's DOWN maps to the field.
- **Deviation:** the scene's right-hand tag shows quality (4K/1080p). A search result does not
  know its quality until playback is resolved, so the same slot shows the honest equivalent
  (FILM / SERIES). Recorded here rather than silently changed.
- Scale: the scene is 1440px wide; the TV is 960dp. The implementation keeps the scene's
  proportions and lifts the smallest mono sizes to a legibility floor (8–10sp), so it reads
  slightly larger than a literal 0.667× mapping. See `design/polish-2026-12-08.md`.

## Evidence

- Scene: `studies/ivriir-search/directions/b.tsx`
- Screenshots: `studies/ivriir-search/evidence/b-{desktop,mobile}-{light,dark}.png`
- Verified 24/24.
- Implementation: `qa/design-2026-12-08/search-b-{field,results,empty}-1920.png` +
  `compare-search.png`; uiautomator labels captured 2026-12-08.

