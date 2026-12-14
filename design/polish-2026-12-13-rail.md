# Polish report — Ivriir side rail

- Date: 2026-12-13/14
- Repo / route(s): `Ivriir/` — rail on Home (same component on Search, Detail and the
  browse pages)
- Viewport(s): 1920×1080 (Fire TV layout, emulator `firetv-api28`)
- Theme(s): dark (C — Signal Guide)
- Device: Android TV emulator, windowed `-gpu off`
- Persisted state or fixture: normal launch, Home
- Workflow: Polish Your Product — five passes
- Related evidence: `qa/runs/rail-expanded.png`, `rail-collapsed.png`, `rail-focus.png`

## Verdict

- Ready. No P0/P1.
- Passes not applicable: **mobile native** (Android TV / D-pad only); **motion** (no animation
  added — the collapse is an instant layout change, as before).

## 1. Break UI — worst-case data

- Collapsed was the worst case: at 50–62 dp the item glyphs were **13 sp**, and the header drew a
  stray `I` plus the page name, so the rail read as a broken strip rather than a nav.
- Expanded repeated the top navbar: `IVRIIR` + the page label sat inside the rail directly under
  the same words in the top bar.
- Worst cases: expanded with all seven labels, collapsed icon-only, and collapsed with a focused
  item. All three captured.

| Before | After | Why |
|---|---|---|
| rail header `IVRIIR  HOME` + toggle | header with only the `»`/`«` toggle | the top navbar already names the app and the screen; the header was the duplicate the user flagged |
| 13 sp glyphs, `▸` trending, `◉` top rated | 16 sp expanded / 22 sp collapsed; `↗` trending, `★` top rated | 13 sp is not an icon at TV distance; the two changed glyphs were the ambiguous ones |
| 188 dp expanded / 62 dp collapsed | 150 dp / 50 dp | the header removal left an empty gutter; the labels still fit, and the content gets 38 dp back |

## 2. Layout shift

- The header row keeps its 42 dp height with only the toggle, so the item stack does not move when
  the rail collapses; no vertical shift.
- The content column widens by 38 dp when the rail collapses (the intended effect); nothing inside
  the page reflows incorrectly — verified on Home with the hero and the trending row.

## 3. Mobile native

- Not applicable: Android TV / Fire TV D-pad surface.

## 4. Motion review

- No motion added. The width change is instant, matching the existing rail behaviour.
- Focus on a collapsed item is a filled row plus a signal left bar — visible at `rail-focus.png`
  (Search focused, Home still marked active).

## 5. Design engineering details

- `SgRail` lost its `page` parameter; `railPage` is still used for the `rail nav` diagnostic log.
- The glyph size is now derived from the collapsed state in one place (`if (collapsed) 22 else 16`)
  instead of a hard-coded 13.
- The toggle glyph went 12 sp → 16 sp so it does not read as a speck beside 22 sp neighbours.
- Hit targets are unchanged: the rail rows keep their full-width height and the toggle keeps its
  `ST.controlSmall` box.

## Evidence

- User path driven: normal launch → Home (expanded) → tap the toggle → collapsed → D-pad RIGHT ×4
  then DOWN → Search icon focused.
- Screenshots inspected and presented: `rail-expanded.png`, `rail-collapsed.png`, `rail-focus.png`.
- Build: `assembleRelease` green; installed on the emulator.
- Axe: not applicable (native Compose TV).
- No new visual direction: this is a correction inside the locked C — Signal Guide language, so no
  new design-language study. No motion-list entry applies because nothing animates.
