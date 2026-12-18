# Ivriir probe runner (free, TLS-impersonating HTTP - no browser, no paid services).
#
# The engine's Worker cannot produce a browser TLS fingerprint, so providers that gate on
# one reject it. This runner uses curl_cffi (Chrome impersonation) to walk as much of the
# real play path as each provider allows, then POSTs results to the engine's /v1/ingest.
# Designed to run on GitHub Actions (free) or locally.
#
# Probe levels:
#   L1   provider search API finds a canary title by TMDB id
#   L2+  provider is vidrift-fronted: boot API returns sources AND a master.m3u8 serves
#   L2   watch page for a canary id returns 200 with real content (weaker, honest signal)
#
# Usage:
#   python probe.py --dry-run
#   python probe.py --ingest-url https://<worker>/v1/ingest --token <secret>
#   python probe.py --queue-loop --poll-seconds 5  # standalone queue worker (free cloud VM)
#
# Requires: pip install curl_cffi

from __future__ import annotations

import argparse
import json
import os
import sys
import time
from dataclasses import asdict, dataclass
from urllib.parse import urljoin, urlsplit

from curl_cffi import requests

from backends import (
    BACKENDS as BACKEND_IMPLS,
    BACKEND_ORIGINS,
    BrowserBackend,
    ResolveRequest,
    StreamUrl,
    measure_origin,
    parse_master_ladder,
    resolve_with_all,
    stamp_streams,
)

# Canaries: stable, well-known titles with fixed TMDB ids.
CANARIES = [
    {"type": "movie", "id": 1153576, "label": "Street Fighter (2026)"},
    {"type": "movie", "id": 438631, "label": "Dune (2021)"},
]

# `player` values:
#   "vidrift" - confirmed to embed embed.vidrift.net; we can verify a real playlist
#   "web"     - client-rendered player; best automatable signal is the watch page
#
# NOTE (measured 2026-12-02): the vidrift boot API does NOT validate x-embed-parent, and
# every registry domain returned identical sources for the same TMDB id. These "providers"
# largely share one backend - so the meaningful health axis is the backend, not the brand.
PROVIDERS = [
    {"id": "7movies", "domains": ["7movies.ws", "7movies.ac", "7shows.st"],
     "player": "vidrift", "parent": "7movies.ws"},
    {"id": "sweetfox", "domains": ["sweetfox.st", "sweetfox.app"],
     "player": "vidrift", "parent": "sweetfox.st"},
    {"id": "shuttletv", "domains": ["shuttletv.pk"], "player": "web"},
    {"id": "flystream", "domains": ["flystream.net"], "player": "web"},
    {"id": "cinelite", "domains": ["cinelite.xyz"], "player": "web"},
    {"id": "vivarium", "domains": ["vivarium.st"], "player": "web"},
    {"id": "arrowtv", "domains": ["arrowtv.net"], "player": "web"},
    {"id": "cinejoy", "domains": ["cinejoy.pk"], "player": "web"},
    {"id": "movy", "domains": ["movy.sx"], "player": "web"},
    {"id": "vumeto", "domains": ["vumeto.live"], "player": "web"},
    {"id": "catflix", "domains": ["catflix.mov"], "player": "web"},
    {"id": "popcornmovies", "domains": ["popcornmovies.st"], "player": "web"},
    {"id": "atlantic", "domains": ["atlantic.bz"], "player": "web"},
]

WATCH_PATHS = ("/movie/{id}/watch", "/watch/movie/{id}")
VIDRIFT = "https://embed.vidrift.net"
MIN_CONTENT_BYTES = 4000

# Backends are the real health axis: many frontends share one. Probe them once, directly.
BACKENDS = [
    {"id": "vidrift", "type": "vidrift-boot", "host": VIDRIFT, "warm": "/embed2/play"},
]


@dataclass
class Result:
    provider: str
    level: str
    ok: bool
    status: int | None
    ms: int
    detail: str


def fetch_queue(ingest_url: str, token: str, limit: int = 20) -> list[dict]:
    """Ask the engine which titles users wanted but we could not serve from cache."""
    try:
        base = ingest_url.rsplit("/v1/", 1)[0]
        r = requests.get(f"{base}/v1/queue?limit={limit}",
                         headers={"x-ingest-token": token}, timeout=25, impersonate="chrome")
        if r.status_code != 200:
            print(f"queue: http {r.status_code}")
            return []
        return r.json().get("requests", [])
    except Exception as exc:  # noqa: BLE001
        print(f"queue error: {str(exc)[:100]}")
        return []


def run_queue(
    queue: list[dict],
    budget_seconds: int = 240,
    impls: list | None = None,
    concurrency: int | None = None,
) -> list[StreamUrl]:
    """Resolve every requested title/episode the cache was missing.

    Uses the SAME portable backend registry as the warm pass. The queue used to call
    `resolve_streams_vidrift(BACKENDS[0])`, so when vidrift degraded every request came back
    "no stream" even though cinesrc/vidlink could serve it. Measured 2026-12-11: vidrift 0/5
    canaries, cinesrc 2/2, vidlink 1/2, and `queue movie/1437511` answered "no stream" - the
    only backend it tried was the broken one.

    A season batch queues one row per episode; resolving those rows concurrently is what
    makes engine-side prewarm useful (concurrency defaults to 3, env IVRIIR_QUEUE_CONCURRENCY).
    Bounded by wall-clock: items left after the budget stay queued for the next run.
    """
    streams: list[StreamUrl] = []
    if not queue:
        return streams
    if concurrency is None:
        try:
            concurrency = int(os.environ.get("IVRIIR_QUEUE_CONCURRENCY", "3"))
        except ValueError:
            concurrency = 3
    concurrency = max(1, min(concurrency, len(queue)))
    started = time.monotonic()
    deadline = started + budget_seconds
    # Keep all rows in `work`; workers enforce the deadline before STARTING each item, so a
    # slow wave can no longer outlive budget_seconds (the old code checked the budget only
    # while building `work`, then submitted every row to the pool at once; 12 Suits episodes
    # ran for >5 min in workflow #59 with a 120 s budget).
    work: list[tuple[int, dict]] = list(enumerate(queue))
    skipped = 0

    def resolve_one(item: dict) -> list[StreamUrl]:
        # The queue row is a single episode for TV, so the request must carry it or we would
        # resolve (and cache) the wrong episode.
        req = ResolveRequest(
            tmdb_id=int(item["tmdbId"]),
            media_type=item.get("type", "movie"),
            season=int(item.get("season") or 1),
            episode=int(item.get("episode") or 1),
        )
        remaining = deadline - time.monotonic()
        if remaining <= 0:
            return []
        # resolve_with_all skips non-portable backends (vixsrc) instead of stopping on them,
        # caps each backend lookup, and stops before starting another backend past deadline
        # so one queued title cannot starve the rest of the batch.
        got = resolve_with_all(
            req,
            impls if impls is not None else BACKEND_IMPLS,
            per_backend_timeout_s=min(BACKEND_TIMEOUT_S, max(1.0, remaining)),
            deadline=deadline,
        )
        label = f"S{req.season}E{req.episode}" if req.media_type == "tv" else ""
        if got:
            via = "resolved via " + "+".join(dict.fromkeys(s.backend for s in got))
        else:
            via = "no stream"
        print(f"  queue {req.media_type}/{req.tmdb_id} {label}: {via}", flush=True)
        return got

    if concurrency <= 1:
        for _, item in work:
            if time.monotonic() >= deadline:
                skipped += 1
                continue
            try:
                streams.extend(resolve_one(item))
            except Exception:  # noqa: BLE001 - one bad queue row must not lose the batch
                pass
        if skipped:
            print(f"  queue: {budget_seconds}s budget spent, leaving {skipped} for the next run")
        return streams

    import threading
    from concurrent.futures import ThreadPoolExecutor

    by_index: dict[int, list[StreamUrl]] = {}
    cursor = 0
    lock = threading.Lock()

    def worker() -> None:
        nonlocal cursor, skipped
        while True:
            with lock:
                if cursor >= len(work):
                    return
                idx, item = work[cursor]
                if time.monotonic() >= deadline:
                    skipped += len(work) - cursor
                    cursor = len(work)
                    return
                cursor += 1
            try:
                got = resolve_one(item)
            except Exception:  # noqa: BLE001 - one bad queue row must not lose the batch
                got = []
            with lock:
                by_index[idx] = got

    with ThreadPoolExecutor(max_workers=min(concurrency, len(work))) as pool:
        futures = [pool.submit(worker) for _ in range(min(concurrency, len(work)))]
        for fut in futures:
            fut.result()
    if skipped:
        print(f"  queue: {budget_seconds}s budget spent, leaving {skipped} for the next run")
    for idx in sorted(by_index):
        streams.extend(by_index[idx])
    return streams


@dataclass
class Capability:
    """A backend HAS the title, even though its URL may be uncacheable (IP-bound)."""
    tmdbId: int
    type: str
    backend: str
    available: bool


def probe_device_capabilities(items: list[dict], limit: int = 40) -> list[Capability]:
    """Ask vixsrc, per title, whether it carries it.

    vixsrc is IP-bound: the URL it mints works only where it was minted, which is why it never
    enters stream_cache. But the app mints its own token on the TV (VixsrcDirect), so "vixsrc has
    this title" == "the user can play it". Recording availability (not a URL) is what lets
    /v1/coverage report real playability instead of under-reporting by ~17 points.
    """
    out: list[Capability] = []
    vix = next((b for b in BACKEND_IMPLS if b.id == "vixsrc"), None)
    if vix is None:
        return out
    sess = _session("vixsrc.to")
    for item in items[:limit]:
        tmdb = int(item["tmdbId"])
        media_type = item.get("type", "movie")
        season = int(item.get("season") or 1)
        episode = int(item.get("episode") or 1)
        try:
            api = vix.api_path(ResolveRequest(tmdb, media_type, season, episode))
            r = sess.get(vix.host + api, timeout=15,
                         headers={"Referer": f"{vix.host}/{media_type}/{tmdb}"})
            body = r.json() if r.status_code == 200 else {}
            has = bool((body or {}).get("src"))
        except Exception:  # noqa: BLE001 - capability is advisory
            has = False
        out.append(Capability(tmdb, media_type, "vixsrc", has))
    return out


def fetch_coverage(base: str, detail: bool = False) -> dict | None:
    """Engine-measured native coverage of what the TV home screen currently shows.

    The engine joins the live TMDB catalogue against portable cache rows, so the sweep is
    automatic instead of a hand-run script (and vixsrc rows are excluded - their tokens only
    work on the device that minted them).
    """
    try:
        query = "/v1/coverage?perRow=12" + ("&detail=1" if detail else "")
        r = requests.get(base + query, timeout=45, impersonate="chrome")
        if r.status_code != 200:
            print(f"coverage: http {r.status_code}")
            return None
        return r.json()
    except Exception as exc:  # noqa: BLE001
        print(f"coverage error: {str(exc)[:100]}")
        return None


def fetch_rows(base: str) -> list[dict]:
    """Catalogue rows shown on the TV home screen - warm these so taps play natively."""
    try:
        r = requests.get(base + "/v1/rows", timeout=25, impersonate="chrome")
        if r.status_code != 200:
            return []
        out = []
        for row in r.json().get("rows", []):
            # Warm the whole visible row: coverage is measured against what the TV shows.
            for item in row.get("items", [])[:12]:
                if item.get("tmdbId"):
                    out.append({"tmdbId": item["tmdbId"], "type": item.get("type", "movie")})
        return out
    except Exception as exc:  # noqa: BLE001
        print(f"rows error: {str(exc)[:100]}")
        return []


def interleave_tv_movie(rows: list[dict]) -> list[dict]:
    """Alternate TV and movie rows so one type cannot monopolise the browser budget.

    WHY: the primary budget used to be consumed TV-first (`rows.sort` put series ahead), and
    there are 24 series against a `browser_budget` of 24, so movies were reached only by
    leftover second-source budget. Measured 2026-12-05: fresh portable rows split tv 20 /
    movie 10 while 44 movie titles sat on the home rows. That ordering was harmless while
    vidrift still fed the fast path for movies; once vidrift died, the fast path returned
    nothing and series silently ate the entire primary budget.

    Interleaving guarantees each run spends roughly half the primary budget per type, so movies
    fill in across runs instead of never being reached.
    """
    tv = [r for r in rows if r.get("type") == "tv"]
    mv = [r for r in rows if r.get("type") != "tv"]
    out: list[dict] = []
    for i in range(max(len(tv), len(mv))):
        if i < len(tv):
            out.append(tv[i])
        if i < len(mv):
            out.append(mv[i])
    return out


def prioritise_rows(rows: list[dict], covered_keys: set) -> list[dict]:
    """Order rows so UNCOVERED titles are resolved before already-covered ones.

    The primary browser budget is the scarce resource (24 resolutions against ~68 home-row
    titles). Spending it re-resolving a title that already has a cached source adds nothing to
    `covered`; it only ever chased a second source, and with vidlink at 12% yield that is a poor
    trade. Uncovered titles go first, interleaved by type. Covered titles are left to the
    second-source pass, which spends only leftover budget.
    """
    def is_covered(r: dict) -> bool:
        return (r.get("type", "movie"), int(r.get("tmdbId") or 0)) in covered_keys

    uncovered = [r for r in rows if not is_covered(r)]
    covered = [r for r in rows if is_covered(r)]
    return interleave_tv_movie(uncovered) + interleave_tv_movie(covered)


def run_warm(
    items: list[dict],
    backend: dict,
    already: set,
    impls=None,
    browser_budget: int = 24,
    second_source_budget: int = 26,
    skip: set | None = None,
    want_second: set | None = None,
    deadline: float | None = None,
    skip_primary: set | None = None,
) -> list[StreamUrl]:
    """Resolve a slice of the home screen so first taps hit the cache.

    Fast (HTTP) backends first for everything. Browser-driven backends are the ONLY portable
    source for most series (vidrift misses them, and vixsrc/vidfast are IP-bound and therefore
    never cacheable), so they get a per-run budget.

    Measured 2026-12-03: cinesrc series resolve in ~4 s once its TV URL shape was fixed (it was
    ~34 s of dead waiting before), so the budget went 8 -> 24. That is ~90 s of CI and is what
    takes coverage past the point where every home-row series is covered; the deadline still
    trims it if the run is slow.

    A title with only ONE source has no failover: if that backend dies mid-playback the client
    falls back to a WebView. So after a successful fast-path resolve we also try a portable
    browser backend for a SECOND source, up to `second_source_budget` extra resolutions. The
    engine hands the client every cached backend (best first), so this is what makes failover
    real rather than theoretical.
    """
    streams: list[StreamUrl] = []
    all_impls = impls or BACKEND_IMPLS
    # Fast path: only backends that answer over plain HTTP (browser ones are subclasses).
    fast = [i for i in all_impls if not isinstance(i, BrowserBackend)]
    # Slow path: browser backends that are known to produce CLIENT-PORTABLE URLs.
    slow = [i for i in all_impls if isinstance(i, BrowserBackend) and getattr(i, "portable", True)]
    # skip / want_second come from GET /v1/coverage?detail=1: titles that already have two or
    # more portable sources do not need re-resolving every run (that is what pushed a run past
    # the 10-minute job limit), and titles with exactly one source are the ones a second lookup
    # is actually for.
    spent = 0
    extras = 0
    skipped = 0
    # Ordering lives HERE, not in the caller: the guarantee "uncovered first, interleaved by
    # type" is what makes the budget do useful work, so it must hold for every caller and be
    # testable through run_warm itself.
    items = prioritise_rows(list(items), skip_primary or set())
    for item in items:
        is_tv = item.get("type") == "tv"
        season = int(item.get("season") or 1) if is_tv else 0
        episode = int(item.get("episode") or 1) if is_tv else 0
        key = (item["type"], int(item["tmdbId"]), season, episode)
        if key in already:
            continue
        title_key = (item["type"], int(item["tmdbId"]))
        if skip and title_key in skip:
            skipped += 1
            continue
        req = ResolveRequest(
            tmdb_id=int(item["tmdbId"]),
            media_type=item.get("type", "movie"),
            season=season or 1,
            episode=episode or 1,
        )
        # B: a title that already has a portable cached source does NOT get primary budget. It is
        # re-resolved every run otherwise, which adds nothing to `covered` and is what burned the
        # budget on second-source hunts that vidlink misses 88% of the time. It still gets the
        # opportunistic second-source pass below, funded by leftover budget only.
        has_source = bool(skip_primary and title_key in skip_primary)
        got: list[StreamUrl] = []
        if not has_source:
            # Per-backend wall clock. Measured 2026-12-05: one vidlink lookup took 34.9 s against
            # ~5 s for its others, and three such hangs consume the whole warm window. Capping
            # each backend means a hang costs at most this long instead of starving later titles.
            got = resolve_with_all(req, fast, per_backend_timeout_s=BACKEND_TIMEOUT_S)
            if not got and slow and spent < browser_budget:
                if deadline is None or time.monotonic() < deadline:
                    spent += 1
                    got = resolve_with_all(req, slow, per_backend_timeout_s=BACKEND_TIMEOUT_S)
            if not got:
                continue
            streams.extend(got)
            already.add(key)

        # Second source. Failover needs a *different* backend, so try every other PORTABLE backend
        # regardless of family: browser ones from `slow` AND fast HTTP ones from `fast`. Restricting
        # this to `slow` was a real bug - vidrift lives in `fast`, so a title cinesrc resolved could
        # only ever be backed up by vidlink or vidfast, and vidfast is non-portable. Non-portable
        # backends stay excluded: caching their URL would hand the client a 403.
        #
        # Only LEFTOVER budget: a second source is a nice-to-have, whereas an uncovered title is
        # the thing this run exists to fix.
        answered = {s.backend for s in got}
        others = [
            i for i in all_impls
            if i.id not in answered and getattr(i, "portable", True)
        ]
        wanted = want_second is None or title_key in want_second
        if others and wanted and extras < second_source_budget:
            if deadline is None or time.monotonic() < deadline:
                extras += 1
                fresh = [
                    s for s in resolve_with_all(req, others, per_backend_timeout_s=BACKEND_TIMEOUT_S)
                    if s.backend not in answered
                ]
                if fresh:
                    streams.extend(fresh)
    if spent or extras or skipped:
        print(
            f"  warm: {spent} browser resolutions (budget {browser_budget}), "
            f"{extras} second-source lookups (budget {second_source_budget}), "
            f"{skipped} titles already well covered"
        )
    return streams


def _now() -> int:
    return int(time.time() * 1000)


def _session(parent: str) -> requests.Session:
    s = requests.Session(impersonate="chrome")
    s.headers.update({"Accept-Language": "en-US,en;q=0.9", "Referer": f"https://{parent}/"})
    return s


@dataclass
class BackendResult:
    backend: str
    level: str
    ok: bool
    status: int | None
    ms: int
    detail: str


def _verify_media_url(sess: requests.Session, url: str, referer: str) -> bool:
    """A stream URL only counts if it actually serves playable bytes.

    Titles come in two shapes: adaptive HLS (`.m3u8` -> `#EXTM3U`) and progressive
    MP4 (`video.mp4`, served by a different host). Checking only for `.m3u8` silently
    marked half the catalogue as missing.
    """
    try:
        if ".m3u8" in url:
            r = sess.get(url, timeout=30, headers={"Referer": referer})
            return r.status_code == 200 and "#EXTM3U" in r.text
        r = sess.get(url, timeout=30, headers={"Referer": referer, "Range": "bytes=0-1023"})
        return r.status_code in (200, 206) and len(r.content) > 0
    except Exception:  # noqa: BLE001
        return False


def _is_media_url(url: str) -> bool:
    low = url.lower()
    if "/subtitles/" in low or low.endswith((".vtt", ".srt", ".json", ".png", ".jpg")):
        return False
    return ".m3u8" in low or low.endswith(".mp4") or ".mp4?" in low


def _collect_streams(payload: dict) -> list[str]:
    """Pull candidate media URLs out of a boot payload (orionStreams first)."""
    candidates: list[str] = []
    for item in payload.get("meta", {}).get("orionStreams", []) or []:
        if isinstance(item, dict) and item.get("url"):
            candidates.append(str(item["url"]))
    extra: set[str] = set()

    def walk(node: object) -> None:
        if isinstance(node, dict):
            for k, v in node.items():
                if k in ("url", "src", "file") and isinstance(v, str) and v:
                    extra.add(v)
                walk(v)
        elif isinstance(node, list):
            for x in node:
                walk(x)

    walk(payload)
    candidates.extend(sorted(extra))
    # HLS first (adaptive), then progressive.
    ordered = [u for u in candidates if ".m3u8" in u.lower()] + [
        u for u in candidates if ".m3u8" not in u.lower()
    ]
    seen: set[str] = set()
    return [u for u in ordered if _is_media_url(u) and not (u in seen or seen.add(u))]


def probe_backend_vidrift(backend: dict, canary: dict, sess: requests.Session) -> BackendResult:
    """Probe the backend itself (not any particular frontend)."""
    started = _now()
    try:
        sess.get(backend["host"] + backend["warm"], timeout=25)
        qs = (
            f"type={canary['type']}&id={canary['id']}&source=0&provider="
            "&mobileSheets=false&fs=parent&hide=episodes&exit=1&seek=10"
            "&autonext=1&autoskip=0&waitForGrant=0&attempt=0&shell=1"
        )
        r = sess.get(
            f"{backend['host']}/api/boot/{canary['type']}/{canary['id']}?{qs}",
            timeout=30,
            headers={"x-embed-parent": "ivriir-engine", "Referer": backend["host"] + "/"},
        )
        if r.status_code != 200:
            return BackendResult(backend["id"], "L2+", False, r.status_code, _now() - started,
                                 f"boot http {r.status_code}")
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

        walk(r.json())
        hls = [urljoin(backend["host"] + "/", u) for u in urls if ".m3u8" in u]
        if not hls:
            return BackendResult(backend["id"], "L2+", False, 200, _now() - started,
                                 f"boot ok but no m3u8 ({len(urls)} urls)")
        for url in hls[:3]:
            h = sess.get(url, timeout=30, headers={"Referer": backend["host"] + "/"})
            if h.status_code == 200 and "#EXTM3U" in h.text:
                return BackendResult(backend["id"], "L2+", True, h.status_code,
                                     _now() - started, f"backend stream ok ({len(hls)} sources)")
        return BackendResult(backend["id"], "L2+", False, 200, _now() - started,
                             f"{len(hls)} m3u8 but none served #EXTM3U")
    except Exception as exc:  # noqa: BLE001
        return BackendResult(backend["id"], "L2+", False, None, _now() - started, str(exc)[:160])


# Wider pool than the L1 canaries: backends carry different catalogues, so health must not
# hinge on one or two specific titles.
BACKEND_CANARIES = [
    {"type": "movie", "id": 603},        # The Matrix
    {"type": "movie", "id": 27205},      # Inception
    {"type": "movie", "id": 157336},     # Interstellar
    {"type": "movie", "id": 1153576},    # Street Fighter
    {"type": "tv", "id": 1399, "season": 1, "episode": 1},  # Game of Thrones
]

# Hard wall clock for one backend on one title. Browser backends legitimately take ~10-12 s
# (cinesrc measured 10.6 s for 2 canaries), and the browser script's own cap is 30 s, so a 20 s
# outer cap KILLED valid browser resolves before the page could finish - the likely reason the
# queue answered "no stream" from CI for a title the host resolves in 5 s (measured 2026-12-11,
# tmdb 238). 40 s sits above the browser timeout plus media verification; the queue's own
# 240 s budget still bounds a run. A slow free VM (Oracle E2.1.Micro) can override this with
# IVRIIR_BACKEND_TIMEOUT=55; GitHub Actions keeps the 40 s default.
BACKEND_TIMEOUT_S = float(os.environ.get("IVRIIR_BACKEND_TIMEOUT", "40.0"))


def run_backends(
    backends: list[dict],
    canaries: list[dict],
    deadline: float | None = None,
) -> tuple[list[BackendResult], list[StreamUrl]]:
    """Probe EVERY backend implementation (not just vidrift) and warm its canaries.

    Backend health is the axis the engine scores and the client trusts, so each resolver in
    backends.BACKENDS gets its own health row here. Browser backends cost ~10-30 s per canary,
    so they get a short canary pool and are skipped outright when the wall-clock deadline is
    close - a cancelled CI run ingests nothing.
    """
    out: list[BackendResult] = []
    streams: list[StreamUrl] = []
    sess = _session("ivriir-engine")
    pool = BACKEND_CANARIES
    for impl in BACKEND_IMPLS:
        if deadline is not None and time.monotonic() > deadline:
            print(f"  backend {impl.id}: SKIPPED (run budget)")
            continue
        is_browser = isinstance(impl, BrowserBackend)
        impl_pool = pool[:2] if is_browser else pool
        started_all = _now()
        resolved = 0
        errors = 0
        for canary in impl_pool:
            req = ResolveRequest(
                tmdb_id=int(canary["id"]),
                media_type=canary.get("type", "movie"),
                season=int(canary.get("season", 1) or 1),
                episode=int(canary.get("episode", 1) or 1),
            )
            try:
                got = impl.resolve(req, sess)
            except Exception:  # noqa: BLE001
                got = []
                errors += 1
            if got:
                resolved += 1
                streams.extend(stamp_streams(got, req))
        ms = _now() - started_all
        # Honest health. The old rule was `resolved > 0 or errors == 0`, which marked a backend
        # GREEN when it returned nothing without raising. That is not a hypothetical: every
        # backend's resolve() catches its own exceptions and returns [], so `errors` could never
        # increment, `errors == 0` was always true, and a completely dead resolver still reported
        # PASS with a fresh last_success_at. Measured 2026-12-05: vidrift resolved 0/5 canaries in
        # 110 ms (Cloudflare "Attention Required!" on /api/boot) and the engine recorded it green
        # with score 1. A backend that reaches the site and finds no playable stream is DEGRADED,
        # not healthy: report it as such so the board can tell "unreachable" from "reaches
        # nothing". `ok` stays true so a degraded backend does not look like an outage.
        resolved_any = resolved > 0
        degraded = (not resolved_any) and errors == 0
        healthy = resolved_any
        detail = f"resolved {resolved}/{len(impl_pool)} canaries" + (f", {errors} errors" if errors else "")
        if degraded:
            detail += " - DEGRADED: reached the site but resolved nothing (check for a WAF/JS block)"
        out.append(
            BackendResult(
                impl.id,
                "L2+",
                healthy,
                200 if healthy else None,
                ms,
                detail,
            )
        )
    return out, streams


def probe_vidrift(provider: dict, canary: dict, sess: requests.Session) -> Result:
    """Warm the player origin, boot the title, then verify a real playlist serves."""
    parent = provider["parent"]
    started = _now()
    try:
        sess.get(f"{VIDRIFT}/embed2/play", timeout=25)
        qs = (
            f"type={canary['type']}&id={canary['id']}&source=0&provider="
            "&mobileSheets=false&fs=parent&hide=episodes&exit=1&seek=10"
            "&autonext=1&autoskip=0&waitForGrant=0&attempt=0&shell=1"
        )
        r = sess.get(
            f"{VIDRIFT}/api/boot/{canary['type']}/{canary['id']}?{qs}",
            timeout=30,
            headers={"x-embed-parent": parent, "Referer": f"https://{parent}/"},
        )
        if r.status_code != 200:
            return Result(provider["id"], "L2", False, r.status_code, _now() - started,
                          f"boot http {r.status_code}")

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

        walk(r.json())
        hls = [urljoin(VIDRIFT + "/", u) for u in urls if ".m3u8" in u]
        if not hls:
            return Result(provider["id"], "L2", False, 200, _now() - started,
                          f"boot ok but no m3u8 ({len(urls)} urls)")

        for url in hls[:3]:
            h = sess.get(url, timeout=30, headers={"Referer": VIDRIFT + "/"})
            if h.status_code == 200 and "#EXTM3U" in h.text:
                return Result(provider["id"], "L2+", True, h.status_code, _now() - started,
                              f"stream ok ({len(hls)} sources)")
        return Result(provider["id"], "L2+", False, 200, _now() - started,
                      f"{len(hls)} m3u8 but none served #EXTM3U")
    except Exception as exc:  # noqa: BLE001 - any failure is a failed probe
        return Result(provider["id"], "L2", False, None, _now() - started, str(exc)[:160])


def probe_watch(provider: dict, canary: dict, sess: requests.Session) -> Result:
    """L2: does the watch page for this id render real content on any of the provider's domains?"""
    started = _now()
    last_status: int | None = None
    for domain in provider["domains"]:
        for path in WATCH_PATHS:
            try:
                r = sess.get(f"https://{domain}{path.format(id=canary['id'])}",
                             timeout=20, allow_redirects=True)
                last_status = r.status_code
                body = r.text or ""
                not_found = ("not found" in body[:4000].lower()
                             or "404" in (r.url or "")[-10:])
                if r.status_code == 200 and len(body) >= MIN_CONTENT_BYTES and not not_found:
                    return Result(provider["id"], "L2", True, 200, _now() - started,
                                  f"watch page ok ({len(body)}b @ {domain})")
            except Exception:  # noqa: BLE001 - try the next domain/path
                continue
    return Result(provider["id"], "L2", False, last_status, _now() - started,
                  "no usable watch page")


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
                      "found 438631" if hit else f"no canary ({len(ids)} results)")
    except Exception as exc:  # noqa: BLE001
        return Result(provider["id"], "L1", False, None, _now() - started, str(exc)[:160])


def run(providers: list[dict], canaries: list[dict], deadline: float | None = None) -> list[Result]:
    results: list[Result] = []
    for provider in providers:
        if deadline is not None and time.monotonic() > deadline:
            print("  frontends: stopping (run budget)")
            break
        sess = _session(provider.get("parent") or provider["domains"][0])
        if provider["id"] == "7movies":
            results.append(probe_search(provider, sess))
        for canary in canaries:
            if provider["player"] == "vidrift":
                results.append(probe_vidrift(provider, canary, sess))
            else:
                results.append(probe_watch(provider, canary, sess))
    return results


def stream_payload(streams: list[StreamUrl]) -> list[dict]:
    """Ingest shape for resolved streams (camelCase; the engine keys TV by episode)."""
    return [
        {
            "tmdbId": s.tmdb_id,
            "type": s.media_type,
            "season": s.season or 0,
            "episode": s.episode or 0,
            "backend": s.backend,
            "url": s.url,
            "referer": s.referer,
            # False = only playable from the resolving machine (vixsrc is IP-bound). The engine
            # stores these but never serves them.
            "portable": s.portable,
        }
        for s in streams
    ]


def post_ingest(url: str, token: str, payload: dict) -> bool:
    """POST one payload to the engine. Returns True when the engine accepted it."""
    try:
        resp = requests.post(
            url,
            json=payload,
            headers={"x-ingest-token": token},
            timeout=30,
            impersonate="chrome",
        )
    except Exception as exc:  # noqa: BLE001 - a failed ingest is reported, not fatal
        print(f"ingest error: {str(exc)[:120]}")
        return False
    # Print the full body now that the engine reports stream counts: streams_accepted /
    # streams_portable / streams_mark_resolved are how a run that resolved nothing is told apart
    # from one that did, and they were previously not in the response at all.
    print(f"ingest: {resp.status_code} {resp.text[:400]}")
    if resp.status_code == 200:
        try:
            body = resp.json()
            print(
                f"  ingested streams: {body.get('streams_accepted', '?')} accepted, "
                f"{body.get('streams_portable', '?')} portable, "
                f"{body.get('streams_mark_resolved', '?')} answered a request"
            )
        except Exception:  # noqa: BLE001
            pass
    return resp.status_code == 200


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="Ivriir probe runner")
    parser.add_argument("--ingest-url", default=os.environ.get("IVRIIR_INGEST_URL"))
    parser.add_argument("--token", default=os.environ.get("IVRIIR_INGEST_TOKEN"))
    parser.add_argument("--dry-run", action="store_true")
    # On-demand mode: drain the request queue and exit. The 30-minute cron keeps the full run
    # (canaries, backend health, home-row warm); a user request must never wait behind that.
    parser.add_argument(
        "--queue-only",
        action="store_true",
        help="drain /v1/queue and ingest, then exit (on-demand workflow)",
    )
    # Standalone queue worker for a free always-on VM: poll /v1/queue and resolve each batch
    # without a GitHub workflow dispatch, so queued titles start within the poll interval.
    parser.add_argument(
        "--queue-loop",
        action="store_true",
        help="poll /v1/queue forever and resolve/ingest each batch (cloud queue worker)",
    )
    parser.add_argument(
        "--poll-seconds",
        type=float,
        default=float(os.environ.get("IVRIIR_QUEUE_POLL", "5")),
        help="idle sleep between /v1/queue polls for --queue-loop (default 5)",
    )
    parser.add_argument(
        "--once",
        action="store_true",
        help="with --queue-loop: poll one batch and exit (smoke test / one-shot cron)",
    )
    # Total wall clock allowed for the probe phases. The CI job has a hard 10-minute timeout and
    # a cancelled run ingests nothing, so each optional phase is skipped once this is spent.
    # Setup/tests/ingest need ~2.5 min of the job, hence 420 s here.
    parser.add_argument(
        "--budget-seconds",
        type=int,
        default=int(os.environ.get("IVRIIR_RUN_BUDGET", "420")),
    )
    args = parser.parse_args(argv)

    if args.queue_only and not (args.ingest_url and args.token):
        print("queue-only needs --ingest-url and --token (or IVRIIR_INGEST_URL/TOKEN)")
        return 2
    if args.queue_loop:
        if not (args.ingest_url and args.token):
            print("queue-loop needs --ingest-url and --token (or IVRIIR_INGEST_URL/TOKEN)")
            return 2
        if args.poll_seconds <= 0:
            print("--poll-seconds must be greater than 0")
            return 2
    elif args.once:
        print("--once requires --queue-loop")
        return 2

    streams: list[StreamUrl] = []
    capabilities: list[Capability] = []
    started = time.monotonic()

    def remaining() -> float:
        return args.budget_seconds - (time.monotonic() - started)

    def phase(name: str) -> bool:
        left = remaining()
        if left <= 30:
            print(f"--- {name}: SKIPPED ({left:.0f}s of the {args.budget_seconds}s budget left) ---")
            return False
        print(f"--- {name} (budget left {left:.0f}s) ---")
        return True

    # Standalone queue worker: keeps the Python/curl_cffi/Node/Chrome environment warm on a
    # small always-on VM and reacts to /v1/queue within one poll interval. Each batch uses the
    # same 120 s cap as the on-demand workflow, so a dead title cannot starve the loop forever.
    if args.queue_loop:
        print(
            f"--- queue-loop (runner=queue-worker poll={args.poll_seconds}s) ---",
            flush=True,
        )
        while True:
            pending = fetch_queue(args.ingest_url, args.token, limit=30)
            if pending:
                print(f"--- queue ({len(pending)}) ---", flush=True)
                queued_streams = run_queue(pending, budget_seconds=120)
                if queued_streams and not args.dry_run:
                    v_rows, o_rows = enrich_ladders(
                        queued_streams, limit=36, budget_seconds=40
                    )
                    post_ingest(
                        args.ingest_url,
                        args.token,
                        {
                            "runner": "queue-worker",
                            "streams": stream_payload(queued_streams),
                            "variants": v_rows,
                            "origins": o_rows,
                        },
                    )
                print(
                    f"--- queue-loop: {len(queued_streams)} stream(s) from {len(pending)} queued ---",
                    flush=True,
                )
            if args.once:
                return 0
            time.sleep(args.poll_seconds)

    # Queue FIRST and publish immediately: these are episodes/titles a real user is waiting on.
    # The full payload is only posted at the end of the run, so anything resolved late would sit
    # in the cache for minutes while the client polls.
    if args.ingest_url and args.token:
        pending = fetch_queue(args.ingest_url, args.token, limit=30)
        if pending:
            print(f"--- queue ({len(pending)}) ---")
            # Queue-only runs must return inside the app's 180 s poll: 120 s covers the first
            # few titles at the 40 s cap; the cron catches anything left.
            queued_streams = run_queue(pending, budget_seconds=120 if args.queue_only else 240)
            streams.extend(queued_streams)
            if queued_streams and not args.dry_run:
                payload = {
                    "runner": "github-actions",
                    "streams": stream_payload(queued_streams),
                }
                if args.queue_only:
                    # queue-only returns before the ladder phase below; parse ladders now so
                    # the engine reports the real rung (e.g. cinesrc 1080p) on the first poll
                    # instead of "cached, unknown" while the app gives up on 1080.
                    v_rows, o_rows = enrich_ladders(
                        queued_streams, limit=36, budget_seconds=40
                    )
                    payload["variants"] = v_rows
                    payload["origins"] = o_rows
                post_ingest(args.ingest_url, args.token, payload)

    if args.queue_only:
        print("--- queue-only done ---")
        return 0

    # Frontend L0/L2 probes and backend health are how the registry stays honest; both are
    # skipped (not failed) when the budget is already spent.
    pre_warm: dict | None = None
    if phase("frontends"):
        results = run(PROVIDERS, CANARIES, deadline=started + args.budget_seconds - 150)
    else:
        results = []
    if phase("backends"):
        backend_results, backend_streams = run_backends(
            BACKENDS, CANARIES, deadline=started + args.budget_seconds - 90
        )
        streams.extend(backend_streams)
    else:
        backend_results = []

    if args.ingest_url and args.token and phase("home rows"):
        # Warm what the TV home screen shows, so the first tap on a poster plays natively.
        base = args.ingest_url.rsplit("/v1/", 1)[0]
        rows = fetch_rows(base)
        # Ask the engine what is already covered so repeat runs stay cheap: titles with two or
        # more portable sources are skipped, titles with exactly one get a backup source.
        coverage = fetch_coverage(base, detail=True)
        skip: set = set()
        want_second: set = set()
        covered_keys: set = set()
        if coverage:
            for c in coverage.get("coveredTitles") or []:
                key = (c.get("type", "movie"), int(c.get("tmdbId") or 0))
                # Every covered title is tracked so the scheduler can order it AFTER uncovered
                # ones and deny it primary budget (it only needs a second source, if any).
                covered_keys.add(key)
                if len(c.get("backends") or []) >= 2:
                    skip.add(key)
                else:
                    want_second.add(key)
            print(f"--- coverage before warm: {coverage.get('coveragePct')}% "
                  f"({coverage.get('covered')}/{coverage.get('titles')}), "
                  f"{len(skip)} titles already have 2+ sources ---")
        if rows:
            # Ordering is applied inside run_warm (prioritise_rows), so every caller gets it.
            already = {
                (s.media_type, int(s.tmdb_id), s.season or 0, s.episode or 0)
                for s in streams
            }
            warm = run_warm(
                rows,
                BACKENDS[0],
                already,
                browser_budget=24,
                # Second sources cost a browser resolution each; a handful per run gradually
                # builds failover coverage across the catalogue without blowing the budget.
                second_source_budget=26,
                skip=skip,
                want_second=want_second,
                # Titles already in the cache get no PRIMARY budget (B); they are still eligible
                # for the opportunistic second-source pass, which spends leftover budget only.
                skip_primary=covered_keys,
                # Reserve 120 s: the ladder phase runs AFTER this and used to get 0 s on a
                # real run (measured: rows consumed the whole 420 s budget).
                deadline=started + args.budget_seconds - 120,
            )
            print(f"--- home rows: {len(rows)} titles, warmed {len(warm)} ---")
            streams.extend(warm)

        # Automated coverage sweep. NOTE: this runs BEFORE the ingest below, so it reports the
        # PREVIOUS run's cache, not the rows this run just resolved. A second read is printed
        # after post_ingest() so the log shows the real effect of the warm. Measured 2026-12-05:
        # the pre-ingest line said "multi-source 0" in the same run that gave The Matrix a second
        # source, which read as "the warm did nothing".
        coverage = fetch_coverage(base)
        pre_warm = coverage
        if coverage:
            per_backend = ", ".join(
                f"{k} {v}" for k, v in sorted((coverage.get("perBackend") or {}).items())
            )
            print(
                f"--- coverage before ingest (previous run's cache): "
                f"{coverage.get('covered')}/{coverage.get('titles')} = "
                f"{coverage.get('coveragePct')}% native (multi-source "
                f"{coverage.get('multiSource')}); {per_backend} ---"
            )
            missing = coverage.get("missingTitles") or []
            if missing:
                print("  missing: " + ", ".join(m.get("title", "?") for m in missing[:8]))
            # Titles the engine could not serve from cache: check whether vixsrc has them, which
            # means the device can play them (it mints its own token).
            if missing and phase("capabilities"):
                capabilities = probe_device_capabilities(missing, limit=40)
                playable = sum(1 for c in capabilities if c.available)
                print(f"  capabilities: {playable}/{len(capabilities)} missing titles are "
                      f"device-playable via vixsrc")

    # Ladder + origin measurement (P1). Runs after every resolution phase and before the
    # single ingest, so the engine receives the ladder in the same payload as the URL.
    variant_rows: list[dict] = []
    origin_rows: list[dict] = []
    if streams and phase("ladders"):
        variant_rows, origin_rows = enrich_ladders(
            streams, limit=12, budget_seconds=min(100, max(20, remaining() - 30))
        )
    # Ladder backfill for titles already in the cache: their masters were never parsed, and
    # re-resolving them costs a browser round trip. Fetch the cached master directly.
    if args.ingest_url and args.token and phase("ladder backfill"):
        base_for_backfill = args.ingest_url.rsplit("/v1/", 1)[0]
        pending = fetch_pending_ladders(base_for_backfill, args.token, limit=60)
        if pending:
            v2, o2 = backfill_ladders(
                prioritise_pending_ladders(pending),
                limit=24,
                budget_seconds=min(70, max(20, remaining() - 30)),
            )
            variant_rows += v2
            origin_rows += o2
    print("--- backends ---")
    for b in backend_results:
        print(f"{'PASS' if b.ok else 'FAIL'}  {b.level:<4} {b.backend:<15} {b.ms:>6}ms  {b.detail}")
    print("--- stream cache ---")
    for s in streams:
        print(f"  {s.media_type}/{s.tmdb_id} @ {s.backend}: {s.url[-52:]}")
    print("--- frontends ---")
    for r in results:
        print(f"{'PASS' if r.ok else 'FAIL'}  {r.level:<4} {r.provider:<15} {r.ms:>6}ms  {r.detail}")

    ok = sum(1 for r in results if r.ok)
    print(f"\nfrontends {ok}/{len(results)} Â· backends "
          f"{sum(1 for b in backend_results if b.ok)}/{len(backend_results)}")

    # Only stream-level failures should fail the build; watch-page misses are advisory.
    stream_results = [r for r in results if r.level in ("L1", "L2+")]
    stream_ok = all(r.ok for r in stream_results) if stream_results else True
    backends_ok = all(b.ok for b in backend_results) if backend_results else True

    if args.dry_run or not args.ingest_url:
        return 0 if (stream_ok and backends_ok) else 1
    if not args.token:
        print("error: --token (or IVRIIR_INGEST_TOKEN) required to post", file=sys.stderr)
        return 2
    payload = {
        "runner": "github-actions",
        "results": [asdict(r) for r in results],
        "backends": [asdict(b) for b in backend_results],
        # NOTE: the engine expects camelCase (tmdbId/type); asdict() would emit
        # tmdb_id/media_type and the ingest would silently drop every stream.
        # season/episode are mandatory for TV: the cache is keyed per episode.
        "streams": stream_payload(streams),
        # Availability-only signals (see probe_device_capabilities); the engine needs these to
        # report what a user can actually play, not just what is cached.
        "capabilities": [asdict(c) for c in capabilities],
        # Real ladder per title/episode/backend (P1) plus measured origin throughput.
        # Empty lists are harmless: the engine writes only what it receives.
        "variants": variant_rows,
        "origins": origin_rows,
    }
    if not (payload["results"] or payload["backends"] or payload["streams"]
            or payload["capabilities"] or payload["variants"]):
        # Every phase was skipped by the budget (a slow run): nothing to say, and the engine
        # rejects empty payloads - report success so the job is not marked failed.
        print("budget spent before any phase produced data - nothing to ingest")
        return 0
    # The run is only a failure if the engine did not accept the data. Individual probe
    # misses (one backend canary, a provider with no sources) are expected and advisory.
    if not post_ingest(args.ingest_url, args.token, payload):
        return 1

    # Re-read coverage AFTER the ingest, so the log answers "did this run actually add rows?".
    # The pre-ingest read above shows the previous run's cache; this one shows the effect. If these
    # two numbers are identical the warm added nothing, which is the signal that was missing.
    try:
        base = args.ingest_url.rsplit("/v1/", 1)[0]
        after = fetch_coverage(base)
        if after:
            per_backend = ", ".join(
                f"{k} {v}" for k, v in sorted((after.get("perBackend") or {}).items())
            )
            before_cov = (pre_warm or {}).get("covered")
            after_cov = after.get("covered")
            delta = "" if before_cov is None else f" ({after_cov - before_cov:+d} vs previous run)"
            print(
                f"--- coverage after ingest: {after_cov}/{after.get('titles')} = "
                f"{after.get('coveragePct')}% native{delta}, multi-source "
                f"{after.get('multiSource')}; {per_backend} ---"
            )
    except Exception as exc:  # noqa: BLE001 - reporting must never fail the run
        print(f"coverage (post-ingest) error: {str(exc)[:100]}")

    if not (stream_ok and backends_ok):
        print("note: some probes missed, data still ingested")
    return 0


def prioritise_pending_ladders(items: list[dict]) -> list[dict]:
    """Put cinesrc rows ahead of other backfill work.

    The engine cannot ladder-probe cinesrc itself: Cloudflare Workers egress is trapped in a
    redirect loop by nebula.bright67.online (measured 2026-12-17). Runner backfill is therefore
    the only server-side ladder source for cinesrc; a stable sort keeps the engine's newest-first
    order inside each group.
    """
    return sorted(items, key=lambda item: 0 if item.get("backend") == "cinesrc" else 1)


def fetch_pending_ladders(base: str, token: str, limit: int = 30) -> list[dict]:
    """Cached portable URLs whose master has never been ladder-parsed."""
    try:
        resp = requests.get(
            f"{base}/v1/ladders/pending?limit={limit}",
            headers={"x-ingest-token": token},
            timeout=25,
            impersonate="chrome",
        )
        if resp.status_code != 200:
            return []
        return resp.json().get("pending") or []
    except Exception:  # noqa: BLE001 - a backfill miss must not fail the run
        return []


def backfill_ladders(
    items: list[dict],
    limit: int = 12,
    budget_seconds: int = 60,
) -> tuple[list[dict], list[dict]]:
    """Parse cached masters directly (no browser): ~1 s per title, one origin sample.

    Needed because a title that is already covered is never re-resolved, so its ladder
    would otherwise stay unknown forever. This is the cheap half of the fill.
    """
    variants: list[dict] = []
    origins: list[dict] = []
    started = time.monotonic()
    checked = 0
    sess = requests.Session(impersonate="chrome")
    for item in items:
        if checked >= limit or time.monotonic() - started > budget_seconds:
            break
        url = str(item.get("url") or "")
        if ".m3u8" not in url.lower().split("?")[0]:
            continue
        checked += 1
        try:
            master_headers = {"Referer": item.get("referer") or ""}
            origin = BACKEND_ORIGINS.get(str(item.get("backend") or ""))
            if origin:
                master_headers["Origin"] = origin
            master = sess.get(url, timeout=20, headers=master_headers)
            if master.status_code != 200:
                continue
            ladder = parse_master_ladder(master.text, url)
            if not ladder:
                continue
            for v in ladder:
                variants.append({
                    "tmdbId": int(item["tmdbId"]),
                    "type": item.get("type", "movie"),
                    "season": int(item.get("season") or 0),
                    "episode": int(item.get("episode") or 0),
                    "backend": item.get("backend", "unknown"),
                    "rung": v["rung"],
                    "width": v["width"],
                    "height": v["height"],
                    "kbps": v["kbps"],
                    "codecs": v["codecs"],
                    "variantUrl": v.get("url", ""),
                    "tier": "measured",
                })
            measurement = measure_origin(
                sess,
                ladder[0]["url"],
                item.get("referer") or "",
                segments=1,
                origin=BACKEND_ORIGINS.get(str(item.get("backend") or "")),
            )
            if measurement:
                origins.append({
                    "backend": item.get("backend", "unknown"),
                    "host": urlsplit(url).hostname or "",
                    "kbps": measurement["kbps"],
                    "ttfbMs": measurement["ttfb_ms"],
                })
        except Exception as exc:  # noqa: BLE001
            print(f"  backfill miss {item.get('backend')} {item.get('tmdbId')}: {str(exc)[:80]}")
    print(
        f"--- backfill: {checked} masters, {len(variants)} rungs, "
        f"{len(origins)} origin samples ---"
    )
    return variants, origins


def enrich_ladders(
    streams: list[StreamUrl],
    limit: int = 12,
    budget_seconds: int = 90,
) -> tuple[list[dict], list[dict]]:
    """Fetch each resolved master once and record its real ladder + origin throughput.

    Why: the client used to discover the ladder at PLAY time by fetching the master, and
    the engine stored only "a URL exists" - so a title could be 2160p-capable and the app
    would still open it at 720p. The ladder is now measured once here and stored per
    title/episode/backend, which is what lets Detail promise a rung before PLAY.

    Cost per stream: master (a few KB) + the top variant's playlist + one segment.
    Capped because a cancelled CI run ingests nothing. Progressive MP4 has no ladder;
    it is skipped rather than recorded as an unknown rung.
    """
    variants: list[dict] = []
    origins: list[dict] = []
    seen: set = set()
    started = time.monotonic()
    checked = 0
    sess = requests.Session(impersonate="chrome")
    for s in streams:
        if checked >= limit or time.monotonic() - started > budget_seconds:
            break
        key = (s.media_type, int(s.tmdb_id), s.season or 0, s.episode or 0, s.backend)
        if key in seen:
            continue
        seen.add(key)
        if ".m3u8" not in s.url.lower().split("?")[0]:
            continue
        checked += 1
        try:
            master_headers = {"Referer": s.referer or ""}
            origin = BACKEND_ORIGINS.get(s.backend)
            if origin:
                master_headers["Origin"] = origin
            master = sess.get(s.url, timeout=20, headers=master_headers)
            if master.status_code != 200:
                continue
            ladder = parse_master_ladder(master.text, s.url)
            if not ladder:
                continue
            for v in ladder:
                variants.append({
                    "tmdbId": int(s.tmdb_id),
                    "type": s.media_type,
                    "season": s.season or 0,
                    "episode": s.episode or 0,
                    "backend": s.backend,
                    "rung": v["rung"],
                    "width": v["width"],
                    "height": v["height"],
                    "kbps": v["kbps"],
                    "codecs": v["codecs"],
                    "variantUrl": v.get("url", ""),
                    "tier": "measured",
                })
            measurement = measure_origin(
                sess,
                ladder[0]["url"],
                s.referer or "",
                segments=1,
                origin=BACKEND_ORIGINS.get(s.backend),
            )
            if measurement:
                origins.append({
                    "backend": s.backend,
                    "host": urlsplit(s.url).hostname or "",
                    "kbps": measurement["kbps"],
                    "ttfbMs": measurement["ttfb_ms"],
                })
        except Exception as exc:  # noqa: BLE001 - a ladder miss must not fail the run
            print(f"  ladder miss {s.backend} {s.tmdb_id}: {str(exc)[:80]}")
    print(
        f"--- ladders: {checked} masters parsed, {len(variants)} rungs, "
        f"{len(origins)} origin samples ---"
    )
    return variants, origins


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
