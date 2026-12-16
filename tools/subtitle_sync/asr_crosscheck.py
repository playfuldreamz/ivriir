#!/usr/bin/env python3
"""Independent ASR (faster-whisper) cross-check for Phase 0 subtitle timing.

The VAD baseline measures cue starts against detected speech activity. This optional
cross-check transcribes the same audio with faster-whisper word timestamps, matches
the transcribed words to subtitle cue text, and reports the cue-start delta relative
to the spoken-word start:

    delta_ms = cue.start_ms - matched_word.start_ms
    implied correction to ADD to cues = -median(delta_ms)

It is a proxy/anchor cross-check (ASR word boundaries are themselves estimates), not
human ground truth. Local-only: no engine/client change, no serving/re-hosting.
Model files and audio are kept under gitignored paths; signed URLs are never handled.
"""
from __future__ import annotations

import argparse
import json
import re
import statistics
import sys
import wave
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Iterable

import numpy as np

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import vtt_transform as vt  # noqa: E402

TOKEN_RE = re.compile(r"[A-Za-z0-9]+(?:'[A-Za-z]+)?")


def tokenize(text: str) -> list[str]:
    """Lowercase word tokens; strips VTT markup, sound descriptions and punctuation."""
    text = re.sub(r"<[^>]+>", " ", text or "")
    text = re.sub(r"\[[^\]]*\]|\([^)]*\)", " ", text)
    return [m.group(0).lower() for m in TOKEN_RE.finditer(text)]


def tokens_from_asr_words(asr_words: Iterable[dict[str, Any]]) -> list[dict[str, Any]]:
    """Expand word-level ASR entries into normalized single tokens (preserving timing)."""
    out: list[dict[str, Any]] = []
    for w in asr_words:
        # Accept either seconds (start/end) or ms (start_ms/end_ms) input.
        if "start_ms" in w:
            start_ms = int(round(float(w["start_ms"])))
            end_ms = int(round(float(w.get("end_ms", w["start_ms"]))))
        else:
            start_ms = int(round(float(w.get("start", 0.0)) * 1000.0))
            end_ms = int(round(float(w.get("end", w.get("start", 0.0))) * 1000.0))
        for tok in tokenize(str(w.get("word", w.get("text", "")))):
            out.append({"start_ms": start_ms, "end_ms": end_ms, "tok": tok})
    return out


def crosscheck_cues_with_words(
    cues: list[vt.VttCue],
    asr_words: list[dict[str, Any]],
    tol_ms: int = 8000,
    span: int = 80,
    max_tokens_per_cue: int = 12,
) -> dict[str, Any]:
    """Match cue text to ASR words near each cue and summarize cue-vs-word deltas.

    `asr_words` entries may be word-level {start, end, word} in seconds or expanded
    tokens {start_ms, end_ms, tok}. For each cue with tokens, candidate ASR start
    positions within `cue.start_ms +/- tol_ms` are scored by how many of the cue's
    leading tokens appear in order in the following `span` ASR tokens; the best
    candidate's first matched token start gives delta = cue.start_ms - word.start_ms.
    """
    # Normalize to expanded tokens if word-level entries were provided.
    if asr_words and "tok" not in asr_words[0]:
        tokens = tokens_from_asr_words(asr_words)
    else:
        tokens = [dict(w) for w in asr_words]

    matched: list[dict[str, Any]] = []
    skipped: list[dict[str, Any]] = []
    n = len(tokens)
    total_cue_tokens = 0
    total_matched_tokens = 0
    no_text_count = 0
    no_match_count = 0
    no_match_with_nearby = 0
    for cue in cues:
        ct = tokenize(getattr(cue, "text", ""))[:max_tokens_per_cue]
        if not ct:
            skipped.append({"start_ms": cue.start_ms, "reason": "no_text_tokens"})
            no_text_count += 1
            continue
        total_cue_tokens += len(ct)
        lo = 0
        while lo < n and tokens[lo]["start_ms"] < cue.start_ms - tol_ms:
            lo += 1
        hi = lo
        while hi < n and tokens[hi]["start_ms"] <= cue.start_ms + tol_ms:
            hi += 1
        need = max(1, min(2, len(ct)))
        best_score = None
        best_j = None
        anchor_set = set(ct[:6])
        for j in range(lo, hi):
            if tokens[j]["tok"] not in anchor_set:
                continue
            wi = j
            match_count = 0
            first_ti = None
            limit = min(n, j + span)
            for ti, t in enumerate(ct):
                k = wi
                while k < limit and tokens[k]["tok"] != t:
                    k += 1
                if k < limit:
                    if first_ti is None:
                        first_ti = ti
                    match_count += 1
                    wi = k + 1
            if match_count < need:
                continue
            # Prefer more matched cue tokens, then earliest cue token matched (skips
            # speaker labels cleanly), then the ASR word closest to the cue start.
            score = (match_count, -(first_ti if first_ti is not None else 0), -abs(tokens[j]["start_ms"] - cue.start_ms))
            if best_score is None or score > best_score:
                best_score = score
                best_j = j
        if best_j is None:
            nearby = max(0, hi - lo)
            skipped.append(
                {
                    "start_ms": cue.start_ms,
                    "reason": "no_asr_match",
                    "text": getattr(cue, "text", "")[:60],
                    "nearby_asr_tokens": nearby,
                }
            )
            no_match_count += 1
            if nearby > 0:
                no_match_with_nearby += 1
            continue
        word_start = tokens[best_j]["start_ms"]
        total_matched_tokens += int(best_score[0])
        matched.append(
            {
                "cue_start_ms": cue.start_ms,
                "word_start_ms": word_start,
                "delta_ms": cue.start_ms - word_start,
                "matched_tokens": best_score[0],
                "cue_tokens": len(ct),
                "anchor": tokens[best_j]["tok"],
                "text": getattr(cue, "text", "").replace("\n", " ")[:80],
            }
        )

    deltas = [m["delta_ms"] for m in matched]
    total_cues = len(cues)
    summary: dict[str, Any] = {
        "cues": total_cues,
        "matched": len(matched),
        "skipped": len(skipped),
        "matched_ratio": round(len(matched) / total_cues, 3) if total_cues else 0.0,
        "dialogue_cues": total_cues - no_text_count,
        "skipped_no_text": no_text_count,
        "skipped_no_match": no_match_count,
        "no_match_with_nearby_asr": no_match_with_nearby,
        "tokens_total": total_cue_tokens,
        "matched_tokens_total": total_matched_tokens,
        "token_match_ratio": round(total_matched_tokens / total_cue_tokens, 3) if total_cue_tokens else 0.0,
        "median_delta_ms": None,
        "p25_delta_ms": None,
        "p75_delta_ms": None,
        "median_abs_delta_ms": None,
        "implied_correction_ms": None,
        "delta_slope_ms_per_min": None,
        "implied_correction_slope_ms_per_min": None,
        "residual_p95_ms": None,
        "residual_max_ms": None,
    }
    if deltas:
        ds = sorted(deltas)
        med = float(statistics.median(ds))
        summary.update(
            {
                "median_delta_ms": round(med, 1),
                "p25_delta_ms": round(float(ds[len(ds) // 4]), 1),
                "p75_delta_ms": round(float(ds[(3 * len(ds)) // 4]), 1),
                "median_abs_delta_ms": round(float(statistics.median(abs(d) for d in ds)), 1),
                "implied_correction_ms": round(-med, 1),
            }
        )
        if len(matched) >= 4:
            xs = np.array([m["cue_start_ms"] / 60000.0 for m in matched], dtype=np.float64)  # minutes
            ys = np.array([m["delta_ms"] for m in matched], dtype=np.float64)
            x_mean, y_mean = float(xs.mean()), float(ys.mean())
            denom = float(((xs - x_mean) ** 2).sum())
            if denom > 1e-9:
                slope = float(((xs - x_mean) * (ys - y_mean)).sum() / denom)
                intercept = y_mean - slope * x_mean
                resid = ys - (slope * xs + intercept)
                abs_resid = np.abs(resid)
                summary["delta_slope_ms_per_min"] = round(slope, 2)
                summary["implied_correction_slope_ms_per_min"] = round(-slope, 2)
                summary["residual_p95_ms"] = round(float(np.percentile(abs_resid, 95)), 1)
                summary["residual_max_ms"] = round(float(abs_resid.max()), 1)
    summary["_matched"] = matched
    summary["_skipped"] = skipped
    return summary


def edition_assessment(
    summary: dict[str, Any],
    duration_s: float | None = None,
    asr_word_count: int | None = None,
) -> dict[str, Any]:
    """Lightweight edition/transcript check from cue-text vs ASR-token agreement.

    Distinguishes a matching transcript from a wrong-edition/transcript suspicion (dialogue
    cues have ASR words nearby but almost none of the cue tokens match) and from sparse/music
    audio with no evidence. Independent of timing offset; not human ground truth.
    """
    dialogue = int(summary.get("dialogue_cues") or 0)
    matched = int(summary.get("matched") or 0)
    matched_ratio = float(matched / dialogue) if dialogue else 0.0
    total = int(summary.get("tokens_total") or 0)
    matched_tokens = int(summary.get("matched_tokens_total") or 0)
    token_ratio = float(matched_tokens / total) if total else 0.0
    nearby_nm = int(summary.get("no_match_with_nearby_asr") or 0)
    nearby_share = float(nearby_nm / dialogue) if dialogue else 0.0
    asr_wpm = None
    if duration_s and duration_s > 0 and asr_word_count is not None:
        asr_wpm = round(float(asr_word_count) / (float(duration_s) / 60.0), 1)
    if dialogue == 0 or total == 0:
        verdict = "no_dialogue_text"
    elif matched_ratio >= 0.5 and token_ratio >= 0.65:
        verdict = "match"
    elif nearby_share >= 0.30 and token_ratio < 0.6:
        verdict = "mismatch_suspected"
    elif matched_ratio < 0.35 or token_ratio < 0.35:
        verdict = "sparse_or_unverified"
    else:
        verdict = "partial"
    return {
        "verdict": verdict,
        "dialogue_cues": dialogue,
        "matched_ratio_dialogue": round(matched_ratio, 3),
        "token_match_ratio": round(token_ratio, 3),
        "no_match_with_nearby_asr": nearby_nm,
        "nearby_mismatch_share": round(nearby_share, 3),
        "asr_words_per_min": asr_wpm,
    }


def load_wav_16k_mono(path: str) -> np.ndarray:
    with wave.open(path, "rb") as w:
        sr = w.getframerate()
        ch = w.getnchannels()
        n = w.getnframes()
        raw = w.readframes(n)
    pcm = np.frombuffer(raw, dtype="<i2")
    if ch > 1:
        pcm = pcm.reshape(-1, ch).mean(axis=1)
    audio = pcm.astype(np.float32) / 32768.0
    if sr != 16000:
        dur = len(audio) / float(sr)
        target_n = int(round(dur * 16000))
        if len(audio) > 1 and target_n > 1:
            x_old = np.linspace(0.0, dur, num=len(audio), endpoint=False)
            x_new = np.linspace(0.0, dur, num=target_n, endpoint=False)
            audio = np.interp(x_new, x_old, audio).astype(np.float32)
    return audio


def transcribe_words(
    wav_path: str,
    model_name: str = "tiny.en",
    model_dir: str = "qa/runs/whisper-models",
    language: str = "en",
    beam_size: int = 1,
) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    from faster_whisper import WhisperModel

    audio = load_wav_16k_mono(wav_path)
    model = WhisperModel(
        model_name,
        device="cpu",
        compute_type="int8",
        download_root=model_dir,
    )
    segs, info = model.transcribe(
        audio,
        language=language,
        word_timestamps=True,
        vad_filter=False,
        beam_size=beam_size,
    )
    words: list[dict[str, Any]] = []
    for s in segs:
        for w in s.words or []:
            words.append({"start": float(w.start), "end": float(w.end), "word": str(w.word)})
    meta = {
        "model": model_name,
        "language": getattr(info, "language", language),
        "duration_s": round(len(audio) / 16000.0, 2),
        "asr_words": len(words),
    }
    return words, meta


def compare_with_baseline(summary: dict[str, Any], baseline_path: str) -> dict[str, Any] | None:
    p = Path(baseline_path)
    if not p.exists():
        return None
    try:
        data = json.loads(p.read_text(encoding="utf-8"))
        rec = data["records"][0]
    except Exception:
        return None
    out: dict[str, Any] = {
        "baseline_offset_ms": rec.get("offset_ms"),
        "baseline_slope_ms_per_min": rec.get("slope_ms_per_min"),
        "baseline_gate": rec.get("gate_estimate"),
    }
    if summary.get("implied_correction_ms") is not None and rec.get("offset_ms") is not None:
        out["offset_diff_ms"] = round(float(summary["implied_correction_ms"]) - float(rec["offset_ms"]), 1)
    if summary.get("implied_correction_slope_ms_per_min") is not None and rec.get("slope_ms_per_min") is not None:
        out["slope_diff_ms_per_min"] = round(
            float(summary["implied_correction_slope_ms_per_min"]) - float(rec["slope_ms_per_min"]), 2
        )
    return out


def run(args: argparse.Namespace) -> dict[str, Any]:
    vtt_path = Path(args.vtt)
    cues = vt.parse_vtt_full(vtt_path.read_text(encoding="utf-8", errors="replace"))
    if args.max_seconds and args.max_seconds > 0:
        cues = [c for c in cues if c.start_ms <= int(args.max_seconds * 1000)]
    asr_words, meta = transcribe_words(
        args.audio,
        model_name=args.model,
        model_dir=args.model_dir,
        language=args.language,
        beam_size=args.beam_size,
    )
    res = crosscheck_cues_with_words(cues, asr_words, tol_ms=args.tol_ms, span=args.span)
    result: dict[str, Any] = {
        "generated_utc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "vtt": str(vtt_path),
        "audio": str(args.audio),
        "asr": meta,
        "summary": {k: v for k, v in res.items() if not k.startswith("_")},
        "edition": edition_assessment(
            res,
            duration_s=meta.get("duration_s"),
            asr_word_count=meta.get("asr_words"),
        ),
    }
    if args.baseline:
        cmp = compare_with_baseline(res, args.baseline)
        if cmp is not None:
            result["baseline_comparison"] = cmp
    if args.detail:
        result["matched"] = res["_matched"]
        result["skipped"] = res["_skipped"]
    if args.out:
        out = Path(args.out)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps({k: v for k, v in result.items() if k != "matched"}, indent=2))
    return result


def build_parser() -> argparse.ArgumentParser:
    ap = argparse.ArgumentParser(description="ASR word-timestamp cross-check for subtitle cues")
    ap.add_argument("--vtt", required=True, help="subtitle VTT path")
    ap.add_argument("--audio", required=True, help="16 kHz mono s16 WAV path")
    ap.add_argument("--model", default="tiny.en", help="faster-whisper model name")
    ap.add_argument("--model-dir", default="qa/runs/whisper-models", help="model cache dir (gitignored)")
    ap.add_argument("--language", default="en")
    ap.add_argument("--beam-size", type=int, default=1)
    ap.add_argument("--max-seconds", type=float, default=0.0, help="only cues up to this time (0 = all)")
    ap.add_argument("--tol-ms", type=int, default=8000)
    ap.add_argument("--span", type=int, default=80)
    ap.add_argument("--baseline", default="", help="baseline.json to compare offset/slope against")
    ap.add_argument("--out", default="", help="write JSON result here")
    ap.add_argument("--detail", action="store_true", help="include per-cue matched/skipped lists in JSON")
    return ap


def main(argv=None) -> int:
    args = build_parser().parse_args(argv)
    run(args)
    return 0


if __name__ == "__main__":
    sys.exit(main())
