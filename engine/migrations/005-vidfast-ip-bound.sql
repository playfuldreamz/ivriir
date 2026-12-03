-- 005: vidfast is IP-bound too - retire any rows already cached as portable.
--
-- Measured 2026-12-03: a vidfast playlist minted by the CI runner returns 200 from the runner
-- and 403 from a residential client (correct Referer), and a locally minted one returns 403
-- from Cloudflare's egress. The token is bound to the minting IP, exactly like vixsrc.
--
-- The engine now enforces this at ingest (backend id or CDN host), but rows from the short
-- window when vidfast was cached must be retired so clients do not try a dead URL first.

UPDATE stream_cache
SET portable = 0
WHERE backend = 'vidfast'
   OR url LIKE '%goldenkite.top/vd/%'
   OR url LIKE '%stormhive.top/vd/%';

-- Those rows must also stop counting as "resolved" answers for waiting users.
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
