"""Print the vixsrc master-playlist ladder for one title: does it actually carry 1080p?

Resolves the device-style URL (IP-bound token), fetches the master, and lists every
#EXT-X-STREAM-INF variant with its declared resolution, bandwidth and codecs.

Run: C:\\Users\\obose\\ivriir-build\\venv\\Scripts\\python.exe tools/measure/probe_vixsrc_ladder.py 107113 tv 1 1
"""

import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import measure_resolution as m  # noqa: E402

tmdb = int(sys.argv[1]) if len(sys.argv) > 1 else 107113
typ = sys.argv[2] if len(sys.argv) > 2 else "tv"
season = int(sys.argv[3]) if len(sys.argv) > 3 else 1
episode = int(sys.argv[4]) if len(sys.argv) > 4 else 1

url, referer, ms, note = m.vixsrc_stream(tmdb, typ, season, episode)
print(f"resolve: {note} in {ms} ms")
if not url:
    sys.exit(1)

st, body, t = m.http(url, headers={"User-Agent": m.UA, "Referer": referer or ""}, timeout=20)
text = body.decode("utf-8", "replace")
print(f"master: HTTP {st} in {t:.0f} ms, {len(text)} bytes")
if st != 200:
    sys.exit(1)

lines = [ln.strip() for ln in text.splitlines() if ln.strip()]
variants = 0
for i, ln in enumerate(lines):
    if not ln.startswith("#EXT-X-STREAM-INF:"):
        continue
    attrs = ln.split(":", 1)[1]
    res = re.search(r"RESOLUTION=([0-9]+x[0-9]+)", attrs)
    bw = re.search(r"BANDWIDTH=(\d+)", attrs)
    codecs = re.search(r"CODECS=\"([^\"]+)\"", attrs)
    uri = lines[i + 1] if i + 1 < len(lines) else ""
    variants += 1
    print(
        f"  {variants}. {res.group(1) if res else '?':>10}  "
        f"{int(bw.group(1)) // 1000 if bw else 0:>6} kbps  "
        f"{(codecs.group(1) if codecs else '?')[:36]:36}  {uri[:70]}"
    )
print(f"variants: {variants}")
