# VeriStream — Master Plan

**Version:** 0.1 (2026-12-02)
**Depends on:** [01-research-baseline.md](01-research-baseline.md)

---

## 1. Vision

**One search → it plays.**

An Android TV / Fire TV app backed by a server-side engine that health-checks streaming
providers on the full play path and only ever surfaces the ones that currently work.
The user never sees a provider list, a dead link, or a source picker.

### Core differentiators (vs. today's apps)

| # | Principle | How current apps fail |
|---|---|---|
| 1 | **Zero-config** | CloudStream needs Discord repo links; Stremio needs addon installs |
| 2 | **Health-gated providers** | Stremio/CloudStream show everything, dead or alive; users triage manually |
| 3 | **Auto-select + silent fallback** | Source lists with 30+ entries, duplicates, dead links |
| 4 | **TV-first** | Apps that need a mouse, URL typing, or a phone to configure |

### Non-goals (v1)

- Torrent / debrid streaming (HTTP providers only; torrent layer is a possible v2 like Stremio).
- iOS / web clients.
- User accounts & sync (v1 anonymous + local watch state; sync later).

---

## 2. System architecture

```
┌────────────────────────┐        ┌─────────────────────────────────┐
│  Android TV / Fire TV  │  HTTPS │          ENGINE (server)        │
│  Client (Kotlin)       │◄──────►│  ┌───────────┐  ┌────────────┐  │
│                        │        │  │ Registry  │  │ Health     │  │
│  - Compose for TV UI   │        │  │ (JSON/git)│  │ probes     │  │
│  - Media3 player       │        │  └─────┬─────┘  └────────────┘  │
│  - Watch state (local) │        │        │        ┌────────────┐  │
└────────────────────────┘        │        └───────►│ Ingestion  │  │
                                  │                 │ (FMHY diff │  │
     TMDB API (metadata) ─────────┼────── client ───│  watcher)  │  │
                                  │                 └────────────┘  │
                                  └─────────────────────────────────┘
```

**Components**

- **Client (`app/`)** — thin TV-native player + browser UI. No scraping logic in the app.
- **Engine (`engine/`)** — the only thing that talks to providers:
  - *Registry*: canonical provider data (git-tracked JSON files).
  - *Health checker*: scheduled full-path probes; publishes `status.json`.
  - *Resolve API*: search / detail / stream-resolution endpoints used by the client.
  - *Ingestion*: watches FMHY wiki commits, CloudStream repos, provider status pages; proposes registry updates.
- **Registry (`registry/`)** — one JSON file per provider; git history = audit log of provider/domain changes.

**Client contract:** on launch (and every ~30 min) the app fetches the green+yellow
provider set + scores. Search and playback requests go through the engine API.

---

## 3. Provider registry spec

One file per provider: `registry/providers/<id>.json`. Schema (v1):

```json
{
  "id": "7movies",
  "name": "7Movies",
  "kind": "pstream-fork",
  "tier": "aggregator",
  "domains": ["7movies.ws", "7movies.ac", "7shows.st"],
  "domainSources": ["https://7domains.fans/"],
  "language": ["en"],
  "nsfw": false,
  "capabilities": {
    "movies": true, "tv": true, "subs": true,
    "maxQuality": "4k", "adToggle": true
  },
  "adapter": {
    "type": "pstream-v2",
    "config": { "embedPlayer": "vidrift" }
  },
  "discoveredFrom": "fmhy:streaming:superstar",
  "addedAt": "2026-12-02",
  "notes": "FMHY superstar; official domain list at 7domains.fans"
}
```

**Adapter types (v1):**

| type | covers | notes |
|---|---|---|
| `pstream-v2` | P-Stream / movie-web forks (dozens of FMHY superstars) | One generic adapter, per-provider config |
| `stremio-addon` | any Stremio addon (stream resource) | Free ecosystem via [addon protocol](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/protocol.md) |
| `custom` | anything else | Small per-provider script (TypeScript), isolated sandbox |

**Registry update flow:**
ingestion proposes changes (new provider, domain swap, retire) → PR/diff against
git → human approves initially, automated once stable → engine reloads.

---

## 4. Health engine spec

### Probe levels

| Level | What | Frequency | Cost |
|---|---|---|---|
| L0 | DNS + HTTPS GET homepage, TLS validity | 15 min | trivial |
| L1 | Search a canary title; assert ≥ 1 result | hourly | low |
| L2 | **Full path:** search → first item → detail → resolve embed → extract stream URL → HEAD/Range request on m3u8/mp4 | 6 h + on-demand | medium |
| L3 | Deep sample: episode matrix for shows, subtitle presence | weekly | high |

**Canary pool:** 20 well-known titles across genres/years (top TMDB popular), rotated
per cycle to defeat caching. **Health ≠ HTTP 200** — L2 is the source of truth.

### Scoring & states

```
score = 0.6 * l2SuccessRate(7d) + 0.3 * l1SuccessRate(7d) + 0.1 * l0SuccessRate(7d)
```

| State | Rule | Client visibility |
|---|---|---|
| 🟢 green | score ≥ 0.9 | served, full priority |
| 🟡 yellow | 0.5 ≤ score < 0.9 | served, deprioritized |
| 🔴 red | score < 0.5 sustained 24 h | **hidden** |
| ⛔ quarantined | repeated hard failure / code fix needed | hidden + alert |

### Domain failover

Probe every entry of `domains[]` each cycle. If primary fails 3 consecutive cycles
while a mirror passes → auto-promote mirror, log the change, alert (Discord/Telegram).

### Output API

- `GET /v1/registry` — green+yellow providers with scores (client bootstrap).
- `GET /v1/status/:id` — per-provider detail (debug dashboard).
- State-change webhooks → ops channel.

---

## 5. Client UX spec (TV-first)

### Screens

1. **Home** — rows: Continue Watching, Trending (TMDB), New Episodes, Genres. First card focused in < 1 s.
2. **Search** — voice-first (Fire TV mic / Android TV search intent), remote-typing fallback, results grid.
3. **Detail** — poster, synopsis, cast, seasons/episodes. **Play button focused by default.**
4. **Player** — Media3/ExoPlayer; subtitles; resume; "switch source" lives in the menu, not the main flow.
5. **Settings** — minimal: language, subtitles, clear data, check for updates. *Advanced → provider health dashboard* (debug only).

### Auto-select (the core UX)

```
rank = qualityScore (resolution, codec, bitrate) × providerHealth
     + firstSegmentLatencyBonus
```

- Engine returns ranked candidates; client auto-plays #1.
- **Silent fallback:** playback error in first 10 s or stall > 8 s → auto-advance to next candidate; small non-blocking toast "Switched source".
- User never chooses unless they explicitly open "Switch source".

### Hard TV rules

- Every interaction reachable via D-pad; no hover states, no mouse ever.
- 10-foot typography; overscan-safe margins; loud focus visuals.
- Predictable Back behavior; skeleton loaders everywhere.
- Target: **< 2 s from press Play to first video frame.**

### Device targets

- Android TV (Google TV, Shield, onn., TCL/Hisense sets) — minSdk 23.
- Fire TV Stick 4K / 4K Max / Lite (Fire OS 7+) — perf-test on the weakest stick.
- Note: Fire TV Stick **Select** can't sideload Android apps (skip in QA matrix).

---

## 6. Tech stack

| Layer | Choice | Why |
|---|---|---|
| Client | **Kotlin + Jetpack Compose for TV + Media3/ExoPlayer** | Native leanback/focus handling, ExoPlayer HLS mastery, best Fire OS compat. Flutter's TV story is weaker. |
| Engine | **TypeScript on Cloudflare Workers** | P-Stream ecosystem is JS; free tier, zero-ops, cron built in; Playwright-free for v0 (P-Stream forks are JSON APIs) |
| Storage | **D1 (Cloudflare's SQLite)** | Same SQLite schema, distributed; registry itself stays git-tracked JSON |
| Scheduler | **Cron Triggers** | Native scheduled probes; paid plan ($5/mo) only if CPU limits bite |
| Metadata | TMDB API | Don't scrape provider metadata; map IDs (Stremio-style). Keys live as engine secrets — never in the APK |
| Hosting | **Cloudflare (Workers + D1)** | $0 MVP, no server to manage, no fixed IP (legal posture); workers.dev subdomain works before the domain is registered |

---

## 7. Distribution & updates

- **Install:** APK via [Downloader by AFTVnews](https://www.aftvnews.com/downloader) (short code), plus direct APK on a simple landing page.
- **Updates:** GitHub Releases as APK source; in-app update check on launch.
- **Stores:** avoid Play/Amazon initially (policy risk mirrors CloudStream's [MPA history](https://torrentfreak.com/cloudstream-takes-site-and-code-offline-in-response-to-hollywood-complaint-230323/)); store posture = "player pointed at an API" (same as Stremio/Nuvio).
- **Client config:** engine base URL compiled in, with fallback URLs baked in (domain rotation without app update).

---

## 8. Risks & mitigations

| Risk | Mitigation |
|---|---|
| ACE / legal enforcement | Server-side abstraction, movable backend, store-less distribution, jurisdiction-aware hosting |
| Domain churn | Mirror tracking + auto-promotion + ingestion of provider status pages |
| Embed obfuscation / hostile sites | CF Browser Rendering fallback ($5/mo); quarantine workflow |
| Workers egress IPs challenged by providers | **Resolved 2026-12-02:** spike = 18/20 domains OK from Workers, no bot-walls. Keep L0 probes as canary; Browser Rendering ($5/mo) only if a future provider blocks |
| Rate limiting by providers | Distributed probe timing, caching, per-domain politeness |
| Low-end Fire TV perf | Thin client; all resolution/extraction server-side |
| Single maintainer bus factor | Everything git-tracked + documented from day 1 (this folder) |

---

## 9. Success metrics

- Registry: # providers, % green at any time, mean time from provider death → auto-hidden.
- Playback: play success rate (opt-in telemetry), auto-play acceptance (user doesn't hit "switch source"), time-to-first-frame.
- Retention: weekly active devices after install.
