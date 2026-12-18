"""Tests for the backend interface (see backends.py).

These run offline: the HTTP layer is faked, so they assert the *contract* - candidate
selection, filtering, verification, and fallback ordering - without touching the network.

Run:
    uv run --with curl_cffi --with pytest python -m pytest tools/probe/tests -q
Live smoke test (hits the real backend, opt in):
    IVRIIR_LIVE=1 uv run --with curl_cffi --with pytest python -m pytest tools/probe/tests -q
"""

from __future__ import annotations

import os
import sys

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import backends as _b  # noqa: E402
from backends import (  # noqa: E402
    BACKENDS,
    ResolveRequest,
    StreamUrl,
    BrowserBackend,
    CinesrcBackend,
    VidfastBackend,
    VidlinkBackend,
    VidriftBackend,
    VidrockBackend,
    VixsrcBackend,
    collect_candidates,
    is_media_url,
    resolve_with_all,
)


# --------------------------------------------------------------------- units

def test_is_media_url_accepts_hls_and_mp4():
    assert is_media_url("https://x/api/orion/abc/master.m3u8")
    assert is_media_url("https://x/api/orion/abc/video.mp4")
    assert is_media_url("https://x/v.mp4?token=1")


def test_is_media_url_rejects_subtitles_and_sidecars():
    # Regression: subtitle URLs once poisoned the stream cache.
    assert not is_media_url("https://x/api/subtitles/movie/603/en")
    assert not is_media_url("https://x/api/subtitles/movie/603/ar")
    assert not is_media_url("https://x/abc.vtt")
    assert not is_media_url("https://x/abc.srt")
    assert not is_media_url("https://x/subtitles.json")
    assert not is_media_url("https://x/poster.jpg")


def test_collect_candidates_prefers_hls_and_dedupes():
    payload = {
        "meta": {
            "orionStreams": [
                {"url": "https://x/video.mp4", "type": "mp4"},
                {"url": "https://x/master.m3u8", "type": "hls"},
            ]
        },
        "shell": {"subtitles": [{"url": "https://x/api/subtitles/movie/1/en"}]},
    }
    got = collect_candidates(payload)
    assert got[0] == "https://x/master.m3u8", "HLS should be preferred"
    assert "https://x/video.mp4" in got
    assert all("subtitles" not in u for u in got)
    assert len(got) == len(set(got))


def test_collect_candidates_handles_empty_payload():
    assert collect_candidates({}) == []
    assert collect_candidates({"meta": {"orionStreams": []}}) == []


def test_resolve_request_key():
    assert ResolveRequest(603, "movie").key == ("movie", 603)
    assert ResolveRequest(1399, "tv", 2, 5).key == ("tv", 1399)


def test_boot_url_includes_episode_for_tv():
    b = VidriftBackend()
    movie = b.boot_url(ResolveRequest(603, "movie"))
    tv = b.boot_url(ResolveRequest(1399, "tv", 2, 5))
    assert "/api/boot/movie/603" in movie and "season=" not in movie
    assert "/api/boot/tv/1399" in tv and "season=2" in tv and "episode=5" in tv


# ------------------------------------------------------- fake transport

class FakeResponse:
    def __init__(self, status=200, json_body=None, text="", content=b"x"):
        self.status_code = status
        self._json = json_body
        self.text = text
        self.content = content

    def json(self):
        return self._json


class FakeSession:
    """Records calls and answers by URL pattern."""

    def __init__(self, routes):
        self.routes = routes
        self.calls = []

    def get(self, url, timeout=None, headers=None):
        self.calls.append((url, headers or {}))
        # Match the MOST SPECIFIC pattern (longest), so a host-wide stub like
        # "vixsrc.to/" does not shadow "/api/movie/157336".
        matches = [pat for pat in self.routes if pat in url]
        if not matches:
            return FakeResponse(status=404)
        pattern = max(matches, key=len)
        response = self.routes[pattern]
        return response if not callable(response) else response(url)


def test_vidrift_resolve_returns_verified_stream():
    session = FakeSession({
        "/embed2/play": FakeResponse(200, text="ok"),
        "/api/boot/": FakeResponse(200, json_body={
            "meta": {"orionStreams": [
                {"url": "/api/orion/abc/master.m3u8", "type": "hls"},
                {"url": "/api/orion/abc/video.mp4", "type": "mp4"},
            ]}
        }),
        "master.m3u8": FakeResponse(200, text="#EXTM3U\n#EXT-X-VERSION:7"),
    })
    got = VidriftBackend().resolve(ResolveRequest(603, "movie"), session)
    assert len(got) == 1
    assert got[0].url.endswith("/api/orion/abc/master.m3u8")
    assert got[0].backend == "vidrift"
    assert got[0].tmdb_id == 603


def test_vidrift_falls_back_to_mp4_when_hls_dead():
    session = FakeSession({
        "/embed2/play": FakeResponse(200),
        "/api/boot/": FakeResponse(200, json_body={
            "meta": {"orionStreams": [
                {"url": "/dead/master.m3u8"},
                {"url": "/live/video.mp4"},
            ]}
        }),
        "master.m3u8": FakeResponse(403, text="Forbidden"),
        "video.mp4": FakeResponse(206, content=b"\x00" * 128),
    })
    got = VidriftBackend().resolve(ResolveRequest(603, "movie"), session)
    assert [s.url for s in got] == ["https://embed.vidrift.net/live/video.mp4"]


def test_vidrift_returns_empty_when_no_sources():
    # Real case: Interstellar (157336) has orionStreams: [] in vidrift.
    session = FakeSession({
        "/embed2/play": FakeResponse(200),
        "/api/boot/": FakeResponse(200, json_body={"meta": {"orionStreams": []}}),
    })
    assert VidriftBackend().resolve(ResolveRequest(157336, "movie"), session) == []


def test_vidrift_returns_empty_on_boot_failure():
    session = FakeSession({"/embed2/play": FakeResponse(200), "/api/boot/": FakeResponse(500)})
    assert VidriftBackend().resolve(ResolveRequest(603, "movie"), session) == []


def test_vidrift_sends_engine_referer_and_parent():
    session = FakeSession({
        "/embed2/play": FakeResponse(200),
        "/api/boot/": FakeResponse(200, json_body={"meta": {"orionStreams": []}}),
    })
    VidriftBackend().resolve(ResolveRequest(603, "movie"), session)
    boot_calls = [c for c in session.calls if "/api/boot/" in c[0]]
    assert boot_calls, "boot endpoint must be called"
    assert boot_calls[0][1]["x-embed-parent"] == "ivriir-engine"
    assert boot_calls[0][1]["Referer"].startswith("https://embed.vidrift.net")


# ------------------------------------------------------- backend ordering

class StubBackend:
    def __init__(self, backend_id, urls):
        self.id = backend_id
        self.urls = urls
        self.called = False

    def resolve(self, req, session):
        self.called = True
        return [StreamUrl(req.tmdb_id, req.media_type, self.id, u) for u in self.urls]


def test_resolve_with_all_races_all_portable_backends_and_collects_all():
    first = StubBackend("dead", [])
    second = StubBackend("live", ["https://x/a.m3u8"])
    third = StubBackend("also", ["https://x/b.m3u8"])
    got = resolve_with_all(ResolveRequest(603), [first, second, third])
    assert [s.backend for s in got] == ["live", "also"]
    assert first.called and second.called and third.called, (
        "P2: every portable backend is raced; a success must not skip later backends"
    )


def test_resolve_with_all_runs_backends_concurrently():
    import threading
    import time

    lock = threading.Lock()
    state = {"active": 0, "max": 0}

    class Slow:
        portable = True

        def __init__(self, backend_id):
            self.id = backend_id

        def resolve(self, req, session):
            with lock:
                state["active"] += 1
                state["max"] = max(state["max"], state["active"])
            time.sleep(0.12)
            with lock:
                state["active"] -= 1
            return [StreamUrl(req.tmdb_id, req.media_type, self.id, f"https://x/{self.id}.m3u8")]

    got = resolve_with_all(ResolveRequest(603), [Slow("a"), Slow("b"), Slow("c")])
    assert state["max"] >= 2, "portable backends must race concurrently"
    assert [s.backend for s in got] == ["a", "b", "c"]



def test_resolve_with_all_returns_empty_when_all_fail():
    got = resolve_with_all(ResolveRequest(603), [StubBackend("a", []), StubBackend("b", [])])
    assert got == []


def test_resolved_tv_stream_carries_its_episode():
    """Regression: the cache is keyed per episode, so the runner must tag the episode.

    Without this, the first resolved episode was filed under the show and every later
    episode played that same URL (wrong episode).
    """
    req = ResolveRequest(1399, "tv", 3, 7)
    got = resolve_with_all(req, [StubBackend("live", ["https://x/master.m3u8"])])
    assert len(got) == 1
    assert got[0].season == 3 and got[0].episode == 7


def test_resolved_movie_stream_has_no_episode():
    got = resolve_with_all(ResolveRequest(603), [StubBackend("live", ["https://x/a.m3u8"])])
    assert len(got) == 1
    assert got[0].season is None and got[0].episode is None


def test_stream_url_defaults_are_movie_shaped():
    s = StreamUrl(603, "movie", "vidrift", "https://x/a.m3u8")
    assert (s.season, s.episode) == (None, None)
    assert s.portable is True


class NonPortableStub(StubBackend):
    """Resolves, but the URL only works from the resolver's IP (vixsrc's behaviour)."""

    portable = False


def test_vixsrc_is_marked_non_portable():
    # Measured 2026-12-03: a URL minted by the runner returns 403 from every other IP, so it
    # must never be cached and handed to a device.
    assert VixsrcBackend.portable is False
    assert VidriftBackend().portable is True
    assert CinesrcBackend.portable is True


def test_resolve_with_all_skips_non_portable_before_resolving():
    ip_bound = NonPortableStub("vixsrc", ["https://x/ip-bound.m3u8"])
    portable = StubBackend("vidrift", ["https://x/portable.m3u8"])
    got = resolve_with_all(ResolveRequest(603), [ip_bound, portable])
    assert [s.backend for s in got] == ["vidrift"]
    assert not ip_bound.called, "non-portable backends are filtered before wasting a lookup"


# ------------------------------------------------------------------ vixsrc

EMBED_HTML = """
<html><script>
window.masterPlaylist = {  params: { 'token': 'a5fd17f80f519e1d5a8238b28e1018bf',
   'expires': '1801437035', 'asn': '', },
   url: 'https://vixsrc.to/playlist/786670', }
</script></html>
"""


def test_vixsrc_api_paths():
    b = VixsrcBackend()
    assert b.api_path(ResolveRequest(603, "movie")) == "/api/movie/603"
    assert b.api_path(ResolveRequest(1399, "tv", 2, 5)) == "/api/tv/1399/2/5"
    assert b.page_path(ResolveRequest(1399, "tv", 2, 5)) == "/tv/1399/2/5"


def test_vixsrc_resolve_builds_signed_playlist():
    session = FakeSession({
        "vixsrc.to/": FakeResponse(200, text="<html></html>"),
        "/api/movie/157336": FakeResponse(200, json_body={"src": "/embed/786670?token=abc&expires=1&lang=en"}),
        "/embed/786670": FakeResponse(200, text=EMBED_HTML),
        "/playlist/786670": FakeResponse(200, text="#EXTM3U\n#EXT-X-VERSION:7"),
    })
    got = VixsrcBackend().resolve(ResolveRequest(157336, "movie"), session)
    assert len(got) == 1
    assert got[0].backend == "vixsrc"
    assert "/playlist/786670?token=a5fd17f80f519e1d5a8238b28e1018bf" in got[0].url
    assert "expires=1801437035" in got[0].url


def test_vixsrc_returns_empty_when_api_has_no_src():
    session = FakeSession({
        "vixsrc.to/": FakeResponse(200, text=""),
        "/api/movie/1": FakeResponse(200, json_body={}),
    })
    assert VixsrcBackend().resolve(ResolveRequest(1, "movie"), session) == []


def test_vixsrc_returns_empty_when_embed_lacks_master_playlist():
    session = FakeSession({
        "vixsrc.to/": FakeResponse(200, text=""),
        "/api/movie/1": FakeResponse(200, json_body={"src": "/embed/9"}),
        "/embed/9": FakeResponse(200, text="<html>nope</html>"),
    })
    assert VixsrcBackend().resolve(ResolveRequest(1, "movie"), session) == []


def test_registry_order_priority():
    ids = [b.id for b in BACKENDS]
    assert ids[:2] == ["vidrift", "vixsrc"], (
        "vidrift serves the bulk of the catalogue; vixsrc is the fast coverage fallback"
    )


def test_coverage_case_vidrift_misses_but_vixsrc_serves():
    """Interstellar (157336) is absent from vidrift; vixsrc must still resolve it."""
    session = FakeSession({
        "embed.vidrift.net/embed2/play": FakeResponse(200),
        "embed.vidrift.net/api/boot/": FakeResponse(200, json_body={"meta": {"orionStreams": []}}),
        "vixsrc.to/": FakeResponse(200, text=""),
        "/api/movie/157336": FakeResponse(200, json_body={"src": "/embed/786670"}),
        "/embed/786670": FakeResponse(200, text=EMBED_HTML),
        "/playlist/786670": FakeResponse(200, text="#EXTM3U"),
    })
    got = VidriftBackend().resolve(ResolveRequest(157336, "movie"), session)
    assert got == [], "precondition: vidrift has nothing for this title"
    got2 = VixsrcBackend().resolve(ResolveRequest(157336, "movie"), session)
    assert [s.backend for s in got2] == ["vixsrc"]


# --------------------------------------------------------- browser backend

def test_browser_backend_page_urls():
    b = CinesrcBackend()
    movie = b.page_url(ResolveRequest(157336, "movie"))
    tv = b.page_url(ResolveRequest(1399, "tv", 2, 5))
    assert movie.startswith("https://cinesrc.st/embed/movie/157336")
    # Regression: cinesrc's TV path is dash-separated on the id. Path segments
    # (/embed/tv/1399/2/5) return 404, which silently made every series unresolvable.
    assert tv.startswith("https://cinesrc.st/embed/tv/1399-2-5"), tv
    assert "subtitlelang=English" in movie


def test_vidfast_page_urls_and_markers():
    b = VidfastBackend()
    assert b.id == "vidfast"
    assert b.page_url(ResolveRequest(27205, "movie")) == "https://vidfast.vc/movie/27205"
    assert b.page_url(ResolveRequest(1399, "tv", 2, 3)) == "https://vidfast.vc/tv/1399/2/3"
    # The .vfm/.vfs protection blobs are not media; only playlists are accepted.
    assert b.accepts("https://moon.goldenkite.top/vd/tok/master.m3u8?s=1")
    assert not b.accepts("https://vidfast.vc/_protection/v3/a/b/manifest.vfm")
    assert not b.accepts("https://vidfast.vc/_protection/v3/a/b/section-1.vfs")
    assert b.portable is False


def test_vidfast_is_kept_out_of_the_registry():
    """Verdict from the portability tests: vidfast must not be resolved into the cache.

    A runner-minted URL returns 403 from a residential client (measured), so caching it would
    hand devices a broken stream - the exact bug vixsrc had. The class stays for future
    device-side capture work.
    """
    assert VidfastBackend.portable is False
    assert "vidfast" not in [b.id for b in BACKENDS]


def test_browser_backend_returns_verified_stream(monkeypatch):
    captured = {}

    def fake_run(page_url, timeout_ms=50000):
        captured["page"] = page_url
        return {
            "url": "https://nebula.bright67.online/hls/abc-123/master.m3u8",
            "referer": page_url,
        }

    monkeypatch.setattr(_b, "run_browser_resolve", fake_run)
    monkeypatch.setattr(_b, "verify_media", lambda session, url, ref: True)

    got = CinesrcBackend().resolve(ResolveRequest(157336, "movie"), FakeSession({}))
    assert [s.backend for s in got] == ["cinesrc"]
    assert got[0].url.endswith("master.m3u8")
    assert "cinesrc.st/embed/movie/157336" in captured["page"]


def test_browser_backend_returns_empty_when_browser_unavailable(monkeypatch):
    monkeypatch.setattr(_b, "run_browser_resolve", lambda page_url, timeout_ms=50000: None)
    assert BrowserBackend().resolve(ResolveRequest(157336), FakeSession({})) == []


def test_browser_backend_ignores_unrelated_url(monkeypatch):
    monkeypatch.setattr(_b, "run_browser_resolve",
                        lambda page_url, timeout_ms=50000: {"url": "https://ads.example/x.jpg"})
    monkeypatch.setattr(_b, "verify_media", lambda *a: True)
    assert BrowserBackend().resolve(ResolveRequest(157336), FakeSession({})) == []


def test_browser_backend_respects_failed_verification(monkeypatch):
    monkeypatch.setattr(_b, "run_browser_resolve",
                        lambda page_url, timeout_ms=50000: {"url": "https://nebula.bright67.online/hls/x/master.m3u8"})
    monkeypatch.setattr(_b, "verify_media", lambda *a: False)
    assert BrowserBackend().resolve(ResolveRequest(157336), FakeSession({})) == []


def test_registry_includes_browser_backend_last():
    ids = [b.id for b in BACKENDS]
    assert ids[:2] == ["vidrift", "vixsrc"], (
        "fast HTTP backends must come first"
    )
    assert ids[2:] == ["cinesrc", "vidrock", "vidlink"], (
        "browser-based resolution is slowest, so it must come last"
    )


def test_measure_origin_forwards_origin_and_referer():
    sess = FakeSession({
        "v.m3u8": FakeResponse(200, text="#EXTM3U\n#EXTINF:1,\nseg1.ts\n"),
        "seg1.ts": FakeResponse(200, content=b"x" * 4096),
    })
    res = _b.measure_origin(
        sess,
        "https://cdn.example/v.m3u8",
        "https://vidrock.net/",
        segments=1,
        origin="https://vidrock.net",
    )
    assert res is not None and res["kbps"] > 0
    assert len(sess.calls) == 2
    for _url, headers in sess.calls:
        assert headers.get("Origin") == "https://vidrock.net"
        assert headers.get("Referer") == "https://vidrock.net/"


def test_vidrock_passes_origin_header_and_builds_embed_url(monkeypatch):
    seen = {}

    def fake_run(page_url, timeout_ms=50000):
        seen["page"] = page_url
        return {
            "url": "https://planetaryodyssey.xyz/movie/tok/master.m3u8",
            "referer": "https://vidrock.net/embed/movie/603",
        }

    def fake_verify(session, url, referer, origin=None):
        seen["origin"] = origin
        seen["referer"] = referer
        return origin == "https://vidrock.net"

    monkeypatch.setattr(_b, "run_browser_resolve", fake_run)
    monkeypatch.setattr(_b, "verify_media", fake_verify)
    got = VidrockBackend().resolve(ResolveRequest(603), FakeSession({}))
    assert seen["page"] == "https://vidrock.net/embed/movie/603"
    assert seen["origin"] == "https://vidrock.net"
    assert seen["referer"] == "https://vidrock.net/embed/movie/603"
    assert [s.backend for s in got] == ["vidrock"]
    assert VidrockBackend().page_url(ResolveRequest(1399, "tv", 2, 3)).endswith("/embed/tv/1399/2/3")


def test_vidlink_page_urls_and_referer():
    b = VidlinkBackend()
    assert b.page_url(ResolveRequest(603)) == "https://vidlink.pro/movie/603"
    assert b.page_url(ResolveRequest(1399, "tv", 2, 5)) == "https://vidlink.pro/tv/1399/2/5"
    # vidlink's CDN 403s unless the Referer is vidlink itself (measured), not the page URL.
    assert b.referer_override == "https://vidlink.pro/"


def test_vidlink_resolve_accepts_hls_only(monkeypatch):
    def fake_run(page_url, timeout_ms=50000):
        return {"url": "https://surge.flooderrr.store/proxy/hls/abc/local.m3u8", "referer": page_url}

    monkeypatch.setattr(_b, "run_browser_resolve", fake_run)
    seen = {}

    def fake_verify(session, url, referer):
        seen["referer"] = referer
        return True

    monkeypatch.setattr(_b, "verify_media", fake_verify)
    got = VidlinkBackend().resolve(ResolveRequest(603), FakeSession({}))
    assert [s.backend for s in got] == ["vidlink"]
    assert seen["referer"] == "https://vidlink.pro/"


def test_vidlink_rejects_non_media_capture(monkeypatch):
    monkeypatch.setattr(_b, "run_browser_resolve",
                        lambda page_url, timeout_ms=50000: {"url": "https://vixsrc.to/embed/1"})
    monkeypatch.setattr(_b, "verify_media", lambda *a: True)
    assert VidlinkBackend().resolve(ResolveRequest(603), FakeSession({})) == []


# ------------------------------------------------------- health scoring + warm backup

def _health(monkeypatch, impl, resolve_returns):
    """Run run_backends() for one fake backend and return its BackendResult."""
    import probe as _p

    class Fake:
        id = impl.id
        portable = getattr(impl, "portable", True)
        def resolve(self, req, session):
            return resolve_returns(req, session)

    monkeypatch.setattr(_p, "BACKEND_IMPLS", [Fake()])
    monkeypatch.setattr(_p, "_session", lambda parent: object())
    out, _streams = _p.run_backends([], _p.BACKEND_CANARIES)
    return out[0]


def test_backend_resolving_nothing_is_not_healthy(monkeypatch):
    """The bug: resolve() returns [] without raising, so `errors == 0` marked it GREEN.

    A backend that reaches the site and finds no playable stream must not report healthy,
    or a dead resolver keeps a fresh last_success_at and looks identical to a working one.
    """
    r = _health(monkeypatch, VidriftBackend(), lambda req, sess: [])
    assert r.ok is False, "empty resolve must not be reported as healthy"
    assert "DEGRADED" in r.detail
    assert r.status is None


def test_backend_resolving_a_stream_is_healthy(monkeypatch):
    def one(req, sess):
        return [StreamUrl(req.tmdb_id, req.media_type, "vidrift", "https://x/y.m3u8")]
    r = _health(monkeypatch, VidriftBackend(), one)
    assert r.ok is True
    assert "DEGRADED" not in r.detail


def test_backend_that_raises_is_not_healthy(monkeypatch):
    def boom(req, sess):
        raise RuntimeError("network down")
    r = _health(monkeypatch, VidriftBackend(), boom)
    assert r.ok is False
    assert "errors" in r.detail


def test_second_source_considers_fast_portable_backends(monkeypatch):
    """The bug: the backup pass iterated only BrowserBackends, so a fast-HTTP backend
    (vidrift) could never be a second source and non-portable ones were the only others left.
    """
    import probe as _p

    calls = []

    class Fast:                      # e.g. vidrift: plain HTTP, portable
        id = "fast"
        portable = True
        def resolve(self, req, sess):
            calls.append("fast")
            return [StreamUrl(req.tmdb_id, req.media_type, "fast", "https://f/x.m3u8")]

    class Browser:                   # e.g. cinesrc: answers first
        id = "browser"
        portable = True
        def resolve(self, req, sess):
            calls.append("browser")
            return [StreamUrl(req.tmdb_id, req.media_type, "browser", "https://b/x.m3u8")]

    class NonPortable:               # e.g. vixsrc: must never be a cached backup
        id = "np"
        portable = False
        def resolve(self, req, sess):
            calls.append("np")
            return [StreamUrl(req.tmdb_id, req.media_type, "np", "https://n/x.m3u8")]

    monkeypatch.setattr(_p, "BACKEND_IMPLS", [Browser(), Fast(), NonPortable()])
    monkeypatch.setattr(_p, "_p_session_hack", None, raising=False)

    items = [{"tmdbId": 603, "type": "movie"}]
    got = _p.run_warm(items, Browser(), already=set(), browser_budget=0,
                      second_source_budget=5, deadline=None)
    backends = [s.backend for s in got]
    assert "browser" in backends
    assert "fast" in backends, "a fast portable backend must be usable as a second source"
    assert "np" not in backends, "non-portable backends must never be cached as a backup"


def test_slow_backend_is_capped_so_it_cannot_starve_the_budget(monkeypatch):
    """Measured 2026-12-05: one vidlink lookup took 34.9 s vs ~5 s for its others.

    Three such hangs would consume the whole warm window, so a per-backend wall clock must
    cut the wait short and let the next backend (and the next title) proceed.
    """
    import time as _time

    class Hangs:
        id = "hangs"
        portable = True
        def resolve(self, req, sess):
            _time.sleep(5)
            return [StreamUrl(req.tmdb_id, req.media_type, "hangs", "https://h/x.m3u8")]

    class Fast:
        id = "fast"
        portable = True
        def resolve(self, req, sess):
            return [StreamUrl(req.tmdb_id, req.media_type, "fast", "https://f/x.m3u8")]

    t0 = _time.monotonic()
    got = resolve_with_all(ResolveRequest(603), [Hangs(), Fast()], per_backend_timeout_s=0.4)
    elapsed = _time.monotonic() - t0
    assert elapsed < 2.0, f"waited {elapsed:.1f}s for a capped backend"
    # The hanging backend contributed nothing; the fast one answered.
    assert [s.backend for s in got] == ["fast"]


def test_timeout_does_not_change_fast_path_behaviour(monkeypatch):
    class Quick:
        id = "quick"
        portable = True
        def resolve(self, req, sess):
            return [StreamUrl(req.tmdb_id, req.media_type, "quick", "https://q/x.m3u8")]

    got = resolve_with_all(ResolveRequest(603), [Quick()], per_backend_timeout_s=20.0)
    assert [s.backend for s in got] == ["quick"]


# ------------------------------------------------ warm scheduling (Stage A+B fixes)

def _rows():
    return [{"tmdbId": i, "type": "tv"} for i in range(1, 25)] + \
           [{"tmdbId": 100 + i, "type": "movie"} for i in range(1, 45)]


def test_interleave_does_not_let_tv_monopolise_the_budget():
    """The bug: TV-first ordering + 24 series + browser_budget 24 meant movies were never
    reached by the primary pass. Fresh rows measured tv 20 / movie 10 with 44 movies on the
    home rows.
    """
    import probe as _p
    ordered = _p.interleave_tv_movie(_rows())
    first_24 = ordered[:24]
    kinds = [r["type"] for r in first_24]
    assert kinds.count("tv") == 12, f"tv took {kinds.count('tv')}/24 of the primary budget"
    assert kinds.count("movie") == 12, f"movie took {kinds.count('movie')}/24"
    # And every row survives the reorder - nothing is dropped.
    assert len(ordered) == 68


def test_interleave_handles_uneven_counts():
    import probe as _p
    rows = [{"tmdbId": 1, "type": "tv"}, {"tmdbId": 2, "type": "movie"}, {"tmdbId": 3, "type": "movie"}]
    out = _p.interleave_tv_movie(rows)
    assert [r["tmdbId"] for r in out] == [1, 2, 3]
    out2 = _p.interleave_tv_movie([{"tmdbId": 9, "type": "movie"}])
    assert [r["tmdbId"] for r in out2] == [9]


def test_uncovered_titles_are_prioritised_over_covered():
    """B: spending primary budget re-resolving an already-covered title adds nothing to
    `covered`; it only chased a second source. Uncovered must come first.
    """
    import probe as _p
    rows = _rows()
    # Cover every TV title and two movies.
    covered = {("tv", i) for i in range(1, 25)} | {("movie", 101), ("movie", 102)}
    ordered = _p.prioritise_rows(rows, covered)
    first_24 = ordered[:24]
    # All 24 primary slots must go to uncovered titles (the 42 uncovered movies).
    assert all(r["tmdbId"] >= 100 for r in first_24), "a covered title consumed primary budget"
    # Covered titles are still present, just later.
    assert len(ordered) == 68


def test_uncovered_ordering_still_interleaves():
    import probe as _p
    rows = [{"tmdbId": 1, "type": "tv"}, {"tmdbId": 101, "type": "movie"},
            {"tmdbId": 2, "type": "tv"}, {"tmdbId": 102, "type": "movie"}]
    ordered = _p.prioritise_rows(rows, set())
    assert [r["type"] for r in ordered] == ["tv", "movie", "tv", "movie"]


def test_run_warm_actually_applies_the_prioritised_order(monkeypatch):
    """The wiring test. Unit-testing prioritise_rows alone proves nothing if run_warm still
    sorts TV-first - the functions would pass while the bug lived on. This asserts the CALLER
    resolves uncovered titles first, by recording the order resolve was asked for.
    """
    import probe as _p

    order: list = []

    class Bk:
        id = "cinesrc"
        portable = True
        def resolve(self, req, sess):
            order.append((req.media_type, req.tmdb_id))
            return []          # resolve nothing: we only care which titles were attempted

    # Realistic home-row shape: 24 series against 44 movies. Input deliberately TV-first, as the
    # old sort produced. With only 4 movies a 12/12 split is arithmetically impossible, so the
    # distribution has to match reality for this assertion to mean anything.
    items = [{"tmdbId": i, "type": "tv"} for i in range(1, 25)] + \
            [{"tmdbId": 100 + i, "type": "movie"} for i in range(1, 45)]
    monkeypatch.setattr(_p, "BACKEND_TIMEOUT_S", None)
    _p.run_warm(items, Bk(), already=set(), impls=[Bk()],
                browser_budget=24, second_source_budget=0,
                skip_primary=set(), deadline=None)

    first_24 = order[:24]
    tv = sum(1 for t in first_24 if t[0] == "tv")
    mv = sum(1 for t in first_24 if t[0] == "movie")
    assert tv == 12 and mv == 12, f"run_warm did not interleave: tv={tv} movie={mv} in first 24"


def test_covered_title_gets_no_primary_resolve_but_is_still_reachable(monkeypatch):
    """The run_warm level assertion: a covered title must not spend primary budget."""
    import probe as _p

    calls = []

    class Bk:
        id = "cinesrc"
        portable = True
        def resolve(self, req, sess):
            calls.append(req.tmdb_id)
            return [StreamUrl(req.tmdb_id, req.media_type, "cinesrc", f"https://x/{req.tmdb_id}.m3u8")]

    monkeypatch.setattr(_p, "BACKEND_TIMEOUT_S", None)
    items = [{"tmdbId": 111, "type": "movie"}, {"tmdbId": 222, "type": "movie"}]
    # 111 is already covered -> no primary budget; 222 is not.
    got = _p.run_warm(items, Bk(), already=set(), impls=[Bk()],
                      browser_budget=24, second_source_budget=0,
                      skip_primary={("movie", 111)}, deadline=None)
    assert 222 in calls, "uncovered title was not resolved"
    assert 111 not in calls, "covered title wrongly consumed primary budget"


# ------------------------------------------------------------ live smoke

@pytest.mark.skipif(os.environ.get("IVRIIR_LIVE") != "1", reason="set IVRIIR_LIVE=1 to run")
def test_live_vidrift_resolves_a_known_title():
    got = VidriftBackend().resolve(ResolveRequest(603, "movie"), __import__("backends").new_session())
    assert got and got[0].url.startswith("http")


# ------------------------------------------------------------ ladder parsing (P1)

MASTER_4K = """#EXTM3U
#EXT-X-STREAM-INF:BANDWIDTH=12256000,RESOLUTION=3840x2160,NAME="4K"
2160p/playlist.jpg
#EXT-X-STREAM-INF:BANDWIDTH=5692000,RESOLUTION=1920x1080,CODECS="avc1.640028"
1080p/playlist.jpg
#EXT-X-STREAM-INF:BANDWIDTH=2628000,RESOLUTION=1280x720,NAME="720p"
720p/playlist.jpg
"""


def test_parse_master_ladder_reads_every_rung():
    got = _b.parse_master_ladder(MASTER_4K, "https://nebula.example/hls/abc/master.m3u8")
    assert [v["height"] for v in got] == [2160, 1080, 720], "rungs must be best first"
    assert [v["rung"] for v in got] == [2160, 1080, 720]
    assert got[0]["kbps"] == 12256
    assert got[0]["url"] == "https://nebula.example/hls/abc/2160p/playlist.jpg"
    assert got[1]["codecs"] == "avc1.640028"


def test_standard_rung_classifies_cinema_aspect_ratios():
    # A 2.39:1 1080p encode is 1920x800 and a 4K one is 3840x1608: height-only checks
    # misread both, which is what the coverage metric and the contract must not do.
    assert _b.standard_rung(1920, 800) == 1080
    assert _b.standard_rung(3840, 1608) == 2160
    assert _b.standard_rung(2592, 1080) == 1080
    assert _b.standard_rung(1280, 640) == 720
    assert _b.standard_rung(854, 480) == 480


def test_parse_master_ladder_collapses_duplicate_rungs_and_ignores_media_playlists():
    dup = """#EXTM3U
#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1920x1080
a/1080.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
b/1080.m3u8
"""
    got = _b.parse_master_ladder(dup, "https://x/y/master.m3u8")
    assert len(got) == 1 and got[0]["kbps"] == 5000, "same rung+codecs must keep the best bitrate"
    media = "#EXTM3U\n#EXT-X-TARGETDURATION:8\n#EXTINF:8,\nseg0.jpg\n"
    assert _b.parse_master_ladder(media, "https://x/y/v/720p.jpg") == []

def test_parse_master_ladder_resolves_nested_relative_uris():
    body = ('#EXTM3U\n'
            '#EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080\n'
            '720/index.m3u8\n')
    got = _b.parse_master_ladder(body, "https://cdn.example/hls/abc/master.m3u8")
    assert got[0]["url"] == "https://cdn.example/hls/abc/720/index.m3u8"


def test_parse_master_ladder_keeps_audio_only_entries_at_rung_zero():
    # A master can carry an audio-only #EXT-X-STREAM-INF with no RESOLUTION. It must parse to
    # rung 0 (and the engine's contract skips rung 0) rather than throwing or being counted.
    body = ("#EXTM3U\n"
            "#EXT-X-STREAM-INF:BANDWIDTH=128000,CODECS=\"mp4a.40.2\"\n"
            "audio/index.m3u8\n"
            "#EXT-X-STREAM-INF:BANDWIDTH=5692000,RESOLUTION=1920x1080\n"
            "1080p/index.m3u8\n")
    got = _b.parse_master_ladder(body, "https://cdn.example/hls/abc/master.m3u8")
    assert [v["rung"] for v in got] == [1080, 0]
    assert _b.standard_rung(0, 0) == 0