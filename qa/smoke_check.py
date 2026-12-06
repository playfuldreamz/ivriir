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


def pick_quality(dev, height):
    """Open the Quality list from playback and choose the row starting with `<height>p`.

    Verified key sequence: DOWN raises the controls bar (Quality: <current>), RIGHT focuses the
    Quality control, OK opens the row list. The rows are then ordered Auto, 2160p, 1080p, 720p,
    480p and the selection starts at index 0, so step DOWN to the label and confirm.
    """
    dev.key(20, 1000)                       # controls bar
    dev.key(22, 400)                        # Quality control
    dev.key(23, 900)                        # open the list
    rows = []
    for _ in range(6):                     # the list paints a beat after OK
        rows = re.findall(r'text="((?:Auto|\d+p)[^"]*)"', dump_xml(dev))
        if rows:
            break
        time.sleep(0.5)
    idx = next((i for i, t in enumerate(rows) if t.startswith(f"{height}p")), None)
    if idx is None:
        return False
    # The list opens AT the current selection, so clamp to the top before counting down.
    for _ in range(len(rows)):
        dev.key(19, 140)
    for _ in range(idx):
        dev.key(20, 260)
    dev.key(23, 1600)
    return True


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
    # The real user path from PARITY.md: open a title, PLAY, Quality menu, pick 1080p. Breaking Bad
    # is used because its ladder actually carries 1080p (measured earlier: rend=1920x1080).
    s = Step("3 1080p decode")
    launch_home(dev)
    hit = None
    for _ in range(4):                      # rows can still be painting after launch
        hit = find_card(dev, "Breaking Bad") or first_card(dev)
        if hit:
            break
        time.sleep(2)
    s.check(bool(hit), f"found a title to open: {hit[0] if hit else None}")
    if hit:
        focus_card(dev, hit[1])
        dev.key(23, 1500)                  # open Detail, or straight to playback for a resume card
        time.sleep(5)
        xml = dump_xml(dev)
        if 'text="PLAY"' in xml:           # on Detail: start it
            dev.key(23, 1500)
            time.sleep(6)
        pick_quality(dev, 1080)
        st = None
        for _ in range(15):                # up to ~45 s: the rendition has to load and decode
            time.sleep(3)
            st = last_player(dev)
            if st and st["rend"] in ("1920x1080", "1998x1080", "1920x1088"):
                break
        s.check(bool(st), "player diag line present")
        if st:
            s.check(st["rend"] in ("1920x1080", "1998x1080", "1920x1088"),
                    f"rend is 1080-class: {st['rend']}")
            s.check(st["state"] == 3 or st["pos"] > 0, f"playing (state={st['state']} pos={st['pos']})")
    shots.append(dev.shot(os.path.join(OUT, "03-1080p.png")))
    results.append(s.report())

    # ---------------- 4. 4K
    # On the TV the hard proof is the decoded frame: rend must be 3840x2160. On the emulator the
    # software decoder reports 3840x2160@[-] (no 4K support), so the selector correctly rejects 4K
    # and the picture settles at 1080-class - there the assertion is "2160p was selectable, minted
    # and pinned", and the decode itself is a known emulator gap (pc-emulator/PARITY.md).
    physical = bool(re.match(r"^\d{1,3}(\.\d{1,3}){3}:\d+$", serial))
    s = Step("4 2160p" + (" decode" if physical else " mint/pin (emulator cannot decode 4K)"))
    s.check(pick_quality(dev, 2160), "2160p row selected")
    got = None
    for _ in range(30):                     # up to ~90 s: mint, swap, and emulator reject+fallback
        time.sleep(3)
        got = last_player(dev)
        if got and (got["rend"] == "3840x2160" or (not physical and got["rend"] != "-")):
            break
    log = dev.log()
    if physical:
        s.check(bool(got) and got["rend"] == "3840x2160",
                f"rend is 3840x2160: {got['rend'] if got else 'no line'}")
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
    mem = dev.shell("dumpsys", "meminfo", QD)
    m = re.search(r"TOTAL\s+(\d+)", mem)
    total_mb = int(m.group(1)) // 1024 if m else -1
    s.check(0 < total_mb < 400, f"PSS {total_mb} MB (< 400)")
    time.sleep(60)
    mem2 = dev.shell("dumpsys", "meminfo", QD)
    m2 = re.search(r"TOTAL\s+(\d+)", mem2)
    total2 = int(m2.group(1)) // 1024 if m2 else -1
    s.check(total2 < total_mb + 60, f"no runaway growth ({total_mb} -> {total2} MB)")
    results.append(s.report())

    # ---------------- 6. cold start + failover
    # The origin cannot be forced cold (the CDN warms), so a failover word is opportunistic: the
    # hard requirement is that a fresh play reaches video on a live backend with no rebuffers.
    s = Step("6 cold failover")
    dev.shell("am", "force-stop", QD); time.sleep(2)
    dev.clear_log()
    dev.shell("am", "start", "-n", f"{QD}/.MainActivity", "--ei", "vidfastPlay", str(HD_TMDB))
    time.sleep(25)
    st = last_player(dev)
    s.check(bool(st) and st["pos"] > 0, f"playback reached video (pos={st['pos'] if st else 0})")
    if st:
        s.check(st["backend"] not in ("-", ""), f"live backend: {st['backend']}")
    log = dev.log().lower()
    fired = [k for k in ("vixsrc-direct", "auto-resume", "source stalled", "rescue") if k in log]
    s.notes.append(("INFO" if not fired else "PASS") +
                   f": failover signal {'seen: ' + str(fired) if fired else 'not needed (warm origin)'}")
    s.check(not re.search(r"rebufferStart", dev.log()), "no rebuffers")
    shots.append(dev.shot(os.path.join(OUT, "06-failover.png")))
    results.append(s.report())

    print("\n" + "=" * 52)
    print("OVERALL:", "PASS" if all(results) else "FAIL")
    print("screenshots:", OUT)
    sys.exit(0 if all(results) else 1)


if __name__ == "__main__":
    main()
