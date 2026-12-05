"""Receive activity on the user session bus and append it locally."""

import argparse
import asyncio
import os
import signal
import stat
import sys
from pathlib import Path
from typing import BinaryIO

from dbus_next import BusType, NameFlag, RequestNameReply
from dbus_next.aio import MessageBus
from dbus_next.errors import AuthError, DBusError, InvalidAddressError
from dbus_next.service import ServiceInterface, method

from daytrace.events import ActivityEvent

BUS_NAME = "org.daytrace.Collector"
OBJECT_PATH = "/org/daytrace/Collector"


class Collector(ServiceInterface):
    def __init__(self, output: BinaryIO) -> None:
        super().__init__(BUS_NAME)
        self.output = output

    @method(name="RecordEvent")
    def record_event(self, timestamp: 's', event_type: 's', app: 's', title: 's') -> 'b':
        # dbus-next reads D-Bus signatures from these annotations.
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


async def serve(output: BinaryIO) -> int:
    bus = await MessageBus(bus_type=BusType.SESSION).connect()
    loop = asyncio.get_running_loop()
    signals = (signal.SIGINT, signal.SIGTERM)
    for sig in signals:
        loop.add_signal_handler(sig, bus.disconnect)

    try:
        bus.export(OBJECT_PATH, Collector(output))
        reply = await bus.request_name(BUS_NAME, NameFlag.DO_NOT_QUEUE)
        if reply != RequestNameReply.PRIMARY_OWNER:
            print("DayTrace could not acquire its D-Bus name. Check for another collector.", file=sys.stderr)
            return 1
        print("DayTrace is listening on the session bus.", file=sys.stderr)
        await bus.wait_for_disconnect()
        return 0
    finally:
        for sig in signals:
            loop.remove_signal_handler(sig)
        if bus.connected:
            bus.disconnect()
            await bus.wait_for_disconnect()


def main() -> int:
    state_home = Path(os.environ.get("XDG_STATE_HOME") or Path.home() / ".local/state")
    parser = argparse.ArgumentParser(description="Collect DayTrace activity on the session bus.")
    parser.add_argument("--output", type=Path, default=state_home / "daytrace/events.jsonl",
                        help="local JSON Lines activity file")
    args = parser.parse_args()

    try:
        output = open_output(args.output)
    except OSError:
        print("DayTrace could not open a private activity file.", file=sys.stderr)
        return 1
    try:
        with output:
            return asyncio.run(serve(output))
    except KeyboardInterrupt:
        return 0
    except (AuthError, DBusError, InvalidAddressError, OSError, EOFError):
        print("DayTrace lost or could not open the session bus.", file=sys.stderr)
        return 1
