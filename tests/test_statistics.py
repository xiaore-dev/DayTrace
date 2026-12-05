"""Conservation, denominators and diagnostic retention for Stage C totals."""

import random

import pytest

from daytrace.processor import replay
from daytrace.sessions import build_sessions
from daytrace.state import Activity
from daytrace.statistics import summarize_sessions

from synthetic_events import Input, line, ready, session_case, utc


@pytest.mark.parametrize("case,totals,applications,count", [
    ("A", (22000, 10000, 15000, 10000, 3000), [("chrome", 12000), ("vscode", 10000)], 7),
    ("B", (180000, 0, 0, 0, 0), [("vscode", 180000)], 1),
    ("C", (30000, 0, 0, 0, 0), [("vscode", 30000)], 3),
    ("D", (148173, 0, 0, 0, 53133), [("editor", 148173)], 4),
    ("E", (50, 0, 0, 0, 0), [("vscode", 50)], 2),
])
def test_required_cases(case, totals, applications, count):
    result = build_sessions(session_case(case))
    summary = summarize_sessions(result)
    assert (summary.active_ms, summary.idle_ms, summary.locked_ms,
            summary.suspended_ms, summary.unknown_ms) == totals
    assert [(a.app, a.duration_ms) for a in summary.applications] == applications
    assert summary.coverage_ms == sum(totals) == sum(r.coverage_ms for r in result.runs)
    assert summary.classified_ms == summary.coverage_ms - summary.unknown_ms
    assert summary.classified_share == summary.classified_ms / summary.coverage_ms
    assert sum(a.duration_ms for a in summary.applications) == summary.active_ms
    assert all(a.active_share == a.duration_ms / summary.active_ms for a in summary.applications)
    assert summary.session_count == count and summary.run_count == len(result.runs)
    assert sum(a.session_count for a in summary.applications) == sum(
        s.state == Activity.ACTIVE for s in result.sessions)


@pytest.mark.parametrize("legacy", [False, True])
def test_empty_and_legacy_only(legacy):
    lines = [line(dict(timestamp=utc(0), app="editor", title="private-synthetic", event_type="initial_window"))]
    summary = summarize_sessions(build_sessions(replay(lines if legacy else [])))
    assert summary.coverage_ms == summary.session_count == summary.run_count == 0
    assert summary.classified_share is None and summary.applications == ()
    assert [d.code for d in summary.diagnostics] == (["legacy_record"] if legacy else [])
    assert "private-synthetic" not in repr(summary)


def test_unquantified_gaps_remain_visible_with_zero_coverage():
    data = Input()
    start, = data.rows
    summary = summarize_sessions(build_sessions(replay([line(start), line(start | {"elapsed_ms": 1000})])))
    assert summary.coverage_ms == 0 and summary.run_count == 1 and summary.classified_share is None
    assert summary.unbounded_gaps[0][1].after_ms is summary.unbounded_gaps[0][1].before_ms is None
    assert {"sequence_conflict", "open_run"} <= {d.code for d in summary.diagnostics}


def test_app_ranking_tie_and_return_to_app():
    data = ready(window=False)
    for ms, app in [(0, "z"), (10, "a"), (30, "z")]:
        data.add(ms, "window_activated", app=app)
    data.add(40, "collector_stopped")
    result = build_sessions(data.result())
    assert [s.app for s in result.sessions] == ["z", "a", "z"]
    summary = summarize_sessions(result)
    assert [(a.app, a.duration_ms, a.active_share, a.session_count) for a in summary.applications] == [
        ("a", 20, 0.5, 1), ("z", 20, 0.5, 2)]


def test_positive_coverage_without_active_apps():
    data = Input()
    data.add(9, "collector_stopped")
    summary = summarize_sessions(build_sessions(data.result()))
    assert summary.unknown_ms == summary.coverage_ms == 9
    assert summary.classified_share == 0 and summary.active_ms == 0 and summary.applications == ()


def test_large_integer_ms_remain_exact_despite_wall_clock_disagreement():
    data = Input()
    data.add(0, "system_suspended")
    end = 2**63 + 13
    data.add(1, "collector_stopped")["elapsed_ms"] = end
    summary = summarize_sessions(build_sessions(data.result()))
    assert summary.suspended_ms == summary.coverage_ms == end
    assert type(summary.coverage_ms) is int and summary.classified_share == 1
    assert [d.code for d in summary.diagnostics] == ["wall_clock_anomaly"]


@pytest.mark.parametrize("seed", range(8))
def test_invariants_across_mixed_timelines(seed):
    rng = random.Random(seed)
    data = ready()
    ms = 0
    for _ in range(50):
        ms += rng.choice((0, 1, 50, 100000))
        kind = rng.choice(("idle_started", "idle_ended", "screen_locked", "screen_unlocked",
                           "system_suspended", "system_resumed", "window_activated", "window_cleared"))
        data.add(ms, kind)
    data.add(ms + 20, "collector_stopped")
    raw = list(map(line, data.rows))
    raw.insert(rng.randrange(1, len(raw)), b'invalid\n')
    replayed = replay(raw)
    result = build_sessions(replayed)
    summary = summarize_sessions(result)
    batch, = result.runs
    sessions = batch.sessions
    assert sessions[0].start_elapsed_ms == batch.run.started.elapsed_ms
    assert sessions[-1].end_elapsed_ms == batch.run.cutoff.elapsed_ms
    assert all(a.end_elapsed_ms == b.start_elapsed_ms for a, b in zip(sessions, sessions[1:]))
    assert all(s.duration_ms > 0 for s in sessions)
    assert sum(s.duration_ms for s in sessions) == summary.coverage_ms == batch.coverage_ms == ms + 20
    assert summary.classified_ms + summary.unknown_ms == summary.coverage_ms
    assert sum(a.duration_ms for a in summary.applications) == summary.active_ms
    assert summary == summarize_sessions(build_sessions(replayed))
    assert summary.diagnostics == replayed.diagnostics and "invalid_json" in {d.code for d in summary.diagnostics}
