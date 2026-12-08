# Design decision — Player

- Study: `ivriir-player` (`utility/design-chooser/studies/ivriir-player/`)
- App: **Ivriir** (`ivriir`)
- Locked language: Signal Guide (C)
- Chosen: **A — Bottom OSD**
- Date: 2026-12-07
- Mode: structure
- Role: safe

## Why this direction

Bottom OSD is the standard TV pattern for good reason: it keeps the picture clear while putting the
scrubber and transport controls where a D-pad user expects them. It was the least intrusive of the
six and the fastest to operate mid-episode.

## What to keep from the others

| Direction | Keep |
|---|---|
| B Centered Disc | The large center pause affordance for a single-play state. |
| C Right Rail | The translucent rail treatment for the quality menu. |
| D Quality Drawer | The rendition ladder with the selected rung marked. |
| E Full-Bleed Cinema | The big title in the top-left corner. |
| F Console | The status readout (state · decode · buffer). |

## Visual contract

Inherits `apps/ivriir/language/tokens.css` (Signal Guide); video frame stays dark in both themes.

- Layout: lower-third OSD over a full-frame video; title/episode, scrubber, control row, status + hint.
- Over-video text: light on dark (`on-video` scope), never theme-inverted.
- Controls: bordered pills; signal fill for play state.
- Mobile: 16px padding, 18px title.

## Implementation notes

- Stack: Compose for TV (later). Scene: `directions/a.tsx` + `a.css`.
- Risks: OSD should auto-hide; keep transport reachable without hiding the picture long.
- Deviations: none.
- **No navbar on this screen.** The primary rail (B — Labelled Rail) is not mounted during playback;
  the Player is full-bleed and the OSD owns the chrome. Do not leave a hidden focus target for it.

## Evidence

- Scene: `studies/ivriir-player/directions/a.tsx`
- Screenshots: `studies/ivriir-player/evidence/a-{desktop,mobile}-{light,dark}.png`
- Verified 24/24.
