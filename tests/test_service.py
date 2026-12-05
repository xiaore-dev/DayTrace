import argparse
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
        collector.record_event(TIMESTAMP, "window_activated", "example", "合成标题")
        for event_type in states:
            collector.record_state(event_type)
    after = datetime.now(UTC).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()]
    assert [row["event_type"] for row in rows] == ["window_activated", *states]
    for row in rows[1:]:
        assert set(row) == {"timestamp", "event_type", "app", "title"}
        assert row["app"] == row["title"] == ""
        assert row["timestamp"].endswith("Z")
        assert len(row["timestamp"].split(".")[1]) == 4  # Three digits followed by Z.
        assert before <= row["timestamp"] <= after


def test_collector_rejects_invalid_events_and_writes_valid_events() -> None:
    output = io.BytesIO()
    collector = Collector(output)

    # @method dispatches return values over D-Bus. Inspect the local side effects here.
    collector.record_event(TIMESTAMP, "invalid", "example", "rejected")
    assert output.getvalue() == b""
    collector.record_event(TIMESTAMP, "window_activated", "example", "测试标题")
    assert json.loads(output.getvalue())["title"] == "测试标题"


def test_short_write_rolls_back_without_disclosing_title(capsys: pytest.CaptureFixture[str]) -> None:
    class ShortWriter(io.BytesIO):
        def write(self, data: bytes) -> int:
            return super().write(data[:10])

    output = ShortWriter(b"previous line\n")
    collector = Collector(output)

    collector.record_event(TIMESTAMP, "initial_window", "example", "private")
    assert output.getvalue() == b"previous line\n"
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
