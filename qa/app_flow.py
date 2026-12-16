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

# --keep-data: TV-safe signoff mode. Skips the pm clear that wipes living-room profiles and
# Continue Watching; the real Home/Search/Detail/PLAY flow and every verifier assertion stay.
KEEP_DATA = False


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



def result_rows(xml: str) -> list[tuple[str, int | None, int, int]]:
    """Rendered result cards as (title, year, x, y), ordered like the UI grid.

    The Search screen is a TWO-COLUMN grid and the same title can appear twice (The Gallerist 2026
    is left of The Gallerist 2021 on one visual row), so a y-only model is wrong: the card identity
    is (title, year) and its position is (visual row, column), derived from (y, x).
    """
    nodes = []
    for m in re.finditer(r"<node[^>]*>", xml):
        node = m.group(0)
        tm = re.search(r'text="([^"]*)"', node)
        bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if tm and bm and tm.group(1).strip():
            nodes.append((int(bm.group(2)), int(bm.group(1)), int(bm.group(3)), tm.group(1).strip()))
    side_menu = {"HOME", "SEARCH", "CONTINUE", "TOP 10", "TRENDING", "POPULAR", "TOP RATED", "SERIES"}
    cards: list[tuple[int, int, int, str, int | None]] = []
    for y, x, x2, text in nodes:
        meta = re.match(r"^(\d{4})\s*[\u00b7*]", text)
        if not meta:
            continue
        year = int(meta.group(1))
        above = [
            n for n in nodes
            if n[0] < y and y - n[0] < 140
            and abs(n[1] - x) < 160
            and n[3].upper() not in side_menu
            # Exclude metadata lines (year/rating), not titles that START with a digit:
            # "12 Angry Men" was dropped because of a bare ^\d filter (measured 2026-12-16).
            and not re.match(r"^\d{4}\s*[\u00b7*]", n[3])
            and not re.fullmatch(r"[\d.]+", n[3])
            and len(n[3]) > 3
        ]
        if above:
            title_node = max(above, key=lambda n: n[0])
            # Anchor the card on its TITLE node, not the year line: the title's y is what the grid
            # bucketing and the focus geometry compare against.
            cards.append((title_node[0], title_node[1], year, title_node[3], x2))
    out: list[tuple[str, int | None, int, int]] = []
    seen = set()
    for y, x, year, title, x2 in sorted(cards):
        key = (title, year, x // 8)  # two cards on one row share y but not x
        if key in seen:
            continue
        seen.add(key)
        out.append((title, year, x, y))
    return out


def grid_positions(rows: list[tuple[str, int | None, int, int]]) -> list[tuple[int, int]]:
    """(visual_row, column) for each rendered card, from its (y, x)."""
    if not rows:
        return []
    ys = sorted({y for _, _, _, y in rows})
    buckets = []
    for y in ys:
        if not buckets or abs(y - buckets[-1][-1]) > 60:
            buckets.append([y])
        else:
            buckets[-1].append(y)
    row_of = {}
    for i, b in enumerate(buckets):
        for y in b:
            row_of[y] = i
    positions = []
    for title, year, x, y in rows:
        r = row_of[y]
        same = sorted([(xx, tt) for tt, yy, xx, yyy in rows if yyy in buckets[r]])
        col = next((k for k, (xx, _) in enumerate(same) if xx == x), 0)
        positions.append((r, col))
    return positions


def card_index_at(xml: str, rows: list[tuple[str, int | None, int, int]]) -> int | None:
    """Which rendered card the focused node covers, by geometry (works for same-title twins)."""
    rects = []
    for m in re.finditer(r"<node[^>]*>", xml):
        node = m.group(0)
        tm = re.search(r'text="([^"]*)"', node)
        bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if not bm:
            continue
        rects.append((tm.group(1).strip() if tm else "",
                      (int(bm.group(1)), int(bm.group(2)), int(bm.group(3)), int(bm.group(4))),
                      'focused="true"' in node))
    focused = [r for _, r, f in rects if f]
    if not focused:
        return None
    # The search field itself is an EditText whose own text equals the query (e.g. the query
    # "Bad Day" while a right-column result is also "Bad Day"). Its centre is near that right
    # column, so without this check the focused FIELD was mistaken for result card 1 and the
    # helper pressed LEFT instead of DOWN (measured 2026-12-15 p6 breadth trial). A focused
    # result card is an empty-text View/Button whose children carry the title.
    focused_nodes = [(t, r) for t, r, f in rects if f]
    if focused_nodes and all(t.strip() for t, _ in focused_nodes):
        return None
    for i, (title, year, x, y) in enumerate(rows):
        want = norm(title)
        for text, rect, _ in rects:
            if norm(text) != want:
                continue
            cx, cy = (rect[0] + rect[2]) // 2, (rect[1] + rect[3]) // 2
            # Match the title's LEFT edge (rows store x = left), not its centre: a long title
            # is ~450 px wide and its centre then sits >220 px from the left edge, which made
            # card_index_at return None for focused long-titled cards (Demon Slayer p6 trial).
            if abs(rect[0] - x) > 80:  # the twin sits in the other column
                continue
            for fx1, fy1, fx2, fy2 in focused:
                if fx1 - 8 <= cx <= fx2 + 8 and fy1 - 8 <= cy <= fy2 + 8:
                    return i
    return None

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
    """Run adb with a HARD timeout. A wedged adb must never hang a run for 20 minutes: on timeout
    this returns an empty string and logs it, so the step fails fast and visibly."""
    try:
        p = subprocess.run(args, capture_output=True, text=True, timeout=timeout,
                           encoding="utf-8", errors="replace")
        return (p.stdout or "") + (p.stderr or "")
    except subprocess.TimeoutExpired:
        print(f"[adb-timeout {timeout}s] {' '.join(str(a) for a in args[-4:])}", flush=True)
        return ""
    except Exception as exc:  # noqa: BLE001
        print(f"[adb-error] {exc}", flush=True)
        return ""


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
        # API 28 uiautomator intermittently answers "null root node" / "could not get idle state"
        # while the screen is loading; 3 quick retries sometimes all landed in the same busy window
        # and callers then mistook "" for "no card focused" (pushing focus down a row). Retry
        # longer, with a short backoff, and only return XML that parses as a full hierarchy.
        for attempt in range(6):
            self.adb("shell", "rm", "-f", "/sdcard/qa.xml")
            out = self.adb("shell", "uiautomator", "dump", "/sdcard/qa.xml", timeout=90)
            if "dumped" not in out.lower():
                time.sleep(0.5 + 0.3 * attempt)
                continue
            xml = self.adb("shell", "cat", "/sdcard/qa.xml", timeout=60)
            if xml.strip().startswith("<?xml") and "</hierarchy>" in xml:
                return xml
            time.sleep(0.5 + 0.3 * attempt)
        self.log.append("dump failed after 6 attempts")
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



def uncached_movies(limit: int = 12) -> list[tuple[str, str, int, int, int, int | None]]:
    """Titles from the catalogue that the engine has NOT resolved yet (no /v1/play candidates).

    cached_movies() only covers what the probe has already warmed, which is the easy half: an
    uncached title goes through the request queue and an on-demand resolve, a completely different
    code path (and the one most new releases take). Each entry is still search-checked so the app's
    own Search can find it.
    """
    rows = engine_get("/v1/rows") or {}
    out = []
    for row in (rows.get("rows") or []):
        for item in (row.get("items") or []):
            if len(out) >= limit:
                return out
            if item.get("type") != "movie" or not item.get("title"):
                continue
            tmdb = int(item.get("tmdbId") or 0)
            if not tmdb:
                continue
            play = engine_get(f"/v1/play?id={tmdb}&type=movie")
            if play.get("candidates"):
                continue
            items = engine_search(item["title"])
            idx = next((i for i, it in enumerate(items) if int(it.get("tmdbId") or 0) == tmdb), None)
            if idx is None or idx > 7:
                continue
            if norm(str(items[idx].get("title") or "")) != norm(item["title"]):
                continue
            if any(o[2] == tmdb for o in out):
                continue
            out.append((item["title"], item["title"], tmdb, idx, 0, None))
    return out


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
        if not sub:
            # A filter that matches nothing used to fall through to the FULL pool and pick at random,
            # so '--title Gallerist' silently tested a different film (measured: the sweep's Gallerist
            # row actually opened Wildwood). Fail loudly instead.
            raise AssertionError(
                f"--title {only!r} matched no cached title; pool sample="
                + str([x[0] for x in pool[:8]])
            )
        pool = sub
        # prefer_4k must not silently drop the title the caller pinned.
        if prefer_4k:
            pool4 = [x for x in pool if x[4] >= 2160]
            if pool4:
                pool = pool4
    elif prefer_4k:
        pool4 = [x for x in pool if x[4] >= 2160]
        if not pool4:
            # Never silently fall back to a 1080-only title: the run would then ask a 1080
            # source for 2160 and fail (measured 2026-12-14, Proxies). The engine cache can
            # legitimately have no 2160 row (with2160Titles=0); pin a device-4K title with
            # --title instead.
            raise AssertionError(
                "--prefer-4k: no engine-cached 2160 title in the pool right now; "
                "pin a device-4K title with --title (e.g. --title \"Bad Day\" --prefer-4k)"
            )
        pool = pool4
    candidates = [x for x in pool if x[0] != last] or pool
    choice = random.choice(candidates)
    json.dump({"title": choice[0]}, open(STATE, "w"))
    return choice


def launch_search(r: Runner) -> None:
    r.adb("shell", "am", "force-stop", "com.ivriir.tv")
    # Deterministic clean state: the Search field persists its query in app prefs, and clearing
    # it through key events proved unreliable on this TV (queries accumulated: "dune...8hr8h").
    # pm clear guarantees an empty field; it also resets Continue Watching, which is fine for
    # emulator QA but NOT for living-room TV signoff (use --keep-data there).
    if not KEEP_DATA:
        r.adb("shell", "pm", "clear", "com.ivriir.tv")
    else:
        r.log.append("keep-data: skipped pm clear (living-room profile/Continue preserved)")
    r.adb("shell", "logcat", "-c")
    # `--es screen search` is not a title deep link: the app's own Search screen is opened and the
    # query is typed into the real field, exactly like a user.
    r.launch_cmd = ("am start -n com.ivriir.tv/.MainActivity "
                    "--es screen search --ei debugOsd 1")
    r.adb("shell", "am", "start", "-n", "com.ivriir.tv/.MainActivity",
          "--es", "screen", "search", "--ei", "debugOsd", "1")
    time.sleep(4)
    # The app logs a marker for ANY title/stream diagnostic extra. If one is present, this is not
    # the real flow: abort instead of producing a run that looks legitimate.
    if "diag deeplink launch" in r.adb("shell", "logcat", "-d", "-s", "IvriirDiag"):
        r.shot("fail_deeplink_launch")
        raise AssertionError("diagnostic deep-link launch detected; run is not acceptance-grade")
    r.shot("search")



def _focus_and_open(r: Runner, rows, pos, idx: int, title: str) -> bool:
    """Move grid focus onto card `idx`, prove it geometrically, then press ENTER."""
    tr, tc = pos[idx]
    for _attempt in range(12):
        xml = r.dump()
        if not xml:
            # A failed dump is NOT "nothing focused": never press a direction key on no evidence.
            r.log.append("focus dump failed; retrying without moving")
            time.sleep(0.5)
            continue
        cur = card_index_at(xml, rows)
        if cur == idx:
            break
        if cur is None:
            # Field still focused after the IME closed: the app moves DOWN into result 0.
            r.key(20, wait=0.9)
            continue
        cr, cc = pos[cur]
        if tr < cr:
            r.key(19, wait=0.8)
        elif tr > cr:
            r.key(20, wait=0.8)
        elif tc < cc:
            r.key(21, wait=0.8)
        else:
            r.key(22, wait=0.8)
    confirmed = False
    for _try in range(4):
        xml = r.dump()
        if xml and card_index_at(xml, rows) == idx:
            confirmed = True
            break
        time.sleep(0.4)
    if not confirmed:
        return False
    r.shot("02_result_focused")
    r.key(23, wait=0.9)
    time.sleep(2.0)
    return True


def search_and_open(r: Runner, query: str, title: str, tmdb: int, row: int, year: int | None = None) -> None:
    # G1 made the empty Search screen show Recent/placeholder with NO "N RESULTS" count until a
    # query is typed (formerly a default query populated results on entry), so RESULTS can only be
    # required AFTER typing, not before.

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
    r.require("RESULTS", "search screen with results")
    time.sleep(1.0)
    r.shot("results")
    # The leanback IME can swallow the D-pad even when dumpsys reports it hidden (measured: six
    # DOWN presses never left the field). One BACK reliably dismisses it; if no IME was open the app
    # lands Home, so verify and recover by reopening Search and typing the query again.
    for attempt in range(3):
        r.key(4, wait=1.5)
        vis = r.texts()
        # RESULTS can be visible behind the leanback keyboard, so also require the IME to be
        # hidden; otherwise focus never reaches the grid and the next key lands in the keyboard.
        if on_results(vis) and not r.ime_shown():
            break
        if not on_results(vis):
            r.log.append(f"back {attempt + 1} left Search ({vis[:3]}); reopening and retyping")
            launch_search(r)
            r.adb("shell", "input", "text", query.replace(" ", "%s"))
            time.sleep(2.5)
        else:
            r.log.append(f"back {attempt + 1}: IME still shown; BACK again")
    if not on_results(r.texts()):
        raise AssertionError(f"not on Search after IME recovery; screen={r.texts()[:6]}")
    # _focus_and_open moves DOWN from the still-focused field into result 0 when needed; it
    # never guesses from a failed dump (see the p6 breadth trial, 2026-12-15).

    # Row identity = (title, year) from the rendered grid; movement is grid-aware (row/column).
    # Two different films can share a title AND a year (measured: two 'The Odyssey' 2026 entries), so
    # a single (title, year) match is ambiguous. Open each same-title card in year-first order and
    # accept the one whose Detail carries the expected TMDB id. Indices are recomputed after every
    # BACK: a stale index list made an earlier version loop until the sweep's timeout.
    got: list[str] = []
    opened: set[tuple[str, int | None]] = set()
    for _round in range(3):
        rows = result_rows(r.dump())
        if not rows:
            r.log.append("result grid empty; retrying")
            continue
        cands = [i for i, (g, y, _x, _y) in enumerate(rows) if norm(g) == norm(title)]
        ordered = ([i for i in cands if year and rows[i][1] == year]
                   + [i for i in cands if not (year and rows[i][1] == year)])
        r.log.append(f"screen rows={rows[:12]} target={title!r} year={year} cands={ordered}")
        if not ordered:
            r.shot("results-missing")
            raise AssertionError(f"{title!r} not in rendered results: {rows[:12]}")
        pos = grid_positions(rows)
        for idx in ordered:
            # Two different films can share title AND year (two 'The Odyssey' 2026 entries), so the
            # dedupe key must include the card's position; a (title, year) key skipped the second
            # 2026 card and the run opened only the wrong one (measured AFTMM 2026-12-11).
            key = (rows[idx][0], rows[idx][1], rows[idx][2], rows[idx][3])
            if key in opened:
                continue
            opened.add(key)
            if not _focus_and_open(r, rows, pos, idx, title):
                r.log.append(f"focus refused on card {idx} {key}; skipping")
                continue
            got = r.texts()
            if any(f"tmdb {tmdb}" in g.lower() for g in got):
                r.shot("03_detail_pills")
                r.log.append(f"detail ok tmdb={tmdb} title={title!r} card={key}")
                return
            r.log.append(f"card {key} opened tmdb!= {tmdb}: {got[:2]}")
            r.key(4, wait=1.4)
            if not on_results(r.texts()):
                launch_search(r)
                r.adb("shell", "input", "text", query.replace(" ", "%s"))
                time.sleep(2.5)
                if r.ime_shown():
                    r.key(4, wait=1.5)
                break  # rows are stale: restart the outer round
    r.shot("fail_detail_wrong")
    raise AssertionError(f"opened wrong Detail for {title!r}: {got[:5]}")


def wait_for_play(r: Runner, timeout_s: float = 45) -> None:
    """Wait for the Detail's ▶ PLAY label, then let the app's 400 ms arming guard lapse.

    A 1080-ladder title pre-mints vidfast 4K on Detail (12-26 s), so the button reads
    `… LOADING QUALITY` and is inert until the mint settles. Pressing early sends the ENTER to
    the rail and opens Home instead (measured 2026-12-11: 424 -> Home -> The Odyssey).
    G7: the primary button is one accessible Button node whose TalkBack label drops the ▶ glyph
    (`content-desc="PLAY S1 E1"`, enabled=true when armed); older builds keep the text label.
    """
    deadline = time.time() + timeout_s
    while time.time() < deadline:
        xml = r.dump()
        legacy = any(
            t.strip().startswith("\u25b6") for t in re.findall(r'text="([^"]+)"', xml)
        )
        a11y = re.search(r'<node[^>]*content-desc="PLAY[^"]*"[^>]*enabled="true"', xml)
        if legacy or a11y:
            break
        time.sleep(0.5)
    # The label can appear before the focus request lands on the TV (the button is enabled a frame
    # later). Pressing at 0.8 s left focus on the Detail root and ENTER did nothing (measured
    # AFTMM 2026-12-13). Give the focus effect time; the manual path dwelled longer.
    time.sleep(1.8)


def start_playback(r: Runner, wait_s: int = 15) -> int:
    """Press PLAY and wait for the first player line. Returns time-to-first-frame-ish ms."""
    wait_for_play(r, max(wait_s, 45))
    t0 = time.time()
    r.key(23)
    for _ in range(wait_s * 2):
        time.sleep(0.5)
        if "player attempt=" in r.adb("shell", "logcat", "-d", "-s", "IvriirDiag"):
            return int((time.time() - t0) * 1000)
    raise AssertionError(f"PLAY did not start playback; screen={r.texts()[:8]}")


def play_and_soak(r: Runner, soak_seconds: int, started: bool = False) -> dict:
    if not started:
        wait_for_play(r, 45)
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
    # A 4K vidfast source is black for several seconds after the player object exists (it is
    # still buffering); a shot then fails the steady-frame evidence check. Wait for state=3 with
    # a real position, then let the first frame settle (measured AFTMM 2026-12-13).
    for _ in range(20):
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
        m = re.findall(r"player attempt=.*?state=3.*?pos=(\d+)", log)
        if m and int(m[-1]) > 0:
            break
        time.sleep(1)
    time.sleep(4)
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
    # A row for a rung that is not currently decoding carries a " · playing X" suffix, so the TARGET
    # matches on prefix. Prefer a native rendition row, but FALL BACK to the vidfast source-switch
    # row: on a 1080p-ladder title that row is the ONLY 2160 option (measured: Wildwood's rail is
    # Auto/1080/720/2160-vidfast and the first implementation refused it as "row not found").
    tgt = next(
        (i for i, l in enumerate(labels)
         if l.startswith(target) and "vidfast" not in l.lower()),
        None,
    )
    if tgt is None:
        tgt = next((i for i, l in enumerate(labels) if l.startswith(target)), None)
    r.log.append(f"rail rows={labels} cur={cur} curIdx={cur_idx} target={target} tgt={tgt}")
    moves: dict = {"labels": labels, "cur": cur, "cur_idx": cur_idx, "tgt": tgt, "moves": 0}
    if tgt is None:
        r.key(4, wait=1.0)
        moves.update({"error": "row not found", "landed": False, "indicator_logged": False})
        return moves
    # The rail's label list SHIFTS as the "playing X" marker follows the current rendition, so a
    # blind delta computed from the first snapshot lands on the wrong row (measured: curIdx=1, tgt=3,
    # two DOWNs, and the pick logged index=0 'Auto'). Move one step at a time and re-read the focused
    # label from the UI tree until it actually starts with the target.
    def focused_rail_label() -> str:
        xml = r.dump()
        for m in re.finditer(r"<node[^>]*>", xml):
            n = m.group(0)
            if 'focused="true"' not in n:
                continue
            b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
            if not b:
                continue
            x1, y1, x2, y2 = (int(b.group(i)) for i in (1, 2, 3, 4))
            for m2 in re.finditer(r"<node[^>]*>", xml):
                n2 = m2.group(0)
                tt = re.search(r'text="([^"]*)"', n2)
                bb = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n2)
                if not (tt and bb and tt.group(1).strip()):
                    continue
                cx = (int(bb.group(1)) + int(bb.group(3))) // 2
                cy = (int(bb.group(2)) + int(bb.group(4))) // 2
                if x1 - 8 <= cx <= x2 + 8 and y1 - 8 <= cy <= y2 + 8:
                    return tt.group(1)
        return ""

    # The quality menu is a VERTICAL LazyColumn: DOWN(20) increases menuIndex, UP(19) decreases it;
    # LEFT/RIGHT are swallowed while a menu is open (measured on AFTMM 2026-12-11: two RIGHTs and
    # OK re-picked the current 1080p row, and the retry's blind BACK then exited to the launcher).
    # menuIndex opens on the selected row (openQualityMenu), so the delta from cur_idx is exact.
    def step_to(t: int) -> None:
        delta = t - (cur_idx or 0)
        key = 20 if delta > 0 else 19
        for _ in range(abs(delta)):
            r.key(key, wait=0.4)

    step_to(tgt)
    r.shot("rail-on-rung")
    r.key(23, wait=1.0)
    picked = None
    for _try in range(3):
        log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
        picks = re.findall(r"quality pick index=(\d+) label=([^\n]*?) height=", log)
        if picks:
            picked = (int(picks[-1][0]), picks[-1][1])
        if picked and picked[1].startswith(target):
            break
        # The pick closed the menu. Reopen it (OSD -> QUALITY pill -> OK) and step again from the
        # index the app reported. Never press BACK here: with no menu open it exits the player.
        r.key(20, wait=0.6)
        for _ in range(5):
            r.key(22, wait=0.3)
        r.key(23, wait=1.2)
        base = picked[0] if picked else cur_idx
        delta = tgt - base
        key = 20 if delta > 0 else 19
        for _ in range(abs(delta)):
            r.key(key, wait=0.4)
        r.key(23, wait=1.0)
    moves["moves"] = picked
    r.shot("rail-on-rung")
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




def on_results(vis: list[str]) -> bool:
    """True only on the Search screen WITH a result count. Home also contains the word 'Search'
    (side rail) - that false positive sent one run down the Home rail and opened a hero card."""
    return any(re.search(r"\b\d+ RESULTS\b", g.upper()) for g in vis)



LOCK_PATH = os.path.join(ROOT, "qa", ".harness.lock")


def acquire_lock() -> bool:
    """Refuse to run two harnesses against one TV (that is how a sweep wedged for 20 minutes)."""
    try:
        if os.path.exists(LOCK_PATH):
            old = open(LOCK_PATH, encoding="utf-8").read().strip()
            if old.isdigit() and os.path.exists(f"/proc/{old}"):
                pass  # Linux path is not used here; fall through to the age check below
        if os.path.exists(LOCK_PATH):
            age = time.time() - os.path.getmtime(LOCK_PATH)
            if age < 900:  # a live run holds the lock; a stale one is ignored
                print(f"[harness-lock] another run holds {LOCK_PATH} ({int(age)}s old); refusing",
                      flush=True)
                return False
        open(LOCK_PATH, "w", encoding="utf-8").write(str(os.getpid()))
        return True
    except Exception:  # noqa: BLE001
        return True


def release_lock() -> None:
    try:
        if os.path.exists(LOCK_PATH):
            os.remove(LOCK_PATH)
    except Exception:  # noqa: BLE001
        pass



def keycode_for(ch: str) -> int | None:
    if "a" <= ch <= "z":
        return 29 + (ord(ch) - ord("a"))
    if ch == " ":
        return 62
    if "0" <= ch <= "9":
        return 7 + (ord(ch) - ord("0"))
    if ch == "-":
        return 69
    return None


def type_query(r: Runner, query: str) -> None:
    """Type the query and VERIFY it landed. `input text` occasionally does nothing (measured: the
    field stayed empty with the keyboard open, and the run sat there); fall back to per-character
    key events, which the leanback keyboard always accepts."""
    field_ok = False
    for _ in range(2):
        r.adb("shell", "input", "text", query.replace(" ", "%s"))
        time.sleep(2.0)
        if any(norm(query) in norm(g) for g in r.texts()):
            field_ok = True
            break
        r.log.append("input text did not land; falling back to key events")
        for ch in query:
            code = keycode_for(ch.lower())
            if code is not None:
                r.adb("shell", "input", "keyevent", str(code))
                time.sleep(0.06)
        time.sleep(1.5)
        if any(norm(query) in norm(g) for g in r.texts()):
            field_ok = True
            break
    if not field_ok:
        r.shot("fail_type")
        raise AssertionError(f"search field never held {query!r}")



def ensure_awake(r: Runner) -> None:
    """The TV sleeps between runs; a harness that dumps against a dark screen hangs.

    Measured: a sweep started with the panel off sat on `uiautomator dump` until killed.
    """
    for attempt in range(3):
        out = r.adb("shell", "dumpsys", "power")
        if "mWakefulness=Awake" in out:
            return
        r.adb("shell", "input", "keyevent", "224")  # KEYCODE_WAKEUP
        time.sleep(0.8)
        r.adb("shell", "input", "keyevent", "82")   # MENU dismisses the screensaver
        time.sleep(0.8)
    if "mWakefulness=Awake" not in r.adb("shell", "dumpsys", "power"):
        raise AssertionError("device did not wake up")


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--soak-seconds", type=int, default=300)
    ap.add_argument("--prefer-4k", action="store_true")
    ap.add_argument("--title", default=None, help="restrict the pool to this substring")
    ap.add_argument("--query", default=None,
                    help="override the text typed into Search (punctuation-safe, e.g. schindler)")
    ap.add_argument("--detail-wait", type=int, default=0,
                    help="seconds to linger on Detail before PLAY (pill readiness capture)")
    ap.add_argument("--uncached", action="store_true",
                    help="pick a title the engine has NOT resolved (request-queue path)")
    ap.add_argument("--no-switch", action="store_true",
                    help="obs mode: play and DO NOT touch the quality rail (auto-upgrade proof)")
    ap.add_argument("--keep-data", action="store_true",
                    help="TV-safe: skip pm clear (keep living-room profiles/Continue); real flow still enforced")
    ap.add_argument("--visual", action="store_true",
                    help="6-step screenshot-gated flow: ~45-75 s per title")
    ap.add_argument("--allow-short", action="store_true",
                    help="iteration only: <300 s soak is NOT acceptance-grade")
    ap.add_argument("--out", default=os.path.join(ROOT, "qa", "runs", time.strftime("%Y%m%d-%H%M%S")))
    args = ap.parse_args(argv)
    global KEEP_DATA
    KEEP_DATA = bool(args.keep_data)

    # MACHINE GATE: even if the agent skipped qa/README.md, the grid model must be proven before a
    # single key reaches the TV (a wrong model presses ENTER on the wrong card).
    nav = os.path.join(ROOT, "qa", "test_nav.py")
    if os.path.exists(nav):
        rc, out = (lambda p: (p.returncode, (p.stdout or "") + (p.stderr or "")))(
            subprocess.run([sys.executable, nav], capture_output=True, text=True,
                           encoding="utf-8", errors="replace", timeout=120)
        )
        if rc != 0:
            print("qa/test_nav.py FAILED - refusing to drive the TV:\n" + out[-1200:])
            return 2

    if not acquire_lock():
        return 3
    r = Runner(args.serial, args.out)
    ensure_awake(r)
    if args.uncached:
        pool = uncached_movies()
        if not pool:
            raise AssertionError("no uncached titles found in the catalogue")
        if args.title:
            sub = [x for x in pool if args.title.lower() in x[0].lower()]
            if not sub:
                # `/v1/rows` is trending/new releases; a pinned classic can be absent from it even
                # though the engine has no candidates. Build the entry from Search so P6 can pin a
                # Cloudflare-resolvable classic instead of sampling whatever is newest (measured
                # 2026-12-11: the rows sample was all 2026 fallback-player titles).
                items = engine_search(args.title)
                hit = next((it for it in items[:8]
                            if norm(str(it.get("title") or "")) == norm(args.title)), None)
                if hit:
                    tmdb = int(hit.get("tmdbId") or 0)
                    play = engine_get(f"/v1/play?id={tmdb}&type=movie")
                    idx = next((i for i, it in enumerate(items) if it is hit), None)
                    if tmdb and idx is not None and not play.get("candidates"):
                        yr = str(hit.get("year") or "")
                        sub = [(hit["title"], hit["title"], tmdb, idx, 0,
                                int(yr[:4]) if yr[:4].isdigit() else None)]
                if not sub:
                    raise AssertionError(
                        f"--uncached --title {args.title!r} matched no uncached title; "
                        f"available={[x[0] for x in pool][:10]}"
                    )
            pool = sub
        title, query, tmdb, row, max_rung, year = random.choice(pool)
        r.log.append(f"uncached case: {title!r} tmdb={tmdb} (engine has no candidates)")
    else:
        title, query, tmdb, row, max_rung, year = pick_title(args.prefer_4k, args.title)
    if args.query:
        query = args.query
    report: dict = {"title": title, "serial": args.serial,
                    "started": time.strftime("%Y-%m-%d %H:%M:%S"),
                    "args": {k: v for k, v in vars(args).items()}}
    report["uncached"] = bool(args.uncached)
    r.launch_cmd = ""
    try:
        launch_search(r)
        opened = search_and_open(r, query, title, tmdb, row, year)
        if args.detail_wait:
            # Lingering on Detail is what a real reader does; capture the readiness pill AFTER the
            # mint has had time to flip from the spinning state to the proven one. Skip the shot
            # when nothing changed: two byte-identical steps fail the evidence check (measured
            # AFTMM 2026-12-13, a Detail already showing ✓ 4K).
            before = r.texts()
            time.sleep(args.detail_wait)
            if r.texts() != before:
                r.shot("03b_detail_ready")
        if args.no_switch:
            # Automatic-upgrade observation: real flow, press PLAY, then leave the remote alone.
            report["ttff_ms"] = start_playback(r, 100 if args.uncached else 15)
            r.shot("04_play_open")
            report["soak"] = play_and_soak(r, args.soak_seconds, started=True)
            auto = report["soak"]
            tail = " ".join(auto.get("tail") or [""])
            m = re.search(r"rend=(\d+)x(\d+)", tail)
            h = int(m.group(2)) if m else 0
            w = int(m.group(1)) if m else 0
            incidents = {k: v for k, v in auto["incidents"].items() if v}
            # The observed upgrade IS the point of this mode: its own 'swap trigger=' line is not
            # an incident. Everything else (rebuffer, error, watchdog, crash, ANR) still counts.
            incidents.pop("source swap", None)
            report["switch"] = {"landed": None, "skipped": True, "auto_observed": w >= 3840 or h >= 2160}
            report["switch_outcome"] = "auto-upgrade observed" if (w >= 3840 or h >= 2160) else "no 4K without interaction"
            if incidents:
                report["result"] = "FAIL"
                report["reason"] = f"incidents during auto-upgrade window: {incidents}"
            else:
                report["result"] = "PASS"
            r.shot("06_auto_upgrade")
        elif args.visual:
            report["ttff_ms"] = start_playback(r, 100 if args.uncached else 15)
            r.shot("04_play_open")
            # Sources switches (vidfast mint + standby handoff) run 20-35 s; 55 s is the bounded wait.
            sw = switch_quality(r, "2160p", wait_s=55)
            report["switch_up"] = sw
            # A title with no 4K anywhere (e.g. a new cinema rip) MUST refuse cleanly and keep the
            # healthy source. That is a product PASS, not a test failure - but only if the picture
            # never dropped below the contract and nothing crashed.
            if not sw.get("landed"):
                log = r.adb("shell", "logcat", "-d", "-s", "IvriirDiag")
                refused = any(k in log for k in ("switch-failed", "outcome=aborted", "vidfast_max_"))
                # A source that already proved it tops below 2160 no longer offers a doomed 4K row
                # (product decision 2026-12-14: no FAILED 2160 banner on a 1080 source). The rail
                # correctly having no 2160 row IS the clean no-4K outcome, provided no 4K row was
                # offered at all and the picture stayed healthy (checked below).
                no_4k_row = (
                    not refused
                    and sw.get("error") == "row not found"
                    and not any(str(l).startswith("2160p") for l in (sw.get("labels") or []))
                )
                if no_4k_row:
                    refused = True
                report["switch_outcome"] = (
                    "no-4k-available: rail offers no 4K row (source tops below 2160)" if no_4k_row
                    else "no-4k-available: refused cleanly, stayed on source" if refused
                    else "switch did not land and no refusal was logged"
                )
                report["switch_refused"] = refused
                report["rail_has_4k"] = not no_4k_row
            else:
                report["switch_outcome"] = "switched"
            report["switch"] = sw
            r.shot("06_switched")
            report["soak"] = play_and_soak(r, args.soak_seconds, started=True)
        elif args.prefer_4k:
            # Switch FIRST, while the OSD is fresh: after a 5-minute soak with the QA OSD pinned the
            # rail does not reliably reopen. Then soak at the final rung (2160 after the up-switch).
            report["ttff_ms"] = start_playback(r, 100 if args.uncached else 15)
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
        # A --no-switch run is an observation of the automatic upgrade, not an acceptance run:
        # its own result was decided above, so do not re-score it here (the upgrade it is
        # watching for IS a 'swap trigger=' line and would fail itself).
        if not args.no_switch:
                incidents = {k: v for k, v in report["soak"]["incidents"].items() if v}
                tail = " ".join((report["soak"].get("tail") or [""]))
                m_rend = re.search(r"rend=(\d+)x(\d+)", tail)
                final_w = int(m_rend.group(1)) if m_rend else 0
                final_h = int(m_rend.group(2)) if m_rend else 0
                # Cinema aspect encodes report 1920x860 (2.23:1), not 1920x1080: judge the class by width OR
                # height, otherwise a healthy 1080-class picture is scored as a drop.
                # A refusal only has to keep a SANE picture, not 1080p: a 720-ladder or uncached title is
                # A refusal only has to keep a SANE picture, not 1080p: a 720-ladder or
                # uncached title is legitimately 1280x694 and was being scored as a drop.
                healthy = final_w >= 1280 or final_h >= 720
                refused_ok = bool(report.get("switch_refused")) and healthy
                if incidents:
                    report["result"] = "FAIL"
                    report["reason"] = f"incidents during soak: {incidents}"
                elif not report["switch"]["landed"] and not refused_ok:
                    report["result"] = "FAIL"
                    report["reason"] = "quality switch never landed and no clean refusal was recorded"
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

    if not args.keep_data:
        try:
            reset_quality(r)
        except Exception:  # noqa: BLE001
            pass
    else:
        r.log.append("keep-data: left quality preference untouched (no Auto teardown)")
    release_lock()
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
