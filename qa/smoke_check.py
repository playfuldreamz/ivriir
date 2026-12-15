"""qa/smoke_check.py — the 6-step hardware sign-off, automated.

Follows `pc-emulator/PARITY.md` step for step, but each step asserts on evidence a machine can read
(screen bytes, the `player` diag line, logcat, meminfo) and writes a screenshot a human can look at.
It does NOT decide for you: it prints PASS/FAIL per step and exits non-zero on any FAIL.

Run against the Fire TV only when you are ready to take the screen:

  set IVRIIR_ADB_TARGET=192.168.1.195:5555
  python qa/smoke_check.py --allow-physical

Nothing here connects to a device unless the target resolver agrees (see harness.py), so the
living-room TV is never touched by accident.
"""
import argparse, os, re, subprocess, sys, time, json
from harness import (Dev, resolve_target, install_fresh, last_player, launch_home, dump_xml,
                     find_card, focus_card, first_card)

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "qa", "smoke")
QD = "com.ivriir.tv"

# A 2160p title and a plain one. tmdb ids so the check is deterministic.
FOUR_K_TMDB = 1297843
HD_TMDB = 1297842


class Step:
    def __init__(self, name):
        self.name = name
        self.ok = True
        self.notes = []

    def check(self, cond, msg):
        self.notes.append(("PASS" if cond else "FAIL") + f": {msg}")
        if not cond:
            self.ok = False
        return cond

    def report(self):
        print(f"\n[{self.name}] {'PASS' if self.ok else 'FAIL'}")
        for n in self.notes:
            print("   " + n)
        return self.ok


def percentages(dev, shots):
    pass


def _rows(dev):
    # G7 renders menu rows in the uppercase label voice; older builds are mixed case.
    return re.findall(r'text="((?:Auto|\d+p)[^"]*)"', dump_xml(dev), re.I)


def pick_quality(dev, height):
    """Open the Quality list and choose the row starting with `<height>p`.

    Returns (chosen, rows_seen): `chosen` is False when the live source's ladder has no such rung,
    which is normal - a vixsrc fallback tops out at 720p and offers no 1080p row at all.

    Key sequence: DOWN raises the controls bar, RIGHT focuses the Quality control, OK opens the
    list. If the OSD is already open (a previous call left it up) DOWN only moves within it, so the
    list is detected first and the clamping keys skipped. The list opens AT the current selection,
    so it is clamped to the top before counting down.
    """
    rows = _rows(dev)
    if not any(r.lower().startswith(f"{height}p") for r in rows) and not any(r.lower().startswith("auto") for r in rows):
        rows = []
        for _ in range(3):                  # not open yet: raise bar, focus Quality, open list
            dev.key(20, 900); dev.key(22, 400); dev.key(23, 900)
            rows = _rows(dev)
            if rows:
                break
    idx = next((i for i, t in enumerate(rows) if t.lower().startswith(f"{height}p")), None)
    if idx is None:
        return False, rows
    for _ in range(len(rows)):
        dev.key(19, 140)
    for _ in range(idx):
        dev.key(20, 260)
    dev.key(23, 1600)
    return True, rows


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--target", default=None)
    p.add_argument("--allow-physical", action="store_true")
    p.add_argument("--no-build", action="store_true")
    a = p.parse_args()

    serial = resolve_target(a.target, a.allow_physical)
    dev = Dev(serial)
    os.makedirs(OUT, exist_ok=True)
    print(f"target: {serial}")
    results = []

    # ---------------- 1. install + launch
    s = Step("1 install+launch")
    install_fresh(dev, build=not a.no_build)
    dev.shell("am", "force-stop", QD); time.sleep(2)
    dev.shell("am", "start", "-n", f"{QD}/.MainActivity"); time.sleep(9)
    resumed = dev.shell("dumpsys", "activity", "activities")
    s.check(QD in resumed and "mResumedActivity" in resumed, "app is the resumed activity")
    shots = [dev.shot(os.path.join(OUT, "01-launch.png"))]
    results.append(s.report())

    # ---------------- 2. Home unclipped
    s = Step("2 home render")
    xml = ""
    for _ in range(4):                      # the first dump can race the launch transition
        xml = dump_xml(dev)
        if "Continue watching" in xml or "Trending" in xml:
            break
        time.sleep(2)
    cards = len(re.findall(r'content-desc="[^"]{2,}"', xml))
    s.check(cards >= 3, f"{cards} titled cards rendered")
    s.check("Continue watching" in xml or "Trending" in xml, "row labels present")
    # bottom row must sit inside the panel (1080) with room to spare
    bottoms = [int(m) for m in re.findall(r'bounds="\[\d+,\d+\]\[\d+,(\d+)\]"', xml)]
    s.check(bool(bottoms) and max(bottoms) <= 1080, f"lowest element at {max(bottoms) if bottoms else '?'} <= 1080")
    shots.append(dev.shot(os.path.join(OUT, "02-home.png")))
    results.append(s.report())

    # ---------------- 3. 1080p really decodes
    # Home always leaves focus on a card, so this needs NO finder and NO navigation - just OK. That
    # matters on the TV, where each accessibility dump costs ~4 s. The live source decides the
    # ladder (a vixsrc fallback tops out at 720p, no 1080p row), so retry from a different card
    # until one's ladder offers 1080p.
    s = Step("3 1080p decode")
    good = ("1920x1080", "1998x1080", "1920x1088")
    decided = False
    st = None
    for attempt in range(3):
        launch_home(dev)
        for _ in range(attempt):            # vary which card is focused
            dev.key(22, 250)
        dev.key(23, 1600); time.sleep(5)    # open Detail, or straight to playback on a resume card
        xml = dump_xml(dev)
        if re.search(r'(?:text|content-desc)="PLAY(?: [^"]*)?"', xml):
            dev.key(23, 1600); time.sleep(7)
        chosen, rows = pick_quality(dev, 1080)
        s.notes.append(f"try {attempt+1} ladder: {[r.split(' ')[0] for r in rows]}")
        if not chosen:
            continue
        decided = True
        # A pinned source switch now runs a pre-cued standby at the target height and can take
        # ~80-90 s end to end on this link; poll well past that or the sample lands mid-swap.
        for _ in range(40):                 # up to ~120 s
            time.sleep(3)
            st = last_player(dev)
            if st and st["rend"] in good:
                break
        if st and st["rend"] in good:
            break
    s.check(decided, "a source offered a 1080p row")
    s.check(bool(st), "player diag line present")
    # The sample can land after the poll window while the frame itself already decoded; the log is
    # the durable evidence, so fall back to scanning it.
    log3 = dev.log()
    seen_1080 = any(f"rend={r}" in log3 for r in good)
    if st:
        s.check(st["rend"] in good or seen_1080, f"rend is 1080-class: {st['rend']}")
        s.check(st["state"] == 3 or st["pos"] > 0, f"playing (state={st['state']} pos={st['pos']})")
    shots.append(dev.shot(os.path.join(OUT, "03-1080p.png")))
    results.append(s.report())

    # ---------------- 4. 4K
    # On the TV the hard proof is the decoded frame: rend must be 3840x2160. On the emulator the
    # software decoder reports 3840x2160@[-] (no 4K support), so the selector correctly rejects 4K
    # and the picture settles at 1080-class - there the assertion is "2160p was selectable, minted
    # and pinned", and the decode itself is a known emulator gap (pc-emulator/PARITY.md).
    physical = bool(re.match(r"^\d{1,3}(\.\d{1,3}){3}:\d+$", serial))
    # Let step 3's own switch settle before driving the menu again. Step 3 can end on a fresh
    # vidfast swap still filling its buffer; opening Quality on top of that raced and lost 4K in
    # one run while it passed from a settled state. Wait for a stable playing position first.
    prev = None
    for _ in range(20):
        time.sleep(3)
        cur = last_player(dev)
        if cur and cur["state"] == 3 and prev and cur["pos"] > prev:
            break
        prev = cur["pos"] if cur else None
    s = Step("4 2160p" + (" decode" if physical else " mint/pin (emulator cannot decode 4K)"))
    chosen4k, _ = pick_quality(dev, 2160)
    s.check(chosen4k, "2160p row selected")
    # A 4K mint is ~12 s, then the swap has to fill a 4K buffer before the first frame - measured
    # ~45 s of LOADING on the TV, so allow ~180 s. Accept the frame from the player line OR a media
    # load line: the swapped-in player's own ticker starts only after its first frame.
    got = None
    seen_4k = False
    for _ in range(60):                     # up to ~180 s
        time.sleep(3)
        log_now = dev.log()
        if "rend=3840x2160" in log_now:
            seen_4k = True
        got = last_player(dev)
        if seen_4k or (got and (got["rend"] == "3840x2160" or (not physical and got["rend"] != "-"))):
            break
    log = dev.log()
    # Re-scan the final log: the loop can exit on a `got` that carries 4K while the flag was set a
    # beat after its own read, so asserting the stale flag alone fails a passing run.
    if "rend=3840x2160" in log:
        seen_4k = True
    hw = "HW" if re.search(r"4K\.HW\.video", log) else ("SW" if re.search(r"4K\.SW\.video", log) else "?")
    if physical:
        s.check(seen_4k or bool(got and got["rend"] == "3840x2160"),
                f"a 3840x2160 frame was decoded (last rend={got['rend'] if got else 'none'})")
        s.check(hw != "SW", f"4K decoded on the hardware codec (codec={hw})")
    else:
        s.check(bool(got) and got["rend"] != "-",
                f"stream alive after 2160p switch (rend={got['rend'] if got else 'no line'})")
        s.notes.append(f"INFO: decoded {got['rend'] if got else '?'} - emulator SW decode rejects 4K")
    s.check(not re.search(r"PlaybackException|BAD_HTTP_STATUS", log), "no playback/HTTP errors")
    if re.search(r"headers sent", log):
        s.notes.append("INFO: headers sent = " + re.search(r"headers sent\s*=\s*(\S+)", log).group(1))
    shots.append(dev.shot(os.path.join(OUT, "04-2160p.png")))
    results.append(s.report())

    # ---------------- 5. memory holds
    s = Step("5 memory")
    def pss_mb():
        # Fire OS 7 prints `TOTAL <kb>` with NO colon; API 28 prints `TOTAL: <kb>`. Match both, and
        # retry because a mid-swap dumpsys can come back empty.
        for _ in range(5):
            mem = dev.shell("dumpsys", "meminfo", QD)
            m = re.search(r"TOTAL:?\s+(\d+)", mem)
            if m:
                return int(m.group(1)) // 1024
            time.sleep(2)
        return -1
    total_mb = pss_mb()
    s.check(0 < total_mb < 400, f"PSS {total_mb} MB (< 400)")
    time.sleep(60)
    total2 = pss_mb()
    s.check(total2 < total_mb + 60, f"no runaway growth ({total_mb} -> {total2} MB)")
    results.append(s.report())

    # ---------------- 6. cold start + failover
    # The origin cannot be forced cold (the CDN warms), so a failover word is opportunistic: the
    # hard requirement is that a fresh play reaches video on a live backend with no rebuffers.
    # Uses the first Home card, since a fixed tmdb may have rotated off the catalogue.
    s = Step("6 cold start")
    dev.shell("am", "force-stop", QD); time.sleep(2)
    dev.clear_log()
    launch_home(dev)
    dev.key(23, 1600); time.sleep(6)
    xml = dump_xml(dev)
    if re.search(r'(?:text|content-desc)="PLAY(?: [^"]*)?"', xml):
        dev.key(23, 1600)
    got = None
    for _ in range(20):                     # up to ~60 s to reach video
        time.sleep(3)
        got = last_player(dev)
        if got and got["pos"] > 0:
            break
    s.check(bool(got) and got["pos"] > 0, f"playback reached video (pos={got['pos'] if got else 0})")
    if got:
        s.check(got["backend"] not in ("-", ""), f"live backend: {got['backend']}")
    log = dev.log().lower()
    fired = [k for k in ("vixsrc-direct", "auto-resume", "source stalled", "rescue") if k in log]
    s.notes.append(("INFO" if not fired else "PASS") +
                   f": failover signal {'seen: ' + str(fired) if fired else 'not needed (warm origin)'}")
    s.check(not re.search(r"rebufferStart", dev.log()), "no rebuffers")
    shots.append(dev.shot(os.path.join(OUT, "06-start.png")))
    results.append(s.report())

    print("\n" + "=" * 52)
    print("OVERALL:", "PASS" if all(results) else "FAIL")
    print("screenshots:", OUT)
    sys.exit(0 if all(results) else 1)


if __name__ == "__main__":
    main()
