import json
from dataclasses import replace

import pytest

from daytrace.events import ActivityEvent

EVENT = ActivityEvent("2026-12-05T02:00:00.123Z", "initial_window", "example", '标题\n"B"')


def test_event_is_one_utf8_json_line() -> None:
    line = EVENT.json_line()

    assert line.count(b"\n") == 1
    assert "标题".encode() in line
    assert json.loads(line) == {
        "timestamp": EVENT.timestamp,
        "event_type": EVENT.event_type,
        "app": EVENT.app,
        "title": EVENT.title,
    }


def test_normalize_zero_offset_and_allow_empty_title() -> None:
    event = ActivityEvent("2026-12-05T02:00:00+00:00", "title_changed", "example", "")

    assert event.timestamp == "2026-12-05T02:00:00Z"
    assert event.title == ""


@pytest.mark.parametrize("changes", [
    {"timestamp": "2026-12-05T10:00:00+08:00"},
    {"timestamp": "2026-12-05T02:00:00"},
    {"timestamp": "2026-12-05 02:00:00Z"},
    {"timestamp": "2026-02-30T02:00:00Z"},
    {"event_type": "window_added"},
    {"app": "  "},
    {"app": "a" * 257},
    {"app": "a\0b"},
    {"title": "a" * 4097},
    {"title": "a\0b"},
    {"event_type": "idle_started", "title": ""},
    {"event_type": "idle_ended", "app": ""},
])
def test_invalid_event(changes: dict[str, str]) -> None:
    with pytest.raises(ValueError):
        replace(EVENT, **changes)


@pytest.mark.parametrize("event_type", ["screen_locked", "screen_unlocked", "system_suspended", "system_resumed"])
@pytest.mark.parametrize(("app", "title"), [("example", ""), ("", "合成标题")])
def test_lifecycle_events_reject_window_metadata(event_type: str, app: str, title: str) -> None:
    with pytest.raises(ValueError):
        ActivityEvent(EVENT.timestamp, event_type, app, title)


def test_read_mixed_generations_without_inventing_history() -> None:
    from daytrace.events import Record, read_record

    new = Record("2026-12-05T02:00:00.000Z", "source_snapshot", "", "", 1,
                 "7cd13e26-6ce9-42c1-beb2-7a8551032801", 3, "2026-12-05T02:00:00.000Z", 17,
                 "screen", "locked")
    old, snapshot = map(read_record, (EVENT.json_line() + new.json_line()).splitlines())
    assert old == EVENT and not hasattr(old, "run_id") and not hasattr(old, "observed_at")
    assert snapshot == new


@pytest.mark.parametrize("changes", [
    {"schema_version": 2}, {"sequence": True}, {"run_id": "bad"}, {"elapsed_ms": -1},
    {"observed_at": "2026-12-05T02:00:00Z"}, {"source": "window"}, {"title": "synthetic"},
    {"state": "awake"}, {"extra": "synthetic"}, {"state": None}, {"current": False},
])
def test_invalid_versioned_record_has_fixed_diagnostic(changes: dict) -> None:
    from daytrace.events import read_record

    row = dict(timestamp=EVENT.timestamp, event_type="source_snapshot", app="", title="",
               schema_version=1, run_id="7cd13e26-6ce9-42c1-beb2-7a8551032801", sequence=2,
               observed_at=EVENT.timestamp, elapsed_ms=4, source="screen", state="locked")
    row.update(changes)
    with pytest.raises(ValueError, match="^invalid DayTrace record$"):
        read_record(json.dumps(row))


@pytest.mark.parametrize("line", [b'{"title":"synthetic"', EVENT.json_line().replace(b'"app":', b'"app":"second","app":'), b"[]", b"null", b"\xff"])
def test_invalid_legacy_and_partial_lines_have_fixed_diagnostic(line: bytes) -> None:
    from daytrace.events import read_record

    with pytest.raises(ValueError, match="^invalid DayTrace record$"):
        read_record(line)
