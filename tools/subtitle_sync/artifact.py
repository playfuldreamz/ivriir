#!/usr/bin/env python3
"""Offline Phase 1/2 subtitle artifact gate: measure -> gate/repair -> verify -> manifest.

Local-only QA/research pipeline; no engine endpoint, serving or re-hosting. A track is
published into the artifact directory only when:
  * the original measurement is `measured` and either the affine gate passes (strategy
    `affine`) or a Phase 2 segmented-DP structural repair passes its conservative gate
    (`outlier_ratio <= 0.15`, every segment p95 <= 150 ms / max <= 300 ms, >=25% p95
    improvement over the single fit, strategy `structural`);
  * the rewritten track re-verifies with gate pass and does not make the absolute offset
    estimate worse than the original (+25 ms tolerance);
  * when the supplied audio covers only a clip of a longer subtitle track, the artifact is
    explicitly scoped to cues inside the clip (`scope: "clip"`), never a full-track rewrite
    from a partial estimate.
Rejected tracks get a manifest with the decision and metrics but no `corrected.vtt`.
No URLs are stored; only local hashes and self-consistency metrics.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import shutil
import sys
from datetime import datetime, timezone
from pathlib import Path
from types import SimpleNamespace
from typing import Any

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import baseline as base  # noqa: E402
import structural as st  # noqa: E402
import vtt_transform as vt  # noqa: E402

OFFSET_TOLERANCE_MS = 25.0
CLIP_MARGIN_MS = 1500


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def _offline_args(
    out_dir: Path,
    vtt: Path,
    audio: Path,
    title: str,
    vad: str,
    search_ms: int,
    window_seconds: float,
) -> SimpleNamespace:
    return SimpleNamespace(
        out=str(out_dir),
        vtt=str(vtt),
        audio=str(audio),
        offline_title=title,
        vad=vad,
        search_ms=search_ms,
        window_seconds=window_seconds,
        label_offset_ms=None,
        rewrite_out="",
        rewrite_wrap=42,
    )


def _metrics(rec: dict[str, Any]) -> dict[str, Any]:
    keys = (
        "status",
        "analyzed_cues",
        "offset_ms",
        "affine_intercept_ms",
        "slope_ms_per_min",
        "residual_p95_ms",
        "residual_max_ms",
        "all_windows_p95_ms",
        "matched_cue_ratio",
        "piecewise_suspected",
        "gate_estimate",
        "confidence",
        "speech_fraction",
        "vad",
        "local_windows",
        "verified_windows",
        "robust_inliers",
        "robust_outliers",
        "robust_outlier_ratio",
    )
    return {k: rec.get(k) for k in keys if k in rec}


def build_artifact(
    vtt_path: Path,
    audio_path: Path,
    out_dir: Path,
    title: str = "offline",
    vad: str = "auto",
    search_ms: int = 15000,
    window_seconds: float = 60.0,
    wrap: int = 42,
) -> dict[str, Any]:
    out_dir.mkdir(parents=True, exist_ok=True)
    candidate = out_dir / "candidate.vtt"
    artifact = out_dir / "corrected.vtt"
    for p in (candidate, artifact):
        if p.exists():
            p.unlink()

    analysis_out = out_dir / "analysis"
    res1 = base.run_offline(_offline_args(analysis_out, vtt_path, audio_path, title, vad, search_ms, window_seconds))
    rec1 = res1["records"][0]
    gate1 = rec1.get("gate_estimate", "insufficient")
    manifest: dict[str, Any] = {
        "schema": "ivriir-subtitle-artifact/v0",
        "generated_utc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "title": title,
        "scope": "full",
        "clip_duration_s": None,
        "inputs": {
            "vtt_sha256": _sha256_file(vtt_path),
            "vtt_name": vtt_path.name,
            "audio_sha256": _sha256_file(audio_path),
            "audio_name": audio_path.name,
        },
        "analysis": _metrics(rec1),
        "strategy": None,
        "structural": None,
        "rewrite": None,
        "verification": None,
        "decision": "rejected",
        "reason": "",
        "artifact": None,
    }

    cues = vt.parse_vtt_full(vtt_path.read_text(encoding="utf-8", errors="replace"))
    audio_ms = float(rec1.get("analyzed_duration_s") or 0.0) * 1000.0
    last_end_ms = max((c.end_ms for c in cues), default=0)
    partial = bool(cues) and last_end_ms > audio_ms + CLIP_MARGIN_MS
    if partial:
        manifest["scope"] = "clip"
        manifest["clip_duration_s"] = rec1.get("analyzed_duration_s")

    if rec1.get("status") != "measured" or rec1.get("offset_ms") is None or rec1.get("slope_ms_per_min") is None:
        manifest["reason"] = "measurement_not_measured"
    else:
        plan: dict[str, Any] | None = None
        if gate1 == "pass":
            manifest["strategy"] = "affine"
        elif rec1.get("matched_cue_ratio", 0.0) >= 0.3 and int(rec1.get("verified_windows") or 0) >= 2:
            sr = st.analyze_structural_from_record(rec1)
            manifest["structural"] = sr
            if sr.get("gate") == "pass":
                manifest["strategy"] = "structural"
                plan = {"segments": sr["segments"]}
            else:
                manifest["reason"] = f"gate_{gate1}"
        else:
            manifest["reason"] = f"gate_{gate1}"

        if manifest["strategy"] is not None:
            rewrite_cues = [c for c in cues if c.start_ms < audio_ms] if partial else cues
            global_offset_ms = float(rec1["offset_ms"])
            rewritten = None
            if manifest["strategy"] == "affine":
                offset_ms = float(
                    rec1.get("affine_intercept_ms")
                    if rec1.get("affine_intercept_ms") is not None
                    else rec1["offset_ms"]
                )
                slope_factor = 1.0 + float(rec1["slope_ms_per_min"]) / 60000.0
                rewritten = vt.transform_cues(
                    rewrite_cues, offset_ms=offset_ms, slope=slope_factor, max_line_chars=wrap
                )
                manifest["rewrite"] = {
                    "strategy": "affine",
                    "offset_ms": offset_ms,
                    "global_offset_ms": global_offset_ms,
                    "slope_factor": round(slope_factor, 8),
                    "slope_ms_per_min": float(rec1["slope_ms_per_min"]),
                    "cues_in": len(rewrite_cues),
                    "cues_out": len(rewritten),
                }
            else:
                vtt_text = vtt_path.read_text(encoding="utf-8", errors="replace")
                out_text, n_in, n_out = st.apply_segment_rewrite(
                    vtt_text,
                    plan["segments"],
                    max_line_chars=wrap,
                    max_cue_start_ms=audio_ms if partial else None,
                )
                manifest["rewrite"] = {
                    "strategy": "structural",
                    "segments": len(plan["segments"]),
                    "split_count": max(0, len(plan["segments"]) - 1),
                    "cues_in": n_in,
                    "cues_out": n_out,
                }
                candidate.write_text(out_text, encoding="utf-8", newline="\n")
                manifest["rewrite"]["output_sha256"] = base.short_hash(out_text)

            if manifest["strategy"] == "affine":
                if not rewritten:
                    manifest["reason"] = "rewrite_empty"
                else:
                    out_text = vt.emit_vtt(rewritten)
                    candidate.write_text(out_text, encoding="utf-8", newline="\n")
                    manifest["rewrite"]["output_sha256"] = base.short_hash(out_text)

            if manifest["rewrite"] and manifest["rewrite"].get("cues_out", 0) > 0 and candidate.exists():
                verify_out = out_dir / "verification"
                res2 = base.run_offline(
                    _offline_args(
                        verify_out, candidate, audio_path, f"{title} (verification)", vad, search_ms, window_seconds
                    )
                )
                rec2 = res2["records"][0]
                manifest["verification"] = _metrics(rec2)
                gate2 = rec2.get("gate_estimate", "insufficient")
                if rec2.get("status") != "measured" or gate2 != "pass":
                    manifest["reason"] = f"verification_failed:{gate2}"
                elif rec2.get("offset_ms") is not None and abs(float(rec2["offset_ms"])) > abs(global_offset_ms) + OFFSET_TOLERANCE_MS:
                    manifest["reason"] = (
                        f"verification_offset_worse:{abs(float(rec2['offset_ms'])):.1f}"
                        f">abs({global_offset_ms:.1f})+{OFFSET_TOLERANCE_MS:.0f}"
                    )
                else:
                    shutil.move(str(candidate), str(artifact))
                    manifest["decision"] = "pass"
                    manifest["reason"] = "gate_pass_verified"
                    manifest["artifact"] = {
                        "file": artifact.name,
                        "sha256": _sha256_file(artifact),
                        "bytes": artifact.stat().st_size,
                    }

    if manifest["decision"] != "pass":
        candidate.unlink(missing_ok=True)
    (out_dir / "manifest.json").write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    return manifest


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="Offline subtitle artifact gate (fail closed)")
    ap.add_argument("--vtt", required=True)
    ap.add_argument("--audio", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--title", default="offline")
    ap.add_argument("--vad", choices=("auto", "webrtc", "energy"), default="auto")
    ap.add_argument("--search-ms", type=int, default=15000)
    ap.add_argument("--window-seconds", type=float, default=60.0)
    ap.add_argument("--wrap", type=int, default=42)
    args = ap.parse_args(argv)
    manifest = build_artifact(
        Path(args.vtt),
        Path(args.audio),
        Path(args.out),
        title=args.title,
        vad=args.vad,
        search_ms=args.search_ms,
        window_seconds=args.window_seconds,
        wrap=args.wrap,
    )
    print(json.dumps(manifest, indent=2))
    return 0 if manifest["decision"] == "pass" else 1


if __name__ == "__main__":
    sys.exit(main())
