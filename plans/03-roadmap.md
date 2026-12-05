# Ivriir (formerly VeriStream) — Roadmap

> **Historical plan.** The phase checkboxes below stop being updated after 2026-12-03.
> Current verified state and next actions live in
> [`../../memory/Ivriir/current-state.md`](../../memory/Ivriir/current-state.md); playback detail is in
> [`04-playback-quality.md`](04-playback-quality.md) and [`05-4k.md`](05-4k.md).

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
- [x] Continue Watching + resume playback (local persistence, progress bar, auto-resume).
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

## Status update (2026-12-03, second pass)

- **Continue Watching**: local SharedPreferences store, Home row above the catalogue with
  artwork + progress + remaining time, tap to resume (episode preselected, player seeks before
  prepare). Verified on the Fire TV for a movie and for a series episode.
- **Quality menu**: lists the renditions the stream actually offers + Auto (Fire TV-safe 1080p
  cap); picking a height constrains size and bitrate. Verified via logcat resolution change.
- **Subtitle menu**: Media3 track list (including the per-title external subs) + Off; selection
  by TrackSelectionOverride. Verified on-device.
- **`GET /v1/coverage`**: automated sweep (live TMDB catalogue vs portable cache) with coverage
  %, multi-source count, per-backend counts and missing titles; the runner prints a coverage line
  every run and now warms 12 titles per row.
- **Backend #5 vidfast**: fully reverse-engineered (the `.vfm`/`.vfs` layer is player protection,
  not media; real streams are normal HLS on a CDN) but **IP-bound**: a runner-minted URL returns
  403 for every other IP. Per the portability rule it is NOT cached; kept out of the registry
  with `portable = False`. A future device-side WebView capture could use it.
- **Portability rule** (from the vixsrc and vidfast findings): every backend must pass a
  cross-IP fetch (`/v1/diag/fetch`) before its URLs may enter the cache. Currently portable:
  vidrift, cinesrc, vidlink. IP-bound: vixsrc (device-minted in-app), vidfast (excluded).

## Status update (2026-12-03, third pass)

- **Up next**: a finished episode shows a 10 s countdown card ("UP NEXT - S2 E4") and rolls on;
  OK starts immediately, BACK stays, movies/finales return home. Season rollover handled.
- **Continue Watching pruning**: MENU removes an entry; the row refreshes and storage is pruned.
- **cinesrc episode URLs fixed**: `/embed/tv/{id}-{s}-{e}` (path segments 404). Series were
  completely unresolvable through the only portable backend that carries them - this, not the
  catalogue, was why TV coverage was zero.
- **Warmer fixed**: it had degenerated to vidrift-only (vixsrc is now non-portable, and its
  answers were being discarded). It now warms with the fast backends and spends a small budget of
  portable browser resolutions, series first.
- **Engine coverage 31.7% -> 48.8%** (13 -> 20 of 41 home-row titles; cinesrc 3 -> 10, seven of
  them series). Verified end-to-end: a CI-minted cinesrc episode URL plays natively on the TV.

Remaining gaps for coverage: very new movies (not yet on any backend) and TV shows that cinesrc
does not carry (Rings of Power-style exclusives aside, the missing TV list is now short). Next
lever is a device-side capture path for vidfast/vixsrc-style IP-bound backends, which would lift
coverage without touching the cache.

## Status update (2026-12-03, fourth pass) - playback stability

First real user complaint ("it stops for a long time, then continues") was diagnosed from logcat
on the Fire TV, not by eye:

- The cinesrc CDN's 1080p rendition is **~5.7 Mbps** and the WiFi link sits at that edge, so the
  adaptive selector flapped 1080p<->720p every ~15 s (each switch re-inits the decoder) and audio
  underran (`AudioFlinger: BUFFER TIMEOUT`) every 10-20 s.
- ExoPlayer's 8 s HTTP connect/read defaults turned a slow segment into a failed load + retry,
  which is what made a dip into a long freeze.

Fixes: 60 s/180 s buffer (2 s to start, 5 s after a rebuffer), 15 s/30 s HTTP timeouts, and an
`AUTO_MAX_BITRATE` of 4.5 Mbps for the default Auto quality (the heavy rendition stays available
through the quality menu). After: **3-minute soak with 0 underruns and 0 resolution switches**.

Remaining playback work: a buffered-position indicator in the OSD, and per-device quality
persistence (a user who picks 1080p should keep it for the next episode).

## Status update (2026-12-03, fifth pass) - subtitles + coverage

- **Subtitles fixed for the entire series catalogue.** `/v1/play` built
  `/api/subtitles/tv/<id>/en`, which 404s for every episode; the TV shape needs
  `<id>/<season>/<episode>`. Movies were unaffected, so the app kept showing "subs: on" with
  nothing rendered. The endpoint is TMDB-keyed, so it is a *general* subtitle source (it covers
  titles vidrift does not stream) - no API key, and es/fr/de work too. Verified by pixel-diffing a
  paused frame with subtitles off vs on: the only changed pixels were one centred line at the
  bottom of the frame.
- **Coverage 48.8% -> 65.9%** (20 -> 27 of 41 home-row titles; cinesrc 10 -> 20). That is purely
  the warm budget: cinesrc series resolve in ~4 s now (was ~34 s of dead waiting after the URL
  bug), so warming spends 24 browser resolutions per run instead of 8.
- Multi-source redundancy improved 2 -> 5 titles (still thin: play-time failover mostly falls
  back to the device-minted vixsrc stream).
- Remaining gaps are **all movies (13)**: brand-new releases no backend carries yet. TV is
  effectively covered (one reality-show title).

## Status update (2026-12-03, sixth pass) - redundancy + player polish

- **Failover is real now.** Warming records a second portable source for titles that only have
  one, and it reads `GET /v1/coverage?detail=1` first so repeat runs skip titles that are already
  redundant and spend the budget only where a backup is missing. Multi-source grew 5 -> 7 and
  keeps climbing per run; coverage 68.3% at peak (67.5% as the TMDB row rotates).
- **Quality is remembered per device** (720p chosen once stays chosen, verified across a restart)
  and **the OSD shows buffered progress** (dim bar ahead of the playhead; verified by pixel
  measurement: 423 px of buffer ahead of the play position).
- **Regression fixed:** the Auto bitrate cap had filtered 1080p/4K out of the quality menu
  (the menu was built from the filtered track list). It now uses a fixed ladder merged with what
  the stream reports, and a chosen height means "this resolution or lower".

Open items worth doing next:
1. ~~**Run cadence**~~ - DONE: cron moved to `*/30` in both `engine/wrangler.toml` (the cron that
   actually dispatches the runner; deployed and confirmed) and the workflow's own `on.schedule`.
   Queue drains are unaffected because `POST /v1/request` dispatches immediately.
2. Coverage of *new releases* (13 movies): no portable backend carries them yet - this is the case
   for device-side capture (vidfast) or another backend, not more warming.
3. Landing page + install guide + signed release APK (the app is still `assembleDebug`).

## Status update (2026-12-03, seventh pass) - honest metric + first release

- **Coverage was under-reporting by ~17 points.** vixsrc is IP-bound, so its URLs can never be
  cached, but *whether it carries a title* is a catalogue fact and the app mints its own token on
  the device. `/v1/coverage` now reports both `coveragePct` (cache: 67.5%) and `playablePct`
  (cache + device-mintable: **85.0%**), backed by a new `title_capability` table that stores
  availability only. The 6 genuinely missing titles are unreleased.
- **First signed, published release: 0.2.0.** Release keystore (passphrase in the DPAPI vault),
  versionCode 2, 8.5 MB APK verified with apksigner, installed and played on the Fire TV, published
  as a GitHub prerelease with `INSTALL.md` (Downloader / adb instructions).
- Remaining Phase 3/5 items: landing page, in-app self-update (GitHub Releases API), telemetry on
  play success, Stremio adapter, `ivriir.com`.
