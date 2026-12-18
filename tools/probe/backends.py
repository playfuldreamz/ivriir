"""Backend interface for Ivriir stream resolution.

A *backend* is the thing that actually serves video bytes (vidrift, and whatever we add
next). Frontends/sites are just skins over backends, so the engine tracks health and
streams per backend, not per site.

Every backend must be able to answer one question:

    given (tmdb_id, type, season, episode) -> a list of playable media URLs, or nothing

Resolution runs on machines that can impersonate a browser's TLS fingerprint (curl_cffi),
because several of these origins reject plain clients. The Worker cannot do this, which is
why the runner exists.
"""

from __future__ import annotations

import re
from dataclasses import dataclass, replace
from typing import Protocol
from urllib.parse import urljoin

from curl_cffi import requests

USER_AGENT = (
    "Mozilla/5.0 (Linux; Android 9; AFTMM Build/PS7326) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
)


@dataclass(frozen=True)
class ResolveRequest:
    tmdb_id: int
    media_type: str = "movie"      # "movie" | "tv"
    season: int = 1
    episode: int = 1
    title: str | None = None

    @property
    def key(self) -> tuple[str, int]:
        return (self.media_type, self.tmdb_id)


@dataclass(frozen=True)
class StreamUrl:
    tmdb_id: int
    media_type: str
    backend: str
    url: str
    referer: str = ""
    # Which episode this URL serves. None for movies; for TV it must be filled in, because a
    # resolved HLS URL serves exactly one episode and the engine caches per episode.
    season: int | None = None
    episode: int | None = None
    # False when the URL is only valid for the machine that minted it, so caching it would hand
    # every client a 403. Measured: vixsrc tokens are bound to the resolver's IP.
    portable: bool = True


class Backend(Protocol):
    """One video source. Implementations must be side-effect free apart from HTTP."""

    id: str

    def resolve(self, req: ResolveRequest, session: requests.Session) -> list[StreamUrl]:
        """Return playable URLs for the request (best first). Empty list = not available."""
        ...


def new_session() -> requests.Session:
    s = requests.Session(impersonate="chrome")
    s.headers.update({"Accept-Language": "en-US,en;q=0.9", "User-Agent": USER_AGENT})
    return s


def is_media_url(url: str) -> bool:
    """True for playable media; excludes subtitles, images and JSON sidecars."""
    low = url.lower()
    if "/subtitles/" in low or low.endswith((".vtt", ".srt", ".json", ".png", ".jpg")):
        return False
    return ".m3u8" in low or low.endswith(".mp4") or ".mp4?" in low


def verify_media(
    session: requests.Session,
    url: str,
    referer: str,
    origin: str | None = None,
) -> bool:
    """A URL counts only if it actually serves playable bytes."""
    headers = {"Referer": referer}
    if origin:
        headers["Origin"] = origin
    try:
        if ".m3u8" in url:
            r = session.get(url, timeout=30, headers=headers)
            return r.status_code == 200 and "#EXTM3U" in r.text
        # Progressive MP4: range request keeps it cheap.
        r = session.get(url, timeout=30, headers={**headers, "Range": "bytes=0-1023"})
        return r.status_code in (200, 206) and len(r.content) > 0
    except Exception:  # noqa: BLE001 - any transport failure means "not playable here"
        return False


def collect_candidates(payload: dict) -> list[str]:
    """Pick candidate media URLs out of a backend payload, HLS first.

    Payload shapes vary. Known shapes handled here:
      * {"meta": {"orionStreams": [{"url": ...}]}}     (vidrift)
      * any nested {"url"|"src"|"file": "..."}          (generic)
    """
    ordered: list[str] = []
    for item in (payload.get("meta") or {}).get("orionStreams") or []:
        if isinstance(item, dict) and item.get("url"):
            ordered.append(str(item["url"]))

    found: set[str] = set()

    def walk(node: object) -> None:
        if isinstance(node, dict):
            for k, v in node.items():
                if k in ("url", "src", "file") and isinstance(v, str) and v:
                    found.add(v)
                walk(v)
        elif isinstance(node, list):
            for child in node:
                walk(child)

    walk(payload)
    ordered.extend(sorted(found))
    hls = [u for u in ordered if ".m3u8" in u.lower()]
    rest = [u for u in ordered if ".m3u8" not in u.lower()]
    seen: set[str] = set()
    out: list[str] = []
    for url in hls + rest:
        if is_media_url(url) and url not in seen:
            seen.add(url)
            out.append(url)
    return out


class VidriftBackend:
    """vidrift: the backend behind 7movies/sweetfox and most of the registry.

    Flow: warm the player origin (sets its Cloudflare cookie), POST-less boot query returns
    metadata + `orionStreams`, then verify one URL serves bytes.
    """

    id = "vidrift"
    host = "https://embed.vidrift.net"
    warm_path = "/embed2/play"
    # Measured: a vidrift URL fetched from another IP than the resolver still serves 200.
    portable = True

    def boot_url(self, req: ResolveRequest) -> str:
        qs = (
            f"type={req.media_type}&id={req.tmdb_id}&source=0&provider="
            "&mobileSheets=false&fs=parent&hide=episodes&exit=1&seek=10"
            "&autonext=1&autoskip=0&waitForGrant=0&attempt=0&shell=1"
        )
        if req.media_type == "tv":
            qs += f"&season={req.season}&episode={req.episode}"
        return f"{self.host}/api/boot/{req.media_type}/{req.tmdb_id}?{qs}"

    def resolve(self, req: ResolveRequest, session: requests.Session) -> list[StreamUrl]:
        try:
            session.get(self.host + self.warm_path, timeout=25)
            r = session.get(
                self.boot_url(req),
                timeout=30,
                headers={"x-embed-parent": "ivriir-engine", "Referer": self.host + "/"},
            )
            if r.status_code != 200:
                return []
            payload = r.json()
        except Exception:  # noqa: BLE001
            return []

        for raw in collect_candidates(payload)[:4]:
            url = urljoin(self.host + "/", raw)
            if verify_media(session, url, self.host + "/"):
                return [StreamUrl(req.tmdb_id, req.media_type, self.id, url, self.host + "/")]
        return []

class VixsrcBackend:
    """vixsrc.to - clean REST API keyed on plain TMDB ids.

    Two hops:
      GET /api/{movie|tv}/{tmdb}[ /season/episode]  -> {"src": "/embed/<id>?token=..."}
      GET <embed page>                              -> window.masterPlaylist{token,expires,url}
      GET <playlist url>?token=&expires=&lang=en    -> #EXTM3U

    Carries titles vidrift does not (e.g. Interstellar 157336), so it is the coverage
    fallback rather than the primary.
    """

    id = "vixsrc"
    host = "https://vixsrc.to"
    # Measured 2026-12-03: a vixsrc playlist fetched from an IP other than the one that minted
    # it returns 403 (the fresh token works ~200 from the minting IP). Its URLs must never be
    # cached for clients; the *app* mints its own from the device's IP instead.
    portable = False

    def api_path(self, req: ResolveRequest) -> str:
        if req.media_type == "tv":
            return f"/api/tv/{req.tmdb_id}/{req.season}/{req.episode}"
        return f"/api/movie/{req.tmdb_id}"

    def page_path(self, req: ResolveRequest) -> str:
        if req.media_type == "tv":
            return f"/tv/{req.tmdb_id}/{req.season}/{req.episode}"
        return f"/movie/{req.tmdb_id}"

    def resolve(self, req: ResolveRequest, session: requests.Session) -> list[StreamUrl]:
        try:
            page = self.host + self.page_path(req)
            session.get(self.host + "/", timeout=20)
            r = session.get(self.host + self.api_path(req), timeout=25, headers={"Referer": page})
            if r.status_code != 200:
                return []
            src = (r.json() or {}).get("src") or ""
            if not src:
                return []
            embed = urljoin(self.host + "/", src)
            e = session.get(embed, timeout=25, headers={"Referer": page})
            if e.status_code != 200:
                return []
            tok = re.search(r"'token':\s*'([0-9a-f]+)'", e.text)
            exp = re.search(r"'expires':\s*'(\d+)'", e.text)
            url = re.search(r"url:\s*'(https://[^']+/playlist/\d+)'", e.text)
            if not (tok and exp and url):
                return []
            playlist = f"{url.group(1)}?token={tok.group(1)}&expires={exp.group(1)}&lang=en"
            if verify_media(session, playlist, embed):
                # vixsrc only accepts the exact embed URL as Referer.
                return [
                    StreamUrl(
                        req.tmdb_id,
                        req.media_type,
                        self.id,
                        playlist,
                        embed,
                        season=req.season if req.media_type == "tv" else None,
                        episode=req.episode if req.media_type == "tv" else None,
                        portable=self.portable,
                    )
                ]
        except Exception:  # noqa: BLE001
            return []
        return []


class BrowserBackend:
    """Backend whose stream URL only exists after its player JS runs.

    Several backends gate sources behind JS/crypto that is expensive to re-implement:
    cinesrc (RSA + staged AES + obfuscated /donut.js), vidlink (tokenised API). Instead we
    drive a headless Chrome (puppeteer-core) to load the player page and capture the first
    media response. Subclasses only declare where the page is and which URLs to trust.
    """

    id = "browser"
    # Browser media CDNs have not been measured from a second IP yet; assume portable until a
    # cross-IP fetch says otherwise (unlike vixsrc, which is measured IP-bound).
    portable = True
    # {kind} = movie|tv, {id} = tmdb id, {tail} = "" or the TV episode suffix
    page_template = ""
    page_query = ""
    # How the episode is appended for TV. Most sites use path segments ("/2/3"); cinesrc uses
    # dashes on the id ("/embed/tv/1399-2-3"), which 404s with path segments.
    tv_tail = "/{season}/{episode}"
    # the Referer the CDN expects; None means "use the page URL"
    referer_override: str | None = None
    # some CDNs additionally require an Origin header (vidrock: 403 without it)
    origin_override: str | None = None
    # a captured URL is only accepted if it matches one of these
    url_markers: tuple[str, ...] = (".m3u8",)
    # the media host that identifies this backend (informational)
    media_host: str | None = None

    def page_url(self, req: ResolveRequest) -> str:
        kind = "tv" if req.media_type == "tv" else "movie"
        tail = (
            self.tv_tail.format(season=req.season, episode=req.episode)
            if req.media_type == "tv"
            else ""
        )
        return self.page_template.format(kind=kind, id=req.tmdb_id, tail=tail) + self.page_query

    def accepts(self, url: str) -> bool:
        low = url.lower()
        return any(marker in low for marker in self.url_markers)

    def resolve(self, req: ResolveRequest, session: requests.Session) -> list[StreamUrl]:
        page = self.page_url(req)
        try:
            out = run_browser_resolve(page)
        except Exception:  # noqa: BLE001 - browser resolution is best effort
            return []
        if not out or not out.get("url"):
            return []
        url = str(out["url"])
        if not self.accepts(url):
            return []
        referer = self.referer_override or str(out.get("referer") or page)
        verified = (
            verify_media(session, url, referer, self.origin_override)
            if self.origin_override
            else verify_media(session, url, referer)
        )
        if verified:
            return [StreamUrl(req.tmdb_id, req.media_type, self.id, url, referer)]
        return []


class CinesrcBackend(BrowserBackend):
    """cinesrc.st - powers shuttletv; 1080p fMP4/HLS from nebula.bright67.online.

    URL shape differs per media type (measured 2026-12-03):
      movie: /embed/movie/{tmdb}                    -> 200
      tv:    /embed/tv/{tmdb}-{season}-{episode}    -> 200  (path segments 404!)
    The TV page echoes the exact "1399-2-3" token, so the episode really is in the URL.
    """

    id = "cinesrc"
    page_template = "https://cinesrc.st/embed/{kind}/{id}{tail}"
    tv_tail = "-{season}-{episode}"
    page_query = "?back=close&subtitles=auto&subtitlelang=English"
    media_host = "nebula.bright67.online"


class VidrockBackend(BrowserBackend):
    """vidrock.net - HLS ladders incl. 1080p/4K; CDN requires Origin: https://vidrock.net.

    Referer alone gets 403 `Forbidden Origin: (none)`; Origin + page Referer returns 200.
    The CDN host varies per title (e.g. planetaryodyssey.xyz), so no fixed media_host gate.
    """

    id = "vidrock"
    page_template = "https://vidrock.net/embed/{kind}/{id}{tail}"
    page_query = ""
    origin_override = "https://vidrock.net"
    media_host = "planetaryodyssey.xyz"


class VidlinkBackend(BrowserBackend):
    """vidlink.pro - clean HLS via surge.flooderrr.store; needs vidlink's own Referer."""

    id = "vidlink"
    page_template = "https://vidlink.pro/{kind}/{id}{tail}"
    page_query = ""
    referer_override = "https://vidlink.pro/"
    media_host = "surge.flooderrr.store"


class VidfastBackend(BrowserBackend):
    """vidfast.pro -> vidfast.vc: plain HLS once its player starts.

    The page first loads a proprietary `/_protection/v3/.../manifest.vfm` blob (plus `.vfs`
    sections and a `vm-key-v2` call). That layer protects the PLAYER, not the media: when the
    player starts it requests a normal `master.m3u8` from a CDN host (measured:
    `moon.goldenkite.top/vd/<token>/master.m3u8?s=...`, segments on `stormhive.top`, 4K/1080p/
    720p/480p renditions). The playlist 403s without a vidfast Referer.
    """

    id = "vidfast"
    # Measured 2026-12-03 with /v1/diag/fetch and the CI runner: a playlist minted by the runner
    # returns 403 from a residential client with the correct Referer, and a locally minted one
    # returns 403 from Cloudflare's egress. Like vixsrc, the token is bound to the IP that minted
    # it, so it can never be cached or handed to a device. Kept for device-side capture work.
    portable = False
    page_template = "https://vidfast.vc/{kind}/{id}{tail}"
    page_query = ""
    # The page URL is the Referer that makes the CDN serve the playlist.
    referer_override = None
    media_host = "moon.goldenkite.top"
    url_markers = (".m3u8",)


def run_browser_resolve(page_url: str, timeout_ms: int = 30000) -> dict | None:
    """Run browser_resolve.js with node and return its JSON (None when unavailable)."""
    import json
    import os
    import shutil
    import subprocess

    script = os.path.join(os.path.dirname(os.path.abspath(__file__)), "browser_resolve.js")
    if not os.path.exists(script):
        return None
    node = os.environ.get("NODE_BIN") or shutil.which("node")
    if not node:
        return None
    try:
        proc = subprocess.run(
            [node, script, "--url", page_url, "--timeout", str(timeout_ms)],
            capture_output=True,
            text=True,
            timeout=(timeout_ms / 1000) + 30,
        )
    except Exception:  # noqa: BLE001
        return None
    if proc.returncode != 0 or not proc.stdout.strip():
        return None
    try:
        return json.loads(proc.stdout)
    except Exception:  # noqa: BLE001
        return None


# Registry: resolution tries these in order. Browser backends are slowest (5-10 s), so last.
# vidfast is deliberately NOT here: its URLs are IP-bound (see its docstring), so resolving it in
# the runner would only add ~20 s per title and cache a URL no client can play.
BACKENDS: list[Backend] = [
    VidriftBackend(),
    VixsrcBackend(),
    CinesrcBackend(),
    VidrockBackend(),
    VidlinkBackend(),
]


def stamp_streams(streams: list[StreamUrl], req: ResolveRequest) -> list[StreamUrl]:
    """Tag resolved URLs with the episode they were resolved FOR.

    A single HLS playlist serves one episode, so the engine's cache is keyed per episode; a
    URL that arrives without its (season, episode) would be filed under the wrong key.
    """
    if req.media_type != "tv":
        return list(streams)
    return [replace(s, season=req.season, episode=req.episode) for s in streams]


def _resolve_one_bounded(
    backend: "Backend",
    req: ResolveRequest,
    session,
    timeout_s: float,
) -> list["StreamUrl"]:
    """Run one backend's resolve() with a hard wall-clock cap.

    WHY: a single slow lookup can eat the whole warm budget. Measured 2026-12-05: vidlink took
    **34.9 s** on Interstellar (30 s browser timeout plus verification) while its other lookups
    took ~5 s. With a 26-lookup second-source budget and a ~4.5-minute warm window, two or three
    such hangs consume the budget and no other title gets a backup source.

    A daemon thread plus join(timeout) is used because resolve() is blocking socket I/O with no
    cancellation point: there is no way to interrupt it mid-request. The abandoned thread keeps
    running to its own internal timeout and then exits; it is a daemon so it can never block
    interpreter shutdown. The point is that the CALLER stops waiting, so the warm loop keeps its
    budget even when a backend misbehaves.
    """
    import threading

    box: dict[str, list] = {}
    done = threading.Event()

    def run() -> None:
        try:
            box["got"] = backend.resolve(req, session)
        except Exception:  # noqa: BLE001 - a failing backend resolves nothing
            box["got"] = []
        finally:
            done.set()

    t = threading.Thread(target=run, daemon=True)
    t.start()
    if not done.wait(timeout_s):
        # Timed out: report nothing and let the daemon finish on its own.
        try:
            import os as _os
            if _os.environ.get("IVRIIR_TRACE_TIMEOUTS") == "1":
                print(f"  {getattr(backend, 'id', '?')}: TIMEOUT after {timeout_s:.0f}s (abandoned)")
        except Exception:  # noqa: BLE001
            pass
        return []
    return box.get("got") or []


# Global cap on simultaneously running backend resolves (browser backends are CPU-heavy).
# Racing all portable backends per episode is the P2 rule; the cap keeps the box from thrashing.
import os as _os
import threading as _threading

_BACKEND_CONCURRENCY = max(1, int(_os.environ.get("IVRIIR_BACKEND_CONCURRENCY", "4") or "4"))
_BACKEND_SEMAPHORE = _threading.BoundedSemaphore(_BACKEND_CONCURRENCY)


def resolve_with_all(
    req: ResolveRequest,
    backends: list[Backend] | None = None,
    per_backend_timeout_s: float | None = None,
    deadline: float | None = None,
) -> list[StreamUrl]:
    """Race every PORTABLE backend concurrently and return every verified stream.

    P2 (never serial): no first-success fallback. Both cinesrc and vidrock (and any future
    portable backend) are asked at the same time; all successful answers are returned so the
    engine stores every cached backend and picks the best ladder, instead of stopping at a
    lower-rung backend that happened to be earlier in the registry.

    Non-portable backends (vixsrc/vidfast: tokens are bound to the resolver's IP) are filtered
    out BEFORE resolving - asking them here only wasted a lookup because their URLs can never be
    cached or played by a device.

    [per_backend_timeout_s] caps each backend's wall clock; [deadline] (time.monotonic()) caps the
    whole lookup. A global semaphore bounds CPU-heavy browser resolves across concurrent episodes.
    """
    import time

    candidates = [
        b for b in (backends if backends is not None else BACKENDS)
        if getattr(b, "portable", True)
    ]
    if not candidates:
        return []

    def try_one(backend: Backend) -> list[StreamUrl]:
        timeout_s = per_backend_timeout_s
        wait_s = None
        if deadline is not None:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                return []
            wait_s = remaining
            timeout_s = min(timeout_s, remaining) if timeout_s else remaining
        acquired = _BACKEND_SEMAPHORE.acquire(timeout=wait_s) if wait_s is not None \
            else _BACKEND_SEMAPHORE.acquire()
        if not acquired:
            return []
        try:
            if deadline is not None:
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    return []
                timeout_s = min(timeout_s, remaining) if timeout_s else remaining
            if timeout_s:
                got = _resolve_one_bounded(backend, req, new_session(), timeout_s)
            else:
                got = backend.resolve(req, new_session())
            if not got or not getattr(backend, "portable", True):
                return []
            return stamp_streams(got, req)
        except Exception:  # noqa: BLE001 - one failing backend must not lose the race
            return []
        finally:
            _BACKEND_SEMAPHORE.release()

    if len(candidates) == 1:
        return try_one(candidates[0])

    from concurrent.futures import ThreadPoolExecutor

    with ThreadPoolExecutor(max_workers=len(candidates)) as pool:
        futures = [pool.submit(try_one, backend) for backend in candidates]
        results: list[StreamUrl] = []
        for fut in futures:  # preserve registry order (stable best tie-break), include all wins
            try:
                got = fut.result()
            except Exception:  # noqa: BLE001
                got = []
            if got:
                results.extend(got)
        return results

# --- Ladder parsing (P1) ---------------------------------------------------------------
#
# Everything the client needs to know about quality is already in the master playlist: one
# `#EXT-X-STREAM-INF` per rendition with RESOLUTION, BANDWIDTH and (usually) CODECS. The probe
# used to throw all of that away and store only "a URL exists" - so the app could only discover
# the ladder by fetching the master again at PLAY time. Parse it here, store it per title.

# Mirror of the client's PlaybackPolicy.standardRung: a 1920x800 2.39:1 encode is 1080p, a
# 3840x1600 4K master is 2160p, a 2592x1080 is 1080p (not 1440p). Height is authoritative when
# it is close to a standard rung; otherwise width decides.
RUNGS = (2160, 1440, 1080, 720, 480)

# CDNs that require an Origin header in addition to Referer (vidrock: 403
# "Forbidden Origin: (none)" without it). Mirrors the engine's playback headers.
BACKEND_ORIGINS = {"vidrock": "https://vidrock.net"}


def standard_rung(width: int, height: int) -> int:
    for r in RUNGS:
        if height and r * 9 // 10 <= height <= r * 11 // 10:
            return r
    if width >= 3400:
        return 2160
    if width >= 2300:
        return 1440
    if width >= 1700:
        return 1080
    if width >= 1100:
        return 720
    if width >= 700:
        return 480
    return height or 0


def parse_master_ladder(body: str, master_url: str) -> list[dict]:
    """Rungs in an HLS master playlist, best first.

    Returns [{width, height, rung, kbps, codecs, url}]. A media playlist (no STREAM-INF)
    returns []. Duplicate (rung, codecs) pairs collapse to the highest bitrate so a ladder
    that lists the same rendition twice cannot double-store it.
    """
    if "#EXT-X-STREAM-INF" not in body:
        return []
    out: list[dict] = []
    pending: dict | None = None
    for raw in body.splitlines():
        line = raw.strip()
        if line.startswith("#EXT-X-STREAM-INF"):
            res = re.search(r"RESOLUTION=(\d+)x(\d+)", line)
            bandwidth = re.search(r"BANDWIDTH=(\d+)", line)
            codecs = re.search(r'CODECS="([^"]+)"', line)
            width = int(res.group(1)) if res else 0
            height = int(res.group(2)) if res else 0
            pending = {
                "width": width,
                "height": height,
                "rung": standard_rung(width, height) if (width or height) else 0,
                "kbps": int(bandwidth.group(1)) // 1000 if bandwidth else 0,
                "codecs": codecs.group(1) if codecs else "",
            }
        elif pending is not None and line and not line.startswith("#"):
            pending["url"] = urljoin(master_url, line)
            out.append(pending)
            pending = None
    best: dict[tuple[int, str], dict] = {}
    for variant in out:
        key = (variant["rung"], variant["codecs"])
        if key not in best or variant["kbps"] > best[key]["kbps"]:
            best[key] = variant
    return sorted(best.values(), key=lambda v: (v["rung"], v["kbps"]), reverse=True)


def measure_origin(
    session: requests.Session,
    variant_url: str,
    referer: str,
    segments: int = 2,
    origin: str | None = None,
) -> dict | None:
    """TTFB and sustained throughput of a rendition, measured on real segment bytes.

    Skips the playlist fetch from the throughput number (that is TTFB) and measures only the
    segment GETs, so a cold CDN miss shows up as low kbps and a high ttfb rather than as one
    blended meaningless number. Deliberately small: 2 segments is enough to tell 1 Mbps from
    40 Mbps without costing the probe budget.

    [origin] forwards the CDN's required Origin header (vidrock 403s without it). Both callers
    pass BACKEND_ORIGINS.get(backend); omitting it meant every vidrock variant/segment 403'd and
    no origin_sample row was ever produced.
    """
    import time

    try:
        headers = {"Referer": referer}
        if origin:
            headers["Origin"] = origin
        t0 = time.monotonic()
        resp = session.get(variant_url, timeout=20, headers=headers)
        ttfb_ms = int((time.monotonic() - t0) * 1000)
        if resp.status_code != 200 or "#EXTM3U" not in resp.text:
            return None
        segs = [u for u in (urljoin(variant_url, ln.strip()) for ln in resp.text.splitlines()
                            if ln.strip() and not ln.startswith("#"))]
        if not segs:
            return None
        total_bytes = 0
        total_s = 0.0
        for seg in segs[:segments]:
            started = time.monotonic()
            r = session.get(seg, timeout=30, headers=headers)
            elapsed = max(time.monotonic() - started, 0.001)
            if r.status_code not in (200, 206):
                continue
            total_bytes += len(r.content)
            total_s += elapsed
        if total_bytes == 0 or total_s <= 0:
            return None
        return {
            "kbps": int(total_bytes * 8 / total_s / 1000),
            "ttfb_ms": ttfb_ms,
        }
    except Exception:  # noqa: BLE001
        return None
