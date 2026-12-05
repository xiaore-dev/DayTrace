import json
import os
import signal
import socket
import subprocess
import sys
import time
from collections.abc import Iterator
from pathlib import Path

import pytest

from daytrace.service import BUS_NAME, OBJECT_PATH

pytestmark = pytest.mark.skipif(
    os.environ.get("DAYTRACE_DBUS_TEST") != "1",
    reason="set DAYTRACE_DBUS_TEST=1 to launch a private D-Bus (see docs/TEST_PLAN.md)",
)


def busctl(*args: str) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["busctl", "--user", "--timeout=2s", *args],
        capture_output=True, text=True, timeout=3,
    )


@pytest.fixture
def private_bus(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> Iterator[subprocess.Popen[str]]:
    monkeypatch.setenv("XDG_RUNTIME_DIR", str(tmp_path))
    monkeypatch.setenv("WAYLAND_DISPLAY", "daytrace-test-missing")
    monkeypatch.delenv("WAYLAND_SOCKET", raising=False)
    with subprocess.Popen(
        ["dbus-daemon", "--session", "--nofork", "--nosyslog", "--print-address=1"],
        stdout=subprocess.PIPE, text=True,
    ) as daemon:
        try:
            assert daemon.stdout is not None
            address = daemon.stdout.readline().strip()
            assert address.startswith("unix:"), "Could not start a private D-Bus"
            monkeypatch.setenv("DBUS_SESSION_BUS_ADDRESS", address)
            monkeypatch.setenv("DBUS_SYSTEM_BUS_ADDRESS", address)
            yield daemon
        finally:
            if daemon.poll() is None:
                daemon.terminate()


@pytest.fixture
def collector(tmp_path: Path, private_bus: subprocess.Popen[str]) -> Iterator[subprocess.Popen[str]]:
    command = [str(Path(sys.executable).with_name("daytrace")), "--output", str(tmp_path / "events.jsonl")]
    with subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True) as service:
        try:
            deadline = time.monotonic() + 5
            while busctl("introspect", BUS_NAME, OBJECT_PATH, BUS_NAME).returncode:
                assert service.poll() is None, service.communicate()[1]
                assert time.monotonic() < deadline, "D-Bus interface did not become ready"
                time.sleep(0.05)
            yield service
        finally:
            if service.poll() is None:
                service.kill()


@pytest.mark.parametrize("stop_signal", [signal.SIGINT, signal.SIGTERM])
def test_session_bus_round_trip_and_shutdown(
    tmp_path: Path, collector: subprocess.Popen[str], stop_signal: signal.Signals,
) -> None:
    timestamp = "2026-12-05T02:00:00.123Z"
    title = "联调标题"
    duplicate = subprocess.run(collector.args, capture_output=True, text=True, timeout=5)
    assert duplicate.returncode == 1
    assert "D-Bus name" in duplicate.stderr

    for non_window in ("idle_started", "idle_ended", "screen_locked", "screen_unlocked",
                       "system_suspended", "system_resumed", "collector_started", "collector_stopped",
                       "source_snapshot", "source_unavailable", "window_cleared"):
        injected = busctl("call", BUS_NAME, OBJECT_PATH, BUS_NAME, "RecordEvent", "ssss",
                          timestamp, non_window, "", "")
        assert injected.returncode == 0, injected.stderr
        assert injected.stdout.strip() == "b false"

    for event_type in ("initial_window", "window_activated", "invalid", "title_changed"):
        reply = busctl("call", BUS_NAME, OBJECT_PATH, BUS_NAME, "RecordEvent", "ssss",
                       timestamp, event_type, "daytrace-test", title)
        assert reply.returncode == 0, reply.stderr
        assert reply.stdout.strip() == ("b false" if event_type == "invalid" else "b true")

    collector.send_signal(stop_signal)
    stdout, stderr = collector.communicate(timeout=5)
    assert collector.returncode == 0, stderr
    assert title not in stdout + stderr
    owner = busctl("call", "org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus",
                   "NameHasOwner", "s", BUS_NAME)
    assert owner.returncode == 0, owner.stderr
    assert owner.stdout.strip() == "b false"

    path = tmp_path / "events.jsonl"
    rows = [json.loads(line) for line in path.read_bytes().splitlines()]
    assert rows[0]["event_type"] == "collector_started"
    assert rows[-1]["event_type"] == "collector_stopped"
    assert [r["sequence"] for r in rows] == list(range(1, len(rows) + 1))
    assert {(r["source"], r["event_type"]) for r in rows if r["event_type"] == "source_unavailable"} == {
        (s, "source_unavailable") for s in ("window", "screen", "sleep", "idle")
    }
    assert [r["event_type"] for r in rows if r["title"]] == ["initial_window", "window_activated", "title_changed"]
    assert all((r["timestamp"], r["app"], r["title"]) == (timestamp, "daytrace-test", title)
               for r in rows if r["title"])



def test_bus_disconnect(tmp_path: Path, private_bus: subprocess.Popen[str], collector: subprocess.Popen[str]) -> None:
    private_bus.terminate()
    stdout, stderr = collector.communicate(timeout=5)
    assert collector.returncode == 1
    assert b"collector_stopped" not in (tmp_path / "events.jsonl").read_bytes()
    assert not stdout
    # The two independent observers can report source loss in either order.
    observer_errors = {
        f"DayTrace {source} monitor unavailable: {reason}."
        for source in ("screen", "sleep")
        for reason in ("D-Bus connection failed", "service or interface unavailable")
    }
    assert [line for line in stderr.splitlines() if line not in observer_errors] == [
        "DayTrace is listening on the session bus.",
        "DayTrace idle detection unavailable: Wayland connection failed. Retrying in 30 seconds.",
        "DayTrace lost or could not open the session bus.",
    ]


def test_system_bus_disconnect_during_auth_keeps_collector_responsive(
    private_bus: subprocess.Popen[str], tmp_path: Path, monkeypatch: pytest.MonkeyPatch,
) -> None:
    # A half-closed authentication socket must not spin inside the shared asyncio loop.
    sock_path = tmp_path / "auth"
    monkeypatch.setenv("DBUS_SYSTEM_BUS_ADDRESS", f"unix:path={sock_path}")
    output = tmp_path / "events.jsonl"
    log = tmp_path / "collector.log"
    command = [str(Path(sys.executable).with_name("daytrace")), "--output", str(output)]
    with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as server, log.open("w") as stderr:
        server.bind(str(sock_path))
        server.listen(1)
        server.settimeout(3)
        with subprocess.Popen(command, stderr=stderr) as service:
            try:
                peer, _ = server.accept()
                with peer, peer.makefile("rb") as auth:
                    peer.settimeout(3)
                    assert b"AUTH" in auth.readline()
                    peer.shutdown(socket.SHUT_WR)
                    deadline = time.monotonic() + 3
                    while "sleep monitor unavailable" not in log.read_text():
                        assert time.monotonic() < deadline, "No diagnostic after authentication EOF"
                        time.sleep(0.02)
                    result = busctl("call", BUS_NAME, OBJECT_PATH, BUS_NAME, "RecordEvent", "ssss",
                                    "2026-12-05T00:00:00Z", "window_activated", "example", "test")
                    assert result.stdout.strip() == "b true"
                    assert any(json.loads(line)["event_type"] == "window_activated"
                               for line in output.read_bytes().splitlines())
                service.terminate()
                assert service.wait(timeout=3) == 0
            finally:
                if service.poll() is None:
                    service.kill()


def test_sigkill_leaves_run_open(tmp_path: Path, collector: subprocess.Popen[str]) -> None:
    collector.kill()
    assert collector.wait(timeout=3) == -signal.SIGKILL
    rows = [json.loads(line) for line in (tmp_path / "events.jsonl").read_bytes().splitlines()]
    assert rows[0]["event_type"] == "collector_started"
    assert all(row["event_type"] != "collector_stopped" for row in rows)


def test_partial_tail_is_preserved(private_bus: subprocess.Popen[str], tmp_path: Path) -> None:
    path = tmp_path / "partial.jsonl"
    path.touch(mode=0o600)
    path.write_bytes(b'{"title":"synthetic')
    result = subprocess.run([str(Path(sys.executable).with_name("daytrace")), "--output", str(path)],
                            capture_output=True, text=True, timeout=3)
    assert result.returncode == 1 and "complete final line" in result.stderr
    assert "synthetic" not in result.stderr + result.stdout
    assert path.read_bytes() == b'{"title":"synthetic'


def test_kwin_owner_loss_and_reconfirmation(tmp_path: Path, collector: subprocess.Popen[str]) -> None:
    import asyncio
    from datetime import UTC, datetime

    from dbus_next import Message
    from dbus_next.aio import MessageBus

    async def snapshot(bus: MessageBus, state: str) -> bool:
        stamp = datetime.now(UTC).isoformat(timespec="milliseconds")
        reply = await bus.call(Message(destination=BUS_NAME, path=OBJECT_PATH, interface=BUS_NAME,
                                       member="WindowSnapshot", signature="ssss", body=[stamp, state, "", ""]))
        assert reply.signature == "b"
        return reply.body[0]

    async def run() -> None:
        old, new = await MessageBus().connect(), await MessageBus().connect()
        try:
            await old.request_name("org.kde.KWin")
            await asyncio.sleep(0.01)  # a fresh sample strictly after the startup millisecond
            assert await snapshot(old, "initial_none")
            await old.release_name("org.kde.KWin")
            await new.request_name("org.kde.KWin")
            assert not await snapshot(old, "cleared")
            assert not await snapshot(new, "screen_locked")
            await asyncio.sleep(0.01)
            assert await snapshot(new, "initial_unknown")
            assert await snapshot(new, "cleared")
        finally:
            for bus in (old, new):
                bus.disconnect()
                await bus.wait_for_disconnect()

    asyncio.run(run())
    rows = [json.loads(line) for line in (tmp_path / "events.jsonl").read_bytes().splitlines()]
    window = [r for r in rows if r["source"] == "window"]
    assert [r["event_type"] for r in window[:5]] == [
        "source_unavailable", "source_snapshot", "source_unavailable", "source_snapshot", "window_cleared"
    ]
    assert [(r["state"], r["on_load"], r["current"]) for r in window if "state" in r] == [
        ("none", True, True), ("unknown", True, True)
    ]


def test_disk_limit_returns_false_then_exits_without_stop(tmp_path: Path, private_bus: subprocess.Popen[str]) -> None:
    import resource

    def limit_file_size() -> None:
        signal.signal(signal.SIGXFSZ, signal.SIG_IGN)
        resource.setrlimit(resource.RLIMIT_FSIZE, (3000, 3000))

    path = tmp_path / "limited.jsonl"
    command = [str(Path(sys.executable).with_name("daytrace")), "--output", str(path)]
    with subprocess.Popen(command, stderr=subprocess.PIPE, text=True, preexec_fn=limit_file_size) as proc:
        try:
            deadline = time.monotonic() + 3
            while busctl("introspect", BUS_NAME, OBJECT_PATH, BUS_NAME).returncode:
                assert proc.poll() is None and time.monotonic() < deadline
                time.sleep(0.02)
            title = "synthetic-private" * 240
            reply = busctl("call", BUS_NAME, OBJECT_PATH, BUS_NAME, "RecordEvent", "ssss",
                           "2026-12-05T02:00:00Z", "window_activated", "example", title)
            assert reply.stdout.strip() == "b false"
            _, log = proc.communicate(timeout=3)
            assert proc.returncode == 1 and "could not write" in log and "synthetic-private" not in log
            rows = [json.loads(line) for line in path.read_bytes().splitlines()]
            assert all(r["event_type"] not in {"collector_stopped", "window_activated"} for r in rows)
        finally:
            if proc.poll() is None:
                proc.kill()
