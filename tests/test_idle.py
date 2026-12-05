import asyncio
import sys
from unittest.mock import AsyncMock, MagicMock, Mock, call

import pytest
from pywayland.protocol.ext_idle_notify_v1 import ExtIdleNotifierV1
from pywayland.protocol.wayland import WlSeat

from daytrace import idle


def test_transition_events_require_a_known_state_and_a_change() -> None:
    events = []
    detector = idle.IdleDetector(events.append, Mock())
    assert detector.state is idle.IdleState.UNKNOWN
    detector.idled()
    detector.resumed()
    assert events == []

    detector.state = idle.IdleState.ACTIVE
    detector.resumed()
    detector.idled()
    detector.idled()
    assert detector.state is idle.IdleState.IDLE
    assert events == ["idle_started"]

    detector.resumed()
    detector.resumed()
    assert detector.state is idle.IdleState.ACTIVE
    assert events == ["idle_started", "idle_ended"]


@pytest.fixture
def display(monkeypatch: pytest.MonkeyPatch) -> MagicMock:
    display = MagicMock()
    display.__enter__.return_value = display
    display.get_registry.return_value.dispatcher = {}
    monkeypatch.setattr("pywayland.client.Display", lambda: display)
    return display


@pytest.mark.parametrize(("advertised", "bound", "method_name"), [
    (1, 1, "get_idle_notification"),
    (2, 2, "get_input_idle_notification"),
    (3, 2, "get_input_idle_notification"),
])
def test_wayland_subscription_and_global_removal(
    display: MagicMock, monkeypatch: pytest.MonkeyPatch, advertised: int, bound: int, method_name: str,
) -> None:
    detector = idle.IdleDetector(Mock(), Mock())
    registry = display.get_registry()
    seat, notifier = Mock(), Mock()
    registry.bind.side_effect = [seat, notifier]
    notification = getattr(notifier, method_name).return_value
    notification.dispatcher = {}

    async def sync(_display: MagicMock) -> None:
        if registry.bind.called:
            return
        announce_global = registry.dispatcher["global"]
        announce_global(registry, 10, "wl_seat", 11)
        announce_global(registry, 11, "wl_seat", 9)
        announce_global(registry, 12, "ext_idle_notifier_v1", advertised)

    def remove_seats(_display: MagicMock) -> None:
        registry.dispatcher["global_remove"](registry, 11)
        assert detector.state is idle.IdleState.ACTIVE
        notification.dispatcher["idled"](notification)
        registry.dispatcher["global_remove"](registry, 10)
        notification.dispatcher["resumed"](notification)
        assert detector.state is idle.IdleState.UNKNOWN

    monkeypatch.setattr(idle, "_sync", sync)
    monkeypatch.setattr(idle, "_receive", AsyncMock(side_effect=remove_seats))
    with pytest.raises(idle._Unavailable, match="removed"):
        asyncio.run(idle._observe(detector, 10))

    assert registry.bind.call_args_list == [call(10, WlSeat, 1), call(12, ExtIdleNotifierV1, bound)]
    assert notifier.method_calls == [getattr(call, method_name)(10000, seat)]
    detector.status.assert_called_once_with("idle", "active")
    detector.emit.assert_called_once_with("idle_started")
    display.__exit__.assert_called_once()


@pytest.mark.parametrize(("advertised", "error"), [
    ("wl_seat", "ext-idle-notify-v1 is not advertised"),
    ("ext_idle_notifier_v1", "No Wayland seat is advertised"),
])
def test_missing_global_leaves_state_unknown(
    display: MagicMock, monkeypatch: pytest.MonkeyPatch, advertised: str, error: str,
) -> None:
    detector = idle.IdleDetector(Mock(), Mock())
    registry = display.get_registry()

    async def sync(_display: MagicMock) -> None:
        registry.dispatcher["global"](registry, 10, advertised, 1)

    monkeypatch.setattr(idle, "_sync", sync)
    with pytest.raises(idle._Unavailable, match=error):
        asyncio.run(idle._observe(detector, 10))

    assert detector.state is idle.IdleState.UNKNOWN
    detector.emit.assert_not_called()
    registry.bind.assert_not_called()
    display.__exit__.assert_called_once()


def test_disconnect_and_shutdown_do_not_invent_a_resume(
    monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str],
) -> None:
    status = Mock()
    subscriptions = []
    events = []
    retried = asyncio.Event()

    async def observe(detector: idle.IdleDetector, _seconds: int) -> None:
        assert detector.state is idle.IdleState.UNKNOWN
        subscriptions.append(detector)
        detector.state = idle.IdleState.ACTIVE
        detector.idled()
        if len(subscriptions) == 1:
            raise OSError("synthetic connection failure")
        retried.set()
        await asyncio.Future()

    async def run() -> None:
        task = asyncio.create_task(idle.run_idle_detector(10, events.append, status))
        try:
            await asyncio.wait_for(retried.wait(), timeout=1)
        finally:
            task.cancel()
            with pytest.raises(asyncio.CancelledError):
                await task

    monkeypatch.setattr(idle, "RETRY_SECONDS", 0)
    monkeypatch.setattr(idle, "_observe", observe)
    asyncio.run(run())
    assert subscriptions[0] is not subscriptions[1]
    subscriptions[0].idled()
    status.assert_called_once_with("idle", None)
    assert subscriptions[-1].state is idle.IdleState.UNKNOWN
    assert events == ["idle_started", "idle_started"]
    assert capsys.readouterr().err == (
        "DayTrace idle detection unavailable: Wayland connection failed. Retrying in 0 seconds.\n"
    )


def test_missing_extension_reports_an_error_without_emitting(
    monkeypatch: pytest.MonkeyPatch, capsys: pytest.CaptureFixture[str],
) -> None:
    monkeypatch.setitem(sys.modules, "pywayland.protocol.ext_idle_notify_v1", None)
    emit = Mock()
    status = Mock()
    asyncio.run(idle.run_idle_detector(10, emit, status))
    status.assert_called_once_with("idle", None)
    emit.assert_not_called()
    assert capsys.readouterr().err == "DayTrace idle detection unavailable: PyWayland idle binding is missing.\n"


def test_idle_before_sync_ack_is_only_a_baseline(display: MagicMock, monkeypatch: pytest.MonkeyPatch) -> None:
    detector = idle.IdleDetector(Mock(), Mock())
    registry = display.get_registry()
    notifier = Mock()
    registry.bind.side_effect = [Mock(), notifier]
    notification = notifier.get_input_idle_notification.return_value
    notification.dispatcher = {}

    async def sync(_display: MagicMock) -> None:
        if registry.bind.called:
            notification.dispatcher["idled"](notification)
        else:
            registry.dispatcher["global"](registry, 1, "wl_seat", 1)
            registry.dispatcher["global"](registry, 2, "ext_idle_notifier_v1", 2)

    monkeypatch.setattr(idle, "_sync", sync)
    monkeypatch.setattr(idle, "_receive", AsyncMock(side_effect=OSError))
    with pytest.raises(OSError):
        asyncio.run(idle._observe(detector, 1))
    detector.status.assert_called_once_with("idle", "idle")
    detector.emit.assert_not_called()
