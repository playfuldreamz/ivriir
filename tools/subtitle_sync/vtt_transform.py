#!/usr/bin/env python3
"""Canonical WebVTT parse/normalize + offset/slope rewrite (Phase 1 groundwork).

Offline-only module; no engine/client serving wired yet. Implements the Phase 1
"VTT normaliser (format, timing unit, max line length) + rewrite step for a single
global offset + fps slope" against local files, so corrected artifacts can be
produced and validated without re-hosting third-party subtitle files (accepted
default: vidrift stays baseline/verification only).
"""
from __future__ import annotations

import argparse
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Optional

TS_LINE_RE = re.compile(r"^\s*((?:\d{1,3}:)?\d{1,2}:\d{2}[.,]\d{1,3})\s*-->\s*((?:\d{1,3}:)?\d{1,2}:\d{2}[.,]\d{1,3})(.*)$")


def parse_ts_ms(value: str) -> Optional[int]:
    m = re.match(r"^(?:(\d{1,3}):)?(\d{1,2}):(\d{2})[.,](\d{1,3})$", value.strip())
    if not m:
        return None
    h = int(m.group(1) or 0)
    mm, ss = int(m.group(2)), int(m.group(3))
    ms = int(m.group(4).ljust(3, "0")[:3])
    if mm >= 60 or ss >= 60:
        return None
    return ((h * 60 + mm) * 60 + ss) * 1000 + ms


def ms_to_vtt(ms: int) -> str:
    ms = max(0, int(round(ms)))
    h, rem = divmod(ms, 3_600_000)
    m, rem = divmod(rem, 60_000)
    s, milli = divmod(rem, 1000)
    return f"{h:02d}:{m:02d}:{s:02d}.{milli:03d}"


@dataclass
class VttCue:
    start_ms: int
    end_ms: int
    text: str
    settings: str = ""


def parse_vtt_full(text: str) -> list[VttCue]:
    """Parse WebVTT into cues (text + optional trailing cue settings preserved)."""
    text = text.lstrip("\ufeff").replace("\r\n", "\n").replace("\r", "\n")
    cues: list[VttCue] = []
    for block in re.split(r"\n\s*\n", text):
        lines = [ln.strip("\n") for ln in block.split("\n") if ln.strip()]
        if not lines:
            continue
        ts_idx = None
        for i, ln in enumerate(lines):
            if "-->" in ln:
                ts_idx = i
                break
        if ts_idx is None:
            continue  # NOTE/STYLE/REGION or junk header
        m = TS_LINE_RE.match(lines[ts_idx])
        if not m:
            continue
        start = parse_ts_ms(m.group(1))
        end = parse_ts_ms(m.group(2))
        if start is None or end is None or end <= start:
            continue
        body = "\n".join(lines[ts_idx + 1 :]).strip()
        cues.append(VttCue(start, end, body, (m.group(3) or "").strip()))
    return cues


def wrap_line(line: str, max_chars: int) -> list[str]:
    """Wrap a cue text line on word boundaries; long unbroken tokens are split."""
    if max_chars <= 0 or len(line) <= max_chars:
        return [line]
    words = line.split(" ")
    out: list[str] = []
    cur = ""
    for w in words:
        if len(w) > max_chars:
            if cur:
                out.append(cur)
                cur = ""
            for i in range(0, len(w), max_chars):
                out.append(w[i : i + max_chars])
            continue
        cand = w if not cur else cur + " " + w
        if len(cand) <= max_chars:
            cur = cand
        else:
            out.append(cur)
            cur = w
    if cur:
        out.append(cur)
    return out


def canonical_text(text: str, max_line_chars: int = 42) -> str:
    lines = [ln.strip() for ln in text.replace("\r\n", "\n").replace("\r", "\n").split("\n")]
    wrapped: list[str] = []
    for ln in lines:
        if not ln:
            continue
        wrapped.extend(wrap_line(ln, max_line_chars))
    return "\n".join(wrapped)


def transform_cues(
    cues: list[VttCue],
    offset_ms: float = 0.0,
    slope: float = 1.0,
    max_line_chars: int = 42,
) -> list[VttCue]:
    """Affine rewrite: t' = slope * t + offset_ms (durations scale with slope)."""
    out: list[VttCue] = []
    for c in cues:
        s = max(0, int(round(slope * c.start_ms + offset_ms)))
        e = max(0, int(round(slope * c.end_ms + offset_ms)))
        if e <= s:
            continue
        body = canonical_text(c.text, max_line_chars)
        out.append(VttCue(s, e, body, ""))
    return out


def emit_vtt(cues: list[VttCue]) -> str:
    parts = ["WEBVTT", ""]
    for c in cues:
        parts.append(f"{ms_to_vtt(c.start_ms)} --> {ms_to_vtt(c.end_ms)}")
        if c.text:
            parts.append(c.text)
        parts.append("")
    return "\n".join(parts).rstrip() + "\n"


def rewrite_vtt(
    text: str,
    offset_ms: float = 0.0,
    slope: float = 1.0,
    max_line_chars: int = 42,
) -> tuple[str, int, int]:
    """Returns (canonical_vtt, input_cues, output_cues)."""
    cues = parse_vtt_full(text)
    out = transform_cues(cues, offset_ms=offset_ms, slope=slope, max_line_chars=max_line_chars)
    return emit_vtt(out), len(cues), len(out)


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="Canonicalize/rewrite a WebVTT file (offline Phase 1)")
    ap.add_argument("--in", dest="input", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--offset-ms", type=float, default=0.0)
    ap.add_argument("--slope", type=float, default=1.0)
    ap.add_argument("--wrap", type=int, default=42)
    args = ap.parse_args(argv)
    src = Path(args.input).read_text(encoding="utf-8", errors="replace")
    out_text, n_in, n_out = rewrite_vtt(src, args.offset_ms, args.slope, args.wrap)
    Path(args.out).write_text(out_text, encoding="utf-8", newline="\n")
    print(f"rewrote cues in={n_in} out={n_out} offset_ms={args.offset_ms} slope={args.slope}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
