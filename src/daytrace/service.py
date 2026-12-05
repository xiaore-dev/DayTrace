"""Receive activity on the user session bus and append it locally."""

import argparse
import asyncio
import os
import signal
import stat
import sys
from datetime import UTC, datetime
from pathlib import Path
from typing import BinaryIO

from dbus_next import BusType, NameFlag, RequestNameReply
from dbus_next.aio import MessageBus
from dbus_next.errors import AuthError, DBusError, InvalidAddressError
from dbus_next.service import ServiceInterface, method

from daytrace.events import ActivityEvent, WINDOW_EVENT_TYPES
from daytrace.idle import run_idle_detector
from daytrace.lifecycle import run_lifecycle_monitor

BUS_NAME = "org.daytrace.Collector"
OBJECT_PATH = "/org/daytrace/Collector"
DEFAULT_IDLE_TIMEOUT = 300
MAX_IDLE_TIMEOUT = (2**32 - 1) // 1000  # Wayland timeout is a uint32 in milliseconds.


class Collector(ServiceInterface):
    def __init__(self, output: BinaryIO) -> None:
        super().__init__(BUS_NAME)
        self.output = output

    @method(name="RecordEvent")
    def record_event(self, timestamp: 's', event_type: 's', app: 's', title: 's') -> 'b':
        # dbus-next reads D-Bus signatures from these annotations.
        if event_type not in WINDOW_EVENT_TYPES:
            return False
        return self._append(timestamp, event_type, app, title)

    def record_state(self, event_type: str) -> None:
        timestamp = datetime.now(UTC).isoformat(timespec="milliseconds")
        self._append(timestamp, event_type, "", "")

    def _append(self, timestamp: str, event_type: str, app: str, title: str) -> bool:
        try:
            line = ActivityEvent(timestamp, event_type, app, title).json_line()
        except ValueError:
            return False

        try:
            end = self.output.seek(0, os.SEEK_END)
            if self.output.write(line) != len(line):
                self.output.truncate(end)
                raise OSError("short write")
        except OSError:
            print("DayTrace could not write the activity file.", file=sys.stderr)
            return False
        return True


def open_output(path: Path) -> BinaryIO:
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    fd = os.open(path, os.O_WRONLY | os.O_APPEND | os.O_CREAT | os.O_NOFOLLOW | os.O_NONBLOCK, 0o600)
    try:
        info = os.fstat(fd)
        if not stat.S_ISREG(info.st_mode) or info.st_mode & 0o077 or info.st_uid != os.geteuid():
            raise OSError("activity output must be a private regular file")
        return os.fdopen(fd, "ab", buffering=0)
    except BaseException:
        os.close(fd)
        raise


async def serve(output: BinaryIO, idle_timeout: int = DEFAULT_IDLE_TIMEOUT) -> int:
    bus = await MessageBus(bus_type=BusType.SESSION).connect()
    loop = asyncio.get_running_loop()
    signals = (signal.SIGINT, signal.SIGTERM)
    for sig in signals:
        loop.add_signal_handler(sig, bus.disconnect)

    try:
        collector = Collector(output)
        bus.export(OBJECT_PATH, collector)
        reply = await bus.request_name(BUS_NAME, NameFlag.DO_NOT_QUEUE)
        if reply != RequestNameReply.PRIMARY_OWNER:
            print("DayTrace could not acquire its D-Bus name. Check for another collector.", file=sys.stderr)
            return 1
        print("DayTrace is listening on the session bus.", file=sys.stderr)
        observers = (
            asyncio.create_task(run_idle_detector(idle_timeout, collector.record_state)),
            asyncio.create_task(run_lifecycle_monitor(collector.record_state)),
        )
        try:
            await bus.wait_for_disconnect()
        finally:
            for task in observers:
                task.cancel()
            await asyncio.gather(*observers, return_exceptions=True)
        return 0
    finally:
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
    parser = argparse.ArgumentParser(description="Collect DayTrace activity on the session bus.")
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
