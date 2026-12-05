import argparse
import asyncio
import io
import json
import stat
from datetime import UTC, datetime
from pathlib import Path

import pytest

from daytrace.service import Collector, idle_timeout_seconds, open_output

TIMESTAMP = "2026-12-05T02:00:00Z"


@pytest.mark.parametrize("value", ["1", "10", "300", "4294967"])
def test_idle_timeout_accepts_whole_seconds(value: str) -> None:
    assert idle_timeout_seconds(value) == int(value)


@pytest.mark.parametrize("value", ["0", "-1", "4294968", "0.5", "invalid"])
def test_idle_timeout_rejects_invalid_values(value: str) -> None:
    with pytest.raises(argparse.ArgumentTypeError):
        idle_timeout_seconds(value)


def test_window_and_concurrent_states_append_to_the_same_file(tmp_path: Path) -> None:
    path = tmp_path / "events.jsonl"
    states = ["idle_started", "screen_locked", "system_suspended", "system_resumed",
              "screen_unlocked", "idle_ended"]
    before = datetime.now(UTC).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    with open_output(path) as output:
        collector = Collector(output)
        assert collector.start()
        collector.record_event(TIMESTAMP, "window_activated", "example", "合成标题")
        for event_type in states:
            collector.record_state(event_type)
    after = datetime.now(UTC).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]
    assert [row["event_type"] for row in rows] == ["collector_started", "source_unavailable", "window_activated", *states]
    for row in rows[3:]:
        assert row["observed_at"] == row["timestamp"]
        assert row["app"] == row["title"] == ""
        assert row["timestamp"].endswith("Z")
        assert len(row["timestamp"].split(".")[1]) == 4  # Three digits followed by Z.
        assert before <= row["timestamp"] <= after


def test_collector_rejects_invalid_events_and_writes_valid_events() -> None:
    output = io.BytesIO()
    collector = Collector(output)

    assert collector.start()
    before = output.getvalue()
    # @method dispatches return values over D-Bus. Inspect the local side effects here.
    collector.record_event(TIMESTAMP, "invalid", "example", "rejected")
    assert output.getvalue() == before
    collector.record_event(TIMESTAMP, "window_activated", "example", "测试标题")
    assert json.loads(output.getvalue().splitlines()[-1])["title"] == "测试标题"


def test_short_write_rolls_back_without_disclosing_title(capsys: pytest.CaptureFixture[str]) -> None:
    class ShortWriter(io.BytesIO):
        def write(self, data: bytes) -> int:
            return super().write(data[:10] if b"private" in data else data)

    output = ShortWriter(b"previous line\n")
    collector = Collector(output)

    assert collector.start()
    before = output.getvalue()
    collector.record_event(TIMESTAMP, "initial_window", "example", "private")
    collector.stop()
    assert collector.failed and output.getvalue() == before
    assert capsys.readouterr().err == "DayTrace could not write the activity file.\n"


def test_output_is_private_and_reopens_in_append_mode(tmp_path: Path) -> None:
    path = tmp_path / "daytrace/events.jsonl"
    with open_output(path) as output:
        output.write(b"first\n")
    with open_output(path) as output:
        output.write(b"second\n")

    assert stat.S_IMODE(path.stat().st_mode) == 0o600
    assert path.read_bytes() == b"first\nsecond\n"


def test_output_rejects_a_public_file_and_a_symlink(tmp_path: Path) -> None:
    path = tmp_path / "events.jsonl"
    path.touch()
    path.chmod(0o644)
    private = tmp_path / "private.jsonl"
    private.touch(mode=0o600)
    link = tmp_path / "link.jsonl"
    link.symlink_to(private)

    for unsafe_path in (path, link):
        with pytest.raises(OSError):
            open_output(unsafe_path)


def test_restarts_and_cutoff_preserve_the_last_accepted_record() -> None:
    from daytrace.events import read_record

    output = io.BytesIO()
    run_ids = set()
    for shutdown in ("crash", "normal"):
        collector = Collector(output)
        assert collector.start()
        collector.record_event(TIMESTAMP, "initial_window", "example", "合成")
        if shutdown == "crash":
            collector.close()
        else:
            collector.stop()
        collector.stop()
        collector.record_state("idle_ended")
        collector.record_event(TIMESTAMP, "title_changed", "test", "late synthetic")
        records = [read_record(line) for line in output.getvalue().splitlines()]
        run = [r for r in records if r.run_id == collector.run_id]
        run_ids.add(collector.run_id)
        assert [r.sequence for r in run] == list(range(1, len(run) + 1))
        assert [r.elapsed_ms for r in run] == sorted(r.elapsed_ms for r in run)
        expected = ["collector_started", "source_unavailable", "initial_window"]
        assert [r.event_type for r in run] == expected + (["collector_stopped"] if shutdown == "normal" else [])
    assert len(run_ids) == 2


@pytest.mark.parametrize("recovery", ["system_resumed", "screen_unlocked", "idle_ended"])
def test_window_after_recovery_needs_fresh_evidence(recovery: str, monkeypatch: pytest.MonkeyPatch) -> None:
    from daytrace import service

    now = "2026-12-05T02:00:00.000Z"
    monkeypatch.setattr(service, "utc_now", lambda: now)
    output = io.BytesIO()
    collector = Collector(output)
    assert collector.start()

    async def observe() -> None:
        nonlocal now
        now = "2026-12-05T02:00:01.000Z"
        collector.record_event(now, "initial_window", "example", "synthetic")
        now = "2026-12-05T02:00:02.000Z"
        collector.record_state(recovery)
        now = "2026-12-05T02:00:03.000Z"
        collector.record_event("2026-12-05T02:00:01.999999Z", "title_changed", "example", "late")
        collector.window_snapshot(now, "none", "", "")
        # The wall clock moves backward after the empty snapshot.
        now = "2026-12-05T02:00:01.500Z"
        collector.window_snapshot(now, "present", "example", "rollback")
        collector.stop()

    asyncio.run(observe())
    rows = [json.loads(line) for line in output.getvalue().splitlines()]
    assert [r["current"] for r in rows if "current" in r] == [True, False, True, False]
    assert rows[3]["event_type"] == recovery and rows[4]["event_type"] == "source_unavailable"
    assert rows[5]["timestamp"].endswith("01.999Z") and rows[5]["observed_at"].endswith("03.000Z")
    assert rows[7]["observed_at"] < rows[6]["observed_at"] and rows[7]["elapsed_ms"] >= rows[6]["elapsed_ms"]


def test_silent_window_expiry_and_fresh_snapshot(monkeypatch: pytest.MonkeyPatch) -> None:
    from daytrace import service

    clock = ["2026-12-05T02:00:00.000Z"]
    monkeypatch.setattr(service, "utc_now", lambda: clock[0])
    monkeypatch.setattr(service, "WINDOW_TTL_SECONDS", 0.01)
    output = io.BytesIO()
    collector = Collector(output)
    assert collector.start()

    async def run() -> None:
        clock[0] = "2026-12-05T02:00:01.000Z"
        collector.window_snapshot(clock[0], "cleared", "", "")
        collector.window_snapshot(clock[0], "collector_stopped", "", "")
        collector.window_snapshot(clock[0], "unknown", "", "synthetic-invalid")
        await asyncio.sleep(0.04)
        clock[0] = "2026-12-05T02:00:02.000Z"
        collector.window_snapshot(clock[0], "present", "editor", "synthetic")
        collector.stop()

    asyncio.run(run())
    rows = [json.loads(line) for line in output.getvalue().splitlines()]
    assert [r["event_type"] for r in rows] == ["collector_started", "source_unavailable", "window_cleared",
                                                "source_unavailable", "source_snapshot", "collector_stopped"]
    assert rows[-2]["current"] and rows[-2]["state"] == "present"


def test_open_rejects_fifo_and_foreign_owner(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    import os

    path = tmp_path / "fifo"
    os.mkfifo(path, 0o600)
    with pytest.raises(OSError):
        open_output(path)
    fake_owner = os.geteuid() + 1
    monkeypatch.setattr(os, "geteuid", lambda: fake_owner)
    with pytest.raises(OSError):
        open_output(tmp_path / "private")


def test_partial_io_error_closes_run_and_reports_failure_once(capsys: pytest.CaptureFixture[str]) -> None:
    from unittest.mock import Mock

    class BrokenFile(io.BytesIO):
        def write(self, data: bytes) -> int:
            if b"synthetic-private" in data:
                super().write(data[:17])
                raise OSError("synthetic-private")
            return super().write(data)

    failed = Mock()
    output = BrokenFile()
    collector = Collector(output, failed)
    assert collector.start()
    before = output.getvalue()
    collector.record_event(TIMESTAMP, "window_activated", "app", "synthetic-private")
    collector.stop()
    failed.assert_called_once_with()
    assert collector.failed and output.getvalue() == before
    assert capsys.readouterr().err == "DayTrace could not write the activity file.\n"
