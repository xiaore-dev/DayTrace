"""Stage C bounds and provenance through the actual Stage B replay entry point."""

from copy import deepcopy
from dataclasses import FrozenInstanceError

import pytest

from daytrace.processor import replay
from daytrace.sessions import build_sessions
from daytrace.state import Activity

from synthetic_events import Input, line, ready, session_case, utc


def intervals(result):
    return [(s.start_elapsed_ms, s.end_elapsed_ms, s.state.value) for s in result.sessions]


def test_case_a_overlap_priority_and_empty_attribution():
    result = build_sessions(session_case("A"))
    assert intervals(result) == [
        (0, 10000, "ACTIVE"), (10000, 20000, "IDLE"), (20000, 30000, "LOCKED"),
        (30000, 40000, "SUSPENDED"), (40000, 45000, "LOCKED"), (45000, 48000, "UNKNOWN"),
        (48000, 60000, "ACTIVE"),
    ]
    assert all(s.app is None and s.title is None for s in result.sessions[1:-1])


def test_case_b_same_attribution_refreshes_merge():
    result = build_sessions(session_case("B"))
    session, = result.sessions
    assert (session.duration_ms, session.app, session.title) == (180000, "vscode", "main.py")
    run = result.runs[0].run
    assert run.points[session.start_point_index].elapsed_ms == 0
    assert run.cutoff.elapsed_ms == session.end_elapsed_ms
    assert len(run.evidence) > 1


def test_case_c_title_return_preserved():
    result = build_sessions(session_case("C"))
    assert [s.title for s in result.sessions] == ["main.py", "README.md", "main.py"]
    assert [s.duration_ms for s in result.sessions] == [10000] * 3


def test_case_d_logical_expiry_precedes_delayed_notification():
    result = build_sessions(session_case("D"))
    assert intervals(result) == [(0, 13544, "UNKNOWN"), (13544, 118549, "ACTIVE"),
                                 (118549, 158138, "UNKNOWN"), (158138, 201306, "ACTIVE")]
    batch, = result.runs
    unknown = batch.sessions[2]
    assert "window_expired" in batch.run.points[unknown.start_point_index].reasons
    assert 118549 not in {e.elapsed_ms for e in batch.run.evidence}


def test_case_e_two_runs_same_attribution():
    result = build_sessions(session_case("E"))
    assert intervals(result) == [(100, 130, "ACTIVE"), (3, 23, "ACTIVE")]
    assert [r.coverage_ms for r in result.runs] == [30, 20]
    assert len({s.run_id for s in result.sessions}) == 2


def test_sample_age_adjusted_by_processor():
    data = ready(window=False)
    data.add(2000, "window_activated", timestamp=utc(1000))
    data.add(91500, "collector_stopped")
    assert intervals(build_sessions(data.result())) == [
        (0, 2000, "UNKNOWN"), (2000, 91000, "ACTIVE"), (91000, 91500, "UNKNOWN")]


@pytest.mark.parametrize("stop", [True, False])
def test_single_state_point_ends_at_last_reliable_evidence(stop):
    data = ready()
    if stop:
        data.add(17, "collector_stopped")
    else:
        data.add(17, "window_activated", current=False)
    result = build_sessions(data.result())
    assert intervals(result) == [(0, 17, "ACTIVE")]
    assert result.runs[0].run.normal_stop is stop
    assert ("open_run" in {d.code for d in result.diagnostics}) is not stop


def test_no_window_and_empty_foreground():
    data = ready(window=False)
    data.add(2, "window_cleared")
    data.add(3, "source_snapshot", "window", state="unknown")
    data.add(10, "collector_stopped")
    assert intervals(build_sessions(data.result())) == [(0, 10, "UNKNOWN")]


def test_same_ms_final_attribution_and_immediate_stop():
    data = ready()
    data.add(0, "window_activated", app="browser")
    data.add(0, "collector_stopped")
    assert build_sessions(data.result()).sessions == ()
    data.rows[-1]["elapsed_ms"] = 1
    result = build_sessions(data.result())
    assert len(result.sessions) == 1 and result.sessions[0].app == "browser"


def test_gap_bounds_split_even_when_quality_already_unknown():
    data = Input()
    for ms in [2, 4, 6, 8]:
        data.add(ms, "source_unavailable", "window")
    data.add(10, "collector_stopped")
    del data.rows[3], data.rows[1]  # reliable bounds [0,4] and [4,8]
    result = build_sessions(data.result())
    assert intervals(result) == [(0, 4, "UNKNOWN"), (4, 8, "UNKNOWN"), (8, 10, "UNKNOWN")]
    assert all("data_gap" in s.quality_flags for s in result.sessions)
    assert [(g.after_ms, g.before_ms) for g in result.runs[0].run.gaps] == [(0, 4), (4, 8)]


def test_unknown_prefix_and_tail_have_no_fabricated_duration():
    data = Input()
    data.add(30, "screen_locked")
    data.add(45, "system_resumed")
    result = build_sessions(replay([*map(line, data.rows[1:]), b'{"title":"private-synthetic']))
    assert intervals(result) == [(30, 45, "UNKNOWN")]
    assert [(g.after_ms, g.before_ms) for g in result.runs[0].run.gaps] == [(None, 30), (45, None)]
    assert {"missing_start", "incomplete_line", "open_run"} <= {d.code for d in result.diagnostics}
    assert "private-synthetic" not in repr(result.diagnostics)


def test_conflict_and_sequence_disorder_do_not_bridge_or_extend_coverage():
    data = ready()
    source = data.add(10, "window_activated", title="synthetic-private")
    data.add(20, "system_suspended")
    data.add(30, "collector_stopped")
    rows = data.rows[:6] + [source | {"title": "different"}] + data.rows[6:]
    result = build_sessions(replay(map(line, rows)))
    assert intervals(result) == [(0, 20, "UNKNOWN"), (20, 30, "SUSPENDED")]
    assert all("synthetic-private" not in repr(d) for d in result.diagnostics)
    rows = data.rows[:5] + [data.rows[6], source, data.rows[7]]
    result = build_sessions(replay(map(line, rows)))
    assert {d.code for d in result.diagnostics} >= {"sequence_gap", "sequence_regression"}
    assert intervals(result) == [(0, 20, "UNKNOWN"), (20, 30, "UNKNOWN")]


def test_elapsed_regression_and_after_stop():
    data = ready()
    data.add(12, "idle_started")
    data.add(5, "screen_locked")
    data.add(16, "collector_stopped")
    data.add(80, "system_suspended")
    result = build_sessions(data.result())
    assert intervals(result) == [(0, 12, "ACTIVE"), (12, 16, "UNKNOWN")]
    assert {d.code for d in result.diagnostics} == {"elapsed_regression", "after_stop"}


def test_repeated_clock_anomalies_are_barriers_after_quality_becomes_sticky():
    data = ready(window=False)
    data.add(10, "source_unavailable", "window", observed_at=utc(-5), timestamp=utc(-5))
    data.add(20, "source_unavailable", "window", observed_at=utc(-6), timestamp=utc(-6))
    data.add(30, "collector_stopped")
    result = build_sessions(data.result())
    assert intervals(result) == [(0, 10, "UNKNOWN"), (10, 20, "UNKNOWN"), (20, 30, "UNKNOWN")]
    assert "wall_clock_anomaly" not in result.sessions[0].quality_flags
    assert all("wall_clock_anomaly" in s.quality_flags for s in result.sessions[1:])
    assert result.runs[0].run.clock_anomaly


def test_source_loss_and_confirmation_in_same_tick_preserve_continuity_break():
    data = ready(window=False)
    data.add(5, "source_unavailable", "screen")
    data.add(5, "source_snapshot", "screen", state="unlocked")
    data.add(10, "collector_stopped")
    result = build_sessions(data.result())
    assert 5 not in [p.elapsed_ms for p in result.runs[0].run.points]
    assert intervals(result) == [(0, 5, "UNKNOWN"), (5, 10, "UNKNOWN")]


def test_reloading_same_title_starts_new_observation():
    data = ready()
    data.add(20, "initial_window", app="vscode", title="main.py")
    data.add(30, "collector_stopped")
    result = build_sessions(data.result())
    assert intervals(result) == [(0, 20, "ACTIVE"), (20, 30, "ACTIVE")]


def test_deterministic_immutable_and_preserves_replay():
    replayed = session_case("D")
    snapshot = deepcopy(replayed)
    result = build_sessions(replayed)
    assert result == build_sessions(replayed) and snapshot == replayed
    with pytest.raises(FrozenInstanceError):
        result.sessions[0].state = Activity.ACTIVE
    assert result.runs[0].run is replayed.runs[0]


def test_same_ms_idle_and_resume_require_distinct_window_observations():
    data = ready()
    data.add(10, "idle_started")
    data.add(10, "idle_ended")
    data.add(10, "window_activated", app="vscode", title="main.py")
    data.add(15, "collector_stopped")
    result = build_sessions(data.result())
    assert intervals(result) == [(0, 10, "ACTIVE"), (10, 15, "ACTIVE")]
