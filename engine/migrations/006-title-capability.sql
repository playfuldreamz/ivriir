-- 006: title capability (does a backend HAVE the title, independent of where it plays).
--
-- Why: vixsrc's stream URLs are IP-bound, so they can never be cached - but "vixsrc carries
-- this title" is a catalogue fact, and the app mints its own token on the device
-- (VixsrcDirect). Without recording that, /v1/coverage reported 67.5% while the TV could
-- actually play ~85% of the same catalogue. This table is the missing signal: availability,
-- not a stream URL.

CREATE TABLE IF NOT EXISTS title_capability (
  tmdb_id INTEGER NOT NULL,
  media_type TEXT NOT NULL,
  backend TEXT NOT NULL,            -- e.g. 'vixsrc' (device-mintable)
  available INTEGER NOT NULL DEFAULT 0,
  checked_at TEXT NOT NULL DEFAULT (datetime('now')),
  PRIMARY KEY (tmdb_id, media_type, backend)
);

CREATE INDEX IF NOT EXISTS idx_title_capability_lookup
  ON title_capability(tmdb_id, media_type, checked_at DESC);
