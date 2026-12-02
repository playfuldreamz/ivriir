-- Ivriir engine schema (D1 / SQLite)
CREATE TABLE IF NOT EXISTS probe_history (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  provider_id TEXT NOT NULL,
  level TEXT NOT NULL,             -- 'L0' | 'L1' | 'L2' | 'L3'
  ok INTEGER NOT NULL,            -- 0 | 1
  http_status INTEGER,
  latency_ms INTEGER,
  detail TEXT,
  checked_at TEXT NOT NULL DEFAULT (datetime('now'))
);
CREATE INDEX IF NOT EXISTS idx_probe_history_provider
  ON probe_history(provider_id, id DESC);

CREATE TABLE IF NOT EXISTS provider_state (
  provider_id TEXT PRIMARY KEY,
  state TEXT NOT NULL DEFAULT 'unknown',  -- 'green' | 'yellow' | 'red' | 'unknown'
  score REAL,
  last_success_at TEXT,
  updated_at TEXT NOT NULL DEFAULT (datetime('now'))
);
