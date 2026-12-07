#!/usr/bin/env python3
"""Print only new IvriirDiag lines since the last call.

Why: the app logs dozens of lines per second during a swap, so the interesting
lines scroll away and a person (or an agent) ends up re-reading the whole buffer
and missing the change. This keeps a small cursor per tag set in a state file and
prints the delta, so one run = one change.

Usage:
  python qa/logcat_diff.py                    # delta since the last run
  python qa/logcat_diff.py --reset            # forget the cursor, start from now
  python qa/logcat_diff.py --grep swap        # only lines containing a word
  python qa/logcat_diff.py --serial emulator-5554 --tags IvriirDiag
"""
import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile

def _find_adb() -> str:
    env = os.environ.get("ADB")
    if env:
        return env
    on_path = shutil.which("adb")
    if on_path:
        return on_path
    win = r"C:\Users\obose\AppData\Local\Android\Sdk\platform-tools\adb.exe"
    if os.name == "posix" and not os.path.exists(win):
        # WSL: run the Windows binary through the interop mount.
        drive, rest = win[0].lower(), win[2:].replace("\\", "/")
        return f"/mnt/{drive}{rest}"
    return win


ADB = _find_adb()
STATE = os.path.join(tempfile.gettempdir(), "ivriir-logcat-diff.json")
LINE = re.compile(r"^\d\d-\d\d \d\d:\d\d:\d\d\.\d+ +\d+ +\d+ ([VDIWEF]) ([^:]+): (.*)$")


def adb(args: list[str]) -> str:
    r = subprocess.run([ADB, *args], capture_output=True, text=True, errors="replace")
    if r.returncode != 0:
        # Never swallow this: a bad option used to look like "no new lines".
        raise SystemExit(f"adb failed ({r.returncode}): {r.stderr.strip()[:300]}")
    return r.stdout


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial")
    ap.add_argument("--tags", default="IvriirDiag")
    ap.add_argument("--grep")
    ap.add_argument("--reset", action="store_true")
    ap.add_argument("--tail", type=int, default=2000, help="lines of buffer to read")
    a = ap.parse_args()

    serial = ["-s", a.serial] if a.serial else []
    if a.reset:
        if os.path.exists(STATE):
            os.remove(STATE)
        print("cursor reset", file=sys.stderr)
        return 0

    # `-s Tag` (space), not `-s:Tag`: adb 41 rejects the colon form as an unknown option.
    tag_args = [x for t in a.tags.split(",") for x in ("-s", t.strip())]
    raw = adb([*serial, "logcat", "-d", "-t", str(a.tail), *tag_args])
    # adb on Windows ends lines with CRLF; a stray \\r would stick to the timestamp key.
    lines = [ln.rstrip("\r") for ln in raw.splitlines() if ln.strip()]

    key = f"{a.serial or 'default'}|{a.tags}"
    seen = {}
    if os.path.exists(STATE):
        try:
            seen = json.load(open(STATE))
        except (OSError, ValueError):
            seen = {}
    cursor = seen.get(key, {})
    last_ts, last_count = cursor.get("ts", ""), cursor.get("count", 0)

    # Count how many identical (ts, line) rows the cursor already consumed: identical
    # timestamps and messages are common (per-second pstate), so a timestamp alone
    # would drop real repeats.
    counts = {}
    new = []
    for ln in lines:
        m = LINE.match(ln)
        if not m:
            continue
        ts = ln.split()[0:2]
        ts = " ".join(ts)
        ident = (ts, ln)
        counts[ident] = counts.get(ident, 0) + 1
        if ts < last_ts:
            continue
        if ts == last_ts and counts[ident] <= last_count:
            continue
        if a.grep and a.grep.lower() not in ln.lower():
            continue
        new.append(ln)

    if lines:
        last = next((ln for ln in reversed(lines) if LINE.match(ln)), lines[-1])
        last_ts = " ".join(last.split()[0:2])
        last_ident = (last_ts, last)
        last_count = counts.get(last_ident, 1)
    seen[key] = {"ts": last_ts, "count": last_count}
    try:
        json.dump(seen, open(STATE, "w"))
    except OSError:
        pass

    for ln in new:
        print(ln)
    print(f"-- {len(new)} new line(s) --", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
