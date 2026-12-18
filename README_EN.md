<div align="center">

# DayTrace

[![Version](https://img.shields.io/badge/version-0.0.4-blue.svg)](https://github.com/xiaore-dev/DayTrace/releases)
[![Python](https://img.shields.io/badge/python-3.12+-yellow.svg)](https://www.python.org/)
[![License](https://img.shields.io/badge/license-MIT-green.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Linux%20%7C%20Android-lightgrey.svg)]()
[![Status](https://img.shields.io/badge/status-prototype-orange.svg)]()

**Local activity tracker that records your digital life across platforms.**

DayTrace collects window activity, input idle state, screen lock and system sleep events locally, writing them to JSONL files. Your data stays on your device — no cloud, no network required.

[中文](README.md) | **English**

</div>

---

## Screenshots

### Android

<div align="center">
  <img src="docs/images/android-home.png" alt="Home" width="280">
  <img src="docs/images/android-timeline.png" alt="Timeline" width="280">
  <img src="docs/images/android-apps.png" alt="Apps" width="280">
</div>

*Home statistics, Timeline, App ranking*

### Linux

```bash
$ daytrace replay --input events.jsonl
┌────────────────────────────────────────────┐
│ Overview                                   │
├────────────────────────────────────────────┤
│ Runs: 3                                    │
│ Coverage: 2h 15m 30s                       │
│ Events: 127                                │
└────────────────────────────────────────────┘
```

---

## Why DayTrace?

Many activity trackers require subscriptions, cloud sync, or send your data to remote servers. DayTrace follows different principles:

- **Local-first** — Data stored in local files, works offline
- **Privacy-controlled** — Window titles only written to your specified file, logs contain no event fields
- **Open-source** — Code is public and auditable
- **Cross-platform** — Linux (KDE Wayland) and Android support

## Features

### Linux

| Feature | Description |
|---------|-------------|
| Window Activity | KWin script captures foreground window title and app name |
| Input Idle | Wayland `ext_idle_notifier_v1` protocol detects no-input state |
| Screen Lock | KScreenLocker D-Bus monitors lock/unlock |
| System Sleep | logind D-Bus monitors suspend/resume |
| Offline Analysis | CLI replay to view activity sessions, state duration, app rankings |

### Android

| Feature | Description |
|---------|-------------|
| Home Stats | Active/idle/locked/unknown duration, 24-hour activity chart, Top 5 apps |
| Timeline | Vertical timeline with filter and detail expansion |
| App Ranking | Sorted by usage time with app icons |
| Settings | Permission status check, version info |

## Quick Start

### Linux (KDE Wayland)

Requirements: Python 3.12+, uv, `qdbus6`, KDE Plasma 6 Wayland session.

```bash
# Install dependencies
uv sync --locked

# Start collector
uv run --locked daytrace

# Load KWin script (in another terminal of the same session)
script_id=$(qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript "$PWD/kwin/daytrace.js" daytrace)
if [[ "$script_id" =~ ^[0-9]+$ ]]; then
    qdbus6 org.kde.KWin "/Scripting/Script${script_id}" org.kde.kwin.Script.run
fi
```

Data is written to `${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl`.

### Offline Analysis

```bash
# View overview and statistics
uv run --locked daytrace replay --input /path/to/events.jsonl

# View sessions and window titles
uv run --locked daytrace replay --input /path/to/events.jsonl --sessions --show-titles
```

### Android

```bash
# Build requires JAVA_HOME and ANDROID_HOME
cd android
./gradlew :app:assembleDebug

# APK location
# android/app/build/outputs/apk/debug/app-debug.apk
```

**Permissions**: `PACKAGE_USAGE_STATS` (usage stats), `QUERY_ALL_PACKAGES` (query apps, Android 11+)

## Data Format

Default output: `${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl`

One JSON record per line:

```jsonl
{"timestamp":"2026-12-05T02:00:10.123Z","event_type":"window_activated","app":"example","title":"Example Window","schema_version":1,"run_id":"7454f898-761b-4b00-a501-877f066f9501","sequence":7,"observed_at":"2026-12-05T02:00:10.127Z","elapsed_ms":10127,"source":"window","current":true}
```

See [Event Contract ADR](docs/adr/0004-event-contract.md) for full field documentation.

## Limitations

- Events from KWin may be lost while collector is offline; no replay on recovery
- Android UsageStatsManager API does not provide window titles
- Android app currently supports today's data only
- Long-running stability not yet verified

See [Test Plan](docs/TEST_PLAN.md) for details.

## Tech Stack

### Linux

| Category | Tech |
|----------|------|
| Language | Python 3.12+ |
| Package Manager | uv |
| D-Bus | dbus-next |
| Wayland | PyWayland |
| Storage | JSONL files |

### Android

| Category | Tech |
|----------|------|
| Language | Kotlin |
| UI | Jetpack Compose + Material 3 |
| Architecture | MVVM + Repository |
| Async | Coroutines + Flow |
| Storage | JSONL files |

## Documentation

- [Product Requirements (PRD)](docs/PRD.md)
- [Tech Stack](docs/TECH_STACK.md)
- [Progress](docs/PROGRESS.md)
- [Test Plan](docs/TEST_PLAN.md)
- [Architecture Decision Records (ADR)](docs/adr/)

## Roadmap

| Stage | Status |
|-------|--------|
| v0.0.1 Activity Collection | ✅ Verified on real machine |
| v0.0.2 Input Idle Detection | ✅ Verified on real desktop |
| v0.0.3 Session Lifecycle | ✅ Verified on real desktop |
| v0.0.4 Event Processing & Sessions | ✅ Stage A–D verified |
| Android UI Redesign | ✅ Complete |
| Local Timeline & Statistics | 📋 Planned |
| Local Summaries (daily/weekly reports via local model) | 📋 Planned |

See [ROADMAP.md](ROADMAP.md) for details.

## License

[MIT License](LICENSE)

## Contributing

Issues and Pull Requests welcome. Run `uv run --locked pytest` before submitting.

---

**Note**: DayTrace is a prototype under active development. Data formats and interfaces may change.
