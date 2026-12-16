"""Unit tests for Phase 1 canonical WebVTT + affine rewrite groundwork."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import vtt_transform as vt  # noqa: E402


def test_timestamp_formats_and_emit():
    assert vt.parse_ts_ms("00:01.126") == 1126
    assert vt.parse_ts_ms("01:02:03,450") == 3723450
    assert vt.parse_ts_ms("1:02:03.450") == 3723450
    assert vt.ms_to_vtt(1126) == "00:00:01.126"
    assert vt.ms_to_vtt(3723450) == "01:02:03.450"
    assert vt.parse_ts_ms("00:61.000") is None


def test_parse_full_preserves_text_and_skips_notes():
    src = "\ufeffWEBVTT\n\nNOTE comment\n\n00:01.000 --> 00:02.500 align:start\nHello\nWorld\n\n00:03.000 --> 00:04.000\nSecond\n"
    cues = vt.parse_vtt_full(src)
    assert [(c.start_ms, c.end_ms, c.text, c.settings) for c in cues] == [
        (1000, 2500, "Hello\nWorld", "align:start"),
        (3000, 4000, "Second", ""),
    ]


def test_affine_offset_and_slope_rewrite():
    cues = [vt.VttCue(1000, 2000, "one"), vt.VttCue(10000, 12000, "two")]
    # offset -400ms (late cues), slope 1.0
    out = vt.transform_cues(cues, offset_ms=-400)
    assert [(c.start_ms, c.end_ms) for c in out] == [(600, 1600), (9600, 11600)]
    # fps slope 1.001 (duration scales too) + offset +250ms
    out2 = vt.transform_cues(cues, offset_ms=250, slope=1.001)
    assert out2[0].start_ms == round(1000 * 1.001 + 250)
    assert out2[0].end_ms == round(2000 * 1.001 + 250)
    assert out2[1].start_ms == round(10000 * 1.001 + 250)


def test_rewrite_emits_canonical_webvtt_and_wraps_lines():
    src = "WEBVTT\n\n00:00.500 --> 00:02.000\nThis is a long subtitle line that should wrap cleanly at word boundaries\n\n00:02.000 --> 00:02.000\ninvalid zero\n"
    out, n_in, n_out = vt.rewrite_vtt(src, offset_ms=500, slope=1.0, max_line_chars=24)
    assert n_in == 1 and n_out == 1
    lines = out.splitlines()
    assert lines[0] == "WEBVTT"
    assert "00:00:01.000 --> 00:00:02.500" in lines
    text_lines = [ln for ln in lines[2:] if ln and "-->" not in ln]
    assert all(len(ln) <= 24 for ln in text_lines)
    assert " ".join(text_lines) == "This is a long subtitle line that should wrap cleanly at word boundaries"


def test_negative_start_clamped_and_empty_cue_dropped():
    cues = [vt.VttCue(100, 300, "early"), vt.VttCue(500, 520, "tiny")]
    out = vt.transform_cues(cues, offset_ms=-1000)
    # both shifted before 0: early -> 0..? 300-1000 <0 => end <= start dropped; tiny dropped
    assert out == []
    out2 = vt.transform_cues([vt.VttCue(100, 1300, "x")], offset_ms=-1000)
    assert out2[0].start_ms == 0 and out2[0].end_ms == 300


def test_roundtrip_canonical_has_no_crlf_or_bom():
    out, _, _ = vt.rewrite_vtt("WEBVTT\r\n\r\n00:01,000 --> 00:02,000\r\nHi\r\n", offset_ms=0)
    assert "\r" not in out and not out.startswith("\ufeff")
    assert "00:00:01.000 --> 00:00:02.000" in out and out.endswith("\n")
