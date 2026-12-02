// Ivriir probe runner (free, TLS-impersonating HTTP — no browser, no paid services).
//
// The engine's Worker cannot produce a browser TLS fingerprint, so some providers'
// stream APIs reject it. This runner uses curl_cffi (Chrome impersonation) to walk the
// real play path — search → boot → master.m3u8 — and POSTs results to the engine's
// /v1/ingest route. Designed to run on GitHub Actions (free) or locally.
//
// Usage:
//   python probe.py --ingest-url https://<worker>/v1/ingest --token <secret>
//   python probe.py --dry-run          # print results, post nothing
//
// Requires: pip install curl_cffi

from __future__ import annotations

import argparse
import json
import os
import sys
from dataclasses import dataclass, asdict
from urllib.parse import urljoin

from curl_cffi import requests

# Canaries: stable, well-known titles with fixed TMDB ids.
CANARIES = [
    {"type": "movie", "id": 1153576, "label": "Street Fighter (2026)"},
    {"type": "movie", "id": 438631, "label": "Dune (2021)"},
]

# Providers this runner can probe end-to-end. Each entry says how to reach the player.
# vidrift-family: the site embeds https://embed.vidrift.net/embed2/play
PROVIDERS = [
    {"id": "7movies", "name": "7Movies", "domains": ["7movies.ws", "7movies.ac", "7shows.st"],
     "player": "vidrift", "parent": "7movies.ws"},
]

UA_SESSION_HEADERS = {"x-embed-parent": "placeholder"}


@dataclass
class Result:
    provider: str
    level: str
    ok: bool
    status: int | None
    ms: int
    detail: str


def _session() -> requests.Session:
    s = requests.Session(impersonate="chrome")
    s.headers.update({
        "Accept-Language": "en-US,en;q=0.9",
        "Referer": "https://7movies.ws/",
    })
    return s


def probe_vidrift(provider: dict, canary: dict, sess: requests.Session) -> Result:
    """Warm the player origin, ask its boot API for sources, then verify a real playlist."""
    base = "https://embed.vidrift.net"
    parent = provider["parent"]
    started = _now()
    try:
        # 1. Warm the session on the embed origin (this is what sets cf_clearance there).
        sess.get(f"{base}/embed2/play", timeout=25)

        # 2. Boot: returns meta + relative stream paths. NOTE: the route is
        #    /api/boot/{type}/{id} — /api/boot/play returns 404.
        qs = (
            f"type={canary['type']}&id={canary['id']}&source=0&provider="
            "&mobileSheets=false&fs=parent&hide=episodes&exit=1&seek=10"
            "&autonext=1&autoskip=0&waitForGrant=0&attempt=0&shell=1"
        )
        r = sess.get(
            f"{base}/api/boot/{canary['type']}/{canary['id']}?{qs}",
            timeout=30,
            headers={"x-embed-parent": parent, "Referer": f"https://{parent}/"},
        )
        if r.status_code != 200:
            return Result(provider["id"], "L2", False, r.status_code, _now() - started,
                          f"boot http {r.status_code}")
        payload = r.json()

        # 3. Collect stream paths from the payload.
        urls: set[str] = set()

        def walk(node: object) -> None:
            if isinstance(node, dict):
                for k, v in node.items():
                    if k in ("url", "src", "file") and isinstance(v, str) and v:
                        urls.add(v)
                    walk(v)
            elif isinstance(node, list):
                for item in node:
                    walk(item)

        walk(payload)
        hls = [urljoin(base + "/", u) for u in urls if ".m3u8" in u]
        if not hls:
            return Result(provider["id"], "L2", False, 200, _now() - started,
                          f"boot ok but no m3u8 ({len(urls)} urls)")

        # 4. Verify a playlist actually serves (this is the real "it plays" signal).
        for url in hls[:3]:
            h = sess.get(url, timeout=30, headers={"Referer": base + "/"})
            if h.status_code == 200 and "#EXTM3U" in h.text:
                return Result(provider["id"], "L2+", True, h.status_code, _now() - started,
                              f"stream ok ({len(hls)} sources)")
        return Result(provider["id"], "L2+", False, hls and 200 or None, _now() - started,
                      f"{len(hls)} m3u8 but none served EXT M3U")
    except Exception as exc:  # noqa: BLE001 - any failure is a failed probe
        return Result(provider["id"], "L2", False, None, _now() - started, str(exc)[:160])


def probe_search(provider: dict, sess: requests.Session) -> Result:
    """L1: does the provider's own search API find the canary by TMDB id?"""
    started = _now()
    if provider["id"] != "7movies":
        return Result(provider["id"], "L1", False, None, 0, "no search adapter")
    try:
        r = sess.get("https://7movies.ws/api/search?q=Dune", timeout=25,
                     headers={"Accept": "application/json"})
        if r.status_code != 200:
            return Result(provider["id"], "L1", False, r.status_code, _now() - started,
                          f"http {r.status_code}")
        ids = [item.get("id") for item in (r.json().get("results") or [])]
        hit = 438631 in ids
        return Result(provider["id"], "L1", hit, r.status_code, _now() - started,
                      f"found 438631" if hit else f"no canary ({len(ids)} results)")
    except Exception as exc:  # noqa: BLE001
        return Result(provider["id"], "L1", False, None, _now() - started, str(exc)[:160])


def _now() -> int:
    import time
    return int(time.time() * 1000)


def run(providers: list[dict], canaries: list[dict]) -> list[Result]:
    results: list[Result] = []
    for provider in providers:
        sess = _session()
        results.append(probe_search(provider, sess))
        for canary in canaries:
            if provider["player"] == "vidrift":
                results.append(probe_vidrift(provider, canary, sess))
            else:
                results.append(Result(provider["id"], "L2", False, None, 0,
                                      f"no adapter for player {provider['player']}"))
    return results


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="Ivriir probe runner")
    parser.add_argument("--ingest-url", default=os.environ.get("IVRIIR_INGEST_URL"))
    parser.add_argument("--token", default=os.environ.get("IVRIIR_INGEST_TOKEN"))
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)

    results = run(PROVIDERS, CANARIES)
    for r in results:
        print(f"{'PASS' if r.ok else 'FAIL'}  {r.level:<4} {r.provider:<10} {r.ms:>6}ms  {r.detail}")

    ok = sum(1 for r in results if r.ok)
    print(f"\n{ok}/{len(results)} passed")

    if args.dry_run or not args.ingest_url:
        return 0 if ok else 1
    if not args.token:
        print("error: --token (or IVRIIR_INGEST_TOKEN) required to post", file=sys.stderr)
        return 2

    payload = {"runner": "github-actions", "results": [asdict(r) for r in results]}
    resp = requests.post(
        args.ingest_url,
        json=payload,
        headers={"x-ingest-token": args.token},
        timeout=30,
        impersonate="chrome",
    )
    print(f"ingest: {resp.status_code} {resp.text[:200]}")
    return 0 if resp.status_code == 200 and ok else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
