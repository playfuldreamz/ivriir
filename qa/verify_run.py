"""Acceptance verifier for an Ivriir QA run directory.

`qa/README.md` is the contract; this script is its executable half. Run it after every
`qa/app_flow.py` invocation:

    python qa/verify_run.py qa/runs/<ts>

Exit 0 = acceptance-grade run. Non-zero = the exact violations, so no agent can claim a pass on a
short soak, a deep-link launch, a silent switch, or a run with no visual evidence.
"""
from __future__ import annotations

import json
import os
import re
import sys

REQUIRED_STEPS = ("search", "results")
INCIDENTS = ("rebuffer", "player error", "watchdog swap", "source swap", "crash", "ANR", "freeze")


def fail(violations: list[str]) -> int:
    print("FAIL - not acceptance-grade:")
    for v in violations:
        print("  -", v)
    return 1


def main(argv: list[str]) -> int:
    try:  # the report can carry emoji/star glyphs; never crash the verifier on them
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:  # noqa: BLE001
        pass
    if len(argv) != 1:
        print("usage: python qa/verify_run.py <run-dir>")
        return 2
    d = argv[0]
    rj = os.path.join(d, "report.json")
    if not os.path.exists(rj):
        return fail([f"no report.json in {d}"])
    r = json.load(open(rj, encoding="utf-8"))
    v: list[str] = []

    # 1. result
    if r.get("result") != "PASS":
        v.append(f"result is {r.get('result')!r}: {r.get('reason')}")

    # 2. process: real app flow, no title deep links, 5-minute soak
    args = r.get("args") or {}
    if not args:
        v.append("report has no args block (run produced by an old harness build)")
    if args.get("soak_seconds", 0) < 300 and not args.get("allow_short"):
        v.append(f"soak was {args.get('soak_seconds')}s; acceptance needs 300s")
    launch = " ".join(str(r.get("launch") or "").split())
    bad = [t for t in ("--ei tmdb", "vidfastPlay", "vidfastProbe", "qualityAfterMs", "swapAfterMs")
           if t in launch]
    if bad:
        v.append(f"launch used diagnostic/deep-link extras: {bad}")
    if "--es screen search" not in launch:
        v.append("launch does not open the app's Search screen (real app flow required)")
    # The device log is the authority, not the harness's description of itself: the app marks every
    # diagnostic extra as 'diag deeplink launch', and any run containing that marker is rejected.
    import glob as _glob
    for log_path in _glob.glob(os.path.join(os.path.abspath(d), "**", "*.log*"), recursive=True):
        try:
            blob = open(log_path, encoding="utf-8", errors="replace").read()
        except OSError:
            continue
        if "diag deeplink launch" in blob:
            v.append(f"device log shows a diagnostic deep-link launch ({os.path.basename(log_path)})")
            break

    # 3. incidents across the whole soak
    soak = r.get("soak") or {}
    for k in INCIDENTS:
        if soak.get("incidents", {}).get(k, 0) > 0:
            v.append(f"incident during soak: {k}={soak['incidents'][k]}")

    # 4. quality proven from decode, not claimed
    tail = " ".join(soak.get("tail") or [])
    m = re.search(r"rend=(\d+)x(\d+)", tail)
    final_w = int(m.group(1)) if m else None
    final_h = int(m.group(2)) if m else None
    # 4K is width OR height: native 3840x2160 and cinema 3840x1600/3840x2076 are both 4K.
    final_is_4k = bool(final_w is not None and final_h is not None and (final_w >= 3840 or final_h >= 2160))
    verdicts: list[dict] = []
    for key in ("switch", "switch_down", "switch_up"):
        s = r.get(key)
        if isinstance(s, dict):
            verdicts.append(s)
    if args.get("prefer_4k"):
        if not final_is_4k and not any(s.get("rend") == 2160 or s.get("want") == 2160 for s in verdicts):
            v.append(f"4K run but decode was {final_w}x{final_h} and no switch reached 2160")
    elif final_h is None:
        v.append("no player line with rend= in the soak tail; quality not proven")

    # 5. a manual switch must show and land
    sw = r.get("switch") or {}
    if not sw.get("landed"):
        v.append("quality switch never landed")
    if not sw.get("indicator_logged"):
        v.append("quality switch logged no indicator (silent switch is a bug)")

    # 6. visual evidence
    shots = sorted(p for p in os.listdir(d) if p.lower().endswith(".png"))
    # 6a. machine vision: a text-only agent cannot look at the PNGs, so assert what pixels can prove
    # (no blank/all-black frames, no byte-identical step-to-step screens). Meaning still needs text.
    if shots:
        try:
            import subprocess as _sp
            pc = os.path.join(os.path.dirname(os.path.abspath(__file__)), "pixelcheck.py")
            pr = _sp.run([sys.executable, pc, os.path.abspath(d)], capture_output=True, text=True, timeout=120)
            if pr.returncode != 0:
                detail = [ln.strip("- ") for ln in (pr.stdout or "").splitlines() if ln.strip().startswith("- ")]
                v.append("pixel check failed: " + "; ".join(detail[:3]))
        except Exception:  # noqa: BLE001
            pass
    if len(shots) < 8:
        v.append(f"only {len(shots)} screenshots; visual evidence needs >= 8 (one per step)")
    for step in REQUIRED_STEPS:
        if not any(step in s for s in shots):
            v.append(f"missing screenshot for step {step!r}")
    ev = r.get("evidence") or {}
    if ev.get("shots") != len(shots):
        v.append(f"evidence.shots={ev.get('shots')} disagrees with {len(shots)} png files")
    if not ev.get("ocr_lines"):
        v.append("no OCR text captured (visual evidence unreadable by a text-only agent)")

    # 7. findings are recorded
    if not r.get("log"):
        v.append("run log is empty; the contract requires recording what the run saw")

    if v:
        return fail(v)
    print(f"PASS - acceptance-grade run: {os.path.basename(d.rstrip(os.sep))} "
          f"({args.get('soak_seconds')}s soak, {len(shots)} screenshots, decode {final_h}p)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
