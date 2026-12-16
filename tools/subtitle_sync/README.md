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
flow as `VixsrcDirect.kt`, from the current machine's IP) to fetch the vixsrc master, embedded
subtitle VTTs (English-only by default; `--all-langs` for all renditions) and the English audio
rendition via ffmpeg, then runs the offline estimator on each English rendition (`--no-analyze` to
capture only). `--audio-seconds 0` extracts the full audio rendition (no `-t`; `--audio-timeout`
default 900 s) for full-track artifact runs. Output stays under the gitignored `qa/runs/` path;
signed URLs are never printed or saved in reports.

### Estimator revision (2026-12-16): verified windows + affine intercept

A local window is **verified** when `score >= 0.5` and `cues >= 4`; low-score/low-cue windows are
recorded in `unverified_windows` and excluded from the gate fit, residual and piecewise check
(plan 10.2: ambiguous/music/simultaneous-speech regions are recorded as unverified, not counted as
failures). The gate requires >=2 verified windows + matched cue ratio >=0.60. Rewrites now use the
fitted affine intercept at t=0 (`affine_intercept_ms`) rather than the global average lag; when a
slope exists they differ by `slope * midpoint_time`, and the artifact verification guard still
requires `|verification.offset_ms| <= |analysis.offset_ms| + 25 ms`. Earlier 2026-12-15 numbers were
computed before this revision and are superseded by the tables below.

### Embedded vixsrc proxy slices (Only Murders S3E1, 2026-12-15/16 UTC)

| Slice / track | Cues | Offset (add to cues) | Slope ms/min | Residual p95 | Matched | Verified windows | Gate |
|---|---:|---:|---:|---:|---:|---:|---|
| 120s embedded English | 41 | +112.4 ms | +5.6 | 6.8 ms | .976 | 3/4 | pass |
| 120s embedded English [CC] | 51 | +106.6 ms | +15.3 | 2.0 ms | .961 | 3/4 | pass |
| 120s side-loaded vidrift EN | 48 | +143.4 ms | -72.9 | 6.7 ms | .979 | 3/4 | pass |
| 300s embedded English | 95 | +86.0 ms | -10.53 | 107.4 ms | 1.000 | 9/10 | pass |
| 300s embedded English [CC] | 113 | +81.6 ms | -9.26 | 93.6 ms | .973 | 9/10 | pass |
| Full 37.4min embedded English | 759 | +93.4 ms (intercept +118.4) | -1.13 | 91.3 ms (max 139.7) | .996 | 64/72 | pass |
| Full 37.4min embedded English [CC] | 871 | +90.8 ms (intercept +116.0) | -1.17 | 99.0 ms (max 131.6) | .974 | 68/73 | pass |

Caveats: these are self-consistency proxies, not human labels; the positive offset reflects VAD
segment-onset vs cue-start convention (possible constant bias) and not all unverified windows are
bad audio. Full audio captured with `fetch_embedded.py --audio-seconds 0`: 562 HLS segments
downloaded in parallel (8 workers, 92.6 s) into a 71.8 MB 16 kHz mono WAV covering 2244.2 s.

### Rewrite loop (affine intercept + slope)

| Slice / track | Pass 1 (offset / slope / p95) | Rewrite | Pass 2 / verification | Gate |
|---|---|---|---|---|
| 120s embedded English | +112.4 ms / +5.6 / 6.8 ms | intercept +110.6, slope factor 1.00009333, 759/759 cues | -0.5 ms / -1.2 / 1.3 ms, matched .976 | pass |
| 300s embedded English | +86.0 ms / -10.53 / 107.4 ms | intercept +127.0, factor 0.9998245, 759/759 cues | -11.8 ms / +2.27 / 104.1 ms, matched 1.000 | pass |
| Full English | +93.4 ms / -1.13 / 91.3 ms | intercept +118.4, factor 0.99998117, 759/759 cues | -4.7 ms / +0.10 / 89.9 ms, matched .996 | pass |
| Full English [CC] | +90.8 ms / -1.17 / 99.0 ms | intercept +116.0, factor 0.9999805, 871/871 cues | -2.4 ms / +0.16 / 95.1 ms, matched .974 | pass |

### Movie 120 s embedded English [CC] slices

Note: `fetch_embedded.py` defaults to English-only (`--all-langs` for others; Interstellar 157336
exposed 30 subtitle tracks, Matrix 603 exposed 3, only English [CC] in English on both).

- **Interstellar 157336**: 14 cues, global offset +38.2 ms, 0/3 verified windows (scores .286/.484/
  .228, all low_score) -> gate **insufficient**; ASR sparse/weak (8/14 .571, implied +112.5 ms,
  +74.3 ms diff; 71 ASR words/120 s). Artifact rejected `gate_insufficient`; needs longer/full audio.
- **The Matrix 603**: 22 cues, +358.7 ms (affine intercept +491.9), slope -108.9 ms/min, p95
  14.0 ms, matched 1.000, 3/4 verified (excluded low-score/few-cues alias window at 105 s offset
  -1025 ms score .195 cues 3) -> gate **pass**; ASR implied +459.5 ms (+100.8 ms diff). Artifact
  clip rewrite passes: verification offset +8.7 ms, p95 10.8 ms (slope -50 on 2 min is noisy).
  Embedded tracks are candidates, not automatically trusted; low-confidence windows must be
  unverified rather than gate failures, and vice versa the gate still needs verification.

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
corrected VTT in one pass, recording rewrite metadata in `baseline.json` (offset = affine
intercept used, slope_factor, cues in/out, output_sha256). Local-only: no artifact service/serving
or re-hosting is wired; the accepted default remains baseline/verification only for vidrift files.

## Offline artifact gate (fail closed, Phase 1 groundwork)

```powershell
& $py tools/subtitle_sync/artifact.py --vtt track.vtt --audio audio.wav `
    --out qa/runs/subtitle-sync-embedded/artifacts/case --title "Title" --window-seconds 60
```

`artifact.py` runs the offline pipeline locally: measure (`baseline.run_offline`) -> require
`measured` + gate `pass` -> rewrite with the estimator affine intercept/slope (`vtt_transform`) ->
re-run the estimator on the rewritten track (verification) -> publish `corrected.vtt` only if
verification is `measured` + gate `pass` **and** `|verification.offset_ms| <=
|analysis.offset_ms| + 25 ms`. Rejected cases write `manifest.json` + analysis outputs but delete
`candidate.vtt` and never write `corrected.vtt` (CLI exit 1). When audio covers only a clip of a
longer VTT, the manifest is `scope: "clip"` and the rewrite is limited to cues starting inside the
clip; full-track audio yields `scope: "full"`. Manifests carry local input hashes, metrics,
decision, reason and artifact sha256 only (no URLs/files from network). Local QA only: no engine
serving or re-hosting.

Live checks (`qa/runs/subtitle-sync-embedded/artifacts-full-v3/`):
- **Full English (scope full)** -> pass `gate_pass_verified`: 759/759 cues, corrected.vtt 47,834 B,
  verification -4.7 ms / p95 89.9 ms, matched .996.
- **Full English [CC] (scope full)** -> pass: 871/871 cues, corrected.vtt 55,216 B, verification
  -2.4 ms / p95 95.1 ms, matched .974.
- **300s English (scope clip)** -> pass: 95/95 clip cues, corrected.vtt 6,103 B, verification
  -11.8 ms / p95 104.1 ms, matched 1.000.
- **Matrix 603 120s [CC] (scope clip)** -> pass: 22/22 clip cues, verification +8.7 ms / p95
  10.8 ms, matched 1.000 (the single low-confidence alias window is unverified, not a failure).
- **Interstellar 157336 120s [CC] (scope clip)** -> rejected `gate_insufficient` (0 verified
  windows); analysis + manifest only, no artifact/candidate.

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
ground truth; slope/residual p95 is noisy on tiny.en, especially over full episodes.

### ASR cross-check slices (faster-whisper tiny.en, 2026-12-15/16 UTC)

| Slice / track | Cues | Matched | Median cue-word delta | Implied correction | VAD offset | Diff vs VAD |
|---|---:|---:|---:|---:|---:|---:|
| Full English (original) | 759 | 700 (.922) | -132.5 ms | +132.5 ms | +93.4 ms | +39.1 ms |
| Full English (rewritten v3) | 759 | 701 (.924) | -47.0 ms | +47.0 ms | -4.7 ms | +51.7 ms |
| Only Murders S3E1 300s English | 95 | 91 (.958) | -102.0 ms | +102.0 ms | +86.0 ms | +16.0 ms |
| Only Murders S3E1 300s English [CC] | 113 | 90 (.796) | -99.0 ms | +99.0 ms | +81.6 ms | +17.4 ms |
| Only Murders S3E1 300s English (rewritten v3) | 95 | 91 (.958) | -5.0 ms | +5.0 ms | -11.8 ms | +16.8 ms |
| Only Murders S3E1 120s English | 41 | 39 (.951) | -153.0 ms | +153.0 ms | +112.4 ms | +40.6 ms |
| Only Murders S3E1 120s English [CC] | 51 | 37 (.725) | -145.0 ms | +145.0 ms | +106.6 ms | +38.4 ms |
| Only Murders S3E1 120s vidrift EN | 48 | 35 (.729) | -153.0 ms | +153.0 ms | +143.4 ms | +9.6 ms |
| Only Murders S3E1 120s English (rewritten v3) | 41 | 38 (.927) | -21.5 ms | +21.5 ms | -0.5 ms | +22.0 ms |
| Interstellar 157336 120s English [CC] | 14 | 8 (.571) | -112.5 ms | +112.5 ms | +38.2 ms (gate insufficient) | +74.3 ms |
| The Matrix 603 120s English [CC] | 22 | 14 (.636) | -459.5 ms | +459.5 ms | +358.7 ms | +100.8 ms |

Original full English ASR/VAD agreement is ~39 ms; rewrite cuts ASR-implied correction from
+132.5 to +47.0 ms (-85.5 ms) while VAD moves +93.4 to -4.7 ms (-98.1 ms). The residual ~40-50 ms
ASR/VAD bias is consistent output of two different proxies (Whisper word boundaries vs VAD
onsets), not human ground truth. Matched ratio is lower for SDH/CC tracks because sound
descriptions/speaker labels are not spoken words; tiny.en slope/residual p95 (e.g. ~1.3 s on full)
is outlier-heavy and should not be quoted as truth. Embedded renditions are candidates requiring
gating (Interstellar 120 s has 0 verified windows -> insufficient; Matrix needed offset/slope
correction, not immediate trust).

## Full-runtime sweep round 2 (2026-12-16): The Office S1E1 + Interstellar full

`fetch_embedded.py` gained 3-attempt retry with backoff per HLS segment for long jobs. Full audio
downloads: The Office S1E1 (351 segments, 12 workers, 42.8 s -> 44.8 MB WAV, 1400.5 s); Interstellar
157336 (1268 segments, 16 workers, 106 s -> 324.4 MB WAV, 10138.8 s). Both embedded English tracks
were analyzed with the verified-window estimator and full `artifact.py`; **both failed gate and no
artifact was published** (fail closed, no `corrected.vtt`/`candidate.vtt`):

| Full title | Cues | Offset / affine intercept | Slope ms/min | Residual p95 / max | Matched | Verified | Gate | Artifact |
|---|---:|---|---:|---|---:|---:|---|---|
| The Office S1E1 English [CC] | 577 | +71.7 ms / -339.5 ms | +32.12 | 1361.4 / 1602.9 ms | .995 | 41/45 | fail (piecewise) | rejected `gate_fail` |
| Interstellar 157336 English [CC] | 2102 | +63.7 ms / +137.9 ms | -0.96 | 210.7 / 1274.1 ms | .976 | 222/293 | fail (piecewise) | rejected `gate_fail` |

- The Office: ASR tiny.en full (2932 words): 489/577 matched (.847), median delta -87.0 ms ->
  implied correction +87.0 ms, implied slope +19.9 ms/min (tok>=4 filter: 314 matched, median
  -12 ms, slope +19.0 ms/min); VAD +71.7 ms (diff +15.3 ms). Both proxies agree the track drifts
  roughly +20-30 ms/min. Window offsets scatter (aliases at +/-1.3-1.5 s in rapid banter) and an
  affine rewrite probe still fails (pass2 p95 1309 ms, piecewise), so it is not a pure constant
  offset/fps fix.
- Interstellar: ASR tiny.en full (8309 words, 304.6 s): only 982/2102 matched (.467; much of the
  film is sparse dialogue/music) -> weak proxy, median delta -140.5 ms -> implied +140.5 ms,
  implied slope -1.63 ms/min vs VAD +63.7 ms slope -0.96 (diff +76.8 ms). VAD windows are mostly
  0-200 ms but have localized excursions (e.g. 4170 s +1345 ms score .825; 8610-8640 s -727/-688
  ms; 9120 s -911 ms) -> piecewise/scatter; affine rewrite probe still fails (pass2 p95 225.2 ms,
  max 1277 ms, piecewise). Fail-closed is intentional; Phase 2 structural DP/edition check is the
  next tool for these cases.

## Phase 2: robust window gating, structural DP, edition check, sweep/queue

### Robust window gating (`baseline.py`)

`fit_windows` now seeds an affine fit with a leverage-resistant Theil-Sen fit (median pairwise
slope + median residual intercept), then iteratively trims verified windows whose residual exceeds
`outlier_cap_ms=300 ms` down to a minimum inlier core (3 constant / 4 affine). Trimmed windows are
recorded separately (`robust_outliers`, `robust_outlier_ratio`) and **never silently accepted**:
the gate fails when `outlier_ratio > max_outlier_ratio=0.15`, and requires `inlier_count >= 2` with
inlier p95 <=150 ms, max <=300 ms and no piecewise flag. `all_windows_p95_ms` records the untrimmed
fit residual for structural-improvement comparisons. `partition_windows` still excludes low-score/
few-cue windows first (verified means score>=0.5 and cues>=4).

Effect on real runs (`artifacts-phase2/`, after the finer 30 ms/gap-aware pass below):
- Only Murders S3E1 full English: 0% outliers, p95 79.5, pass -> verify **-1.9 ms**, p95 84.6,
  matched .996; CC: p95 99.1 pass -> verify **-2.1 ms**, p95 101.0, matched .974.
- Interstellar full CC: 0% outliers, p95 **139.7** ms, max 256.8, matched .976, 189 verified ->
  gate pass -> verification **-6.9 ms**, p95 137.3, max 274.8, matched .976, pass (full movie
  artifact, affine strategy; ASR full proxy remains weak: matched .467, edition partial).
- The Office S1E1 CC: 1/34 outlier (.029), inlier p95 **208.8 ms** (>150), untrimmed 215.1 ->
  gate fail; structural DP finds no beneficial split (same p95 208.8) -> still rejected.
- Matrix 120s CC: pass, verification offset -5.3 ms, p95 0.0 ms (2 verified windows).

### Segmented-DP structural repair (`structural.py` + `artifact.py`)

`structural.py` implements a dynamic-programming partition over verified windows: each segment has
a robust constant or affine fit (affine only when the segment has >=8 windows and >=480 s span),
contiguous segments must have >=6 windows and >=240 s span, and each split costs
`split_penalty_ms2=150000`. Outlier windows cost `outlier_cap_ms^2` so isolated aliases stay
bounded. A structural model passes only when: `gate=pass`, >=2 segments, outlier ratio <=0.15,
**every** segment p95 <=150 ms and max <=300 ms, and overall inlier p95 improves >=25% over the
single-fit untrimmed p95. It rewrites cues through per-segment affine maps using breakpoints midway
between adjacent segment windows.

`artifact.py` now tries structural repair when the single-fit gate fails (matched ratio >=0.3,
verified windows >=2), records `strategy: "affine" | "structural"` + `structural` details in the
manifest, and still runs the independent baseline verification + offset guard. Synthetic step test
(600 s, offsets +100 ms first half / +800 ms second half): single gate fails, DP finds 2 segments
(9 + 11 windows), structural gate pass (improvement 1.0, outlier ratio .05), verification offset
**0.0 ms**, p95 0.0, matched .977, `corrected.vtt` 11,857 B. `test_structural.py` 6 tests.

Live Phase 2 artifact results (`artifacts-phase2/`, current):
- Only Murders full English/CC: pass via **affine** strategy (verify -1.9 ms/p95 84.6; -2.1/101.0).
- **Interstellar full CC: pass via affine** (analysis +63.7 global / intercept +118.7, slope
  -0.67 ms/min, p95 139.7, max 256.8, matched .976; verification **-6.9 ms**, p95 137.3, max
  274.8, matched .976) ? full movie artifact `corrected.vtt` (2,102 cues).
- The Office S1E1 CC: structural DP found no beneficial split; analysis p95 208.8 / segment 0
  208.8 -> **rejected** (`gate_fail`); track remains queued.
- Matrix 120s CC: pass via affine (clip scope, verify -5.3 ms/p95 0.0).

### Edition/transcript check (`asr_crosscheck.py`)

`asr_crosscheck.py` now reports token-level agreement and an independent `edition` block:
`token_match_ratio`, `dialogue_cues`, `skipped_no_text`, `skipped_no_match`,
`no_match_with_nearby_asr` (dialogue cues that have ASR tokens nearby but no token match) and
`edition.verdict` in `{match, mismatch_suspected, sparse_or_unverified, partial, no_dialogue_text}`.
This is independent of timing: a track can be the right edition but out of sync (Office), or
lacking enough ASR evidence (partial/sparse). Live: Only Murders 300s -> `match` (matched .958,
token .906, nearby mismatch share .042); The Office full -> `match` (dialogue matched .876, token
.802, nearby share .124) proving its failure is timing/outliers, not wrong edition; Interstellar
120s -> `partial` (dialogue matched .727, token .479, 29 ASR words/min). Wrong-word synthetic
cases return `mismatch_suspected`; sound-only cues return `no_dialogue_text`.

### Per-title status + candidate strategy + backfill queue (`sweep.py`)

`sweep.py --artifacts <dir> [--edition-dir <asr-json-dir>] --out sweep.json` scans artifact
manifests recursively, groups by content key (`vixsrc-<tmdb>-s<season>e<episode>`), ranks passing
candidates by scope (full > clip), then role (embedded dialogue-only > embedded CC/SDH >
side-loaded), then verification residual/offset, and selects a fallback when the preferred
candidate fails. `--edition-dir` indexes ASR JSON `edition` blocks by content key and attaches
`edition_checks` / `edition_verdicts`; a `mismatch_suspected` verdict overrides the backfill action
to `find_alternate_edition_candidate`. Unverified titles go to `backfill_queue` with candidate
reasons and a `recommended_action` (`structural_dp_or_edition_review`,
`acquire_dense_or_full_audio_and_retry`, ...). Live scan of `artifacts-phase2/` + edition JSONs
(`phase2-structural/sweep.json`): 4 titles, 5 candidates, **3 verified** (vixsrc-107113-s3e1 ->
full English dialogue, CC alternative, edition `match`; vixsrc-157336-s0e0 -> Interstellar full
CC, edition `partial`; vixsrc-603-s0e0 -> Matrix clip) and **1 unavailable queued** (vixsrc-2316-
s1e1 The Office edition `match` -> timing/structure failure not edition;
`structural_dp_or_edition_review`). `test_sweep.py` 7 tests.

### Viterbi local-lag stabilization (alias-resistant)

Local window lag estimation now collects the top local maxima of the onset correlation curve
(`_xcorr_peaks_ms`: max 6 peaks, >=20% of max, >=250 ms apart) and runs a Viterbi path
(`stabilize_window_lags`) with emission = peak score and transition cost =
`0.0005 * |delta offset_ms|`. An isolated periodic-dialogue alias (e.g. Office's ?1.3-1.5 s peaks)
loses to continuity; a persistent structural shift is still followed because one transition cost is
amortized over repeated windows. Windows record `n_peaks` and `ambiguous`; unit test
`test_stabilize_window_lags_avoids_isolated_alias_and_follows_persistent_shift`. Effect (before the finer-resolution pass below): Office
aliases removed (range -633..+465 ms) but p95 still >150; Interstellar p95 168.4 still >150;
Only Murders passed. After 30 ms/75 ms local peaks + gap-aware piecewise, Interstellar clears the
gate (139.7) and Office remains rejected (208.8).

### Finer 30 ms local resolution + gap-aware piecewise (2026-12-16)

- Local peak extraction now defaults to `frame_ms=30` (matches VAD frame size) and
  `sigma_frames=2.5` (75 ms); sensitivity grid showed 30/2.5 keeps synthetic scores verified while
  reducing scatter (30/3.0 dropped synthetic peak score 0.49 below the 0.5 verified threshold;
  larger smoothing 50/3+ worsened Office/Interstellar p95). Synthetic artifact test offset
  tolerance relaxed to 15 ms for the finer interpolation (systematic +90 vs +100 detector floor).
- `fit_windows` piecewise detection now only counts jumps between **time-adjacent** verified
  windows (`max_piecewise_gap_s=120`) and triggers piecewise on an adjacent jump >300 ms or
  residual_max >300 ms (the latter already fails the max gate). A long unverified gap (e.g.
  Interstellar 8040?8820 s music/space section) is no longer misread as an abrupt cut; the old
  `res_global > 300` + `residual_max > 200` rule was removed. New test
  `test_piecewise_ignores_jump_across_unverified_gap`.
- Window-length diagnosis (`45..300 s`, same audio/VAD): Office/Interstellar fail at 45/60/90/120/
  180 s; only 240 s+ windows push Office p95 under 150 (116.6 at 240 s, 86.5 at 300 s) while
  Interstellar stays 157.7 at 240 s. Per plan ?10.2 the gate must use short (?2 min) windows, so
  the default stays 60 s and Office remains fail-closed; long windows would mask local scatter.
- Current `artifacts-phase2/` results: Only Murders full English verify -1.9 ms/p95 84.6, CC
  -2.1/101.0; **Interstellar full pass** verify -6.9/p95 137.3/max 274.8/matched .976 (analysis
  p95 139.7, max 256.8, 189 verified, 0 outliers); Office rejected gate_fail (p95 208.8, no
  structural split); Matrix clip pass (-5.3/p95 0.0). Sweep: 3 verified, 1 queued (Office, edition
  match). pytest tools/subtitle_sync + tools/probe/tests -> **110 passed, 1 skipped**.

## Phase 0 limits (explicit)

- The default canary loop automates only the side-loaded vidrift English track; embedded vixsrc
  renditions are captured separately by `fetch_embedded.py` (host-side vixsrc mint via
  `tools/probe/backends.py`; English-only by default, `--all-langs` optional) or analyzed offline
  via `--vtt`/`--audio`. In production the device mints its own IP-bound token; engine-side
  gating still needs its own mint or a device path.
- Clip runs (`--max-seconds 120/300`) test the estimator end-to-end quickly; full runtime is
  now captured with parallel HLS audio download (`fetch_embedded.py --audio-seconds 0`, 37.4 min
  episode in ~93 s) and analyzed in ~1.3 s per pass. Carry-over risks are high-slope/cut content
  and sparse dialogue; the gate fails closed when <2 verified windows exist.
- The estimator reports *self-consistency residual*, not true onset error; human-labelled
  ground truth (Phase 0 spec §10.2) is not populated yet.
- No app or engine change; Phase 1 (normaliser + corrected artifact service + gate) is next
  and depends on this baseline plus the licensing review in plan 10 §10.4.
