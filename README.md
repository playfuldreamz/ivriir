# Ivriir

Android TV / Fire TV streaming app backed by a server-side **provider health engine**.

> **Mission:** One search → it plays. Users never see provider lists, dead links,
> or source pickers. The engine only ever surfaces providers that currently work.

**Status:** Planning phase (2026-12). No code yet — this repo currently holds the
research baseline and the detailed plan.

## Folder layout

| Path | Purpose |
|---|---|
| `plans/` | Detailed planning documents (research, master plan, roadmap) |
| `app/` | (future) Android TV / Fire TV client (Kotlin) |
| `engine/` | (future) Provider registry + health-check API + ingestion jobs |
| `registry/` | (future) Provider data files (git-tracked JSON, one file per provider) |

## Document index

| Doc | Contents |
|---|---|
| [plans/01-research-baseline.md](plans/01-research-baseline.md) | Web research: where updated provider lists come from, current app landscape, TV UX guidelines. All sources linked. |
| [plans/02-master-plan.md](plans/02-master-plan.md) | The detailed plan: architecture, registry schema, health-engine spec, client UX spec, tech stack, distribution, risks. |
| [plans/03-roadmap.md](plans/03-roadmap.md) | Phased delivery plan with acceptance criteria and immediate next steps. |

## Core principles

1. **Zero-config TV app** — no addons, no repos, no extension URLs, no provider management.
2. **Health-gated providers** — the engine probes the full play path (search → detail → resolve stream) and only serves green providers.
3. **Auto-select** — engine ranks available streams and plays the best one, with silent fallback.
4. **TV-first UX** — D-pad only, 10-foot UI, voice search; never requires a mouse or typing URLs.

## Notes

- Named **Ivriir** (user-chosen, 2026-12-02). `ivriir.com` verified **available** (RDAP 404) — register promptly (Porkbun ≈ $10.81 first year / $11.81 renewal). Older plan docs still say "VeriStream" — that was the working title.
- Android package id: `com.ivriir.tv` (decided 2026-12-02).
- Repository posture: the client is "just a player pointed at an API" (same posture as Stremio/Nuvio). See the legal notes in the master plan.
