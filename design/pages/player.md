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
- Deviations: TV legibility floor (20sp title / 8–9sp mono vs a literal 0.667× mapping).
- **No navbar on this screen.** The primary rail (B — Labelled Rail) is not mounted during playback;
  the Player is full-bleed and the OSD owns the chrome. Do not leave a hidden focus target for it.

### Implementation (2026-12-08)

- `NativePlayer` in `app/app/src/main/java/com/ivriir/tv/MainActivity.kt` now draws the OSD
  **over** a full-bleed picture: vertical scrim, 20sp title + mono episode line, scrubber with a
  dim buffered span and a signal played span, six 26dp pills (PAUSE / ◀ 10S / 10S ▶ / SUBTITLES /
  AUDIO / QUALITY), and a footer with a signal dot, live state/quality/backend/buffer and the
  remote hint.
- Native playback has **no header and no navbar**; the WebView fallback keeps one 40dp SG strip
  (title, status, backend, BACK) because the vendor page has no way out of its own.
- The AUDIO pill is real: it opens an audio-track menu (`PlayerMenu.Audio` + `applyAudio`). The
  quality menu is the translucent right rail with the selected rung marked.
- OSD auto-hides after 4s; never while the D-pad is inside it or a menu is open. DOWN enters the
  OSD, LEFT/RIGHT walk the six pills, OK activates, UP returns to the video.
- Scale: 20sp title / 8–9sp mono labels keep the scene's hierarchy with a TV legibility floor;
  a literal 0.667× mapping would be 17sp / 7sp. See `design/polish-2026-12-08.md`.

## Evidence

- Scene: `studies/ivriir-player/directions/a.tsx`
- Screenshots: `studies/ivriir-player/evidence/a-{desktop,mobile}-{light,dark}.png`
- Verified 24/24.
- Implementation: `qa/design-2026-12-08/player-a-{osd,quality,clean}-1920.png` +
  `compare-player.png`; real playback confirmed in `IvriirDiag` (`backend=vixsrc-direct`,
  `state=3`, `rend=854x356`).

