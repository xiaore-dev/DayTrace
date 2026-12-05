import io
import json
import stat
from pathlib import Path

import pytest

from daytrace.service import Collector, open_output

TIMESTAMP = "2026-12-05T02:00:00Z"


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
