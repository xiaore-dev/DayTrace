<div align="center">

# DayTrace

[![Version](https://img.shields.io/badge/version-0.0.4-blue.svg)](https://github.com/xiaore-dev/DayTrace/releases)
[![Python](https://img.shields.io/badge/python-3.12+-yellow.svg)](https://www.python.org/)
[![License](https://img.shields.io/badge/license-MIT-green.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Linux%20%7C%20Android-lightgrey.svg)]()
[![Status](https://img.shields.io/badge/status-prototype-orange.svg)]()

**本地活动追踪器，跨平台记录你的数字生活。**

DayTrace 在本地采集窗口活动、输入空闲、锁屏和系统睡眠状态，写入 JSONL 文件。数据留在你的设备上，不联网，不依赖云服务。

**中文** | [English](README_EN.md)

</div>

---

## 截图

### Android 端

<div align="center">
  <img src="docs/images/android-home.png" alt="首页统计" width="280">
  <img src="docs/images/android-timeline.png" alt="时间线" width="280">
  <img src="docs/images/android-apps.png" alt="应用排行" width="280">
</div>

*首页统计、时间线、应用排行*

### Linux 端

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

## 为什么做 DayTrace？

市面上有很多活动追踪工具，但大多需要联网、订阅、或把数据发送到云端。DayTrace 的设计原则：

- **本地优先** — 数据写在本地文件，不联网也能用
- **隐私可控** — 标题只写入你指定的文件，日志不含事件字段
- **开源可审计** — 代码公开，可自行审查采集内容
- **跨平台** — Linux (KDE Wayland) 和 Android 双端支持

## 功能概览

### Linux 端

| 功能 | 说明 |
|------|------|
| 窗口活动 | KWin 脚本采集前台窗口标题和应用名 |
| 输入空闲 | Wayland `ext_idle_notifier_v1` 协议检测无输入状态 |
| 锁屏状态 | KScreenLocker D-Bus 监听锁屏/解锁 |
| 系统睡眠 | logind D-Bus 监听休眠/唤醒 |
| 离线分析 | 命令行回放，查看活动区间、状态时长、应用排行 |

### Android 端

| 功能 | 说明 |
|------|------|
| 首页统计 | 活跃/空闲/锁屏/未知时长、24小时活动图、Top 5 应用 |
| 时间线 | 纵向时间轴展示活动记录，支持筛选和展开详情 |
| 应用排行 | 按使用时长排序，显示应用图标 |
| 设置 | 权限状态检查、版本信息 |

## 快速开始

### Linux (KDE Wayland)

需要 Python 3.12+、uv、`qdbus6` 和 KDE Plasma 6 Wayland 用户会话。

```bash
# 安装依赖
uv sync --locked

# 启动采集器
uv run --locked daytrace

# 加载 KWin 脚本（同一会话的另一终端）
script_id=$(qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript "$PWD/kwin/daytrace.js" daytrace)
if [[ "$script_id" =~ ^[0-9]+$ ]]; then
    qdbus6 org.kde.KWin "/Scripting/Script${script_id}" org.kde.kwin.Script.run
fi
```

采集器启动后，数据写入 `${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl`。

### 离线分析

```bash
# 查看概览和统计
uv run --locked daytrace replay --input /path/to/events.jsonl

# 查看会话区间和窗口标题
uv run --locked daytrace replay --input /path/to/events.jsonl --sessions --show-titles
```

### Android

```bash
# 构建需要 JAVA_HOME 和 ANDROID_HOME
cd android
./gradlew :app:assembleDebug

# APK 位置
# android/app/build/outputs/apk/debug/app-debug.apk
```

**权限要求**：`PACKAGE_USAGE_STATS`（使用统计）、`QUERY_ALL_PACKAGES`（查询应用，Android 11+）

## 数据格式

默认输出文件：`${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl`

每行一条 JSON 记录，示例：

```jsonl
{"timestamp":"2026-12-05T02:00:10.123Z","event_type":"window_activated","app":"example","title":"示例窗口","schema_version":1,"run_id":"7454f898-761b-4b00-a501-877f066f9501","sequence":7,"observed_at":"2026-12-05T02:00:10.127Z","elapsed_ms":10127,"source":"window","current":true}
```

完整字段说明见 [事件契约 ADR](docs/adr/0004-event-contract.md)。

## 当前限制

- Collector 离线期间 KWin 发出的事件可能丢失，恢复后不会补发
- Android UsageStatsManager API 不提供窗口标题
- 当前仅支持今日数据（Android 端）
- 长期连续运行的稳定性尚未验证

详细限制见各端说明和 [测试计划](docs/TEST_PLAN.md)。

## 技术栈

### Linux 端

| 类别 | 技术 |
|------|------|
| 语言 | Python 3.12+ |
| 依赖管理 | uv |
| D-Bus | dbus-next |
| Wayland | PyWayland |
| 存储 | JSONL 文件 |

### Android 端

| 类别 | 技术 |
|------|------|
| 语言 | Kotlin |
| UI | Jetpack Compose + Material 3 |
| 架构 | MVVM + Repository |
| 异步 | Coroutines + Flow |
| 存储 | JSONL 文件 |

## 文档

- [产品需求文档 (PRD)](docs/PRD.md)
- [技术栈说明](docs/TECH_STACK.md)
- [开发进度](docs/PROGRESS.md)
- [测试计划](docs/TEST_PLAN.md)
- [架构决策记录 (ADR)](docs/adr/)

## 路线图

| 阶段 | 状态 |
|------|------|
| v0.0.1 活动采集 | ✅ 实机验收通过 |
| v0.0.2 用户空闲检测 | ✅ 真实桌面验收通过 |
| v0.0.3 会话生命周期监控 | ✅ 真实桌面验收通过 |
| v0.0.4 事件处理与活动区间构建 | ✅ Stage A–D 验收通过 |
| Android UI 改版 | ✅ 完成 |
| 本地时间线与统计 | 📋 规划中 |
| 本地摘要（本地模型生成日报周报） | 📋 规划中 |

详见 [ROADMAP.md](ROADMAP.md)。

## 许可证

[MIT License](LICENSE)

## 贡献

欢迎提交 Issue 和 Pull Request。提交前请运行 `uv run --locked pytest` 确保测试通过。

---

**注意**：DayTrace 是原型项目，正在持续开发中。数据格式和接口可能变化。
