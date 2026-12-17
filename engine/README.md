# Ivriir engine (Cloudflare Worker + D1)

The health engine MVP: L0 reachability probes of all registry providers on a `*/30` cron,
results in D1, plus manual routes. Phase 1 spike = `/v1/spike` verifies Workers egress can
reach every provider domain without a bot-wall.

> **Current state:** [`../../memory/Ivriir/current-state.md`](../../memory/Ivriir/current-state.md). The
> cadence is `*/30`; the Worker dispatches the GitHub probe workflow because GitHub's native
> `schedule` never fires for this repo. Phase-1 notes below are historical where they say
> "later" — the backend layer and L1/L2 adapters have shipped.

**Deployed:** <https://ivriir-engine.oboseuwadiale.workers.dev>
**Results (2026-12-02):** 18/20 domains reachable, no bot-walls, 13/13 providers green.
Workers egress risk retired — no Browser Rendering needed for v0.

## Routes

| Route | Purpose |
|---|---|
| `GET /v1/registry` | All providers joined with latest health state (green/yellow/red/unknown + score). |
| `GET /v1/spike` | Run L0 probe of every domain now, store, recompute states, return results. |
| `GET /v1/deep` | Run L1/L2 probes for every provider that has an adapter (see `src/adapters.ts`). |
| `GET /v1/deep/:id` | Same, for one provider. |
| `GET /v1/status/:id` | Last 50 probe rows for one provider. |
| `POST /v1/request` | Client asks for a title the cache missed; queued for the runner. |
| `GET /v1/queue` | Runner pulls pending requests (`x-ingest-token`). |
| `GET /v1/stream?id=&type=` | Cached HLS URL(s) for a title (12h TTL), or empty. |
| `GET /v1/backends` | Backend health (the real axis) with the frontends behind each. |
| `POST /v1/ingest` | Probe results from the free runner (header `x-ingest-token`). Accepts `results[]` and `backends[]`. |
| `GET /v1/play?id=&type=&season=&episode=` | Ranked play options + cached portable stream, referer, container and failover candidates for the client. |
| `GET /v1/rows` | Home-screen catalogue rows from TMDB (key stays server-side). |
| `GET /v1/tv?id=` | Seasons and episode counts for the episode picker. |
| `GET /v1/coverage?perRow=&detail=` | Automated native-coverage sweep: live catalogue vs portable `stream_cache` (coverage %, multi-source count, per-backend, missing titles). |
| `GET /v1/diag/fetch?url=&referer=&origin=` | Ops: fetch a resolved URL from Cloudflare's egress to test whether a stream is playable from another IP (host allowlist, `x-ingest-token`; `origin` sends an Origin header for backends like vidrock). |
| `GET /v1/kick` | Dispatch the runner now (cron/manual recovery). |

Cached streams are keyed per **episode**: `stream_cache(tmdb_id, media_type, season, episode,
backend)`; movies use the `0/0` sentinel. `stream_cache.portable = 0` rows were minted by an
IP-bound backend (vixsrc, vidfast) and are never served.

## Backend layer (schema 2)

Sites are frontends; **backends are the health axis**. Registry carries
`registry/backends/<id>.json`; each provider JSON has a `backend` field (or null when unknown).

- `backend_state` / `backend_history` tables mirror the provider ones.
- `/v1/registry` returns, per provider: `own_state` (this site), `backend_state`, and
  `state` = **worst of the two** — a frontend can't be healthy if its backend is down.
- `/v1/backends` lists backends with their frontends, so one backend outage is visible as
  "7movies + sweetfox down together" instead of two unrelated failures.

Why it matters: one measured backend (vidrift) answers identically for every registry domain,
so a single outage can take out most of the "provider list". Scoring at backend level makes
failover decisions correct rather than cosmetic.

## Deep probes from GitHub Actions (free)

The Worker can't fake a browser TLS fingerprint, so stream-level checks run in
`.github/workflows/probe.yml` → `tools/probe/probe.py` (curl_cffi), dispatched by the Worker
cron (`*/30`) and on pushes to `tools/probe/**`, posting to
`/v1/ingest`. Repo secrets: `IVRIIR_INGEST_URL`, `IVRIIR_INGEST_TOKEN`.

The on-demand user queue is split into `.github/workflows/probe-queue.yml` (`--queue-only`).
For an always-on free-cloud VM, `tools/probe/probe.py --queue-loop` polls `/v1/queue`
continuously without a self-hosted GitHub runner (do not attach self-hosted runners to this
public repo); free-cloud options, measured GitHub timings and the systemd unit are documented in
[`tools/probe/README.md`](../tools/probe/README.md).

Verified loop (2026-12-02): Actions → `L1 found 438631`, `L2+ stream ok (8 sources)` → ingest
200 → D1 → registry green. **Total cost: $0.**

## Coverage (2026-12-02)

| Level | Providers |
|---|---|
| **L2+** — real HLS playlist served | 7movies (3 domains), sweetfox |
| **L2** — watch page renders for a canary id | flystream, cinelite, arrowtv, cinejoy, movy, catflix, atlantic |
| **L2 pending** — different routes / CF 403 | shuttletv, vivarium, vumeto, popcornmovies |

### Architectural note: providers are mostly frontends

The vidrift boot API returned **identical sources for every registry domain**, and it does not
validate `x-embed-parent`. Most "providers" are skins over the same backends. Model **backends**
as the health axis; treat sites as frontends. One backend outage affects many brands at once.

## Probe levels

| Level | Question | Automation |
|---|---|---|
| **L0** | Is the domain up and serving real HTML (not a bot-wall)? | All 13 providers |
| **L1** | Does search find a known canary title (by TMDB id)? | Only where an API exists — currently `7movies` |
| **L2** | Does detail/availability resolve for a known id? | Same set |
| **L2+** | Does a real stream URL resolve? | Browser-gated sites need Cloudflare Browser Rendering |

## Provider findings (2026-12-02, measured)

- **7movies** — clean JSON APIs (`/api/search?q=`, `/api/tmdb?path=/movie/{id}`). L1+L2 green.
  Its `POST /api/playback-token` is TLS-fingerprint gated: 403 to curl *and* Workers, 200
  in-page. True stream verification here needs a real browser.
- **movy / shuttletv** — client-rendered, no public search API. L0 only for now.
- **flystream** — bot-wall to plain curl, passes from Workers at L0.

Adding a provider to L1/L2 = add an entry to `ADAPTERS` in `src/adapters.ts`. No other code
changes; the engine runs whichever probes an adapter declares.

## Local development

Node/pnpm come from the DSH runtime (no system npm):

```powershell
$node  = "C:\Users\obose\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\node\bin\node.exe"
$pnpm  = "C:\Users\obose\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\pnpm\bin\pnpm.mjs"
Set-Location "C:\Users\obose\Documents\Projects\Ivriir\engine"
& $node $pnpm install          # first time only
& $node $pnpm run dev          # wrangler dev (local)
```

## Deploy / schema

Auth: the API token lives in the vault as `cloudflare-api-token` — pipe it into the env,
never into a file:

```powershell
$t = & "C:\Users\obose\Documents\Projects\utility\credential-vault\read-credential.ps1" -Name cloudflare-api-token -Reveal
$env:CLOUDFLARE_API_TOKEN = $t
& $node $pnpm run db:schema     # apply schema.sql to remote D1 (idempotent)
& $node $pnpm run deploy        # wrangler deploy
```

## Registry

`src/registry.json` is **generated** from `../registry/providers/*.json` (the git-tracked
source of truth). Regenerate after editing providers:

```powershell
$files = Get-ChildItem "..\registry\providers\*.json"
$providers = $files | ForEach-Object { Get-Content $_.FullName -Raw | ConvertFrom-Json }
$json = ConvertTo-Json @($providers) -Depth 10
[System.IO.File]::WriteAllText("$PWD\src\registry.json", $json, [System.Text.UTF8Encoding]::new($false))
```

## Scoring (MVP)

**Mirror-aware.** A provider is available if *any* of its mirror domains answers. `score` =
share of probe cycles (last 24h) where at least one domain worked. `green >= 0.9`,
`yellow >= 0.5`, else `red`. (Naive per-domain averaging wrongly demoted providers whose
secondary mirror was dead — 2 providers sat at 0.5 before this fix.)

L1 (canary search) and L2 (full play-path) probes are implemented for providers with an adapter
(`src/adapters.ts`); the schema carries a `level` column.

## Toolchain notes (Windows)

- Node/pnpm live in the DSH runtime; there is **no system `node` on PATH**. Prepend it:
  `$env:PATH = "C:\Users\obose\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\node\bin;$env:PATH"`
  — pnpm's dependency postinstall scripts (`node install.js`) fail without this.
- After install, run `pnpm approve-builds --all` then `pnpm rebuild esbuild workerd`
  (pnpm 11 blocks build scripts by default; binaries land in `node_modules/.pnpm`).

## Coverage pipeline

```
app: /v1/play -> no hlsUrl?  -> POST /v1/request (queued)
runner (*/30 or on request)  -> GET /v1/queue -> curl_cffi resolve -> POST /v1/ingest {streams}
app: next play               -> /v1/play returns hlsUrl -> native Media3 playback
```

Requests are deduped, retried up to 6 times, and auto-resolved when a stream lands.