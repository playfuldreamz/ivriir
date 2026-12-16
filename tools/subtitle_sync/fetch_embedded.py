#!/usr/bin/env python3
"""Capture vixsrc embedded subtitle renditions + audio for Phase 0 offline analysis.

vixsrc master playlists are IP-bound and device-minted in production (VixsrcDirect.kt); this
host-side helper reuses the same HTTP mint from tools/probe/backends.py (VixsrcBackend) from
the current machine's IP so the embedded tracks can be pulled offline. It is research/QA
tooling only: no app/engine change, signed URLs are never printed or written to reports, and
downloaded subtitle bytes/audio stay under the gitignored qa/runs/ output folder.

Usage:
  python tools/subtitle_sync/fetch_embedded.py --tmdb 107113 --season 3 --episode 1 \
      --audio-seconds 120 --out qa/runs/subtitle-sync-embedded/s3e1

Then runs the existing offline estimator (baseline.run_offline) on each English rendition
with --vad auto and writes one baseline.json per rendition under <out>/<slug>/.
"""
from __future__ import annotations

import argparse
import json
import pathlib
import re
import sys
import urllib.parse

import imageio_ffmpeg

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parents[1]
sys.path.insert(0, str(HERE))
sys.path.insert(0, str(ROOT / "tools" / "probe"))
import baseline as base  # noqa: E402
from curl_cffi import requests  # noqa: E402
import backends  # noqa: E402

UA = (
    "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
)


def fetch_and_analyze(args: argparse.Namespace) -> int:
    out = pathlib.Path(args.out)
    tracks = out / "tracks"
    tracks.mkdir(parents=True, exist_ok=True)
    req = backends.ResolveRequest(args.tmdb, args.type, args.season, args.episode)
    sess = requests.Session(impersonate="chrome")
    streams = backends.VixsrcBackend().resolve(req, sess)
    if not streams:
        print("vixsrc resolve returned no stream")
        return 2
    master_url, embed_ref = streams[0].url, streams[0].referer
    headers = {"Referer": embed_ref, "User-Agent": UA}
    r = sess.get(master_url, headers=headers, timeout=25)
    if r.status_code != 200:
        print(f"master fetch failed status={r.status_code}")
        return 2
    master = r.text
    base_url = master_url.split("?", 1)[0].rsplit("/", 1)[0] + "/"

    medias = []
    for ln in master.splitlines():
        if ln.startswith("#EXT-X-MEDIA:"):
            attrs = dict(re.findall(r'([A-Z0-9-]+)=("[^"]*"|[^,]*)', ln[len("#EXT-X-MEDIA:") :]))
            medias.append({k: v.strip('"') for k, v in attrs.items()})
    subs = [m for m in medias if m.get("TYPE") == "SUBTITLES"]
    audios = [m for m in medias if m.get("TYPE") == "AUDIO"]
    print(f"master ok size={len(master)} subtitles={len(subs)} audios={len(audios)}")

    saved = []
    for m in subs:
        name = m.get("NAME", "sub").strip()
        slug = re.sub(r"[^a-z0-9]+", "_", name.lower()).strip("_") or "sub"
        lang = (m.get("LANGUAGE") or "").lower()
        is_en = lang.startswith("en") or name.lower().startswith("english")
        if not args.all_langs and not is_en:
            continue
        uri = m.get("URI") or ""
        if not uri:
            continue
        pl_url = urllib.parse.urljoin(base_url, uri)
        pr = sess.get(pl_url, headers=headers, timeout=20)
        if pr.status_code != 200:
            print(f"subtitle playlist {name} failed status={pr.status_code}")
            continue
        segs = [x.strip() for x in pr.text.splitlines() if x.strip() and not x.startswith("#")]
        if not segs:
            print(f"subtitle playlist {name} has no segment")
            continue
        vtt_url = urllib.parse.urljoin(pl_url, segs[0])
        vr = sess.get(vtt_url, headers=headers, timeout=20)
        if vr.status_code != 200:
            print(f"subtitle vtt {name} failed status={vr.status_code}")
            continue
        fname = f"vixsrc-{args.tmdb}-s{args.season}e{args.episode}-{slug}.vtt"
        (tracks / fname).write_bytes(vr.content)
        saved.append({"name": name, "slug": slug, "lang": lang, "path": str(tracks / fname), "en": is_en})
        print(f"vtt {name} status=200 bytes={len(vr.content)} en={is_en}")

    audio_uri = None
    for m in audios:
        name = (m.get("NAME") or "").lower()
        lang = (m.get("LANGUAGE") or "").lower()
        if lang.startswith("en") or name.startswith("english"):
            audio_uri = m.get("URI")
            break
    if audio_uri is None and audios:
        audio_uri = audios[0].get("URI")
    if audio_uri is None:
        print("no audio rendition in master")
        return 2
    wav = out / "audio" / f"vixsrc-{args.tmdb}-s{args.season}e{args.episode}-en-{int(args.audio_seconds)}s.wav"
    wav.parent.mkdir(parents=True, exist_ok=True)
    ok, err = base.extract_audio(
        imageio_ffmpeg.get_ffmpeg_exe(),
        {"url": audio_uri, "referer": embed_ref},
        str(wav),
        float(args.audio_seconds),
        float(args.audio_seconds) + 90.0,
    )
    if not ok:
        print(f"audio extract failed: {err}")
        return 2
    print(f"audio ok seconds={args.audio_seconds} bytes={wav.stat().st_size}")

    results = []
    if not args.no_analyze:
        for s in saved:
            if not s["en"]:
                continue
            sub_out = out / s["slug"]
            ns = argparse.Namespace(
                out=str(sub_out),
                vtt=s["path"],
                audio=str(wav),
                offline_title=f"{args.title or req.tmdb_id} S{args.season}E{args.episode} embedded {s['name']}",
                vad="auto",
                search_ms=args.search_ms,
                window_seconds=args.window_seconds,
                label_offset_ms=None,
            )
            res = base.run_offline(ns)
            rec = res["records"][0]
            results.append(
                {
                    "name": s["name"],
                    "status": rec.get("status"),
                    "cues": rec.get("analyzed_cues"),
                    "offset_ms": rec.get("offset_ms"),
                    "slope_ms_per_min": rec.get("slope_ms_per_min"),
                    "residual_p95_ms": rec.get("residual_p95_ms"),
                    "matched_cue_ratio": rec.get("matched_cue_ratio"),
                    "piecewise_suspected": rec.get("piecewise_suspected"),
                    "gate_estimate": rec.get("gate_estimate"),
                    "out": str(sub_out),
                }
            )
    (out / "embedded_summary.json").write_text(json.dumps(results, indent=2), encoding="utf-8")
    print(json.dumps(results, indent=2))
    return 0


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description="Capture + analyze vixsrc embedded subtitle renditions")
    ap.add_argument("--tmdb", type=int, required=True)
    ap.add_argument("--type", default="tv", choices=("tv", "movie"))
    ap.add_argument("--season", type=int, default=1)
    ap.add_argument("--episode", type=int, default=1)
    ap.add_argument("--title", default="")
    ap.add_argument("--out", required=True)
    ap.add_argument("--audio-seconds", type=float, default=120.0)
    ap.add_argument("--window-seconds", type=float, default=60.0)
    ap.add_argument("--search-ms", type=int, default=15000)
    ap.add_argument("--all-langs", action="store_true", help="also download non-English subtitle renditions")
    ap.add_argument("--no-analyze", action="store_true")
    args = ap.parse_args(argv)
    return fetch_and_analyze(args)


if __name__ == "__main__":
    sys.exit(main())
