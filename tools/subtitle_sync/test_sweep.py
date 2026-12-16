"""Unit tests for Phase 2 per-title status, candidate ranking and backfill queue."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sweep as sw  # noqa: E402


def _manifest(name, decision, *, title="T", scope="full", p95=50.0, off=0.0, reason="", strategy="affine", structural=None):
    return {
        "title": title,
        "scope": scope,
        "decision": decision,
        "reason": reason,
        "strategy": strategy,
        "inputs": {"vtt_name": name},
        "analysis": {"gate_estimate": "pass" if decision == "pass" else "fail"},
        "verification": {"residual_p95_ms": p95, "offset_ms": off, "gate_estimate": "pass"}
        if decision == "pass"
        else None,
        "structural": structural,
        "artifact": {"file": "corrected.vtt"} if decision == "pass" else None,
    }


def test_content_key_and_role_extraction():
    assert sw.content_key_from_name("vixsrc-107113-s3e1-english.vtt") == "vixsrc-107113-s3e1"
    assert sw.content_key_from_name("vixsrc-107113-s3e1-english_cc.vtt") == "vixsrc-107113-s3e1"
    assert sw.content_key_from_name("vixsrc-157336-s0e0-english_cc.vtt") == "vixsrc-157336-s0e0"
    assert sw.role_of("vixsrc-107113-s3e1-english.vtt") == "embedded-dialogue"
    assert sw.role_of("vixsrc-107113-s3e1-english_cc.vtt") == "embedded-cc"
    assert sw.role_of("vidrift-107113-s3e1-en.vtt") == "side-loaded"
    assert sw.role_of("vixsrc-107113-s3e1-italian.vtt") == "other-language"


def test_prefers_dialogue_over_cc_and_full_over_clip():
    manifests = [
        _manifest("vixsrc-107113-s3e1-english.vtt", "pass", title="dialogue full", scope="full", p95=90.0),
        _manifest("vixsrc-107113-s3e1-english_cc.vtt", "pass", title="cc full", scope="full", p95=80.0),
        _manifest("vixsrc-107113-s3e1-english.vtt", "pass", title="dialogue clip", scope="clip", p95=10.0),
    ]
    status = sw.build_status(manifests)
    assert status["summary"] == {"titles_total": 1, "verified": 1, "unavailable": 0, "candidates_total": 3}
    t = status["titles"]["vixsrc-107113-s3e1"]
    assert t["status"] == "verified" and t["chosen"]["title"] == "dialogue full"
    assert [a["title"] for a in t["alternatives"]] == ["cc full", "dialogue clip"]


def test_falls_back_to_next_passing_candidate_if_preferred_fails():
    manifests = [
        _manifest("vixsrc-107113-s3e1-english.vtt", "rejected", title="dialogue failed", reason="gate_fail"),
        _manifest("vixsrc-107113-s3e1-english_cc.vtt", "pass", title="cc pass", p95=95.0),
    ]
    status = sw.build_status(manifests)
    t = status["titles"]["vixsrc-107113-s3e1"]
    assert t["status"] == "verified" and t["chosen"]["title"] == "cc pass"
    assert len(t["rejected_candidates"]) == 1


def test_unavailable_title_enters_backfill_queue_with_action():
    manifests = [
        _manifest(
            "vixsrc-2316-s1e1-english_cc.vtt",
            "rejected",
            title="Office",
            reason="gate_fail",
            structural={"gate": "fail", "reason": "outlier_ratio:0.195>0.15"},
        )
    ]
    status = sw.build_status(manifests)
    assert status["summary"]["unavailable"] == 1
    q = status["backfill_queue"][0]
    assert q["content_key"] == "vixsrc-2316-s1e1"
    assert q["recommended_action"] == "structural_dp_or_edition_review"
    assert q["candidates"][0]["structural_reason"] == "outlier_ratio:0.195>0.15"


def test_insufficient_recommends_more_audio():
    manifests = [_manifest("vixsrc-157336-s0e0-english_cc.vtt", "rejected", reason="gate_insufficient")]
    q = sw.build_status(manifests)["backfill_queue"][0]
    assert q["recommended_action"] == "acquire_dense_or_full_audio_and_retry"
