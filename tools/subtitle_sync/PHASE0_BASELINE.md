# Phase 0 subtitle-sync baseline - initial run (2026-12-15)

Tool: `tools/subtitle_sync/baseline.py` (fixes/deps in `README.md`, unit tests 9 passed; offline `--vtt`/`--audio` + labelled calibration `--label-offset-ms` added after the initial slice).
Command: `python tools/subtitle_sync/baseline.py --out qa/runs/subtitle-sync-phase0 --max-seconds 300 --only 603,27205,155,1399 --window-seconds 60`.

- Scope of this initial slice: 4 of 25 canary titles, 300 s audio clips from the first cached
  portable candidate (vidlink for 603, cinesrc for the other three), side-loaded vidrift EN VTT.
- Measured pairs: 3/4 (`The Dark Knight` returned insufficient evidence: only 8% of cues matched
  speech after alignment, so the estimate correctly failed closed instead of publishing an offset).
- Gate estimates (self-consistency, not ground truth): 1 pass (`603`, offset +1394 ms, residual
  p95 66 ms), 1 fail (`27205`, slope -258 ms/min, residual p95 365 ms, piecewise suspected),
  1 insufficient (`1399`, 35% matched cues, piecewise suspected).
- Interpretation guard: a low self-consistency residual only proves the subtitle's cue timeline
  agrees with itself against the VAD model; it is NOT proof of true onset accuracy or a correct
  edition. Labels (`ground_truth_offset_ms` / `ground_truth_slope_ms_per_min`) are not populated
  yet; full-runtime (`--max-seconds 0`) and embedded vixsrc tracks (device-minted tokens) remain
  Phase 0 work. The Matrix's consistent ~+1.39 s offset and Inception's drift are candidate
  findings to verify with labelled/visual checks, not final verdicts.
- Track VTT copies and per-title audio are local-only under `qa/runs/subtitle-sync-phase0/`
  (gitignored); no signed stream URLs or subtitle bytes are committed.

---

# Subtitle-sync Phase 0 baseline

- Generated (UTC): 2026-12-15T23:39:50Z
- Engine: `https://ivriir-engine.oboseuwadiale.workers.dev`
- Canary titles: 4, measured audio+subtitle pairs: 3
- Clip limit per title: 300.0 s; search window: 15000 ms; VAD request: auto
- Gate estimate counts: pass=1, fail=1, insufficient=1; estimated fail rate = 33.3%

> Offset sign: value to ADD to cue times (ms) to align to speech onset; negative = cues late.
> This is a self-consistency estimate over local window lags, not human-labelled ground truth.

| Title | Backend | Analyzed s | Cues | Speech % | Offset ms | Slope ms/min | Local res p95 ms | Max ms | Matched cues | Piecewise | Gate est | Status/Notes |
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|---|
| The Matrix (movie 603) | vidlink | 300.0 | 36 | 64.4 | 1394.4 | 2.41 | 66.3 | 68.9 | 0.81 | no | pass | webrtc |
| Inception (movie 27205) | cinesrc | 300.0 | 35 | 71.6 | 177.0 | -258.13 | 364.9 | 366.1 | 0.60 | yes | fail | webrtc |
| The Dark Knight (movie 155) | - | - | 2010 | - | - | - | - | - | - | - | - | insufficient_evidence  |
| Game of Thrones (tv 1399) | cinesrc | 300.0 | 34 | 80.6 | -8061.4 | 156.57 | 1041.5 | 1068.4 | 0.35 | yes | insufficient | webrtc |

## Notes

- Embedded vixsrc tracks are not fetched automatically yet (device-minted, IP-bound token); use `--vtt`/offline files or a device-side mint hook in Phase 0/1.
- `no_audio_candidate` means the live engine cache has no portable candidate for that title right now; `no_audio` means ffmpeg could not extract the candidate (dead origin / 5xx).
- Gate estimate requires >=60% matched cue onsets and checks window residual p95 <=150 ms, max <=300 ms, and no piecewise jump; insufficient evidence fails closed.


## Embedded vixsrc proxy slice (2026-12-15/16 UTC)

Captured with `tools/subtitle_sync/fetch_embedded.py` (host-side vixsrc mint via
`tools/probe/backends.py`; tracks/audio stay under gitignored `qa/runs/subtitle-sync-embedded/`)
and analyzed offline on Only Murders S3E1, 120 s English audio clip:

| Track | Cues in clip | Offset (add to cues) | Slope ms/min | Local residual p95 | Matched cues | Gate estimate |
|---|---:|---:|---:|---:|---:|---|
| Embedded English (dialogue) | 41 | +112.4 ms | -19.05 | 16.1 ms | 0.976 | pass |
| Embedded English [CC] | 51 | +106.6 ms | -9.27 | 16.7 ms | 0.961 | pass |
| Side-loaded vidrift EN | 48 | +143.4 ms | -81.21 | 9.0 ms | 0.979 | pass |

Self-consistency proxy slice only (not labels; 120 s clip; last window low cue count); exact
~+110 ms offset may include VAD onset convention bias. Full-episode labelled run remains open.


## Offline rewrite loop (2026-12-15/16, Phase 1 groundwork)

`baseline.py --rewrite-out` + `vtt_transform.py` (canonical WebVTT emit + affine offset/slope
rewrite) run against the embedded Only Murders S3E1 120 s proxy slice: pass 1 offset +112.4 ms,
slope -19.05 ms/min, p95 16.1 ms -> corrected VTT (759/759 cues) -> pass 2 offset +33.1 ms, slope
+32.51 ms/min, p95 10.5 ms, matched .976, gate pass. Residual improved; the 120 s slope estimate is
noisy and this remains a self-consistency proxy, not labels. Offline only; no serving/re-hosting.


## Independent ASR cross-check (faster-whisper tiny.en, 2026-12-15/16)

`asr_crosscheck.py` (optional, `requirements-asr.txt`) transcribes the same 120 s Only Murders
S3E1 audio with Whisper word timestamps and matches cue text tokens to spoken words:
embedded English matched 39/41 (.951), median cue-word delta -153.0 ms, implied correction
+153.0 ms vs VAD +112.4 ms (diff +40.6 ms); embedded English [CC] matched 37/51 (.725),
-145.0 ms -> +145.0 ms vs VAD +106.6 ms (diff +38.4 ms); side-loaded vidrift EN matched 35/48
(.729), -153.0 ms -> +153.0 ms vs VAD +143.4 ms (diff +9.6 ms); embedded English rewritten
matched 38/41 (.927), -57.0 ms -> +57.0 ms vs VAD pass2 +33.1 ms (diff +23.9 ms). Median
agreement ~10-41 ms corroborates the VAD offset and the direction/magnitude of the rewrite;
tiny.en slope/residual p95 is noisy and this is a proxy cross-check, not human ground truth.


## 300 s embedded slice + movie slices + ASR rewrite check (2026-12-16)

Only Murders S3E1 300 s embedded vixsrc proxy (English-only fetch default; 2 renditions):
- Embedded English: 95 cues, offset +86.0 ms, slope -6.75 ms/min, residual p95 107.7 ms, matched
  1.000, gate pass. ASR tiny.en: 91/95 matched (.958), median delta -102.0 ms -> implied +102.0 ms
  vs VAD +86.0 ms (diff +16.0 ms); implied slope -5.36 vs -6.75 ms/min (diff +1.39).
- Embedded English [CC]: 113 cues, offset +81.6 ms, slope -5.73 ms/min, residual p95 94.4 ms,
  matched .973, gate pass. ASR: 90/113 (.796), -99.0 ms -> +99.0 ms vs VAD +81.6 ms (diff
  +17.4 ms); slope -13.25 vs -5.73 (diff -7.52).
- Rewrite loop English: pass1 +86.0 ms/-6.75/p95 107.7 -> corrected VTT 759/759 cues -> pass2
  +18.0 ms/-2.39/p95 99.5, matched 1.000, pass. ASR rewritten: 86/95 (.905), median delta
  -16.5 ms -> implied +16.5 ms vs VAD +18.0 ms (diff -1.5 ms).

Movies 120 s embedded vixsrc English [CC] (only English rendition on both; Interstellar master
exposed 30 total tracks, Matrix 3):
- Interstellar 157336: 14 cues, +38.2 ms, slope -153.37 ms/min (3 windows, noisy), p95 28.9 ms,
  matched .929, gate pass; ASR sparse/weak (8/14 .571, implied +112.5 ms, diff +74.3 ms; 71 ASR
  words in 120 s).
- The Matrix 603: 22 cues, +358.7 ms, slope -918.16 ms/min, p95 584.0 ms, matched 1.000, gate
  FAIL; ASR 14/22 .636, implied +459.5 ms (diff +100.8 ms) -> embedded renditions are candidates,
  not automatically trusted; gating still required.


## Offline artifact gate checks (2026-12-16)

`tools/subtitle_sync/artifact.py` (local-only fail-closed measure -> gate -> rewrite -> verify ->
manifest; clip-scoped when audio is shorter than the VTT; rejects when verification gate fails or
`|verification offset| > |analysis offset| + 25 ms`; deletes candidate on rejection):
- Only Murders S3E1 300 s embedded English -> pass `gate_pass_verified` scope clip; analysis +86.0
  ms / -6.75 ms/min / p95 107.7 -> 95/95 clip cues -> corrected.vtt 6,103 B -> verification +18.0
  ms / -2.39 ms/min / p95 99.5, gate pass.
- The Matrix 603 120 s embedded [CC] -> rejected `gate_fail` (+358.7 ms / p95 584.0 ms); no
  candidate/artifact left.
- Interstellar 157336 120 s embedded [CC] -> analysis gate pass (+38.2 ms / -153.37 ms/min / p95
  28.9) but verification offset +225.0 ms > |38.2|+25 -> rejected `verification_offset_worse`;
  no candidate/artifact. Noisy short-clip slope caught by post-rewrite verification; full-track
  audio needed for a real artifact.
