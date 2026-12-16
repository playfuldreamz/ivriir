#!/usr/bin/env python3
"""Phase 0 subtitle-sync baseline harness (plans/10-subtitle-sync.md).

Offline evaluation only; no app/engine change. For each canary title:
  engine /v1/play -> playable cached HLS candidate + side-loaded VTT (vidrift EN)
  -> ffmpeg extracts a 16 kHz mono audio window from the HLS stream
  -> WebRTC/energy VAD builds speech activity + onsets
  -> cue onsets/presence from the VTT
  -> FFT onset cross-correlation gives a global offset and per-window local lags
  -> affine fit (slope), residual p95/max, piecewise flag, coverage, gate estimate.

The estimate is a SELF-CONSISTENCY baseline (local window lags vs the global model),
not ground-truth onset error. Optional ground_truth_offset_ms / slope fields in the
canary let the report measure estimator error and false-pass / false-reject rates.

Security/evidence: signed stream URLs and subtitle URLs are never written to the
report; only backend, host and a short sha256 are recorded.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import wave
from dataclasses import dataclass, asdict
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterable, Optional

import numpy as np

UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0 Safari/537.36"
)
DEFAULT_ENGINE = "https://ivriir-engine.oboseuwadiale.workers.dev"
SAMPLE_RATE = 16000
FRAME_MS = 30
FRAME_SAMPLES = SAMPLE_RATE * FRAME_MS // 1000  # 480


@dataclass
class Cue:
    start_ms: int
    end_ms: int


@dataclass
class TitleSpec:
    id: int
    type: str = "movie"
    title: str = ""
    season: int = 0
    episode: int = 0
    ground_truth_offset_ms: Optional[float] = None
    ground_truth_slope_ms_per_min: Optional[float] = None


def _http_get(url: str, headers: Optional[dict[str, str]] = None, timeout: float = 25.0) -> bytes:
    h = {"User-Agent": UA}
    if headers:
        h.update(headers)
    req = urllib.request.Request(url, headers=h)
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def short_hash(value: str) -> str:
    return hashlib.sha256(value.encode("utf-8", "ignore")).hexdigest()[:12]


def host_of(url: str) -> str:
    try:
        return urllib.parse.urlparse(url).hostname or "-"
    except Exception:
        return "-"


TS_RE = re.compile(r"(?:(\d{1,3}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})")


def parse_timestamp_ms(value: str) -> Optional[int]:
    m = TS_RE.match(value.strip())
    if not m:
        return None
    h = int(m.group(1) or 0)
    mm = int(m.group(2))
    ss = int(m.group(3))
    frac = m.group(4)
    ms = int(frac.ljust(3, "0")[:3])
    if mm >= 60 or ss >= 60:
        return None
    return ((h * 60 + mm) * 60 + ss) * 1000 + ms


def parse_vtt(text: str) -> list[Cue]:
    """Parse WebVTT (HH:MM:SS.mmm or MM:SS.mmm, dot or comma) into cue intervals."""
    text = text.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")
    cues: list[Cue] = []
    for block in re.split(r"\n\s*\n", text):
        lines = [ln.strip() for ln in block.split("\n") if ln.strip()]
        for idx, line in enumerate(lines):
            if "-->" not in line:
                continue
            left, right = line.split("-->", 1)
            start = parse_timestamp_ms(left.strip())
            # right side can carry cue settings (align:start etc.)
            end = parse_timestamp_ms(right.strip().split()[0]) if right.strip() else None
            if start is not None and end is not None and end > start:
                cues.append(Cue(start, end))
            break
    return cues


def read_wav_mono16(path: str) -> np.ndarray:
    with wave.open(path, "rb") as w:
        if w.getsampwidth() != 2 or w.getnchannels() != 1 or w.getframerate() != SAMPLE_RATE:
            raise ValueError(
                f"expected 16kHz mono s16 wav, got {w.getframerate()}Hz "
                f"{w.getnchannels()}ch {w.getsampwidth() * 8}bit"
            )
        raw = w.readframes(w.getnframes())
    return np.frombuffer(raw, dtype="<i2").astype(np.int16)


def _frames(pcm: np.ndarray) -> np.ndarray:
    n = len(pcm) // FRAME_SAMPLES
    if n <= 0:
        return np.empty((0, FRAME_SAMPLES), dtype=np.int16)
    return pcm[: n * FRAME_SAMPLES].reshape(n, FRAME_SAMPLES)


def energy_vad(pcm: np.ndarray) -> np.ndarray:
    """Simple robust energy VAD fallback for synthetic/ambient edge cases."""
    frames = _frames(pcm).astype(np.float64)
    if len(frames) == 0:
        return np.zeros(0, dtype=bool)
    rms = np.sqrt(np.mean(frames * frames, axis=1))
    floor = float(np.percentile(rms, 20))
    thr = max(80.0, floor * 2.5 + 40.0)
    return rms > thr


def webrtc_vad(pcm: np.ndarray, aggressiveness: int = 2) -> np.ndarray:
    import webrtcvad  # lazy: tests without the wheel can use energy_vad
    v = webrtcvad.Vad(aggressiveness)
    frames = _frames(pcm)
    out = np.zeros(len(frames), dtype=bool)
    for i, f in enumerate(frames):
        try:
            out[i] = v.is_speech(f.tobytes(), SAMPLE_RATE)
        except Exception:
            out[i] = False
    return out


def vad_activity(pcm: np.ndarray, mode: str = "auto", aggressiveness: int = 2) -> tuple[np.ndarray, str]:
    """Return per-30ms-frame speech boolean mask and the VAD engine used."""
    if mode == "energy":
        return energy_vad(pcm), "energy"
    try:
        activity = webrtc_vad(pcm, aggressiveness)
        if mode == "webrtc" or (len(activity) > 0 and activity.mean() >= 0.01):
            return activity, "webrtc"
    except Exception:
        if mode == "webrtc":
            raise
    # auto fallback when webrtc is silent (e.g. synthetic tones)
    return energy_vad(pcm), "energy-fallback"


def activity_to_segments(
    activity: np.ndarray,
    merge_gap_ms: int = 150,
    min_speech_ms: int = 150,
) -> list[Cue]:
    """Merge 30ms speech frames into intervals; drop tiny blips."""
    segs: list[Cue] = []
    start = None
    for i, on in enumerate(activity):
        if on and start is None:
            start = i
        elif not on and start is not None:
            segs.append(Cue(start * FRAME_MS, i * FRAME_MS))
            start = None
    if start is not None:
        segs.append(Cue(start * FRAME_MS, len(activity) * FRAME_MS))
    merged: list[Cue] = []
    for s in segs:
        if merged and s.start_ms - merged[-1].end_ms <= merge_gap_ms:
            merged[-1].end_ms = s.end_ms
        else:
            merged.append(s)
    return [s for s in merged if s.end_ms - s.start_ms >= min_speech_ms]


def _onset_impulse(starts_ms: Iterable[float], n: int, frame_ms: int, sigma_frames: float) -> np.ndarray:
    arr = np.zeros(n, dtype=np.float64)
    for t in starts_ms:
        k = int(round(t / frame_ms))
        if 0 <= k < n:
            arr[k] += 1.0
    if sigma_frames > 0:
        rad = max(1, int(math.ceil(sigma_frames * 2)))
        xs = np.arange(-rad, rad + 1)
        kernel = np.exp(-0.5 * (xs / sigma_frames) ** 2)
        kernel /= kernel.sum()
        arr = np.convolve(arr, kernel, mode="same")
    return arr


def _xcorr_curve(
    speech_starts_ms: list[float],
    cue_starts_ms: list[float],
    duration_ms: float,
    search_ms: int,
    frame_ms: int = 50,
    sigma_frames: float = 2.0,
) -> tuple[Optional[np.ndarray], int]:
    """Gaussian-smoothed onset cross-correlation curve over -search..+search ms."""
    if len(speech_starts_ms) < 2 or len(cue_starts_ms) < 2 or duration_ms <= 0:
        return None, 0
    n_t = int(math.ceil((duration_ms + search_ms * 2) / frame_ms)) + 16
    pad = int(math.ceil(search_ms / frame_ms)) + 4
    speech = _onset_impulse(speech_starts_ms, n_t, frame_ms, sigma_frames)
    cue = _onset_impulse(cue_starts_ms, n_t, frame_ms, sigma_frames)
    # Zero-padded linear correlation; corr[k] = sum_i speech[i] * cue[i - k]
    # => positive k means cue onsets must be moved later (+k) to meet speech.
    N = n_t + 2 * pad
    sf = np.zeros(N, dtype=np.float64)
    cf = np.zeros(N, dtype=np.float64)
    sf[pad : pad + n_t] = speech
    cf[pad : pad + n_t] = cue
    nfft = 1 << (2 * N - 1).bit_length()
    corr = np.fft.irfft(
        np.fft.rfft(sf, nfft) * np.conj(np.fft.rfft(cf, nfft)), nfft
    )

    def at(k: int) -> float:
        return float(corr[k if k >= 0 else nfft + k])

    search_frames = int(round(search_ms / frame_ms))
    vals = np.array([at(k) for k in range(-search_frames, search_frames + 1)])
    return vals, search_frames


def _interp_lag_ms(vals: np.ndarray, idx: int, search_frames: int, frame_ms: int) -> float:
    lag_ms = (idx - search_frames) * frame_ms
    if 0 < idx < len(vals) - 1:
        y0, y1, y2 = float(vals[idx - 1]), float(vals[idx]), float(vals[idx + 1])
        denom = y0 - 2 * y1 + y2
        if abs(denom) > 1e-9:
            delta = 0.5 * (y0 - y2) / denom
            if abs(delta) <= 0.5:
                lag_ms += delta * frame_ms
    return lag_ms


def _xcorr_lag_ms(
    speech_starts_ms: list[float],
    cue_starts_ms: list[float],
    duration_ms: float,
    search_ms: int = 15000,
    frame_ms: int = 50,
    sigma_frames: float = 2.0,
) -> tuple[Optional[float], float, int]:
    """Estimate offset (ms) to ADD to cue times so cue onsets meet speech onsets.

    Uses Gaussian-smoothed onset impulses. Returns (lag_ms, peak_score, n_pairs_hint).
    Positive lag means cues were early; negative lag means cues were late.
    """
    vals, search_frames = _xcorr_curve(
        speech_starts_ms, cue_starts_ms, duration_ms, search_ms, frame_ms, sigma_frames
    )
    if vals is None:
        return None, 0.0, 0
    idx = int(np.argmax(vals))
    return round(_interp_lag_ms(vals, idx, search_frames, frame_ms), 1), round(float(vals[idx]), 3), len(cue_starts_ms)


def _xcorr_peaks_ms(
    speech_starts_ms: list[float],
    cue_starts_ms: list[float],
    duration_ms: float,
    search_ms: int = 1500,
    frame_ms: int = 30,
    sigma_frames: float = 2.5,
    max_peaks: int = 6,
    min_sep_ms: float = 250.0,
    min_rel: float = 0.20,
) -> list[dict]:
    """Top local maxima of the onset correlation curve (candidate lags for stabilization)."""
    vals, search_frames = _xcorr_curve(
        speech_starts_ms, cue_starts_ms, duration_ms, search_ms, frame_ms, sigma_frames
    )
    if vals is None:
        return []
    mx = float(vals.max())
    if mx <= 0:
        return []
    cand: list[tuple[float, float]] = []
    for i in range(1, len(vals) - 1):
        if vals[i] >= vals[i - 1] and vals[i] >= vals[i + 1] and vals[i] >= min_rel * mx:
            cand.append((_interp_lag_ms(vals, i, search_frames, frame_ms), float(vals[i])))
    idx = int(np.argmax(vals))
    best_lag = _interp_lag_ms(vals, idx, search_frames, frame_ms)
    if not any(abs(best_lag - lag) < frame_ms for lag, _ in cand):
        cand.append((best_lag, mx))
    cand.sort(key=lambda x: -x[1])
    chosen: list[dict] = []
    for lag, score in cand:
        if all(abs(lag - p["offset_ms"]) >= min_sep_ms for p in chosen):
            chosen.append({"offset_ms": round(lag, 1), "score": round(score, 3)})
            if len(chosen) >= max_peaks:
                break
    return chosen


def stabilize_window_lags(
    windows: list[dict],
    jump_penalty_per_ms: float = 0.0005,
) -> list[dict]:
    """Viterbi-track local window lags across candidate peaks to avoid isolated aliases.

    Emission reward = peak score; transition cost = jump_penalty_per_ms * |delta lag|.
    A persistent structural shift is still followed (one transition cost vs repeated gain);
    an isolated alias window is rejected unless its score gain exceeds the jump cost.
    """
    usable = [w for w in windows if w.get("peaks")]
    if not usable:
        return []
    dp: list[list[float]] = []
    prev: list[list[int]] = []
    peaks0 = usable[0]["peaks"]
    dp.append([-float(p["score"]) for p in peaks0])
    prev.append([-1] * len(peaks0))
    for wi in range(1, len(usable)):
        peaks = usable[wi]["peaks"]
        prev_peaks = usable[wi - 1]["peaks"]
        cur: list[float] = []
        pr: list[int] = []
        for p in peaks:
            best_cost = None
            best_j = 0
            for j, pp in enumerate(prev_peaks):
                cost = (
                    dp[wi - 1][j]
                    - float(p["score"])
                    + jump_penalty_per_ms * abs(float(p["offset_ms"]) - float(pp["offset_ms"]))
                )
                if best_cost is None or cost < best_cost:
                    best_cost = cost
                    best_j = j
            cur.append(float(best_cost))
            pr.append(best_j)
        dp.append(cur)
        prev.append(pr)
    idx = int(np.argmin(dp[-1]))
    out: list[dict] = []
    selected: list[tuple[dict, dict, int]] = []
    for wi in range(len(usable) - 1, -1, -1):
        peaks = usable[wi]["peaks"]
        selected.append((usable[wi], peaks[idx], idx))
        idx = prev[wi][idx]
    selected.reverse()
    for w, peak, _chosen_idx in selected:
        peaks = w["peaks"]
        sel_lag = float(peak["offset_ms"])
        sel_score = float(peak["score"])
        ambiguous = any(
            abs(float(p["offset_ms"]) - sel_lag) >= 300.0 and float(p["score"]) >= 0.85 * sel_score
            for p in peaks
        )
        out.append(
            {
                "center_s": w["center_s"],
                "offset_ms": peak["offset_ms"],
                "score": peak["score"],
                "cues": w["cues"],
                "n_peaks": len(peaks),
                "ambiguous": ambiguous,
            }
        )
    return out


def _linear_fit(x: list[float], y: list[float]) -> tuple[float, float]:
    """Least squares y = a + b*x; returns (intercept, slope)."""
    if len(x) < 2:
        return (y[0] if y else 0.0), 0.0
    xm = sum(x) / len(x)
    ym = sum(y) / len(y)
    den = sum((v - xm) ** 2 for v in x)
    if den <= 1e-9:
        return ym, 0.0
    slope = sum((x[i] - xm) * (y[i] - ym) for i in range(len(x))) / den
    return ym - slope * xm, slope


def partition_windows(
    windows: list[dict],
    min_window_score: float = 0.5,
    min_window_cues: int = 4,
) -> tuple[list[dict], list[dict]]:
    """Split local windows into verified vs unverified (plan 10.2: ambiguous windows are not failures)."""
    verified: list[dict] = []
    unverified: list[dict] = []
    for w in windows:
        reasons = []
        if float(w.get("score", 0.0)) < float(min_window_score):
            reasons.append("low_score")
        if int(w.get("cues", 0)) < int(min_window_cues):
            reasons.append("few_cues")
        if reasons:
            unverified.append({**w, "reason": ",".join(reasons)})
        else:
            verified.append(w)
    return verified, unverified


def _theil_sen_fit(xs: np.ndarray, ys: np.ndarray) -> tuple[float, float]:
    """Robust affine fit (median pairwise slope, median residual intercept)."""
    n = len(xs)
    if n == 0:
        return 0.0, 0.0
    if n == 1:
        return float(ys[0]), 0.0
    slopes: list[float] = []
    for i in range(n):
        for j in range(i + 1, n):
            dx = float(xs[j] - xs[i])
            if abs(dx) > 1e-9:
                slopes.append(float((ys[j] - ys[i]) / dx))
    slope = float(np.median(slopes)) if slopes else 0.0
    intercept = float(np.median(ys - slope * xs))
    return intercept, slope


def fit_windows(
    verified_windows: list[dict],
    outlier_cap_ms: float = 300.0,
    max_outlier_ratio: float = 0.15,
    max_piecewise_gap_s: float = 120.0,
) -> dict:
    """Robust affine fit + residual/piecewise metrics over verified local windows.

    Uses a Theil-Sen seed (leverage-resistant) and iteratively trims windows whose residual
    exceeds `outlier_cap_ms` (down to a minimum inlier core) so an isolated alias window cannot
    distort the model. Outliers are returned separately and gate via `max_outlier_ratio`; they
    are never silently accepted.
    """
    n = len(verified_windows)
    slope_per_min = 0.0
    intercept = 0.0
    residual_p95 = 0.0
    residual_max = 0.0
    piecewise = False
    robust_outliers: list[dict] = []
    all_windows_p95 = 0.0
    inliers: list[dict] = list(verified_windows)
    if n >= 2:
        xs = np.array([w["center_s"] / 60.0 for w in verified_windows], dtype=np.float64)
        ys = np.array([w["offset_ms"] for w in verified_windows], dtype=np.float64)
        mask = np.ones(n, dtype=bool)
        min_keep = 3 if n >= 3 else n
        while int(mask.sum()) > min_keep:
            idx = np.where(mask)[0]
            intercept, slope_per_min = _theil_sen_fit(xs[idx], ys[idx])
            res_idx = np.abs(ys[idx] - (intercept + slope_per_min * xs[idx]))
            worst = int(np.argmax(res_idx))
            if float(res_idx[worst]) <= outlier_cap_ms:
                break
            mask[idx[worst]] = False
        idx = np.where(mask)[0]
        inliers = [verified_windows[i] for i in idx]
        intercept, slope_per_min = _theil_sen_fit(xs[idx], ys[idx])
        res_all = np.abs(ys - (intercept + slope_per_min * xs))
        res_in = res_all[idx]
        residual_p95 = float(np.percentile(res_in, 95))
        residual_max = float(res_in.max())
        all_windows_p95 = float(np.percentile(res_all, 95))
        for i in np.where(~mask)[0]:
            robust_outliers.append(
                {**verified_windows[int(i)], "residual_ms": round(float(res_all[int(i)]), 1), "reason": "robust_outlier"}
            )
        ys_in = ys[idx].tolist()
        centers_in = [float(verified_windows[i]["center_s"]) for i in idx]
        # A jump only indicates a structural break if the windows are time-adjacent; a long
        # gap means unverified/low-confidence windows between them (e.g. music/space scenes),
        # not an abrupt edit.
        jumps = [
            abs(ys_in[i] - ys_in[i - 1])
            for i in range(1, len(ys_in))
            if (centers_in[i] - centers_in[i - 1]) <= max_piecewise_gap_s
        ]
        # An abrupt edit shows as a >300 ms jump between time-adjacent windows (or a
        # >300 ms residual against the affine model, which already fails the max gate).
        piecewise = bool(
            len(inliers) >= 3
            and ((jumps and max(jumps) > 300.0) or residual_max > 300.0)
        )
    outlier_ratio = len(robust_outliers) / n if n else 0.0
    return {
        "intercept": intercept,
        "slope_ms_per_min": slope_per_min,
        "residual_p95_ms": residual_p95,
        "residual_max_ms": residual_max,
        "all_windows_p95_ms": all_windows_p95,
        "piecewise_suspected": piecewise,
        "inlier_count": len(inliers),
        "outlier_count": len(robust_outliers),
        "outlier_ratio": outlier_ratio,
        "outlier_ratio_exceeded": bool(outlier_ratio > max_outlier_ratio),
        "robust_outliers": robust_outliers,
    }


def analyze_alignment(
    cues: list[Cue],
    speech_segments: list[Cue],
    duration_ms: float,
    search_ms: int = 15000,
    window_seconds: float = 60.0,
    stride_seconds: Optional[float] = None,
    min_anchor_gap_ratio: float = 0.60,
    min_window_score: float = 0.5,
    min_window_cues: int = 4,
    outlier_cap_ms: float = 300.0,
    max_outlier_ratio: float = 0.15,
    stabilize_lags: bool = True,
    lag_jump_penalty_per_ms: float = 0.0005,
    max_local_peaks: int = 6,
    peak_min_sep_ms: float = 250.0,
) -> dict:
    """Measure global offset, affine slope, local residual spread and gate estimate."""
    # Only cues that start inside the analyzed clip can be compared to this audio window.
    cues = [c for c in cues if 0 <= c.start_ms < duration_ms]
    if not cues or not speech_segments or duration_ms <= 0:
        return {
            "status": "insufficient_evidence",
            "offset_ms": None,
            "slope_ms_per_min": None,
            "local_windows": 0,
            "residual_p95_ms": None,
            "residual_max_ms": None,
            "matched_cue_ratio": 0.0,
            "gate_estimate": "insufficient",
            "piecewise_suspected": False,
            "confidence": 0.0,
        }
    cue_starts = [float(c.start_ms) for c in cues]
    speech_starts = sorted({float(s.start_ms) for s in speech_segments})
    offset_ms, peak, n_cue_hint = _xcorr_lag_ms(
        speech_starts, cue_starts, duration_ms, search_ms=search_ms
    )
    # local windows across the analyzed timeline
    stride = stride_seconds or max(window_seconds / 2.0, 10.0)
    if duration_ms <= window_seconds * 1000 * 2:
        window_seconds = max(20.0, duration_ms / 4000.0 * 2.0)
        stride = window_seconds / 2.0
    windows: list[dict] = []
    t = 0.0
    while t * 1000 < duration_ms:
        w_start = t * 1000.0
        w_end = min(duration_ms, (t + window_seconds) * 1000.0)
        if w_end - w_start < 10_000:
            break
        w_cues = [c for c in cues if w_start <= c.start_ms < w_end]
        w_speech = [s for s in speech_segments if w_start <= s.start_ms < w_end]
        if len(w_cues) >= 3 and len(w_speech) >= 3:
            peaks = _xcorr_peaks_ms(
                [float(s.start_ms - w_start) for s in w_speech],
                [float(c.start_ms - w_start) for c in w_cues],
                w_end - w_start,
                # Narrow local search: a window should only need small drift/cut
                # corrections; a wide search aliases on regularly spaced dialogue.
                search_ms=min(search_ms, 1500),
                max_peaks=max_local_peaks,
                min_sep_ms=peak_min_sep_ms,
            )
            if peaks:
                windows.append(
                    {
                        "center_s": round((w_start + w_end) / 2000.0, 1),
                        "offset_ms": peaks[0]["offset_ms"],
                        "score": peaks[0]["score"],
                        "cues": len(w_cues),
                        "peaks": peaks,
                    }
                )
        t += stride
    if stabilize_lags and windows:
        windows = stabilize_window_lags(windows, jump_penalty_per_ms=lag_jump_penalty_per_ms)
    # Matched cue ratio: fraction of corrected cue intervals that overlap verified speech
    # (>=100 ms or 20% of the cue). Cue onsets need not coincide with VAD segment starts:
    # continuous dialogue is often one merged VAD segment and cues can begin mid-segment.
    off = offset_ms or 0.0
    matched = 0
    for c in cues:
        cs = c.start_ms + off
        ce = c.end_ms + off
        dur = max(1.0, ce - cs)
        overlap = 0.0
        for seg in speech_segments:
            ov = min(ce, float(seg.end_ms)) - max(cs, float(seg.start_ms))
            if ov > 0:
                overlap += ov
                if overlap >= max(100.0, 0.2 * dur):
                    break
        if overlap >= max(100.0, 0.2 * dur):
            matched += 1
    matched_ratio = matched / len(cues) if cues else 0.0
    verified_windows, unverified_windows = partition_windows(
        windows,
        min_window_score=min_window_score,
        min_window_cues=min_window_cues,
    )
    fit = fit_windows(
        verified_windows,
        outlier_cap_ms=outlier_cap_ms,
        max_outlier_ratio=max_outlier_ratio,
    )
    slope_per_min = fit["slope_ms_per_min"]
    residual_p95 = fit["residual_p95_ms"]
    residual_max = fit["residual_max_ms"]
    piecewise = fit["piecewise_suspected"]
    gate = "insufficient"
    if matched_ratio >= min_anchor_gap_ratio and len(cues) >= 5 and len(verified_windows) >= 2:
        gate = (
            "pass"
            if (
                residual_p95 <= 150.0
                and residual_max <= 300.0
                and not piecewise
                and not fit["outlier_ratio_exceeded"]
                and fit["inlier_count"] >= 2
            )
            else "fail"
        )
    if matched_ratio < 0.30:
        # Too few cues agree with speech to trust the global peak (often an opening-credits
        # sparse clip or a boundary alias): fail closed and do not publish a misleading offset.
        return {
            "status": "insufficient_evidence",
            "analyzed_cues": len(cues),
            "offset_ms": None,
            "slope_ms_per_min": None,
            "local_windows": len(windows),
            "verified_windows": len(verified_windows),
            "local_window_offsets": windows,
            "unverified_windows": unverified_windows,
            "residual_p95_ms": None,
            "residual_max_ms": None,
            "matched_cue_ratio": round(matched_ratio, 3),
            "gate_estimate": "insufficient",
            "piecewise_suspected": False,
            "confidence": 0.0,
        }
    affine_intercept = float(fit["intercept"]) if len(verified_windows) >= 2 else float(offset_ms or 0.0)
    return {
        "status": "measured",
        "analyzed_cues": len(cues),
        "offset_ms": offset_ms,
        "affine_intercept_ms": round(affine_intercept, 1),
        "slope_ms_per_min": round(slope_per_min, 2),
        "local_windows": len(windows),
        "verified_windows": len(verified_windows),
        "local_window_offsets": windows,
        "unverified_windows": unverified_windows,
        "robust_inliers": fit["inlier_count"],
        "robust_outliers": fit["outlier_count"],
        "robust_outlier_ratio": round(float(fit["outlier_ratio"]), 3),
        "robust_outlier_windows": fit["robust_outliers"][:20],
        "residual_p95_ms": round(residual_p95, 1),
        "residual_max_ms": round(residual_max, 1),
        "all_windows_p95_ms": round(float(fit["all_windows_p95_ms"]), 1),
        "matched_cue_ratio": round(matched_ratio, 3),
        "gate_estimate": gate,
        "piecewise_suspected": piecewise,
        "confidence": round(float(peak), 3),
    }



def calibration_fields(gate_estimate: str, offset_ms, ground_truth_offset_ms) -> dict:
    """Simple labelled calibration: does the estimator agree with labelled truth, and did the gate
    pass/fail match that agreement? (Phase 0 ?10.2)"""
    if ground_truth_offset_ms is None or offset_ms is None:
        return {}
    err = round(float(offset_ms) - float(ground_truth_offset_ms), 1)
    accurate = abs(err) <= 150.0
    estimated_pass = gate_estimate == "pass"
    return {
        "ground_truth_offset_ms": float(ground_truth_offset_ms),
        "offset_error_ms": err,
        "false_pass": bool(estimated_pass and not accurate),
        "false_reject": bool(not estimated_pass and accurate),
    }


def extract_audio(
    ffmpeg_exe: str,
    candidate: dict,
    out_wav: str,
    max_seconds: float,
    timeout_s: float,
) -> tuple[bool, str]:
    url = candidate.get("url") or ""
    if not url:
        return False, "no url"
    referer = candidate.get("referer") or ""
    headers = ""
    if referer:
        headers += f"Referer: {referer}\r\n"
        try:
            p = urllib.parse.urlparse(referer)
            if p.scheme and p.netloc:
                headers += f"Origin: {p.scheme}://{p.netloc}\r\n"
        except Exception:
            pass
    cmd = [
        ffmpeg_exe,
        "-hide_banner",
        "-loglevel",
        "error",
        "-y",
        "-extension_picky",
        "0",
        "-allowed_extensions",
        "ALL",
        "-allowed_segment_extensions",
        "ALL",
    ]
    if headers:
        cmd += ["-headers", headers]
    cmd += ["-user_agent", UA, "-i", url]
    if max_seconds and max_seconds > 0:
        cmd += ["-t", str(max_seconds)]
    cmd += ["-vn", "-ac", "1", "-ar", str(SAMPLE_RATE), "-c:a", "pcm_s16le", out_wav]
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout_s)
    except subprocess.TimeoutExpired:
        return False, f"ffmpeg timeout after {timeout_s}s"
    if r.returncode != 0 or not os.path.exists(out_wav) or os.path.getsize(out_wav) <= 44:
        err = (r.stderr or "").strip().splitlines()
        return False, (err[-1] if err else f"ffmpeg rc={r.returncode}")[:240]
    return True, ""


def pick_subtitle(play: dict) -> Optional[dict]:
    subs = play.get("subtitles") or []
    for s in subs:
        lang = str(s.get("lang") or "").lower()
        mime = str(s.get("mimeType") or "").lower()
        if (lang.startswith("en") or not lang) and "vtt" in mime:
            return s
    return subs[0] if subs else None


def load_canary(path: Path) -> list[TitleSpec]:
    raw = json.loads(path.read_text(encoding="utf-8"))
    out: list[TitleSpec] = []
    for it in raw:
        out.append(
            TitleSpec(
                id=int(it["id"]),
                type=str(it.get("type", "movie")),
                title=str(it.get("title", "")),
                season=int(it.get("season", 0) or 0),
                episode=int(it.get("episode", 0) or 0),
                ground_truth_offset_ms=it.get("ground_truth_offset_ms"),
                ground_truth_slope_ms_per_min=it.get("ground_truth_slope_ms_per_min"),
            )
        )
    return out


def play_url(engine: str, spec: TitleSpec) -> str:
    base = engine.rstrip("/")
    if spec.type == "tv":
        return (
            f"{base}/v1/play?id={spec.id}&type=tv"
            f"&season={spec.season}&episode={spec.episode}"
        )
    return f"{base}/v1/play?id={spec.id}&type=movie"


def run_offline(args: argparse.Namespace) -> dict:
    """Analyze an explicit --vtt + --audio pair (e.g. vixsrc embedded VTT captured offline)."""
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    vtt_path = Path(args.vtt)
    audio_path = Path(args.audio)
    cues = parse_vtt(vtt_path.read_text(encoding="utf-8", errors="replace"))
    pcm = read_wav_mono16(str(audio_path))
    duration_ms = len(pcm) / SAMPLE_RATE * 1000.0
    activity, vad_used = vad_activity(pcm, args.vad)
    speech_segments = activity_to_segments(activity)
    res = analyze_alignment(
        cues, speech_segments, duration_ms, search_ms=args.search_ms,
        window_seconds=args.window_seconds,
    )
    rec = {
        "id": 0,
        "type": "offline",
        "season": 0,
        "episode": 0,
        "title": args.offline_title,
        "status": res["status"],
        "subtitle_source": "offline-vtt",
        "subtitle_host": "-",
        "subtitle_sha256": short_hash(str(vtt_path)),
        "audio_backend": "offline-wav",
        "audio_host": "-",
        "audio_sha256": short_hash(str(audio_path)),
        "analyzed_duration_s": round(duration_ms / 1000.0, 1),
        "vad": vad_used,
        "speech_fraction": round(activity.mean(), 3) if len(activity) else 0.0,
        "speech_segments": len(speech_segments),
        **{k: v for k, v in res.items() if k != "status"},
    }
    if args.label_offset_ms is not None:
        rec.update(calibration_fields(rec.get("gate_estimate", "insufficient"), rec.get("offset_ms"), args.label_offset_ms))
    rewrite_out = getattr(args, "rewrite_out", "")
    if rewrite_out and rec.get("status") == "measured" and res.get("offset_ms") is not None and res.get("slope_ms_per_min") is not None:
        import vtt_transform as vt

        # Affine rewrite uses the fitted intercept at t=0 (global offset is the average lag;
        # when slope is non-zero the two differ by slope * midpoint_time).
        offset_ms = float(res.get("affine_intercept_ms") if res.get("affine_intercept_ms") is not None else res["offset_ms"])
        slope_factor = 1.0 + float(res["slope_ms_per_min"]) / 60000.0
        out_text, n_in, n_out = vt.rewrite_vtt(
            vtt_path.read_text(encoding="utf-8", errors="replace"),
            offset_ms=offset_ms,
            slope=slope_factor,
            max_line_chars=int(getattr(args, "rewrite_wrap", 42) or 42),
        )
        out_path = Path(rewrite_out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(out_text, encoding="utf-8", newline="\n")
        rec["rewrite"] = {
            "offset_ms": offset_ms,
            "slope_factor": round(slope_factor, 8),
            "cues_in": n_in,
            "cues_out": n_out,
            "output_sha256": short_hash(out_text),
        }
    summary = {
        "generated_utc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "engine": "offline",
        "canary_total": 1,
        "measured": 1 if rec["status"] == "measured" else 0,
        "gate_counts": {rec.get("gate_estimate", "insufficient"): 1},
        "estimated_gate_fail_rate": None,
        "max_seconds": 0,
        "search_ms": args.search_ms,
        "window_seconds": args.window_seconds,
        "vad_requested": args.vad,
        "backends": ["offline"],
        "calibration_counts": {
            "labelled": 1 if args.label_offset_ms is not None else 0,
            "false_pass": 1 if rec.get("false_pass") else 0,
            "false_reject": 1 if rec.get("false_reject") else 0,
        },
    }
    (out_dir / "baseline.json").write_text(json.dumps({"summary": summary, "records": [rec]}, indent=2), encoding="utf-8")
    print(json.dumps({"summary": summary, "record": rec}, indent=2))
    return {"summary": summary, "records": [rec]}


def run(args: argparse.Namespace) -> dict:
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    tracks_dir = out_dir / "tracks"
    tracks_dir.mkdir(exist_ok=True)
    specs = load_canary(Path(args.canary))
    if args.only:
        ids = {int(x) for x in args.only.split(",") if x.strip()}
        specs = [s for s in specs if s.id in ids]
    allowed_backends = [b.strip() for b in args.backends.split(",") if b.strip()]
    import imageio_ffmpeg

    ffmpeg_exe = imageio_ffmpeg.get_ffmpeg_exe()
    records: list[dict] = []
    for spec in specs:
        rec: dict = {
            "id": spec.id,
            "type": spec.type,
            "season": spec.season,
            "episode": spec.episode,
            "title": spec.title,
            "status": "start",
        }
        try:
            play_raw = _http_get(play_url(args.engine, spec), timeout=25)
            play = json.loads(play_raw)
        except Exception as e:
            rec["status"] = "engine_error"
            rec["error"] = str(e)[:200]
            records.append(rec)
            print(f"[{spec.id}] engine error: {rec['error']}")
            continue
        sub = pick_subtitle(play)
        if not sub or not sub.get("url"):
            rec["status"] = "no_subtitle"
            records.append(rec)
            print(f"[{spec.id}] no subtitle")
            continue
        vtt_headers = {"User-Agent": UA}
        if sub.get("referer"):
            vtt_headers["Referer"] = sub["referer"]
            p = urllib.parse.urlparse(sub["referer"])
            if p.scheme and p.netloc:
                vtt_headers["Origin"] = f"{p.scheme}://{p.netloc}"
        try:
            vtt_bytes = _http_get(sub["url"], headers=vtt_headers, timeout=25)
        except Exception as e:
            rec["status"] = "subtitle_error"
            rec["error"] = str(e)[:200]
            records.append(rec)
            print(f"[{spec.id}] subtitle error: {rec['error']}")
            continue
        vtt_path = tracks_dir / f"{spec.type}-{spec.id}-{spec.season}-{spec.episode}-en.vtt"
        vtt_path.write_bytes(vtt_bytes)
        cues = parse_vtt(vtt_bytes.decode("utf-8", "replace"))
        rec.update(
            {
                "subtitle_source": "vidrift-en",
                "subtitle_host": host_of(sub["url"]),
                "subtitle_sha256": short_hash(sub["url"]),
                "cues": len(cues),
            }
        )
        if len(cues) < 5:
            rec["status"] = "too_few_cues"
            records.append(rec)
            print(f"[{spec.id}] too few cues ({len(cues)})")
            continue
        candidates = [c for c in (play.get("candidates") or []) if c.get("url")]
        candidates = [c for c in candidates if (c.get("backend") or "") in allowed_backends]
        rec["candidates"] = [c.get("backend") for c in candidates]
        if not candidates:
            rec["status"] = "no_audio_candidate"
            records.append(rec)
            print(f"[{spec.id}] no audio candidate (allowed={allowed_backends})")
            continue
        audio_ok = False
        errs: list[str] = []
        for cand in candidates:
            backend = cand.get("backend") or "?"
            wav_path = os.path.join(tempfile.gettempdir(), f"ivriir_subsync_{spec.id}_{backend}.wav")
            try:
                timeout_s = max(60.0, (args.max_seconds if args.max_seconds > 0 else 600) * 0.6 + 45)
                ok, err = extract_audio(ffmpeg_exe, cand, wav_path, args.max_seconds, timeout_s)
                if not ok:
                    errs.append(f"{backend}: {err}")
                    print(f"[{spec.id}] audio {backend} failed: {err}")
                    continue
                pcm = read_wav_mono16(wav_path)
                if len(pcm) < SAMPLE_RATE:
                    errs.append(f"{backend}: audio too short")
                    continue
                duration_ms = len(pcm) / SAMPLE_RATE * 1000.0
                activity, vad_used = vad_activity(pcm, args.vad)
                speech_segments = activity_to_segments(activity)
                speech_sec = float(activity.mean()) * duration_ms / 1000.0 if len(activity) else 0.0
                res = analyze_alignment(
                    cues,
                    speech_segments,
                    duration_ms,
                    search_ms=args.search_ms,
                    window_seconds=args.window_seconds,
                )
                rec.update(
                    {
                        "status": res["status"],
                        "audio_backend": backend,
                        "audio_host": host_of(cand["url"]),
                        "audio_sha256": short_hash(cand["url"]),
                        "analyzed_duration_s": round(duration_ms / 1000.0, 1),
                        "max_seconds": args.max_seconds,
                        "vad": vad_used,
                        "speech_fraction": round(activity.mean(), 3) if len(activity) else 0.0,
                        "speech_seconds": round(speech_sec, 1),
                        "speech_segments": len(speech_segments),
                        **{k: v for k, v in res.items() if k not in ("status",)},
                    }
                )
                if spec.ground_truth_offset_ms is not None:
                    rec.update(
                        calibration_fields(
                            rec.get("gate_estimate", "insufficient"),
                            rec.get("offset_ms"),
                            spec.ground_truth_offset_ms,
                        )
                    )
                if spec.ground_truth_slope_ms_per_min is not None and res.get("slope_ms_per_min") is not None:
                    rec["ground_truth_slope_ms_per_min"] = spec.ground_truth_slope_ms_per_min
                    rec["slope_error_ms_per_min"] = round(
                        res["slope_ms_per_min"] - spec.ground_truth_slope_ms_per_min, 2
                    )
                audio_ok = True
                if not args.keep_audio:
                    try:
                        os.remove(wav_path)
                    except OSError:
                        pass
                print(
                    f"[{spec.id}] {spec.title or spec.type}: backend={backend} dur={rec['analyzed_duration_s']}s "
                    f"cues={len(cues)} offset={rec.get('offset_ms')}ms slope={rec.get('slope_ms_per_min')}ms/min "
                    f"res_p95={rec.get('residual_p95_ms')}ms gate={rec.get('gate_estimate')} "
                    f"matched={rec.get('matched_cue_ratio')} piecewise={rec.get('piecewise_suspected')}"
                )
                break
            except Exception as e:
                errs.append(f"{backend}: {e}")
                print(f"[{spec.id}] audio {backend} exception: {e}")
        if not audio_ok:
            rec["status"] = "no_audio"
            rec["error"] = "; ".join(errs)[:300]
        records.append(rec)

    measured = [r for r in records if r.get("status") == "measured"]
    gate_counts = {"pass": 0, "fail": 0, "insufficient": 0}
    for r in measured:
        g = r.get("gate_estimate") or "insufficient"
        gate_counts[g] = gate_counts.get(g, 0) + 1
    labelled = [r for r in records if "offset_error_ms" in r and r.get("gate_estimate") in ("pass", "fail")]
    calib = {
        "labelled": len(labelled),
        "false_pass": sum(1 for r in labelled if r.get("false_pass")),
        "false_reject": sum(1 for r in labelled if r.get("false_reject")),
    }
    summary = {
        "generated_utc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "engine": args.engine,
        "canary_total": len(specs),
        "measured": len(measured),
        "gate_counts": gate_counts,
        "estimated_gate_fail_rate": round(
            gate_counts["fail"] / len(measured), 3
        ) if measured else None,
        "calibration_counts": calib,
        "max_seconds": args.max_seconds,
        "search_ms": args.search_ms,
        "window_seconds": args.window_seconds,
        "vad_requested": args.vad,
        "backends": allowed_backends,
    }
    result = {"summary": summary, "records": records}
    (out_dir / "baseline.json").write_text(json.dumps(result, indent=2), encoding="utf-8")

    lines = [
        "# Subtitle-sync Phase 0 baseline",
        "",
        f"- Generated (UTC): {summary['generated_utc']}",
        f"- Engine: `{args.engine}`",
        f"- Canary titles: {summary['canary_total']}, measured audio+subtitle pairs: {summary['measured']}",
        f"- Clip limit per title: {args.max_seconds if args.max_seconds > 0 else 'full stream'} s; "
        f"search window: {args.search_ms} ms; VAD request: {args.vad}",
        f"- Gate estimate counts: pass={gate_counts['pass']}, fail={gate_counts['fail']}, "
        f"insufficient={gate_counts['insufficient']}"
        + (
            f"; estimated fail rate = {summary['estimated_gate_fail_rate']:.1%}"
            if summary["estimated_gate_fail_rate"] is not None
            else ""
        ),
        "",
        "> Offset sign: value to ADD to cue times (ms) to align to speech onset; negative = cues late.",
        "> This is a self-consistency estimate over local window lags, not human-labelled ground truth.",
        "",
        "| Title | Backend | Analyzed s | Cues | Speech % | Offset ms | Slope ms/min | Local res p95 ms | Max ms | Matched cues | Piecewise | Gate est | Status/Notes |",
        "|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---|---|---|",
    ]
    for r in records:
        notes = r.get("error") or ""
        if r.get("status") != "measured":
            lines.append(
                f"| {r.get('title') or r.get('id')} ({r['type']} {r['id']}) | - | - | {r.get('cues','-')} | - | - | - | - | - | - | - | - | {r.get('status')} {notes} |"
            )
            continue
        lines.append(
            "| {title} ({type} {id}) | {backend} | {dur} | {cues} | {sp:.1f} | {off} | {slope} | {p95} | {mx} | {matched:.2f} | {pw} | {gate} | {vad} |".format(
                title=r.get("title") or r["id"],
                type=r["type"],
                id=r["id"],
                backend=r.get("audio_backend", "-"),
                dur=r.get("analyzed_duration_s", "-"),
                cues=r.get("analyzed_cues", r.get("cues", 0)),
                sp=(r.get("speech_fraction") or 0.0) * 100,
                off=r.get("offset_ms", "-"),
                slope=r.get("slope_ms_per_min", "-"),
                p95=r.get("residual_p95_ms", "-"),
                mx=r.get("residual_max_ms", "-"),
                matched=r.get("matched_cue_ratio", 0.0) or 0.0,
                pw="yes" if r.get("piecewise_suspected") else "no",
                gate=r.get("gate_estimate", "-"),
                vad=r.get("vad", "-"),
            )
        )
    lines += [
        "",
        "## Notes",
        "",
        "- Embedded vixsrc tracks are not fetched automatically yet (device-minted, IP-bound token); use `--vtt`/offline files or a device-side mint hook in Phase 0/1.",
        "- `no_audio_candidate` means the live engine cache has no portable candidate for that title right now; `no_audio` means ffmpeg could not extract the candidate (dead origin / 5xx).",
        "- Gate estimate requires >=60% matched cue onsets and checks window residual p95 <=150 ms, max <=300 ms, and no piecewise jump; insufficient evidence fails closed.",
    ]
    (out_dir / "baseline.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(json.dumps(summary, indent=2))
    return result


def main(argv: Optional[list[str]] = None) -> int:
    ap = argparse.ArgumentParser(description="Phase 0 subtitle-sync baseline harness")
    ap.add_argument(
        "--canary",
        default=str(Path(__file__).with_name("canary.json")),
        help="canary JSON list",
    )
    ap.add_argument("--out", default="qa/runs/subtitle-sync-phase0")
    ap.add_argument("--engine", default=os.environ.get("IVRIIR_ENGINE_URL", DEFAULT_ENGINE))
    ap.add_argument("--backends", default="vidlink,cinesrc,vidfast-direct,vixsrc-direct")
    ap.add_argument("--only", default="", help="comma-separated TMDB ids")
    ap.add_argument("--max-seconds", type=float, default=120.0)
    ap.add_argument("--search-ms", type=int, default=15000)
    ap.add_argument("--window-seconds", type=float, default=60.0)
    ap.add_argument("--vad", choices=("auto", "webrtc", "energy"), default="auto")
    ap.add_argument("--keep-audio", action="store_true")
    ap.add_argument("--vtt", default="", help="offline mode: VTT file path")
    ap.add_argument("--audio", default="", help="offline mode: 16kHz mono s16 WAV path")
    ap.add_argument("--offline-title", default="offline")
    ap.add_argument("--label-offset-ms", type=float, default=None)
    ap.add_argument("--rewrite-out", default="", help="offline mode: write corrected canonical VTT")
    ap.add_argument("--rewrite-wrap", type=int, default=42)
    args = ap.parse_args(argv)
    if args.vtt or args.audio:
        if not (args.vtt and args.audio):
            ap.error("--vtt and --audio must be provided together")
        run_offline(args)
    else:
        run(args)
    return 0


if __name__ == "__main__":
    sys.exit(main())
