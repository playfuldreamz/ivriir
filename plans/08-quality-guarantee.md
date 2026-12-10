# Guaranteeing 1080p / 2160p, and making quality seamless

Status: proposal (research + strategy). Written 2026-12-08/09 from live measurement, the client and
engine source, and three research reports in `workspace/research/`.

Read with `plans/04-playback-quality.md` (why 1080p stalls) and `plans/05-4k.md` (what 4K took).
This plan is the next layer: **stop hoping for a rung and start knowing it before PLAY.**

---

## 1. What the ask actually is — three different guarantees

"Guarantee 1080p and 2160p" can mean three things, and they cost very differently. Name the one you
are promising, per title, in the UI.

| Level | Promise | How you know it | Cost |
|---|---|---|---|
| **G0 — Availability** | "this title exists on a backend" | `title_capability` (already stored) | ~0, already have it |
| **G1 — Ladder** | "this title has a ≥1080p (≥2160p) rendition" | parse the master playlist, store the ladder | probe + schema (cheap) |
| **G2 — Playback** | "it will actually render at that rung on this box, on this link" | G1 + measured origin throughput + decoder capability + warm | the real work |

Today Ivriir has **G0 only** (and a partial one). The app can *discover* a ladder on the player screen,
after PLAY, by fetching the master — and then it may still cap itself to 720p. That gap is the whole
problem: the ladder is known too late, by the wrong component, and is not persisted anywhere.

---

## 2. Measured baseline (2026-12-09, live, not memory)

Commands and raw output: `workspace/research/ladder_audit.{py,log,json}`,
`workspace/research/cinesrc_ladder_sample.py`, `workspace/research/probe_cinesrc_4k.py`.

### 2.1 Engine coverage is thin and single-backend

```
GET /v1/coverage  (2026-12-09T00:43Z)
  titles 41   covered 20 (52.6%)   playable 84.2%
  multiSource 0   cacheWideTitles 30   perBackend { cinesrc: 20 }
```

- **cinesrc is the only engine-served backend right now.** vidlink yields ~12%, vixsrc/vidfast are
  IP-bound by design, vidrift is dead. `multiSource: 0` means no home-row title has two cached
  portable sources.
- Of 45 row titles probed through `/v1/play`, **34 had no cached candidate at all** (the 12 h TTL
  and the CI budget, not a provider gap). Coverage is a *cache* problem before it is a *quality*
  problem.

### 2.2 The ladder is per title, and it is not always what the docs say

Parsed from each cached master:

| title | ladder (height @ kbps) |
|---|---|
| The Odyssey (1368337) | **2160 @ 12 256**, 1080 @ 5 692, 720 @ 2 628 |
| Spider-Man: Brand New Day | 1080 @ 5 692, 720 @ 2 628 |
| The Gallerist / Clayface / Wildwood / Trinity | 1080 @ 2 992, 720 @ 1 328 |
| Avengers: Doomsday | 1080 @ **1 692**, 720 @ 928 (upscaled 1080) |
| Whalefall | **480 only**, 1 396 |

- **cinesrc serves 2160p.** `probe_cinesrc_4k.py`: the 4K variant is fMP4/H.264 (`avc1` + `mp4a` in
  the init segment), **3840x2160 @ 12.26 Mbps**, 6.34 MB per 8 s segment, **330 Mbps from a
  different IP** → portable, and it is *already in the engine's cache path*.
- The old note "a cinesrc master has exactly two variants" is **falsified as a general rule**
  (`backends-research.md` is corrected in this session). The ladder must be measured, not assumed.
- **1080p is not one thing.** 1 692 kbps "1080p" is an upscale; 5 692 is real. A guarantee should
  carry a bitrate floor per rung or it will promise pixels that are not there.
- Catalog titles (8/8 sampled through the repo's own browser resolver: Shawshank, Matrix, Inception,
  Godfather, Dark Knight, Oppenheimer, Dune 2, GoT S1E1) are **1080 @ 2 905–4 692 + 720**, i.e.
  **cinesrc gives a real 1080p for the catalogue**, and it resolves in 5–8 s.

### 2.3 Where the client throws the ladder away

| fact | file:line |
|---|---|
| Auto (the default) is **720p**: `setMaxVideoSize(1920, 720)`, 4.5 Mbps cap | `MainActivity.kt:3444-3448`, `AUTO_MAX_BITRATE` `:2890` |
| The menu even labels it "Auto (720p - smoothest on WiFi)" | `:3991` |
| Detail resolves **nothing** about quality; only a WebView prewarm when the saved pin is ≥2160 | `:1246-1266`, `WebViewPrewarm.wants4k` |
| `start()` fetches **every** candidate's master on the PLAY path just to rank them | `:1339`, `EngineApi.rankCandidates` `:218` |
| The player re-fetches the master twice more (menu + clamp) | `:3788`, `:4035` |
| 1080p/2160 rows are always routed to a **vidfast re-mint** when the current source lacks the rung | `:4005-4027`, `:4158-4164` |
| The pin only applies mid-playback; the *default* open is 720 | `applyQuality` `:4129-4260` |
| Engine stores URL + referer only — **no ladder, no variant URL, no bitrate** | `engine/schema.sql:53-66` |
| Probe resolves a URL only; nothing parses `#EXT-X-STREAM-INF` | `tools/probe/backends.py` |

So the app *can* play 1080p and 2160p today, but only by paying a per-play discovery + re-mint, and
only after the user asks. Default is 720 by construction.

### 2.4 Device envelope — measured on the TV itself (2026-12-08, `adb`)

| fact | measured value | why it constrains the plan |
|---|---|---|
| model / board | **AFTMM / mantis** | 2018 Fire TV Stick 4K |
| OS / API | **Android 7.1.2, SDK 25 (Fire OS 6)** | our docs said "Fire OS 7"; API 25 changes MediaCodec/DV behaviour and the `GET_SIGNATURES` path |
| ABI | **armeabi-v7a (32-bit)** | 4K buffers + two players in a 32-bit address space |
| RAM | **1 836 856 KB total (~1.75 GB)** | the app's "2 GB device" comments are wrong; OOM headroom is ~300-400 MB, not ~1 GB |
| H.264 decoder | `OMX.MTK.VIDEO.DECODER.AVC`: max **4096x2304**, bitrate **1–157 Mbps**, 60 fps, **5 concurrent**, adaptive | 4K AVC *is* advertised (so a "Level 4" hard cap is not what the codec declares); the practical limit is measured (7% stall at 16.22 Mbps), not a level check |
| HEVC decoder | max 4096x2176, 157 Mbps, 5 concurrent, tunneled | HEVC is the better 4K path, as already assumed |
| Dolby Vision | `DVHE.STN`, `DVHE.STH`, `DVAV.SER` decoders present (profiles not declared in XML) | DV **Profile 7** (dual-layer) support is unverified → treat as a filter, not a fact (§6) |

Consequence: the memory budget for "two standby players + a 12–16 s WebView pre-mint + 4K buffer" is
tighter than planned. Sequence the pre-mint against the standby players, keep the 4K buffer
profile short (already 30/60 s in the client), and **`destroy()` the WebView as soon as the
vidfast token is captured** (detach from its parent too) rather than holding it until Detail
exits: on 32-bit `armeabi-v7a` with API 25, virtual-address fragmentation hurts as much as
the physical RAM ceiling.



## 3. What the research says (three reports, one page)

Reports: `workspace/research/quality-sources.md` (source audit),
`quality-guaranteed-routes.md` (debrid/usenet/VPS),
`quality-seamless-player.md` (Media3 1.5.1 + TV UX).

### 3.1 Sources — what can actually deliver which rung

| source | 1080p | 2160p | mint | portable | verdict |
|---|---|---|---|---|---|
| **cinesrc** | yes, 8/8 catalog (2.9–4.7 Mbps) | **yes on some titles** (measured 2160 @ 12.26 Mbps AVC) | headless browser, 5–8 s | **yes** | **the 1080p backbone; the only *portable* 4K found** |
| **vidsrc.sh** | **yes, and it says so in JSON** | no (0/13) | plain HTTP JSON, 3–4 hops, no browser | meta API portable; stream token IP-tagged | **adds a quality-asserted 1080p tier** (`file_name` carries `[1080p]`) |
| **vidfast.vc** | yes | yes (16.22 Mbps AVC High 5.0) | browser `_protection` flow, 12–16 s | no (IP-bound) | 4K when cinesrc has none; device mint |
| **vidrock.net** | claimed | claimed | `GET /api/movie/<id>` → 15 named servers, opaque AES token | unknown | breadth/fallback research item, not a drop-in |
| vixsrc.to | no (720 max) | no | plain HTTP, 2 s | no | 720 failover only |
| vidlink.pro | sometimes (~12%) | no | browser | yes | opportunistic |
| vidrift | — | — | — | — | dead |
| *(debrid/torrent)* | yes | **yes, remux 40–80 Mbps, HEVC** | API, 1–3 s cached | yes (TorBox `user_ip` permalink) | the only *true* 2160p guarantee; paid, high legal exposure |

Full candidate audit (20+ providers, live probes where reachable) is in `quality-sources.md`.
Two corrections it forces on our own docs: **16 hosts are authoritatively NXDOMAIN** (`vidsrc.pro`,
`vidsrc.xyz`, `vidsrc.in/.vip/.icu`, `moviesapi.club/.to`, `rivestream.org/.live`, `hexa.watch`,
`superembed.cc`, `2embed.skin`, `player.autoembed.cc`, `shows.mov`, `wwembed.xyz`, `vidrex.fun`) —
any list citing them is stale; and **no new HLS ladder came out of any survivor** (all are progressive
MP4, obfuscated, or bot-checked). The audit's "no second 2160p source" is true of *its* scan but not
of the pipeline: **cinesrc's per-title 4K is the second one** (§2.2), which it did not re-measure.

### 3.2 Media3 1.5.1 — what is possible, and what is not

From `quality-seamless-player.md` (verified at the 1.5.1 tag):

- **Pre-resolve a ladder: YES, cheaply.** `HlsPlaylistParser`/`HlsMultivariantPlaylist` parses a
  master with no player. A master is a few KB. `allowChunklessPreparation` (default true) means the
  track groups exist from the multivariant playlist alone.
- **"Preload N variants of one item": NO first-party API in 1.5.1.** `PreloadConfiguration` is
  next-*item* preloading; `PreCacheHelper` is 1.8.0. `PreloadMediaSource` works per source (one per
  rung), but each is a prepared `MediaPeriod` in memory — risky on the measured 1.75 GB box with two standby
  players already.
- **A rung switch today costs a re-mint + source swap (~1–3 s blackout), not a decode change.** If the
  variant URL is known up front, a switch is a `setMediaItem`/`setTrackSelectionParameters` repin —
  **sub-second, no blackout** — because the same source's ladder is one `HlsMediaSource`.
- **Playlists are cacheable too**: pass the existing `SwapCache` `DataSource.Factory` into the HLS
  factory and the master + variant playlists land in the same `SimpleCache` as the segments.
- **ABR reality**: opens at `estimate × 0.7`, climbs after 10 s buffered, drops after 25 s.
  **Corrected after review (read at the 1.5.1 tag):** `setMinVideoSize` is a hard filter, but the
  fallback is *not* always the lowest track — `DefaultTrackSelector.VideoTrackInfo
  .compareQualityPreferences` prefers **higher** quality when a track is within `max` but outside
  `min` ("it gets us closest to satisfying the violated min constraints"), and prefers **lower** only
  when a track is outside *both* bounds or fails renderer capabilities. So a 1080p request landing on
  480p points at **renderer-capability rejection** (codec profile/level) or `forceLowestBitrate` —
  check `DeviceCapabilities` first, not the size bounds. And the default initial bandwidth estimate
  is **1 Mbps** (`DEFAULT_INITIAL_BITRATE_ESTIMATE`), with no cache awareness — see §4.2.
- **TV precedent**: Netflix puts the quality label on the detail page and starts lower then climbs;
  Disney+ exposes Auto/Medium(1080)/Saver; YouTube has auto + manual. None expose a raw ladder.

### 3.3 The guaranteed-2160p route if free sources are not enough

`quality-guaranteed-routes.md`, measured today: Torrentio returns **277 streams** for one IMDb id,
2160p remuxes of 40–110 GB, but **0 usable URLs without a debrid key**; with a debrid key the addon
resolves server-side. TorBox is the only provider whose docs fit a server-mediated design
(`checkcached` batch, `requestdl?redirect=true` permalink, `user_ip` to pick the nearest CDN and to
satisfy the IP problem). ExoPlayer on this box handles MKV + HEVC + Range; the real risks are
60–80 Mbps over WiFi and DTS-HD/TrueHD audio (no decoder) — so default to 2160p HEVC *encodes*
(15–25 Mbps), remux opt-in.

---

## 4. The strategy

**One sentence:** measure each title's real ladder once, in the engine; promise the best rung that
backend + link + decoder can actually hold; resolve and warm it on the Detail screen; open at 1080p by
default; and treat 2160p as a known, pre-minted upgrade rather than a blind source swap.

### 4.0 The quality contract

A per-title record, computed by the engine and shown on Detail:

```
contract(title, device) = highest rung R such that
    ladder(R).exists                      (from probe, per backend)
  AND ladder(R).kbps >= floor(R)          (1080 >= 2500, 720 >= 800, 2160 >= 10000)
  AND originMbps(backend, host) * 0.85 >= ladder(R).kbps / 1000
  AND decoder.canDecode(R, codec, device) (H.264 4K marginal; no AV1; HEVC ok on AFTMM)
```

`guaranteedRung` is what the badge says and what PLAY opens at. Anything above it is an explicit
"try" with an honest wait. This turns "quality is wack" into a number the UI can defend.

### 4.1 Engine: know the ladder (P0/P1)

1. **Schema** `stream_variants` (migration 007, **applied to D1 2026-12-08**):
   `(tmdb_id, media_type, season, episode, backend, variant_key, standard_rung, width,
   height, kbps, codecs, variant_url, source_tier, checked_at)`, PK `(…, backend,
   variant_key)` with `variant_key = "<rung>|<codecs>"`. **Every PK column is NOT NULL**
   (`kbps`/`codecs` default 0/''): SQLite treats NULLs as distinct inside a PRIMARY KEY,
   so a nullable component makes `ON CONFLICT` never match and would duplicate the row on
   every probe run (verified: two identical ingests leave **3** rows, not 6).
   `standard_rung` is width-aware (`1920x800` = 1080). `source_tier` is
   `measured|declared`; a declared row (vidsrc.sh) has `variant_url NULL` and is never
   counted as a measured rung. Plus `origin_sample(backend, host, kbps, ttfb_ms,
   checked_at)`, PK `(backend, host)`.
2. **Probe** parses the master after resolving (`#EXT-X-STREAM-INF` → height/width/bandwidth/codecs,
   variant URI), stores every rung, and records the throughput of one segment fetch (the probe
   already downloads segments to warm). This is one function used by both cinesrc and any future
   backend; no per-backend logic.
3. **`/v1/play`** returns `variants` per candidate: `[{backend, height, kbps, codecs, url}]` plus
   `guaranteedRung` when the contract is computable. The client then never fetches a master on the
   PLAY path.
4. **`/v1/coverage`** reports *quality* coverage (`q1080Pct`, `q2160Pct`, plus
   `ladderTitles`/`with1080Titles`/`with2160Titles`) next to
   `playablePct`. This is the metric that makes "guarantee" a number instead of a claim.
5. **Warm the top-N 1080p rungs** (first 2 segments) in the 30-min cron for the home rows, so the
   first play of a row title is an edge HIT. Use a budgeted **GET**, not `HEAD`: Cloudflare's default
   cacheable-extension list contains **no `.m3u8` and no `.ts`** (verified in the docs in this
   session), so a warming GET only populates the edge when the URL is a cacheable extension —
   cinesrc works precisely because it disguises playlists and segments as `.jpg`/`.mp4` (which is why
   `cf=HIT` exists there at all). Treat warming as "works on some CDNs", not as a universal lever.
6. **Take provider-declared quality where it exists.** `data.vidsrc.sh/api.php?type=movie&tmdb=X`
   returns `file_name` containing `[1080p]` — no auth, no browser, cacheable per title. That is a
   ladder row the engine can store *without* resolving a stream, and it makes the badge honest for a
   whole catalogue before anything is played. (Same idea for any future provider that declares a
   resolution.) It also gives a second 1080p tier behind cinesrc — which is the redundancy
   `multiSource: 0` says we lack.

### 4.2 Client: promise on Detail, open at 1080 (P2/P3)

**Detail screen (new, ~0.2–0.6 s, cancellable, off the PLAY path):**
1. `EngineApi.playback()` once → candidates + variants (from P0). No master fetch needed.
2. Pick the rung as **`min(engine.guaranteedRung, clientLinkRung(hostMbps), clientDecoderMaxRung)`**
   — the engine proves the ladder exists and the origin is not throttled, but its `sourceKbps`
   is a datacenter measurement (`330000` kbps in the P0 check); only the TV's own EWMA and
   its `MediaCodec` capabilities can cap what it can hold. Never let "engine wins" override
   a slow local link.
3. Badge in the spec column (`SgLabel`, same instrument language):
   `READY · 1080P · 5.7 MBPS` (signal) or `READY · 720P · ORIGIN 1.4 MBPS` (amber) or
   `4K AVAILABLE · +12S` (amber, when only vidfast can serve 2160). A **declared-only** row
   (vidsrc.sh) shows `1080P · DECLARED`, never a measured MBPS.
4. **Prefetch, budgeted and cancellable** — and in this exact order, because fMP4 needs its
   init segment before segment 0 can decode:
   a. the **master** (`hlsUrl`) **through `SwapCache`'s `CacheDataSource.Factory`**, not a
      plain OkHttp call, so `HlsMediaSource` later gets a `SimpleCache` HIT on the master;
   b. the guaranteed rung: **media playlist + `#EXT-X-MAP` init segment + segment 0**;
   c. the next rung up: **media playlist only** (a few KB). Its segment 0 only if budget
      remains — one cinesrc 4K segment is **6.34 MB**, so "1080 + 2160 segment 0" already
      blows a 6 MB budget (measured; see §2.2).
   **The prefetched URLs must be the exact strings the player will load** — cinesrc mints a
   new UUID per resolve, so a re-mint is a cache miss by construction.
5. **Pre-mint 2160p only when the contract says 2160 exists** — and start it here, not on PLAY:
   cinesrc-4K needs nothing (same master), vidfast needs the 12–16 s WebView mint, so mint it while
   the user reads the synopsis (keyed by title+episode; discard on exit). On this 1.75 GB device do
   **not** run a pre-mint at the same time as two standby players (§2.4) — sequence them.

**PLAY:**
- **Always load the master playlist** (`hlsUrl`), never a single variant URL, and change rung with
  `setTrackSelectionParameters`. `setMediaItem(variantUrl)` tears down the `MediaPeriod` (the 1–3 s
  blackout) and, when audio lives in `#EXT-X-MEDIA` on the master, plays **silent video** —
  `HlsMediaSource` only reads audio renditions from the multivariant playlist. The stored
  `variant_url` exists for **Detail prefetch and diagnostics**, not for playback. (cinesrc's fMP4 is
  muxed — `mp4a` in `init.mp4` — so it would happen to play audio; do not rely on that.)
- **Seed the bandwidth estimate.** `DefaultBandwidthMeter`'s default initial estimate is
  **1 Mbps** (`DEFAULT_INITIAL_BITRATE_ESTIMATE = 1_000_000`, 1.5.1), and it has no idea segment 0
  of the 1080p rung is already in `SimpleCache` — `AdaptiveTrackSelection` opens at
  `estimate × 0.7`, so a cold open needs a **>8.1 Mbps** estimate to pick 5.7 Mbps 1080p. Pass
  `setInitialBitrateEstimate(...)` from Detail's measured prefetch throughput (and the per-host
  EWMA), and/or hold a short initial selection override on `guaranteedRung` for the first ~3 s, then
  release it to ABR. Without this, the prefetch is wasted: the player picks 720p and fetches it.
  **Two traps:** the real default for US WiFi is **3.2 Mbps** (country group 1), not 1 Mbps —
  3.2 × 0.7 = 2.24, still short of 5.7; and `Builder.setInitialBitrateEstimate` only takes
  effect until `totalElapsedTimeMs >= 2 000` / `512 KB` transferred, so a **shared singleton
  meter keeps the previous title's `SlidingPercentile`** and the seed does nothing. Construct a
  fresh `DefaultBandwidthMeter` per playback (or rely on the override, which is deterministic).
  Cache reads do not pollute the estimate: `CacheDataSource` reports `isNetwork = false` and
  `DefaultBandwidthMeter` ignores those (`isTransferAtFullNetworkSpeed`).
- **Promote by CEILING, not by repin.** Open with `max = ceilingFor(climbRung)` (the highest
  rung the device can decode) and `min = pinFloor(contract)`. `AdaptiveTrackSelection` then
  climbs 1080 -> 2160 on a segment boundary once 10 s are buffered and bandwidth clears it.
  A repin at t=20 s would **flush the buffer**: `HlsSampleStreamWrapper.selectTracks()` sets
  `forceReset = true` whenever the selected track list changes (1.5.1 line 431/456), which
  clears `mediaChunks` and re-seeks - measured as the `state=2 buf=0` blip at the old 4 s
  release. Reserve `setTrackSelectionParameters` for explicit manual rail switches.
- **Switch a rung without a source swap**: repin the master (above). `setMediaItem` is reserved for
  a true cross-source swap, or for a backend that only exposes per-rung masters (check at P1 — two
  of the current backends do not, one might).
- If the contract can only hold 720p, open 720 and say why. Honesty is the feature.
- Keep the existing quality rail as a manual override; default it to the contract rung, not "Auto 720".

**Device/quality memory:** keep the device pin, but add a **per-title last-successful rung** and a
`sourceMbps` sample. A 720 pin earned on one cold title should not cap the next twelve.

### 4.3 Where 2160p actually comes from (ordered)

1. **cinesrc 4K when present** (portable, no mint, measured 12.26 Mbps H.264 on The Odyssey) — probe
   the rung, prefer it, and extend the sample so we know how often it appears.
2. **vidfast device mint** (16.22 Mbps AVC High 5.0, IP-bound, 12–16 s) — pre-minted on Detail.
3. **Debrid tier** (P4, opt-in): the only route that makes 2160p a *contract* rather than a lottery.
   Engine resolves `imdb → Torrentio rows → cached 2160p HEVC → TorBox requestdl?redirect=true&user_ip`
   and caches hash→URL in D1. No client restructure needed: it is just another candidate with a
   ladder. Start with the 1-day probe from §9.2 of that report before promising anything.

### 4.4 Levers not on the current list (worth taking)

| # | lever | why it matters | effort |
|---|---|---|---|
| 1 | **Quality badge on Detail** | the user stops needing the menu; the promise is visible before PLAY | S |
| 2 | **Ladder cache in `SimpleCache`** | player's master fetch becomes a HIT; saves an RTT per play | S |
| 3 | **Prefetch 1 segment of the guaranteed rung** | first frame at 1080p instead of a 720p climb | S |
| 4 | **Master-load + track-selection switch** (variant URL is prefetch/diagnostics only) | 1080→2160 becomes sub-second inside one source; no `MediaPeriod` teardown, no silent-audio trap | M |
| 5 | **Pre-mint vidfast on Detail** | removes 12–16 s from the 4K path | S |
| 6 | **Per-title rung memory** | stops one bad night capping everything | S |
| 7 | **Bitrate floor per rung** | kills "1080p" that is a 1.7 Mbps upscale | S |
| 8 | **Quality coverage metric** | `1080pPct` / `2160pPct` makes progress measurable | S |
| 9 | **Budgeted GET warm on Detail** (not HEAD) | works only where the CDN caches the extension (Cloudflare's default list has no `.m3u8`/`.ts`) | S |
| 10 | **Audio-aware selection** (debrid) | DTS-HD/TrueHD have no decoder on AFTMM | S |
| 11 | **Decoder-aware ladder** | hide rungs the box cannot hold (AV1 none, 4K AVC marginal) | S |
| 12 | **Ladder QA sweep** | re-run the 15-title sweep per tier with the fixed harness, now with a ladder column | M |
| 13 | **Cache-fill priority by row** | guarantee the *visible* catalogue first, not the whole DB | M |
| 14 | **Declared-quality provider (vidsrc.sh)** | a pre-playback `[1080p]` label + a second 1080p tier; no browser | M |
| 15 | **Warm on row focus (debounced)** | a focused card is a 400–800 ms signal; use a ~700 ms debounce, cancel the in-flight resolve on the next move, and a budgeted `GET` (not HEAD, and only for cacheable extensions) | S |

---

## 5. Phases, acceptance tests

Ordered so each phase is shippable and each test can fail.

| phase | work | acceptance (must be measured) |
|---|---|---|
| **P0** engine ladder - **DONE 2026-12-08** | migration 007 applied, ingest writes `variants`/`origins`, `/v1/play` returns per-candidate ladders + `guaranteedRung`, `/v1/coverage` returns `q1080Pct`/`q2160Pct` | **verified live**: 2 identical ingests leave 3 rows (no NULL-PK duplication); `/v1/play` 1368337 -> `guaranteedRung 2160`, `sourceKbps 330000`; 1003596 (1 692 kbps upscale + 928 kbps 720) -> `guaranteedRung 720` (floor works); `/v1/coverage` -> `ladderTitles 1`, `q2160Pct 2.6`; `tsc` clean |
| **P1** ladder probe coverage - **DONE 2026-12-08** | probe parses every resolved master, measures TTFB + sustained origin kbps, and ships `variants`/`origins` in the single ingest; `GET /v1/ladders/pending` + a probe backfill parses **cached** masters (no re-resolution) because covered titles are never resolved again; 52 tests | **CI verified (run 48207521486): `variants_accepted 18`, `ladderTitles 30/40`, `with1080Titles 19`, `with2160Titles 1`, `q1080Pct 48.7`, `q2160Pct 2.6`**; sampled series report 1080@4.7-5.7 Mbps + 720 and `guaranteedRung 1080`. First run skipped the phase at 0 s budget - fixed by reserving 120 s |
| **P2** Detail pre-resolve - **DONE 2026-12-08** | client reads `variants`, shows the contract badge, prefetches master/variant/init/seg 0 through `SwapCache`, and PLAY ranks + clamps from the stored ladder | emulator: `prefetch rung=1080 bytes=5923074 cached=6259220`, `rank via=ladder n=1`, badge `QUALITY 1080P 4692 KBPS`, first frame `rend=1920x1080` at ~2.7 s with no `renditions` fetch |
| **P3** 1080p default - **DONE 2026-12-08/09** | contract rung opens playback, prefetch of the contract rung, manual switch keeps its tier (`pinFloor`), per-title memory (4 h, involuntary-only, intersected with live variants) | cold `am force-stop`: **ttff 1.53 s @2160 / 1.63 s @1080**; manual 1080->2160 x3: selection **703/728/721 ms**, STATE_READY **1714/2239/1736 ms**, all `rend=3840x2160`, **0 vidfast re-mints**; 180 s soak: **208 samples @2160, 0 rebuffers, 0 swaps** |
| **P4** 2160p contract (2–3 d) | cinesrc-4K preferred where present; vidfast pre-mint on Detail, sequenced against the standby players | ≥1 catalog title plays 2160p without a user request when the contract says so; 2160p path: mint pre-started on Detail, `TTFF-rung ≤ 18 s`, 180 s soak 0 rebuffers; PSS stays inside the 1.75 GB envelope (no LowMemoryKiller) |
| **P5** debrid tier (3–5 d, opt-in) | engine route `GET /probe/debrid` → Torrentio → TorBox → URL; client treats it as a candidate; **BYO-key for any multi-user mode** | ≥8/10 selected titles have a cached 2160p row; URL serves `206` for `Range`; plays from TV IP; 180 s at 2160p HEVC, 0 rebuffers; **mid-file seek to t=30:00 and t=60:00** works; at least one decodable audio track (AC3/EAC3/AAC) selected; DV P7 excluded |
| **P6** metric + QA (1 d) | `1080pPct`/`2160pPct` in coverage; sweep reports the rung per title | a published table of N titles × {720,1080,2160} with the ladder column, reproducible from the harness |

**Do not claim "quality solved"** until P3 passes on the TV *and* P4 has one real 2160p title through
the contract path. Everything above is device-specific: emulator evidence is not a verdict for decode
or 4K (`qa/pc-emulator/PARITY.md`).

---

## 6. Risks and the tests that falsify the plan

| risk | why | falsify with |
|---|---|---|
| Origin cannot hold 1080p (1.2–1.6 Mbps cold) | the bytes, not the selector, decide | contract requires measured origin; play 3 cold titles, expect the amber badge and 720 |
| cinesrc 4K is rare | 1/11 sampled | extend the sample to 30 titles; if <10% have 2160, P4 leans on vidfast/debrid |
| Per-rung masters (some backends) | then "one source, one ladder" is false | inspect 3 backends' masters for per-rung paths; the switch path must handle it |
| 2160p H.264 marginal on AFTMM | 12.26 Mbps AVC vs 7% stall at 16 Mbps (vidfast) | 180 s soak at 2160p, count dropped frames; if >1%, prefer HEVC/debrid |
| Media3 `@UnstableApi` churn | `PreloadMediaSource`, parser | pin 1.5.1; re-read notes on upgrade |
| Cache keyed by minted UUID | a re-mint is a cache miss | prefetch must use the exact URL the player will use |
| Ladder staleness | URLs expire (12 h) | store `checked_at`, ladder served ≤12 h, refresh on play |
| **OOM on a 1.75 GB / 32-bit box** | two standby players + a 12–16 s WebView pre-mint + a 4K buffer is more than the envelope (§2.4) | run P4 with a 10-minute 4K soak and watch PSS + `LowMemoryKiller`; sequence the pre-mint, never concurrent with two standbys |
| **Renderer-capability rejection misread as "no rung"** | a 1080p track whose profile/level the codec rejects looks like a ladder gap (`compareQualityPreferences` prefers lower when outside capabilities) | log `decoderCaps` + the selected `Format` per attempt in P1/P3; if a 1080p rung exists but never selects, check capabilities before changing bounds |
| **Declared quality ≠ measured** | vidsrc's `[1080p]` is filename metadata, not a measured ladder; its token is IP-tagged | store `source_tier='declared'`, `variant_url NULL`; badge says DECLARED; never cache the probe-IP URL for the TV |
| **DV Profile 7 / undecodable audio (debrid)** | AFTMM DV profile support is undeclared; DTS-HD/TrueHD have no decoder | filter DV P7 → prefer HDR10/SDR; require AC3/EAC3/AAC/Opus and select it; mid-file seek test |

---

## 7. Sequencing and the debrid call

Agreed with the review's ordering, with one addition:

1. **P0 + P1 unconditionally first.** Server-only, can't break playback, and it removes the
   blind spot: today `cinesrc` 4K is `1/11` sampled and `vidsrc.sh` is `0` measured. Extend the
   cinesrc-4K sample to 30 titles, measure vidsrc's hit rate, and make **cache fill prioritise the
   visible home rows** (Lever #13) *before* reading any hit-rate metric — right now 34/45 row titles
   are uncached, which biases every number.
2. **Then P2/P3** (badge, seeded 1080 open, track-selection switching) on the emulator, then the TV.
3. **Debrid is a gate, not a P0 dependency.** Run the 1-day `/probe/debrid` spike only when the
   product boundary is chosen:
   - **Personal / household** → one TorBox key in the engine with `user_ip` is clean.
   - **Distributed to other people** → **BYO-key** (each user supplies their own debrid token,
     resolved per-user); one shared key in D1 makes you the distributor of torrent-backed streams
     across IPs, with the ban/legal exposure that implies.
   Either way the spike must prove: cached-2160p count over 10 titles, `Range` → 206, plays from the
   TV's IP, **mid-file seek** at t=30:00 and t=60:00, one decodable audio track, DV P7 excluded.

---

## 8. Review log

### Rev 2 — 2026-12-08, after the engineering pressure-test

Six traps were raised; five survived verification and changed the design, one was corrected by the
source code. Evidence for each is a live probe or the 1.5.1 tag.

| # | claim | verdict | what changed in this plan |
|---|---|---|---|
| A | `setMediaItem(variantUrl)` causes a blackout and can drop audio | **CONFIRMED (mechanism)** | §4.2: always load the master; switch rungs via `setTrackSelectionParameters`; `variant_url` is prefetch/diagnostics only |
| B | opening with `min=(0,0)` fights the segment-0 prefetch | **CONFIRMED** — `DEFAULT_INITIAL_BITRATE_ESTIMATE = 1 Mbps`, no cache awareness, open rung = estimate × 0.7 | §4.2: seed `DefaultBandwidthMeter` from Detail's measured prefetch + per-host EWMA, and/or a short initial selection override |
| C | `height >= 1080` misclassifies 2.39:1 encodes | **CONFIRMED** | contract + coverage + P3 acceptance classify by width/height (`standardRung`); `1920x800` = 1080p |
| D | AFTMM is 1.5 GB / H.264 Level 4 / no DV P7 | **PARTLY** — measured: **SDK 25, 32-bit, 1 836 856 KB total**, H.264 advertised to **4096x2304 / 157 Mbps**, DV decoders present but profiles undeclared | §2.4 added; P4 sequences the pre-mint against standby players; DV P7 becomes a filter, not a fact |
| E | engine `origin_sample` ≠ TV throughput; `HEAD` won't warm `.m3u8`/`.ts` | **CONFIRMED** — Cloudflare's default cache list has no `.m3u8`/`.ts` | origin (TTFB + sustained) vs client `sourceMbps` split; Lever #9 changed to a budgeted GET with an extension caveat |
| F | migration 007 PK collides; declared rows need `variant_url NULL` | **CONFIRMED** | PK includes `kbps`/`codecs`; `source_tier='declared'`, no measured-MBPS badge |
| — | "`setMinVideoSize` fallback picks the *lowest* track" (from the research report) | **WRONG** — at 1.5.1 `compareQualityPreferences` prefers **higher** quality within `max`/outside `min`; lowest only when outside both or capabilities fail | §3.2 corrected; the 480p symptom now points at renderer capabilities first |

Also measured this session, for the record: `adb` on the TV — `ro.product.model=AFTMM`,
`ro.build.version.sdk=25`, `ro.build.version.release=7.1.2`, `ro.product.cpu.abi=armeabi-v7a`,
`dumpsys meminfo` Total RAM `1 836 856K`; decoder XML `OMX.MTK.VIDEO.DECODER.AVC` max
`4096x2304`, bitrate `1-157286400`, `concurrent-instances max=5`; HEVC max `4096x2176`. Our docs
said the TV was Fire OS 7 / API 28 — corrected in the repo contract and PARITY.


### Rev 3 — 2026-12-08, four implementation traps (verified, fixed, and P0/P1 built)

| # | claim | verdict | change |
|---|---|---|---|
| 1 | §4.1 still described the old PK, and a nullable PK component duplicates rows | **CONFIRMED** | §4.1 rewritten to the schema as built: PK `(…, backend, variant_key)`, every PK column NOT NULL, `standard_rung` width-aware, `source_tier measured\|declared`. Proof: two identical ingests leave **3** rows, not 6 |
| 2 | Detail prefetch misses `#EXT-X-MAP` + the master, and blows its budget on 4K | **CONFIRMED** | §4.2 prefetch is now ordered: master through `CacheDataSource`, then rung = media playlist + init + seg 0, then next rung = playlist only (a single cinesrc 4K segment is 6.34 MB) |
| 3 | `setInitialBitrateEstimate` is ignored on title #2 if the meter is reused | **CONFIRMED** | seeding only holds until 2 s / 512 KB, and a shared singleton keeps the old `SlidingPercentile`; §4.2 now says fresh meter per playback (or the deterministic ~3 s override), and records the real US-WiFi default (**3.2 Mbps**, not 1) |
| 4 | lever #15 still said HEAD; §3.2 still said 2 GB; WebView lifecycle | **CONFIRMED** | lever #15 is a debounced budgeted GET; §3.2 says 1.75 GB; §2.4 requires `destroy()` on token capture |

**Built in the same pass (P0 + P1, server-only):** `schema.sql` + `migrations/007-quality-ladder.sql`
applied to D1 (9 tables, idempotent second run); worker ingest accepts `variants`/`origins`;
`/v1/play` attaches a ladder + `guaranteedRung`/`declaredRung`/`sourceKbps` per candidate;
`/v1/coverage` reports `ladderTitles`/`with1080Titles`/`with2160Titles`/`q1080Pct`/`q2160Pct`;
the probe parses each master and measures TTFB + sustained kbps before the single ingest.
Deployed worker versions `1062ed3d` then `7ee510fe` (the second with the adjusted rung floors).
Verification: `workspace/research/p0_verify.py`, `p0_contract.py`, `p1_enrich_check.py`; 50 probe
tests pass; `tsc --noEmit` clean.

### Rev 4 - 2026-12-08, after the CI fill

The fill exposed two scheduling facts worth keeping: a phase placed last in a fixed probe
budget is skipped on real data (first run: `ladders: SKIPPED (0s of the 420s budget left)`),
and **an already-covered title is never re-resolved**, so its ladder can only come from the
cached URL. Hence `GET /v1/ladders/pending` + a backfill that parses cached masters at ~1 s
each. The backfill is now the primary fill path; stream-enrichment covers new resolutions.

### Rev 5 - 2026-12-08, the 4 s blip explained and removed

The `state=2 buf=0` blip at the old 4 s contract release was a **track-selection change**, not
a CDN problem: `HlsSampleStreamWrapper.selectTracks()` compares the primary selection and sets
`primarySampleQueueDirty -> forceReset = true` (1.5.1 lines 431-457), which clears
`mediaChunks` and re-seeks at the current position. Fixes: the pin is no longer released on a
timer - it is dropped reactively only after ~1.5 s of buffering **after playback has started**;
and P3's climb is a ceiling (`max = climbRung`) rather than a mid-play repin. Also found and
fixed: `LaunchedEffect(request.tmdbId) { SwapCache.clear() }` ran on player entry and wiped
the prefetch Detail had just written - it now clears only when there is no prefetched ladder
for this episode. Measured after the fix: `prefetch` count 1, `masterCachedBytes=200`,
`playlists=1` with the key equal to the player's URL, and **0 rebuffers after first frame**.

### Rev 6 - 2026-12-08, cold-open floor for 4K and the first-frame prefetch

`pinFloor(2160)` is now **(1440, 720)**, not `(0,0)`: `(0,0)` left 720 selectable, and with the
default WiFi estimate (3.2 Mbps x 0.7 = 2.24) a 2.628 Mbps 720 rung wins the cold open. The
1080-class floor keeps 2160 and 1080 selectable and excludes 720; the old 3840-wide floor was
the mistake it was protecting against, not 1440. Measured on the emulator with `setQuality 2160`
on The Odyssey: `bw=2400k` opened at **rend=1920x1080** (not 720), and at `bw=14563k` it stayed
1080 - 14.5x0.7 = 10.2 < 12.256, so the 4K climb needs ~17.5 Mbps, exactly as predicted.

Detail now prefetches the **first-frame rung** (`min(contract, 1080)`) rather than the contract
rung: a 6.34 MB 4K segment 0 would be spent on a rung the player is not showing yet, while 1080
seg 0 (~4 MB) is what the cold open lands on. The 2160 playlist is a few KB and the player
fetches it when the climb happens.

The per-second player diagnostic now carries `bw=<estimate>k`, so a TV run answers "did it stay
at 1080 because of the link (<17.5 Mbps) or the decoder" without guessing.

### Rev 7 - 2026-12-09, P3 close-out numbers

Cold start (force-stop, AFTMM): **1.53 s** at 2160 and **1.63 s** at 1080 after Detail
prefetches the CONTRACT rung and dead subtitles are probed out. Manual 1080->2160 switch x3:
selection at 703/728/721 ms, STATE_READY at 1714/2239/1736 ms, all at 3840x2160, no vidfast
re-mint. That falsifies the plan's speculative <=400 ms repin bar: a real rung change pays
~0.7 s selector/codec + ~1.0-1.5 s re-download. **Revised bar: <=2.5 s, no source swap** (clears
at 1.71-2.24 s). A 4K standby player is not worth it on a 1.75 GB/32-bit stick; if sub-second
is ever wanted, prefetch the target rung's current segment on rail focus.
180 s soak on the same build: 208 samples at 3840x2160, 0 rebuffers, 0 watchdog triggers,
0 swaps, buffer 55 s at pos=186 s.
Per-title memory ships with the guardrail: only involuntary ABR drops are recorded, 4 h TTL,
intersected with the live D1 variants, and a manual rail pick clears it (4 unit tests).

### Rev 8 - 2026-12-10, P0-P4 verified on hardware; P5 parked; P6 sweep running

Verified on AFTMM through the real app flow (Search -> Detail -> PLAY -> rail -> 300 s soak),
each with a verifier-clean run directory (`qa/verify_run.py` exits 0):

- **P0/P1**: engine ladder + coverage; `stream_variants` keyed `variant_key` (NOT NULL).
- **P2**: contract rung opens playback; Detail prefetches the opening rung's segments and the
  fallback tiers' media playlists only (three-tier segments cost ~32 MB/visit).
- **P3**: TTFF 1.53 s @2160 / 1.63 s @1080 cold; manual switch 2160->1080 **306 ms**, 1080->2160
  **424 ms**, indicator logged both ways; 180 s and 300 s soaks clean.
- **P4**: native cinesrc 4K (`acc-od5`: 300 s at 3840x2160, 0 incidents) and vidfast 4K
  (`acc-vf-4k`: 300 s at 3840x2160, 0 incidents). vidfast 4K is the explicit rail opt-in; the
  default is the measured contract because ~97% of cinesrc titles cap at 1080p.

Defects found and fixed while verifying, all with measured evidence: warmer death spiral
(287 restarts/2 min froze the app twice), 84 ms READY/FAILED race (verify-before-commit),
fail-open verification when `videoFormat` was null (now `onVideoSizeChanged` + 2 s grace),
720p persisting after a step-down (pin restore, now bandwidth-gated and capped), and stale
ladder clamping an adopted 4K source.

**P5 (debrid) parked**: only needed if guaranteed 4K HEVC is required where neither cinesrc
nor vidfast serves 4K; it also crosses the personal-vs-BYO-key product boundary.

**P6**: `qa/sweep.py` runs the multi-title table (video/1080p tiers) with the same verifier;
the optional `vidsrc.sh` 20-title hit-rate check is deferred - cinesrc already supplies the
1080p tier with portable URLs, and the check measures a backend we no longer route to.
