-- 004: un-resolve requests that were only ever answered by an IP-bound stream.
--
-- Before `portable` existed, a vixsrc URL counted as a resolution. Such rows look resolved in
-- stream_requests while the device would 403, so the runner never retries them and the engine
-- never gets a portable stream. Reset those (and their retry budget) so the queue can resolve
-- them from a backend a client can actually play.
--
-- Idempotent: after this runs, a request only stays resolved when a portable cache row exists.

UPDATE stream_requests
SET resolved_at = NULL,
    attempts = 0
WHERE resolved_at IS NOT NULL
  AND NOT EXISTS (
    SELECT 1
    FROM stream_cache c
    WHERE c.tmdb_id = stream_requests.tmdb_id
      AND c.media_type = stream_requests.media_type
      AND c.season = stream_requests.season
      AND c.episode = stream_requests.episode
      AND c.portable = 1
      AND c.checked_at >= datetime('now', '-12 hours')
  );
