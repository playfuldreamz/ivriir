"""Look at the emulator: capture a real screenshot and save it as a viewable JPEG.

Everything here goes through subprocess bytes so PowerShell's text pipeline cannot corrupt the PNG.
Usage: python look.py <name> [adb-serial]
"""
import subprocess, sys, os
from PIL import Image

ADB = r"C:\Users\obose\AppData\Local\Android\Sdk\platform-tools\adb.exe"
OUT = r"C:\Users\obose\Documents\Projects\Ivriir\qa\pc-emulator"

name = sys.argv[1] if len(sys.argv) > 1 else "look"
serial = sys.argv[2] if len(sys.argv) > 2 else "emulator-5554"

raw = subprocess.run([ADB, "-s", serial, "exec-out", "screencap", "-p"],
                     capture_output=True).stdout
if len(raw) < 1000:
    print("  capture failed: only %d bytes" % len(raw)); sys.exit(1)

png = os.path.join(OUT, name + ".png")
open(png, "wb").write(raw)
im = Image.open(png); im.load()
jpg = os.path.join(OUT, name + ".jpg")
im.convert("RGB").save(jpg, quality=92)
print("  %s  %dx%d  %d bytes -> %s" % (name, im.size[0], im.size[1], len(raw), jpg))
