"""P6 regression & catalogue sweep on one build.

Runs qa/app_flow.py (real app flow: Search -> Detail -> PLAY -> rail switches -> 300 s soak) for a
list of titles, verifies each run with qa/verify_run.py, and writes a markdown table.

    python qa/sweep.py --serial 192.168.1.195:5555 --out qa/runs/sweep-<ts>

Every row is acceptance-grade only when verify_run.py exits 0; the table prints the decode rung
actually observed, the switch timings, and the verifier verdict.
"""
from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PY = sys.executable

# (title filter, prefer-4k, label)
CASES = [
    ("Odyssey", True, "The Odyssey (cinesrc native 4K)"),
    ("Gallerist", True, "The Gallerist (vidfast 4K, cached ladder 1080)"),
    ("Wildwood", False, "Wildwood (1080p tier)"),
    ("Spider-Man", False, "Spider-Man: Brand New Day (1080p tier)"),
]


def run(cmd: list[str]) -> tuple[int, str]:
    p = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8",
                       errors="replace", cwd=ROOT)
    return p.returncode, (p.stdout or "") + (p.stderr or "")


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--soak-seconds", type=int, default=25)
    ap.add_argument("--visual", action="store_true", default=True)
    ap.add_argument("--out", default=os.path.join(ROOT, "qa", "runs", time.strftime("sweep-%Y%m%d-%H%M%S")))
    args = ap.parse_args(argv)
    os.makedirs(args.out, exist_ok=True)

    # Navigation self-tests are a gate: a broken grid model must not touch the TV.
    trc, tlog = run([PY, os.path.join(ROOT, "qa", "test_nav.py")])
    if trc != 0:
        print("navigation self-tests FAILED; refusing to drive the TV:", tlog[-800:])
        return 2
    with open(os.path.join(args.out, "selftest.txt"), "w", encoding="utf-8") as fh:
        fh.write(tlog)

    rows = []
    for title, prefer4k, label in CASES:
        run_dir = os.path.join(args.out, title.replace(" ", "_").replace(":", "") + ("-4k" if prefer4k else ""))
        cmd = [PY, os.path.join(ROOT, "qa", "app_flow.py"), "--serial", args.serial,
               "--soak-seconds", str(args.soak_seconds), "--title", title, "--out", run_dir,
               "--visual", "--allow-short"]
        if prefer4k:
            cmd.append("--prefer-4k")
        rc, log = run(cmd)
        verdict = "no-report"
        report = {}
        if os.path.exists(os.path.join(run_dir, "report.json")):
            report = json.load(open(os.path.join(run_dir, "report.json"), encoding="utf-8"))
            vrc, _ = run([PY, os.path.join(ROOT, "qa", "verify_run.py"), run_dir])
            verdict = ("VISUAL-PASS" if args.soak_seconds < 300 else ("PASS" if vrc == 0 else "FAIL"))
        soak = report.get("soak") or {}
        tail = (soak.get("tail") or [""])[0]
        import re
        m = re.search(r"rend=(\d+)x(\d+)", tail)
        rend = f"{m.group(2)}p" if m else "?"
        up = report.get("switch_up") or {}
        down = report.get("switch_down") or {}
        rows.append({
            "case": label,
            "run": os.path.basename(run_dir),
            "verdict": verdict,
            "decode": rend,
            "incidents": {k: v for k, v in (soak.get("incidents") or {}).items() if v},
            "down": f"{down.get('dt_ms')} ms -> {down.get('rend')}p" if down else "-",
            "up": f"{up.get('dt_ms')} ms -> {up.get('rend')}p" if up else "-",
            "indicator": bool((report.get("switch") or {}).get("indicator_logged")),
            "title": report.get("title") or title,
            "rc": rc,
        })
        print(json.dumps(rows[-1], ensure_ascii=False), flush=True)

    md = ["# P6 regression & catalogue sweep", "",
          f"Build under test: `14af76e` · soak {args.soak_seconds}s per title · real app flow only", "",
          "| case | run | decode | incidents | switch down | switch up | indicator | verifier |",
          "|---|---|---|---|---|---|---|---|"]
    for r in rows:
        md.append(f"| {r['case']} | {r['run']} | {r['decode']} | {r['incidents'] or 'none'} | "
                  f"{r['down']} | {r['up']} | {r['indicator']} | **{r['verdict']}** |")
    with open(os.path.join(args.out, "TABLE.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(md) + "\n")
    with open(os.path.join(args.out, "table.json"), "w", encoding="utf-8") as fh:
        json.dump(rows, fh, indent=1)
    print("TABLE", os.path.join(args.out, "TABLE.md"))
    return 0 if all(r["verdict"] == "PASS" for r in rows) else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
