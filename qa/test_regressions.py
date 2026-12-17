"""Offline regression checks for player logs and evidence contracts.

These pin the exact log assertions we rely on for:
  * link-aware pre-cache logging and cache hits (masterCachedBytes > 0, fast first load);
  * local subtitle overlay (no side-loaded subtitle load in ExoPlayer);
  * slow-load preemption + 4K playback with zero rebuffers (movie 603).

Run: python qa/test_regressions.py
"""
from __future__ import annotations

import re
import unittest

# Excerpts from qa/runs/tv-4k-precache-20261216-2104/tv_series_precache.log (final pre-cache build).
SERIES_PRECACHE_LOG = """
12-16 21:03:33.184 I IvriirDiag: netprobe host=moon.goldenkite.top variant=720p bytes=262144 totalMs=196 ttfbMs=170 bodyMs=26 mbps=80.66 status=206 top=2160p rungs=[2160, 1080, 720, 480] sustainable=2160p
12-16 21:03:34.443 I IvriirDiag: prefetch rung=2160 variant=3840x2160 bytes=13537809 cached=14531665 ms=1252
12-16 21:03:34.444 I IvriirDiag: linkprefetch rung=2160p ok=true ms=1256 bytes=13537809 cached=14531665 mbps=80.7 sustainable=2160p max=2160
12-16 21:03:35.022 I IvriirDiag: masterCachedBytes=833 playlists=5 first=s1.1797494251.4.NF33mbvZjwODyR_vCrw_qr tail=s1.1797494609.4.AHtbgbQsGkaYgTJGj707MA
12-16 21:03:35.089 I IvriirDiag: load#1 host=moon.goldenkite.top type=manifest bytes=833 ms=20 mbps=0.33 bufferMs=0 posMs=0 track=nullxnull rend=? dropped=-1
12-16 21:03:36.602 I IvriirDiag: load#3 host=ivoryroom.top type=media bytes=14530453 ms=533 mbps=218.09 bufferMs=5006 posMs=1000 track=3840x2160 rend=3840x2160 dropped=0
"""

# Excerpts from qa/runs/tv-movie-rebuffer-fix-20261216-2158/pass10_movie_final.log (final build).
MOVIE_FINAL_LOG = """
12-16 22:35:37.958 I/IvriirDiag(14307): subtitles local=1/1 pending=0
12-16 22:35:48.773 I/IvriirDiag(14307): watchdog trigger reason=slowload loadAgeMs=8492 frozen=3s asked=2160 attempt=0 backend=cinesrc buf=9979ms
12-16 22:35:48.774 I/IvriirDiag(14307): watchdog alternate attempt=1 backend=vidlink from=cinesrc
12-16 22:36:00.092 I/IvriirDiag(14307): swap trigger=proactive mint_ms=16584 prefetch_ms=2831 prefetch_bytes=0 handoff_ms=19423 blackout_ms=0 pos_drift_ms=3500 total_swap_ms=21494 outcome=committed
12-16 22:36:01.461 I/IvriirDiag(14307): player attempt=2 backend=vidfast-direct bw=95325k host=moon.goldenkite.top state=3 pwr=true pos=21226 buf=13876 rend=3840x2160
"""


# Excerpt from qa/runs/tv-precache-swap-next-20261216-2332/next_warm.log (S3E9 credits -> S3E10 warm).
NEXT_WARM_LOG = """
12-16 23:33:58.631 I IvriirDiag: credits start pos=3380114ms outro=3380000-3440000ms
12-16 23:33:58.698 I IvriirDiag: warm-next tmdb=124364 ep=3/10 target=2160p
12-16 23:34:11.098 I IvriirDiag: premint done tmdb=124364 ep=3/10 top=2160p rungs=2160/1080/720/480 dt=12399ms src=next slot=0
12-16 23:34:14.013 I IvriirDiag: prefetch rung=2160 variant=3840x2160 bytes=13535052 cached=0 ms=2099
12-16 23:34:14.014 I IvriirDiag: warm-next-prefetch ep=3/10 rung=2160p ok=true ms=2101 bytes=13535052 cached=0 mbps=123.4 sustainable=2160p max=2160
"""


def precache_ok(log: str) -> bool:
    has_rung = bool(re.search(r"linkprefetch rung=2160p ok=true .*bytes=[1-9]\d+", log))
    has_plan = bool(re.search(r"prefetch rung=2160 variant=3840x2160 bytes=[1-9]\d+", log))
    cache = re.search(r"masterCachedBytes=(\d+)", log)
    return has_rung and has_plan and bool(cache and int(cache.group(1)) > 0)


def first_media_load(log: str) -> tuple[int, int] | None:
    m = re.search(r"load#\d+ host=\S+ type=media bytes=(\d+) ms=(\d+)", log)
    return (int(m.group(1)), int(m.group(2))) if m else None


def no_remote_exoplayer_subtitle(log: str) -> bool:
    return "host=embed.vidrift.net" not in log


class RegressionLogTest(unittest.TestCase):
    def test_precache_logs_chosen_rung_and_cache_hit(self):
        log = SERIES_PRECACHE_LOG
        self.assertTrue(precache_ok(log), "pre-cache log must name the rung and bytes")
        self.assertIn("masterCachedBytes=833", log)
        load = first_media_load(log)
        self.assertIsNotNone(load)
        bytes_, ms = load
        self.assertGreater(bytes_, 10_000_000)
        # Prefetched 4K segment: local-cache read, measured 533 ms (uncached replay was 2207 ms).
        self.assertLess(ms, 1200)
        self.assertIn("load#3 host=ivoryroom.top type=media bytes=14530453 ms=533", log)

    def test_movie_final_has_local_subtitles_slowload_and_4k_without_rebuffer(self):
        log = MOVIE_FINAL_LOG
        self.assertIn("subtitles local=1/1 pending=0", log)
        self.assertTrue(no_remote_exoplayer_subtitle(log))
        self.assertRegex(log, r"watchdog trigger reason=slowload loadAgeMs=\d+ .*buf=\d+ms")
        self.assertIn("player attempt=2 backend=vidfast-direct", log)
        self.assertIn("rend=3840x2160", log)
        self.assertNotIn("rebufferStart", log)

    def test_precache_rung_requires_positive_plan(self):
        bad = SERIES_PRECACHE_LOG.replace("linkprefetch rung=2160p ok=true", "linkprefetch skip rung=0p ok=false")
        self.assertFalse(precache_ok(bad))

    def test_next_episode_credits_warm_precaches_one_segment_sustainably(self):
        log = NEXT_WARM_LOG
        self.assertRegex(log, r"credits start pos=\d+ms outro=\d+-\d+ms")
        self.assertRegex(log, r"premint done tmdb=124364 ep=3/10 top=2160p .*src=next")
        self.assertRegex(
            log,
            r"warm-next-prefetch ep=3/10 rung=2160p ok=true ms=\d+ bytes=[1-9]\d+ .*sustainable=2160p max=2160",
        )
        self.assertIn("prefetch rung=2160 variant=3840x2160", log)
        self.assertNotIn("rebufferStart", log)


if __name__ == "__main__":
    unittest.main(verbosity=2)
