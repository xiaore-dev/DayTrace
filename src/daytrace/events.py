"""Activity event validation and JSON Lines encoding."""

import json
import re
from dataclasses import asdict, dataclass
from datetime import datetime

WINDOW_EVENT_TYPES = {"initial_window", "window_activated", "title_changed"}
IDLE_EVENT_TYPES = {"idle_started", "idle_ended"}
LIFECYCLE_EVENT_TYPES = {"screen_locked", "screen_unlocked", "system_suspended", "system_resumed"}
EVENT_TYPES = WINDOW_EVENT_TYPES | IDLE_EVENT_TYPES | LIFECYCLE_EVENT_TYPES
UTC_TIMESTAMP = re.compile(
    r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}"
    r"(?:\.[0-9]{1,6})?(?:Z|\+00:00)"
)


@dataclass(frozen=True, slots=True)
class ActivityEvent:
    timestamp: str
    event_type: str
    app: str
    title: str

    def __post_init__(self) -> None:
        if not UTC_TIMESTAMP.fullmatch(self.timestamp):
            raise ValueError("timestamp must be RFC 3339 UTC")
        try:
            datetime.fromisoformat(self.timestamp)
        except ValueError:
            raise ValueError("timestamp must be a valid date and time") from None
        if self.timestamp.endswith("+00:00"):
            object.__setattr__(self, "timestamp", self.timestamp.removesuffix("+00:00") + "Z")

        if self.event_type not in EVENT_TYPES:
            raise ValueError("unknown activity event type")
        if self.event_type not in WINDOW_EVENT_TYPES:
            if self.app != "" or self.title != "":
                raise ValueError("non-window events must have empty application and title")
            return
        if not self.app.strip() or len(self.app) > 256 or "\0" in self.app:
            raise ValueError("invalid application identifier")
        if len(self.title) > 4096 or "\0" in self.title:
            raise ValueError("invalid window title")

    def json_line(self) -> bytes:
        return (json.dumps(asdict(self), ensure_ascii=False) + "\n").encode("utf-8")
