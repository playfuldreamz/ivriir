# Design decision — Navbar

- Study: `ivriir-navbar` (`utility/design-chooser/studies/ivriir-navbar/`)
- App: **Ivriir** (`ivriir`)
- Locked language: Signal Guide (C)
- Chosen: **B — Labelled Rail** (user pick), with two required behaviors
- Date: 2026-12-07
- Mode: structure
- Role: premium

## Why this direction

The labelled rail was the only candidate that names every destination at a glance on a 10-foot
screen, which matters when the rail is the app's primary navigation. It beat the icon-only options on
discoverability and the dock on structure.

## Required behaviors (user constraints)

1. **Collapsible.** Expanded is the default (188px, wordmark + labels + footer). A toggle collapses it
   to the 62px icon rail (`A — Icon Rail` grammar) so the picture regains ~126px. The toggle carries
   `aria-expanded` and an Expand/Collapse label.
2. **Never on the Player.** The rail is not mounted during playback: the Player is full-bleed and the
   OSD owns the screen. No nav affordance, no hidden tab-stop; back/exit stays with BACK.

## What to keep from the others

| Direction | Keep |
|---|---|
| A Icon Rail | The 62px collapsed geometry and icon-only hit targets. |
| C Expand on Focus | The idea that focus can reveal a label — but only as a micro-state, not the layout. |
| D Floating Dock | Nothing structural; the rounded dock is not adopted. |
| E Numbered Index | Nothing; numbering reads too much like a record. |
| F Status Rail | The live status readout as an optional footer (not the nav itself). |

## Visual contract

Inherits `apps/ivriir/language/tokens.css` (Signal Guide). No new palette or type.

- Expanded: 188px; wordmark + page name; 7 items; version footer; active = signal text + 2px left rule.
- Collapsed: 62px; icons only; toggle centered; labels `aria-hidden`, buttons keep `aria-label`.
- Toggle: 24×24 bordered square, `»` / `«`; focus ring 2px signal.
- Focus order: **RIGHT** from the content's top-right SEARCH/HOME enters the rail's Home item
  (a right-side rail cannot be reached by LEFT; the scene's hint was generic). LEFT returns to
  the content.
- Mobile (web reference): 132px expanded / 52px collapsed; footer hidden.

## Implementation notes

- Stack: Compose for TV. Scene: `directions/b.tsx` + `b.css` (stateful: `is-collapsed`).
- Compose: state hoisted so the rail's collapsed flag survives destination changes; the Player
  composable renders without the nav scaffold entirely.
- Risks: remember to clear the rail's focus when the Player opens, or D-pad can land on a hidden
  control.
- Deviations from the scene: none; the scene now demonstrates the collapsed state on toggle.

### Implementation (2026-12-08)

- `SgRail` in `app/app/src/main/java/com/ivriir/tv/MainActivity.kt`: right side, **150dp**
  expanded / **50dp** collapsed (the TV scale of the scene's 188/62px at 1440), 0 radius,
  hairline border, header (wordmark + page tag + `»`/`«` toggle), 7 items, version footer.
- **Production destinations** (the fixture's Films/4K/Settings do not exist as screens):
  Home, Search, Continue, Trending, Popular, Top rated, Series. The section items scroll Home to
  that row; Home returns to the hero. Active = signal text + 2dp left rule + tint.
- State is hoisted in `App`: `railCollapsed` (`rememberSaveable`), `railActive`, `homeTarget`.
  The Player is rendered outside the rail scaffold — the rail is **not mounted**, so there is no
  hidden tab stop.
- Entry is deterministic: `SgButton`/`SgStatusStrip` accept a `rightFocus` and use
  `focusProperties { right = ... }`; RIGHT from the content's SEARCH/HOME lands on the rail's
  Home item. Geometric focus search alone landed on "Popular" (measured), hence the explicit
  wiring.
- Width changes snap (no layout animation): the content reflows on an explicit user action, and
  animating width would relayout every frame. The scene's 140ms CSS width transition is a
  web-only detail.
- **Deviations:** width 150/50dp instead of 188/62px (TV scale); the 7 destinations are the real
  catalogue sections, not the fixture's generic pages; the footer shows `v<versionName>` only.

## Evidence

- Scene: `studies/ivriir-navbar/directions/b.tsx`
- Screenshots: `studies/ivriir-navbar/evidence/b-{desktop,mobile}-{light,dark}.png`
- Verified 24/24 (0 axe/overflow/console).
- Implementation: `qa/design-2026-12-08/home-c-rail-1920.png` (expanded),
  `home-c-rail-collapsed-1920.png`, `home-c-rail-trending-1920.png`,
  `search-b-rail-1920.png`, `search-b-rail-collapsed-1920.png`,
  `player-a-no-rail-1920.png`, `compare-navbar.png`.
