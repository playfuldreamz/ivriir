-- 008: covering indexes for the trailing-24h health recomputes.
--
-- Why: recomputeStates() and recomputeBackendStates() filter checked_at over the last 24 h
-- for every provider/backend. The only indexes were (provider_id, id) and (backend_id, id),
-- so both queries scanned the whole history table on every call.
-- Measured 2026-12-14 on D1 `ivriir` (db 4daa207a-9779-459f-a13e-6e4f9ee788a0):
--   probe_history   34,639 rows, 62 calls, 2,348,715 rows_read in d1QueriesAdaptiveGroups
--   backend_history  2,761 rows, 54 calls,   172,362 rows_read
--   = ~96% of the query-insight rows_read; D1 analytics reported 4.16M rows_read for the day
--     against the 5M free-tier daily cap (75% alert earlier that day).
-- The covering indexes turn each call into a range SEARCH over checked_at only.
-- Apply with `pnpm run db:schema` (schema.sql carries the same statements) or:
--   wrangler d1 execute ivriir --remote --file migrations/008-history-checked-index.sql

CREATE INDEX IF NOT EXISTS idx_probe_history_checked
  ON probe_history(checked_at, provider_id, ok);
CREATE INDEX IF NOT EXISTS idx_backend_history_checked
  ON backend_history(checked_at, backend_id, ok);
