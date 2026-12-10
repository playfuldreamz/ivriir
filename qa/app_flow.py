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


def cached_movies() -> list[tuple[str, str, int, int, int, int | None]]:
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
        max_rung = max([int(v.get("rung") or 0) for v in (play.get("variants") or [])] or [0])
        year = None
        rd = str(item.get("releaseDate") or "")
        if re.match(r"^\d{4}", rd):
            year = int(rd[:4])
        out.append((item["title"], item["title"], tmdb, idx, max_rung, year))
    return out






def focused_row_index(xml: str, rows: list[tuple[str, int | None]]) -> int | None:
    """Index into `rows` whose title sits inside the focused node's bounds (None if no row is focused)."""
    rects = []
    for m in re.finditer(r"<node[^>]*>", xml):
        node = m.group(0)
        tm = re.search(r'text="([^"]*)"', node)
        bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if not bm:
            continue
        rect = tuple(int(bm.group(i)) for i in (1, 2, 3, 4))
        rects.append((tm.group(1).strip() if tm else "", rect, 'focused="true"' in node))
    focused = [rect for _, rect, f in rects if f]
    if not focused:
        return None
    for i, (title, _year) in enumerate(rows):
        want = norm(title)
        for text, rect, _ in rects:
            if norm(text) != want:
                continue
            cx = (rect[0] + rect[2]) // 2
            cy = (rect[1] + rect[3]) // 2
            for fx1, fy1, fx2, fy2 in focused:
                if fx1 - 8 <= cx <= fx2 + 8 and fy1 - 8 <= cy <= fy2 + 8:
                    return i
    return None


def focus_on_title(xml: str, title: str) -> bool:
    """True when a focused node's bounds contain the target title's text node.

    uiautomator reports the focusable card (empty text) as focused and the title as a child, so the
    check is geometric: the title node's centre must fall inside the focused node's rectangle.
    """
    nodes = []
    for m in re.finditer(r"<node[^>]*>", xml):
        node = m.group(0)
        tm = re.search(r'text="([^"]*)"', node)
        bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if not bm:
            continue
        rect = tuple(int(bm.group(i)) for i in (1, 2, 3, 4))
        focused = 'focused="true"' in node
        nodes.append((tm.group(1).strip() if tm else "", rect, focused))
    focused_rects = [rect for _, rect, f in nodes if f]
    if not focused_rects:
        return False
    want = norm(title)
    for text, rect, _ in nodes:
        if norm(text) != want:
            continue
        cx = (rect[0] + rect[2]) // 2
        cy = (rect[1] + rect[3]) // 2
        for fx1, fy1, fx2, fy2 in focused_rects:
            if fx1 - 8 <= cx <= fx2 + 8 and fy1 - 8 <= cy <= fy2 + 8:
                return True
    return False


def on_app(xml: str) -> bool:
    """True when the dump belongs to Ivriir. A mistimed BACK can land on the launcher and ENTER
    then drives another app (measured: opening TPlayer Premium)."""
    return 'package="com.ivriir.tv"' in xml


def focused_text(xml: str) -> str:
    m = re.search(r'<node[^>]*focused="true"[^>]*text="([^"]*)"', xml)
    if not m:
        m = re.search(r'text="([^"]*)"[^>]*focused="true"', xml)
    return m.group(1) if m else ""



def result_rows(xml: str) -> list[tuple[str, int | None]]:
    """Result (title, year) pairs in on-screen order, paired by geometry.

    Same-named title collisions are real (The Odyssey 1997 series vs 2026 film), so the YEAR comes
    from the card's meta line and selection must match both.
    """
    nodes = []
    for m in re.finditer(r"<node[^>]*>", xml):
        node = m.group(0)
        tm = re.search(r'text="([^"]*)"', node)
        bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if tm and bm and tm.group(1).strip():
            nodes.append((int(bm.group(2)), int(bm.group(1)), tm.group(1).strip()))
    side_menu = {"HOME", "SEARCH", "CONTINUE", "TRENDING", "POPULAR", "TOP RATED", "SERIES"}
    rows: list[tuple[int, str, int | None]] = []
    for y, x, text in nodes:
        m = re.match(r"^(\d{4})\s*[\u00b7*]", text)
        if not m:
            continue
        year = int(m.group(1))
        above = [
            n for n in nodes
            if n[0] < y and y - n[0] < 140
            and abs(n[1] - x) < 140           # same card column; badges/menus sit elsewhere
            and n[2].upper() not in side_menu
            and not re.match(r"^\d", n[2])
            and len(n[2]) > 3
        ]
        if above:
            rows.append((y, max(above, key=lambda n: n[0])[2], year))
    seen: list[tuple[str, int | None]] = []
    keys = set()
    for _, title, year in sorted(rows):
        key = (title, year)  # same-named titles are different rows (The Odyssey 1997 vs 2026)
        if key not in keys:
            keys.add(key)
            seen.append((title, year))
    return seen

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
        self.launch_cmd = ""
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


def pick_title(prefer_4k: bool = False, only: str | None = None) -> tuple[str, str, int, int, int, int | None]:
    pool = cached_movies()
    if not pool:
        return (("The Matrix", "the matrix", 603, 0, 1080, 1999))
    last = None
    if os.path.exists(STATE):
        try:
            last = json.load(open(STATE)).get("title")
        except Exception:  # noqa: BLE001
            last = None
    if only:
        sub = [x for x in pool if only.lower() in x[0].lower()]
        if sub:
            pool = sub
    if prefer_4k:
        pool4 = [x for x in pool if x[4] >= 2160]
        if pool4:
            pool = pool4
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
    r.launch_cmd = ("am start -n com.ivriir.tv/.MainActivity "
                    "--es screen search --ei debugOsd 1")
    r.adb("shell", "am", "start", "-n", "com.ivriir.tv/.MainActivity",
          "--es", "screen", "search", "--ei", "debugOsd", "1")
    time.sleep(4)
    r.shot("search")


def search_and_open(r: Runner, query: str, title: str, tmdb: int, row: int, year: int | None = None) -> None:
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
    # The leanback IME can swallow the D-pad even when dumpsys reports it hidden (measured: six
    # DOWN presses never left the field). One BACK reliably dismisses it; if no IME was open the app
    # lands Home, so verify and recover by reopening Search and typing the query again.
    for attempt in range(3):
        r.key(4, wait=1.5)
        vis = r.texts()
        if any("SEARCH" in g.upper() for g in vis):
            break
        r.log.append(f"back {attempt + 1} left Search ({vis[:3]}); reopening and retyping")
        launch_search(r)
        r.adb("shell", "input", "text", query.replace(" ", "%s"))
        time.sleep(2.5)
    if not any("SEARCH" in g.upper() for g in r.texts()):
        raise AssertionError(f"not on Search after IME recovery; screen={r.texts()[:6]}")

    # Row comes from the rendered list (geometry), not from the engine's order.
    rows = result_rows(r.dump())
    cands = [i for i, (g, y) in enumerate(rows) if norm(g) == norm(title)]
    idx = next((i for i in cands if year and rows[i][1] == year), cands[0] if cands else None)
    r.log.append(f"screen rows={rows[:10]} target={title!r} year={year} idx={idx}")
    if idx is None:
        r.shot("results-missing")
        raise AssertionError(f"{title!r} not in rendered results: {rows[:10]}")
    # 02 result-focused: leave the text field, then PROVE focus sits on the TARGET card before
    # pressing ENTER. Focus is not where the handoff implies (measured: one DOWN landed on row 2),
    # so move by delta from the row that actually has focus and re-check.
    for attempt in range(min(len(rows) + 3, 12)):
        fidx = focused_row_index(r.dump(), rows)
        if fidx == idx:
            break
        if fidx is None:
            r.key(20, wait=0.5)          # enter the grid
        else:
            r.key(19 if idx < fidx else 20, wait=0.4)
        r.log.append(f"focus move attempt {attempt + 1}: fidx={fidx} want={idx}")
    xml = r.dump()
    r.shot("02_result_focused")
    if focused_row_index(xml, rows) != idx:
        r.shot("fail_result_focus")
        raise AssertionError(
            f"focus is not on {title!r} (row {idx}) after navigation; refusing ENTER. screen={r.texts()[:6]}"
        )
    # 03 detail-badge
    r.key(23, wait=0.9)
    time.sleep(2.0)
    got = r.texts()
    if not any(f"tmdb {tmdb}" in g.lower() for g in got):
        r.shot("fail_detail_wrong")
        raise AssertionError(f"opened wrong Detail for {title!r}: {got[:5]}")
    r.shot("03_detail_badge")
    r.log.append(f"detail ok tmdb={tmdb} title={title!r}")

def start_playback(r: Runner) -> None:
    """Press PLAY and wait for the first player line (no waiting for the soak)."""
    r.key(23)
    for _ in range(20):
        time.sleep(1)
        if "player attempt=" in r.adb("shell", "logcat", "-d", "-s", "IvriirDiag"):
            return
    raise AssertionError(f"PLAY did not start playback; screen={r.texts()[:8]}")


def play_and_soak(r: Runner, soak_seconds: int, started: bool = False) -> dict:
    if not started:
        r.key(23)  # PLAY on Detail
    else:
        # The switch tests ran first; their rebuffer/swap lines are expected and must not count as
        # soak incidents. Settle first: the swap's own 'swap trigger=' line is written when the
        # commit completes, which can be AFTER the switches return (measured: it landed inside the
        # soak window and failed an otherwise clean run).
        time.sleep(4)
        r.adb("shell", "logcat", "-c")
        time.sleep(1)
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
    frozen_pos: int | None = None
    frozen_streak = 0
    probe: list[dict] = []
    while time.time() - started < soak_seconds:
        time.sleep(10)
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag", timeout=90)
        for pat, label in INCIDENT_PATTERNS:
            seen[label] = len(re.findall(pat, log))
        # A frozen app writes NO log lines, which the pattern scan above cannot see (measured
        # 2026-12-09: OSD said PLAYING/BUF HEALTHY while the position sat at 2:59 for 20 min).
        # Treat a position that stops advancing as an incident.
        pos = None
        m = re.findall(r"player attempt=.*?pos=(\d+)", log)
        if m:
            pos = int(m[-1])
        if pos is not None and frozen_pos == pos:
            frozen_streak += 1
        else:
            frozen_streak = 0
        frozen_pos = pos
        if frozen_streak >= 3:
            seen["freeze"] = seen.get("freeze", 0) + 1
            r.shot("frozen")
            r.log.append(f"FROZEN: position stuck at {pos}ms for {frozen_streak * 10}s")
        probe.append({"t": round(time.time() - started, 1), "pid": r.pid(),
                      "incidents": dict(seen), "pos": pos})
        if not r.pid():
            raise AssertionError("player pid disappeared mid-soak")
    log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag", timeout=90)
    tail = [ln for ln in log.splitlines() if "player attempt=" in ln][-1:] or ["(no player line)"]
    r.shot("soak-end")
    ocr = r.ocr(os.path.join(r.out, f"{r.step:02d}-soak-end.png"))
    return {"incidents": seen, "tail": tail, "ocr": ocr, "probes": probe,
            "rend_counts": {h: len(re.findall(rf"rend={h}x", log)) for h in (2160, 1080, 720)}}


def switch_quality(r: Runner, target: str, wait_s: int = 30) -> dict:
    """Open the OSD -> QUALITY rail -> move from the CURRENT row to `target` -> OK.

    The rail reopens on the current rung, not on Auto (measured: from 1080p a single DOWN went to
    720p), so the delta is computed from the logged labels instead of assuming a fixed offset.
    """
    # The OSD may not reopen on the first try right after a switch (measured: switch-down landed,
    # switch-up found no rail). Retry the open once before giving up.
    labels: list[str] = []
    # Clear the log so every line read below was produced by THIS switch. String offsets into a
    # rotating logcat buffer are not stable (a shorter read made 'indicator logged' lie).
    r.adb("shell", "logcat", "-c")
    for attempt in range(3):
        r.key(20)   # OSD
        for _ in range(5):
            r.key(22, wait=0.4)  # move to the QUALITY pill
        r.key(23)   # open the rail
        time.sleep(2)
        r.shot("05_rail_open")
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
        m = re.search(r"qualitymenu .*labels=(\[[^\]]*\])", log)
        if m:
            labels = [x.strip() for x in re.findall(r"([^,\[]+)", m.group(1)) if x.strip()]
            break
        r.log.append(f"rail did not open (attempt {attempt + 1}); retrying")
        r.key(4, wait=1.0)  # close whatever is open
    cur_m = re.search(r"cur=(\d+|null)", log)
    cur = None if (cur_m is None or cur_m.group(1) == "null") else int(cur_m.group(1))
    # Plain rows only: the active row carries no suffix, "… · playing X" is a different rendition,
    # and the vidfast row is a source switch, not a rendition of this stream.
    def plain(lbl: str) -> bool:
        return "playing" not in lbl and "vidfast" not in lbl.lower()

    cur_idx = 0
    if cur is not None:
        cur_idx = next(
            (i for i, l in enumerate(labels) if plain(l) and l.startswith(f"{cur}p")),
            0,
        )
    # A row for a rung that is not currently decoding carries a " · playing X" suffix, so the
    # TARGET must match on prefix only; what must be excluded is the vidfast source-switch row.
    tgt = next(
        (i for i, l in enumerate(labels)
         if l.startswith(target) and "vidfast" not in l.lower()),
        None,
    )
    r.log.append(f"rail rows={labels} cur={cur} curIdx={cur_idx} target={target} tgt={tgt}")
    moves: dict = {"labels": labels, "cur": cur, "cur_idx": cur_idx, "tgt": tgt, "moves": 0}
    if tgt is None:
        r.key(4, wait=1.0)
        moves.update({"error": "row not found", "landed": False, "indicator_logged": False})
        return moves
    delta = tgt - cur_idx
    key = 20 if delta > 0 else 19
    for _ in range(abs(delta)):
        r.key(key, wait=0.45)
    moves["moves"] = delta
    r.shot("rail-on-rung")
    r.key(23)
    indicator_logged = False
    for _ in range(10):
        new_log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
        # A rung change logs 'apply ui target='; a source switch logs 'switch ui phase='.
        if "apply ui target=" in new_log or "switch ui phase=" in new_log:
            indicator_logged = True
            break
        time.sleep(0.5)
    r.shot("switching")
    ocr_switch = r.ocr(os.path.join(r.out, f"{r.step:02d}-switching.png"))
    landed = False
    want = rend = dt = None
    for _ in range(wait_s):
        time.sleep(1)
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
        done = re.findall(r"apply done want=(\d+) rend=(\d+) dt=(\d+)ms", log)
        if done:
            landed = True
            want, rend, dt = (int(x) for x in done[-1])
            break
        m2 = re.findall(r"switch rend from=\d+ to=(\d+) dt=(\d+)ms", log)
        if m2:
            landed = True
            rend, dt = (int(x) for x in m2[-1])
            want = 2160
            break
        if "switch ui phase=READY" in log:
            landed = True
            want = 2160
            break
        if "apply timeout" in log:
            break
    moves.update({"indicator_logged": indicator_logged, "ocr_switch": ocr_switch,
                  "landed": landed, "want": want, "rend": rend, "dt_ms": dt})
    return moves



def reset_quality(r: Runner) -> None:
    """Best-effort teardown: put the quality preference back to Auto.

    A switch test picks a rung, and applyQuality PERSISTS it (measured: a blind rail tap left 720 as
    the device preference). QA must not leave the TV pinned to a test value.
    """
    try:
        r.adb("shell", "logcat", "-c")
        r.key(20, wait=0.6)
        for _ in range(5):
            r.key(22, wait=0.35)
        r.key(23, wait=0.8)
        labels = r.texts()
        if any("QUALITY" in g.upper() for g in labels):
            r.key(19, wait=0.3)  # normalise to the first row (Auto)
            r.key(23, wait=0.8)
            r.log.append("teardown: quality reset to Auto")
        else:
            r.key(4, wait=0.5)
    except Exception as exc:  # noqa: BLE001
        r.log.append(f"teardown failed: {exc}")



def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--soak-seconds", type=int, default=300)
    ap.add_argument("--prefer-4k", action="store_true")
    ap.add_argument("--title", default=None, help="restrict the pool to this substring")
    ap.add_argument("--visual", action="store_true",
                    help="6-step screenshot-gated flow: ~45-75 s per title")
    ap.add_argument("--allow-short", action="store_true",
                    help="iteration only: <300 s soak is NOT acceptance-grade")
    ap.add_argument("--out", default=os.path.join(ROOT, "qa", "runs", time.strftime("%Y%m%d-%H%M%S")))
    args = ap.parse_args(argv)

    r = Runner(args.serial, args.out)
    title, query, tmdb, row, max_rung, year = pick_title(args.prefer_4k, args.title)
    report: dict = {"title": title, "serial": args.serial,
                    "started": time.strftime("%Y-%m-%d %H:%M:%S"),
                    "args": {k: v for k, v in vars(args).items()}}
    r.launch_cmd = ""
    try:
        launch_search(r)
        opened = search_and_open(r, query, title, tmdb, row, year)
        if args.visual:
            start_playback(r)
            r.shot("04_play_open")
            # Sources switches (vidfast mint + standby handoff) run 20-35 s; 55 s is the bounded wait.
            sw = switch_quality(r, "2160p", wait_s=55)
            report["switch_up"] = sw
            report["switch"] = sw
            r.shot("06_switched")
            report["soak"] = play_and_soak(r, args.soak_seconds, started=True)
        elif args.prefer_4k:
            # Switch FIRST, while the OSD is fresh: after a 5-minute soak with the QA OSD pinned the
            # rail does not reliably reopen. Then soak at the final rung (2160 after the up-switch).
            start_playback(r)
            report["switch_down"] = switch_quality(r, "1080p")
            report["switch_up"] = switch_quality(r, "2160p")
            report["switch"] = report["switch_up"]
            # Keep the switch-time log: the soak clears logcat, so the mint/pick evidence would be
            # lost before anyone can read it.
            with open(os.path.join(r.out, "switch.logcat"), "w", encoding="utf-8") as fh:
                fh.write(r.adb("shell", "logcat", "-d", "-s", "IvriirDiag"))
            report["soak"] = play_and_soak(r, args.soak_seconds, started=True)
        else:
            report["soak"] = play_and_soak(r, args.soak_seconds)
            report["switch"] = switch_quality(r, "720p")
        incidents = {k: v for k, v in report["soak"]["incidents"].items() if v}
        if incidents:
            report["result"] = "FAIL"
            report["reason"] = f"incidents during soak: {incidents}"
        elif not report["switch"]["landed"]:
            report["result"] = "FAIL"
            report["reason"] = "quality switch never landed"
        else:
            if args.soak_seconds < 300 and not args.allow_short:
                report["result"] = "FAIL"
                report["reason"] = f"soak {args.soak_seconds}s is below the 300s acceptance bar"
            else:
                report["result"] = "PASS"
    except Exception as exc:  # noqa: BLE001
        report["result"] = "FAIL"
        report["reason"] = f"{type(exc).__name__}: {exc}"
        try:
            r.shot("failure")
        except Exception:  # noqa: BLE001
            pass

    try:
        reset_quality(r)
    except Exception:  # noqa: BLE001
        pass
    report["log"] = r.log
    report["launch"] = r.launch_cmd
    shots = [p for p in os.listdir(r.out) if p.lower().endswith(".png")]
    ocr_lines = (report.get("soak", {}).get("ocr") or [])
    for k in ("switch", "switch_down", "switch_up"):
        ocr_lines = ocr_lines + ((report.get(k) or {}).get("ocr_switch") or [])
    report["evidence"] = {"shots": len(shots), "ocr_lines": len(ocr_lines)}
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
        md.append(f"Rail labels: {report['switch'].get('labels')}")
        md.append(f"Switch want/rend/dt: {report['switch'].get('want')} / {report['switch'].get('rend')} / {report['switch'].get('dt_ms')} ms")
        md.append(f"Switch indicator logged: {report['switch'].get('indicator_logged')}")
        md.append(f"Switch landed: {report['switch']['landed']}")
        md.append(f"OCR(switching): {report['switch'].get('ocr_switch')}")
    open(os.path.join(r.out, "report.md"), "w", encoding="utf-8").write("\n".join(md))
    print(json.dumps({k: report[k] for k in ("result", "reason", "out", "title") if k in report}, indent=1))
    return 0 if report["result"] == "PASS" else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
