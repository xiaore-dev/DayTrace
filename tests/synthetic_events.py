"""Synthetic Stage A records shared by offline replay and session tests."""

import json
import sys
from datetime import UTC, datetime, timedelta

from daytrace.events import SOURCES
from daytrace.processor import replay

A = "04ce7324-7b0f-41da-9d23-16f0941aa71d"
B = "ce931128-743d-42f6-87b5-902eac45ff97"


def utc(ms):
    return (datetime(2026, 12, 5, tzinfo=UTC) + timedelta(milliseconds=ms)).isoformat(
        timespec="milliseconds").replace("+00:00", "Z")


def line(row):
    return json.dumps(row).encode() + b"\n"


class Input:
    def __init__(self, run_id=A):
        self.run_id = run_id
        self.rows = []
        self.add(0, "collector_started")

    def add(self, ms, kind, source=None, **fields):
        source = source or ("window" if kind == "window_cleared" else SOURCES.get(kind, "collector"))
        row = dict(run_id=self.run_id, sequence=len(self.rows) + 1, elapsed_ms=ms, schema_version=1,
                   timestamp=utc(ms), observed_at=utc(ms), event_type=kind, source=source, app="", title="")
        if source == "window" and kind != "source_unavailable":
            row["current"] = True
            if kind in SOURCES or fields.get("state") == "present":
                row.update(app="editor", title="synthetic")
        self.rows.append(row | fields)
        return self.rows[-1]

    def baselines(self):
        for source, value in (("idle", "active"), ("sleep", "awake"), ("screen", "unlocked")):
            self.add(len(self.rows), "source_snapshot", source, state=value)

    def result(self):
        return replay(map(line, self.rows))


def ready(run_id=A, *, window=True):
    data = Input(run_id)
    for source, state in (("idle", "active"), ("screen", "unlocked"), ("sleep", "awake")):
        data.add(0, "source_snapshot", source, state=state)
    if window:
        data.add(0, "initial_window", app="vscode", title="main.py")
    return data


def session_case_input(case):
    data = ready(window=case != "D")
    if case == "A":
        data.add(10000, "idle_started")
        data.add(20000, "screen_locked")
        data.add(30000, "system_suspended")
        data.add(40000, "system_resumed")
        data.add(45000, "screen_unlocked")
        data.add(45000, "idle_ended")
        data.add(48000, "window_activated", app="chrome")
        data.add(60000, "collector_stopped")
    elif case == "B":
        for ms in (60000, 120000):
            data.add(ms, "source_snapshot", "window", state="present", app="vscode", title="main.py")
        data.add(180000, "collector_stopped")
    elif case == "C":
        data.add(10000, "title_changed", app="vscode", title="README.md")
        data.add(20000, "title_changed", app="vscode", title="main.py")
        data.add(30000, "collector_stopped")
    elif case == "D":
        data.add(13544, "initial_window")
        data.add(28549, "source_snapshot", "window", state="present")
        data.add(118628, "source_unavailable", "window")
        data.add(158138, "initial_window")
        data.add(201306, "collector_stopped")
    elif case == "E":
        data.add(30, "collector_stopped")
        second = ready(B)
        second.add(20, "collector_stopped")
        for row in data.rows:
            row["elapsed_ms"] += 100
        for row in second.rows:
            row["elapsed_ms"] += 3
            row["observed_at"] = row["timestamp"] = utc(86400000 + row["elapsed_ms"])
        data.rows.extend(second.rows)
    else:
        raise ValueError("unknown synthetic case")
    return data


def session_case(case):
    return session_case_input(case).result()


if __name__ == "__main__":
    sys.stdout.buffer.writelines(map(line, session_case_input("A").rows))
