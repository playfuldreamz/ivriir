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
