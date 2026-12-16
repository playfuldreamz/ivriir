#!/usr/bin/env python3
"""Per-title subtitle status, candidate strategy and backfill queue (Phase 2).

Scans local artifact manifests (gitignored qa/runs outputs), groups candidates by content
(vixsrc/vidrift content key), selects the best verified candidate (role preference:
embedded dialogue-only > embedded CC/SDH > side-loaded, full scope > clip, then residual/
offset), and lists unavailable titles in a backfill queue with candidate failure reasons.
Offline-only reporting: no engine serving, no re-hosting, no URLs.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

CONTENT_RE = re.compile(r"(vixsrc|vidrift)-(\d+)-s(\d+)e(\d+)", re.IGNORECASE)


def content_key_from_name(name: str) -> str:
    m = CONTENT_RE.search(name or "")
    if m:
        return f"{m.group(1).lower()}-{m.group(2)}-s{int(m.group(3))}e{int(m.group(4))}"
    stem = Path(name or "unknown").stem.lower()
    return re.sub(r"[^a-z0-9]+", "-", stem).strip("-") or "unknown"


def role_of(vtt_name: str) -> str:
    low = (vtt_name or "").lower()
    if "vidrift" in low:
        return "side-loaded"
    if "forced" in low or "italian" in low or "spanish" in low or "french" in low or "german" in low:
        return "other-language"
    if "cc" in low or "sdh" in low:
        return "embedded-cc"
    if "english" in low or re.search(r"-en\.vtt$", low):
        return "embedded-dialogue"
    return "other"


ROLE_RANK = {"embedded-dialogue": 0, "embedded-cc": 1, "side-loaded": 2, "other": 3, "other-language": 4}
SCOPE_RANK = {"full": 0, "clip": 1}


def candidate_rank(manifest: dict[str, Any]) -> tuple:
    ver = manifest.get("verification") or {}
    role = role_of((manifest.get("inputs") or {}).get("vtt_name", ""))
    scope = manifest.get("scope", "full")
    p95 = ver.get("residual_p95_ms")
    off = ver.get("offset_ms")
    return (
        SCOPE_RANK.get(scope, 9),
        ROLE_RANK.get(role, 9),
        float(p95) if p95 is not None else 99999.0,
        abs(float(off)) if off is not None else 99999.0,
    )


def _candidate_summary(manifest: dict[str, Any], path: str | None = None) -> dict[str, Any]:
    inputs = manifest.get("inputs") or {}
    st = manifest.get("structural") or {}
    return {
        "title": manifest.get("title"),
        "manifest": path if path is not None else manifest.get("_manifest_path"),
        "vtt_name": inputs.get("vtt_name"),
        "role": role_of(inputs.get("vtt_name", "")),
        "scope": manifest.get("scope"),
        "decision": manifest.get("decision"),
        "reason": manifest.get("reason"),
        "strategy": manifest.get("strategy"),
        "analysis": manifest.get("analysis"),
        "verification": manifest.get("verification"),
        "structural_gate": st.get("gate"),
        "structural_reason": st.get("reason"),
        "artifact": manifest.get("artifact"),
    }


def recommended_action(failures: list[dict[str, Any]]) -> str:
    reasons = " ".join(str(c.get("reason") or "") for c in failures)
    if "gate_insufficient" in reasons or "measurement_not_measured" in reasons:
        return "acquire_dense_or_full_audio_and_retry"
    if "verification" in reasons:
        return "inspect_verification_failure"
    if "gate_fail" in reasons:
        return "structural_dp_or_edition_review"
    return "manual_review"


def load_edition_checks(root: Path) -> list[dict[str, Any]]:
    """Scan ASR JSON outputs containing an `edition` block and index them by content key."""
    out: list[dict[str, Any]] = []
    for path in sorted(root.rglob("*.json")):
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except Exception:
            continue
        if not isinstance(data, dict) or not isinstance(data.get("edition"), dict) or "vtt" not in data:
            continue
        vtt_name = Path(str(data.get("vtt"))).name
        e = data["edition"]
        out.append(
            {
                "content_key": content_key_from_name(vtt_name),
                "vtt_name": vtt_name,
                "json": str(path),
                "model": (data.get("asr") or {}).get("model"),
                "duration_s": (data.get("asr") or {}).get("duration_s"),
                "verdict": e.get("verdict"),
                "token_match_ratio": e.get("token_match_ratio"),
                "matched_ratio_dialogue": e.get("matched_ratio_dialogue"),
                "nearby_mismatch_share": e.get("nearby_mismatch_share"),
                "asr_words_per_min": e.get("asr_words_per_min"),
            }
        )
    return out


def build_status(
    manifests: list[dict[str, Any]],
    edition_checks: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    groups: dict[str, list[dict[str, Any]]] = {}
    for m in manifests:
        key = content_key_from_name(((m.get("inputs") or {}).get("vtt_name")) or m.get("title", ""))
        groups.setdefault(key, []).append(m)
    editions_by_key: dict[str, list[dict[str, Any]]] = {}
    for e in edition_checks or []:
        editions_by_key.setdefault(e.get("content_key", "unknown"), []).append(e)

    titles: dict[str, Any] = {}
    queue: list[dict[str, Any]] = []
    for key in sorted(groups):
        items = groups[key]
        passed = [m for m in items if m.get("decision") == "pass" and m.get("artifact")]
        failed = [m for m in items if m not in passed]
        passed_sorted = sorted(passed, key=candidate_rank)
        summaries = [_candidate_summary(m) for m in sorted(items, key=candidate_rank)]
        checks = editions_by_key.get(key, [])
        if passed_sorted:
            chosen = passed_sorted[0]
            titles[key] = {
                "status": "verified",
                "chosen": _candidate_summary(chosen),
                "alternatives": [_candidate_summary(m) for m in passed_sorted[1:]],
                "rejected_candidates": [_candidate_summary(m) for m in failed],
                "edition_checks": checks,
            }
        else:
            action = recommended_action(summaries)
            verdicts = [c.get("verdict") for c in checks]
            if "mismatch_suspected" in verdicts:
                action = "find_alternate_edition_candidate"
            entry = {
                "content_key": key,
                "status": "unavailable",
                "reason": "all_candidates_rejected" if items else "no_candidates",
                "recommended_action": action,
                "edition_verdicts": verdicts,
                "edition_checks": checks,
                "candidates": summaries,
            }
            titles[key] = entry
            queue.append(entry)
    return {
        "schema": "ivriir-subtitle-sweep/v0",
        "generated_utc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "summary": {
            "titles_total": len(groups),
            "verified": sum(1 for v in titles.values() if v["status"] == "verified"),
            "unavailable": len(queue),
            "candidates_total": len(manifests),
        },
        "titles": titles,
        "backfill_queue": queue,
    }


def load_manifests(root: Path) -> list[dict[str, Any]]:
    out: list[dict[str, Any]] = []
    for path in sorted(root.rglob("manifest.json")):
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except Exception:
            continue
        data["_manifest_path"] = str(path)
        out.append(data)
    return out


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="Build per-title subtitle status + backfill queue from manifests")
    ap.add_argument("--artifacts", required=True, help="directory scanned recursively for manifest.json")
    ap.add_argument("--edition-dir", default="", help="optional directory of ASR edition-check JSON outputs")
    ap.add_argument("--out", required=True, help="output sweep JSON path")
    args = ap.parse_args(argv)
    manifests = load_manifests(Path(args.artifacts))
    checks = load_edition_checks(Path(args.edition_dir)) if args.edition_dir else []
    status = build_status(manifests, edition_checks=checks)
    out = Path(args.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(status, indent=2), encoding="utf-8")
    print(json.dumps({"summary": status["summary"], "verified": [k for k, v in status["titles"].items() if v["status"] == "verified"], "backfill_queue": [q["content_key"] for q in status["backfill_queue"]]}, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
