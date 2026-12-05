# Playback quality: why it stalled, and what fixed it

Status: fixes shipped in the 0.2.x builds. Written after a real user report — "it pauses half the
time, presumably buffering" — on a Fire TV Stick 4K Max.

## 1. What was measured (not assumed)

| measurement | result | method |
|---|---|---|
| playback advance ratio, before | **0.31×** (20 s of video per 65 s wall clock) | OSD clock sampled over 60 s |
| same, after fixes | **1.00×** over 3 min, 0 rebuffers, 0 audio underruns | same + `IvriirDiag` |
| WiFi link | RSSI **−53 dBm**, 5 GHz, 866 Mbps link | `dumpsys wifi` |
| CDN throughput from a PC | **36–43 Mbps** | `curl` per segment |
| CDN throughput **on the TV** | **100–200 Mbps per burst** | new `IvriirDiag` telemetry |
| ABR behaviour | 1080p ↔ 720p flipping every ~15 s (8 flips / 60 s) | `Resolution change from …` in logcat |
| app memory | ~130 MB total | `dumpsys meminfo` |

So neither the WiFi nor the CDN was slow. The stalls were **self-inflicted by the player's
adaptive bitrate loop and buffer configuration**.

## 2. Root cause

1. **A bitrate cap does not work on these CDNs.** `setMaxVideoBitrate` compares the master
   playlist's *declared* `BANDWIDTH`, and these backends under-declare it. A 4.5 Mbps cap
   therefore still admitted a rendition that really delivers ~5.7 Mbps. The selector flipped to
   it, ran out of headroom, fell back, and repeated — the measured 15 s ping-pong. **Pinning the
   size (`setMaxVideoSize(1280, 720)`) is the only reliable brake.**
2. **Resume-after-rebuffer was too eager** (5 s), producing a stall → resume → stall loop instead
   of waiting for the pipe to recover.
3. **The buffer ceiling was too high for the box.** 60/180 s at 4+ Mbps is ~100–130 MB of
   ExoPlayer heap on a 2 GB device, and it kept the loader saturated for minutes; the eventual
   dip then arrived with no memory headroom.
4. **`setWakeMode` was missing.** Fire TV powers the WiFi radio down aggressively; a power-save
   window looks exactly like a CDN stall.
5. **Load errors tore the player down.** The default policy allows 3 retries and a 30 s read
   timeout parked the player on a dead socket while the user watched a frozen frame.

## 3. What is shipped

- **Auto = 720p pin** (`setMaxVideoSize(1280, 720)`), which is the highest rendition that holds
  on this class of device/link. The quality menu still offers 2160/1440/1080/720/480, and an
  explicit choice now **pins both bounds** (`setMinVideoSize` too) so it cannot oscillate; the
  menu says "1080p/4K can re-buffer on WiFi".
- **Buffer 45 s / 90 s**, `setTargetBufferBytes(64 MiB)`, start at 3 s, resume after rebuffer at
  8 s.
- **ABR hysteresis**: `AdaptiveTrackSelection.Factory(20 s, 40 s, 40 s, 0.6f)` — upshift needs
  20 s of sustained headroom, and the selector requires 60% spare bandwidth.
- **HTTP**: connect 10 s / read 15 s (fail fast, then retry), cross-protocol redirects allowed,
  `DefaultLoadErrorHandlingPolicy(5)`.
- **`setWakeMode(C.WAKE_MODE_NETWORK)`** + `WAKE_LOCK` permission.
- **Diagnostics** (`IvriirDiag` logcat tag, release-build friendly): per-load bytes/ms/Mbps,
  buffer level, rebuffer start/end with duration, HTTP host (so the responsible backend is
  identifiable), and a stall ratio at end of playback.

## 4. Options considered but not shipped yet

Ranked by expected leverage; all are now measurable thanks to `IvriirDiag`.

1. **Backend scoring from real device throughput.** Report per-host Mbps and stall counts to the
   engine, then rank cached candidates by measured speed per device instead of by recency. This
   is the natural next step: the engine already knows several sources per title.
2. **Cronet (HTTP/2 + QUIC)** via `media3-datasource-cronet` with Cronet Embedded (~8 MB APK).
   Plausible gain on CDN handshakes; not needed while 720p holds.
3. **Playlist preload** for the next episode (`ExoPlayer.setPreloadConfiguration`, added in
   Media3 1.5.0) to cut the ~10 s cold start between episodes.
4. **Multi-source segment racing / mid-playback switching.** Powerful but hard: segment
   timelines (`tfdt`) and codecs must match across backends; only worth it if device metrics
   show one source consistently slower.
5. **Disk cache (`SimpleCache`)**. Only if startup/seek is the problem — it duplicates the
   in-memory buffer and adds eMMC writes.

## 5. Acceptance tests for playability work

Any future change to the player must be checked with these, on the TV, with the release build:

1. **Advance ratio ≥ 0.98** over a 3-minute soak (`IvriirDiag` + OSD clock).
2. **0 rebufferStart events** in that window, **0 `AudioFlinger: BUFFER TIMEOUT`**.
3. **≤ 2 resolution switches** in that window.
4. Reported quality matches the menu label.
5. Repeat for a series episode *and* a movie, and after a cold app start with a deep seek.

## 6. Sources

- Media3 `DefaultLoadControl` / `AdaptiveTrackSelection` / `DefaultLoadErrorHandlingPolicy`
  source, release 1.5.1.
- [Media3 network stacks](https://developer.android.com/media/media3/exoplayer/network-stacks),
  [preloading](https://developer.android.com/media/media3/exoplayer/preloading-media/preloadmanager).
- Netflix buffer-based ABR (SIGCOMM'14), BOLA (dash.js), hls.js/Shaka EWMA parameters — the
  industry practice behind the buffer and hysteresis choices.

## 10. 1080p is origin-bound on cinesrc (transport proof, 2026-12-03)

Transport was previously opaque: segment fetches ran on `DefaultHttpDataSource`
(HttpURLConnection), which exposes no pool control and no per-call timing. Now on
`OkHttpDataSource` with connect 3 s, `ConnectionPool(5, 20 s)`, `pingInterval(15 s)`,
retry-on-failure, and an `EventListener` logging `dnsMs/connectMs/reused/ttfbMs/addr` plus
`cf-cache-status/age/server/cf-ray` for any call over 1.5 s.

What it showed (release build, 1080p):

| call | ttfb | total | bytes | cf-cache | ray |
|---|---|---|---|---|---|
| 1 | 7.8 s | 19.9 s | 2.91 MB | **MISS** | `-ATL` |
| 2 | 7.9 s | 18.5 s | 2.59 MB | **MISS** | `-ATL` |
| 3 | 9.4 s | 15.0 s | 3.09 MB | **MISS** | `-ATL` |
| 4 | 11.1 s | 17.0 s | 3.53 MB | **MISS** | `-ATL` |

All `reused=true`, `connectMs=-1`, `server=cloudflare` → not stale sockets, not IPv6/connect
hangs. It is a **Cloudflare origin pull at ~1.2–1.6 Mbps effective** while the 1080p rendition
needs 5.7 Mbps. 720p segments are edge **HIT** at 100–200 Mbps.

Two consequences:

1. **Prefetch cannot fix it.** A persistent deficit (2 Mbps in, 5.7 Mbps out) is not a transient,
   so a parallel prefetch just delays the stall.
2. **Runner pre-warming would help only from the same PoP.** The TV and a local PC both hit
   `-ATL`, and a segment the PC had already fetched was `HIT` for the PC while the TV saw `MISS`
   for another - so warming from GitHub Actions (IAD/ORD) would warm a different colo.

Also measured: aborting a cold pull to "fail fast and retry" is **counter-productive** - a partial
origin pull does not populate the edge, so the retry MISSes again (6 s read timeout gave 3
rebuffers and 3 aborted pulls). Read timeout is 25 s, buffer 60/90 s with an 80 MiB ceiling.

Net: `720p` is the correct default for cinesrc; `1080p` plays and then auto-drops on a real
stall. Getting true 1080p needs a source whose 1080p is edge-warm or light enough to fit the
origin pull rate.

## 11. Deliverable: warm the edge, then promote (2026-12-03)

Replaying an already-watched episode at 1080p measured **32 loads, 0 slow calls, 0 rebuffers**, which
proved the stall is only about COLD objects (Cloudflare caches per object, not per playlist). The app now:

- plays the reliable rendition (720p) first,
- runs `SegmentWarmer.warmLoop()` - sequential, follows the playhead, keeps ~45 segments ahead,
  re-anchors after a seek, backs off after 5 consecutive failures, and warms the `#EXT-X-MAP` init
  segment first,
- promotes only when there are **12 segments of real warm lead**; promoting right after the first batch
  measured **11 rebuffers**, gating measured **1**, then **0 across 5 minutes** at 1998x1080.

Four bugs that only a classic-film, real-UI test exposed:

1. A stale cached stream fell through to the **WebView** player; the player now mints a device vixsrc
   stream as a last native resort.
2. `setForceLowestBitrate(true)` started playback at **480p**; now starts at the ceiling.
3. The quality clamp was **persisted**, turning one 1080p preference into a permanent 480p cap; now per-playback.
4. Candidates were ordered by **recency**; `rankCandidates()` orders by highest rendition then leanest bitrate.

Threading rule: ExoPlayer is main-thread only, so the background warmer reads `AtomicLong`/`AtomicBoolean`
snapshots (first version crashed with "Player is accessed on the wrong thread").

Open issue (closed 2026-12-05 - see §12): at 4.69 Mbps playback against a ~1.9 Mbps cold origin the
warmer cannot stay ahead on a fully cold title (OSD shows `warm -3/12`); the 60/90 s buffer absorbs it
(0 rebuffers observed), but a cold 1080p start can still cost one stall. Mitigations listed in the handoff.

## 12. Cold-start deficit did NOT reproduce; scoring work closed (2026-12-05)

The `warm -3/12` deficit was on the open list as the trigger for throughput scoring. It was
re-measured on the release build before writing any scoring code, and **it does not reproduce**:

| gate | Breaking Bad S1E1 (series) | The Matrix (movie) |
|---|---|---|
| advance ratio (steady state) | 1.000 | **1.000** (40.4s -> 241.4s in 201s) |
| `rebufferStart` | **0** | **0** |
| `AudioFlinger: BUFFER TIMEOUT` | **0** | **0** |
| distinct resolutions | 1 (1080p throughout) | 1 (1080p throughout) |
| dropped frames (max) | 0 | 0 |
| media throughput | 104.1 Mbps avg / 26 min | 110.3 Mbps avg / 45.4 min |

**The gauge never went negative.** Sampled `5/12`, `5/12`, `3/12` (series) and `4/12` (movie) -
always ahead of the playhead, just under the 12 needed to promote. That is the designed steady
state, not a deficit.

**Why it cannot reproduce right now:** `warm -3/12` was recorded when these 1080p objects were cold
origin pulls at ~1.2-1.9 Mbps. Every segment in both soaks came off the edge at **26-110 Mbps**
against a ~4.69 Mbps rendition. With no bandwidth shortfall there is nothing for the warmer to fall
behind, and "prefer the faster host" would be choosing between hosts that are all already fast.

**Decision: no throughput scoring.** Adding a scoring pass would put risk on the playback path to
fix a problem that is not present. Closed as not-reproducible rather than fixed.

**Caveat, deliberately on the record:** the edge could not be purged, so this proves the deficit is
absent *today* on these two hosts - not that it can never return if a segment host goes cold or a
less-warm origin is selected. Re-run this baseline before implementing scoring if `warm -n/12`
shows up negative again.

**Measurement notes (so the next person does not repeat these):**
- Compute advance ratio from **steady state** (`pos > 8 s`), not from process start: including
  startup produced a false 0.962 against a real 1.000.
- Verify `posMs` is *advancing* before trusting a soak. The first movie run was silently paused at
  0:02 and measured nothing usable.

## 13. Why the 4K soak stalled 7% (noted, not chased)

Replaying an already-watched episode at 1080p measured **32 loads, 0 slow calls, 0 rebuffers**, which
proved the stall is only about COLD objects (Cloudflare caches per object, not per playlist). The app now:

- plays the reliable rendition (720p) first,
- runs `SegmentWarmer.warmLoop()` - sequential, follows the playhead, keeps ~45 segments ahead,
  re-anchors after a seek, backs off after 5 consecutive failures, and warms the `#EXT-X-MAP` init
  segment first,
- promotes only when there are **12 segments of real warm lead**; promoting right after the first batch
  measured **11 rebuffers**, gating measured **1**, then **0 across 5 minutes** at 1998x1080.

Four bugs that only a classic-film, real-UI test exposed:

1. A stale cached stream fell through to the **WebView** player; the player now mints a device vixsrc
   stream as a last native resort.
2. `setForceLowestBitrate(true)` started playback at **480p**; now starts at the ceiling.
3. The quality clamp was **persisted**, turning one 1080p preference into a permanent 480p cap; now per-playback.
4. Candidates were ordered by **recency**; `rankCandidates()` orders by highest rendition then leanest bitrate.

Threading rule: ExoPlayer is main-thread only, so the background warmer reads `AtomicLong`/`AtomicBoolean`
snapshots (first version crashed with "Player is accessed on the wrong thread").

Open issue: at 4.69 Mbps playback against a ~1.9 Mbps cold origin the warmer cannot stay ahead on a
fully cold title (OSD shows `warm -3/12`); the 60/90 s buffer absorbs it (0 rebuffers observed), but a
cold 1080p start can still cost one stall. Mitigations listed in the handoff.
