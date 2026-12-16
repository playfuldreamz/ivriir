#!/usr/bin/env python3
"""Capture vixsrc embedded subtitle renditions + audio for Phase 0/1 offline analysis.

vixsrc master playlists are IP-bound and device-minted in production (VixsrcDirect.kt); this
host-side helper reuses the same HTTP mint from tools/probe/backends.py (VixsrcBackend) from
the current machine's IP so the embedded tracks can be pulled offline. It is research/QA
tooling only: no app/engine change, signed URLs are never printed or written to reports, and
downloaded subtitle bytes/audio stay under the gitignored qa/runs/ output folder.

Audio is fetched from the HLS audio rendition's segments in parallel (8 workers) into a local
AES-128 HLS playlist cache, then decoded with ffmpeg; `--audio-seconds 0` extracts the full
rendition (e.g. a whole episode) for full-track artifact runs.

Usage:
  python tools/subtitle_sync/fetch_embedded.py --tmdb 107113 --season 3 --episode 1 \
      --audio-seconds 120 --out qa/runs/subtitle-sync-embedded/s3e1
"""
from __future__ import annotations

import argparse
import concurrent.futures as cf
import json
import pathlib
import re
import shutil
import subprocess
import sys
import threading
import time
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
_tls = threading.local()


def _session() -> requests.Session:
    s = getattr(_tls, "session", None)
    if s is None:
        s = requests.Session(impersonate="chrome")
        _tls.session = s
    return s


def _download_hls_audio_parallel(
    playlist_url: str,
    referer: str,
    wav_path: pathlib.Path,
    ffmpeg_exe: str,
    max_seconds: float = 0.0,
    timeout_s: float = 300.0,
    workers: int = 8,
) -> tuple[bool, str]:
    """Download HLS audio segments in parallel to a local VOD playlist, decode with ffmpeg.

    max_seconds <= 0 downloads all segments; otherwise only enough segments to cover the clip
    plus a 2 s margin are downloaded and ffmpeg applies `-t`. Signed URLs stay in memory only.
    """
    headers = {"Referer": referer, "User-Agent": UA}
    cache = wav_path.parent / (wav_path.stem + "_hls")
    if cache.exists():
        shutil.rmtree(cache, ignore_errors=True)
    cache.mkdir(parents=True, exist_ok=True)
    try:
        pr = _session().get(playlist_url, headers=headers, timeout=25)
        if pr.status_code != 200:
            return False, f"audio playlist status={pr.status_code}"
        lines = pr.text.splitlines()
        want_all = not max_seconds or max_seconds <= 0
        target_dur = 0.0 if want_all else float(max_seconds) + 2.0

        out_lines = [
            "#EXTM3U",
            "#EXT-X-VERSION:3",
            "#EXT-X-TARGETDURATION:10",
            "#EXT-X-PLAYLIST-TYPE:VOD",
        ]
        key_files: dict[str, str] = {}
        local_lines: list[str] = []
        jobs: list[tuple[int, str, str]] = []
        pending_extinf: str | None = None
        total_dur = 0.0
        seg_idx = 0
        for raw in lines:
            line = raw.strip()
            if not line:
                continue
            if line.startswith("#EXTINF:"):
                pending_extinf = line
                continue
            if line.startswith("#EXT-X-KEY:"):
                m = re.search(r'URI="([^"]+)"', line)
                if m:
                    key_url = urllib.parse.urljoin(playlist_url, m.group(1))
                    if key_url not in key_files:
                        kname = f"key_{len(key_files)}.bin"
                        kr = _session().get(key_url, headers=headers, timeout=25)
                        if kr.status_code != 200 or not kr.content:
                            return False, f"audio key status={kr.status_code}"
                        (cache / kname).write_bytes(kr.content)
                        key_files[key_url] = kname
                    line = line.replace(m.group(0), f'URI="{key_files[key_url]}"', 1)
                out_lines.append(line)
                continue
            if line.startswith("#"):
                # Skip playlist-level tags (rebuilt above) and unknown tags; ENDLIST re-added.
                continue
            if pending_extinf is None:
                continue
            dur = 0.0
            mm = re.match(r"#EXTINF:([0-9.]+)", pending_extinf)
            if mm:
                dur = float(mm.group(1))
            seg_url = urllib.parse.urljoin(playlist_url, line)
            fname = f"seg_{seg_idx:05d}.ts"
            jobs.append((seg_idx, seg_url, fname))
            local_lines.append(pending_extinf)
            local_lines.append(fname)
            seg_idx += 1
            total_dur += dur
            pending_extinf = None
            if not want_all and total_dur >= target_dur:
                break
        if not jobs:
            return False, "no audio segments in playlist"
        out_lines.extend(local_lines)
        out_lines.append("#EXT-X-ENDLIST")
        local_m3u8 = cache / "local.m3u8"
        local_m3u8.write_text("\n".join(out_lines) + "\n", encoding="utf-8", newline="\n")

        def fetch(job: tuple[int, str, str]) -> tuple[int, int, str]:
            idx, url, fname = job
            last_err = ""
            for attempt in range(3):
                try:
                    r = _session().get(url, headers=headers, timeout=30)
                    if r.status_code == 200 and r.content:
                        (cache / fname).write_bytes(r.content)
                        return idx, len(r.content), ""
                    last_err = f"status={r.status_code}"
                except Exception as e:  # noqa: BLE001
                    last_err = type(e).__name__
                if attempt < 2:
                    time.sleep(0.8 * (attempt + 1))
            return idx, 0, last_err or "failed"

        done = 0
        total = len(jobs)
        workers = max(1, min(int(workers), total))
        print(f"audio download {total} segments ({workers} workers)...", flush=True)
        with cf.ThreadPoolExecutor(max_workers=workers) as ex:
            futures = [ex.submit(fetch, j) for j in jobs]
            for fut in cf.as_completed(futures):
                idx, size, err = fut.result()
                if err:
                    return False, f"audio segment {idx} failed: {err}"
                done += 1
                if done == total or done % 50 == 0:
                    print(f"audio segments {done}/{total}", flush=True)

        cmd = [
            ffmpeg_exe,
            "-hide_banner",
            "-loglevel",
            "error",
            "-y",
            "-extension_picky",
            "0",
            "-allowed_extensions",
            "ALL",
            "-allowed_segment_extensions",
            "ALL",
        ]
        if not want_all:
            cmd += ["-t", str(max_seconds)]
        cmd += [
            "-i",
            str(local_m3u8),
            "-vn",
            "-ac",
            "1",
            "-ar",
            str(base.SAMPLE_RATE),
            "-c:a",
            "pcm_s16le",
            str(wav_path),
        ]
        try:
            r = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout_s)
        except subprocess.TimeoutExpired:
            return False, f"ffmpeg timeout after {timeout_s}s"
        if r.returncode != 0 or not wav_path.exists() or wav_path.stat().st_size <= 44:
            err = (r.stderr or "").strip().splitlines()
            return False, (err[-1] if err else f"ffmpeg rc={r.returncode}")[:240]
        return True, ""
    finally:
        shutil.rmtree(cache, ignore_errors=True)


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
    full_audio = float(args.audio_seconds) <= 0
    label = "full" if full_audio else f"{int(args.audio_seconds)}s"
    wav = out / "audio" / f"vixsrc-{args.tmdb}-s{args.season}e{args.episode}-en-{label}.wav"
    wav.parent.mkdir(parents=True, exist_ok=True)
    timeout_s = float(args.audio_timeout) if full_audio else float(args.audio_seconds) + 90.0
    ok, err = _download_hls_audio_parallel(
        audio_uri,
        embed_ref,
        wav,
        imageio_ffmpeg.get_ffmpeg_exe(),
        max_seconds=0.0 if full_audio else float(args.audio_seconds),
        timeout_s=max(120.0, timeout_s),
        workers=int(args.workers),
    )
    if not ok:
        print(f"audio extract failed: {err}")
        return 2
    print(f"audio ok seconds={'full' if full_audio else args.audio_seconds} bytes={wav.stat().st_size}", flush=True)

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
    ap.add_argument("--audio-seconds", type=float, default=120.0, help="clip seconds; <=0 extracts the full rendition")
    ap.add_argument("--audio-timeout", type=float, default=900.0, help="ffmpeg timeout for full audio")
    ap.add_argument("--workers", type=int, default=8, help="parallel HLS segment workers")
    ap.add_argument("--window-seconds", type=float, default=60.0)
    ap.add_argument("--search-ms", type=int, default=15000)
    ap.add_argument("--all-langs", action="store_true", help="also download non-English subtitle renditions")
    ap.add_argument("--no-analyze", action="store_true")
    args = ap.parse_args(argv)
    return fetch_and_analyze(args)


if __name__ == "__main__":
    sys.exit(main())
