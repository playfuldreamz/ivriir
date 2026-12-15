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
