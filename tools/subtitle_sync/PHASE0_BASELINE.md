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


## 2026-12-16 ? full-episode artifacts + verified-window estimator revision (supersedes earlier window numbers)

**Estimator revision:** local windows are verified only when `score >= 0.5` and `cues >= 4`;
unverified windows (`unverified_windows`) are excluded from affine fit/residual/piecewise and gate
(plan 10.2: ambiguous/music/speech-overlap regions are unverified, not failures). Gate requires
>=2 verified windows + matched ratio >=0.60. Rewrites use the fitted affine intercept at t=0
(`affine_intercept_ms`), not the global average lag; artifact still guards
`|verification.offset_ms| <= |analysis.offset_ms| + 25 ms`. `partition_windows`/`fit_windows`
unit-tested; pytest tools/subtitle_sync + tools/probe/tests -> 90 passed, 1 skipped.

**Full audio capture:** `fetch_embedded.py --audio-seconds 0` now downloads HLS audio segments in
parallel (8 workers, local AES-128 key + local m3u8 cache, deleted after success) then decodes with
ffmpeg. Only Murders S3E1 full rendition: 562 segments, 2244.2 s, 71.8 MB 16 kHz mono WAV in
92.6 s (sequential ffmpeg extraction had exceeded 10 min and was replaced).

**Full-scope artifacts (`qa/runs/subtitle-sync-embedded/artifacts-full-v3/`):**
- Embedded English full (759 cues): analysis +93.4 ms (affine intercept +118.4), slope -1.13
  ms/min, residual p95 91.3 ms, max 139.7, matched .996, verified windows 64/72 (8 low-score
  unverified incl. 390/420/450 s -1100/-1175/-1049 ms outlier lags and 2160 s -936 ms) -> gate
  pass. Corrected.vtt 47,834 B (759/759 cues), verification -4.7 ms / slope +0.10 / p95 89.9 ms,
  matched .996, gate pass.
- Embedded English [CC] full (871 cues): analysis +90.8 ms (intercept +116.0), slope -1.17,
  p95 99.0 ms, max 131.6, matched .974, verified 68/73 -> pass. Corrected.vtt 55,216 B
  (871/871 cues), verification -2.4 ms / +0.16 / p95 95.1 ms, matched .974, pass.

**Updated slices (verified-window estimator):**
- 120 s Only Murders embedded: English +112.4 ms/+5.6/p95 6.8/.976/pass (3/4); CC +106.6/+15.3/
  2.0/.961/pass; vidrift EN +143.4/-72.9/6.7/.979/pass. Rewrite English pass2 -0.5 ms/-1.2/p95
  1.3/pass.
- 300 s Only Murders embedded: English +86.0/-10.53/p95 107.4/pass (9/10); CC +81.6/-9.26/p95
  93.6/pass (9/10). Rewrite pass2 -11.8 ms/+2.27/p95 104.1/pass; artifact clip pass (verify -11.8).
- Interstellar 157336 120 s embedded [CC]: 14 cues, +38.2 ms, 0/3 verified windows (scores
  .286/.484/.228) -> gate insufficient; artifact rejected `gate_insufficient`; ASR sparse/weak
  (8/14 .571, implied +112.5, diff +74.3).
- The Matrix 603 120 s embedded [CC]: 22 cues, +358.7 ms (intercept +491.9), slope -108.9, p95
  14.0, matched 1.000, 3/4 verified (105 s low-score/few-cues alias excluded) -> pass; artifact
  clip pass, verify +8.7 ms/p95 10.8; ASR original implied +459.5 (diff +100.8).

**Full-episode ASR cross-check (tiny.en, 4297/4313 words, ~45 s original / ~55 s rewritten):**
- Original English: 700/759 matched (.922), median delta -132.5 ms -> implied correction +132.5 ms
  vs VAD +93.4 ms (diff +39.1 ms).
- Rewritten English v3: 701/759 (.924), median delta -47.0 ms -> implied +47.0 ms vs VAD -4.7 ms
  (diff +51.7); ASR-implied correction cut by 85.5 ms, VAD by 98.1 ms. Residual ~40-50 ms is
  ASR/VAD proxy bias; tiny.en residual p95 ~1.3 s outlier-heavy; not human labels.

**Engineer note discovered:** full episode initially failed gate with all windows (p95 572.7 ms,
piecewise true) solely due to 8 low-score windows; filtering produced 64 verified windows with
p95 91.3 ms and piecewise false. Matrix likewise flipped fail->pass once the low-score alias
window was unverified, and affine intercept made its verification +8.7 ms vs +130.6 ms with the
global offset. Verify high-slope/cut tracks with verification + ASR, never trust raw gate alone.


## 2026-12-16 ? full-runtime sweep round 2: The Office S1E1 + Interstellar full

`fetch_embedded.py` added per-segment retry (3 attempts, backoff). Captures:
- The Office S1E1 (tmdb 2316): 351 segments, 12 workers, 42.8 s -> 44,816,462 B WAV (1400.5 s),
  577-cue English [CC] VTT.
- Interstellar (tmdb 157336): 1268 segments, 16 workers, 106 s -> 324,442,190 B WAV (10138.8 s),
  2102-cue English [CC] VTT.

Full artifacts (`qa/runs/subtitle-sync-embedded/artifacts-full-v3/`), both **rejected gate_fail**
(no corrected.vtt/candidate):
- The Office S1E1: offset +71.7 ms (affine intercept -339.5), slope +32.12 ms/min, residual p95
  1361.4 ms, max 1602.9, matched .995, verified 41/45 (4 low-score unverified), piecewise true,
  gate fail. ASR tiny.en (2932 words): 489/577 matched (.847), median delta -87.0 ms -> implied
  +87.0 ms, implied slope +19.9 ms/min vs VAD +71.7 (diff +15.3 ms); tok>=4 n=314 median -12 ms
  implied slope +19.0. Both proxies indicate ~+20-30 ms/min drift plus window scatter/aliases;
  affine rewrite probe pass2: offset +3.5 ms, slope +16.32 ms/min, p95 1309.0 ms, max 1486.8,
  piecewise true, gate fail -> not fixed by global affine.
- Interstellar full: offset +63.7 ms (intercept +137.9), slope -0.96 ms/min, p95 210.7 ms, max
  1274.1, matched .976, verified 222/293 (71 low-score unverified), piecewise true, gate fail.
  Outliers: 4170 s +1345.5 ms (score .825, 11 cues); 8610-8640 s -727.3/-688.2 ms (scores
  .760/.732); 9120 s -910.9 ms; most windows 0-200 ms. ASR tiny.en full (8309 words, 304.6 s):
  982/2102 matched (.467, sparse/music-limited), median delta -140.5 ms -> implied +140.5 ms
  (weak), implied slope -1.63 vs VAD -0.96 ms/min; diff +76.8 ms. Affine rewrite probe pass2:
  offset -5.6 ms, slope -0.02, p95 225.2 ms, max 1277.0, piecewise true, gate fail.

Conclusion: full-runtime sweep now has two passing episodes (Only Murders S3E1 English/CC) and two
fail-closed rejects (The Office S1E1 CC drifting/scatter; Interstellar CC localized structural-
like excursions with sparse-dialogue ASR). Phase 2 structural DP / robust window gating / edition
check is required before these can be trusted; no engine serving or re-hosting.


## 2026-12-16 ? Phase 2: robust window gating, structural DP, edition check, sweep/queue

**Robust gating (`baseline.py`):** `fit_windows` Theil-Sen seed + iterative trim >300 ms; gate
fails if robust outlier ratio >0.15; record `robust_inliers/outliers/ratio`, `all_windows_p95_ms`.
Only Murders full English/CC still pass (0 outliers; verify -4.2/-3.7 ms, p95 89.5/93.9); Office
9/41 outliers .22, inlier p95 172.2 fail; Interstellar 7/222 outliers .032, inlier p95 164.4
fail; Matrix 120s pass verify -10.2/p95 17.8.

**Structural DP (`structural.py` + `artifact.py`):** segmented-DP constant/affine fits over
verified windows, min 6 windows / 240 s per segment, split penalty 150000 ms2, segment affine only
>=8 windows & >=480 s, outlier cap 300 ms; structural gate requires >=2 segments, outlier ratio
<=0.15, every segment p95<=150/max<=300, >=25% p95 improvement over single untrimmed fit.
Synthetic 600 s step (+100/+800 ms) passes structural artifact (2 segments, verification 0.0 ms,
p95 0.0, corrected.vtt 11,857 B). Live: Office structural candidate 2 segments (p95 132.9,
improvement .899) rejected outlier ratio .195>0.15; Interstellar candidate rejected segment_0 p95
156.6>150; Only Murders/Matrix artifacts still pass via affine. `artifacts-phase2/` is the new
canonical local output; tests `test_structural.py` 6.

**Edition check (`asr_crosscheck.py`):** token stats + `edition.verdict` (match / mismatch_suspected
/ sparse_or_unverified / partial / no_dialogue_text). Live: Only Murders 300s match (token .906,
matched .958); Office full match (token .802, dialogue matched .876) -> right edition, timing
failure; Interstellar 120s partial (token .479, dialogue .727, 29 words/min). Synthetic wrong-word
-> mismatch_suspected; sound-only -> no_dialogue_text.

**Sweep / queue (`sweep.py`):** groups manifests by content key, selects best passing candidate
(full > clip, dialogue > CC > side-loaded, then residual/offset), fallback if preferred fails;
unavailable titles queued with structural/edition review action. Live `sweep.json`: 4 titles /
5 candidates -> 2 verified (Only Murders S3E1 chosen English full + CC alt; Matrix clip),
2 unavailable queued (Interstellar, Office; structural_dp_or_edition_review). `test_sweep.py` 5.

pytest tools/subtitle_sync + tools/probe/tests -> **106 passed, 1 skipped**.


## 2026-12-16 ? Viterbi local-lag alias stabilization + edition-aware sweep

- `baseline.py`: top local peaks per window (`_xcorr_peaks_ms`, max 6, >=20% of max, >=250 ms
  apart) + Viterbi `stabilize_window_lags` (emission peak score, transition 0.0005/ms); windows
  record `n_peaks`/`ambiguous`. Unit test avoids isolated alias (1200 vs 100) and follows persistent
  shift (100 -> 700). Effect on canonical `artifacts-phase2` refresh: Only Murders full English/CC
  unchanged pass (verify -4.2/p95 89.5; -3.7/93.9); Matrix pass (-10.2/17.8); Office verified 40
  windows range -632.9..465.0, robust intercept -336.9, slope +30.0, inlier p95 193.7 (outliers
  4/40 .10, all p95 352.0), gate fail; structural 2 segs p95 200.0, segment 0 p95 243.9,
  improvement .432, outlier .025 -> rejected p95; Interstellar 221 windows, intercept 118.0, slope
  -0.69, inlier p95 168.4 (outliers 4/221 .018, all 186.3), gate fail; structural p95 157.0,
  segment 0 157.7, improvement .157 -> rejected p95/improvement. Both full titles remain
  fail-closed but now fail on genuine residual scatter rather than alias jumps.
- `sweep.py --edition-dir`: indexes ASR JSON edition blocks by content key, attaches
  `edition_checks`/`edition_verdicts`, mismatch_suspected -> `find_alternate_edition_candidate`.
  Live refreshed `phase2-structural/sweep.json`: 4 titles/5 candidates -> 2 verified (Only
  Murders S3E1 chosen full English dialogue + CC alt, edition match; Matrix clip), 2 queued
  (Interstellar edition partial, Office edition match; structural_dp_or_edition_review).
  Tests `test_sweep.py` 6 (added load_edition_checks).
- pytest tools/subtitle_sync + tools/probe/tests -> **109 passed, 1 skipped**.


## 2026-12-16 ? finer 30 ms local peaks + gap-aware piecewise (Interstellar full passes)

- Local peaks default `frame_ms=30`, `sigma_frames=2.5`; grid on Office/Interstellar/Only Murders
  showed 30/2.5 best calibrated (synthetic verified windows remain pass at scores .59; 30/3.0 drops
  to .49 below threshold; heavier smoothing worsens p95). Window-length sweep 45-300 s: Office and
  Interstellar fail short windows 45-180 s; Office passes only at 240/300 s (p95 116.6/86.5),
  Interstellar stays 157.7 at 240 s -> keep 60 s default per plan <=2 min window rule.
- `fit_windows`: piecewise only on time-adjacent jumps <=120 s >300 ms or residual_max >300 ms;
  new test gap jump [30,60,600 s] ignored. Fixed Interstellar verification false-fail caused by
  long unverified gaps/res_global.
- `artifacts-phase2/` current: Only Murders full English verify -1.9 ms/p95 84.6/matched .996; CC
  -2.1/101.0/.974; **Interstellar full CC PASS affine** (analysis offset +63.7, intercept +118.7,
  slope -0.67 ms/min, p95 139.7, max 256.8, matched .976, 189 verified, 0 outliers; rewrite 2,102
  cues -> verification offset -6.9, slope +0.02, p95 137.3, max 274.8, matched .976, gate pass);
  Office rejected gate_fail (p95 208.8, max 219.7, verified 34, outlier 1/34, piecewise true;
  structural DP finds no split); Matrix clip pass (verify -5.3/p95 0.0). Full Interstellar ASR
  proxy remains weak (old full run matched .467, edition check 120s partial).
- Sweep (`phase2-structural/sweep.json`): 4 titles/5 candidates -> 3 verified (Only Murders S3E1
  English full + CC alt edition match; Interstellar full CC edition partial; Matrix clip), 1 queued
  (Office edition match -> structural_dp_or_edition_review).
- pytest tools/subtitle_sync + tools/probe/tests -> 110 passed, 1 skipped.
