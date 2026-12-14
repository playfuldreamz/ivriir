"""Measure how long each uncached title takes to become playable, in the app's own order.

Per title:
  1. GET /v1/play                      — engine cache lookup (what Detail does first)
  2. vixsrc from this machine          — what the app resolves on the device before queueing.
                                          vixsrc tokens are IP-bound; the emulator NATs through
                                          this host, so the egress IP is the same.
  3. POST /v1/request + poll /v1/play  — the runner / Browser-Rendering path, polled every 2 s
                                          (the app polls every 3 s, so app-visible time is a
                                          little higher: up to one poll interval).

Writes qa/runs/resolution-<timestamp>.json and prints a table.

Run: C:\\Users\\obose\\ivriir-build\\venv\\Scripts\\python.exe qa/measure_resolution.py
"""

import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

BASE = "https://ivriir-engine.oboseuwadiale.workers.dev"
UA = (
    "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
)
ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

# Seven titles the engine reports as missing (13/41 home-pool titles were uncached on 2026-12-14).
TITLES = [
    (1632181, "movie", "Accidental Partners", 1, 1),
    (1311031, "movie", "Demon Slayer: Kimetsu no Yaiba Infinity Castle", 1, 1),
    (1481600, "movie", "Operation Kabul", 1, 1),
    (1301248, "movie", "Between 2 Families", 1, 1),
    (22980, "tv", "Watch What Happens Live with Andy Cohen", 1, 1),
    (59941, "tv", "The Tonight Show Starring Jimmy Fallon", 1, 1),
    (2224, "tv", "The Daily Show", 1, 1),
]

MAX_WAIT = 120.0
POLL = 2.0


def http(url, data=None, headers=None, timeout=30):
    req = urllib.request.Request(
        url, data=data, headers=headers or {"User-Agent": UA}
    )
    t0 = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, r.read(), (time.perf_counter() - t0) * 1000
    except urllib.error.HTTPError as e:
        return e.code, b"", (time.perf_counter() - t0) * 1000
    except Exception:  # noqa: BLE001 - a dead host is a measurement
        return 0, b"", (time.perf_counter() - t0) * 1000


def play_url(tmdb, typ, season, episode):
    q = f"id={tmdb}&type={typ}"
    if typ == "tv":
        q += f"&season={season}&episode={episode}"
    return f"{BASE}/v1/play?{q}"


def lookup(tmdb, typ, season, episode):
    st, body, ms = http(play_url(tmdb, typ, season, episode), timeout=25)
    try:
        j = json.loads(body)
    except Exception:  # noqa: BLE001
        j = {}
    return {
        "status": st,
        "ms": round(ms),
        "hls": bool(j.get("hlsUrl")),
        "candidates": len(j.get("candidates") or []),
        "options": len(j.get("options") or []),
        "backend": j.get("hlsBackend"),
    }


def vixsrc_stream(tmdb, typ, season, episode):
    """Mirror of VixsrcDirect.resolve, returning the playable URL too."""
    t0 = time.perf_counter()
    page = (
        f"https://vixsrc.to/tv/{tmdb}/{season}/{episode}"
        if typ == "tv"
        else f"https://vixsrc.to/movie/{tmdb}"
    )
    api = (
        f"https://vixsrc.to/api/tv/{tmdb}/{season}/{episode}"
        if typ == "tv"
        else f"https://vixsrc.to/api/movie/{tmdb}"
    )
    http("https://vixsrc.to/", headers={"User-Agent": UA, "Referer": "https://vixsrc.to/"}, timeout=15)

    st, body, _ = http(api, headers={"User-Agent": UA, "Referer": page}, timeout=15)
    if st != 200:
        return None, None, round((time.perf_counter() - t0) * 1000), f"api:{st}"
    try:
        src = json.loads(body).get("src")
    except Exception:  # noqa: BLE001
        src = None
    if not src:
        return None, None, round((time.perf_counter() - t0) * 1000), "no-src"

    embed = src if src.startswith("http") else "https://vixsrc.to" + src
    st, html, _ = http(embed, headers={"User-Agent": UA, "Referer": page}, timeout=15)
    if st != 200:
        return None, None, round((time.perf_counter() - t0) * 1000), f"embed:{st}"
    text = html.decode("utf-8", "replace")
    token = re.search(r"'token':\s*'([0-9a-fA-F]+)'", text)
    expires = re.search(r"'expires':\s*'(\d+)'", text)
    root = re.search(r"url:\s*'(https://[^']+/playlist/\d+)'", text)
    if not (token and expires and root):
        return None, None, round((time.perf_counter() - t0) * 1000), "no-playlist-token"

    url = (
        f"{root.group(1)}?token={token.group(1)}"
        f"&expires={expires.group(1)}&lang=en"
    )
    st, pl, _ = http(url, headers={"User-Agent": UA, "Referer": embed}, timeout=15)
    ok = st == 200 and pl.decode("utf-8", "replace").lstrip().startswith("#EXTM3U")
    ms = round((time.perf_counter() - t0) * 1000)
    if not ok:
        return None, None, ms, f"playlist:{st}-not-m3u8"
    return url, embed, ms, f"playlist:{st}"


def vixsrc(tmdb, typ, season, episode):
    url, _referer, ms, note = vixsrc_stream(tmdb, typ, season, episode)
    return url is not None, ms, note


def runner(tmdb, typ, title, season, episode):
    payload = json.dumps(
        {"tmdbId": tmdb, "type": typ, "title": title, "season": season, "episode": episode}
    ).encode()
    st, body, ms = http(
        f"{BASE}/v1/request",
        data=payload,
        headers={"User-Agent": UA, "Content-Type": "application/json"},
        timeout=30,
    )
    req_st = st
    try:
        req = json.loads(body)
    except Exception:  # noqa: BLE001
        req = {}
    t0 = time.perf_counter()
    deadline = t0 + MAX_WAIT
    while time.perf_counter() < deadline:
        time.sleep(POLL)
        st, pb, _ = http(play_url(tmdb, typ, season, episode), timeout=20)
        try:
            j = json.loads(pb)
        except Exception:  # noqa: BLE001
            j = {}
        if j.get("hlsUrl") or (j.get("candidates") or []):
            return {
                "ok": True,
                "seconds": round(time.perf_counter() - t0, 1),
                "request_ms": round(ms),
                "request_status": req_st,
                "dispatched": req.get("dispatched"),
                "backend": j.get("hlsBackend") or "candidates",
            }
    return {
        "ok": False,
        "seconds": MAX_WAIT,
        "request_ms": round(ms),
        "request_status": req_st,
        "dispatched": req.get("dispatched"),
        "backend": None,
    }


def main():
    import argparse

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tmdb", type=int, help="measure one title instead of the default seven")
    parser.add_argument("--type", choices=["movie", "tv"], default="tv")
    parser.add_argument("--season", type=int, default=1)
    parser.add_argument("--episode", type=int, default=1)
    parser.add_argument("--title", default="")
    args = parser.parse_args()
    titles = (
        [(args.tmdb, args.type, args.title or f"tmdb:{args.tmdb}", args.season, args.episode)]
        if args.tmdb
        else TITLES
    )

    out_dir = os.path.join(ROOT, "qa", "runs")
    os.makedirs(out_dir, exist_ok=True)
    stamp = time.strftime("%Y%m%d-%H%M%S")
    out_path = os.path.join(out_dir, f"resolution-{stamp}.json")

    rows = []
    print(f"{'title':44} {'lookup':>8} {'vixsrc':>8} {'path':>12} {'to playable':>12}")
    for tmdb, typ, title, season, episode in titles:
        lk = lookup(tmdb, typ, season, episode)
        hit, vms, note = vixsrc(tmdb, typ, season, episode)
        row = {
            "tmdb": tmdb,
            "type": typ,
            "title": title,
            "season": season,
            "episode": episode,
            "lookup_ms": lk["ms"],
            "lookup_cached": bool(lk["hls"] or lk["candidates"]),
            "lookup_options": lk["options"],
            "vixsrc_hit": hit,
            "vixsrc_ms": vms,
            "vixsrc_note": note,
        }
        if hit:
            row["path"] = "vixsrc"
            row["to_playable_s"] = round((lk["ms"] + vms) / 1000, 2)
        else:
            run = runner(tmdb, typ, title, season, episode)
            row["path"] = "runner" if run["ok"] else "unresolved"
            row["runner"] = run
            if run["ok"]:
                row["to_playable_s"] = round(
                    (lk["ms"] + vms + run["seconds"] * 1000) / 1000, 1
                )
            else:
                row["to_playable_s"] = None
        rows.append(row)
        tp = f"{row['to_playable_s']}s" if row["to_playable_s"] is not None else "-"
        print(
            f"{title[:44]:44} {lk['ms']:>7}ms {str(vms)+'ms':>8} "
            f"{row['path']:>12} {tp:>12}"
        )

    with open(out_path, "w", encoding="utf-8") as f:
        json.dump(
            {
                "measured_at": time.strftime("%Y-%m-%dT%H:%M:%S"),
                "engine": BASE,
                "poll_seconds": POLL,
                "max_wait_seconds": MAX_WAIT,
                "rows": rows,
            },
            f,
            indent=2,
        )
    print(f"\nwrote {out_path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
