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

- Stack: Compose for TV (later). Scene: `directions/a.tsx` + `a.css`.
- Risks: the shelf must scroll clear of the fixed header; keep PLAY focus-first.
- Deviations: none.

## Evidence

- Scene: `studies/ivriir-detail/directions/a.tsx`
- Screenshots: `studies/ivriir-detail/evidence/a-{desktop,mobile}-{light,dark}.png`
- Verified 24/24 (0 axe/overflow/console).
