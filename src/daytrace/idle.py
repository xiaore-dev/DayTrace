"""Observe compositor idle notifications for one Wayland seat."""

import asyncio
import sys
from collections.abc import Callable
from enum import Enum
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from pywayland.client import Display

RETRY_SECONDS = 30


class IdleState(Enum):
    UNKNOWN = "unknown"
    ACTIVE = "active"
    IDLE = "idle"


class IdleDetector:
    def __init__(self, emit: Callable[[str], None], status: Callable[[str, str | None], None]) -> None:
        self.state = IdleState.UNKNOWN
        self.emit = emit
        self.status = status

    def idled(self) -> None:
        if self.state is IdleState.ACTIVE:
            self.state = IdleState.IDLE
            self.emit("idle_started")

    def resumed(self) -> None:
        if self.state is IdleState.IDLE:
            self.state = IdleState.ACTIVE
            self.emit("idle_ended")


class _Unavailable(Exception):
    """Only fixed messages from registry checks may be logged."""


async def _receive(display: "Display") -> None:
    # This connection has a single reader. Wait for the fd before reading.
    loop = asyncio.get_running_loop()
    fd = display.get_fd()
    readable = asyncio.Event()
    loop.add_reader(fd, readable.set)
    try:
        await readable.wait()
    finally:
        loop.remove_reader(fd)
    display.read()
    display.dispatch()


async def _sync(display: "Display") -> None:
    """Wait for the compositor's acknowledgement without blocking D-Bus."""
    done = asyncio.Event()
    callback = display.sync()
    callback.dispatcher["done"] = lambda _proxy, _serial: done.set()
    try:
        if display.flush() < 0:
            raise OSError("Wayland flush failed")
        async with asyncio.timeout(5):
            while not done.is_set():
                await _receive(display)
    finally:
        callback.destroy()


async def _observe(detector: IdleDetector, seconds: int) -> None:
    # Keep window collection available if a platform lacks the extension binding.
    from pywayland.client import Display
    from pywayland.protocol.ext_idle_notify_v1 import ExtIdleNotifierV1
    from pywayland.protocol.wayland import WlSeat

    globals_: dict[str, tuple[int, int]] = {}
    withdrawn = False

    def announced(_registry, name: int, interface: str, version: int) -> None:
        if interface in (WlSeat.name, ExtIdleNotifierV1.name):
            globals_.setdefault(interface, (name, version))

    def removed(_registry, name: int) -> None:
        nonlocal withdrawn
        if any(selected == name for selected, _version in globals_.values()):
            withdrawn = True
            detector.state = IdleState.UNKNOWN

    with Display() as display:
        registry = display.get_registry()
        registry.dispatcher["global"] = announced
        registry.dispatcher["global_remove"] = removed
        await _sync(display)
        if ExtIdleNotifierV1.name not in globals_:
            raise _Unavailable("ext-idle-notify-v1 is not advertised.")
        if WlSeat.name not in globals_:
            raise _Unavailable("No Wayland seat is advertised.")
        if withdrawn:
            raise _Unavailable("Wayland seat or notifier was removed.")

        seat = registry.bind(globals_[WlSeat.name][0], WlSeat, 1)
        name, advertised_version = globals_[ExtIdleNotifierV1.name]
        version = min(2, advertised_version)
        notifier = registry.bind(name, ExtIdleNotifierV1, version)
        if version == 2:
            if not hasattr(notifier, "get_input_idle_notification"):
                raise ImportError("missing input idle binding")
            notification = notifier.get_input_idle_notification(seconds * 1000, seat)
            mode = "DayTrace idle detection ready: input idle (v2)."
        else:
            notification = notifier.get_idle_notification(seconds * 1000, seat)
            mode = "DayTrace idle detection ready: compositor idle (v1, respects idle inhibitors)."
        # Notifications may arrive in the same dispatch as the sync acknowledgement.
        # Fold those into the first confirmed baseline.
        pending = IdleState.ACTIVE

        def observe(idle: bool) -> None:
            nonlocal pending
            if withdrawn:
                return
            if detector.state is IdleState.UNKNOWN:
                pending = IdleState.IDLE if idle else IdleState.ACTIVE
            elif idle:
                detector.idled()
            else:
                detector.resumed()

        notification.dispatcher["idled"] = lambda _proxy: observe(True)
        notification.dispatcher["resumed"] = lambda _proxy: observe(False)
        await _sync(display)
        if not withdrawn:
            detector.state = pending
            detector.status("idle", pending.value)
            print(mode, file=sys.stderr)
        while not withdrawn:
            await _receive(display)
        raise _Unavailable("Wayland seat or notifier was removed.")


async def run_idle_detector(timeout_seconds: int, emit: Callable[[str], None],
                            status: Callable[[str, str | None], None]) -> None:
    while True:
        detector = IdleDetector(emit, status)
        try:
            await _observe(detector, timeout_seconds)
        except ImportError:
            status("idle", None)
            print("DayTrace idle detection unavailable: PyWayland idle binding is missing.", file=sys.stderr)
            return
        except _Unavailable as exc:
            reason = str(exc)
        except Exception:
            # Binding/transport errors may carry platform data; keep diagnostics fixed.
            reason = "Wayland connection failed."
        finally:
            detector.state = IdleState.UNKNOWN
        status("idle", None)
        print(f"DayTrace idle detection unavailable: {reason} Retrying in {RETRY_SECONDS} seconds.",
              file=sys.stderr)
        await asyncio.sleep(RETRY_SECONDS)
