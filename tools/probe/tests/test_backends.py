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

from backends import (  # noqa: E402
    BACKENDS,
    ResolveRequest,
    StreamUrl,
    VidriftBackend,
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


def test_resolve_with_all_tries_backends_in_order():
    first = StubBackend("dead", [])
    second = StubBackend("live", ["https://x/a.m3u8"])
    third = StubBackend("never", ["https://x/b.m3u8"])
    got = resolve_with_all(ResolveRequest(603), [first, second, third])
    assert [s.backend for s in got] == ["live"]
    assert first.called and second.called
    assert not third.called, "must stop at the first backend that resolves"


def test_resolve_with_all_returns_empty_when_all_fail():
    got = resolve_with_all(ResolveRequest(603), [StubBackend("a", []), StubBackend("b", [])])
    assert got == []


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


def test_registry_order_is_vidrift_then_vixsrc():
    assert [b.id for b in BACKENDS] == ["vidrift", "vixsrc"], (
        "vidrift serves the bulk of the catalogue; vixsrc is the coverage fallback"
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


# ------------------------------------------------------------ live smoke

@pytest.mark.skipif(os.environ.get("IVRIIR_LIVE") != "1", reason="set IVRIIR_LIVE=1 to run")
def test_live_vidrift_resolves_a_known_title():
    got = VidriftBackend().resolve(ResolveRequest(603, "movie"), __import__("backends").new_session())
    assert got and got[0].url.startswith("http")
