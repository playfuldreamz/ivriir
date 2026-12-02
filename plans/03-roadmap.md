# VeriStream — Roadmap

**Version:** 0.1 (2026-12-02)
**Depends on:** [02-master-plan.md](02-master-plan.md)

---

## Phase 0 — Foundations (week 0–1)

- [ ] Confirm app name (working title: VeriStream) and package id.
- [ ] `git init` this root; commit plan docs.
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
- [ ] Scoring + state machine (green/yellow/red) + `GET /v1/registry`.
- [ ] Ops alerting to Discord/Telegram on state changes.
- [ ] Health dashboard page (simple web view of statuses).

**Acceptance:** 24 h of probe history for all registry v0 providers; state transitions fire alerts; `status.json` stable.

---

## Phase 2 — Client MVP (week 3–6)

- [ ] Android TV app: Compose for TV + Media3.
- [ ] Screens: Home rows (TMDB trending), Search, Detail, Player.
- [ ] Engine integration: search → ranked candidates → **auto-play #1**.
- [ ] Silent fallback on playback failure.
- [ ] Deploy to a real Shield TV + Fire TV Stick 4K.

**Acceptance:** from fresh install, with zero configuration, a non-technical user can search a current movie and be watching in under 30 seconds; no source list ever shown.

---

## Phase 3 — Resilience (week 6–9)

- [ ] Domain failover (mirror probe + auto-promotion).
- [ ] Continue Watching + resume playback (local persistence).
- [ ] Subtitle handling (external subs from providers).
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
