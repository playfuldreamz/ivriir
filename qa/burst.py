"""Capture a burst of frames straight to disk, then report per-frame mean brightness.

Used to prove a swap never shows a black frame: brightness ~0 is black. Frames are numbered so
they can be eyeballed in order. Raw PNG bytes, no shell redirection (which corrupts them).

Usage: python burst.py <serial> <out-dir> <count> <interval-ms>
"""
import subprocess, sys, os, time
from PIL import Image, ImageStat

ADB = r"C:\Users\obose\AppData\Local\Android\Sdk\platform-tools\adb.exe"
serial, out, count, interval = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4])
os.makedirs(out, exist_ok=True)

for i in range(count):
    t0 = time.time()
    raw = subprocess.run([ADB, "-s", serial, "exec-out", "screencap", "-p"], capture_output=True).stdout
    if len(raw) > 1000 and raw[:8] == b"\x89PNG\r\n\x1a\n":
        p = os.path.join(out, f"f{i:02d}.png")
        open(p, "wb").write(raw)
        im = Image.open(p).convert("L")
        # Ignore the OSD strip; sample the video area only (top 60% of the panel).
        w, h = im.size
        video = im.crop((0, 0, w, int(h * 0.6)))
        print(f"{i:02d} mean={ImageStat.Stat(video).mean[0]:.1f}")
    else:
        print(f"{i:02d} capture failed ({len(raw)} bytes)")
    wait = (interval / 1000.0) - (time.time() - t0)
    if wait > 0:
        time.sleep(wait)
