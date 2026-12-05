"""Offline four-dimensional state and its activity classification."""

from dataclasses import dataclass, field, replace
from datetime import datetime, timedelta
from enum import StrEnum

from daytrace.events import WINDOW_TTL_SECONDS, Record


class WindowState(StrEnum):
    PRESENT = "present"
    ABSENT = "none"
    UNKNOWN = "unknown"


class Idle(StrEnum):
    ACTIVE = "active"
    IDLE = "idle"
    UNKNOWN = "unknown"


class Screen(StrEnum):
    LOCKED = "locked"
    UNLOCKED = "unlocked"
    UNKNOWN = "unknown"


class Sleep(StrEnum):
    AWAKE = "awake"
    PREPARING = "preparing"
    UNKNOWN = "unknown"


class Activity(StrEnum):
    ACTIVE = "ACTIVE"
    IDLE = "IDLE"
    LOCKED = "LOCKED"
    SUSPENDED = "SUSPENDED"
    UNKNOWN = "UNKNOWN"


@dataclass(frozen=True, slots=True)
class Window:
    state: WindowState = WindowState.UNKNOWN
    app: str = field(default="", repr=False)
    title: str = field(default="", repr=False)
    observed_ms: int | None = None
    expires_ms: int | None = None


@dataclass(frozen=True, slots=True)
class Dimensions:
    window: Window = Window()
    idle: Idle = Idle.UNKNOWN
    screen: Screen = Screen.UNKNOWN
    sleep: Sleep = Sleep.UNKNOWN


def classify(state: Dimensions) -> Activity:
    """Classify a state whose window has already been checked for expiry."""
    if state.sleep == Sleep.PREPARING:
        return Activity.SUSPENDED
    if state.sleep == Sleep.UNKNOWN:
        return Activity.UNKNOWN
    if state.screen == Screen.LOCKED:
        return Activity.LOCKED
    if state.screen == Screen.UNKNOWN:
        return Activity.UNKNOWN
    if state.idle == Idle.IDLE:
        return Activity.IDLE
    if state.idle == Idle.ACTIVE and state.window.state == WindowState.PRESENT:
        return Activity.ACTIVE
    return Activity.UNKNOWN


_TRANSITIONS = {
    "idle_started": Idle.IDLE, "idle_ended": Idle.ACTIVE,
    "screen_locked": Screen.LOCKED, "screen_unlocked": Screen.UNLOCKED,
    "system_suspended": Sleep.PREPARING, "system_resumed": Sleep.AWAKE,
}
_SOURCE_ENUM = {"idle": Idle, "screen": Screen, "sleep": Sleep}


def wall_delta_ms(later: str, earlier: str) -> int:
    return (datetime.fromisoformat(later) - datetime.fromisoformat(earlier)) // timedelta(milliseconds=1)


def apply_observation(state: Dimensions, row: Record) -> Dimensions:
    """Apply a validated source record. Run boundaries are handled by the processor."""
    kind = row.event_type
    if row.source == "window":
        if row.current is False:
            return state
        if kind == "source_unavailable":
            return replace(state, window=Window())
        status = WindowState(row.state or ("none" if kind == "window_cleared" else "present"))
        age_ms = wall_delta_ms(row.observed_at, row.timestamp)
        remaining = WINDOW_TTL_SECONDS * 1000 - age_ms
        if age_ms < 0 or remaining <= 0:
            raise ValueError("invalid window age")
        return replace(state, window=Window(status, row.app, row.title, row.elapsed_ms, row.elapsed_ms + remaining))

    enum = _SOURCE_ENUM[row.source]
    if kind == "source_unavailable":
        return replace(state, **{row.source: enum("unknown")})
    value = enum(row.state) if kind == "source_snapshot" else _TRANSITIONS[kind]
    if kind != "source_snapshot" and getattr(state, row.source) == value:
        return state  # duplicate notification; an explicit source loss is still applied
    # Stage A defines the local observation itself as a window barrier, even if
    # the following explicit window invalidation never reached disk.
    return replace(state, window=Window(), **{row.source: value})
