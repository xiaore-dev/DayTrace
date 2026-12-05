"""Build half-open activity sessions on each replayed run's elapsed-time axis."""

from bisect import bisect_left, bisect_right
from collections import defaultdict
from dataclasses import dataclass, field, replace
from itertools import pairwise

from daytrace.processor import Diagnostic, Replay, Run
from daytrace.state import Activity


@dataclass(frozen=True, slots=True)
class ActivitySession:
    run_id: str
    start_elapsed_ms: int
    end_elapsed_ms: int
    state: Activity
    app: str | None = field(repr=False)
    title: str | None = field(repr=False)
    quality_flags: frozenset[str]
    start_point_index: int  # into the associated Run.points, including for inferred boundaries

    @property
    def duration_ms(self) -> int:
        return self.end_elapsed_ms - self.start_elapsed_ms


@dataclass(frozen=True, slots=True)
class RunSessions:
    run: Run = field(repr=False)
    sessions: tuple[ActivitySession, ...]

    @property
    def coverage_ms(self) -> int:
        return sum(session.duration_ms for session in self.sessions)


@dataclass(frozen=True, slots=True)
class SessionResult:
    runs: tuple[RunSessions, ...]
    diagnostics: tuple[Diagnostic, ...]

    @property
    def sessions(self) -> tuple[ActivitySession, ...]:
        return tuple(session for batch in self.runs for session in batch.sessions)


def _build_run(run: Run, barriers: set[int]) -> RunSessions:
    if run.cutoff is None or not run.points:
        return RunSessions(run, ())

    if run.started is not None and run.points[0].elapsed_ms != run.started.elapsed_ms:
        raise ValueError("invalid replay start boundary")

    # A gap or a second clock jump may have no distinct StatePoint: the
    # processor coalesces equal dimensions and sticky quality flags.
    for gap in run.gaps:
        barriers.update(ms for ms in (gap.after_ms, gap.before_ms) if ms is not None)

    barriers.update(e.elapsed_ms for e in run.evidence if e.observation_boundary)
    barriers.update(p.elapsed_ms for p in run.points if "window_expired" in p.reasons)
    cuts = sorted(barriers)
    sessions: list[ActivitySession] = []
    for index, point in enumerate(run.points):
        start = point.elapsed_ms
        end = run.points[index + 1].elapsed_ms if index + 1 < len(run.points) else run.cutoff.elapsed_ms
        if not 0 <= start <= end <= run.cutoff.elapsed_ms:
            raise ValueError("invalid replay time bounds")
        if start == end:
            continue
        inside = cuts[bisect_right(cuts, start):bisect_left(cuts, end)]
        for left, right in pairwise((start, *inside, end)):
            previous = sessions[-1] if sessions else None
            if (previous is not None and left not in barriers
                    and previous.end_elapsed_ms == left and previous.state == point.activity
                    and previous.app == point.app and previous.title == point.title
                    and previous.quality_flags == point.quality):
                sessions[-1] = replace(previous, end_elapsed_ms=right)
            else:
                sessions.append(ActivitySession(run.run_id, left, right, point.activity, point.app,
                                                point.title, point.quality, index))
    return RunSessions(run, tuple(sessions))


def build_sessions(replay: Replay) -> SessionResult:
    """Consume a Stage B Replay without opening files or consulting any clock."""
    anomalies: dict[str, set[int]] = defaultdict(set)
    for issue in replay.diagnostics:
        if (issue.run_id is not None and issue.evidence is not None
                and issue.code in {"wall_clock_anomaly", "invalid_window_age"}):
            anomalies[issue.run_id].add(issue.evidence.elapsed_ms)
    runs = tuple(_build_run(run, anomalies[run.run_id]) for run in replay.runs)
    return SessionResult(runs, replay.diagnostics)
