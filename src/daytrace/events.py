"""Validation for window IPC, legacy activity and the versioned JSONL contract."""

import json
import re
from dataclasses import asdict, dataclass
from datetime import datetime
from uuid import UUID

WINDOW_TTL_SECONDS = 90
WINDOW_EVENT_TYPES = {"initial_window", "window_activated", "title_changed"}
IDLE_EVENT_TYPES = {"idle_started", "idle_ended"}
LIFECYCLE_EVENT_TYPES = {"screen_locked", "screen_unlocked", "system_suspended", "system_resumed"}
EVENT_TYPES = WINDOW_EVENT_TYPES | IDLE_EVENT_TYPES | LIFECYCLE_EVENT_TYPES
SOURCES = {
    **dict.fromkeys(WINDOW_EVENT_TYPES, "window"),
    **dict.fromkeys(IDLE_EVENT_TYPES, "idle"),
    "screen_locked": "screen", "screen_unlocked": "screen",
    "system_suspended": "sleep", "system_resumed": "sleep",
}
STATES = {
    "window": {"present", "none", "unknown"}, "idle": {"active", "idle"},
    "screen": {"locked", "unlocked"}, "sleep": {"preparing", "awake"},
}
UTC_TIMESTAMP = re.compile(
    r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}"
    r"(?:\.[0-9]{1,6})?(?:Z|\+00:00)"
)


def utc_millis(value: str) -> str:
    if not isinstance(value, str) or not UTC_TIMESTAMP.fullmatch(value):
        raise ValueError("invalid UTC timestamp")
    try:
        return datetime.fromisoformat(value).isoformat(timespec="milliseconds").replace("+00:00", "Z")
    except ValueError:
        raise ValueError("invalid UTC timestamp") from None


def _metadata(app: str, title: str, window: bool) -> None:
    if not isinstance(app, str) or not isinstance(title, str):
        raise ValueError("invalid window metadata")
    if window:
        if not app.strip() or len(app) > 256 or "\0" in app or len(title) > 4096 or "\0" in title:
            raise ValueError("invalid window metadata")
        # Reject unpaired surrogate code points even in escaped JSON input.
        try:
            (app + title).encode("utf-8")
        except UnicodeError:
            raise ValueError("invalid window metadata") from None
    elif app or title:
        raise ValueError("unexpected window metadata")


@dataclass(frozen=True, slots=True)
class ActivityEvent:
    """Four-field legacy data. Run, order and observation boundaries are unknown."""

    timestamp: str
    event_type: str
    app: str
    title: str

    def __post_init__(self) -> None:
        utc_millis(self.timestamp)
        if self.timestamp.endswith("+00:00"):
            object.__setattr__(self, "timestamp", self.timestamp.removesuffix("+00:00") + "Z")
        if self.event_type not in EVENT_TYPES:
            raise ValueError("unknown activity event type")
        _metadata(self.app, self.title, self.event_type in WINDOW_EVENT_TYPES)

    def json_line(self) -> bytes:
        return (json.dumps(asdict(self), ensure_ascii=False) + "\n").encode("utf-8")


@dataclass(frozen=True, slots=True)
class Record:
    timestamp: str
    event_type: str
    app: str
    title: str
    schema_version: int
    run_id: str
    sequence: int
    observed_at: str
    elapsed_ms: int
    source: str
    state: str | None = None
    current: bool | None = None  # Only for timestamped KWin observations.
    on_load: bool | None = None  # Load with no identifiable window.

    def __post_init__(self) -> None:
        if (type(self.schema_version) is not int or self.schema_version != 1
                or type(self.sequence) is not int or self.sequence < 1
                or type(self.elapsed_ms) is not int or self.elapsed_ms < 0
                or (self.sequence == 1) != (self.event_type == "collector_started")):
            raise ValueError("invalid record envelope")
        if (not isinstance(self.run_id, str) or str(UUID(self.run_id)) != self.run_id
                or utc_millis(self.observed_at) != self.observed_at or utc_millis(self.timestamp) != self.timestamp):
            raise ValueError("invalid record envelope")
        kind = self.event_type
        if kind in SOURCES:
            valid = self.source == SOURCES[kind]
        elif kind in {"collector_started", "collector_stopped"}:
            valid = self.source == "collector"
        elif kind == "source_snapshot":
            valid = self.state in STATES.get(self.source, set())
        elif kind == "source_unavailable":
            valid = self.source in STATES
        else:
            valid = kind == "window_cleared" and self.source == "window"
        sample = self.source == "window" and kind != "source_unavailable"
        if self.on_load is not None and not (
            self.on_load is True and kind == "source_snapshot" and self.source == "window"
            and self.state in {"none", "unknown"}
        ):
            raise ValueError("invalid load marker")
        if (not valid or (kind != "source_snapshot" and self.state is not None)
                or (sample and type(self.current) is not bool) or (not sample and self.current is not None)
                or (not sample and self.timestamp != self.observed_at)):
            raise ValueError("invalid record payload")
        _metadata(self.app, self.title, kind in WINDOW_EVENT_TYPES or self.state == "present")

    def json_line(self) -> bytes:
        fields = {k: v for k, v in asdict(self).items() if v is not None}
        return (json.dumps(fields, ensure_ascii=False) + "\n").encode("utf-8")


def _unique_fields(pairs: list[tuple[str, object]]) -> dict[str, object]:
    fields = dict(pairs)
    if len(fields) != len(pairs):
        raise ValueError("duplicate record field")
    return fields


class RecordError(ValueError):
    """Safe diagnostic context; never include arbitrary fields from the input."""

    def __init__(self, code: str, fields: dict | None = None) -> None:
        super().__init__("invalid DayTrace record")
        self.code = code
        fields = fields or {}
        candidate = fields.get("run_id")
        self.run_id: str | None = None
        if isinstance(candidate, str) and len(candidate) == 36:
            try:
                if str(UUID(candidate)) == candidate:
                    self.run_id = candidate
            except ValueError:
                pass
        seq = fields.get("sequence")
        self.sequence = seq if type(seq) is int and seq > 0 else None


def read_record(line: bytes | str) -> ActivityEvent | Record:
    """Decode one line. A legacy ActivityEvent carries no run/observation metadata."""
    try:
        if isinstance(line, bytes):
            line = line.decode("utf-8")
        fields = json.loads(line, object_pairs_hook=_unique_fields)
    except (ValueError, TypeError, RecursionError):
        raise RecordError("invalid_json") from None
    if not isinstance(fields, dict):
        raise RecordError("invalid_fields")
    try:
        if "schema_version" not in fields:
            return ActivityEvent(**fields)
        if type(fields["schema_version"]) is int and fields["schema_version"] != 1:
            raise RecordError("unknown_schema", fields)
        if any(value is None for value in fields.values()):
            raise ValueError
        return Record(**fields)
    except RecordError:
        raise
    except (ValueError, TypeError, RecursionError):
        kind = fields.get("event_type")
        controls = {"collector_started", "collector_stopped", "source_snapshot", "source_unavailable", "window_cleared"}
        code = "unknown_event" if isinstance(kind, str) and kind not in EVENT_TYPES | controls else "invalid_fields"
        raise RecordError(code, fields) from None
