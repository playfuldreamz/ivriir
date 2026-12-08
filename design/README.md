# Design contracts

Locked visual language and per-screen structures, produced with the Design Chooser gate
(`utility/design-chooser/`).

- [`design-decision.md`](design-decision.md) — **C — Signal Guide** language contract: palette,
  type, spacing, motion, components, risks. This is the one source of truth for the visual world,
  and the chosen Home scene.
- [`pages/detail.md`](pages/detail.md) — **A — Poster + Spec**
- [`pages/search.md`](pages/search.md) — **B — Oversized Query**
- [`pages/player.md`](pages/player.md) — **A — Bottom OSD** (no navbar on this screen)
- [`pages/navbar.md`](pages/navbar.md) — **B — Labelled Rail**, collapsible (188px ↔ 62px), not
  mounted on the Player

Everything above was verified 24/24 states (desktop/mobile × light/dark, 0 axe, 0 overflow, 0
console errors) in the study viewer. The chosen scenes are the build contract; deviation must be
recorded in the matching decision file.

Registry (workspace, not this repo): `utility/design-chooser/apps/ivriir/app.json`.
