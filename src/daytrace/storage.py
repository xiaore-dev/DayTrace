"""Storage abstraction for DayTrace events."""

import json
import sqlite3
from abc import ABC, abstractmethod
from pathlib import Path
from typing import BinaryIO

from daytrace.database import EventRow, init_db, insert_event, insert_run, close_run


class EventStorage(ABC):
    """Abstract base class for event storage backends."""
    
    @abstractmethod
    def start_run(self, run_id: str, observed_at: str) -> bool:
        """Start a new run. Returns True on success."""
        ...
    
    @abstractmethod
    def stop_run(self, run_id: str, observed_at: str) -> bool:
        """Stop the current run. Returns True on success."""
        ...
    
    @abstractmethod
    def write_event(self, event: dict) -> bool:
        """Write an event. Returns True on success."""
        ...
    
    @abstractmethod
    def close(self) -> None:
        """Close the storage backend."""
        ...


class JsonlStorage(EventStorage):
    """JSONL file storage backend."""
    
    def __init__(self, output: BinaryIO):
        self.output = output
        self.run_id: str | None = None
    
    def start_run(self, run_id: str, observed_at: str) -> bool:
        self.run_id = run_id
        return True
    
    def stop_run(self, run_id: str, observed_at: str) -> bool:
        self.run_id = None
        return True
    
    def write_event(self, event: dict) -> bool:
        try:
            line = (json.dumps(event, ensure_ascii=False) + "\n").encode("utf-8")
            self.output.write(line)
            return True
        except OSError:
            return False
    
    def close(self) -> None:
        self.output.close()


class SQLiteStorage(EventStorage):
    """SQLite storage backend."""
    
    def __init__(self, path: Path):
        self.path = path
        self.conn: sqlite3.Connection | None = None
        self.run_id: str | None = None
    
    def _ensure_conn(self) -> sqlite3.Connection:
        if self.conn is None:
            self.conn = init_db(self.path)
        return self.conn
    
    def start_run(self, run_id: str, observed_at: str) -> bool:
        conn = self._ensure_conn()
        self.run_id = run_id
        try:
            insert_run(conn, run_id, observed_at)
            return True
        except sqlite3.Error:
            return False
    
    def stop_run(self, run_id: str, observed_at: str) -> bool:
        conn = self._ensure_conn()
        try:
            close_run(conn, run_id, observed_at, True)
            return True
        except sqlite3.Error:
            return False
    
    def write_event(self, event: dict) -> bool:
        conn = self._ensure_conn()
        try:
            row = EventRow(
                run_id=event["run_id"],
                sequence=event["sequence"],
                schema_version=event["schema_version"],
                timestamp=event["timestamp"],
                observed_at=event["observed_at"],
                elapsed_ms=event["elapsed_ms"],
                source=event["source"],
                event_type=event["event_type"],
                app=event.get("app", ""),
                title=event.get("title", ""),
                state=event.get("state"),
                current=event.get("current"),
                on_load=event.get("on_load"),
            )
            insert_event(conn, row)
            return True
        except sqlite3.Error:
            return False
    
    def close(self) -> None:
        if self.conn is not None:
            self.conn.close()
            self.conn = None


class DualStorage(EventStorage):
    """Dual storage: writes to both JSONL and SQLite."""
    
    def __init__(self, jsonl: JsonlStorage, sqlite: SQLiteStorage):
        self.jsonl = jsonl
        self.sqlite = sqlite
    
    def start_run(self, run_id: str, observed_at: str) -> bool:
        jsonl_ok = self.jsonl.start_run(run_id, observed_at)
        sqlite_ok = self.sqlite.start_run(run_id, observed_at)
        return jsonl_ok and sqlite_ok
    
    def stop_run(self, run_id: str, observed_at: str) -> bool:
        jsonl_ok = self.jsonl.stop_run(run_id, observed_at)
        sqlite_ok = self.sqlite.stop_run(run_id, observed_at)
        return jsonl_ok and sqlite_ok
    
    def write_event(self, event: dict) -> bool:
        jsonl_ok = self.jsonl.write_event(event)
        sqlite_ok = self.sqlite.write_event(event)
        return jsonl_ok and sqlite_ok
    
    def close(self) -> None:
        self.jsonl.close()
        self.sqlite.close()
