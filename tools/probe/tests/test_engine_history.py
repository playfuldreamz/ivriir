"""Local SQLite checks for engine history normalization + retention SQL.

Does not touch remote D1. Uses engine/schema.sql and migrations/009-*.sql.
"""
import sqlite3
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
SCHEMA = ROOT / "engine" / "schema.sql"
MIGRATION = ROOT / "engine" / "migrations" / "009-history-normalize-retention.sql"


def _db():
    conn = sqlite3.connect(":memory:")
    conn.executescript(SCHEMA.read_text(encoding="utf-8"))
    return conn


def test_migration_normalizes_iso_checked_at_to_sqlite_format():
    conn = _db()
    conn.execute(
        "INSERT INTO probe_history (provider_id, level, ok, checked_at) VALUES ('p1', 'L2', 1, '2026-12-15T10:00:00.000Z')"
    )
    conn.execute(
        "INSERT INTO backend_history (backend_id, level, ok, checked_at) VALUES ('vidrift', 'L2', 1, '2026-12-15T10:00:00.000Z')"
    )
    conn.execute(
        "INSERT INTO stream_cache (tmdb_id, media_type, backend, url, checked_at) VALUES (603, 'movie', 'vidlink', 'https://x', '2026-12-15T10:00:00.000Z')"
    )
    conn.executescript(MIGRATION.read_text(encoding="utf-8"))
    assert conn.execute("SELECT checked_at FROM probe_history").fetchone()[0] == "2026-12-15 10:00:00"
    assert conn.execute("SELECT checked_at FROM backend_history").fetchone()[0] == "2026-12-15 10:00:00"
    assert conn.execute("SELECT checked_at FROM stream_cache").fetchone()[0] == "2026-12-15 10:00:00"
    # already-normalized rows are untouched
    conn.execute(
        "INSERT INTO probe_history (provider_id, level, ok, checked_at) VALUES ('p2', 'L2', 1, '2026-12-15 11:00:00')"
    )
    conn.executescript(MIGRATION.read_text(encoding="utf-8"))
    assert conn.execute("SELECT checked_at FROM probe_history WHERE provider_id='p2'").fetchone()[0] == "2026-12-15 11:00:00"


def test_mixed_iso_rows_previously_broke_cutoff_comparison():
    """Demonstrate the bug: ISO 'T' sorts after the space-format cutoff on the same date."""
    conn = _db()
    # cutoff for -24h from 2026-12-15 12:00:00 is 2026-12-14 12:00:00
    cutoff = "2026-12-14 12:00:00"
    conn.execute(
        "INSERT INTO probe_history (provider_id, level, ok, checked_at) VALUES ('iso-old', 'L2', 1, '2026-12-14T09:00:00.000Z')"
    )
    conn.execute(
        "INSERT INTO probe_history (provider_id, level, ok, checked_at) VALUES ('sql-old', 'L2', 1, '2026-12-14 09:00:00')"
    )
    bad = conn.execute(
        "SELECT provider_id FROM probe_history WHERE checked_at >= ? ORDER BY provider_id", (cutoff,)
    ).fetchall()
    assert [r[0] for r in bad] == ["iso-old"]  # old ISO row incorrectly included

    conn.executescript(MIGRATION.read_text(encoding="utf-8"))
    fixed = conn.execute(
        "SELECT provider_id FROM probe_history WHERE checked_at >= ? ORDER BY provider_id", (cutoff,)
    ).fetchall()
    assert fixed == []


def test_retention_sql_removes_only_older_than_30_days():
    conn = _db()
    conn.execute(
        "INSERT INTO probe_history (provider_id, level, ok, checked_at) VALUES ('old', 'L2', 1, datetime('now', '-31 days'))"
    )
    conn.execute(
        "INSERT INTO probe_history (provider_id, level, ok, checked_at) VALUES ('recent', 'L2', 1, datetime('now', '-29 days'))"
    )
    conn.execute(
        "INSERT INTO backend_history (backend_id, level, ok, checked_at) VALUES ('oldb', 'L2', 1, datetime('now', '-31 days'))"
    )
    conn.execute("DELETE FROM probe_history WHERE checked_at < datetime('now', '-30 days')")
    conn.execute("DELETE FROM backend_history WHERE checked_at < datetime('now', '-30 days')")
    assert [r[0] for r in conn.execute("SELECT provider_id FROM probe_history")] == ["recent"]
    assert conn.execute("SELECT COUNT(*) FROM backend_history").fetchone()[0] == 0
    assert "HISTORY_RETENTION_DAYS = 30" in (ROOT / "engine" / "src" / "worker.ts").read_text(encoding="utf-8")
