-- Ivriir engine schema (D1 / SQLite)

CREATE TABLE IF NOT EXISTS probe_history (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  provider_id TEXT NOT NULL,
  level TEXT NOT NULL,             -- 'L0' | 'L1' | 'L2' | 'L2+'
  ok INTEGER NOT NULL,            -- 0 | 1
  http_status INTEGER,
  latency_ms INTEGER,
  detail TEXT,
  checked_at TEXT NOT NULL DEFAULT (datetime('now'))
);
CREATE INDEX IF NOT EXISTS idx_probe_history_provider
  ON probe_history(provider_id, id DESC);
-- recomputeStates() filters checked_at over the trailing 24 h for every provider.
-- Without this the query scans the whole table on every call (measured 2026-12-14:
-- 34,639 rows / ~38k rows read per call x 62 calls/day = 2.35M rows_read/day).
CREATE INDEX IF NOT EXISTS idx_probe_history_checked
  ON probe_history(checked_at, provider_id, ok);

CREATE TABLE IF NOT EXISTS provider_state (
  provider_id TEXT PRIMARY KEY,
  state TEXT NOT NULL DEFAULT 'unknown',  -- 'green' | 'yellow' | 'red' | 'unknown'
  score REAL,
  last_success_at TEXT,
  updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);

-- Backends: the real health axis. Most "providers" are frontends over a shared backend,
-- so a backend outage affects every site that fronts it.
CREATE TABLE IF NOT EXISTS backend_history (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  backend_id TEXT NOT NULL,
  level TEXT NOT NULL,
  ok INTEGER NOT NULL,
  http_status INTEGER,
  latency_ms INTEGER,
  detail TEXT,
  checked_at TEXT NOT NULL DEFAULT (datetime('now'))
);
CREATE INDEX IF NOT EXISTS idx_backend_history_backend
  ON backend_history(backend_id, id DESC);
CREATE INDEX IF NOT EXISTS idx_backend_history_checked
  ON backend_history(checked_at, backend_id, ok);

CREATE TABLE IF NOT EXISTS backend_state (
  backend_id TEXT PRIMARY KEY,
  state TEXT NOT NULL DEFAULT 'unknown',
  score REAL,
  last_success_at TEXT,
  updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);

-- Title capability (migration 006): does a backend HAVE the title, independent of where it
-- plays (vixsrc URLs are device-minted/IP-bound, so availability is a catalogue fact).
CREATE TABLE IF NOT EXISTS title_capability (
  tmdb_id INTEGER NOT NULL,
  media_type TEXT NOT NULL,
  backend TEXT NOT NULL,
  available INTEGER NOT NULL DEFAULT 0,
  checked_at TEXT NOT NULL DEFAULT (datetime('now')),
  PRIMARY KEY (tmdb_id, media_type, backend)
);
CREATE INDEX IF NOT EXISTS idx_title_capability_lookup
  ON title_capability(tmdb_id, media_type, checked_at DESC);

-- Stream cache: resolved HLS URLs from the free runner (the Worker cannot fetch these itself;
-- vidrift's origin rejects its TLS fingerprint). Clients play these directly with Media3.
-- Keyed per EPISODE for TV: a live HLS URL serves exactly one episode. Movies use the 0/0
-- sentinel because SQLite treats NULLs as distinct inside a PRIMARY KEY.
-- portable = 0 means the URL only works from the resolver's IP (vixsrc tokens); such rows are
-- recorded but never served to clients.
CREATE TABLE IF NOT EXISTS stream_cache (
  tmdb_id INTEGER NOT NULL,
  media_type TEXT NOT NULL,
  season INTEGER NOT NULL DEFAULT 0,
  episode INTEGER NOT NULL DEFAULT 0,
  backend TEXT NOT NULL,
  url TEXT NOT NULL,
  checked_at TEXT NOT NULL DEFAULT (datetime('now')),
  referer TEXT,
  portable INTEGER NOT NULL DEFAULT 1,
  PRIMARY KEY (tmdb_id, media_type, season, episode, backend)
);
CREATE INDEX IF NOT EXISTS idx_stream_cache_lookup
  ON stream_cache(tmdb_id, media_type, season, episode, checked_at DESC);
-- Titles (and, for TV, exact episodes) users asked for that we had no cached stream for.
CREATE TABLE IF NOT EXISTS stream_requests (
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
CREATE INDEX IF NOT EXISTS idx_stream_requests_pending
  ON stream_requests(resolved_at, requested_at);

-- Stream variants (P0): the real HLS ladder per title/episode/backend, measured by the probe.
-- Why: the client used to discover quality at PLAY time (fetch the master, rank candidates, then
-- re-mint). Storing it turns "guaranteed rung" into a server fact the Detail screen can show
-- before playback.
-- variant_key is deliberately NOT NULL: SQLite treats NULLs as distinct inside a PRIMARY KEY, so a
-- nullable component (kbps/codecs) would make ON CONFLICT never match and duplicate the row on
-- every probe run. Key = "<rung>|<codecs>", e.g. "1080|avc1.640028".
CREATE TABLE IF NOT EXISTS stream_variants (
  tmdb_id INTEGER NOT NULL,
  media_type TEXT NOT NULL,
  season INTEGER NOT NULL DEFAULT 0,
  episode INTEGER NOT NULL DEFAULT 0,
  backend TEXT NOT NULL,
  variant_key TEXT NOT NULL,
  standard_rung INTEGER NOT NULL,        -- 2160/1440/1080/720/480, width-aware
  width INTEGER NOT NULL DEFAULT 0,
  height INTEGER NOT NULL DEFAULT 0,
  kbps INTEGER NOT NULL DEFAULT 0,
  codecs TEXT NOT NULL DEFAULT '',
  variant_url TEXT,                      -- NULL for declared-only rows (no playable URL)
  source_tier TEXT NOT NULL DEFAULT 'measured',  -- 'measured' | 'declared'
  checked_at TEXT NOT NULL DEFAULT (datetime('now')),
  PRIMARY KEY (tmdb_id, media_type, season, episode, backend, variant_key)
);
CREATE INDEX IF NOT EXISTS idx_stream_variants_lookup
  ON stream_variants(tmdb_id, media_type, season, episode, standard_rung DESC);

-- Measured origin throughput per backend host: TTFB plus sustained kbps after it. This answers
-- "is the origin throttled"; the client's own link is measured separately on the device.
CREATE TABLE IF NOT EXISTS origin_sample (
  backend TEXT NOT NULL,
  host TEXT NOT NULL,
  kbps INTEGER NOT NULL DEFAULT 0,
  ttfb_ms INTEGER NOT NULL DEFAULT 0,
  checked_at TEXT NOT NULL DEFAULT (datetime('now')),
  PRIMARY KEY (backend, host)
);

-- Intro/recap/outro timestamps from IntroDB, cached per title/episode. The client fetches this on
-- Player open; IntroDB reads are anonymous but we do not want to hit them per episode replay.
-- payload is normalized JSON: { imdbId, intro, recap, outro, noIntro, noRecap, noOutro, source }.
CREATE TABLE IF NOT EXISTS intro_cache (
  tmdb_id INTEGER NOT NULL,
  media_type TEXT NOT NULL,
  season INTEGER NOT NULL DEFAULT 0,
  episode INTEGER NOT NULL DEFAULT 0,
  payload TEXT NOT NULL,
  checked_at TEXT NOT NULL DEFAULT (datetime('now')),
  PRIMARY KEY (tmdb_id, media_type, season, episode)
);