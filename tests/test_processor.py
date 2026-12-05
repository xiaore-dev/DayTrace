"""Synthetic offline inputs, including timings from the two user acceptance runs."""

from dataclasses import FrozenInstanceError
from itertools import product
from pathlib import Path

import pytest

from daytrace.processor import replay, replay_file
from daytrace.state import Activity, Dimensions, Idle, Screen, Sleep, Window, WindowState, classify

from synthetic_events import A, B, Input, line, utc


def points(run):
    return {p.elapsed_ms: p for p in run.points}


def codes(result):
    return [d.code for d in result.diagnostics]


@pytest.mark.parametrize("sleep,screen,idle,window", tuple(product(Sleep, Screen, Idle, WindowState)))
def test_classification(sleep, screen, idle, window):
    state = Dimensions(Window(window), idle, screen, sleep)
    expected = Activity.UNKNOWN
    if sleep == Sleep.PREPARING:
        expected = Activity.SUSPENDED
    elif sleep == Sleep.AWAKE:
        if screen == Screen.LOCKED:
            expected = Activity.LOCKED
        elif screen == Screen.UNLOCKED:
            if idle == Idle.IDLE:
                expected = Activity.IDLE
            elif idle == Idle.ACTIVE and window == WindowState.PRESENT:
                expected = Activity.ACTIVE
    assert classify(state) == expected


def desktop_transitions():
    data = Input()
    data.baselines()
    data.add(130085, "source_snapshot", "window", state="present")
    data.add(148085, "idle_started")
    data.add(148085, "source_unavailable", "window")
    data.add(157661, "idle_ended")
    data.add(158755, "window_activated")
    data.add(190086, "source_snapshot", "window", state="present")
    data.add(195194, "system_suspended")
    data.add(195195, "screen_locked")  # synthetic lock timing, not a measured lock timestamp
    data.add(200350, "system_resumed")
    data.add(208689, "screen_unlocked")
    data.add(210000, "collector_stopped")
    return data


def desktop_expiry():
    data = Input()
    data.baselines()
    data.add(28549, "window_activated")
    data.add(118628, "source_unavailable", "window")
    data.add(158138, "initial_window")
    data.add(159000, "window_activated", app="browser")
    data.add(201306, "collector_stopped")
    return data


def test_desktop_transitions():
    result = desktop_transitions().result()
    run, = result.runs
    states = points(run)
    assert states[0].dimensions == Dimensions()
    assert states[1].dimensions.idle == Idle.ACTIVE and states[2].dimensions.sleep == Sleep.AWAKE
    assert states[3].dimensions.screen == Screen.UNLOCKED and states[3].activity == Activity.UNKNOWN
    expected = [(130085, "ACTIVE"), (148085, "IDLE"), (157661, "UNKNOWN"), (158755, "ACTIVE"),
                (190086, "ACTIVE"), (195194, "SUSPENDED"), (195195, "SUSPENDED"),
                (200350, "LOCKED"), (208689, "UNKNOWN")]
    assert [(ms, p.activity) for ms, p in states.items() if ms > 3] == expected
    assert states[190086].reasons == ("window_refreshed",)
    assert states[148085].app is None and states[148085].title is None
    assert states[158755].app == "editor"
    assert run.normal_stop and run.continuous and not result.diagnostics


def test_desktop_expiry():
    run, = desktop_expiry().result().runs
    states = points(run)
    assert states[28549].dimensions.window.expires_ms == 118549
    assert states[118549].activity == Activity.UNKNOWN and states[118549].reasons == ("window_expired",)
    assert 118628 not in states and 118549 not in {e.elapsed_ms for e in run.evidence}
    assert states[158138].activity == Activity.ACTIVE and states[158138].reasons == ("window_loaded",)
    assert states[159000].app == "browser"
    assert run.cutoff.elapsed_ms == 201306 and max(states) <= run.cutoff.elapsed_ms


def test_window_changes_unavailability_and_freshness():
    data = Input()
    data.baselines()
    data.add(100, "initial_window")
    data.add(101, "title_changed", title="new synthetic")
    data.add(102, "window_activated", current=False, app="late")
    data.add(103, "source_snapshot", "window", state="present", title="new synthetic", timestamp=utc(101))
    data.add(200, "window_cleared")
    data.add(201, "source_snapshot", "window", state="unknown", on_load=True)
    data.add(202, "source_snapshot", "window", state="none")
    data.add(203, "source_unavailable", "window")
    result = data.result()
    states = points(result.runs[0])
    assert states[101].title == "new synthetic" and states[101].activity == Activity.ACTIVE
    assert 102 not in states and "noncurrent_window" in codes(result)
    assert states[103].dimensions.window.expires_ms == 90101
    assert states[200].dimensions.window.state == WindowState.ABSENT and states[200].activity == Activity.UNKNOWN
    assert states[201].dimensions.window.state == WindowState.UNKNOWN and "window_loaded" in states[201].reasons
    assert states[202].dimensions.window.state == WindowState.ABSENT
    assert states[203].dimensions.window == Window()


@pytest.mark.parametrize("refresh", [90099, 90100])
def test_refresh_before_or_at_deadline_batches_final_state(refresh):
    data = Input()
    data.baselines()
    data.add(100, "initial_window")
    data.add(refresh, "source_snapshot", "window", state="present")
    data.add(90199, "collector_stopped")
    states = points(data.result().runs[0])
    assert all(p.activity == Activity.ACTIVE for ms, p in states.items() if ms >= 100)
    assert states[refresh].dimensions.window.expires_ms == refresh + 90000


def test_noncurrent_does_not_extend_ttl_and_delayed_sample_loses_age():
    data = Input()
    data.baselines()
    data.add(2000, "window_activated", timestamp=utc(1000))
    data.add(90000, "title_changed", current=False, timestamp=utc(500))
    data.add(95000, "collector_stopped")
    run, = data.result().runs
    assert points(run)[91000].activity == Activity.UNKNOWN
    assert run.evidence[-2].timestamp == utc(500) and run.evidence[-2].observed_at == utc(90000)


def test_grouping_and_private_attribution():
    data = Input()
    data.baselines()
    data.add(50, "idle_started")
    data.add(50, "idle_started")
    data.add(50, "initial_window")
    data.add(51, "idle_ended")
    data.add(51, "source_unavailable", "window")
    data.add(51, "window_activated", title="final synthetic")
    data.add(52, "idle_ended")
    states = points(data.result().runs[0])
    assert states[50].activity == Activity.IDLE and states[50].dimensions.window.state == WindowState.PRESENT
    assert states[50].title is None and not states[50].dimensions.window.title
    assert states[51].activity == Activity.ACTIVE and states[51].title == "final synthetic"
    assert 52 not in states  # repeated resume notification cannot invent another transition
    assert len([p for p in data.result().runs[0].points if p.elapsed_ms == 50]) == 1


def test_runs_file_order_readonly_and_determinism(tmp_path: Path):
    first = desktop_expiry()
    second = Input(B)
    second.add(7, "window_activated")
    rows = first.rows + second.rows
    path = tmp_path / "synthetic.jsonl"
    raw = b"".join(map(line, rows))
    path.write_bytes(raw)
    result = replay_file(path)
    assert result == replay_file(path) and path.read_bytes() == raw
    a, b = result.runs
    assert a.started.sequence == b.started.sequence == 1 and a.run_id != b.run_id
    assert a.normal_stop and not b.normal_stop and b.cutoff.elapsed_ms == 7
    assert b.points[-1].activity == Activity.UNKNOWN and codes(result) == ["open_run"]
    with pytest.raises(FrozenInstanceError):
        b.points[-1].activity = Activity.ACTIVE


def test_conflict_retracts_both_versions_and_exact_duplicates_are_inert():
    data = desktop_expiry()
    original = data.rows[4]
    rows = data.rows[:5] + [original, original | {"app": "different"}] + data.rows[5:]
    result = replay(map(line, rows))
    run, = result.runs
    assert codes(result).count("duplicate") == 1 and codes(result).count("sequence_conflict") == 2
    assert 28549 not in points(run) and not run.continuous
    assert run.gaps[0].after_ms == 3 and run.gaps[0].before_ms == 118628
    assert run.normal_stop


def test_sequence_gap_invalidates_from_left_and_recovers_by_evidence():
    data = desktop_expiry()
    del data.rows[5]  # missing source loss between window observations
    run, = data.result().runs
    assert (run.gaps[0].after_ms, run.gaps[0].before_ms) == (28549, 158138)
    assert points(run)[28549].activity == Activity.UNKNOWN
    assert points(run)[158138].dimensions.sleep == Sleep.UNKNOWN and "data_gap" in points(run)[158138].quality
    assert points(run)[159000].activity == Activity.UNKNOWN


def test_gap_can_recover_high_priority_before_other_sources():
    data = Input()
    data.baselines()
    del data.rows[1]
    data.add(10, "system_suspended")["sequence"] = 5
    data.add(11, "idle_ended")["sequence"] = 6
    data.add(12, "window_cleared")["sequence"] = 7
    states = points(data.result().runs[0])
    assert states[10].activity == Activity.SUSPENDED and "data_gap" in states[10].quality
    assert states[12].activity == Activity.SUSPENDED and not states[12].quality


def test_regressions_do_not_extend_or_reorder_the_run():
    data = Input()
    data.add(10, "screen_locked")["sequence"] = 3
    data.add(1, "system_suspended")["sequence"] = 2
    data.add(9, "system_suspended")
    data.add(12, "system_resumed")
    result = data.result()
    run = result.runs[0]
    assert [e.sequence for e in run.evidence] == [1, 3, 5]
    assert {"sequence_gap", "sequence_regression", "elapsed_regression", "open_run"} <= set(codes(result))
    assert run.gaps[-1].after_ms == 10 and run.gaps[-1].before_ms == 12


def test_interleaving_missing_start_and_after_stop():
    first, second = Input(), Input(B)
    first.add(10, "system_suspended")
    second.add(30, "screen_locked")
    first.add(20, "collector_stopped")
    first.add(21, "window_activated")
    rows = first.rows[:2] + second.rows[1:] + first.rows[2:]
    result = replay(map(line, rows))
    a, b = result.runs
    assert {"interleaved_run", "missing_start", "after_stop", "open_run"} <= set(codes(result))
    assert a.gaps[-1].after_ms == 10 and a.cutoff.elapsed_ms == 20
    assert b.started is None and b.gaps[0].after_ms is None and b.points[0].activity == Activity.UNKNOWN


@pytest.mark.parametrize("delta,anomaly", [(1000, False), (1001, True), (-11, True)])
def test_clock_evidence_and_threshold(delta, anomaly):
    data = Input()
    row = data.add(10, "system_suspended")
    row["timestamp"] = row["observed_at"] = utc(10 + delta)
    result = data.result()
    run = result.runs[0]
    assert run.clock_anomaly == anomaly and run.cutoff.observed_at == utc(10 + delta)
    assert points(run)[10].activity == Activity.SUSPENDED
    assert ("wall_clock_anomaly" in points(run)[10].quality) == anomaly


@pytest.mark.parametrize("bad,expected", [
    (b'{"title":"secret-synthetic",}\n', "invalid_json"),
    ({"schema_version": 2}, "unknown_schema"),
    ({"event_type": "secret-synthetic"}, "unknown_event"),
    ({"event_type": "source_snapshot", "source": "screen", "state": "secret-synthetic"}, "invalid_fields"),
    ({"run_id": "secret-synthetic"}, "invalid_fields"),
])
def test_faults_are_safe_and_break_continuity(bad, expected):
    data = Input()
    row = data.add(10, "system_suspended")
    raw = bad if isinstance(bad, bytes) else line(row | bad)
    result = replay([line(data.rows[0]), raw, line(row)])
    diag, = [d for d in result.diagnostics if d.code == expected]
    assert diag.line == 2 and "secret-synthetic" not in repr(result.diagnostics)
    if isinstance(bad, dict) and "run_id" not in bad:
        assert (diag.run_id, diag.sequence) == (A, 2)
    assert result.runs[0].gaps[0].after_ms == 0


def test_legacy_and_truncated_tail_make_no_timeline():
    legacy = line(dict(timestamp=utc(10), event_type="title_changed", app="test", title="secret-synthetic"))
    assert not replay([legacy]).runs
    data = Input()
    row = data.add(50, "system_suspended")
    result = replay([legacy, line(data.rows[0]), legacy, line(row), line(row).rstrip(b"\n")])
    run, = result.runs
    assert codes(result).count("legacy_record") == 2 and "incomplete_line" in codes(result)
    assert run.cutoff.elapsed_ms == 50 and not run.normal_stop and run.gaps[-1].before_ms is None
    assert "secret-synthetic" not in repr(result.diagnostics)
    assert replay([b'{"title":"secret-synthetic"']).runs == ()


def test_contradictory_current_sample_is_not_a_baseline():
    data = Input()
    data.baselines()
    data.add(90000, "window_activated", timestamp=utc(0))
    result = data.result()
    assert "invalid_window_age" in codes(result) and result.runs[0].points[-1].activity == Activity.UNKNOWN


def test_refresh_does_not_create_another_application_activity():
    run, = desktop_transitions().result().runs
    assert points(run)[158755].activity_changed
    assert not points(run)[190086].activity_changed
    assert not points(run)[195195].activity_changed
    data = Input()
    data.baselines()
    data.add(50, "initial_window")
    data.add(51, "title_changed", title="synthetic B")
    assert points(data.result().runs[0])[51].activity_changed


def test_stop_and_open_run_do_not_invent_coverage():
    data = Input()
    data.rows[0].update(elapsed_ms=11, timestamp=utc(11), observed_at=utc(11))
    data.add(20, "window_activated")
    run, = data.result().runs
    assert run.started.elapsed_ms == 11 and run.cutoff.elapsed_ms == 20
    assert set(points(run)) == {11, 20}
    stop = data.add(20, "collector_stopped")
    data.rows.append(stop)
    result = data.result()
    assert result.runs[0].normal_stop and {"duplicate", "after_stop"} <= set(codes(result))


def test_disputed_stop_cannot_extend_coverage():
    data = Input()
    stop = data.add(50, "collector_stopped")
    data.rows.append(stop | {"elapsed_ms": 51})
    data.add(100, "system_resumed")
    result = data.result()
    run = result.runs[0]
    assert not run.normal_stop and run.cutoff.elapsed_ms == 0
    assert {"sequence_conflict", "after_stop", "open_run"} <= set(codes(result))
    assert run.gaps[-1].before_ms is None


def test_unavailable_only_clears_its_own_source():
    data = Input()
    data.baselines()
    data.add(10, "initial_window")
    data.add(20, "source_unavailable", "sleep")
    data.add(30, "source_snapshot", "sleep", state="awake")
    data.add(31, "initial_window")
    states = points(data.result().runs[0])
    assert states[20].dimensions.window.state == WindowState.PRESENT and states[20].activity == Activity.UNKNOWN
    assert states[30].dimensions.window.state == WindowState.UNKNOWN and states[31].activity == Activity.ACTIVE


def test_observation_boundary_survives_same_tick_and_ignores_redundant_loss():
    data = Input()
    data.add(1, "source_snapshot", "screen", state="unlocked")
    data.add(5, "source_unavailable", "screen")
    data.add(5, "source_snapshot", "screen", state="unlocked")
    data.add(10, "source_unavailable", "window")
    data.add(11, "initial_window", current=False)
    run, = data.result().runs
    assert [e.elapsed_ms for e in run.evidence if e.observation_boundary] == [5]
    assert 5 not in points(run)


def test_window_barrier_is_retained_even_without_a_separate_unavailable_row():
    data = Input()
    data.baselines()
    data.add(10, "window_activated")
    data.add(20, "idle_started")
    data.add(20, "idle_ended")
    data.add(20, "window_activated")
    run, = data.result().runs
    assert [e.event_type for e in run.evidence if e.observation_boundary] == ["idle_started"]
    assert not points(run)[20].activity_changed
