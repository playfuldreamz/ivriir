#!/usr/bin/env python3
"""Assert what the app says is on screen, alongside a screenshot.

Why: a screenshot shows what it LOOKS like; this shows what the UI tree SAYS, as
pass/fail with a diff. It is complementary: it cannot catch a visual bug (the
242 px overlay strip had sane bounds), and a screenshot cannot cheaply prove
"the menu is open and 1080p is selected". Run both in one step.

Usage:
  python qa/ui_assert.py --serial emulator-5554 home
  python qa/ui_assert.py --serial emulator-5554 --contains "UPDATE" home
  python qa/ui_assert.py --serial emulator-5554 list     # print every node, no assert

Checks are named; each returns (ok, detail). Add one by writing a function and
putting it in CHECKS.
"""
import argparse
import os
import re
import shutil
import subprocess
import sys

XML = "/sdcard/ui-assert.xml"


def find_adb() -> str:
    env = os.environ.get("ADB")
    if env:
        return env
    on_path = shutil.which("adb")
    if on_path:
        return on_path
    win = r"C:\Users\obose\AppData\Local\Android\Sdk\platform-tools\adb.exe"
    if os.name == "posix" and not os.path.exists(win):
        return f"/mnt/{win[0].lower()}{win[2:].replace(chr(92), '/')}"
    return win


ADB = find_adb()
ATTR = re.compile(r'(\w[\w-]*)="([^"]*)"')


class Node:
    def __init__(self, attrs: dict[str, str]):
        self.a = attrs

    def __getattr__(self, k):
        return self.a.get(k, "")

    @property
    def label(self) -> str:
        return self.text or self.a.get("content-desc", "")

    @property
    def focused(self) -> bool:
        return self.a.get("focused") == "true"


def adb(serial: str | None, *args: str) -> str:
    r = subprocess.run([ADB, *(["-s", serial] if serial else []), *args],
                       capture_output=True, text=True, errors="replace")
    if r.returncode != 0:
        raise SystemExit(f"adb failed ({r.returncode}): {r.stderr.strip()[:300]}")
    return r.stdout


def dump(serial: str | None) -> list[Node]:
    adb(serial, "shell", "uiautomator", "dump", XML)
    raw = adb(serial, "shell", "cat", XML).replace("\r", "")
    return [Node(dict(ATTR.findall(m))) for m in re.findall(r"<node[^>]*>", raw)]


# ---- checks ------------------------------------------------------------------

def check_home(nodes, args):
    labels = [n.label for n in nodes if n.label]
    focused = [n.label for n in nodes if n.focused]
    # Case-insensitive: the Signal Guide header uses mono uppercase ("SEARCH").
    missing = [want for want in ["IVRIIR", "Search"]
               if not any(want.lower() in l.lower() for l in labels)]
    if missing:
        return False, f"missing on Home: {missing}; saw {labels[:12]}"
    if len(focused) > 1:
        return False, f"more than one focused node: {focused}"
    return True, f"Home rendered, focus on {focused or ['(none)']}"


def check_no_error(nodes, args):
    bad = [n.label for n in nodes if re.search(r"application error|client-side exception|exception occurred", n.label, re.I)]
    return (not bad), (f"error text on screen: {bad[:3]}" if bad else "no error text on screen")


CHECKS = {
    "home": check_home,
    "no-error": check_no_error,
}


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial")
    ap.add_argument("--contains", action="append", default=[],
                    help="extra: some node label must contain this text")
    ap.add_argument("--list", action="store_true", help="print every labelled node and exit")
    ap.add_argument("checks", nargs="*", default=None)
    a = ap.parse_args()
    nodes = dump(a.serial)
    if a.list or not a.checks:
        for n in nodes:
            if n.label:
                print(("F " if n.focused else "  ") + repr(n.label[:100]))
        return 0
    failed = 0
    for name in a.checks:
        fn = CHECKS.get(name)
        if not fn:
            print(f"FAIL {name}: unknown check (have {', '.join(CHECKS)})")
            failed += 1
            continue
        ok, detail = fn(nodes, a)
        print(f"{'PASS' if ok else 'FAIL'} {name}: {detail}")
        failed += 0 if ok else 1
    for want in a.contains:
        hit = [n.label for n in nodes if want.lower() in n.label.lower()]
        print(f"{'PASS' if hit else 'FAIL'} contains {want!r}: {hit[:2] or 'nothing'}")
        failed += 0 if hit else 1
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
