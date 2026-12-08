# Design decision — Title detail

- Study: `ivriir-detail` (`utility/design-chooser/studies/ivriir-detail/`)
- App: **Ivriir** (`ivriir`)
- Locked language: Signal Guide (C)
- Chosen: **A — Poster + Spec**
- Date: 2026-12-07
- Mode: structure
- Role: safe

## Why this direction

Poster + Spec keeps the poster as the anchor while the spec column and steppers sit beside it, which
matches how a TV user reads a title: art first, then what it is. It was the clearest of the six for
finding PLAY without scanning, and it leaves the season shelf directly beneath rather than hidden.

## What to keep from the others

| Direction | Keep |
|---|---|
| B Wide Hero | The large title treatment for the top of the page. |
| C Episode-First Rail | The full-height episode list idea when the user opens the season picker. |
| D Dossier | The synopsis/specs split for a long description. |
| E Cinematic Overlay | The billboard gradient behind the poster. |
| F Broadcast Sheet | The strict episode table row treatments. |

## Visual contract

Inherits `apps/ivriir/language/tokens.css` (Signal Guide). This page adds no new palette or type.

- Layout: `240px | 1fr` split; poster left, spec column right; season shelf below.
- Primary action: solid signal block, `--app-signal` on `--app-signal-ink`.
- Steppers: bordered boxes with mono labels (SEASON / EPISODE).
- Focus: 2px signal outline, offset 2.
- Mobile: 120px poster, 26px title, steppers wrap.

## Implementation notes

- Stack: Compose for TV. Scene: `directions/a.tsx` + `a.css`.
- Risks: the shelf must scroll clear of the fixed header; keep PLAY focus-first.
- Deviations: see Implementation (2026-12-08).

### Implementation (2026-12-08)

- `DetailScreen` in `app/app/src/main/java/com/ivriir/tv/MainActivity.kt`: 120dp poster left,
  24sp title, muted 13sp synopsis, interactive SEASON / EPISODE steppers (14sp values),
  signal PLAY (34dp), and the **season shelf** beneath with the season's real episodes (number,
  name, runtime, NEXT/WATCHED from local progress). OK on a row plays that episode; the shelf
  reloads when the season changes. All sizes come from the shared `ST` scale; Home is the
  reference.
- **Engine:** the `/v1/tv` shape only carries season counts, so a new read-only
  `GET /v1/season?id=<tmdb>&season=<n>` proxies TMDB season details (names, runtimes, air dates,
  overview, still). Deployed 2026-12-08, Worker version `ccb13951-891a-45f6-b907-ce02af56027a`;
  verified live on Breaking Bad (13 episodes, real names).
- **Deviations from the scene:** the scene's steppers are read-only boxes; production adds ‹ ›
  arrows so they are usable with a D-pad. The scene previews 6 static episode rows; production
  lists every episode in the season (the page scrolls) and an episode row starts playback on OK.
  Both keep the scene's layout and language.
- Resume safety: `initialPositionMs` is only applied when the played episode is the one the
  Detail was opened for, so switching episodes cannot inherit another episode's position.

## Evidence

- Scene: `studies/ivriir-detail/directions/a.tsx`
- Screenshots: `studies/ivriir-detail/evidence/a-{desktop,mobile}-{light,dark}.png`
- Verified 24/24 (0 axe/overflow/console).
- Implementation: `qa/design-2026-12-08/detail-a-series-1920.png` (Breaking Bad S1 with real
  episode names), `detail-a-series-s2-1920.png` (season switch to S2),
  `detail-a-episode-playing-1920.png` (S1 E1 playing, cinesrc).
