"""Unit tests for the offline fail-closed subtitle artifact gate."""
import json
import sys
import wave
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parent))
import artifact as art  # noqa: E402
import baseline as base  # noqa: E402


def _make_wav(tmp_path: Path) -> Path:
    sr = base.SAMPLE_RATE
    dur = 30.0
    n = int(sr * dur)
    x = np.zeros(n, dtype=np.float64)
    rng = np.random.default_rng(23)
    for i in range(13):
        t0 = 1.0 + 2.0 * i
        i0 = int(t0 * sr)
        i1 = i0 + int(0.4 * sr)
        x[i0:i1] = rng.normal(0, 3000, i1 - i0)
    wav = tmp_path / "audio.wav"
    with wave.open(str(wav), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(sr)
        w.writeframes(np.clip(x, -32768, 32767).astype("<i2").tobytes())
    return wav


def _vtt(path: Path, cues: list[tuple[float, float, str]]) -> Path:
    lines = ["WEBVTT", ""]
    for s, e, text in cues:
        lines += [f"00:00:{s:06.3f} --> 00:00:{e:06.3f}", text, ""]
    path.write_text("\n".join(lines), encoding="utf-8")
    return path


def test_artifact_pass_writes_verified_corrected_vtt(tmp_path: Path):
    wav = _make_wav(tmp_path)
    cues = [(1.0 + 2.0 * i + 0.4, 1.4 + 2.0 * i + 0.4, f"line {i}") for i in range(13)]
    vtt = _vtt(tmp_path / "in.vtt", cues)
    m = art.build_artifact(vtt, wav, tmp_path / "art", title="synth", vad="energy", window_seconds=10.0)
    assert m["decision"] == "pass" and m["reason"] == "gate_pass_verified", m
    assert m["analysis"]["gate_estimate"] == "pass"
    assert m["verification"]["gate_estimate"] == "pass"
    assert m["rewrite"]["cues_in"] == 13 and m["rewrite"]["cues_out"] == 13
    out = tmp_path / "art" / "corrected.vtt"
    assert out.exists() and "WEBVTT" in out.read_text(encoding="utf-8")
    assert m["artifact"]["sha256"] == art._sha256_file(out)
    saved = json.loads((tmp_path / "art" / "manifest.json").read_text(encoding="utf-8"))
    assert saved["decision"] == "pass"
    assert "http://" not in json.dumps(saved) and "https://" not in json.dumps(saved)


def test_artifact_reject_fail_closed_removes_candidate(tmp_path: Path):
    wav = _make_wav(tmp_path)
    # All cues clumped at the very start; speech continues to 26s -> low matched ratio.
    cues = [(0.2 + 0.1 * i, 0.25 + 0.1 * i, f"noise {i}") for i in range(13)]
    vtt = _vtt(tmp_path / "bad.vtt", cues)
    m = art.build_artifact(vtt, wav, tmp_path / "bad_art", title="bad", vad="energy", window_seconds=10.0)
    assert m["decision"] == "rejected", m
    assert m["reason"] != "gate_pass_verified"
    assert m["artifact"] is None
    assert not (tmp_path / "bad_art" / "corrected.vtt").exists()
    assert not (tmp_path / "bad_art" / "candidate.vtt").exists()
    assert (tmp_path / "bad_art" / "manifest.json").exists()


def test_artifact_cli_exit_codes(tmp_path: Path):
    wav = _make_wav(tmp_path)
    good = _vtt(tmp_path / "g.vtt", [(1.0 + 2.0 * i + 0.4, 1.4 + 2.0 * i + 0.4, f"xo {i}") for i in range(13)])
    bad = _vtt(tmp_path / "b.vtt", [(0.2 + 0.1 * i, 0.25 + 0.1 * i, f"zz {i}") for i in range(13)])
    rc_good = art.main(["--vtt", str(good), "--audio", str(wav), "--out", str(tmp_path / "o1"),
                        "--vad", "energy", "--window-seconds", "10"])
    rc_bad = art.main(["--vtt", str(bad), "--audio", str(wav), "--out", str(tmp_path / "o2"),
                       "--vad", "energy", "--window-seconds", "10"])
    assert rc_good == 0 and rc_bad == 1

def test_artifact_partial_audio_scopes_to_clip(tmp_path: Path):
    wav = _make_wav(tmp_path)  # 30 s
    cues = [(1.0 + 2.0 * i + 0.4, 1.4 + 2.0 * i + 0.4, f"line {i}") for i in range(13)]
    cues.append((40.0, 42.0, "late cue outside clip"))
    vtt = _vtt(tmp_path / "long.vtt", cues)
    m = art.build_artifact(vtt, wav, tmp_path / "clip_art", title="clip", vad="energy", window_seconds=10.0)
    assert m["scope"] == "clip" and m["decision"] == "pass", m
    assert m["rewrite"]["cues_in"] == 13 and m["rewrite"]["cues_out"] == 13
    out_text = (tmp_path / "clip_art" / "corrected.vtt").read_text(encoding="utf-8")
    assert "late cue outside clip" not in out_text
    assert "late cue outside clip" not in out_text and "00:00:40" not in out_text
