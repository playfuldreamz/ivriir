# Research Baseline — Provider Landscape, Existing Apps, TV UX

**Date compiled:** 2026-12-02
**Status:** Complete (web-verified)
**Scope:** How to obtain/maintain an updated list of streaming providers (fmovies / 7movies.ws class), what's currently on Android TV / Fire TV and why it's weak, and the TV UX baseline to beat.

---

## TL;DR

- No single "updated provider list" exists. The ecosystem solves it in layers: community-vetted human lists (FMHY), machine-readable extension registries (CloudStream, Miru, Stremio), and provider-published domain/status pages.
- The #1 complaint about today's top apps (Stremio, CloudStream) is exactly what VeriStream targets: exhaustive source lists where some don't work, and config burden pushed onto the user.
- The health-check/engine model is validated by partial precedents (CloudStream's per-plugin `status` flag, IbbyLabs' Stremio addon uptime tracker, AIOStreams' dedup/sort layer) — **nobody has combined them into a zero-config TV app.**

---

## 1. Where updated provider lists come from

### Layer 1 — Community-vetted human lists (discovery)

- **FMHY streaming wiki** — <https://fmhy.net/video>
  - The de-facto living index: ~70+ current aggregators, quality tiers (🌟 superstar / ⭐), per-site mirrors, popup/redirect ad notes.
  - Backed by a [grading page](https://fmhy-grading.pages.dev/) scoring sites on ads, speed, subs.
  - **Git-backed:** raw markdown at <https://raw.githubusercontent.com/wiki/fmhy/FMHY/Streaming.md> — updates on commit, so diffs can be watched and auto-ingested.
- **r/piracy megathread & FMHY domain updates** — secondary confirmation of site status.

### Layer 2 — Machine-readable extension registries (the engine's inputs)

- **CloudStream** (most mature ecosystem):
  - Meta-registry of community repos: [cs-repos/repos-db.json](https://github.com/recloudstream/cs-repos/blob/master/repos-db.json) — lists `repo.json` URLs with `verified` flags (MegaRepo, phisher98, Blazing, etc.).
  - Each repo serves a `plugins.json`, e.g. the [official one](https://raw.githubusercontent.com/recloudstream/extensions/builds/plugins.json).
  - **Each plugin entry carries a `status` field maintainers flip remotely:** `0 = Down, 1 = Ok, 2 = Slow, 3 = Beta` (schema comment: [extension build.gradle example](https://codeberg.org/YoshiCantCode/cloudstream-extensions-multilingual/raw/branch/master/FilmanProvider/build.gradle.kts); app-side usage: [plugin system docs](https://deepwiki.com/recloudstream/cloudstream/5-plugin-system)). This is exactly VeriStream's health model, but manual and per-repo.
- **Miru**: single clean [index.json](https://raw.githubusercontent.com/miru-project/repo/main/index.json) of ~130 JS extensions (name, package, version, language, NSFW flag) — good schema reference.
- **Stremio ecosystem**:
  - Addons follow an [open protocol](https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/protocol.md) (`manifest.json` + `catalog`/`stream` endpoints).
  - Public community catalog API: [stremio-addons.net/api/v0/addons](https://docs.stremio-addons.net/developers/api) (paginated, no auth).
  - Apps like [NuvioTV](https://github.com/NuvioMedia/NuvioTV) already consume Stremio addons — supporting the protocol adds a free provider ecosystem.
- **Uptime precedent:** [IbbyLabs uptime tracker](https://uptime.ibbylabs.dev/) monitors Stremio addon status at scale.

### Layer 3 — Scraper/API code (how providers are actually consumed)

- Today's top aggregators are mostly **P-Stream (movie-web) forks** — FMHY even maintains a [P-Stream Forks tier](https://fmhy.net/video). They expose JSON APIs, so **one generic P-Stream adapter covers dozens of superstar-tier providers**.
- 7Movies ships its own embed player for site owners: [vidrift.net](https://vidrift.net/).
- ConsumeNet-style APIs (api.consumet.org) survive in forks; useful reference, but lag behind site changes vs. owning the adapter.

### Provider-published domain lists (domain churn is the norm)

- Example: [7domains.fans](https://7domains.fans/) — official address list for 7Movies/7Shows ("if one stops working, use the next").
- Most top sites maintain status pages (rentry.co pages, hydrahd.info, vidbox.website) and Discord/Telegram channels announcing domain changes.

---

## 2. Reality check on the example sites

| Site | Status |
|---|---|
| **fmovies** | Original network [shut down by ACE on Aug 29, 2024](https://rottenwifi.com/new-movie-streaming-sites-fmovies/); every "fmovies" today is a clone. Lesson: brand ≠ working. |
| **7movies.ws** | Current-gen aggregator, FMHY superstar tier, recently registered, [rated legit/safe](https://www.scamadviser.com/check-website/7movies.ws), 4K / dual audio / ad-toggle, mirrors + own domain list. This is the profile VeriStream targets. |

---

## 3. Current Android TV / Fire TV landscape (the baseline to beat)

| App | Status | Core flaw for TV |
|---|---|---|
| Cinema HD + clones | [Dead early 2026](https://koditips.com/cinema-hd-alternatives/) ("Support Terminated") | Category is churn-and-burn; users lose their app overnight |
| Stremio (+ addons) | Active, best-known alternative | [Dozens of duplicate/dead results per title](https://www.razorman.net/aiostreams-el-addon-que-ordena-todos-tus-addons-de-stremio/); addon config burden; [AIOStreams](https://aiostreams.org/) exists just to merge/dedupe/sort |
| CloudStream | Active, powerful | Extension repos shared via **Discord links**; repos rot — open issue lists [15+ dead extractors](https://github.com/recloudstream/cloudstream/issues/2399); got [MPA'd in 2023](https://torrentfreak.com/cloudstream-takes-site-and-code-offline-in-response-to-hollywood-complaint-230323/) (hence decentralization) |
| NuvioTV / VyseTV / SkyStream | Active | Better UI, but still addon/plugin config |
| Syncler | Active, paid | Requires debrid service + provider subscription |
| Site-official APKs (Atlantic, Nexa, FlyStream, etc.) | Active | Single provider, no aggregation, unvetted |

**User-side pain (from the [Android TV piracy guide](https://rentry.co/androidtvpiracy), 60k+ views):** sideloading via phone file transfer, typing extension URLs with a remote, mouse-cursor apps to reach UI elements remotes can't. Also: Fire TV Stick **Select** model can't run sideloaded Android apps at all.

---

## 4. TV UX baseline (official guidelines)

- **Google Android TV design** — <https://developer.android.com/design/ui/tv/guides/foundations/design-for-tv>
  - 10-foot UI: large text, low info density; D-pad navigation with instant, unique feedback per press.
- **Amazon Fire TV design & UX guidelines** — <https://developer.amazon.com/docs/fire-tv/design-and-user-experience-guidelines.html>
  - 10-foot UI principles: clear/simple/low density; put important content first; minimize text input (offer good defaults); "when the user sits down, the TV should immediately offer something to watch."
- Implication for VeriStream: provider management, source lists, and URL typing are **design failures on TV**, not features.

---

## 5. Gotchas & risks found in research

1. **Enforcement:** ACE shut down fmovies (2024) and pressured CloudStream (2023). Plan for store-less distribution and a movable backend.
2. **Domain churn:** providers rotate domains constantly; engine must track mirrors (7domains.fans pattern) and auto-promote.
3. **Health ≠ HTTP 200:** homepage checks are meaningless; must probe search → detail → resolved stream.
4. **Metadata:** don't scrape per-provider metadata; use [TMDB API](https://developer.themoviedb.org/docs/getting-started) and map provider IDs (like Stremio / [MediaFusion](https://github.com/mhdzumair/mediafusion) do).
5. **Low-end hardware:** Fire TV sticks are weak; keep resolution/extraction server-side, client thin.
6. **Distribution:** [Downloader by AFTVnews](https://www.aftvnews.com/downloader) is the standard sideload path for Fire TV; in-app self-update required (no Play Store).

---

## Appendix — all sources

- FMHY streaming wiki: <https://fmhy.net/video> · raw: <https://raw.githubusercontent.com/wiki/fmhy/FMHY/Streaming.md> · grading: <https://fmhy-grading.pages.dev/>
- CloudStream: repos-db: <https://github.com/recloudstream/cs-repos/blob/master/repos-db.json> · official plugins.json: <https://raw.githubusercontent.com/recloudstream/extensions/builds/plugins.json> · dead extractors issue: <https://github.com/recloudstream/cloudstream/issues/2399> · MPA story: <https://torrentfreak.com/cloudstream-takes-site-and-code-offline-in-response-to-hollywood-complaint-230323/>
- Miru registry: <https://raw.githubusercontent.com/miru-project/repo/main/index.json>
- Stremio: addon protocol: <https://github.com/Stremio/stremio-addon-sdk/blob/master/docs/protocol.md> · catalog API: <https://docs.stremio-addons.net/developers/api> · AIOStreams: <https://aiostreams.org/> · uptime tracker: <https://uptime.ibbylabs.dev/>
- 7Movies: domain list <https://7domains.fans/> · embed player <https://vidrift.net/> · trust check <https://www.scamadviser.com/check-website/7movies.ws>
- fmovies history: <https://rottenwifi.com/new-movie-streaming-sites-fmovies/>
- Cinema HD death + alternatives: <https://koditips.com/cinema-hd-alternatives/>
- Android TV piracy guide (user pain): <https://rentry.co/androidtvpiracy>
- TV UX: <https://developer.android.com/design/ui/tv/guides/foundations/design-for-tv> · <https://developer.amazon.com/docs/fire-tv/design-and-user-experience-guidelines.html>
- MediaFusion (architecture reference): <https://github.com/mhdzumair/mediafusion>
- NuvioTV: <https://github.com/NuvioMedia/NuvioTV> · Downloader: <https://www.aftvnews.com/downloader>
- TMDB API: <https://developer.themoviedb.org/docs/getting-started>
