-- 009: Normalize legacy ISO-8601 checked_at values (ingest wrote `2026-12-15T10:00:00.000Z`)
-- to SQLite datetime('now') format (`2026-12-15 10:00:00`) so lexicographic range comparisons
-- (`checked_at >= datetime('now', '-24 hours')`) and idx_*_checked scans are uniform.
-- Retention (30 days) now runs in the Worker scheduled handler (`pruneHistory`), so no data is
-- deleted by this migration itself.
UPDATE probe_history
SET checked_at = substr(replace(checked_at, 'T', ' '), 1, 19)
WHERE checked_at LIKE '%T%';

UPDATE backend_history
SET checked_at = substr(replace(checked_at, 'T', ' '), 1, 19)
WHERE checked_at LIKE '%T%';

UPDATE stream_cache
SET checked_at = substr(replace(checked_at, 'T', ' '), 1, 19)
WHERE checked_at LIKE '%T%';

UPDATE stream_variants
SET checked_at = substr(replace(checked_at, 'T', ' '), 1, 19)
WHERE checked_at LIKE '%T%';

UPDATE title_capability
SET checked_at = substr(replace(checked_at, 'T', ' '), 1, 19)
WHERE checked_at LIKE '%T%';

UPDATE origin_sample
SET checked_at = substr(replace(checked_at, 'T', ' '), 1, 19)
WHERE checked_at LIKE '%T%';

UPDATE intro_cache
SET checked_at = substr(replace(checked_at, 'T', ' '), 1, 19)
WHERE checked_at LIKE '%T%';
