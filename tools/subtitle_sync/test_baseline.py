"""Unit tests for the Phase 0 subtitle-sync baseline harness."""
import math
import sys
import wave
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import baseline as base  # noqa: E402


def test_parse_vtt_formats_and_settings():
    text = (
        "\ufeffWEBVTT\n\n"
        "NOTE ignore me\n\n"
        "00:00:01.000 --> 00:00:02.500 align:start\nHello\n\n"
        "00:01:03.250 --> 00:01:04.000\nWorld\n\n"
        "12:34.500 --> 12:35.900\nMinute form\n"
    )
    cues = base.parse_vtt(text)
    assert [(c.start_ms, c.end_ms) for c in cues] == [
        (1000, 2500),
        (63250, 64000),
        (754500, 755900),
    ]


def _speech_segments(duration_s=300, start_s=1.0, step_s=2.0, len_s=0.9):
    segs = []
    t = start_s
    while t < duration_s:
        segs.append(base.Cue(int(t * 1000), int((t + len_s) * 1000)))
        t += step_s
    return segs


def test_offset_sign_and_constant_shift():
    speech = _speech_segments(300)
    # cues are 400ms LATE relative to speech -> offset to ADD is -400ms
    cues = [base.Cue(s.start_ms + 400, s.end_ms + 400) for s in speech]
    res = base.analyze_alignment(cues, speech, 300_000, search_ms=5000)
    assert res["status"] == "measured"
    assert abs(res["offset_ms"] - (-400)) <= 60, res
    assert res["gate_estimate"] == "pass", res
    assert res["piecewise_suspected"] is False


def test_offset_early_cue_positive():
    speech = _speech_segments(180)
    cues = [base.Cue(s.start_ms - 500, s.end_ms - 500) for s in speech]
    res = base.analyze_alignment(cues, speech, 180_000, search_ms=5000)
    assert abs(res["offset_ms"] - 500) <= 60, res
    assert res["gate_estimate"] == "pass", res


def test_slope_affine_drift():
    duration_s = 480
    speech = _speech_segments(duration_s, step_s=2.5)
    # cues late by an increasing amount: +0ms at t=0 -> +480ms at 8min = 60 ms/min
    cues = []
    for s in speech:
        drift = 60.0 * (s.start_ms / 60000.0)
        cues.append(base.Cue(int(s.start_ms + drift), int(s.end_ms + drift)))
    res = base.analyze_alignment(cues, speech, duration_s * 1000, search_ms=5000, window_seconds=60)
    assert res["local_windows"] >= 4, res
    assert abs(res["slope_ms_per_min"] - (-60.0)) <= 15.0, res


def test_piecewise_jump_detected():
    duration_s = 480
    speech = _speech_segments(duration_s, step_s=2.5)
    cues = []
    for s in speech:
        shift = 0 if s.start_ms < 240_000 else 600
        cues.append(base.Cue(s.start_ms + shift, s.end_ms + shift))
    res = base.analyze_alignment(cues, speech, duration_s * 1000, search_ms=5000, window_seconds=60)
    assert res["piecewise_suspected"] is True, res
    assert res["gate_estimate"] in ("fail", "insufficient"), res


def test_insufficient_when_cues_unmatched():
    # speech only in the first 10s; cues are irregular and all after speech has ended
    speech = [base.Cue(t, t + 900) for t in (1000, 3000, 5000, 7000, 9000)]
    cues = [base.Cue(t, t + 600) for t in (10500, 11800, 13050, 14700, 16200, 18500)]
    res = base.analyze_alignment(cues, speech, 30_000, search_ms=5000)
    assert res["gate_estimate"] in ("fail", "insufficient"), res
    assert res["matched_cue_ratio"] < 0.6, res


def test_energy_vad_synthetic(tmp_path: Path):
    sr = base.SAMPLE_RATE
    dur = 8.0
    n = int(sr * dur)
    x = np.zeros(n, dtype=np.float64)
    rng = np.random.default_rng(7)
    for t0 in (1.0, 3.0, 5.0, 7.0):
        i0 = int(t0 * sr)
        i1 = i0 + int(0.4 * sr)
        x[i0:i1] = rng.normal(0, 3000, i1 - i0)
    wav_path = tmp_path / "synthetic.wav"
    with wave.open(str(wav_path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes(np.clip(x, -32768, 32767).astype("<i2").tobytes())
    pcm = base.read_wav_mono16(str(wav_path))
    act = base.energy_vad(pcm)
    segs = base.activity_to_segments(act)
    assert len(segs) == 4, segs
    assert abs(segs[0].start_ms - 1000) <= 60
    assert abs(segs[2].start_ms - 5000) <= 60


def test_calibration_fields_false_pass_reject():
    ok = base.calibration_fields("pass", -95.0, -100.0)
    assert ok["offset_error_ms"] == 5.0
    assert ok["false_pass"] is False and ok["false_reject"] is False
    fp = base.calibration_fields("pass", -1400.0, 0.0)
    assert fp["false_pass"] is True and fp["false_reject"] is False
    fr = base.calibration_fields("insufficient", None, 0.0)
    assert fr == {}  # no offset estimate -> no calibration verdict
    assert base.calibration_fields("fail", -80.0, 0.0)["false_reject"] is True


def test_offline_analyze_via_wav_and_vtt(tmp_path: Path):
    import json
    sr = base.SAMPLE_RATE
    dur = 30.0
    n = int(sr * dur)
    x = np.zeros(n, dtype=np.float64)
    rng = np.random.default_rng(11)
    starts = [1.0 + 2.0 * i for i in range(13)]
    for t0 in starts:
        i0 = int(t0 * sr)
        i1 = i0 + int(0.4 * sr)
        x[i0:i1] = rng.normal(0, 3000, i1 - i0)
    wav = tmp_path / "a.wav"
    with wave.open(str(wav), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(sr)
        w.writeframes(np.clip(x, -32768, 32767).astype("<i2").tobytes())
    # cues 350ms late, enough windows: duration 30s -> analyze adapts windows to 2? use 60s? 30s yields window ~15s stride 7.5 -> 2 windows
    vtt = tmp_path / "s.vtt"
    lines = ["WEBVTT", ""]
    for i, t0 in enumerate(starts):
        s = t0 + 0.35
        e = s + 0.4
        lines += [f"00:00:{s:06.3f} --> 00:00:{e:06.3f}" if s < 60 else "", f"cue {i}", ""]
    vtt.write_text("\n".join(lines), encoding="utf-8")
    args = type("A", (), dict(
        out=str(tmp_path / "out"), vtt=str(vtt), audio=str(wav), offline_title="synthetic",
        vad="energy", search_ms=5000, window_seconds=10.0, label_offset_ms=-350.0,
    ))()
    res = base.run_offline(args)
    rec = res["records"][0]
    assert rec["status"] == "measured", rec
    assert abs(rec["offset_ms"] - (-350.0)) <= 80, rec
    assert rec["ground_truth_offset_ms"] == -350.0
    data = json.loads((tmp_path / "out" / "baseline.json").read_text(encoding="utf-8"))
    assert data["summary"]["calibration_counts"]["labelled"] == 1

def test_offline_rewrite_closes_loop(tmp_path: Path):
    sr = base.SAMPLE_RATE
    dur = 30.0
    n = int(sr * dur)
    x = np.zeros(n, dtype=np.float64)
    rng = np.random.default_rng(19)
    starts = [1.0 + 2.0 * i for i in range(13)]
    for t0 in starts:
        i0 = int(t0 * sr)
        i1 = i0 + int(0.4 * sr)
        x[i0:i1] = rng.normal(0, 3000, i1 - i0)
    wav = tmp_path / "a.wav"
    with wave.open(str(wav), "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(sr)
        w.writeframes(np.clip(x, -32768, 32767).astype("<i2").tobytes())
    vtt = tmp_path / "s.vtt"
    lines = ["WEBVTT", ""]
    for i, t0 in enumerate(starts):
        s = t0 + 0.45
        e = s + 0.4
        lines += [f"00:00:{s:06.3f} --> 00:00:{e:06.3f}", f"cue {i}", ""]
    vtt.write_text("\n".join(lines), encoding="utf-8")
    rewritten = tmp_path / "rewritten.vtt"
    args = type("A", (), dict(
        out=str(tmp_path / "out"), vtt=str(vtt), audio=str(wav), offline_title="synthetic",
        vad="energy", search_ms=5000, window_seconds=10.0, label_offset_ms=None,
        rewrite_out=str(rewritten), rewrite_wrap=42,
    ))()
    res = base.run_offline(args)
    rec = res["records"][0]
    assert rec["status"] == "measured", rec
    assert rec["rewrite"]["cues_in"] == 13 and rec["rewrite"]["cues_out"] == 13
    assert rewritten.exists() and "WEBVTT" in rewritten.read_text(encoding="utf-8")
    args2 = type("A", (), dict(
        out=str(tmp_path / "out2"), vtt=str(rewritten), audio=str(wav), offline_title="synthetic rewritten",
        vad="energy", search_ms=5000, window_seconds=10.0, label_offset_ms=None,
    ))()
    rec2 = base.run_offline(args2)["records"][0]
    assert rec2["status"] == "measured", rec2
    assert abs(rec2["offset_ms"]) <= abs(rec["offset_ms"]) + 30, (rec, rec2)
    assert abs(rec2["offset_ms"]) <= 100, rec2
    assert rec2["gate_estimate"] == "pass", rec2

def test_partition_windows_marks_low_score_and_few_cues_unverified():
    wins = [
        {"center_s": 30, "offset_ms": 100, "score": 0.8, "cues": 10},
        {"center_s": 60, "offset_ms": -1100, "score": 0.2, "cues": 10},
        {"center_s": 90, "offset_ms": 100, "score": 0.9, "cues": 3},
        {"center_s": 120, "offset_ms": 102, "score": 0.7, "cues": 8},
    ]
    ver, unver = base.partition_windows(wins, min_window_score=0.5, min_window_cues=4)
    assert len(ver) == 2 and len(unver) == 2
    assert unver[0]["reason"] == "low_score" and unver[0]["offset_ms"] == -1100
    assert unver[1]["reason"] == "few_cues"
    fit = base.fit_windows(ver)
    assert fit["piecewise_suspected"] is False
    assert fit["residual_max_ms"] <= 5.0


def test_fit_windows_piecewise_on_verified_jump():
    wins = [
        {"center_s": 30, "offset_ms": 100, "score": 0.9, "cues": 10},
        {"center_s": 60, "offset_ms": 100, "score": 0.9, "cues": 10},
        {"center_s": 90, "offset_ms": 700, "score": 0.9, "cues": 10},
    ]
    fit = base.fit_windows(wins)
    assert fit["piecewise_suspected"] is True
    assert fit["residual_max_ms"] > 150.0

def test_fit_windows_robust_trims_isolated_outlier_and_flags_ratio():
    wins = [
        {"center_s": 30, "offset_ms": 100, "score": 0.9, "cues": 10},
        {"center_s": 60, "offset_ms": 98, "score": 0.9, "cues": 10},
        {"center_s": 90, "offset_ms": 102, "score": 0.9, "cues": 10},
        {"center_s": 120, "offset_ms": 101, "score": 0.9, "cues": 10},
        {"center_s": 150, "offset_ms": 900, "score": 0.9, "cues": 10},
    ]
    fit = base.fit_windows(wins, outlier_cap_ms=300.0, max_outlier_ratio=0.15)
    assert fit["outlier_count"] == 1 and fit["inlier_count"] == 4
    assert abs(fit["outlier_ratio"] - 0.2) < 1e-9
    assert fit["outlier_ratio_exceeded"] is True
    assert fit["residual_max_ms"] <= 5.0
    assert fit["robust_outliers"][0]["offset_ms"] == 900


def test_fit_windows_robust_low_outlier_ratio_not_exceeded():
    wins = [{"center_s": 30 * i, "offset_ms": 100 + (0 if i < 19 else 900), "score": 0.9, "cues": 10} for i in range(20)]
    fit = base.fit_windows(wins, outlier_cap_ms=300.0, max_outlier_ratio=0.15)
    assert fit["outlier_count"] == 1
    assert abs(fit["outlier_ratio"] - 0.05) < 1e-9
    assert fit["outlier_ratio_exceeded"] is False

def test_stabilize_window_lags_avoids_isolated_alias_and_follows_persistent_shift():
    ws = []
    for i in range(3):
        ws.append({"center_s": 30 * (i + 1), "cues": 10, "peaks": [{"offset_ms": 100.0, "score": 1.0}]})
    # persistent structural step to +700
    for i in range(3):
        ws.append({"center_s": 30 * (i + 4), "cues": 10, "peaks": [{"offset_ms": 700.0, "score": 1.0}, {"offset_ms": 100.0, "score": 0.2}]})
    out = base.stabilize_window_lags(ws, jump_penalty_per_ms=0.0005)
    assert [w["offset_ms"] for w in out] == [100.0, 100.0, 100.0, 700.0, 700.0, 700.0]

    alias = [dict(w, peaks=[{"offset_ms": 1200.0, "score": 1.1}]) for w in ws[:3]]
    ws2 = [dict(w) for w in ws]
    ws2[1] = dict(ws2[1], peaks=[{"offset_ms": 1200.0, "score": 1.15}, {"offset_ms": 100.0, "score": 1.0}])
    out2 = base.stabilize_window_lags(ws2, jump_penalty_per_ms=0.0005)
    assert out2[1]["offset_ms"] == 100.0
    assert out2[1]["n_peaks"] == 2 and out2[1]["ambiguous"] is True

def test_piecewise_ignores_jump_across_unverified_gap():
    adj = [
        {"center_s": 30, "offset_ms": 100, "score": 0.9, "cues": 10},
        {"center_s": 60, "offset_ms": 102, "score": 0.9, "cues": 10},
        {"center_s": 90, "offset_ms": 104, "score": 0.9, "cues": 10},
        {"center_s": 120, "offset_ms": 500, "score": 0.9, "cues": 10},
    ]
    assert base.fit_windows(adj)["piecewise_suspected"] is True
    gap = [
        {"center_s": 30, "offset_ms": 100, "score": 0.9, "cues": 10},
        {"center_s": 60, "offset_ms": 102, "score": 0.9, "cues": 10},
        {"center_s": 600, "offset_ms": 500, "score": 0.9, "cues": 10},
    ]
    fit = base.fit_windows(gap, max_piecewise_gap_s=120.0)
    assert fit["piecewise_suspected"] is False
