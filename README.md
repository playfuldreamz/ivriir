# Ivriir

Android TV / Fire TV streaming app backed by a server-side **provider health engine**.

> **Mission:** One search → it plays. Users never see provider lists, dead links,
> or source pickers. The engine only ever surfaces providers that currently work.

**Status:** Active development (2026-12). The app, engine and resolver are live and verified on a
Fire TV; **current state lives in [`../memory/Ivriir/current-state.md`](../memory/Ivriir/current-state.md)** —
the plans below are the historical record, not the status.

**Agent contract:** [`AGENTS.md`](AGENTS.md) — read it before working in this repo.

## Folder layout

| Path | Purpose |
|---|---|
| `plans/` | Planning documents: research baseline, master plan, roadmap, playback quality, 4K |
| `app/` | Android TV / Fire TV client (Kotlin + Compose for TV + Media3), package `com.ivriir.tv` |
| `engine/` | Cloudflare Worker + D1: registry, health state, stream cache, coverage, request queue |
| `registry/` | Git-tracked provider/backend JSON (source of truth), generated into `engine/src/registry.json` |
| `tools/probe/` | Resolver runner (`curl_cffi` + `puppeteer-core`) and offline backend tests |
| `qa/`, `screenshots/` | Device verification evidence |

## Document index

| Doc | Contents |
|---|---|
| [plans/01-research-baseline.md](plans/01-research-baseline.md) | Web research: where updated provider lists come from, current app landscape, TV UX guidelines. All sources linked. |
| [plans/02-master-plan.md](plans/02-master-plan.md) | The detailed plan: architecture, registry schema, health-engine spec, client UX spec, tech stack, distribution, risks. |
| [plans/03-roadmap.md](plans/03-roadmap.md) | Phased delivery plan with acceptance criteria. Phase checkboxes are historical after 2026-12-03. |
| [plans/04-playback-quality.md](plans/04-playback-quality.md) | Why playback stalled, the measured fixes, and the acceptance tests every player change must pass. |
| [plans/05-4k.md](plans/05-4k.md) | What 4K actually costs on this device, per-backend maxima, and the ordered path (device-side vidfast capture). |
| [INSTALL.md](INSTALL.md) | Sideload and usage guide for Fire TV / Android TV. |

## Core principles

1. **Zero-config TV app** — no addons, no repos, no extension URLs, no provider management.
2. **Health-gated providers** — the engine probes the full play path (search → detail → resolve stream) and only serves green providers.
3. **Auto-select** — engine ranks available streams and plays the best one, with silent fallback.
4. **TV-first UX** — D-pad only, 10-foot UI, voice search; never requires a mouse or typing URLs.

## Notes

- Named **Ivriir** (user-chosen, 2026-12-02). `ivriir.com` verified **available** (RDAP 404) — register promptly (Porkbun ≈ $10.81 first year / $11.81 renewal). Older plan docs still say "VeriStream" — that was the working title.
- Android package id: `com.ivriir.tv` (decided 2026-12-02).
- Repository posture: the client is "just a player pointed at an API" (same posture as Stremio/Nuvio). See the legal notes in the master plan.
