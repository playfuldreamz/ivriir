"""qa/harness.py — the one adb harness for Ivriir device work.

Consolidates the ad-hoc PowerShell scripts. Everything that bit us is fixed here ONCE:

  * TARGET: refuses to guess. Needs --target or IVRIIR_ADB_TARGET, and a physical serial needs
    --allow-physical. Mirrors qa/adb-target.ps1.
  * STALENESS: builds (assembleRelease) and installs, then compares the installed package's
    lastUpdateTime against the APK mtime and fails if the device is not running what was just
    built. A 5-hour-old APK once made two working fixes look broken.
  * CAPTURE: exec-out bytes straight to disk with a PNG-signature check. PowerShell's `>`
    redirection re-encodes the stream and produces corrupt PNGs; document that here.
  * LOGGING: parses the single `player ...` line the app emits each second
    (attempt/backend/host/state/pwr/pos/buf/rend) instead of scraping segment-load lines, which
    go silent for 90 s whenever the buffer is full.

CLI:
  python qa/harness.py check                       # target + build + install freshness
  python qa/harness.py play <tmdb> [--type tv] [--quality N] [--seconds S] [--out DIR]
  python qa/harness.py find <title-substring>      # via card: testTags
  python qa/harness.py screenshot <name>
"""
import argparse, os, re, subprocess, sys, time, json
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))          # Ivriir/
ADB = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "platform-tools", "adb.exe")
APK = r"C:\Users\obose\ivriir-build\app\outputs\apk\release\app-release.apk"
GRADLE = r"C:\Users\obose\gradle\gradle-8.11.1\bin\gradle.bat"
JAVA_HOME = r"C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot"
SDK = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk")
PHYSICAL = re.compile(r"^\d{1,3}(\.\d{1,3}){3}:\d+$")

TAG = "IvriirDiag"


# ---------------------------------------------------------------- target guard
def devices():
    out = subprocess.run([ADB, "devices"], capture_output=True).stdout.decode("utf-8", "replace")
    found = []
    for line in out.splitlines():
        m = re.match(r"^(\S+)\s+(device|offline|unauthorized|no permissions)", line)
        if m:
            found.append((m.group(1), m.group(2)))
    return found


def resolve_target(target, allow_physical=False):
    """Same contract as adb-target.ps1: never guess, refuse hardware without the flag."""
    explicit = target or os.environ.get("IVRIIR_ADB_TARGET")
    if not explicit:
        attached = ", ".join(f"{s} [{st}]" for s, st in devices()) or "none"
        raise SystemExit(f"no --target and IVRIIR_ADB_TARGET unset (attached: {attached})")
    match = [st for s, st in devices() if s == explicit]
    if not match:
        raise SystemExit(f"target '{explicit}' not attached")
    if match[0] != "device":
        raise SystemExit(f"target '{explicit}' is '{match[0]}', not ready")
    if PHYSICAL.match(explicit) and not allow_physical:
        raise SystemExit(f"'{explicit}' is physical; pass --allow-physical for sign-off")
    return explicit


class Dev:
    def __init__(self, serial):
        self.s = serial

    def adb(self, *a):
        return subprocess.run([ADB, "-s", self.s] + list(a), capture_output=True).stdout.decode("utf-8", "replace")

    def shell(self, *a):
        return self.adb("shell", *a)

    def key(self, code, ms=800):
        self.shell("input", "keyevent", str(code)); time.sleep(ms / 1000.0)

    def shot(self, path):
        """Raw bytes -> file, PNG signature verified. Never PowerShell redirection."""
        os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
        raw = subprocess.run([ADB, "-s", self.s, "exec-out", "screencap", "-p"], capture_output=True).stdout
        if len(raw) < 1000 or raw[:8] != b"\x89PNG\r\n\x1a\n":
            raise RuntimeError(f"screencap returned {len(raw)} bytes, not a PNG")
        with open(path, "wb") as f:
            f.write(raw)
        Image.open(path).convert("RGB").save(re.sub(r"\.png$", "", path) + ".jpg", quality=90)
        return path

    def log(self):
        return self.adb("logcat", "-d", "-s", TAG)

    def clear_log(self):
        self.adb("logcat", "-c")


# ---------------------------------------------------------------- freshness
def last_player(dev):
    """Most recent `player ...` line with a real frame size, else the most recent line.

    After a source swap two player instances briefly coexist and the old one keeps ticking while
    frozen at state=1 with rend=-, so the NEWEST line can describe a dead player. On the TV that made
    a playing 4K picture look stalled. Prefer the newest line that actually reports a rendition.
    """
    lines = [l for l in dev.log().splitlines() if "player attempt=" in l]
    if not lines:
        return None
    pat = (r"player attempt=(\d+) backend=(\S+) host=(\S+) state=(\d+) pwr=(\w+) "
           r"pos=(\d+) buf=(\d+) rend=(\S+)")

    def parse(line):
        m = re.search(pat, line)
        if not m:
            return None
        return dict(attempt=int(m.group(1)), backend=m.group(2), host=m.group(3), state=int(m.group(4)),
                    pwr=m.group(5) == "true", pos=int(m.group(6)), buf=int(m.group(7)), rend=m.group(8))

    for line in reversed(lines):
        p = parse(line)
        if p and p["rend"] != "-":
            return p
    return parse(lines[-1])


def status_text(dev):
    """The OSD status word, read from a fresh uiautomator dump (unique path per call)."""
    tmp = f"/sdcard/u_{int(time.time()*1000)}.xml"
    out = dev.shell("uiautomator", "dump", tmp)
    if "dumped to" not in out:
        return None
    xml = dev.shell("cat", tmp); dev.shell("rm", tmp)
    m = re.search(r'text="(PLAYING|LOADING|PAUSED)', xml)
    return m.group(1) if m else None


def install_fresh(dev, build=True):
    """Build, install, and PROVE the device runs this build."""
    if build:
        env = dict(os.environ, JAVA_HOME=JAVA_HOME, ANDROID_HOME=SDK)
        env["PATH"] = os.path.join(JAVA_HOME, "bin") + os.pathsep + env.get("PATH", "")
        # Delete the APK first. Gradle happily reports assembleRelease UP-TO-DATE and leaves an
        # OLD APK in place, which is how a 5-hour-old build got installed over a fresh fix and made
        # it look broken.
        if os.path.exists(APK):
            os.remove(APK)
        r = subprocess.run([GRADLE, "assembleRelease", "--no-daemon"], cwd=os.path.join(ROOT, "app"),
                           capture_output=True, env=env)
        if r.returncode != 0:
            print(r.stdout.decode("utf-8", "replace")[-1500:]); raise SystemExit("build failed")
    if not os.path.exists(APK):
        raise SystemExit(f"no APK at {APK}")
    built = os.path.getmtime(APK)
    out = dev.adb("install", "-r", APK)
    if "Success" not in out:
        raise SystemExit(f"install failed: {out.strip()[:200]}")
    pkg = dev.shell("dumpsys", "package", "com.ivriir.tv")
    m = re.search(r"lastUpdateTime=(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)", pkg)
    if not m:
        raise SystemExit("cannot read install time")
    if not build:
        # --no-build installs an APK of unknown age on purpose, so there is nothing to diff against.
        print(f"  installed APK (no build; device stamp {m.group(1)})")
        return
    device_str = m.group(1)
    # The DEVICE reports its own wall clock, which is not this machine's timezone (measured:
    # emulator at UTC+5 while the host file mtime is local, both reading :38:30). Compare AGE
    # relative to each clock instead of absolute stamps.
    dev_now = dev.shell("date", "+%Y-%m-%d %H:%M:%S").strip()
    try:
        dev_age = time.mktime(time.strptime(dev_now, "%Y-%m-%d %H:%M:%S")) - \
                  time.mktime(time.strptime(device_str, "%Y-%m-%d %H:%M:%S"))
    except Exception:
        dev_age = 0
    host_age = time.time() - os.path.getmtime(APK)
    if abs(dev_age - host_age) > 120:
        raise SystemExit(
            f"STALE: device build is {int(dev_age)}s old, APK is {int(host_age)}s old "
            f"(device {device_str} / now {dev_now[:19]})")
    print(f"  installed fresh build ({int(dev_age)}s old on device)")


# ---------------------------------------------------------------- actions
def on_search_screen(dev):
    xml = dump_xml(dev)
    return 'Search once. It plays. No provider lists.' in xml


def on_home(dev):
    xml = dump_xml(dev)
    return "Continue watching" in xml or "Trending" in xml


def dump_xml(dev):
    tmp = f"/sdcard/u_{int(time.time()*1000)}.xml"
    if "dumped to" not in dev.shell("uiautomator", "dump", tmp):
        return ""
    xml = dev.shell("cat", tmp)
    dev.shell("rm", tmp)
    return xml


def launch_home(dev, quality=0):
    """Fresh app start, parked on the HOME grid.

    The app restores its last screen across restarts, so it can come back on Search (whose text
    field grabs key events and turns every DOWN into keyboard navigation). BACK out until the Home
    grid is actually showing; if BACK escapes to the launcher, start the app again.
    """
    dev.shell("am", "force-stop", "com.ivriir.tv"); time.sleep(2)
    dev.clear_log()
    dev.shell("am", "start", "-n", "com.ivriir.tv/.MainActivity", "--ei", "setQuality", str(quality))
    time.sleep(9)
    # Each dump costs ~4 s on the TV, so cap the polling: Home loads well inside the first sleep.
    for _ in range(3):
        xml = dump_xml(dev)
        if "Continue watching" in xml or "Trending" in xml:
            return
        if "Search once" not in xml and "IVRIIR" not in xml:     # fell out to the launcher
            dev.shell("am", "start", "-n", "com.ivriir.tv/.MainActivity", "--ei", "setQuality", str(quality))
            time.sleep(6)
            continue
        dev.key(4, 900); time.sleep(1)


def find_card(dev, want, max_scrolls=6):
    """Locate a Home card by its title, from accessibility dumps.

    The cards carry contentDescription = the title, so a whole ROW is readable in one dump
    (measured: testTag does not surface as resource-id on API 28; contentDescription does).
    A dump only contains the rows currently on screen, so the grid is scrolled a row at a time -
    a few seconds total instead of the ~7 min open-every-card walk this replaces.

    Returns (title, (x, y)) or None.
    """
    def scan(xml):
        for m in re.finditer(r'content-desc="([^"]+)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
            title = m.group(1)
            if want.lower() in title.lower():
                x1, y1, x2, y2 = (int(m.group(i)) for i in (2, 3, 4, 5))
                return title, ((x1 + x2) // 2, (y1 + y2) // 2)
        return None

    # launch_home leaves focus on row 0; the target may be further down, so scan a row at a time.
    # NOTE: dump only contains on-screen rows, so this scrolls the grid as it goes.
    for i in range(max_scrolls):
        hit = scan(dump_xml(dev))
        if hit:
            return hit
        dev.key(20, 700)          # one row down
        time.sleep(0.8)
    return None


def first_card(dev):
    """Title + centre of the first titled card on the current screen, or None.

    Home content rotates, so a smoke check should not hardcode a title that may not be listed.
    """
    xml = dump_xml(dev)
    m = re.search(r'content-desc="([^"]+)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m:
        return None
    x1, y1, x2, y2 = (int(m.group(i)) for i in range(2, 6))
    return m.group(1), ((x1 + x2) // 2, (y1 + y2) // 2)


def focused_bounds(dev):
    """Bounds of the currently focused node, or None.

    Verified behaviour to drive this: on launch focus sits on the Continue-watching card, RIGHT
    jumps UP to the Search button, and only DOWN enters the poster grid. So the walk is
    row-first (DOWN until the focused bounds overlap the target row), then column (RIGHT).
    """
    xml = dump_xml(dev)
    m = re.search(r'<node [^>]*focused="true"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m:
        m = re.search(r'<node [^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*focused="true"', xml)
    return tuple(int(m.group(i)) for i in range(1, 5)) if m else None


def _geom(xml):
    """(focused_bounds, card_centres) from one dump. card_centres derive the on-screen pitch."""
    fb = None
    m = (re.search(r'<node [^>]*focused="true"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml) or
         re.search(r'<node [^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*focused="true"', xml))
    if m:
        fb = tuple(int(m.group(i)) for i in range(1, 5))
    xs = []
    for c in re.finditer(r'content-desc="[^"]+"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
        x1, y1, x2, y2 = (int(c.group(i)) for i in (1, 2, 3, 4))
        # G7 gave the rail, top-bar buttons and hero actions content-desc too. Only the poster
        # cards feed the pitch: content area (left of the rail), card-width boxes, at least 100 px
        # tall (excludes the wide, short action buttons).
        if x2 > 1450 or (x2 - x1) > 230 or (y2 - y1) < 100:
            continue
        xs.append((x1 + x2) // 2)
    return fb, sorted(xs)


def focus_card(dev, target_xy, rounds=3):
    """D-pad focus onto the card at `target_xy`.

    A TV accessibility dump costs ~4 s, so stepping one key per dump is far too slow (measured 47 s
    and still 68 px off). Instead this dumps ONCE, derives the card pitch from the on-screen card
    centres, presses the whole distance in one go, and verifies with a single dump - at most
    `rounds` corrections.
    """
    tx, ty = target_xy
    for _ in range(rounds):
        fb, xs = _geom(dump_xml(dev))
        if fb is None:
            dev.key(20, 300); continue
        b = fb
        cy, cx = (b[1] + b[3]) // 2, (b[0] + b[2]) // 2
        if cy < 200:                                  # on the header/Search button
            dev.key(20, 400); continue
        # Row first.
        if abs(cy - ty) > 100:
            steps = max(1, round(abs(cy - ty) / max(1, b[3] - b[1] + 24)))
            for _ in range(min(steps, 6)):
                dev.key(20 if cy < ty else 19, 200)
            continue
        # Column: pitch from the dump, or the focused card's own width if only one is listed.
        pitch = None
        if len(xs) >= 2:
            deltas = [b - a for a, b in zip(xs, xs[1:]) if b - a > 50]
            if deltas:
                pitch = sorted(deltas)[len(deltas) // 2]
        pitch = pitch or max(1, b[2] - b[0] + 8)
        if cx < tx - 40:
            for _ in range(min(max(1, round((tx - cx) / pitch)), 8)):
                dev.key(22, 170)
        elif cx > tx + 40:
            for _ in range(min(max(1, round((cx - tx) / pitch)), 8)):
                dev.key(21, 170)
        else:
            return True
    # Final confirmation with a wider tolerance.
    fb, _ = _geom(dump_xml(dev))
    if fb is None:
        return False
    return abs(((fb[0] + fb[2]) // 2) - tx) <= 120 and abs(((fb[1] + fb[3]) // 2) - ty) <= 140


def tap(dev, xy):
    dev.shell("input", "tap", str(xy[0]), str(xy[1])); time.sleep(1.2)


def play(dev, tmdb, typ="movie", quality=0, seconds=25, out_dir="qa/out", native=False):
    """Start a title and sample it.

    native=True uses the `vidfastPlay` hook, which mints through VidfastDirect and drives the real
    ExoPlayer, so the `player` diag line exists. A plain `tmdb` deep link can land on the WebView
    fallback player (seen here as the OSD 'not cached yet - queued - fallback player'), which has
    no diag ticker at all.
    """
    d = os.path.join(ROOT, out_dir); os.makedirs(d, exist_ok=True)
    dev.shell("am", "force-stop", "com.ivriir.tv"); time.sleep(2)
    dev.clear_log()
    if native:
        dev.shell("am", "start", "-n", "com.ivriir.tv/.MainActivity", "--ei", "vidfastPlay", str(tmdb))
    else:
        dev.shell("am", "start", "-n", "com.ivriir.tv/.MainActivity",
                  "--ei", "setQuality", str(quality), "--ei", "tmdb", str(tmdb), "--es", "type", typ)
    time.sleep(10 if native else 8)
    if native:
        time.sleep(seconds)
    else:
        dev.key(23, 1200)                  # PLAY
        time.sleep(seconds)
    name = f"play-{tmdb}-q{quality}"
    dev.shot(os.path.join(d, name + ".png"))
    return last_player(dev)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("cmd", choices=["check", "play", "find", "screenshot", "home"])
    p.add_argument("arg", nargs="?")
    p.add_argument("--target", default=None)
    p.add_argument("--allow-physical", action="store_true")
    p.add_argument("--type", default="movie")
    p.add_argument("--quality", type=int, default=0)
    p.add_argument("--seconds", type=int, default=25)
    p.add_argument("--out", default="qa/out")
    p.add_argument("--no-build", action="store_true")
    p.add_argument("--native", action="store_true", help="play through ExoPlayer via vidfastPlay")
    a = p.parse_args()

    serial = resolve_target(a.target, a.allow_physical)
    dev = Dev(serial)
    print(f"target: {serial}")

    if a.cmd == "check":
        install_fresh(dev, build=not a.no_build)
        print("check OK")

    elif a.cmd == "home":
        install_fresh(dev, build=not a.no_build)
        launch_home(dev)
        print(dev.shot(os.path.join(ROOT, a.out, "home.png")))

    elif a.cmd == "play":
        install_fresh(dev, build=not a.no_build)
        info = play(dev, int(a.arg), a.type, a.quality, a.seconds, a.out, native=a.native)
        print(json.dumps(info, indent=2))

    elif a.cmd == "find":
        launch_home(dev)
        t0 = time.time()
        hit = find_card(dev, a.arg)
        dt = time.time() - t0
        print(f"found={hit!r} in {dt:.1f}s")
        if hit:
            # The dump left us scrolled to the right row; walk to the column and open it.
            focus_card(dev, hit[1])
            dev.key(23, 1200)
            time.sleep(3)
            print(dev.shot(os.path.join(ROOT, a.out, "find-detail.png")))

    elif a.cmd == "screenshot":
        print(dev.shot(os.path.join(ROOT, a.out, (a.arg or "shot") + ".png")))


if __name__ == "__main__":
    main()
