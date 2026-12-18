"""The request queue must resolve with every portable backend, not one legacy path.

Regression: `run_queue` used to call `resolve_streams_vidrift(BACKENDS[0])`, so a degraded
vidrift answered "no stream" for every queued title even when cinesrc/vidlink had it.
Measured 2026-12-11: vidrift 0/5 canaries, cinesrc 2/2, vidlink 1/2.
"""

from __future__ import annotations

import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

import probe  # noqa: E402


class StubBackend:
    def __init__(self, backend_id: str, urls=(), portable: bool = True):
        self.id = backend_id
        self.urls = list(urls)
        self.portable = portable
        self.calls = 0

    def resolve(self, req, session):
        self.calls += 1
        return [
            probe.StreamUrl(
                req.tmdb_id,
                req.media_type,
                self.id,
                url,
                season=req.season if req.media_type == "tv" else None,
                episode=req.episode if req.media_type == "tv" else None,
                portable=self.portable,
            )
            for url in self.urls
        ]


def test_queue_falls_through_a_degraded_first_backend():
    broken = StubBackend("vidrift")  # 0/5 canaries on 2026-12-11
    cinesrc = StubBackend("cinesrc", ["https://nebula.example/master.m3u8"])

    got = probe.run_queue(
        [{"tmdbId": 1437511, "type": "movie"}],
        budget_seconds=10,
        impls=[broken, cinesrc],
    )

    assert broken.calls == 1, "the first backend must still be tried"
    assert cinesrc.calls == 1, "a failed first backend must not end the lookup"
    assert [s.backend for s in got] == ["cinesrc"]


def test_queue_never_caches_an_ip_bound_answer():
    vixsrc = StubBackend("vixsrc", ["https://vixsrc.example/play.m3u8"], portable=False)
    cinesrc = StubBackend("cinesrc", ["https://nebula.example/master.m3u8"])

    got = probe.run_queue(
        [{"tmdbId": 603, "type": "movie"}],
        budget_seconds=10,
        impls=[vixsrc, cinesrc],
    )

    assert vixsrc.calls == 0, "non-portable backends are not resolved by the queue"
    assert [s.backend for s in got] == ["cinesrc"]
    assert all(s.portable for s in got)


def test_queue_keeps_the_requested_episode():
    cinesrc = StubBackend("cinesrc", ["https://nebula.example/master.m3u8"])

    got = probe.run_queue(
        [{"tmdbId": 1399, "type": "tv", "season": 2, "episode": 3}],
        budget_seconds=10,
        impls=[cinesrc],
    )

    assert len(got) == 1
    assert (got[0].season, got[0].episode) == (2, 3), "a queue row is one episode"


def test_queue_resolves_season_batch_concurrently_and_preserves_order():
    import threading
    import time

    class SlowBackend:
        def __init__(self):
            self.active = 0
            self.max_active = 0
            self.lock = threading.Lock()

        def resolve(self, req, session):
            with self.lock:
                self.active += 1
                self.max_active = max(self.max_active, self.active)
            time.sleep(0.08)
            with self.lock:
                self.active -= 1
            return [
                probe.StreamUrl(
                    req.tmdb_id,
                    req.media_type,
                    "vidrock",
                    f"https://cdn.example/s1e{req.episode}.m3u8",
                    season=req.season,
                    episode=req.episode,
                )
            ]

    backend = SlowBackend()
    queue = [
        {"tmdbId": 1415, "type": "tv", "season": 1, "episode": ep}
        for ep in (1, 2, 3, 4, 5, 6)
    ]
    got = probe.run_queue(queue, budget_seconds=10, impls=[backend], concurrency=3)
    assert backend.max_active >= 2, "season batch rows must resolve in parallel"
    assert [s.episode for s in got] == [1, 2, 3, 4, 5, 6], "parallel results keep queue order"
    assert all(s.season == 1 and s.portable for s in got)


def test_queue_budget_stops_before_touching_more_titles(monkeypatch):
    ticks = iter(range(0, 10_000, 300))
    monkeypatch.setattr(probe.time, "monotonic", lambda: next(ticks))
    cinesrc = StubBackend("cinesrc", ["https://nebula.example/master.m3u8"])

    got = probe.run_queue(
        [{"tmdbId": 1, "type": "movie"}, {"tmdbId": 2, "type": "movie"}],
        budget_seconds=240,
        impls=[cinesrc],
    )

    assert got == []
    assert cinesrc.calls == 0, "a spent budget must not start another title"


def test_queue_budget_bounds_concurrent_waves():
    import threading
    import time

    class SlowBackend:
        def __init__(self):
            self.calls = 0
            self.lock = threading.Lock()

        def resolve(self, req, session):
            with self.lock:
                self.calls += 1
            time.sleep(0.25)
            return [probe.StreamUrl(req.tmdb_id, req.media_type, "vidrock",
                                    "https://cdn.example/x.m3u8", season=req.season,
                                    episode=req.episode)]

    backend = SlowBackend()
    queue = [{"tmdbId": 1415, "type": "tv", "season": 1, "episode": ep} for ep in range(1, 13)]
    started = time.monotonic()
    got = probe.run_queue(queue, budget_seconds=0.15, impls=[backend], concurrency=3)
    elapsed = time.monotonic() - started
    assert backend.calls <= 3, f"only one wave may start inside the budget, got {backend.calls}"
    assert elapsed < 0.8, f"budget must bound wall clock, took {elapsed:.2f}s"
    assert got == []


def test_pending_ladders_prioritise_cinesrc_stably():
    items = [
        {"backend": "vidlink", "tmdbId": 1},
        {"backend": "vidrock", "tmdbId": 2},
        {"backend": "cinesrc", "tmdbId": 3},
        {"backend": "cinesrc", "tmdbId": 4},
    ]
    got = probe.prioritise_pending_ladders(items)
    assert [x["backend"] for x in got] == ["cinesrc", "cinesrc", "vidlink", "vidrock"]
    assert [x["tmdbId"] for x in got[:2]] == [3, 4], "stable order preserved inside cinesrc group"


def test_queue_loop_once_polls_and_exits(monkeypatch):
    calls = []
    monkeypatch.setattr(
        probe,
        "fetch_queue",
        lambda url, token, limit=20: calls.append((url, token, limit)) or [],
    )
    monkeypatch.setattr(
        probe.time,
        "sleep",
        lambda _s: (_ for _ in ()).throw(AssertionError("--once must not sleep")),
    )

    rc = probe.main(
        [
            "--queue-loop",
            "--once",
            "--ingest-url",
            "https://example.test/v1/ingest",
            "--token",
            "secret",
        ]
    )

    assert rc == 0
    assert calls == [("https://example.test/v1/ingest", "secret", 30)]


def test_queue_loop_once_ingests_with_worker_label(monkeypatch):
    posted = []
    monkeypatch.setattr(
        probe,
        "fetch_queue",
        lambda *_a, **_k: [{"tmdbId": 603, "type": "movie"}],
    )
    monkeypatch.setattr(
        probe,
        "run_queue",
        lambda _q, budget_seconds=120: [
            probe.StreamUrl(
                603,
                "movie",
                "cinesrc",
                "https://cdn.example/master.m3u8",
                "https://cinesrc.st/embed/movie/603",
            )
        ],
    )
    monkeypatch.setattr(
        probe,
        "post_ingest",
        lambda url, token, payload: posted.append((url, token, payload)) or True,
    )
    monkeypatch.setattr(
        probe.time,
        "sleep",
        lambda _s: (_ for _ in ()).throw(AssertionError("--once must not sleep")),
    )

    rc = probe.main(
        [
            "--queue-loop",
            "--once",
            "--ingest-url",
            "https://example.test/v1/ingest",
            "--token",
            "secret",
        ]
    )

    assert rc == 0
    assert len(posted) == 1
    assert posted[0][2]["runner"] == "queue-worker"
    assert posted[0][2]["streams"][0]["url"] == "https://cdn.example/master.m3u8"
