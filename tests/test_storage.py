"""Tests for storage abstraction."""

import tempfile
from pathlib import Path

from daytrace.storage import JsonlStorage, SQLiteStorage, DualStorage


def _make_event(run_id: str, sequence: int) -> dict:
    return {
        "run_id": run_id,
        "sequence": sequence,
        "schema_version": 1,
        "timestamp": "2026-12-16T10:00:00.000Z",
        "observed_at": "2026-12-16T10:00:00.500Z",
        "elapsed_ms": 500,
        "source": "window",
        "event_type": "window_activated",
        "app": "code",
        "title": "main.py",
    }


def test_jsonl_storage_writes_events():
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "test.jsonl"
        with open(path, "wb") as f:
            storage = JsonlStorage(f)
            storage.start_run("run-001", "2026-12-16T10:00:00.000Z")
            storage.write_event(_make_event("run-001", 1))
            storage.write_event(_make_event("run-001", 2))
            storage.stop_run("run-001", "2026-12-16T10:01:00.000Z")
        
        content = path.read_text()
        assert "window_activated" in content
        assert content.count("run-001") == 2


def test_sqlite_storage_writes_events():
    with tempfile.TemporaryDirectory() as tmp:
        db_path = Path(tmp) / "test.db"
        
        storage = SQLiteStorage(db_path)
        storage.start_run("run-001", "2026-12-16T10:00:00.000Z")
        storage.write_event(_make_event("run-001", 1))
        storage.write_event(_make_event("run-001", 2))
        storage.stop_run("run-001", "2026-12-16T10:01:00.000Z")
        storage.close()
        
        import sqlite3
        conn = sqlite3.connect(db_path)
        count = conn.execute("SELECT COUNT(*) FROM events").fetchone()[0]
        conn.close()
        
        assert count == 2


def test_dual_storage_writes_to_both():
    with tempfile.TemporaryDirectory() as tmp:
        jsonl_path = Path(tmp) / "test.jsonl"
        db_path = Path(tmp) / "test.db"
        
        with open(jsonl_path, "wb") as f:
            jsonl = JsonlStorage(f)
            sqlite = SQLiteStorage(db_path)
            storage = DualStorage(jsonl, sqlite)
            
            storage.start_run("run-001", "2026-12-16T10:00:00.000Z")
            storage.write_event(_make_event("run-001", 1))
            storage.stop_run("run-001", "2026-12-16T10:01:00.000Z")
            storage.close()
        
        # Check JSONL
        assert "window_activated" in jsonl_path.read_text()
        
        # Check SQLite
        import sqlite3
        conn = sqlite3.connect(db_path)
        count = conn.execute("SELECT COUNT(*) FROM events").fetchone()[0]
        conn.close()
        assert count == 1
