# Subtitle-sync Phase 0 baseline harness

Offline-only implementation of Phase 0 from `plans/10-subtitle-sync.md` (no app/engine
change, no user-visible effect). It answers "how far are today's served subtitles from the
playing audio?" with measurements before any correction pipeline exists.

## What it does

For each canary title in `canary.json`:

1. Queries the live engine `/v1/play` for the title (subtitle + cached candidate streams).
2. Downloads the side-loaded English VTT (vidrift) and saves it under `<out>/tracks/`.
3. Extracts a 16 kHz mono audio clip from the first playable candidate with ffmpeg
   (`vidlink`/`cinesrc`; `--max-seconds` limits the clip, default 120 s).
4. Runs WebRTC VAD (energy VAD fallback when requested/needed) on 30 ms frames and merges
   speech intervals.
5. Parses WebVTT cues, cross-correlates cue onsets against speech onsets (FFT) for a global
   offset, estimates local lags in sliding windows, fits an affine slope, and reports
   residual p95/max and a piecewise-jump suspicion.
6. Writes `<out>/baseline.json` and `<out>/baseline.md`:
   - offset sign: **value to add to cue times (ms)** to meet speech onsets; negative = cues late.
   - `gate_estimate`: requires >=60% matched cue onsets and window residual p95 <= 150 ms,
     max <= 300 ms, no piecewise jump; insufficient evidence fails closed.
   - This is a **self-consistency** estimate (local lags vs global model), not human-labelled
     ground-truth onset error. Optional `ground_truth_offset_ms` / `ground_truth_slope_ms_per_min`
     fields in a canary entry produce estimator error fields for false-pass/reject calibration.

Signed stream/subtitle URLs are never written to the report (host + short sha256 only).

## Setup

```powershell
$py = "C:\Users\obose\ivriir-build\venv\Scripts\python.exe"
& $py -m pip install -r tools/subtitle_sync/requirements.txt
```

## Run

```powershell
$py = "C:\Users\obose\ivriir-build\venv\Scripts\python.exe"
& $py tools/subtitle_sync/baseline.py --out qa/runs/subtitle-sync-phase0 --max-seconds 120
& $py -m pytest tools/subtitle_sync/test_baseline.py -q
```

Use `--only 603,27205` for a subset, `--max-seconds 0` for full streams, `--vad energy|webrtc|auto`.
`cinesrc` HLS uses non-media segment extensions (`.jpg/.png/.jpeg`) and needs both `Referer` and
`Origin` headers; `extract_audio` adds them automatically. Some cached cinesrc URLs are stale
(HTTP 5xx) — the harness tries the next candidate and records `no_audio`.

## Offline / embedded tracks + labelled calibration

```powershell
# prepare your own 16 kHz mono WAV from any captured audio (e.g. a device-minted vixsrc rendition)
& $ffmpeg -i input.mkv -vn -ac 1 -ar 16000 -c:a pcm_s16le audio.wav
& $py tools/subtitle_sync/baseline.py --out qa/runs/subtitle-sync-offline --vtt track.vtt --audio audio.wav --offline-title "title ? embedded track" --label-offset-ms -350
```

This analyzes a local VTT/WAV pair (e.g. vixsrc embedded dialogue-only / CC captured from a device
mint) with the same estimator. `--label-offset-ms` adds simple labelled calibration fields
(`offset_error_ms`, `false_pass` / `false_reject` vs the gate) and summary counts; canary entries
may carry `ground_truth_offset_ms` / `ground_truth_slope_ms_per_min` for a labelled sweep.

## Embedded vixsrc capture (host-side proxy slice)

```powershell
& $py tools/subtitle_sync/fetch_embedded.py --tmdb 107113 --type tv --season 3 --episode 1 `
    --title "Only Murders in the Building" --out qa/runs/subtitle-sync-embedded/s3e1 `
    --audio-seconds 120 --window-seconds 60
```

`fetch_embedded.py` reuses the host-side HTTP mint in `tools/probe/backends.py` (same curl_cffi
flow as `VixsrcDirect.kt`, from the current machine's IP) to fetch the vixsrc master, all embedded
subtitle VTTs and the English audio rendition (via ffmpeg), then runs the offline estimator on
each English rendition (`--no-analyze` to capture only). Output stays under the gitignored
`qa/runs/` path; signed URLs are never printed or saved in reports.

### Initial embedded proxy slice (Only Murders S3E1, 120 s clip, 2026-12-15/16 UTC)

Same vixsrc English audio, three subtitle tracks, self-consistency estimator (not labels):

| Track | Cues in clip | Offset (add to cues) | Slope ms/min | Local residual p95 | Matched cues | Gate estimate |
|---|---:|---:|---:|---:|---:|---|
| Embedded English (dialogue) | 41 | +112.4 ms | -19.05 | 16.1 ms | 0.976 | pass |
| Embedded English [CC] | 51 | +106.6 ms | -9.27 | 16.7 ms | 0.961 | pass |
| Side-loaded vidrift EN | 48 | +143.4 ms | -81.21 | 9.0 ms | 0.979 | pass |

Caveats: 120 s only; last window has low cue count/sparse score; positive offset reflects VAD
segment-onset vs cue-start convention and may include a constant ~100 ms detector bias; this is
a proxy reference slice, not human-labelled ground truth. Full-episode/labels remain open.

### Embedded proxy slice, 300 s (Only Murders S3E1, 2026-12-15/16 UTC)

| Track | Cues in clip | Offset (add to cues) | Slope ms/min | Local residual p95 | Matched cues | Gate estimate |
|---|---:|---:|---:|---:|---:|---|
| Embedded English (dialogue) | 95 | +86.0 ms | -6.75 | 107.7 ms | 1.000 | pass |
| Embedded English [CC] | 113 | +81.6 ms | -5.73 | 94.4 ms | 0.973 | pass |

Longer slice stabilizes the offset (~+82-86 ms) and slope (~-6 ms/min) vs the 120 s numbers;
rewrite loop on English: pass1 +86.0 ms / -6.75 ms/min / p95 107.7 -> corrected 759/759 cues ->
pass2 +18.0 ms / -2.39 ms/min / p95 99.5, matched 1.000, pass.

`fetch_embedded.py` now downloads English renditions by default (pass `--all-langs` to fetch other
languages; Interstellar 157336 exposed 30 subtitle tracks, Matrix 603 exposed 3, of which English
[CC] was the only English rendition on both). Movie 120 s embedded English [CC] slices:
Interstellar 14 cues, offset +38.2 ms, slope -153.37 ms/min (3 windows, noisy), residual p95
28.9 ms, matched .929, gate pass (ASR sparse/weak: 8/14 matched, implied +112.5 ms, +74.3 ms diff;
71 ASR words in 120 s); The Matrix 22 cues, +358.7 ms, slope -918.16 ms/min, residual p95 584.0 ms,
matched 1.000, **gate fail** (ASR 14/22 matched, implied +459.5 ms, +100.8 ms diff) -> embedded
renditions are candidates, not automatically trusted; gating still required.

## Offline VTT normaliser + affine rewrite (Phase 1 groundwork)

```powershell
& $py tools/subtitle_sync/vtt_transform.py --in track.vtt --out corrected.vtt `
    --offset-ms 112.4 --slope 0.9996825 --wrap 42
```

`vtt_transform.py` parses WebVTT cues (accepting `MM:SS.mmm` and `HH:MM:SS.mmm`, comma or dot
milliseconds, preserving cue text, dropping NOTE/STYLE blocks and invalid/zero-duration cues),
emits canonical `WEBVTT` with `HH:MM:SS.mmm` timestamps and 42-char word wrapping, and applies the
affine rewrite `t' = slope * t + offset_ms` (durations scale with slope; negative starts clamp to 0
and empty cues drop). `baseline.py --rewrite-out <path>` measures an offline pair and writes the
corrected VTT in one pass, recording `rewrite {offset_ms, slope_factor, cues_in, cues_out,
output_sha256}` in `baseline.json`. Local-only: no artifact service/serving or re-hosting is wired;
the accepted default remains baseline/verification only for vidrift files.

Closed-loop check on the embedded proxy slice (Only Murders S3E1, 120 s audio): pass 1 `+112.4 ms`,
slope `-19.05 ms/min`, residual p95 `16.1 ms`, matched `.976`, gate pass -> rewrite (759/759 cues)
-> pass 2 `+33.1 ms`, slope `+32.51 ms/min`, residual p95 `10.5 ms`, matched `.976`, gate pass
(residual improved; 120 s slope is noisy, proxy only).

## Offline artifact gate (fail closed, Phase 1 groundwork)

```powershell
& $py tools/subtitle_sync/artifact.py --vtt track.vtt --audio audio.wav `
    --out qa/runs/subtitle-sync-embedded/artifacts/case --title "Title" --window-seconds 60
```

`artifact.py` runs the offline pipeline locally: measure (`baseline.run_offline`) -> require
`measured` + gate `pass` -> rewrite with the estimator offset/slope (`vtt_transform`) -> re-run
the estimator on the rewritten track (verification) -> publish `corrected.vtt` only if
verification is `measured` + gate `pass` **and** `|verification.offset_ms| <=
|analysis.offset_ms| + 25 ms`. Rejected cases write `manifest.json` + analysis outputs but delete
`candidate.vtt` and never write `corrected.vtt` (CLI exit 1). When the audio covers only a clip of
a longer VTT, the manifest is `scope: "clip"` and the rewrite is limited to cues starting inside
the clip (never a full-track rewrite from a partial estimate); full-track audio yields
`scope: "full"`. Manifests carry local input hashes, metrics, decision, reason and artifact sha256
only (no URLs/files from network). Local QA only: no engine serving or re-hosting.

Live checks (2026-12-16, `qa/runs/subtitle-sync-embedded/artifacts2/`):
- Only Murders S3E1 300s embedded English -> **pass** (`gate_pass_verified`, scope clip):
  analysis +86.0 ms / -6.75 ms/min / p95 107.7 ms -> 95/95 clip cues rewritten -> `corrected.vtt`
  6,103 B -> verification +18.0 ms / -2.39 ms/min / p95 99.5 ms, gate pass.
- The Matrix 603 120s embedded [CC] -> **rejected** `gate_fail` (analysis +358.7 ms, p95 584.0 ms);
  only analysis + manifest remain, no artifact/candidate.
- Interstellar 157336 120s embedded [CC] -> analysis gate pass (+38.2 ms / -153.37 ms/min / p95
  28.9 ms) but verification offset +225.0 ms > |38.2|+25 -> **rejected**
  `verification_offset_worse`; no artifact/candidate. The short-clip slope estimate was noisy and
  the post-rewrite verification catches it; a full-track run is needed for a real Interstellar
  artifact.

## Independent ASR cross-check (faster-whisper, optional)

```powershell
& $py -m pip install -r tools/subtitle_sync/requirements-asr.txt
& $py tools/subtitle_sync/asr_crosscheck.py --vtt track.vtt --audio audio.wav `
    --max-seconds 120 --baseline qa/runs/subtitle-sync-embedded/eng/baseline.json `
    --out qa/runs/subtitle-sync-embedded/asr-crosscheck/embedded-english.json
```

`asr_crosscheck.py` transcribes the same 16 kHz mono WAV with faster-whisper word timestamps
(`tiny.en` default, CPU int8), matches cue text tokens to chronological ASR words near each cue,
and reports `delta_ms = cue.start_ms - matched_word.start_ms` / implied correction to ADD to cues
(`-median(delta)`), plus slope/residual and an optional comparison against a `baseline.json`.
It strips `<i>` markup, bracketed/parenthesized sound descriptions and punctuation, skips speaker
labels cleanly, and records skipped cues. Model cache lives under `qa/runs/whisper-models`
(gitignored). This is a corroborating proxy anchor (ASR word boundaries are estimates), not human
ground truth; slope/residual p95 is noisy on tiny.en/120 s clips.

### ASR cross-check slices (faster-whisper tiny.en, 2026-12-15/16 UTC)

| Slice / track | Cues | Matched | Median cue-word delta | Implied correction | VAD offset | Diff vs VAD |
|---|---:|---:|---:|---:|---:|---:|
| Only Murders S3E1 300s English | 95 | 91 (.958) | -102.0 ms | +102.0 ms | +86.0 ms | +16.0 ms |
| Only Murders S3E1 300s English [CC] | 113 | 90 (.796) | -99.0 ms | +99.0 ms | +81.6 ms | +17.4 ms |
| Only Murders S3E1 300s English (rewritten) | 95 | 86 (.905) | -16.5 ms | +16.5 ms | +18.0 ms | -1.5 ms |
| Only Murders S3E1 120s English | 41 | 39 (.951) | -153.0 ms | +153.0 ms | +112.4 ms | +40.6 ms |
| Only Murders S3E1 120s English [CC] | 51 | 37 (.725) | -145.0 ms | +145.0 ms | +106.6 ms | +38.4 ms |
| Only Murders S3E1 120s vidrift EN | 48 | 35 (.729) | -153.0 ms | +153.0 ms | +143.4 ms | +9.6 ms |
| Only Murders S3E1 120s English (rewritten) | 41 | 38 (.927) | -57.0 ms | +57.0 ms | +33.1 ms | +23.9 ms |
| Interstellar 157336 120s English [CC] | 14 | 8 (.571) | -112.5 ms | +112.5 ms | +38.2 ms | +74.3 ms |
| The Matrix 603 120s English [CC] | 22 | 14 (.636) | -459.5 ms | +459.5 ms | +358.7 ms | +100.8 ms |

Longer 300 s slice tightens median ASR/VAD agreement to ~16-17 ms and the rewritten English track
to ~1.5 ms (implied correction cut from +102 to +16.5 ms). Matched ratio is lower for SDH/CC
tracks because sound descriptions and speaker labels do not correspond to spoken words; tiny.en
slope and residual p95 remain noisy (outliers) and should not be quoted as truth. Interstellar was
sparse (71 ASR words in 120 s) and ASR weak; Matrix 120 s embedded [CC] **failed** both VAD
(residual p95 584 ms, gate fail) and ASR (+459.5 ms) ? embedded renditions are candidates, not
automatically trusted tracks.

## Phase 0 limits (explicit)

- The default canary loop automates only the side-loaded vidrift English track; embedded vixsrc
  renditions are captured separately by `fetch_embedded.py` (host-side vixsrc mint via
  `tools/probe/backends.py`; English-only by default, `--all-langs` optional) or analyzed offline
  via `--vtt`/`--audio`. In production the device mints its own IP-bound token; engine-side
  gating still needs its own mint or a device path.
- Local clips (`--max-seconds`) test the alignment estimator end-to-end quickly; full-runtime
  baselines need `--max-seconds 0` and longer wall time.
- The estimator reports *self-consistency residual*, not true onset error; human-labelled
  ground truth (Phase 0 spec §10.2) is not populated yet.
- No app or engine change; Phase 1 (normaliser + corrected artifact service + gate) is next
  and depends on this baseline plus the licensing review in plan 10 §10.4.
