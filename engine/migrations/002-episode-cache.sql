-- 002: per-episode stream cache and request queue.
--
-- Why: a resolved HLS URL serves exactly ONE episode. The v1 cache was keyed on
-- (tmdb_id, media_type, backend), so S1E1's URL was handed to every episode of the show —
-- the player then showed the wrong episode. Both tables are rebuilt with the episode in the
-- key; movies keep the 0/0 sentinel (SQLite allows duplicate NULLs inside a PRIMARY KEY, so
-- a nullable key would not enforce uniqueness).
--
-- Apply once: wrangler d1 execute ivriir --remote --file migrations/002-episode-cache.sql
-- Old TV rows are dropped rather than migrated: a "no episode" TV row is exactly the wrong-
-- episode bug, and the runner refills the cache per episode when the client asks.

CREATE TABLE stream_cache_v2 (
  tmdb_id INTEGER NOT NULL,
  media_type TEXT NOT NULL,
  season INTEGER NOT NULL DEFAULT 0,
  episode INTEGER NOT NULL DEFAULT 0,
  backend TEXT NOT NULL,
  url TEXT NOT NULL,
  checked_at TEXT NOT NULL DEFAULT (datetime('now')),
  referer TEXT,
  PRIMARY KEY (tmdb_id, media_type, season, episode, backend)
);

INSERT OR REPLACE INTO stream_cache_v2
  (tmdb_id, media_type, season, episode, backend, url, checked_at, referer)
  SELECT tmdb_id, media_type, 0, 0, backend, url, checked_at, referer
  FROM stream_cache
  WHERE media_type = 'movie';

DROP TABLE stream_cache;
ALTER TABLE stream_cache_v2 RENAME TO stream_cache;
CREATE INDEX IF NOT EXISTS idx_stream_cache_lookup
  ON stream_cache(tmdb_id, media_type, season, episode, checked_at DESC);

CREATE TABLE stream_requests_v2 (
  tmdb_id INTEGER NOT NULL,
  media_type TEXT NOT NULL,
  season INTEGER NOT NULL DEFAULT 0,
  episode INTEGER NOT NULL DEFAULT 0,
  title TEXT,
  requested_at TEXT NOT NULL DEFAULT (datetime('now')),
  attempts INTEGER NOT NULL DEFAULT 0,
  last_attempt_at TEXT,
  resolved_at TEXT,
  PRIMARY KEY (tmdb_id, media_type, season, episode)
);

INSERT OR REPLACE INTO stream_requests_v2
  (tmdb_id, media_type, season, episode, title, requested_at, attempts, last_attempt_at, resolved_at)
  SELECT tmdb_id, media_type, 0, 0, title, requested_at, attempts, last_attempt_at, resolved_at
  FROM stream_requests
  WHERE media_type = 'movie';

DROP TABLE stream_requests;
ALTER TABLE stream_requests_v2 RENAME TO stream_requests;
CREATE INDEX IF NOT EXISTS idx_stream_requests_pending
  ON stream_requests(resolved_at, requested_at);
