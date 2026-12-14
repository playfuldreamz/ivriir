"""Contrast probe: uncached titles that vixsrc carries (the app's fast on-device class).

Measures only the engine lookup and the on-device vixsrc resolve; no runner queue. This is the
class the app can show as PLAYABLE in under a second, as opposed to measure_resolution.py's
sample (engine missing list, where vixsrc 404s).

Run: C:\\Users\\obose\\ivriir-build\\venv\\Scripts\\python.exe tools/measure/probe_vixsrc_speed.py
"""

import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import measure_resolution as m  # noqa: E402

TITLES = [
    (155, "movie", "The Dark Knight"),
    (1399, "tv", "Game of Thrones S1E1"),
    (1396, "tv", "Breaking Bad S1E1"),
    (2316, "tv", "The Office S1E1"),
    (1668, "tv", "Friends S1E1"),
    (680, "movie", "Pulp Fiction"),
    (603, "movie", "The Matrix"),
]

for tmdb, typ, name in TITLES:
    lk = m.lookup(tmdb, typ, 1, 1)
    hit, ms, note = m.vixsrc(tmdb, typ, 1, 1)
    cached = bool(lk["hls"] or lk["candidates"])
    print(
        f"{name:24} lookup={lk['ms']:4}ms cached={str(cached):5} "
        f"vixsrc={ms:4}ms hit={str(hit):5} {note}"
    )
