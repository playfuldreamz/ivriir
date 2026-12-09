-- 007: quality ladder (P0). Applied to D1 by `pnpm run db:schema` via schema.sql; this file is
-- the readable migration record. Additive only: no existing table changes.

CREATE TABLE IF NOT EXISTS stream_variants (
  tmdb_id INTEGER NOT NULL,
  media_type TEXT NOT NULL,
  season INTEGER NOT NULL DEFAULT 0,
  episode INTEGER NOT NULL DEFAULT 0,
  backend TEXT NOT NULL,
  variant_key TEXT NOT NULL,
  standard_rung INTEGER NOT NULL,
  width INTEGER NOT NULL DEFAULT 0,
  height INTEGER NOT NULL DEFAULT 0,
  kbps INTEGER NOT NULL DEFAULT 0,
  codecs TEXT NOT NULL DEFAULT '',
  variant_url TEXT,
  source_tier TEXT NOT NULL DEFAULT 'measured',
  checked_at TEXT NOT NULL DEFAULT (datetime('now')),
  PRIMARY KEY (tmdb_id, media_type, season, episode, backend, variant_key)
);
CREATE INDEX IF NOT EXISTS idx_stream_variants_lookup
  ON stream_variants(tmdb_id, media_type, season, episode, standard_rung DESC);

CREATE TABLE IF NOT EXISTS origin_sample (
  backend TEXT NOT NULL,
  host TEXT NOT NULL,
  kbps INTEGER NOT NULL DEFAULT 0,
  ttfb_ms INTEGER NOT NULL DEFAULT 0,
  checked_at TEXT NOT NULL DEFAULT (datetime('now')),
  PRIMARY KEY (backend, host)
);