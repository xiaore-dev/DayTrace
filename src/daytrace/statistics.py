"""Integer elapsed-time totals over independent DayTrace runs."""

from collections import Counter
from dataclasses import dataclass

from daytrace.processor import Diagnostic, Gap
from daytrace.sessions import SessionResult
from daytrace.state import Activity


@dataclass(frozen=True, slots=True)
class ApplicationUsage:
    app: str
    duration_ms: int
    active_share: float
    session_count: int


@dataclass(frozen=True, slots=True)
class ActivitySummary:
    active_ms: int
    idle_ms: int
    locked_ms: int
    suspended_ms: int
    unknown_ms: int
    session_count: int
    run_count: int
    applications: tuple[ApplicationUsage, ...]
    diagnostics: tuple[Diagnostic, ...]
    unbounded_gaps: tuple[tuple[str, Gap], ...]

    @property
    def classified_ms(self) -> int:
        return self.active_ms + self.idle_ms + self.locked_ms + self.suspended_ms

    @property
    def coverage_ms(self) -> int:
        return self.classified_ms + self.unknown_ms

    @property
    def classified_share(self) -> float | None:
        return self.classified_ms / self.coverage_ms if self.coverage_ms else None


def summarize_sessions(result: SessionResult) -> ActivitySummary:
    durations: Counter[Activity] = Counter()
    app_ms: Counter[str] = Counter()
    app_counts: Counter[str] = Counter()
    unbounded = []
    count = 0
    for batch in result.runs:
        for gap in batch.run.gaps:
            if gap.after_ms is None or gap.before_ms is None:
                unbounded.append((batch.run.run_id, gap))
        count += len(batch.sessions)
        for session in batch.sessions:
            durations[session.state] += session.duration_ms
            if session.state == Activity.ACTIVE:
                if session.app is None:
                    raise ValueError("active session missing application")
                app_ms[session.app] += session.duration_ms
                app_counts[session.app] += 1

    active = durations[Activity.ACTIVE]
    applications = tuple(
        ApplicationUsage(app, ms, ms / active, app_counts[app])
        for app, ms in sorted(app_ms.items(), key=lambda item: (-item[1], item[0]))
    )
    return ActivitySummary(active, durations[Activity.IDLE], durations[Activity.LOCKED],
                           durations[Activity.SUSPENDED], durations[Activity.UNKNOWN],
                           count, len(result.runs), applications, result.diagnostics, tuple(unbounded))
