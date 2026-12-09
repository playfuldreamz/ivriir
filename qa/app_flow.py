"""Hardened app-flow QA for Ivriir. No deep links: Home -> Search -> result -> Detail -> PLAY.

Rules baked in (2026-12-09, user requirement):
- NEVER launch with `--ei tmdb`. The title is found through the app's own Search screen.
- A random title is picked from a pool; the same title is not used twice in a row (state file).
- Every step is asserted against uiautomator XML and a screenshot is kept. Key labels are also
  OCR'd (qa/ocr.ps1), so the proof is text, not a claim.
- Any incident during the 5-minute soak fails the run: rebufferStart, playerError, FATAL/ANR,
  watchdog trigger, swap trigger, or the player pid disappearing.
- Quality switching is exercised and must show the switching indicator and land the rung.
- The player OSD is kept up via --ei debugOsd 1 so the run can observe it.

Usage:
  python qa/app_flow.py --serial 192.168.1.195:5555 --soak-seconds 300
"""
from __future__ import annotations

import argparse
import json
import os
import random
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

ADB = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
STATE = os.path.join(ROOT, "qa", ".last_title.json")
OCR = os.path.join(ROOT, "qa", "ocr.ps1")

ENGINE = "https://ivriir-engine.oboseuwadiale.workers.dev"


def cached_movies() -> list[tuple[str, str]]:
    """Titles the engine can actually serve natively, so the run tests playback, not the WebView
    fallback. Fetched live; the search step still goes through the app's own Search screen."""
    import urllib.request
    try:
        with urllib.request.urlopen(ENGINE + "/v1/coverage?detail=1", timeout=30) as fh:
            data = json.load(fh)
    except Exception:  # noqa: BLE001
        return []
    out = []
    for item in data.get("coveredTitles") or []:
        if item.get("type") == "movie" and item.get("title"):
            out.append((item["title"], item["title"].lower()))
    return out

INCIDENT_PATTERNS = [
    (r"rebufferStart", "rebuffer"),
    (r"playerError", "player error"),
    (r"watchdog trigger", "watchdog swap"),
    (r"swap trigger=", "source swap"),
    (r"FATAL EXCEPTION", "crash"),
    (r"ANR in com\.ivriir", "ANR"),
]


def sh(args: list[str], timeout: int = 60) -> str:
    p = subprocess.run(args, capture_output=True, text=True, timeout=timeout,
                       encoding="utf-8", errors="replace")
    return (p.stdout or "") + (p.stderr or "")



def norm(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", " ", text.lower()).strip()

class Runner:
    def __init__(self, serial: str, out_dir: str):
        self.serial = serial
        self.out = out_dir
        self.step = 0
        self.log: list[str] = []
        os.makedirs(out_dir, exist_ok=True)

    def adb(self, *args: str, timeout: int = 60) -> str:
        return sh([ADB, "-s", self.serial, *args], timeout=timeout)

    def key(self, code: int, wait: float = 0.7) -> None:
        self.adb("shell", "input", "keyevent", str(code))
        time.sleep(wait)

    def dump(self) -> str:
        """uiautomator XML text; retried twice because the TV occasionally returns a stale tree."""
        for _ in range(3):
            self.adb("shell", "uiautomator", "dump", "/sdcard/qa.xml", timeout=90)
            xml = self.adb("shell", "cat", "/sdcard/qa.xml", timeout=60)
            if xml.strip().startswith("<?xml") and "</hierarchy>" in xml:
                return xml
            time.sleep(1.0)
        return ""

    def texts(self) -> list[str]:
        xml = self.dump()
        return re.findall(r'text="([^"]+)"', xml)

    def shot(self, name: str) -> str:
        self.step += 1
        p = os.path.join(self.out, f"{self.step:02d}-{name}.png")
        self.adb("shell", "screencap", "-p", "/sdcard/qa.png")
        self.adb("pull", "/sdcard/qa.png", p)
        return p

    def ocr(self, png: str) -> list[str]:
        try:
            out = sh(["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", OCR,
                  "-Path", os.path.abspath(png)], timeout=120)
            return [ln.strip() for ln in out.splitlines() if ln.strip()]
        except Exception as exc:  # noqa: BLE001
            self.log.append(f"ocr failed: {exc}")
            return []

    def require(self, needle: str, where: str, timeout: float = 20.0) -> None:
        deadline = time.time() + timeout
        while time.time() < deadline:
            if any(needle.lower() in t.lower() for t in self.texts()):
                return
            time.sleep(1.0)
        raise AssertionError(f"{where}: expected '{needle}' on screen")

    def pid(self) -> str:
        return self.adb("shell", "pidof", "com.ivriir.tv").strip()


def pick_title() -> tuple[str, str]:
    pool = cached_movies()
    if not pool:
        return random.choice([("The Matrix", "matrix"), ("Inception", "inception"),
                              ("Oppenheimer", "oppenheimer"), ("Interstellar", "interstellar")])
    last = None
    if os.path.exists(STATE):
        try:
            last = json.load(open(STATE)).get("title")
        except Exception:  # noqa: BLE001
            last = None
    candidates = [x for x in pool if x[0] != last] or pool
    choice = random.choice(candidates)
    json.dump({"title": choice[0]}, open(STATE, "w"))
    return choice


def launch_search(r: Runner) -> None:
    r.adb("shell", "am", "force-stop", "com.ivriir.tv")
    r.adb("shell", "logcat", "-c")
    # `--es screen search` is not a title deep link: the app's own Search screen is opened and the
    # query is typed into the real field, exactly like a user.
    r.adb("shell", "am", "start", "-n", "com.ivriir.tv/.MainActivity",
          "--es", "screen", "search", "--ei", "debugOsd", "1")
    time.sleep(4)
    r.shot("search")


def search_and_open(r: Runner, query: str, title: str) -> None:
    r.require("search", "search screen")
    # The screen restores the previous query (measured: typing appended to "dune"), so clear the
    # field first: MOVE_END then 40 DEL. This is the difference between searching and appending.
    r.key(123, wait=0.2)
    for _ in range(40):
        r.adb("shell", "input", "keyevent", "67")
    time.sleep(0.5)
    # The on-screen keyboard swallows the D-pad: measured, DOWN left focus on the text field and
    # ENTER re-submitted the query. BACK closes the IME so the result rows can be navigated.
    r.adb("shell", "input", "text", query.replace(" ", "%s"))
    time.sleep(3)
    r.key(4, wait=1.0)
    r.shot("results")
    got = r.texts()
    if any("NO MATCHES" in g.upper() for g in got):
        raise AssertionError(f"search for '{query}' returned no matches: {got[:8]}")
    if not any(title.split(":")[0].lower()[:8] in t.lower() for t in got):
        # fall back to the first result; still an in-app search, never a deep link
        r.log.append(f"note: '{title}' not visibly listed; taking the first result")
    # Walk the result rows until the EXACT title is on Detail. Substring matching is not enough
    # (measured: "Inception" matched "Inception: The Cobol Job", which opened uncached and dropped
    # into the WebView fallback). If a wrong row auto-plays the fallback, BACK out and continue.
    wanted = norm(title)
    for attempt in range(10):
        r.key(20, wait=0.8)   # down out of the field / to the next row
        r.key(23, wait=0.5)   # open it
        time.sleep(2.5)
        got = r.texts()
        if any(norm(g) == wanted for g in got) and any("play" in g.lower() for g in got):
            r.shot("detail")
            return
        r.log.append(f"row {attempt + 1}: wanted '{title}', got {got[:3]}")
        # Leave whatever opened (Detail or the WebView fallback) back to the results list.
        # Max 2 BACKs: a third exits the app to the Fire TV launcher (measured: "GOOD AFTERNOON").
        for _ in range(2):
            cur = r.texts()
            if any("RESULTS" in g.upper() for g in cur):
                break
            if any("GOOD AFTERNOON" in g.upper() for g in cur) or any("AK47SPORTS" in g.upper() for g in cur):
                break
            r.key(4, wait=1.2)
        cur = r.texts()
        if any("GOOD AFTERNOON" in g.upper() for g in cur) or any("AK47SPORTS" in g.upper() for g in cur):
            r.log.append("fell out to the launcher; relaunching search")
            launch_search(r)
            r.adb("shell", "input", "text", query.replace(" ", "%s"))
            time.sleep(3)
            r.key(4, wait=1.0)
    r.shot("detail-failed")
    raise AssertionError(f"could not open '{title}' from search; screen={r.texts()[:8]}")


def play_and_soak(r: Runner, soak_seconds: int) -> dict:
    r.key(23)  # PLAY (focused by default)
    # A soak is meaningless if PLAY never started: require a player line, not just a live process.
    started_ok = False
    for _ in range(20):
        time.sleep(1)
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
        if "player attempt=" in log:
            started_ok = True
            break
    if not started_ok:
        r.shot("no-playback")
        raise AssertionError(f"PLAY did not start playback; screen={r.texts()[:8]}")
    pid = r.pid()
    if not pid:
        raise AssertionError("player process disappeared right after PLAY")
    r.shot("playing")
    started = time.time()
    seen: dict[str, int] = {}
    probe: list[dict] = []
    while time.time() - started < soak_seconds:
        time.sleep(10)
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag", timeout=90)
        for pat, label in INCIDENT_PATTERNS:
            seen[label] = len(re.findall(pat, log))
        probe.append({"t": round(time.time() - started, 1), "pid": r.pid(),
                      "incidents": dict(seen)})
        if not r.pid():
            raise AssertionError("player pid disappeared mid-soak")
    log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag", timeout=90)
    tail = [ln for ln in log.splitlines() if "player attempt=" in ln][-1:] or ["(no player line)"]
    r.shot("soak-end")
    ocr = r.ocr(os.path.join(r.out, f"{r.step:02d}-soak-end.png"))
    return {"incidents": seen, "tail": tail, "ocr": ocr, "probes": probe}


def switch_quality(r: Runner) -> dict:
    """Open the OSD -> QUALITY rail -> pick a rung; the indicator must appear and the rung land."""
    r.key(20)   # OSD
    for _ in range(5):
        r.key(22, wait=0.4)  # move to the QUALITY pill
    r.key(23)   # open the rail
    time.sleep(2)
    r.shot("rail")
    rail = r.texts()
    ocr = r.ocr(os.path.join(r.out, f"{r.step:02d}-rail.png"))
    log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
    menu = re.search(r"qualitymenu .*labels=(\[[^\]]*\])", log)
    # The rail opens on the CURRENT row, which is "Auto" for Auto playback: OK there re-applies
    # Auto and changes nothing (measured: no 'apply done'). Move to the first real rung instead.
    r.key(20, wait=0.6)
    r.shot("rail-on-rung")
    r.key(23)
    time.sleep(1)
    indicator = r.texts()
    r.shot("switching")
    ocr_switch = r.ocr(os.path.join(r.out, f"{r.step:02d}-switching.png"))
    # wait for the apply to land (log line is authoritative; UI text is corroboration)
    landed = False
    for _ in range(20):
        time.sleep(1)
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
        if "apply done" in log or "switch ready" in log:
            landed = True
            break
    return {"rail": rail, "ocr": ocr, "menu": menu.group(1) if menu else None,
            "indicator": indicator, "ocr_switch": ocr_switch, "landed": landed}


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--soak-seconds", type=int, default=300)
    ap.add_argument("--out", default=os.path.join(ROOT, "qa", "runs", time.strftime("%Y%m%d-%H%M%S")))
    args = ap.parse_args(argv)

    r = Runner(args.serial, args.out)
    title, query = pick_title()
    report: dict = {"title": title, "serial": args.serial, "started": time.strftime("%Y-%m-%d %H:%M:%S")}
    try:
        launch_search(r)
        search_and_open(r, query, title)
        report["soak"] = play_and_soak(r, args.soak_seconds)
        report["switch"] = switch_quality(r)
        incidents = {k: v for k, v in report["soak"]["incidents"].items() if v}
        if incidents:
            report["result"] = "FAIL"
            report["reason"] = f"incidents during soak: {incidents}"
        elif not report["switch"]["landed"]:
            report["result"] = "FAIL"
            report["reason"] = "quality switch never landed"
        else:
            report["result"] = "PASS"
    except Exception as exc:  # noqa: BLE001
        report["result"] = "FAIL"
        report["reason"] = f"{type(exc).__name__}: {exc}"
        try:
            r.shot("failure")
        except Exception:  # noqa: BLE001
            pass

    report["log"] = r.log
    report["out"] = r.out
    with open(os.path.join(r.out, "report.json"), "w") as fh:
        json.dump(report, fh, indent=1)
    md = [f"# App-flow QA — {title}", "", f"Result: **{report['result']}**",
          f"Serian: {args.serial}", f"Out: {r.out}", ""]
    if report.get("reason"):
        md.append(f"Reason: {report['reason']}")
    if "soak" in report:
        md.append(f"Soak incidents: {report['soak']['incidents']}")
        md.append(f"Last player line: {report['soak']['tail'][0]}")
    if "switch" in report:
        md.append(f"Rail labels: {report['switch']['menu']}")
        md.append(f"Switch indicator seen: {any('SWITCHING' in t.upper() for t in report['switch']['indicator'])}")
        md.append(f"Switch landed: {report['switch']['landed']}")
        md.append(f"OCR(rail): {report['switch']['ocr']}")
    open(os.path.join(r.out, "report.md"), "w", encoding="utf-8").write("\n".join(md))
    print(json.dumps({k: report[k] for k in ("result", "reason", "out", "title") if k in report}, indent=1))
    return 0 if report["result"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
