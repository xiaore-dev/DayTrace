"""Tests for SQLite persistence."""

import tempfile
from pathlib import Path

import pytest

from daytrace.database import (
    EventRow,
    database,
    init_db,
    insert_event,
    insert_run,
    close_run,
    get_run_ids,
    get_events_for_run,
    count_events,
)


def test_init_db_creates_schema():
    with tempfile.TemporaryDirectory() as tmp:
        db_path = Path(tmp) / "test.db"
        conn = init_db(db_path)
        
        # Check tables exist
        tables = conn.execute(
            "SELECT name FROM sqlite_master WHERE type='table'"
        ).fetchall()
        table_names = {t[0] for t in tables}
        assert "runs" in table_names
        assert "events" in table_names
        assert "schema_meta" in table_names
        
        conn.close()


def test_insert_and_retrieve_run():
    with tempfile.TemporaryDirectory() as tmp:
        db_path = Path(tmp) / "test.db"
        
        with database(db_path) as conn:
            insert_run(conn, "run-001", "2026-12-16T10:00:00.000Z")
            
            runs = conn.execute("SELECT run_id, started_at FROM runs").fetchall()
            assert len(runs) == 1
            assert runs[0][0] == "run-001"
            assert runs[0][1] == "2026-12-16T10:00:00.000Z"


def test_close_run():
    with tempfile.TemporaryDirectory() as tmp:
        db_path = Path(tmp) / "test.db"
        
        with database(db_path) as conn:
            insert_run(conn, "run-001", "2026-12-16T10:00:00.000Z")
            close_run(conn, "run-001", "2026-12-16T11:00:00.000Z", True)
            
            row = conn.execute(
                "SELECT stopped_at, normal_stop FROM runs WHERE run_id = ?",
                ("run-001",)
            ).fetchone()
            assert row[0] == "2026-12-16T11:00:00.000Z"
            assert row[1] == 1


def test_insert_and_retrieve_event():
    with tempfile.TemporaryDirectory() as tmp:
        db_path = Path(tmp) / "test.db"
        
        with database(db_path) as conn:
            insert_run(conn, "run-001", "2026-12-16T10:00:00.000Z")
            
            event = EventRow(
                run_id="run-001",
                sequence=1,
                schema_version=1,
                timestamp="2026-12-16T10:00:01.000Z",
                observed_at="2026-12-16T10:00:01.500Z",
                elapsed_ms=1500,
                source="window",
                event_type="window_activated",
                app="code",
                title="main.py",
                state=None,
                current=True,
                on_load=None,
            )
            insert_event(conn, event)
            
            events = get_events_for_run(conn, "run-001")
            assert len(events) == 1
            assert events[0].run_id == "run-001"
            assert events[0].sequence == 1
            assert events[0].app == "code"
            assert events[0].title == "main.py"


def test_count_events():
    with tempfile.TemporaryDirectory() as tmp:
        db_path = Path(tmp) / "test.db"
        
        with database(db_path) as conn:
            insert_run(conn, "run-001", "2026-12-16T10:00:00.000Z")
            
            for i in range(5):
                event = EventRow(
                    run_id="run-001",
                    sequence=i + 1,
                    schema_version=1,
                    timestamp=f"2026-12-16T10:00:0{i}.000Z",
                    observed_at=f"2026-12-16T10:00:0{i}.500Z",
                    elapsed_ms=i * 1000,
                    source="window",
                    event_type="window_activated",
                    app="code",
                    title="main.py",
                    state=None,
                    current=True,
                    on_load=None,
                )
                insert_event(conn, event)
            
            assert count_events(conn) == 5


def test_get_run_ids_ordered():
    with tempfile.TemporaryDirectory() as tmp:
        db_path = Path(tmp) / "test.db"
        
        with database(db_path) as conn:
            insert_run(conn, "run-003", "2026-12-16T12:00:00.000Z")
            insert_run(conn, "run-001", "2026-12-16T10:00:00.000Z")
            insert_run(conn, "run-002", "2026-12-16T11:00:00.000Z")
            
            run_ids = get_run_ids(conn)
            assert run_ids == ["run-001", "run-002", "run-003"]


def test_unique_run_sequence_constraint():
    with tempfile.TemporaryDirectory() as tmp:
        db_path = Path(tmp) / "test.db"
        
        with database(db_path) as conn:
            insert_run(conn, "run-001", "2026-12-16T10:00:00.000Z")
            
            event = EventRow(
                run_id="run-001",
                sequence=1,
                schema_version=1,
                timestamp="2026-12-16T10:00:01.000Z",
                observed_at="2026-12-16T10:00:01.500Z",
                elapsed_ms=1500,
                source="window",
                event_type="window_activated",
                app="code",
                title="main.py",
                state=None,
                current=True,
                on_load=None,
            )
            insert_event(conn, event)
            
            # Try to insert duplicate - should fail
            with pytest.raises(Exception):  # IntegrityError
                insert_event(conn, event)
