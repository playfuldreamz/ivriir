#!/usr/bin/env python3
"""Phase 2 structural subtitle repair: segmented DP with split penalty.

Fits a piecewise (constant or affine) offset model over verified local alignment windows,
allowing coherent step/slope breaks (ad breaks, alternate cuts, local edits) while keeping
isolated alias windows as bounded-cost outliers. A structural result only passes the gate if
it is materially better than the single affine model (min p95 improvement), has low residual
and a bounded outlier ratio, so short/noisy windows cannot overfit into a false pass.

Offline-only research/QA tooling: no engine serving or re-hosting; signed URLs are never
handled; all artifacts stay under gitignored qa/runs paths.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from types import SimpleNamespace
from typing import Any

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import baseline as base  # noqa: E402
import vtt_transform as vt  # noqa: E402

DEFAULT_OUTLIER_CAP_MS = 300.0
DEFAULT_MAX_OUTLIER_RATIO = 0.15
DEFAULT_SPLIT_PENALTY_MS2 = 150000.0
DEFAULT_MIN_SEG_WINDOWS = 6
DEFAULT_MIN_SEG_SECONDS = 240.0
DEFAULT_MIN_SLOPE_WINDOWS = 8
DEFAULT_MIN_SLOPE_SPAN_S = 480.0
DEFAULT_MIN_P95_IMPROVEMENT = 0.25
DEFAULT_MAX_SEGMENTS = 8
PASS_P95_MS = 150.0
PASS_MAX_MS = 300.0


def _robust_fit_arrays(
    xs: np.ndarray,
    ys: np.ndarray,
    affine: bool,
    outlier_cap_ms: float,
) -> tuple[float, float, np.ndarray, np.ndarray]:
    """Theil-Sen/median seed + iterative residual trimming; returns (intercept, slope, mask, residuals)."""
    n = len(xs)
    if n == 0:
        return 0.0, 0.0, np.zeros(0, dtype=bool), np.zeros(0)
    if not affine:
        slope = 0.0
        intercept = float(np.median(ys))
    else:
        intercept, slope = base._theil_sen_fit(xs, ys)
    mask = np.ones(n, dtype=bool)
    min_keep = (4 if affine else 3) if n >= (4 if affine else 3) else n
    while int(mask.sum()) > min_keep:
        idx = np.where(mask)[0]
        if affine:
            intercept, slope = base._theil_sen_fit(xs[idx], ys[idx])
        else:
            slope = 0.0
            intercept = float(np.median(ys[idx]))
        res = np.abs(ys[idx] - (intercept + slope * xs[idx]))
        worst = int(np.argmax(res))
        if float(res[worst]) <= outlier_cap_ms:
            break
        mask[idx[worst]] = False
    idx = np.where(mask)[0]
    if affine and len(idx) >= 2:
        intercept, slope = base._theil_sen_fit(xs[idx], ys[idx])
    elif not affine:
        slope = 0.0
        intercept = float(np.median(ys[idx]))
    else:
        slope = 0.0
        intercept = float(np.median(ys[idx]))
    residuals = np.abs(ys - (intercept + slope * xs))
    return float(intercept), float(slope), mask, residuals


def _fast_fit_arrays(
    xs: np.ndarray,
    ys: np.ndarray,
    affine: bool,
    outlier_cap_ms: float,
) -> tuple[float, float, np.ndarray, np.ndarray]:
    """Approximate OLS/median seed + a few trimming passes for DP cost precomputation."""
    n = len(xs)
    if n == 0:
        return 0.0, 0.0, np.zeros(0, dtype=bool), np.zeros(0)
    mask = np.ones(n, dtype=bool)
    slope = 0.0
    if not affine:
        min_keep = 3 if n >= 3 else n
        while int(mask.sum()) > min_keep:
            idx = np.where(mask)[0]
            med = float(np.median(ys[idx]))
            res = np.abs(ys[idx] - med)
            worst = int(np.argmax(res))
            if float(res[worst]) <= outlier_cap_ms:
                break
            mask[idx[worst]] = False
        intercept = float(np.median(ys[mask]))
        residuals = np.abs(ys - intercept)
        return intercept, 0.0, mask, residuals
    min_keep = 4 if n >= 4 else n
    intercept = float(np.median(ys))
    for _ in range(4):
        idx = np.where(mask)[0]
        if len(idx) >= 2:
            x = xs[idx]
            y = ys[idx]
            xm = float(x.mean())
            ym = float(y.mean())
            den = float(((x - xm) ** 2).sum())
            slope = float(((x - xm) * (y - ym)).sum() / den) if den > 1e-9 else 0.0
            intercept = float(ym - slope * xm)
        residuals = np.abs(ys - (intercept + slope * xs))
        if int(mask.sum()) <= min_keep:
            break
        idxm = np.where(mask)[0]
        worst = int(idxm[int(np.argmax(residuals[idxm]))])
        if float(residuals[worst]) <= outlier_cap_ms:
            break
        mask[worst] = False
    idx = np.where(mask)[0]
    if len(idx) >= 2:
        x = xs[idx]
        y = ys[idx]
        xm = float(x.mean())
        ym = float(y.mean())
        den = float(((x - xm) ** 2).sum())
        slope = float(((x - xm) * (y - ym)).sum() / den) if den > 1e-9 else 0.0
        intercept = float(ym - slope * xm)
    residuals = np.abs(ys - (intercept + slope * xs))
    return float(intercept), float(slope), mask, residuals


def segment_fit(
    windows: list[dict[str, Any]],
    outlier_cap_ms: float = DEFAULT_OUTLIER_CAP_MS,
    allow_slope: bool = True,
    min_slope_windows: int = DEFAULT_MIN_SLOPE_WINDOWS,
    min_slope_span_s: float = DEFAULT_MIN_SLOPE_SPAN_S,
    fast: bool = False,
) -> dict[str, Any]:
    """Robust constant/affine fit for a contiguous window segment."""
    n = len(windows)
    xs = np.array([w["center_s"] / 60.0 for w in windows], dtype=np.float64)
    ys = np.array([float(w["offset_ms"]) for w in windows], dtype=np.float64)
    span_s = (windows[-1]["center_s"] - windows[0]["center_s"]) if n >= 2 else 0.0
    affine = bool(allow_slope and n >= min_slope_windows and span_s >= min_slope_span_s)
    if fast:
        intercept, slope, mask, res = _fast_fit_arrays(xs, ys, affine, outlier_cap_ms)
    else:
        intercept, slope, mask, res = _robust_fit_arrays(xs, ys, affine, outlier_cap_ms)
    idx = np.where(mask)[0]
    inlier_res = res[idx]
    outliers = []
    for i in np.where(~mask)[0]:
        outliers.append(
            {
                "center_s": windows[int(i)]["center_s"],
                "offset_ms": windows[int(i)]["offset_ms"],
                "residual_ms": round(float(res[int(i)]), 1),
            }
        )
    p95 = float(np.percentile(inlier_res, 95)) if len(inlier_res) else 0.0
    rmax = float(inlier_res.max()) if len(inlier_res) else 0.0
    outlier_cost = len(outliers) * (float(outlier_cap_ms) ** 2)
    cost = float(np.sum(inlier_res ** 2)) + outlier_cost
    return {
        "start_s": windows[0]["center_s"],
        "end_s": windows[-1]["center_s"],
        "window_count": n,
        "inlier_count": int(mask.sum()),
        "outlier_count": len(outliers),
        "offset_ms": round(intercept, 1),
        "slope_ms_per_min": round(slope, 2),
        "affine": affine,
        "residual_p95_ms": round(p95, 1),
        "residual_max_ms": round(rmax, 1),
        "cost": cost,
        "outliers": outliers,
        "_inlier_residuals": [float(v) for v in inlier_res],
    }


def segment_dp(
    windows: list[dict[str, Any]],
    split_penalty_ms2: float = DEFAULT_SPLIT_PENALTY_MS2,
    min_segment_windows: int = DEFAULT_MIN_SEG_WINDOWS,
    min_segment_seconds: float = DEFAULT_MIN_SEG_SECONDS,
    outlier_cap_ms: float = DEFAULT_OUTLIER_CAP_MS,
    allow_segment_slope: bool = True,
    min_slope_windows: int = DEFAULT_MIN_SLOPE_WINDOWS,
    min_slope_span_s: float = DEFAULT_MIN_SLOPE_SPAN_S,
    max_segments: int = DEFAULT_MAX_SEGMENTS,
) -> list[dict[str, Any]]:
    """Dynamic-programming segmentation minimizing robust fit cost + split penalty per break."""
    ws = sorted(windows, key=lambda w: w["center_s"])
    n = len(ws)
    if n == 0:
        return []
    if n < min_segment_windows * 2 or max_segments <= 1:
        return [
            segment_fit(
                ws,
                outlier_cap_ms=outlier_cap_ms,
                allow_slope=allow_segment_slope,
                min_slope_windows=min_slope_windows,
                min_slope_span_s=min_slope_span_s,
            )
        ]
    fits: dict[tuple[int, int], dict[str, Any]] = {}
    for i in range(n):
        for j in range(i + min_segment_windows - 1, n):
            span_s = ws[j]["center_s"] - ws[i]["center_s"]
            if span_s < min_segment_seconds and not (i == 0 and j == n - 1):
                continue
            fits[(i, j)] = segment_fit(
                ws[i : j + 1],
                outlier_cap_ms=outlier_cap_ms,
                allow_slope=allow_segment_slope,
                min_slope_windows=min_slope_windows,
                min_slope_span_s=min_slope_span_s,
                fast=True,
            )
    if (0, n - 1) in fits:
        # Always allow the single-segment baseline as a candidate.
        pass
    INF = 1e30
    dp = [[INF] * (n + 1) for _ in range(max_segments + 1)]
    prev: list[list[int | None]] = [[None] * (n + 1) for _ in range(max_segments + 1)]
    dp[0][0] = 0.0
    for k in range(1, max_segments + 1):
        for j in range(1, n + 1):
            for i in range(0, j - min_segment_windows + 1):
                if dp[k - 1][i] >= INF or (i, j - 1) not in fits:
                    continue
                if i > 0 and i < min_segment_windows:
                    continue
                cost = dp[k - 1][i] + fits[(i, j - 1)]["cost"] + (split_penalty_ms2 if i > 0 else 0.0)
                if cost < dp[k][j]:
                    dp[k][j] = cost
                    prev[k][j] = i
    best_k = None
    best_cost = INF
    for k in range(1, max_segments + 1):
        if dp[k][n] < best_cost:
            best_cost = dp[k][n]
            best_k = k
    if best_k is None or prev[best_k][n] is None:
        return [
            segment_fit(
                ws,
                outlier_cap_ms=outlier_cap_ms,
                allow_slope=allow_segment_slope,
                min_slope_windows=min_slope_windows,
                min_slope_span_s=min_slope_span_s,
            )
        ]
    spans: list[tuple[int, int]] = []
    j = n
    k = best_k
    while j > 0:
        i = prev[k][j]
        if i is None:
            break
        spans.append((int(i), j - 1))
        j = i
        k -= 1
    spans.reverse()
    # Refit the selected segments with robust Theil-Sen (only a handful of fits).
    return [
        segment_fit(
            ws[i : j + 1],
            outlier_cap_ms=outlier_cap_ms,
            allow_slope=allow_segment_slope,
            min_slope_windows=min_slope_windows,
            min_slope_span_s=min_slope_span_s,
            fast=False,
        )
        for i, j in spans
    ]


def _public_segment(seg: dict[str, Any]) -> dict[str, Any]:
    return {k: v for k, v in seg.items() if not k.startswith("_")}


def evaluate_segments(
    windows: list[dict[str, Any]],
    segments: list[dict[str, Any]],
    single_fit: dict[str, Any] | None = None,
    min_p95_improvement: float = DEFAULT_MIN_P95_IMPROVEMENT,
    max_outlier_ratio: float = DEFAULT_MAX_OUTLIER_RATIO,
    pass_p95: float = PASS_P95_MS,
    pass_max: float = PASS_MAX_MS,
) -> dict[str, Any]:
    """Gate a segmented model: residual, outlier ratio and required improvement over single fit."""
    n = len(windows)
    inlier_res: list[float] = []
    outliers = 0
    for seg in segments:
        inlier_res.extend(seg.get("_inlier_residuals", []))
        outliers += int(seg.get("outlier_count", 0))
    inlier_count = len(inlier_res)
    outlier_ratio = outliers / n if n else 0.0
    p95 = float(np.percentile(inlier_res, 95)) if inlier_res else 0.0
    rmax = float(max(inlier_res)) if inlier_res else 0.0
    single_p95 = None
    if single_fit is not None:
        v = single_fit.get("all_windows_p95_ms")
        if v is None:
            v = single_fit.get("residual_p95_ms")
        single_p95 = float(v) if v is not None else None
    improvement = None
    if single_p95 is not None and single_p95 > 1e-9:
        improvement = 1.0 - (p95 / single_p95)
    reasons: list[str] = []
    if n < 2:
        reasons.append("too_few_windows")
    if len(segments) < 2:
        reasons.append("no_structural_split")
    if inlier_count < 2:
        reasons.append("too_few_inliers")
    if outlier_ratio > max_outlier_ratio:
        reasons.append(f"outlier_ratio:{outlier_ratio:.3f}>{max_outlier_ratio:.2f}")
    if p95 > pass_p95:
        reasons.append(f"p95:{p95:.1f}>{pass_p95:.0f}")
    if rmax > pass_max:
        reasons.append(f"max:{rmax:.1f}>{pass_max:.0f}")
    for idx, seg in enumerate(segments):
        sp95 = seg.get("residual_p95_ms")
        smax = seg.get("residual_max_ms")
        if sp95 is not None and float(sp95) > pass_p95:
            reasons.append(f"segment_{idx}_p95:{float(sp95):.1f}>{pass_p95:.0f}")
        if smax is not None and float(smax) > pass_max:
            reasons.append(f"segment_{idx}_max:{float(smax):.1f}>{pass_max:.0f}")
    if single_fit is not None and single_p95 is not None and len(segments) >= 2:
        if improvement is None or improvement < min_p95_improvement:
            reasons.append(
                f"improvement:{improvement if improvement is not None else 0:.2f}<{min_p95_improvement:.2f}"
            )
    gate = "pass" if not reasons else "fail"
    return {
        "gate": gate,
        "reason": "pass" if gate == "pass" else ";".join(reasons),
        "windows": n,
        "inlier_windows": inlier_count,
        "outlier_windows": outliers,
        "outlier_ratio": round(outlier_ratio, 3),
        "inlier_p95_ms": round(p95, 1),
        "inlier_max_ms": round(rmax, 1),
        "split_count": max(0, len(segments) - 1),
        "single_fit_p95_ms": None if single_p95 is None else round(single_p95, 1),
        "improvement_ratio": None if improvement is None else round(improvement, 3),
        "segments": [_public_segment(s) for s in segments],
    }


def _select_segment(t_s: float, segments: list[dict[str, Any]], boundaries: list[float]) -> dict[str, Any]:
    idx = 0
    while idx < len(boundaries) and t_s >= boundaries[idx]:
        idx += 1
    return segments[min(idx, len(segments) - 1)]


def apply_segment_rewrite(
    vtt_text: str,
    segments: list[dict[str, Any]],
    max_line_chars: int = 42,
    max_cue_start_ms: float | None = None,
) -> tuple[str, int, int]:
    """Rewrite cues through per-segment affine maps t' = t*(1+slope/60000) + intercept_ms."""
    usable = sorted([s for s in segments if s.get("window_count", 0) > 0], key=lambda s: s["start_s"])
    if not usable:
        raise ValueError("no usable segments")
    boundaries: list[float] = []
    for a, b in zip(usable, usable[1:]):
        boundaries.append((float(a["end_s"]) + float(b["start_s"])) / 2.0)
    cues = vt.parse_vtt_full(vtt_text)
    if max_cue_start_ms is not None:
        cues = [c for c in cues if c.start_ms < max_cue_start_ms]
    n_in = len(cues)
    out: list[vt.VttCue] = []
    for c in cues:
        t_s = c.start_ms / 1000.0
        seg = _select_segment(t_s, usable, boundaries)
        slope = float(seg.get("slope_ms_per_min") or 0.0)
        intercept = float(seg.get("offset_ms") or 0.0)
        factor = 1.0 + slope / 60000.0
        s = max(0, int(round(c.start_ms * factor + intercept)))
        e = max(0, int(round(c.end_ms * factor + intercept)))
        if e <= s:
            continue
        body = vt.canonical_text(c.text, max_line_chars)
        out.append(vt.VttCue(s, e, body))
    return vt.emit_vtt(out), n_in, len(out)


def analyze_structural_from_record(
    rec: dict[str, Any],
    **dp_kwargs: Any,
) -> dict[str, Any]:
    """Run verified-window partition + structural DP + gate from a baseline record."""
    all_windows = rec.get("local_window_offsets") or []
    verified, _unverified = base.partition_windows(all_windows, min_window_score=0.5, min_window_cues=4)
    segments = segment_dp(verified, **dp_kwargs)
    return evaluate_segments(verified, segments, single_fit=rec)


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="Phase 2 segmented-DP structural subtitle repair (offline)")
    ap.add_argument("--vtt", required=True)
    ap.add_argument("--audio", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--title", default="offline")
    ap.add_argument("--vad", choices=("auto", "webrtc", "energy"), default="auto")
    ap.add_argument("--search-ms", type=int, default=15000)
    ap.add_argument("--window-seconds", type=float, default=60.0)
    ap.add_argument("--rewrite-out", default="")
    ap.add_argument("--wrap", type=int, default=42)
    args = ap.parse_args(argv)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    ns = SimpleNamespace(
        out=str(out_dir / "analysis"),
        vtt=args.vtt,
        audio=args.audio,
        offline_title=args.title,
        vad=args.vad,
        search_ms=args.search_ms,
        window_seconds=args.window_seconds,
        label_offset_ms=None,
        rewrite_out="",
        rewrite_wrap=42,
    )
    res = base.run_offline(ns)
    rec = res["records"][0]
    structural = analyze_structural_from_record(rec)
    out: dict[str, Any] = {
        "title": args.title,
        "vtt": args.vtt,
        "single": {
            k: rec.get(k)
            for k in (
                "status",
                "offset_ms",
                "affine_intercept_ms",
                "slope_ms_per_min",
                "residual_p95_ms",
                "residual_max_ms",
                "all_windows_p95_ms",
                "matched_cue_ratio",
                "gate_estimate",
                "piecewise_suspected",
                "verified_windows",
                "robust_outliers",
            )
        },
        "structural": structural,
        "rewrite": None,
    }
    if args.rewrite_out and structural["gate"] == "pass":
        text = Path(args.vtt).read_text(encoding="utf-8", errors="replace")
        out_text, n_in, n_out = apply_segment_rewrite(text, structural["segments"], max_line_chars=args.wrap)
        rp = Path(args.rewrite_out)
        rp.parent.mkdir(parents=True, exist_ok=True)
        rp.write_text(out_text, encoding="utf-8", newline="\n")
        out["rewrite"] = {
            "file": rp.name,
            "cues_in": n_in,
            "cues_out": n_out,
            "sha256": base.short_hash(out_text),
        }
    (out_dir / "structural.json").write_text(json.dumps(out, indent=2), encoding="utf-8")
    print(json.dumps(out, indent=2))
    return 0 if structural["gate"] == "pass" else 1


if __name__ == "__main__":
    sys.exit(main())
