"""SQLite persistence for DayTrace events."""

import sqlite3
from contextlib import contextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import Iterator

SCHEMA_VERSION = 1


@dataclass(frozen=True, slots=True)
class EventRow:
    run_id: str
    sequence: int
    schema_version: int
    timestamp: str
    observed_at: str
    elapsed_ms: int
    source: str
    event_type: str
    app: str
    title: str
    state: str | None
    current: bool | None
    on_load: bool | None


def init_db(path: Path) -> sqlite3.Connection:
    """Create or open the database, ensuring schema exists."""
    path.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(path, isolation_level="IMMEDIATE")
    conn.execute("PRAGMA journal_mode=WAL")
    conn.execute("PRAGMA foreign_keys=ON")
    
    # Create tables
    conn.execute("""
        CREATE TABLE IF NOT EXISTS runs (
            run_id TEXT PRIMARY KEY,
            started_at TEXT NOT NULL,
            stopped_at TEXT,
            normal_stop INTEGER NOT NULL DEFAULT 0
        )
    """)
    
    conn.execute("""
        CREATE TABLE IF NOT EXISTS events (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            run_id TEXT NOT NULL,
            sequence INTEGER NOT NULL,
            schema_version INTEGER NOT NULL DEFAULT 1,
            timestamp TEXT NOT NULL,
            observed_at TEXT NOT NULL,
            elapsed_ms INTEGER NOT NULL,
            source TEXT NOT NULL,
            event_type TEXT NOT NULL,
            app TEXT NOT NULL DEFAULT '',
            title TEXT NOT NULL DEFAULT '',
            state TEXT,
            current INTEGER,
            on_load INTEGER,
            FOREIGN KEY (run_id) REFERENCES runs(run_id),
            UNIQUE (run_id, sequence)
        )
    """)
    
    conn.execute("CREATE INDEX IF NOT EXISTS idx_events_timestamp ON events(timestamp)")
    conn.execute("CREATE INDEX IF NOT EXISTS idx_events_run_id ON events(run_id)")
    conn.execute("CREATE INDEX IF NOT EXISTS idx_events_source ON events(source)")
    conn.execute("CREATE INDEX IF NOT EXISTS idx_events_event_type ON events(event_type)")
    
    conn.execute("""
        CREATE TABLE IF NOT EXISTS schema_meta (
            version INTEGER PRIMARY KEY
        )
    """)
    
    conn.execute(
        "INSERT OR IGNORE INTO schema_meta (version) VALUES (?)",
        (SCHEMA_VERSION,)
    )
    conn.commit()
    return conn


def insert_run(conn: sqlite3.Connection, run_id: str, started_at: str) -> None:
    """Insert a new run record."""
    conn.execute(
        "INSERT INTO runs (run_id, started_at) VALUES (?, ?)",
        (run_id, started_at)
    )
    conn.commit()


def close_run(conn: sqlite3.Connection, run_id: str, stopped_at: str, normal_stop: bool) -> None:
    """Mark a run as stopped."""
    conn.execute(
        "UPDATE runs SET stopped_at = ?, normal_stop = ? WHERE run_id = ?",
        (stopped_at, 1 if normal_stop else 0, run_id)
    )
    conn.commit()


def insert_event(conn: sqlite3.Connection, row: EventRow) -> None:
    """Insert a single event record."""
    conn.execute(
        """INSERT INTO events
           (run_id, sequence, schema_version, timestamp, observed_at, elapsed_ms,
            source, event_type, app, title, state, current, on_load)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        (row.run_id, row.sequence, row.schema_version, row.timestamp, row.observed_at,
         row.elapsed_ms, row.source, row.event_type, row.app, row.title,
         row.state, row.current, row.on_load)
    )
    conn.commit()


def get_run_ids(conn: sqlite3.Connection) -> list[str]:
    """Get all run IDs in chronological order."""
    rows = conn.execute(
        "SELECT run_id FROM runs ORDER BY started_at"
    ).fetchall()
    return [r[0] for r in rows]


def get_events_for_run(conn: sqlite3.Connection, run_id: str) -> list[EventRow]:
    """Get all events for a specific run, ordered by sequence."""
    rows = conn.execute(
        """SELECT run_id, sequence, schema_version, timestamp, observed_at, elapsed_ms,
                  source, event_type, app, title, state, current, on_load
           FROM events WHERE run_id = ? ORDER BY sequence""",
        (run_id,)
    ).fetchall()
    return [_row_to_event(r) for r in rows]


def count_events(conn: sqlite3.Connection) -> int:
    """Count total events in the database."""
    return conn.execute("SELECT COUNT(*) FROM events").fetchone()[0]


def _row_to_event(row: tuple) -> EventRow:
    """Convert a database row to EventRow."""
    return EventRow(
        run_id=row[0],
        sequence=row[1],
        schema_version=row[2],
        timestamp=row[3],
        observed_at=row[4],
        elapsed_ms=row[5],
        source=row[6],
        event_type=row[7],
        app=row[8],
        title=row[9],
        state=row[10],
        current=bool(row[11]) if row[11] is not None else None,
        on_load=bool(row[12]) if row[12] is not None else None,
    )


@contextmanager
def database(path: Path) -> Iterator[sqlite3.Connection]:
    """Context manager for database connections."""
    conn = init_db(path)
    try:
        yield conn
    finally:
        conn.close()
