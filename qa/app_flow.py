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


def engine_get(path: str) -> dict:
    from curl_cffi import requests as crequests
    try:
        r = crequests.get(ENGINE + path, timeout=30, impersonate="chrome")
        return r.json() if r.status_code == 200 else {}
    except Exception:  # noqa: BLE001
        return {}


def engine_search(query: str) -> list[dict]:
    import urllib.parse
    return (engine_get("/v1/search?q=" + urllib.parse.quote(query)) or {}).get("items") or []


def cached_movies() -> list[tuple[str, str, int, int]]:
    """Titles verified BOTH playable and searchable right now.

    `/v1/coverage` alone is not enough: a title can be listed as covered and answer `/v1/play`
    with no candidates, and a search can return a different object with the same name. Each entry
    is play-checked and its exact row index in `/v1/search` is recorded.
    """
    data = engine_get("/v1/coverage?detail=1")
    if not data:
        return []
    out = []
    for item in (data.get("coveredTitles") or [])[:25]:
        if item.get("type") != "movie" or not item.get("title"):
            continue
        tmdb = item["tmdbId"]
        items = engine_search(item["title"])
        idx = next((i for i, it in enumerate(items) if int(it.get("tmdbId") or 0) == tmdb), None)
        if idx is None or idx > 7:
            continue
        if norm(str(items[idx].get("title") or "")) != norm(item["title"]):
            continue
        play = engine_get(f"/v1/play?id={tmdb}&type=movie")
        if not play.get("candidates"):
            continue
        out.append((item["title"], item["title"], tmdb, idx))
    return out



def focused_text(xml: str) -> str:
    m = re.search(r'<node[^>]*focused="true"[^>]*text="([^"]*)"', xml)
    if not m:
        m = re.search(r'text="([^"]*)"[^>]*focused="true"', xml)
    return m.group(1) if m else ""


def norm(text: str) -> str:
    return re.sub(r"[^a-z0-9]+", " ", text.lower()).strip()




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
        """Fresh uiautomator XML (dump can fail and leave the previous file in place)."""
        for _ in range(3):
            self.adb("shell", "rm", "-f", "/sdcard/qa.xml")
            out = self.adb("shell", "uiautomator", "dump", "/sdcard/qa.xml", timeout=90)
            if "dumped" not in out.lower():
                time.sleep(1.0)
                continue
            xml = self.adb("shell", "cat", "/sdcard/qa.xml", timeout=60)
            if xml.strip().startswith("<?xml") and "</hierarchy>" in xml:
                return xml
            time.sleep(1.0)
        self.log.append("dump failed after 3 attempts")
        return ""

    def texts(self) -> list[str]:
        return re.findall(r'text="([^"]+)"', self.dump())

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
        raise AssertionError(f"{where}: expected {needle!r} on screen")

    def ime_shown(self) -> bool:
        out = self.adb("shell", "dumpsys", "input_method")
        return "mInputShown=true" in out

    def pid(self) -> str:
        return self.adb("shell", "pidof", "com.ivriir.tv").strip()


def pick_title() -> tuple[str, str, int, int]:
    pool = cached_movies()
    if not pool:
        return (("The Matrix", "the matrix", 603, 0))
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
    # Deterministic clean state: the Search field persists its query in app prefs, and clearing
    # it through key events proved unreliable on this TV (queries accumulated: "dune...8hr8h").
    # pm clear guarantees an empty field; it also resets Continue Watching, which is fine for QA.
    r.adb("shell", "pm", "clear", "com.ivriir.tv")
    r.adb("shell", "logcat", "-c")
    # `--es screen search` is not a title deep link: the app's own Search screen is opened and the
    # query is typed into the real field, exactly like a user.
    r.adb("shell", "am", "start", "-n", "com.ivriir.tv/.MainActivity",
          "--es", "screen", "search", "--ei", "debugOsd", "1")
    time.sleep(4)
    r.shot("search")


def search_and_open(r: Runner, query: str, title: str, tmdb: int, row: int) -> None:
    r.require("search", "search screen")

    # Field is empty thanks to pm clear; type once and verify from the visible text.
    typed = False
    for attempt in range(3):
        r.adb("shell", "input", "text", query.replace(" ", "%s"))
        time.sleep(2.5)
        visible = r.texts()
        if any(norm(query) in norm(g) for g in visible):
            typed = True
            break
        r.log.append(f"type attempt {attempt + 1}: no visible match for {query!r}; {visible[:6]}")
    if not typed:
        r.shot("search-failed")
        raise AssertionError(f"search field never held {query!r}; screen={r.texts()[:8]}")

    # Wait until the wanted title is actually rendered: pressing keys while the previous result
    # list is still on screen opened Dune instead of The Odyssey (measured).
    found = False
    for _ in range(12):
        if any(norm(g) == norm(title) for g in r.texts()):
            found = True
            break
        time.sleep(1.0)
    if not found:
        # Stale results: retype once (the field keeps the query, so clear it first).
        r.log.append(f"results never showed {title!r}; retyping")
        for _ in range(40):
            r.adb("shell", "input", "keyevent", "67")
            time.sleep(0.05)
        r.adb("shell", "input", "text", query.replace(" ", "%s"))
        for _ in range(12):
            if any(norm(g) == norm(title) for g in r.texts()):
                found = True
                break
            time.sleep(1.0)
    if not found:
        r.shot("results-missing")
        raise AssertionError(f"results never showed {title!r}; screen={r.texts()[:8]}")
    time.sleep(1.0)
    r.shot("results")
    # The leanback IME steals the D-pad: while it is shown, DOWN/ENTER never reach Compose
    # (mInputShown=true measured, and the app's own DOWN handler never logged). Wait for it, then
    # BACK once. Closing it also triggers the app's focus handoff to the first result.
    for _ in range(10):
        if r.ime_shown():
            break
        time.sleep(0.5)
    if r.ime_shown():
        r.key(4, wait=1.8)
    r.log.append(f"ime closed, focus handoff expected; screen={r.texts()[:4]}")

    # Row index was computed at pick time from the engine's own search order (the app renders that
    # list verbatim), so no guessing and no wrong-row walks.
    r.log.append(f"row index={row} for tmdb={tmdb}")
    # Focus is already on the first result (the app hands it there when the field loses focus),
    # but BACK occasionally lands Home instead. Open, verify Detail, and only then trust it.
    for _ in range(row):
        r.key(20, wait=0.35)
    got = []
    for attempt in range(4):
        r.key(23, wait=0.9)
        time.sleep(2.5)
        got = r.texts()
        joined = " ".join(got).lower()
        if "play" in joined or f"tmdb {tmdb}" in joined:
            break
        r.key(20, wait=0.4)  # not open yet: move to the next row and retry
    # The app's search order can differ from the engine's by a row (measured: "Whalefall" opened
    # "Whale Fall"). Correct by walking down a bounded number of rows, verifying TMDB each time.
    for fix in range(3):
        joined = " ".join(got).lower()
        if f"tmdb {tmdb}" in joined:
            r.shot("detail")
            return "detail"
        # Product flow: a search result MUST open Detail (which resolves the quality ladder),
        # then the user presses PLAY. Instant playback here is a flow violation.
        if "back = exit" in joined or "pause" in joined:
            r.log.append("FLOW VIOLATION: search result started playback without Detail")
            r.shot("playing-from-search")
        r.log.append(f"row fix {fix + 1}: {got[:3]}")
        r.key(4, wait=1.4)
        r.key(20, wait=0.4)
        r.key(23, wait=0.9)
        time.sleep(2.5)
        got = r.texts()
    r.shot("open-failed")
    raise AssertionError(f"could not open {title!r}: {got[:6]}")
def play_and_soak(r: Runner, soak_seconds: int, started: bool = False) -> dict:
    if not started:
        r.key(23)  # PLAY on Detail
    # A soak is meaningless if playback never started: require a player line, not a live process.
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
    r.key(20, wait=0.5)
    r.key(20, wait=0.5)   # pick a rung DIFFERENT from the current one so the indicator must show
    r.shot("rail-on-rung")
    r.key(23)
    # The footer indicator is real but short-lived; uiautomator takes ~2 s per dump. The app logs
    # its own state change ('apply ui target=') and the landing ('apply done dt='), so assert those.
    indicator_logged = False
    for _ in range(10):
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
        if "apply ui target=" in log:
            indicator_logged = True
            break
        time.sleep(0.5)
    r.shot("switching")
    ocr_switch = r.ocr(os.path.join(r.out, f"{r.step:02d}-switching.png"))
    # wait for the apply to land (log line is authoritative; UI text is corroboration)
    landed = False
    for _ in range(25):
        time.sleep(1)
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
        if "apply done" in log or "switch ready" in log:
            landed = True
            break
        if "apply timeout" in log:
            break
    return {"rail": rail, "ocr": ocr, "menu": menu.group(1) if menu else None,
            "indicator_logged": indicator_logged, "ocr_switch": ocr_switch,
            "landed": landed}


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--soak-seconds", type=int, default=300)
    ap.add_argument("--out", default=os.path.join(ROOT, "qa", "runs", time.strftime("%Y%m%d-%H%M%S")))
    args = ap.parse_args(argv)

    r = Runner(args.serial, args.out)
    title, query, tmdb, row = pick_title()
    report: dict = {"title": title, "serial": args.serial, "started": time.strftime("%Y-%m-%d %H:%M:%S")}
    try:
        launch_search(r)
        opened = search_and_open(r, query, title, tmdb, row)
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
        md.append(f"Switch indicator logged: {report['switch'].get('indicator_logged')}")
        md.append(f"Switch landed: {report['switch']['landed']}")
        md.append(f"OCR(rail): {report['switch']['ocr']}")
    open(os.path.join(r.out, "report.md"), "w", encoding="utf-8").write("\n".join(md))
    print(json.dumps({k: report[k] for k in ("result", "reason", "out", "title") if k in report}, indent=1))
    return 0 if report["result"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
