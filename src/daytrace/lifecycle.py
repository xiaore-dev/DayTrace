"""Observe KDE screen-lock and logind sleep notifications on independent buses."""

import asyncio
import sys
from collections.abc import Callable
from contextlib import suppress
from dataclasses import dataclass

from dbus_next import BusType, Message, MessageType
from dbus_next.aio import MessageBus

DBUS = "org.freedesktop.DBus"
DBUS_PATH = "/org/freedesktop/DBus"
RETRY_SECONDS = 30
CALL_TIMEOUT = 5


@dataclass(frozen=True)
class _Source:
    label: str
    bus_type: BusType
    name: str
    path: str
    interface: str
    signal: str
    on: str
    off: str


SCREEN = _Source("screen", BusType.SESSION, "org.freedesktop.ScreenSaver", "/ScreenSaver",
                 "org.freedesktop.ScreenSaver", "ActiveChanged", "screen_locked", "screen_unlocked")
SLEEP = _Source("sleep", BusType.SYSTEM, "org.freedesktop.login1", "/org/freedesktop/login1",
                "org.freedesktop.login1.Manager", "PrepareForSleep", "system_suspended", "system_resumed")


class _MonitorBus(MessageBus):
    # dbus-next 0.2.3 retries empty reads forever if the daemon exits during authentication.
    async def _auth_readline(self) -> str:
        line = bytearray()
        while not line.endswith(b"\r\n"):
            chunk = await self._loop.sock_recv(self._sock, 2)
            if not chunk:
                raise EOFError("D-Bus authentication interrupted")
            line.extend(chunk)
        return line[:-2].decode()

    def _setup_socket(self) -> None:
        try:
            super()._setup_socket()
        except BaseException:
            if hasattr(self, "_stream"):
                self._stream.close()
                self._sock.close()
            raise

    def send(self, message: Message) -> asyncio.Future:
        # dbus-next's call() waits for the reply but drops its separate write future.
        # On a broken pipe, both futures report the same transport failure.
        written = super().send(message)
        written.add_done_callback(lambda done: None if done.cancelled() else done.exception())
        return written

    def close(self) -> None:
        # disconnect() shuts down the socket. Also release the stream/fd, including
        # when authentication failed before the library installed a reader.
        if not self._disconnected:
            self.disconnect()
            self._finalize()
        if self._disconnect_future.done() and not self._disconnect_future.cancelled():
            self._disconnect_future.exception()
        self._stream.close()
        self._sock.close()


async def _call(bus: MessageBus, message: Message, signature: str) -> Message:
    async with asyncio.timeout(CALL_TIMEOUT):
        reply = await bus.call(message)
    if (reply is None or reply.message_type != MessageType.METHOD_RETURN
            or reply.signature != signature or reply.sender != message.destination):
        raise ValueError("D-Bus request failed")
    return reply


async def _snapshot(bus: MessageBus, source: _Source, owner: str) -> bool:
    if source == SCREEN:
        reply = await _call(bus, Message(destination=owner, path=source.path,
                                        interface=source.interface, member="GetActive"), "b")
        return reply.body[0]
    reply = await _call(bus, Message(destination=owner, path=source.path,
                                    interface="org.freedesktop.DBus.Properties", member="Get",
                                    signature="ss", body=[source.interface, "PreparingForSleep"]), "v")
    variant = reply.body[0]
    if variant.signature != "b":
        raise ValueError("Invalid sleep property")
    return variant.value


class _Monitor:
    def __init__(self, source: _Source, emit: Callable[[str], None],
                 status: Callable[[str, str | None], None],
                 recheck_screen: Callable[[], None] | None = None) -> None:
        self.source = source
        self.emit = emit
        self.status = status
        self.recheck_screen = recheck_screen
        self.refresh = asyncio.Event()
        self.owner: str | None = None
        self.state: bool | None = None
        self.generation = 0
        self.signals = 0

    def _invalidate(self) -> None:
        self.owner = None
        self.state = None
        self.generation += 1
        self.status(self.source.label, None)

    def _observe(self, value: bool) -> None:
        previous, self.state = self.state, value
        if previous is not None and previous != value:
            self.emit(self.source.on if value else self.source.off)

    def _message(self, msg: Message) -> None:
        src = self.source
        if msg.message_type != MessageType.SIGNAL:
            return
        if (msg.sender == DBUS and msg.path == DBUS_PATH and msg.interface == DBUS
                and msg.member == "NameOwnerChanged" and msg.signature == "sss" and msg.body[0] == src.name):
            if self.state is not None:
                print(f"DayTrace {src.label} monitor unavailable: service owner changed.", file=sys.stderr)
            self._invalidate()
            self.refresh.set()
        elif (self.owner is not None and msg.sender == self.owner and msg.path == src.path
              and msg.interface == src.interface and msg.member == src.signal and msg.signature == "b"):
            self.signals += 1
            if self.state is not None:
                self._observe(msg.body[0])
            if not msg.body[0] and self.recheck_screen is not None:
                self.recheck_screen()

    async def _refresh(self, bus: MessageBus) -> None:
        src = self.source
        generation = self.generation
        if self.owner is None:
            reply = await _call(bus, Message(destination=DBUS, path=DBUS_PATH, interface=DBUS,
                                             member="GetNameOwner", signature="s", body=[src.name]), "s")
            owner = reply.body[0]
            node = await bus.introspect(owner, src.path, timeout=CALL_TIMEOUT)
            if not any(signal.name == src.signal and signal.signature == "b"
                       for iface in node.interfaces if iface.name == src.interface for signal in iface.signals):
                raise ValueError("Missing lifecycle signal")
            if generation != self.generation:
                return
            self.owner = owner

        # Ignore a delayed snapshot if an owner change or a newer signal raced the query.
        signals = self.signals
        value = await _snapshot(bus, src, self.owner)
        if self.generation != generation:
            return
        if signals != self.signals:
            if self.state is None:
                self.refresh.set()  # still need an uncontested initial baseline
            return
        first = self.state is None
        self._observe(value)
        if first:
            states = ("unlocked", "locked") if src == SCREEN else ("awake", "preparing")
            self.status(src.label, states[value])
            print(f"DayTrace {src.label} monitor ready.", file=sys.stderr)

    async def _connected(self, bus: MessageBus) -> None:
        src = self.source
        rules = [
            f"type='signal',sender='{DBUS}',path='{DBUS_PATH}',interface='{DBUS}',"
            f"member='NameOwnerChanged',arg0='{src.name}'",
            f"type='signal',sender='{src.name}',path='{src.path}',interface='{src.interface}',member='{src.signal}'",
        ]
        bus.add_message_handler(self._message)
        disconnected = asyncio.create_task(bus.wait_for_disconnect())
        disconnected.add_done_callback(lambda _: self.refresh.set())
        try:
            for rule in rules:
                await _call(bus, Message(destination=DBUS, path=DBUS_PATH, interface=DBUS,
                                         member="AddMatch", signature="s", body=[rule]), "")
            while bus.connected:
                self.refresh.clear()
                try:
                    await self._refresh(bus)
                except TimeoutError:
                    # An unanswered RPC still owns a dbus-next reply handler. Reconnect
                    # to discard it before retrying an unresponsive service.
                    raise
                except Exception:
                    # Remote errors (including malformed introspection) never reach logs.
                    self._invalidate()
                    if not bus.connected:
                        break
                    print(f"DayTrace {src.label} monitor unavailable: service or interface unavailable.",
                          file=sys.stderr)
                    with suppress(TimeoutError):
                        await asyncio.wait_for(self.refresh.wait(), RETRY_SECONDS)
                else:
                    await self.refresh.wait()
        finally:
            bus.remove_message_handler(self._message)
            if bus.connected:
                bus.disconnect()  # releasing this dedicated connection removes both matches
            # A concurrent daemon EOF must not replace cancellation during shutdown.
            with suppress(Exception):
                await disconnected

    async def run(self) -> None:
        while True:
            try:
                bus = _MonitorBus(bus_type=self.source.bus_type)
                try:
                    async with asyncio.timeout(CALL_TIMEOUT):
                        await bus.connect()
                    await self._connected(bus)
                finally:
                    bus.close()
            except Exception:
                # Constructors, authentication and disconnects raise different backend exceptions.
                pass
            self._invalidate()
            print(f"DayTrace {self.source.label} monitor unavailable: D-Bus connection failed.", file=sys.stderr)
            await asyncio.sleep(RETRY_SECONDS)


async def run_lifecycle_monitor(emit: Callable[[str], None], status: Callable[[str, str | None], None]) -> None:
    screen = _Monitor(SCREEN, emit, status)
    sleep = _Monitor(SLEEP, emit, status, screen.refresh.set)
    async with asyncio.TaskGroup() as tasks:
        tasks.create_task(screen.run())
        tasks.create_task(sleep.run())
