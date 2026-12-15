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

## Phase 0 limits (explicit)

- The default canary loop automates only the side-loaded vidrift English track; embedded vixsrc
  renditions can be analyzed offline via `--vtt`/`--audio` but are not auto-captured yet. vixsrc's embedded renditions
  (dialogue-only / CC / forced) are device-minted with an IP-bound short-lived token, so the
  engine/host cannot fetch them; they need a device-mint hook or offline VTT/audio inputs
  (Phase 0/1). Until then this baseline covers one of the three candidate classes.
- Local clips (`--max-seconds`) test the alignment estimator end-to-end quickly; full-runtime
  baselines need `--max-seconds 0` and longer wall time.
- The estimator reports *self-consistency residual*, not true onset error; human-labelled
  ground truth (Phase 0 spec §10.2) is not populated yet.
- No app or engine change; Phase 1 (normaliser + corrected artifact service + gate) is next
  and depends on this baseline plus the licensing review in plan 10 §10.4.
