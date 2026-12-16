"""Unit tests for Phase 2 segmented-DP structural repair and robust gating."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import baseline as base  # noqa: E402
import structural as st  # noqa: E402
import vtt_transform as vt  # noqa: E402


def _windows(offsets, start_s=30.0, step_s=30.0):
    return [
        {"center_s": start_s + i * step_s, "offset_ms": float(off), "score": 0.9, "cues": 15}
        for i, off in enumerate(offsets)
    ]


def test_dp_splits_step_function_and_passes_with_improvement():
    ws = _windows([100.0] * 12 + [800.0] * 12)
    single = base.fit_windows(ws)
    assert base.fit_windows(ws)["residual_p95_ms"] >= 0  # sanity
    segs = st.segment_dp(ws, split_penalty_ms2=150000.0)
    assert len(segs) == 2, segs
    assert abs(segs[0]["offset_ms"] - 100.0) <= 5.0
    assert abs(segs[1]["offset_ms"] - 800.0) <= 5.0
    ev = st.evaluate_segments(ws, segs, single_fit=single)
    assert ev["gate"] == "pass", ev
    assert ev["inlier_p95_ms"] <= 5.0
    assert ev["outlier_windows"] == 0
    assert ev["improvement_ratio"] >= 0.8


def test_dp_does_not_split_stable_windows():
    ws = _windows([100.0 + (i % 3 - 1) * 5.0 for i in range(24)])
    single = base.fit_windows(ws)
    segs = st.segment_dp(ws, split_penalty_ms2=150000.0)
    assert len(segs) == 1, segs
    ev = st.evaluate_segments(ws, segs, single_fit=single)
    assert ev["gate"] == "fail" and "no_structural_split" in ev["reason"]


def test_dp_rejects_random_scatter():
    vals = [100, -400, 250, 600, -250, 50, 350, -150, 500, -300, 0, 450, -350, 200, 100, -500, 300]
    ws = _windows(vals)
    single = base.fit_windows(ws)
    segs = st.segment_dp(ws, split_penalty_ms2=150000.0)
    ev = st.evaluate_segments(ws, segs, single_fit=single)
    assert ev["gate"] == "fail", ev


def test_dp_isolated_outlier_is_bounded_cost_and_gate_ratio_guard():
    ws = _windows([100.0] * 23 + [1500.0])
    segs = st.segment_dp(ws, split_penalty_ms2=150000.0)
    # No structural split should be worth it; outlier remains in the single segment.
    assert len(segs) == 1
    s = segs[0]
    assert s["outlier_count"] == 1 and s["inlier_count"] == 23
    single = base.fit_windows(ws, max_outlier_ratio=0.15)
    ev = st.evaluate_segments(ws, segs, single_fit=single)
    assert ev["gate"] == "fail"
    assert ev["outlier_ratio"] <= 0.15


def test_apply_segment_rewrite_uses_break_boundary_and_affine_slope():
    ws = _windows([100.0] * 12 + [800.0] * 12)
    segs = st.segment_dp(ws, split_penalty_ms2=150000.0)
    vtt = "WEBVTT\n\n00:00.000 --> 00:02.000\nfirst\n\n00:06:20.000 --> 00:06:22.000\nsecond\n"
    out, n_in, n_out = st.apply_segment_rewrite(vtt, segs, max_line_chars=42)
    assert n_in == 2 and n_out == 2
    cues = vt.parse_vtt_full(out)
    assert cues[0].start_ms == 100 and cues[0].end_ms == 2100
    assert cues[1].start_ms == 380000 + 800 and cues[1].end_ms == 382000 + 800
    assert "first" in cues[0].text and "second" in cues[1].text


def test_robust_fit_slope_and_outlier_ratio_fields_in_gate():
    ws = _windows([100.0 + 10.0 * i for i in range(20)])
    fit = base.fit_windows(ws)
    assert abs(fit["slope_ms_per_min"] - (10.0 / 0.5)) <= 5.0  # 10ms per 30s = 20ms/min
    assert fit["outlier_count"] == 0
    assert fit["all_windows_p95_ms"] <= 1.0
