"""Receive activity on the user session bus and append it locally."""

import argparse
import asyncio
import fcntl
import os
import signal
import stat
import sys
import time
from collections.abc import Callable
from contextlib import suppress
from datetime import UTC, datetime
from pathlib import Path
from typing import BinaryIO
from uuid import uuid4

from dbus_next import BusType, Message, MessageType, NameFlag, RequestNameReply
from dbus_next.aio import MessageBus
from dbus_next.errors import AuthError, DBusError, InvalidAddressError
from dbus_next.service import ServiceInterface, method

from daytrace.events import SOURCES, WINDOW_EVENT_TYPES, WINDOW_TTL_SECONDS, Record, utc_millis
from daytrace.idle import run_idle_detector
from daytrace.lifecycle import DBUS, DBUS_PATH, run_lifecycle_monitor

BUS_NAME = "org.daytrace.Collector"
OBJECT_PATH = "/org/daytrace/Collector"
DEFAULT_IDLE_TIMEOUT = 300
MAX_IDLE_TIMEOUT = (2**32 - 1) // 1000  # Wayland timeout is a uint32 in milliseconds.



def utc_now() -> str:
    return datetime.now(UTC).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def boot_ms() -> int:
    return time.clock_gettime_ns(time.CLOCK_BOOTTIME) // 1_000_000


class Collector(ServiceInterface):
    """All callbacks and synchronous appends run on the service's single event loop."""

    def __init__(self, output: BinaryIO, on_failure: Callable[[], None] | None = None) -> None:
        super().__init__(BUS_NAME)
        self.output = output
        self.on_failure = on_failure
        self.run_id = str(uuid4())
        self.sequence = 0
        self.origin = 0
        self.accepting = False
        self.failed = False
        self.unavailable: set[str] = set()
        self.window_barrier = ""
        self.last_window = ""
        self.expiry: asyncio.TimerHandle | None = None
        self.window_deadline: int | None = None

    def start(self) -> bool:
        if self.sequence or self.failed:
            return False
        self.origin = boot_ms()
        self.accepting = True
        self.window_barrier = utc_now()
        if not self._append("collector_started", "collector", at=self.window_barrier):
            return False
        self.source_status("window", None)
        return not self.failed

    def close(self) -> None:
        self.accepting = False
        if self.expiry is not None:
            self.expiry.cancel()
            self.expiry = None

    def stop(self) -> None:
        self._append("collector_stopped", "collector")
        self.close()

    @method(name="RecordEvent")
    def record_event(self, timestamp: 's', event_type: 's', app: 's', title: 's') -> 'b':
        if event_type not in WINDOW_EVENT_TYPES:
            return False
        return self._window(timestamp, event_type, app, title)

    @method(name="WindowSnapshot")
    def window_snapshot(self, timestamp: 's', state: 's', app: 's', title: 's') -> 'b':
        # A narrow window-only IPC. "cleared" denotes a focus signal with a null window.
        if state == "cleared" and not app and not title:
            return self._window(timestamp, "window_cleared", "", "")
        on_load = state in {"initial_none", "initial_unknown"}
        if on_load:
            state = state.removeprefix("initial_")
        if state not in {"present", "none", "unknown"}:
            return False
        return self._window(timestamp, "source_snapshot", app, title, state, on_load=on_load)

    def _window(self, timestamp: str, kind: str, app: str, title: str, state: str | None = None,
                *, on_load: bool = False) -> bool:
        try:
            stamp = utc_millis(timestamp)
        except ValueError:
            return False
        now = utc_now()
        if self.window_deadline is not None and boot_ms() >= self.window_deadline:
            self.mark_unavailable("window", now)
        age = (datetime.fromisoformat(now) - datetime.fromisoformat(stamp)).total_seconds()
        current = (0 <= age < WINDOW_TTL_SECONDS and stamp > self.window_barrier and stamp >= self.last_window)
        if not self._append(kind, "window", app=app, title=title, stamp=stamp, at=now, state=state,
                            current=current, on_load=on_load or None):
            return False
        if current:
            self.last_window = stamp
            self.unavailable.discard("window")
            if self.expiry is not None:
                self.expiry.cancel()
            remaining = WINDOW_TTL_SECONDS - age
            self.window_deadline = boot_ms() + round(remaining * 1000)
            self.expiry = asyncio.get_running_loop().call_later(remaining, self.mark_unavailable, "window")
        return True

    def record_state(self, event_type: str) -> None:
        source = SOURCES[event_type]
        now = utc_now()
        if self._append(event_type, source, at=now):
            self.mark_unavailable("window", now)

    def mark_unavailable(self, source: str, at: str | None = None) -> None:
        at = at or utc_now()
        if source == "window":
            self.window_barrier = max(self.window_barrier, at)
            self.window_deadline = None
            if self.expiry is not None:
                self.expiry.cancel()
                self.expiry = None
        if source not in self.unavailable and self._append("source_unavailable", source, at=at):
            self.unavailable.add(source)

    def source_status(self, source: str, state: str | None) -> None:
        if state is None:
            self.mark_unavailable(source)
            return
        now = utc_now()
        if self._append("source_snapshot", source, at=now, state=state):
            self.unavailable.discard(source)
            self.mark_unavailable("window", now)

    def _append(self, kind: str, source: str, *, app: str = "", title: str = "", stamp: str | None = None,
                at: str | None = None, state: str | None = None, current: bool | None = None,
                on_load: bool | None = None) -> bool:
        if not self.accepting:
            return False
        at = at or utc_now()
        try:
            line = Record(timestamp=stamp or at, event_type=kind, app=app, title=title,
                          schema_version=1, run_id=self.run_id, sequence=self.sequence + 1,
                          observed_at=at, elapsed_ms=boot_ms() - self.origin, source=source,
                          state=state, current=current, on_load=on_load).json_line()
        except ValueError:
            return False
        try:
            end = self.output.seek(0, os.SEEK_END)
            try:
                if self.output.write(line) != len(line):
                    raise OSError("short write")
            except OSError:
                self.output.truncate(end)
                raise
        except (OSError, ValueError):
            self.failed = True
            self.close()
            print("DayTrace could not write the activity file.", file=sys.stderr)
            if self.on_failure is not None:
                self.on_failure()
            return False
        self.sequence += 1
        return True


def open_output(path: Path) -> BinaryIO:
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    fd = os.open(path, os.O_RDWR | os.O_APPEND | os.O_CREAT | os.O_NOFOLLOW | os.O_NONBLOCK, 0o600)
    try:
        info = os.fstat(fd)
        if not stat.S_ISREG(info.st_mode) or info.st_mode & 0o077 or info.st_uid != os.geteuid():
            raise OSError("activity output must be a private regular file")
        return os.fdopen(fd, "a+b", buffering=0)
    except BaseException:
        os.close(fd)
        raise


async def serve(output: BinaryIO, idle_timeout: int = DEFAULT_IDLE_TIMEOUT) -> int:
    bus = await MessageBus(bus_type=BusType.SESSION).connect()
    loop = asyncio.get_running_loop()
    signals = (signal.SIGINT, signal.SIGTERM)
    write_failed = asyncio.Event()
    collector = Collector(output, write_failed.set)

    async def disconnect_failed_writer() -> None:
        await write_failed.wait()
        # Queue ReleaseName behind the rejecting method reply before closing the socket.
        with suppress(DBusError, OSError, EOFError, TimeoutError):
            await asyncio.wait_for(bus.release_name(BUS_NAME), timeout=2)
        if bus.connected:
            bus.disconnect()

    stopping = False

    def shutdown() -> None:
        nonlocal stopping
        stopping = True
        if bus.connected:
            collector.stop()
            bus.disconnect()

    retired_owners: set[str] = set()

    def kwin_owner(msg: Message) -> Message | None:
        if (msg.message_type == MessageType.SIGNAL and msg.sender == DBUS and msg.path == DBUS_PATH
                and msg.interface == DBUS and msg.member == "NameOwnerChanged" and msg.signature == "sss"
                and msg.body[0] == "org.kde.KWin"):
            old, new = msg.body[1:]
            if old:
                retired_owners.add(old)
                collector.mark_unavailable("window")
            retired_owners.discard(new)
        if (msg.message_type == MessageType.METHOD_CALL and msg.sender in retired_owners
                and msg.path == OBJECT_PATH and msg.interface == BUS_NAME
                and msg.member in {"WindowSnapshot", "RecordEvent"}):
            return Message.new_method_return(msg, "b", [False])
        return None

    for sig in signals:
        loop.add_signal_handler(sig, shutdown)
    try:
        bus.add_message_handler(kwin_owner)
        rule = (f"type='signal',sender='{DBUS}',path='{DBUS_PATH}',interface='{DBUS}',"
                "member='NameOwnerChanged',arg0='org.kde.KWin'")
        match = await bus.call(Message(destination=DBUS, path=DBUS_PATH, interface=DBUS,
                                       member="AddMatch", signature="s", body=[rule]))
        if match.message_type != MessageType.METHOD_RETURN:
            return 1
        bus.export(OBJECT_PATH, collector)
        reply = await bus.request_name(BUS_NAME, NameFlag.DO_NOT_QUEUE)
        if reply != RequestNameReply.PRIMARY_OWNER:
            print("DayTrace could not acquire its D-Bus name. Check for another collector.", file=sys.stderr)
            return 1
        try:
            fcntl.flock(output, fcntl.LOCK_EX | fcntl.LOCK_NB)
            end = output.seek(0, os.SEEK_END)
            if end and os.pread(output.fileno(), 1, end - 1) != b"\n":
                raise OSError("incomplete last line")
        except OSError:
            print("DayTrace needs an unlocked activity file with a complete final line.", file=sys.stderr)
            return 1
        if stopping or not collector.start():
            return 1
        print("DayTrace is listening on the session bus.", file=sys.stderr)
        observers = (
            asyncio.create_task(disconnect_failed_writer()),
            asyncio.create_task(run_idle_detector(idle_timeout, collector.record_state, collector.source_status)),
            asyncio.create_task(run_lifecycle_monitor(collector.record_state, collector.source_status)),
        )
        try:
            await bus.wait_for_disconnect()
        finally:
            collector.close()
            for task in observers:
                task.cancel()
            await asyncio.gather(*observers, return_exceptions=True)
        return 0 if stopping and not collector.failed else 1
    finally:
        collector.close()
        for sig in signals:
            loop.remove_signal_handler(sig)
        if bus.connected:
            bus.disconnect()
            await bus.wait_for_disconnect()


def idle_timeout_seconds(value: str) -> int:
    try:
        seconds = int(value)
    except ValueError:
        raise argparse.ArgumentTypeError("idle timeout must be an integer number of seconds") from None
    if not 1 <= seconds <= MAX_IDLE_TIMEOUT:
        raise argparse.ArgumentTypeError(f"idle timeout must be between 1 and {MAX_IDLE_TIMEOUT} seconds")
    return seconds


def main() -> int:
    state_home = Path(os.environ.get("XDG_STATE_HOME") or Path.home() / ".local/state")
    parser = argparse.ArgumentParser(description="Collect DayTrace activity on the session bus.",
                                     epilog="Offline analysis: daytrace replay --help")
    parser.add_argument("--output", type=Path, default=state_home / "daytrace/events.jsonl",
                        help="local JSON Lines activity file")
    parser.add_argument("--idle-timeout", type=idle_timeout_seconds, default=DEFAULT_IDLE_TIMEOUT,
                        metavar="SECONDS", help="input idle threshold in seconds (default: %(default)s)")
    args = parser.parse_args()

    try:
        output = open_output(args.output)
    except OSError:
        print("DayTrace could not open a private activity file.", file=sys.stderr)
        return 1
    try:
        with output:
            return asyncio.run(serve(output, args.idle_timeout))
    except KeyboardInterrupt:
        return 0
    except (AuthError, DBusError, InvalidAddressError, OSError, EOFError):
        print("DayTrace lost or could not open the session bus.", file=sys.stderr)
        return 1
