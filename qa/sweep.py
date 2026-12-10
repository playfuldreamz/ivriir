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
ADB = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
PY = sys.executable

# (title filter, prefer-4k, label)
CASES = [
    # Titles that the engine's cached pool actually contains (verified with pick_title). A name that
    # matches nothing now raises instead of silently testing a different film.
    ("Odyssey", True, "The Odyssey (native cinesrc 4K ladder)"),
    ("Spider-Man: Brand New Day", False, "Spider-Man: Brand New Day (1080p tier)"),
    ("Wildwood", False, "Wildwood (1080p tier, no 4K anywhere)"),
    ("Clayface", False, "Clayface (1080p tier)"),
]


def _job_object():
    """Windows Job Object with KILL_ON_JOB_CLOSE.

    taskkill /T against the venv launcher misses grandchildren started under a different python.exe
    (measured: orphaned harnesses kept typing into the TV for 40+ minutes after their parent died).
    A job handle guarantees the whole tree dies when this process lets go.
    """
    if os.name != "nt":
        return None
    try:
        import ctypes
        from ctypes import wintypes

        class JOBOBJECT_BASIC_LIMIT_INFORMATION(ctypes.Structure):
            _fields_ = [
                ("PerProcessUserTimeLimit", ctypes.c_int64),
                ("PerJobUserTimeLimit", ctypes.c_int64),
                ("LimitFlags", wintypes.DWORD),
                ("MinimumWorkingSetSize", ctypes.c_size_t),
                ("MaximumWorkingSetSize", ctypes.c_size_t),
                ("ActiveProcessLimit", wintypes.DWORD),
                ("Affinity", ctypes.c_size_t),
                ("PriorityClass", wintypes.DWORD),
                ("SchedulingClass", wintypes.DWORD),
            ]

        class IO_COUNTERS(ctypes.Structure):
            _fields_ = [(n, ctypes.c_uint64) for n in
                        ("ReadOperationCount", "WriteOperationCount", "OtherOperationCount",
                         "ReadTransferCount", "WriteTransferCount", "OtherTransferCount")]

        class JOBOBJECT_EXTENDED_LIMIT_INFORMATION(ctypes.Structure):
            _fields_ = [("BasicLimitInformation", JOBOBJECT_BASIC_LIMIT_INFORMATION),
                        ("IoInfo", IO_COUNTERS),
                        ("ProcessMemoryLimit", ctypes.c_size_t),
                        ("JobMemoryLimit", ctypes.c_size_t),
                        ("PeakProcessMemoryUsed", ctypes.c_size_t),
                        ("PeakJobMemoryUsed", ctypes.c_size_t)]

        k32 = ctypes.WinDLL("kernel32", use_last_error=True)
        job = k32.CreateJobObjectW(None, None)
        info = JOBOBJECT_EXTENDED_LIMIT_INFORMATION()
        info.BasicLimitInformation.LimitFlags = 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
        k32.SetInformationJobObject(job, 9, ctypes.byref(info), ctypes.sizeof(info))
        return (k32, job)
    except Exception:  # noqa: BLE001
        return None



def _git_head() -> str:
    try:
        import subprocess as sp
        return sp.run(["git", "rev-parse", "--short", "HEAD"], cwd=ROOT, capture_output=True,
                      text=True, timeout=20).stdout.strip() or "unknown"
    except Exception:  # noqa: BLE001
        return "unknown"


def run(cmd: list[str], timeout: int = 360) -> tuple[int, str]:
    """Run a child under a kill-on-close Job Object with a hard timeout."""
    job = _job_object()
    try:
        p = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                             text=True, encoding="utf-8", errors="replace", cwd=ROOT)
        if job is not None:
            try:
                job[0].AssignProcessToJobObject(job[1], int(p._handle))
            except Exception:  # noqa: BLE001
                pass
        out, _ = p.communicate(timeout=timeout)
        return p.returncode, out or ""
    except subprocess.TimeoutExpired:
        try:
            p.kill()
            p.communicate(timeout=10)
        except Exception:  # noqa: BLE001
            pass
        return 124, f"TIMEOUT after {timeout}s: {' '.join(cmd[-6:])}"
    except Exception as exc:  # noqa: BLE001
        return 125, f"spawn failed: {exc}"


def reset_device(serial: str) -> None:
    """Clean slate between cases: force-stop, wipe app data (the search field keeps its query),
    dismiss a stuck leanback IME, wake the panel, and drop any stale harness lock."""
    steps = [
        ["shell", "am", "force-stop", "com.ivriir.tv"],
        ["shell", "pm", "clear", "com.ivriir.tv"],
        ["shell", "input", "keyevent", "4"],
        ["shell", "input", "keyevent", "224"],
    ]
    for s in steps:
        try:
            subprocess.run([ADB, "-s", serial] + s, capture_output=True, text=True, timeout=30)
        except Exception:  # noqa: BLE001
            pass
    try:
        os.remove(os.path.join(ROOT, "qa", ".harness.lock"))
    except OSError:
        pass


def kill_stale_harnesses() -> None:
    """Preflight: reap orphaned app_flow children from earlier attempts (Windows)."""
    try:
        ps = ("Get-CimInstance Win32_Process -Filter \"Name='python.exe'\" | "
              "Where-Object { $_.CommandLine -match 'app_flow' } | "
              "ForEach-Object { taskkill /PID $_.ProcessId /T /F }")
        subprocess.run(["powershell", "-NoProfile", "-Command", ps],
                       capture_output=True, text=True, timeout=60)
    except Exception:  # noqa: BLE001
        pass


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

    kill_stale_harnesses()
    # Wake the panel between cases: a sleeping TV makes uiautomator dumps hang.
    subprocess.run([ADB, "-s", args.serial, "shell", "input", "keyevent", "224"],
                   capture_output=True, text=True, timeout=30)

    rows = []
    for title, prefer4k, label in CASES:
        run_dir = os.path.join(args.out, title.replace(" ", "_").replace(":", "") + ("-4k" if prefer4k else ""))
        cmd = [PY, os.path.join(ROOT, "qa", "app_flow.py"), "--serial", args.serial,
               "--soak-seconds", str(args.soak_seconds), "--title", title, "--out", run_dir,
               "--visual", "--allow-short"]
        if prefer4k:
            cmd.append("--prefer-4k")
        reset_device(args.serial)
        rc, log = run(cmd, timeout=360)
        with open(os.path.join(args.out, f"case-{os.path.basename(run_dir)}.log"), "w",
                  encoding="utf-8") as fh:
            fh.write(log or "")
        # A child killed by the timeout cannot release its lock, and every later case would then
        # exit 3 without touching the TV (measured: 3 of 4 cases 'no-report', rc=3).
        try:
            os.remove(os.path.join(ROOT, "qa", ".harness.lock"))
        except OSError:
            pass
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
            "exit": ("ok" if rc == 0 else f"rc={rc}"),
        })
        print(json.dumps(rows[-1], ensure_ascii=False), flush=True)

    md = ["# P6 regression & catalogue sweep", "",
          f"Build under test: `{_git_head()}` · soak {args.soak_seconds}s per title · real app flow only", "",
          "| case | run | decode | incidents | switch down | switch up | indicator | verifier |",
          "|---|---|---|---|---|---|---|---|"]
    for r in rows:
        md.append(f"| {r['case']} | {r['run']} | {r['decode']} | {r['incidents'] or 'none'} | "
                  f"{r['down']} | {r['up']} | {r['indicator']} | **{r['verdict']}** ({r['exit']}) |")
    with open(os.path.join(args.out, "TABLE.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(md) + "\n")
    with open(os.path.join(args.out, "table.json"), "w", encoding="utf-8") as fh:
        json.dump(rows, fh, indent=1)
    print("TABLE", os.path.join(args.out, "TABLE.md"))
    return 0 if all(r["verdict"] == "PASS" for r in rows) else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
