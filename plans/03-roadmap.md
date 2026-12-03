# VeriStream — Roadmap

**Version:** 0.1 (2026-12-02)
**Depends on:** [02-master-plan.md](02-master-plan.md)

---

## Phase 0 — Foundations (week 0–1)

- [x] Confirm app name: **Ivriir** (package `com.ivriir.tv`). `.com` free per RDAP 404; registration deferred by user.
- [x] `git init` this root; commit plan docs. Public repo: https://github.com/playfuldreamz/ivriir
- [ ] **Registry v0:** hand-curate 10–15 providers from FMHY superstar tier (7Movies-class, P-Stream forks) into `registry/providers/*.json`.
- [ ] Verify TMDB API key & metadata mapping for the curated set.

**Acceptance:** registry v0 committed; every curated provider manually verified playable (search → stream) once.

---

## Phase 1 — Health engine MVP (week 1–3)

- [x] Engine skeleton: Cloudflare Workers + D1 + Cron Triggers (wrangler dev/deploy).
- [x] **Workers egress spike:** 2026-12-02 — **18/20 domains reachable, no bot-walls**
  (13/13 providers green). Workers egress risk RETIRED; Browser Rendering not needed for L0.
- [x] **Adapter framework + 7movies L1/L2:** `engine/src/adapters.ts`, `/v1/deep` — **4/4 pass**
  (search finds canary by TMDB id, detail resolves). movy/shuttletv are client-rendered (L0 only).
- [ ] L1/L2 for the remaining providers (needs per-site API discovery, or Browser Rendering
  for the browser-gated vidrift family — `7movies`' `playback-token` 403s to Workers).
- [x] Scoring + state machine (green/yellow/red, best-of provider/backend) + `GET /v1/registry`.
- [ ] Ops alerting to Discord/Telegram on state changes.
- [ ] Health dashboard page (simple web view of statuses).

**Acceptance:** 24 h of probe history for all registry v0 providers; state transitions fire alerts; `status.json` stable.

---

## Phase 2 — Client MVP (week 3–6)

- [x] Android TV app: Compose for TV + Media3 (1.5.1; compileSdk 35).
- [x] Screens: Home rows (TMDB trending + popular series), Search, Detail (with season/episode picker), Player.
- [x] Engine integration: search → ranked candidates → **auto-play #1** (cache → device vixsrc → queue → WebView fallback).
- [x] Silent fallback on playback failure (per-candidate native failover, then WebView).
- [x] Deploy to a real Fire TV Stick 4K Max (AFTMM, Fire OS 7.1.2).

**Acceptance:** from fresh install, with zero configuration, a non-technical user can search a current movie and be watching in under 30 seconds; no source list ever shown.

---

## Phase 3 — Resilience (week 6–9)

- [ ] Domain failover (mirror probe + auto-promotion).
- [ ] Continue Watching + resume playback (local persistence).
- [x] Subtitle handling (external subs from providers, English preferred, attached to Media3).
- [ ] Stremio-addon adapter (unlock that ecosystem as providers).
- [ ] In-app self-update (GitHub Releases).

**Acceptance:** killing a provider's primary domain mid-test triggers auto-failover with no visible user impact; app survives provider death for 7 days without an app update.

---

## Phase 4 — Automation (week 9–12)

- [ ] FMHY wiki diff watcher → registry proposals (new providers, domain swaps).
- [ ] CloudStream `repos-db.json` + per-repo `plugins.json` ingestion.
- [ ] Quarantine workflow (auto-flag, human approve/reject in PR).
- [ ] Opt-in client telemetry → play success rate dashboard.

**Acceptance:** a new FMHY superstar provider appears and reaches "green" in the engine within 48 h without code changes.

---

## Phase 5 — Polish & beta (week 12+)

- [ ] Perf tuning on low-end Fire TV (Lite/4K) — target < 2 s to first frame.
- [ ] Voice search polish on Fire TV.
- [ ] Landing page + Downloader short code + install guide.
- [ ] Closed beta (friends/family), fix top 10 friction points.
- [ ] Decide store posture vs. pure sideload.

**Acceptance:** 10 beta devices active for 2 weeks; weekly retention ≥ 50%; play success rate ≥ 90%.

---

## Immediate next steps (this week)

1. Approve/adjust the master plan (esp. stack: Kotlin vs Flutter; engine language).
2. Pick final name + package id.
3. Curate registry v0 (10–15 providers).
4. Stand up engine repo skeleton and first probe.
5. Wire TMDB key.

---

## Status snapshot (2026-12-03) — what actually shipped since this roadmap was written

**Done beyond the checklist above**

- **Backends are the health axis, not sites.** Four backends implemented and health-tracked:
  `vidrift` (fast, primary), `vixsrc` (fast, coverage), `cinesrc` (headless Chrome, wide
  catalogue), `vidlink` (headless Chrome, narrow). Coverage sweep: **13/14 = 92%** of home-row
  titles, 11 titles with ≥2 sources.
- **The Worker cannot resolve by itself** (vidrift gates on TLS fingerprint), so resolution runs
  on a free GitHub Actions runner (curl_cffi + puppeteer-core) that drains a request queue and
  ingests into D1. The Worker's cron dispatches the workflow through the GitHub API because
  GitHub's own `schedule` never fired (0 events in 14 h).
- **Episode granularity.** Cached streams are keyed per episode; the app has a D-pad
  season/episode picker fed by TMDB and verified on-device (GoT S2E3 plays natively).
- **Stream portability.** vixsrc tokens are bound to the resolver's IP, so cached vixsrc URLs
  403 on every device. The engine only serves `portable = 1` rows, and the app mints its own
  vixsrc token from the TV (`VixsrcDirect`) - verified native playback.
- **Native playback** in Media3 with per-stream Referer, explicit HLS mime type, 1080p cap
  (Fire TV drops 4K H.264), English audio/subtitles preference, play-time failover across
  cached backends, then a WebView player as the last resort.

**Still open**

- Continue Watching / resume (local persistence).
- Quality + subtitle menus (currently automatic: English preferred, 1080p cap).
- Coverage endpoint (`/v1/coverage`) so sweeps are not a manual script.
- Backend #5: vidfast (custom `.vfm` manifest - needs a playability check).
- Domain failover, alerts, dashboard, Stremio adapter, self-update (Phase 3+).
- Register `ivriir.com` (user decision, deferred).