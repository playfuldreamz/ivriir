"""Unit tests for the optional faster-whisper ASR cross-check (no model/audio needed)."""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import asr_crosscheck as ac  # noqa: E402
import vtt_transform as vt  # noqa: E402


def _words_seconds(start_s=1.0, step_s=1.0, count=10):
    return [{"start": start_s + i * step_s, "end": start_s + i * step_s + 0.5, "word": f" word{i}"} for i in range(count)]


def test_tokenize_strips_markup_sound_and_punctuation():
    assert ac.tokenize("<i>Welcome to our</i> killer reveal party,") == [
        "welcome", "to", "our", "killer", "reveal", "party",
    ]
    assert ac.tokenize("[door slams] (laughs) CHARLES: Hello!") == ["charles", "hello"]
    assert ac.tokenize("It's 42, fine.") == ["it's", "42", "fine"]


def test_tokens_from_asr_words_seconds_and_ms():
    toks = ac.tokens_from_asr_words([{"start": 1.0, "end": 1.5, "word": " Hello,"}, {"start_ms": 2000, "end_ms": 2100, "word": "world!"}])
    assert [(t["start_ms"], t["tok"]) for t in toks] == [(1000, "hello"), (2000, "world")]


def test_crosscheck_constant_early_offset():
    words = [{"start_ms": 1000 + i * 2000, "end_ms": 1500 + i * 2000, "word": f"w{i}"} for i in range(12)]
    cues = [vt.VttCue(850 + i * 2000, 1300 + i * 2000, f"w{i}") for i in range(12)]
    res = ac.crosscheck_cues_with_words(cues, words)
    assert res["cues"] == 12 and res["matched"] == 12 and res["skipped"] == 0
    assert abs(res["median_delta_ms"] - (-150.0)) <= 1.0
    assert abs(res["implied_correction_ms"] - 150.0) <= 1.0
    assert res["matched_ratio"] == 1.0


def test_crosscheck_negative_delta_means_cues_late():
    # speech word at 1000ms, cue starts 300ms later -> correction to add is -300ms
    words = [{"start_ms": 1000 + i * 2000, "end_ms": 1500 + i * 2000, "word": f"w{i}"} for i in range(8)]
    cues = [vt.VttCue(1300 + i * 2000, 1700 + i * 2000, f"w{i}") for i in range(8)]
    res = ac.crosscheck_cues_with_words(cues, words)
    assert abs(res["median_delta_ms"] - 300.0) <= 1.0
    assert abs(res["implied_correction_ms"] - (-300.0)) <= 1.0


def test_crosscheck_affine_drift_slope():
    words = []
    cues = []
    for i in range(60):
        t_s = 1.0 + i * 2.0
        t_ms = int(t_s * 1000)
        words.append({"start_ms": t_ms, "end_ms": t_ms + 500, "tok": f"w{i}"})
        t_min = t_ms / 60000.0
        correction = 100.0 + 60.0 * t_min  # cues early by 100ms + 60ms/min
        cues.append(vt.VttCue(int(t_ms - correction), int(t_ms - correction + 400), f"w{i}"))
    res = ac.crosscheck_cues_with_words(cues, words)
    assert res["matched"] == 60
    assert abs(res["implied_correction_ms"] - 160.0) <= 5.0  # median at mid runtime (~1 min)
    assert abs(res["implied_correction_slope_ms_per_min"] - 60.0) <= 1.0
    assert res["residual_p95_ms"] <= 5.0


def test_crosscheck_skips_sound_cues_and_matches_after_speaker_label():
    tokens = ac.tokens_from_asr_words([
        {"start_ms": 1000, "word": "Welcome"}, {"start_ms": 1200, "word": "home"},
        {"start_ms": 3000, "word": "Hello"}, {"start_ms": 3200, "word": "there"},
    ])
    cues = [
        vt.VttCue(900, 1800, "CHARLES: <i>Welcome home</i>"),
        vt.VttCue(2500, 3500, "[phone rings]"),
        vt.VttCue(2900, 3900, "Hello there"),
    ]
    res = ac.crosscheck_cues_with_words(cues, tokens)
    assert res["matched"] == 2 and res["skipped"] == 1
    assert res["_skipped"][0]["reason"] == "no_text_tokens"
    assert res["matched_ratio"] == 0.667


def test_compare_with_baseline_diff(tmp_path: Path):
    b = tmp_path / "baseline.json"
    b.write_text(json.dumps({"records": [{"offset_ms": 112.4, "slope_ms_per_min": -19.05, "gate_estimate": "pass"}]}), encoding="utf-8")
    summary = {"implied_correction_ms": 149.0, "implied_correction_slope_ms_per_min": -9.0}
    cmp = ac.compare_with_baseline(summary, str(b))
    assert cmp["offset_diff_ms"] == 36.6
    assert cmp["slope_diff_ms_per_min"] == 10.05
    assert cmp["baseline_gate"] == "pass"
    assert ac.compare_with_baseline(summary, str(tmp_path / "missing.json")) is None

def test_edition_assessment_verdict_thresholds():
    base = {
        "dialogue_cues": 10, "matched": 9, "tokens_total": 50, "matched_tokens_total": 40,
        "no_match_with_nearby_asr": 0,
    }
    assert ac.edition_assessment(base, 60.0, 150)["verdict"] == "match"
    assert ac.edition_assessment(base, 60.0, 150)["asr_words_per_min"] == 150.0
    mismatch = {**base, "matched": 1, "matched_tokens_total": 1, "no_match_with_nearby_asr": 8}
    assert ac.edition_assessment(mismatch)["verdict"] == "mismatch_suspected"
    sparse = {**base, "matched": 2, "matched_tokens_total": 2, "no_match_with_nearby_asr": 1}
    assert ac.edition_assessment(sparse)["verdict"] == "sparse_or_unverified"
    partial = {**base, "matched": 6, "matched_tokens_total": 25, "no_match_with_nearby_asr": 2}
    assert ac.edition_assessment(partial)["verdict"] == "partial"
    none = {"dialogue_cues": 0, "matched": 0, "tokens_total": 0, "matched_tokens_total": 0}
    assert ac.edition_assessment(none)["verdict"] == "no_dialogue_text"


def test_crosscheck_edition_fields_match_and_mismatch():
    words = ac.tokens_from_asr_words([
        {"start_ms": 1000, "word": "alpha"}, {"start_ms": 1200, "word": "beta"},
    ])
    good = ac.crosscheck_cues_with_words([vt.VttCue(1000, 1800, "alpha beta")], words)
    assert good["token_match_ratio"] == 1.0 and good["no_match_with_nearby_asr"] == 0
    assert ac.edition_assessment(good)["verdict"] == "match"
    bad = ac.crosscheck_cues_with_words([vt.VttCue(1000, 1800, "zebra yak")], words)
    assert bad["matched"] == 0 and bad["no_match_with_nearby_asr"] == 1
    assert bad["token_match_ratio"] == 0.0
    assert ac.edition_assessment(bad)["verdict"] == "mismatch_suspected"
    sound = ac.crosscheck_cues_with_words([vt.VttCue(1000, 1800, "[music]")], words)
    assert ac.edition_assessment(sound)["verdict"] == "no_dialogue_text"
