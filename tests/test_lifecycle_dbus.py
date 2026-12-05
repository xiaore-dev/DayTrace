"""Lifecycle integration tests. Both bus names resolve exclusively to test daemons."""

import asyncio
import io
import json
import os
import subprocess
import sys
from collections.abc import AsyncIterator, Callable, Iterator
from contextlib import asynccontextmanager, contextmanager, redirect_stderr, suppress
from pathlib import Path

import pytest
from dbus_next import Message, MessageType, PropertyAccess, RequestNameReply
from dbus_next.aio import MessageBus
from dbus_next.service import ServiceInterface, dbus_property, method, signal

from daytrace import lifecycle
from daytrace.events import EVENT_TYPES
from daytrace.service import BUS_NAME, OBJECT_PATH

pytestmark = pytest.mark.skipif(os.environ.get("DAYTRACE_DBUS_TEST") != "1",
                                reason="set DAYTRACE_DBUS_TEST=1 to run private bus tests")

SCREEN = "org.freedesktop.ScreenSaver"
SCREEN_PATH = "/ScreenSaver"
LOGIN = "org.freedesktop.login1"
LOGIN_PATH = "/org/freedesktop/login1"
READY_SCREEN = "DayTrace screen monitor ready."
READY_SLEEP = "DayTrace sleep monitor ready."


class ScreenWithoutSignal(ServiceInterface):
    def __init__(self, active: bool = False) -> None:
        super().__init__(SCREEN)
        self.active = active
        self.reads = 0

    @method()
    def GetActive(self) -> 'b':
        self.reads += 1
        return self.active


class ScreenSaver(ScreenWithoutSignal):
    @signal()
    def ActiveChanged(self, value: bool) -> 'b':
        self.active = value
        return value


class LoginManager(ServiceInterface):
    def __init__(self, preparing: bool = False) -> None:
        super().__init__(LOGIN + ".Manager")
        self.preparing = preparing

    @dbus_property(access=PropertyAccess.READ)
    def PreparingForSleep(self) -> 'b':
        return self.preparing

    @signal()
    def PrepareForSleep(self, value: bool) -> 'b':
        self.preparing = value
        return value


@pytest.fixture
def addresses(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> tuple[str, str]:
    session = f"unix:path={tmp_path}/session"
    system = f"unix:path={tmp_path}/system"
    monkeypatch.setenv("DBUS_SESSION_BUS_ADDRESS", session)
    monkeypatch.setenv("DBUS_SYSTEM_BUS_ADDRESS", system)
    monkeypatch.setenv("XDG_RUNTIME_DIR", str(tmp_path))
    monkeypatch.setenv("WAYLAND_DISPLAY", "daytrace-test-missing")
    monkeypatch.delenv("WAYLAND_SOCKET", raising=False)
    return session, system


@contextmanager
def daemon(address: str) -> Iterator[subprocess.Popen[str]]:
    with subprocess.Popen(
        ["dbus-daemon", "--session", "--nofork", "--nosyslog", "--print-address=1", "--address=" + address],
        stdout=subprocess.PIPE, text=True,
    ) as proc:
        try:
            assert proc.stdout is not None and proc.stdout.readline().startswith(address)
            yield proc
        finally:
            if proc.poll() is None:
                proc.terminate()


@asynccontextmanager
async def export(address: str, interface: ServiceInterface) -> AsyncIterator[MessageBus]:
    bus = await MessageBus(bus_address=address).connect()
    try:
        name, path = (SCREEN, SCREEN_PATH) if interface.name == SCREEN else (LOGIN, LOGIN_PATH)
        bus.export(path, interface)
        assert await bus.request_name(name) == RequestNameReply.PRIMARY_OWNER
        yield bus
    finally:
        if bus.connected:
            bus.disconnect()
        with suppress(EOFError, OSError):
            await bus.wait_for_disconnect()


async def until(condition: Callable[[], bool]) -> None:
    async with asyncio.timeout(5):
        while not condition():
            await asyncio.sleep(0.01)


async def record_window(bus: MessageBus) -> None:
    reply = await bus.call(Message(
        destination=BUS_NAME, path=OBJECT_PATH, interface=BUS_NAME, member="RecordEvent",
        signature="ssss", body=["2026-12-05T00:00:00Z", "window_activated", "test", "synthetic title"],
    ))
    assert reply.signature == "b" and reply.body == [True]


async def bus_names(bus: MessageBus) -> set[str]:
    reply = await bus.call(Message(destination="org.freedesktop.DBus", path="/org/freedesktop/DBus",
                                   interface="org.freedesktop.DBus", member="ListNames"))
    return set(reply.body[0])


def test_collector_observes_lock_sleep_and_resume_recheck(addresses: tuple[str, str], tmp_path: Path) -> None:
    session, system = addresses
    events, log = tmp_path / "events.jsonl", tmp_path / "collector.log"

    def types() -> list[str]:
        return [kind for row in events.read_text().splitlines() if (kind := json.loads(row)["event_type"]) in EVENT_TYPES]

    async def run() -> None:
        screen, sleep = ScreenSaver(active=True), LoginManager()
        async with export(session, screen) as bus, export(system, sleep):
            with log.open("w") as stderr:
                proc = await asyncio.create_subprocess_exec(
                    Path(sys.executable).with_name("daytrace"), "--output", events, stderr=stderr,
                )
                try:
                    await until(lambda: READY_SCREEN in log.read_text() and READY_SLEEP in log.read_text())
                    snapshots = [json.loads(row) for row in events.read_bytes().splitlines()]
                    assert {(r["source"], r["state"]) for r in snapshots if r["event_type"] == "source_snapshot"} == {
                        ("screen", "locked"), ("sleep", "awake")
                    }
                    assert types() == []
                    await record_window(bus)
                    sleep.PrepareForSleep(True)
                    sleep.PrepareForSleep(True)
                    sleep.PrepareForSleep(False)
                    await until(lambda: screen.reads >= 2)
                    sleep.PrepareForSleep(False)
                    await until(lambda: screen.reads >= 3)
                    screen.ActiveChanged(False)
                    screen.ActiveChanged(False)
                    await until(lambda: "screen_unlocked" in types())
                    assert types() == ["window_activated", "system_suspended", "system_resumed", "screen_unlocked"]

                    # Simulate a lock change during sleep for which no signal reached the collector.
                    sleep.PrepareForSleep(True)
                    screen.active = True
                    sleep.PrepareForSleep(False)
                    await until(lambda: "screen_locked" in types())
                    assert types()[4:] == ["system_suspended", "system_resumed", "screen_locked"]
                    proc.terminate()
                    assert await asyncio.wait_for(proc.wait(), timeout=5) == 0
                finally:
                    if proc.returncode is None:
                        proc.kill()
                        await proc.wait()
            assert "synthetic title" not in log.read_text()
            for line in events.read_text().splitlines()[1:]:
                row = json.loads(line)
                if row["event_type"] != "window_activated":
                    assert row["app"] == row["title"] == ""
                assert row["timestamp"].endswith("Z")

    with daemon(session), daemon(system):
        asyncio.run(run())


@asynccontextmanager
async def observing(events: list[str], statuses: list | None = None) -> AsyncIterator[io.StringIO]:
    log = io.StringIO()
    with redirect_stderr(log):
        statuses = statuses if statuses is not None else []
        task = asyncio.create_task(lifecycle.run_lifecycle_monitor(events.append, lambda s, v: statuses.append((s, v))))
        try:
            yield log
        finally:
            task.cancel()
            done, _ = await asyncio.wait({task}, timeout=3)
            if not done:
                task.cancel()
                pytest.fail("Lifecycle subscriptions did not stop after cancellation")
            with suppress(asyncio.CancelledError):
                task.result()


def test_missing_signal_and_owner_replacement(addresses: tuple[str, str]) -> None:
    session, system = addresses

    async def run() -> None:
        events: list[str] = []
        statuses = []
        sleep = LoginManager(preparing=True)
        async with export(session, ScreenWithoutSignal()) as broken, export(system, sleep), observing(events, statuses) as log:
            await until(lambda: "screen monitor unavailable" in log.getvalue() and READY_SLEEP in log.getvalue())
            assert events == []
            sleep.PrepareForSleep(False)
            await until(lambda: events == ["system_resumed"])
            await broken.release_name(SCREEN)
            old, new = ScreenSaver(active=True), ScreenSaver(active=False)
            async with export(session, old) as old_bus:
                await until(lambda: READY_SCREEN in log.getvalue())
                await old_bus.release_name(SCREEN)
                async with export(session, new):
                    await until(lambda: log.getvalue().count(READY_SCREEN) == 2)
                    assert ("screen", None) in statuses[statuses.index(("screen", "locked")) + 1:]
                    assert statuses[-1] == ("screen", "unlocked")
                    old.ActiveChanged(True)
                    old.ActiveChanged(False)
                    new.ActiveChanged(True)
                    new.ActiveChanged(False)
                    await until(lambda: events[-1] == "screen_unlocked")
                    assert events == ["system_resumed", "screen_locked", "screen_unlocked"]

    with daemon(session), daemon(system):
        asyncio.run(run())


def test_cancel_releases_both_monitor_connections(addresses: tuple[str, str]) -> None:
    session, system = addresses

    async def run() -> None:
        async with export(session, ScreenSaver()) as screen, export(system, LoginManager()) as sleep:
            before_screen, before_sleep = await bus_names(screen), await bus_names(sleep)
            async with observing([]) as log:
                await until(lambda: READY_SCREEN in log.getvalue() and READY_SLEEP in log.getvalue())
                assert len(await bus_names(screen) - before_screen) == 1
                assert len(await bus_names(sleep) - before_sleep) == 1
            assert await bus_names(screen) == before_screen
            assert await bus_names(sleep) == before_sleep

    with daemon(session), daemon(system):
        asyncio.run(run())


def test_signal_supersedes_late_resume_snapshot(addresses: tuple[str, str]) -> None:
    session, system = addresses

    async def run() -> None:
        events: list[str] = []
        screen, sleep = ScreenSaver(active=True), LoginManager(preparing=True)
        async with export(session, screen) as bus, export(system, sleep), observing(events) as log:
            await until(lambda: READY_SCREEN in log.getvalue() and READY_SLEEP in log.getvalue())
            pending = asyncio.get_running_loop().create_future()

            def hold_query(msg: Message) -> bool:
                if (msg.message_type == MessageType.METHOD_CALL and msg.interface == SCREEN
                        and msg.member == "GetActive"):
                    pending.set_result(msg)
                    return True  # The mock will return the snapshot after a newer signal.
                return False

            bus.add_message_handler(hold_query)
            sleep.PrepareForSleep(False)
            query = await asyncio.wait_for(pending, timeout=5)
            bus.remove_message_handler(hold_query)
            snapshot = screen.active
            screen.ActiveChanged(False)
            await until(lambda: events == ["system_resumed", "screen_unlocked"])
            await bus.send(Message.new_method_return(query, "b", [snapshot]))
            screen.ActiveChanged(False)
            screen.ActiveChanged(True)
            # The owner change follows all earlier messages on this same connection.
            await bus.release_name(SCREEN)
            await until(lambda: "service owner changed" in log.getvalue())
            assert events == ["system_resumed", "screen_unlocked", "screen_locked"]

    with daemon(session), daemon(system):
        asyncio.run(run())


@pytest.mark.parametrize("source", ["screen", "sleep"])
def test_monitor_recovers_after_bus_restart(
    addresses: tuple[str, str], monkeypatch: pytest.MonkeyPatch, source: str,
) -> None:
    session, system = addresses
    monkeypatch.setattr(lifecycle, "RETRY_SECONDS", 0.05)
    if source == "screen":
        address, other = session, system
        replacement, survivor = ScreenSaver(active=True), LoginManager()
        transition, survivor_transition = replacement.ActiveChanged, survivor.PrepareForSleep
        ready, other_ready = READY_SCREEN, READY_SLEEP
        expected = ["system_suspended", "screen_unlocked", "screen_unlocked"]
    else:
        address, other = system, session
        replacement, survivor = LoginManager(preparing=True), ScreenSaver()
        transition, survivor_transition = replacement.PrepareForSleep, survivor.ActiveChanged
        ready, other_ready = READY_SLEEP, READY_SCREEN
        expected = ["screen_locked", "system_resumed", "system_resumed"]

    async def run() -> None:
        events: list[str] = []
        statuses = []
        async with export(other, survivor), observing(events, statuses) as log:
            await until(lambda: other_ready in log.getvalue() and "D-Bus connection failed" in log.getvalue())
            survivor_transition(True)
            await until(lambda: events == expected[:1])
            # Each new bus starts with the affected state already true. No historical event is added.
            for generation in (1, 2):
                if source == "screen":
                    replacement.active = True
                else:
                    replacement.preparing = True
                with daemon(address):
                    async with export(address, replacement):
                        await until(lambda: log.getvalue().count(ready) == generation)
                        baseline = "locked" if source == "screen" else "preparing"
                        history = [value for label, value in statuses if label == source]
                        assert history.count(baseline) == generation
                        assert history[-2:] == [None, baseline]
                        assert events == expected[:generation]
                        transition(False)
                        await until(lambda: events == expected[:generation + 1])

    with daemon(other):
        asyncio.run(run())


def test_replacement_supersedes_pending_initial_query(addresses: tuple[str, str]) -> None:
    session, system = addresses

    async def run() -> None:
        statuses, events = [], []
        async with export(session, ScreenSaver(active=True)) as old, export(system, LoginManager()):
            pending = asyncio.get_running_loop().create_future()

            def hold(msg: Message) -> bool:
                if msg.message_type == MessageType.METHOD_CALL and msg.interface == SCREEN and msg.member == "GetActive":
                    pending.set_result(msg)
                    return True
                return False

            old.add_message_handler(hold)
            async with observing(events, statuses) as log:
                query = await asyncio.wait_for(pending, timeout=3)
                await old.release_name(SCREEN)
                async with export(session, ScreenSaver(active=False)):
                    await old.send(Message.new_method_return(query, "b", [True]))
                    await until(lambda: READY_SCREEN in log.getvalue())
                    assert [v for s, v in statuses if s == "screen" and v is not None] == ["unlocked"]
                    assert ("screen", None) in statuses and events == []

    with daemon(session), daemon(system):
        asyncio.run(run())
