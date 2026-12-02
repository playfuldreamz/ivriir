# Ivriir provider registry

One JSON file per provider in `providers/`. Schema and adapter types are defined in
[../plans/02-master-plan.md](../plans/02-master-plan.md) §3.

## v0 — seed data (2026-12-02)

- 13 providers curated from FMHY's superstar tier (`https://fmhy.net/video`), fetched same day.
- **Seed caveat:** every provider is *assumed* `pstream-fork` compatible. Phase 1's first job
  is verifying each adapter against the real site before trusting `kind`.
- No health/status fields yet — those arrive with the health engine (Phase 1: L0–L3 probes,
  scoring, `GET /v1/registry`).
- `domains[]` are the FMHY-listed primary addresses; alternates are noted in `notes`.

## Adding a provider

1. Copy an existing file in `providers/`, keep kebab-case `id`, one file per provider.
2. Fill `domainSources` (page that tracks the provider's domain changes) so auto-failover works.
3. Commit — git history is the audit log for provider/domain changes.
