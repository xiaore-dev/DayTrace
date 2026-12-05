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
                       "system_suspended", "system_resumed"):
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
    assert [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines()] == [
        {"timestamp": timestamp, "event_type": event_type, "app": "daytrace-test", "title": title}
        for event_type in ("initial_window", "window_activated", "title_changed")
    ]


def test_bus_disconnect(private_bus: subprocess.Popen[str], collector: subprocess.Popen[str]) -> None:
    private_bus.terminate()
    stdout, stderr = collector.communicate(timeout=5)
    assert collector.returncode == 1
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
                    assert json.loads(output.read_bytes())["event_type"] == "window_activated"
                service.terminate()
                assert service.wait(timeout=3) == 0
            finally:
                if service.poll() is None:
                    service.kill()
