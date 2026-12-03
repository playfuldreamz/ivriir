-- 003: only serve streams that work from a client's IP.
--
-- Why: vixsrc playlist tokens are bound to the IP that requested them. A URL the runner minted
-- returned 200 from the runner and 403 from every other address (measured: the Worker, home
-- broadband, the Fire TV). Serving those rows told clients "native playback available" and then
-- failed with ERROR_CODE_IO_BAD_HTTP_STATUS before falling back.
--
-- portable = 0 rows are kept as evidence that the title exists (and for a future proxy), but
-- /v1/play and /v1/stream only return portable = 1.

ALTER TABLE stream_cache ADD COLUMN portable INTEGER NOT NULL DEFAULT 1;
UPDATE stream_cache SET portable = 0 WHERE backend = 'vixsrc';

CREATE INDEX IF NOT EXISTS idx_stream_cache_portable
  ON stream_cache(tmdb_id, media_type, season, episode, portable, checked_at DESC);
