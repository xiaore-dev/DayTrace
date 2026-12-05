"""Read-only replay of DayTrace JSONL. All timeline coordinates are per-run milliseconds."""

import os
import stat
from collections.abc import Iterable
from dataclasses import dataclass, field, replace
from pathlib import Path

from daytrace.events import STATES, ActivityEvent, Record, RecordError, read_record
from daytrace.state import Activity, Dimensions, Window, WindowState, apply_observation, classify, wall_delta_ms

WALL_DRIFT_MS = 1000


@dataclass(frozen=True, slots=True)
class Evidence:
    line: int
    sequence: int
    elapsed_ms: int
    timestamp: str
    observed_at: str
    event_type: str
    source: str
    observation_boundary: bool = False


@dataclass(frozen=True, slots=True)
class Diagnostic:
    line: int
    code: str
    run_id: str | None = None
    sequence: int | None = None
    evidence: Evidence | None = None


@dataclass(frozen=True, slots=True)
class Gap:
    after_ms: int | None
    before_ms: int | None
    reasons: tuple[str, ...]


@dataclass(frozen=True, slots=True)
class StatePoint:
    run_id: str
    elapsed_ms: int
    dimensions: Dimensions
    activity: Activity
    activity_changed: bool
    reasons: tuple[str, ...]
    quality: frozenset[str]

    @property
    def app(self) -> str | None:
        return self.dimensions.window.app if self.activity == Activity.ACTIVE else None

    @property
    def title(self) -> str | None:
        return self.dimensions.window.title if self.activity == Activity.ACTIVE else None


@dataclass(frozen=True, slots=True)
class Run:
    run_id: str
    started: Evidence | None
    cutoff: Evidence | None
    normal_stop: bool
    clock_anomaly: bool
    gaps: tuple[Gap, ...]
    points: tuple[StatePoint, ...]
    evidence: tuple[Evidence, ...]

    @property
    def continuous(self) -> bool:
        """Structural continuity within observed bounds; sources can still be unknown."""
        return self.started is not None and not self.gaps


@dataclass(frozen=True, slots=True)
class Replay:
    runs: tuple[Run, ...]
    diagnostics: tuple[Diagnostic, ...]


@dataclass
class _Journal:
    entries: list[tuple[int, Record | str]] = field(default_factory=list)
    seen: dict[int, Record] = field(default_factory=dict)
    conflicts: set[int] = field(default_factory=set)
    duplicate_lines: set[int] = field(default_factory=set)


def _index(lines: Iterable[bytes | str], diagnostics: list[Diagnostic]) -> dict[str, _Journal]:
    # Look ahead only to identify disputed sequence numbers. Neither pass reorders inputs.
    journals: dict[str, _Journal] = {}
    current = None
    for number, line in enumerate(lines, 1):
        try:
            if not line.endswith(b"\n" if isinstance(line, bytes) else "\n"):
                raise RecordError("incomplete_line")
            row = read_record(line)
            if isinstance(row, ActivityEvent):
                raise RecordError("legacy_record")
        except RecordError as exc:
            diagnostics.append(Diagnostic(number, exc.code, exc.run_id, exc.sequence))
            # An invalid envelope cannot reliably limit damage to the claimed source.
            for run_id in {current, exc.run_id}:
                if run_id in journals:
                    journals[run_id].entries.append((number, exc.code))
            continue

        journal = journals.setdefault(row.run_id, _Journal())
        previous = journal.seen.get(row.sequence)
        if previous == row:
            diagnostics.append(Diagnostic(number, "duplicate", row.run_id, row.sequence))
            journal.duplicate_lines.add(number)
            journal.entries.append((number, row))
            continue
        if previous is not None:
            journal.conflicts.add(row.sequence)
        else:
            journal.seen[row.sequence] = row

        if current != row.run_id and journal.entries:
            journal.entries.append((number, "interleaved_run"))
            diagnostics.append(Diagnostic(number, "interleaved_run", row.run_id, row.sequence))
        current = row.run_id
        journal.entries.append((number, row))
    return journals


class _RunReplay:
    def __init__(self, run_id: str, diagnostics: list[Diagnostic]) -> None:
        self.run_id = run_id
        self.diagnostics = diagnostics
        self.state = Dimensions()
        self.points: list[StatePoint] = []
        self.evidence: list[Evidence] = []
        self.gaps: list[Gap] = []
        self.pending: dict[str, None] = {}
        self.unconfirmed: set[str] = set()
        self.clock_anomaly = False
        self.started: Evidence | None = None
        self.normal_stop = False
        self.closed = False
        self.high_sequence = 0

    def report(self, code: str, evidence: Evidence) -> None:
        self.diagnostics.append(Diagnostic(evidence.line, code, self.run_id, evidence.sequence, evidence))

    def point(self, ms: int, reason: str) -> None:
        flags = set()
        if self.unconfirmed:
            flags.add("data_gap")
        if self.clock_anomaly:
            flags.add("wall_clock_anomaly")
        if self.started is None:
            flags.add("missing_start")
        quality = frozenset(flags)
        activity = classify(self.state)
        public = self.state
        if activity != Activity.ACTIVE and self.state.window.state == WindowState.PRESENT:
            public = replace(self.state, window=replace(self.state.window, app="", title=""))
        reasons = (reason,)
        if self.points:
            last = self.points[-1]
            if last.elapsed_ms == ms:
                self.points.pop()
                reasons = tuple(dict.fromkeys((*last.reasons, reason)))
        if self.points and self.points[-1].dimensions == public and self.points[-1].quality == quality:
            return
        prior = self.points[-1] if self.points else None
        changed = (prior is None or prior.activity != activity
                   or (activity == Activity.ACTIVE and (prior.app, prior.title) != (public.window.app, public.window.title)))
        self.points.append(StatePoint(self.run_id, ms, public, activity, changed, reasons, quality))

    def cut(self, next_ms: int | None) -> None:
        if not self.pending:
            return
        left = self.evidence[-1].elapsed_ms if self.evidence else None
        self.gaps.append(Gap(left, next_ms, tuple(self.pending)))
        self.pending.clear()
        self.state = Dimensions()
        self.unconfirmed = set(STATES)
        if next_ms is not None:
            self.point(left if left is not None else next_ms, "data_gap")

    def apply(self, row: Record, evidence: Evidence) -> None:
        issues: list[str] = []
        ms = row.elapsed_ms
        previous = self.evidence[-1] if self.evidence else None
        if previous is None and row.event_type != "collector_started":
            issues.append("missing_start")
            self.pending["missing_start"] = None
        if row.event_type == "collector_started":
            self.started = evidence
        self.cut(ms)
        deadline = self.state.window.expires_ms
        if deadline is not None and deadline <= ms:
            self.state = replace(self.state, window=Window())
            self.point(deadline, "window_expired")

        if previous is not None:
            wall = wall_delta_ms(row.observed_at, previous.observed_at)
            if wall < 0 or abs(wall - (ms - previous.elapsed_ms)) > WALL_DRIFT_MS:
                issues.append("wall_clock_anomaly")
                self.clock_anomaly = True
                self.point(ms, "wall_clock_anomaly")

        reason = row.event_type
        if row.event_type == "collector_stopped":
            self.normal_stop = self.closed = True
        elif row.source != "collector" and row.current is not False:
            before = self.state
            try:
                self.state = apply_observation(before, row)
                self.unconfirmed.discard(row.source)
            except ValueError:
                # A current sample with an impossible age contradicts the collector contract.
                issues.append("invalid_window_age")
                self.state = replace(before, window=Window())
                self.unconfirmed.add("window")
                reason = "invalid_window_age"
            else:
                if row.on_load or row.event_type == "initial_window":
                    reason = "window_loaded"
                elif row.source == "window" and row.event_type == "source_snapshot":
                    old, new = before.window, self.state.window
                    if (old.state, old.app, old.title) == (new.state, new.app, new.title):
                        reason = "window_refreshed"
                # Same-ms batching can erase a transient loss/reconfirmation from points.
                lost_source = row.event_type == "source_unavailable" and before != self.state
                lost_window = before.window.observed_ms is not None and self.state.window.observed_ms is None
                if lost_source or lost_window or reason == "window_loaded":
                    evidence = replace(evidence, observation_boundary=True)
        elif row.current is False:
            issues.append("noncurrent_window")

        self.point(ms, reason)
        self.evidence.append(evidence)
        for code in issues:
            self.report(code, evidence)

    def finish(self, journal: _Journal) -> Run:
        for line, item in journal.entries:
            if isinstance(item, str):
                if not self.closed:
                    self.pending[item] = None
                continue
            row = item
            evidence = Evidence(line, row.sequence, row.elapsed_ms, row.timestamp, row.observed_at,
                                row.event_type, row.source)
            if self.closed:
                self.report("after_stop", evidence)
                continue
            if line in journal.duplicate_lines:
                continue
            if row.sequence in journal.conflicts:
                self.report("sequence_conflict", evidence)
                self.pending["sequence_conflict"] = None
                self.high_sequence = max(self.high_sequence, row.sequence)
                if row.event_type == "collector_stopped":
                    self.closed = True  # neither trust the disputed stop nor extend past it
                continue
            if row.sequence <= self.high_sequence:
                self.report("sequence_regression", evidence)
                self.pending["sequence_regression"] = None
                continue
            if self.high_sequence and row.sequence > self.high_sequence + 1:
                self.report("sequence_gap", evidence)
                self.pending["sequence_gap"] = None
            self.high_sequence = row.sequence
            if self.evidence and row.elapsed_ms < self.evidence[-1].elapsed_ms:
                self.report("elapsed_regression", evidence)
                self.pending["elapsed_regression"] = None
                continue
            self.apply(row, evidence)

        self.cut(None)
        cutoff = self.evidence[-1] if self.evidence else None
        if not self.evidence:
            self.diagnostics.append(Diagnostic(journal.entries[0][0], "missing_start", self.run_id))
        if not self.normal_stop:
            self.diagnostics.append(Diagnostic(cutoff.line if cutoff else journal.entries[-1][0], "open_run", self.run_id,
                                               cutoff.sequence if cutoff else None, cutoff))
        return Run(self.run_id, self.started, cutoff, self.normal_stop, self.clock_anomaly,
                   tuple(self.gaps), tuple(self.points), tuple(self.evidence))


def replay(lines: Iterable[bytes | str]) -> Replay:
    """Consume physical JSONL lines including their newlines, in original file order."""
    diagnostics: list[Diagnostic] = []
    journals = _index(lines, diagnostics)
    runs = tuple(_RunReplay(run_id, diagnostics).finish(journal) for run_id, journal in journals.items())
    return Replay(runs, tuple(sorted(diagnostics, key=lambda item: item.line)))


def replay_file(path: Path) -> Replay:
    # Avoid blocking on a FIFO. Check the actual opened file, including symlink targets.
    def open_input(name: str, flags: int) -> int:
        return os.open(name, flags | getattr(os, "O_NONBLOCK", 0))

    with open(path, "rb", opener=open_input) as stream:
        if not stat.S_ISREG(os.fstat(stream.fileno()).st_mode):
            raise OSError("replay requires a regular input file")
        return replay(stream)
