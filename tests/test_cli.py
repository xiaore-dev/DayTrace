"""Installed console entry point, offline-only report and terminal privacy."""

import os
import subprocess
import sys
from pathlib import Path

import pytest

from daytrace import cli
from synthetic_events import A, B, Input, line, ready, session_case_input, utc

DAYTRACE = Path(sys.executable).with_name("daytrace")


def command(*args: str | Path, extra_env: dict[str, str] | None = None) -> subprocess.CompletedProcess[str]:
    env = os.environ | {"DBUS_SESSION_BUS_ADDRESS": "unix:path=/missing-daytrace-session-bus",
                        "DBUS_SYSTEM_BUS_ADDRESS": "unix:path=/missing-daytrace-system-bus",
                        "WAYLAND_DISPLAY": "missing-daytrace-display"} | (extra_env or {})
    return subprocess.run([DAYTRACE, *args], env=env, text=True, encoding="utf-8",
                          capture_output=True, timeout=5)


def write_case(path: Path, case: str) -> None:
    path.write_bytes(b"".join(map(line, session_case_input(case).rows)))


@pytest.mark.parametrize("case,totals,count,apps", [
    ("A", (22000, 10000, 15000, 10000, 3000), 7, [("'chrome'", 12000, 1), ("'vscode'", 10000, 1)]),
    ("B", (180000, 0, 0, 0, 0), 1, [("'vscode'", 180000, 1)]),
    ("C", (30000, 0, 0, 0, 0), 3, [("'vscode'", 30000, 3)]),
    ("D", (148173, 0, 0, 0, 53133), 4, [("'editor'", 148173, 2)]),
    ("E", (50, 0, 0, 0, 0), 2, [("'vscode'", 50, 2)]),
])
def test_installed_replay_cases(tmp_path, case, totals, count, apps):
    path = tmp_path / "events.jsonl"
    write_case(path, case)
    before = path.read_bytes()
    path.chmod(0o400)
    report = command("replay", "--input", path, "--sessions")
    assert report.returncode == 0 and report.stderr == ""
    assert command("replay", "--input", path, "--sessions").stdout == report.stdout
    assert path.read_bytes() == before and len(list(tmp_path.iterdir())) == 1
    text = report.stdout
    runs = 2 if case == "E" else 1
    assert f"Runs: {runs} (normal: {runs}, open: 0)" in text
    assert f"Sessions: {count}\n" in text and f"Coverage: {sum(totals)} ms\n" in text
    assert f"Classified: {sum(totals[:-1])} ms ({sum(totals[:-1])/sum(totals):.2%} of coverage)" in text
    for state, ms in zip(("ACTIVE", "IDLE", "LOCKED", "SUSPENDED", "UNKNOWN"), totals, strict=True):
        assert f"{state}\t{ms}\t{ms/sum(totals):.2%}\n" in text
    app_section = text.split("app\tduration_ms\tactive_share\tsessions\n")[1].split("\n\n")[0]
    assert app_section.splitlines() == [f"{app}\t{ms}\t{ms/totals[0]:.2%}\t{n}" for app, ms, n in apps]
    assert "main.py" not in text and "README.md" not in text
    assert "Diagnostics: none" in text
    detail = text.split("\nSessions\n")[1]
    assert len([row for row in detail.splitlines() if row[0].isdigit()]) == count
    if case == "D":
        assert "118549\t158138\t39589\tUNKNOWN\t-\t-" in detail
    if case == "E":
        assert detail.index(A) < detail.index(B)
        assert "100\t130\t30\tACTIVE" in detail and "3\t23\t20\tACTIVE" in detail


def test_titles_and_controls(tmp_path):
    data = ready(window=False)
    data.add(4, "window_activated", app="测试\x1b[2J\tapp", title="PRIVATE\n\r\x1b[1m\x9b\u202e")
    data.add(10, "collector_stopped")
    path = tmp_path / "events"
    path.write_bytes(b"".join(map(line, data.rows)))
    for flags in [(), ("--sessions",), ("--sessions", "--show-titles")]:
        report = command("replay", "--input", path, *flags)
        assert report.returncode == 0 and not report.stderr
        assert not any(ch in report.stdout for ch in ("\x1b", "\x9b", "\u202e", "\r"))
        assert r"测试\x1b[2J\tapp" in report.stdout
        assert ("\nSessions\n" in report.stdout) == ("--sessions" in flags)
        if "--show-titles" in flags:
            assert r"PRIVATE\n\r\x1b[1m\x9b\u202e" in report.stdout
            assert "0\t4\t4\tUNKNOWN\t-\t-\t-" in report.stdout
        else:
            assert "PRIVATE" not in report.stdout and "\tquality_flags\ttitle" not in report.stdout


@pytest.mark.parametrize("args,expected", [
    ([], "--input"), (["--input"], "expected one argument"),
    (["--input", "irrelevant", "--show-titles"], "--show-titles requires --sessions"),
    (["--input", "irrelevant", "--unknown\x1b"], "unrecognized arguments"),
    (["--input", "irrelevant", "--show-t"], "unrecognized arguments"),
])
def test_argument_errors(args, expected):
    report = command("replay", *args)
    assert report.returncode == 2 and expected in report.stderr and "\x1b" not in report.stderr
    assert "Traceback" not in report.stderr and not report.stdout


def test_replay_help_and_collector_options(tmp_path):
    help_text = command("replay", "--help")
    assert help_text.returncode == 0 and "--input FILE" in help_text.stdout
    assert "--sessions" in help_text.stdout and "--show-titles" in help_text.stdout
    collector_help = command("--help")
    assert collector_help.returncode == 0 and "--idle-timeout" in collector_help.stdout
    assert "--output" in collector_help.stdout and "replay --help" in collector_help.stdout
    path = tmp_path / "no-output"
    bad = command("--output", path, "--idle-timeout", "0")
    assert bad.returncode == 2 and "idle timeout" in bad.stderr and not path.exists()


def test_collector_dispatch_preserves_arguments(monkeypatch):
    from daytrace import service

    seen = []
    monkeypatch.setattr(service, "main", lambda: seen.extend(sys.argv[1:]) or 0)
    options = ["--idle-timeout", "10", "--output", "events.jsonl"]
    monkeypatch.setattr(sys, "argv", ["daytrace", *options])
    assert cli.main() == 0 and seen == options


def test_replay_without_desktop_imports(tmp_path):
    # A collector import would fail before the installed entry point can produce a report.
    guard = tmp_path / "sitecustomize.py"
    guard.write_text("import sys\nclass Guard:\n"
                     "    def find_spec(self, fullname, *args):\n"
                     "        if fullname in {'dbus_next','pywayland','daytrace.service'}:\n"
                     "            raise ImportError('unexpected desktop dependency')\n"
                     "sys.meta_path.insert(0, Guard())\n")
    path = tmp_path / "events"
    write_case(path, "A")
    report = command("replay", "--input", path, extra_env={"PYTHONPATH": str(tmp_path)})
    assert report.returncode == 0 and "Coverage: 60000 ms" in report.stdout


@pytest.mark.parametrize("kind", ["missing", "directory", "fifo", "device", "unreadable"])
def test_unsuitable_input(tmp_path, kind):
    path = tmp_path / "private-path"
    if kind == "directory":
        path.mkdir()
    elif kind == "fifo":
        os.mkfifo(path)
    elif kind == "device":
        path = Path(os.devnull)
    elif kind == "unreadable":
        path.touch(mode=0o000)
        if os.access(path, os.R_OK):
            pytest.skip("requires a user unable to read mode 000")
    report = command("replay", "--input", path)
    assert report.returncode == 1 and "readable regular file" in report.stderr
    assert "private-path" not in report.stderr and "Traceback" not in report.stderr


@pytest.mark.parametrize("raw,diagnostics", [
    (b"", ()),
    (line(dict(timestamp=utc(0), app="editor", title="private", event_type="initial_window")), ("legacy_record",)),
    (b'{"title":"private",}\n{"title":"private"', ("invalid_json", "incomplete_line")),
    (line(Input().rows[0] | {"schema_version": 99, "title": "private"}), ("unknown_schema",)),
])
def test_no_coverage_and_recoverable_lines(tmp_path, raw, diagnostics):
    path = tmp_path / "events"
    path.write_bytes(raw)
    report = command("replay", "--input", path, "--sessions", "--show-titles")
    assert report.returncode == 0 and report.stderr == "" and "private" not in report.stdout
    assert "No computable activity coverage." in report.stdout and "Classified: 0 ms (n/a" in report.stdout
    assert "UNKNOWN\t0\tn/a" in report.stdout and "No ACTIVE applications." in report.stdout
    assert all(f"{code}\t1" in report.stdout for code in diagnostics)


def test_open_run_gaps_and_utc_anomaly(tmp_path):
    data = Input()
    data.add(10, "screen_locked")["sequence"] = 3
    data.add(20, "system_resumed", observed_at=utc(5), timestamp=utc(5))["sequence"] = 4
    path = tmp_path / "events"
    path.write_bytes(b"".join(map(line, data.rows)) + b"private unfinished")
    report = command("replay", "--input", path, "--sessions")
    assert report.returncode == 0 and "private" not in report.stdout + report.stderr
    assert "Runs: 1 (normal: 0, open: 1)" in report.stdout and "Coverage: 20 ms" in report.stdout
    assert "No ACTIVE applications." in report.stdout and "Gaps: 2 (unbounded: 1)" in report.stdout
    assert "Runs with clock anomalies: 1" in report.stdout and "unquantifiable" in report.stdout
    for code in ("open_run", "sequence_gap", "incomplete_line", "wall_clock_anomaly"):
        assert f"{code}\t1" in report.stdout
    assert "0\t10\t10\tUNKNOWN\t-\tdata_gap" in report.stdout


def test_unexpected_analysis_error_is_private(monkeypatch, capsys):
    def fail(path):
        raise RuntimeError("private-synthetic")

    monkeypatch.setattr(cli, "replay_file", fail)
    monkeypatch.setattr(sys, "argv", ["daytrace", "replay", "--input", "example"])
    assert cli.main() == 1
    out, err = capsys.readouterr()
    assert not out and err == "DayTrace could not complete offline analysis.\n"
