"""Cold/1080p/4K sweep on emulator-5554.

Navigates by the app's tmdb deep link (deterministic) instead of Home D-pad walking, then drives
the Quality menu with the D-pad and verifies each tier with a lookable screenshot plus logcat
evidence. Every claim in the report is taken from those two sources.

Tier checks per title:
  Auto   - does it play at all, and if cinesrc is slow does the rescue fire?
  1080p  - does VidfastDirect failover engage when cinesrc is under ~6 Mbps?
  2160p  - does the mint succeed with has2160=true and headers captured?
"""
import subprocess, time, os, re, json

ADB = r"C:\Users\obose\AppData\Local\Android\Sdk\platform-tools\adb.exe"
OUT = r"C:\Users\obose\Documents\Projects\Ivriir\qa\pc-emulator\sweep"
S = "emulator-5554"
os.makedirs(OUT, exist_ok=True)

def adb(*a):
    return subprocess.run([ADB, "-s", S] + list(a), capture_output=True).stdout.decode("utf-8", "replace")

def key(c, ms=900):
    adb("shell", "input", "keyevent", str(c)); time.sleep(ms / 1000.0)

def look(name):
    raw = subprocess.run([ADB, "-s", S, "exec-out", "screencap", "-p"], capture_output=True).stdout
    p = os.path.join(OUT, name + ".png"); open(p, "wb").write(raw)
    from PIL import Image
    Image.open(p).convert("RGB").save(os.path.join(OUT, name + ".jpg"), quality=88)

def log():
    return adb("logcat", "-d", "-s", "IvriirDiag")

def open_title(tmdb, typ):
    adb("shell", "am", "force-stop", "com.ivriir.tv"); time.sleep(2)
    adb("logcat", "-c")
    adb("shell", "am", "start", "-n", "com.ivriir.tv/.MainActivity",
        "--ei", "setQuality", "0", "--ei", "tmdb", str(tmdb), "--es", "type", typ)
    time.sleep(8)

def open_quality_menu():
    key(19); key(20); key(22); key(23); time.sleep(3)

def pick_tier(index):
    # menu starts on Auto; index 1 = first rendition
    for _ in range(index):
        key(20, 600)
    key(23, 1200)

def stats():
    l = log()
    mbps = [float(v) for v in re.findall(r"mbps=([\d.]+)", l)]
    return {
        "loads": len(re.findall(r"load#\d+", l)),
        "minMbps": min(mbps) if mbps else None,
        "maxMbps": max(mbps) if mbps else None,
        "rebuffers": len(re.findall(r"rebufferStart", l)),
        "autoResume": len(re.findall(r"auto-resume", l)),
        "stalled": len(re.findall(r"source stalled", l)),
        "vixsrc": len(re.findall(r"vixsrc-direct", l)),
        "vidfastMint": len(re.findall(r"vidfast: mint", l)),
        "has2160": "has2160\":true" in l or "\"has2160\":true" in l,
        "headers": (re.findall(r"headers sent = (.+)", l) or ["-"])[-1],
        "rends": sorted(set(re.findall(r"rend=(\d+x\d+)", l))),
    }

TITLES = [
    (980431, "movie", "avatar-aang", "Avatar Aang"),
    (389, "movie", "12-angry-men", "12 Angry Men"),
    (1396, "tv", "breaking-bad", "Breaking Bad S1E1"),
    (1560520, "movie", "batman", "Batman Knightfall"),
]

results = {}
for tmdb, typ, slug, name in TITLES:
    print(f"\n=== {name} ===")
    r = {}
    open_title(tmdb, typ)
    key(23, 1200)          # PLAY from Detail
    time.sleep(25)
    look(f"{slug}-auto")
    r["auto"] = stats()
    print(f"  auto: loads={r['auto']['loads']} minMbps={r['auto']['minMbps']} "
          f"rebuf={r['auto']['rebuffers']} stalled={r['auto']['stalled']} vixsrc={r['auto']['vixsrc']}")

    # 1080p: Auto -> down to the 1080p row (index 1) and select
    open_quality_menu()
    pick_tier(1)
    time.sleep(25)
    look(f"{slug}-1080")
    r["1080"] = stats()
    print(f"  1080p: rends={r['1080']['rends']} vidfastMint={r['1080']['vidfastMint']} "
          f"rebuf={r['1080']['rebuffers']}")

    # 2160p: the last row of the menu
    open_quality_menu()
    for _ in range(4):
        key(20, 500)
    key(23, 1200)
    time.sleep(35)
    look(f"{slug}-4k")
    r["4k"] = stats()
    print(f"  4k: mint={r['4k']['vidfastMint']} has2160={r['4k']['has2160']} "
          f"headers={r['4k']['headers']} rends={r['4k']['rends']}")

    results[name] = r
    print(f"  saved {slug}-*.jpg")

with open(os.path.join(OUT, "results.json"), "w") as f:
    json.dump(results, f, indent=2)
print("\n=== done, results.json written ===")
