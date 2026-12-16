"""Migrate existing JSONL records to SQLite."""

import json
from pathlib import Path

from daytrace.database import EventRow, database, insert_event, insert_run, close_run
from daytrace.events import read_record


def migrate_jsonl_to_sqlite(jsonl_path: Path, db_path: Path) -> int:
    """Migrate all records from JSONL to SQLite. Returns count of migrated events."""
    if not jsonl_path.exists():
        return 0
    
    migrated = 0
    current_run: str | None = None
    
    with database(db_path) as conn:
        with open(jsonl_path, "rb") as f:
            for line in f:
                try:
                    record = read_record(line)
                except ValueError:
                    continue  # Skip invalid lines
                
                if hasattr(record, "run_id"):
                    # New format Record
                    run_id = record.run_id
                    
                    # Start new run if needed
                    if run_id != current_run:
                        if record.event_type == "collector_started":
                            insert_run(conn, run_id, record.observed_at)
                        current_run = run_id
                    
                    # Handle run stop
                    if record.event_type == "collector_stopped":
                        close_run(conn, run_id, record.observed_at, True)
                    
                    # Insert event
                    row = EventRow(
                        run_id=record.run_id,
                        sequence=record.sequence,
                        schema_version=record.schema_version,
                        timestamp=record.timestamp,
                        observed_at=record.observed_at,
                        elapsed_ms=record.elapsed_ms,
                        source=record.source,
                        event_type=record.event_type,
                        app=record.app,
                        title=record.title,
                        state=getattr(record, "state", None),
                        current=getattr(record, "current", None),
                        on_load=getattr(record, "on_load", None),
                    )
                    insert_event(conn, row)
                    migrated += 1
                    
                else:
                    # Legacy ActivityEvent - skip or handle separately
                    pass
    
    return migrated
