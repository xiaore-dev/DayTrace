# DayTrace

DayTrace 在用户会话内将窗口活动、输入空闲、锁屏和系统睡眠流程写入同一个本地 JSON Lines（JSONL）文件。离线命令可按运行查看活动区间、五类状态时长和 ACTIVE 应用时长。

---

## Android 端

个人数字生活记录与分析工具，帮助你了解自己的手机使用习惯。

### 功能特性

#### 首页（今日）
- **统计网格**：活跃/空闲/锁屏/未知时长
- **24小时活动图**：可视化展示一天的活动分布
- **应用排行**：Top 5 应用及使用时长
- **数据质量**：显示数据置信度

#### 时间线
- **纵向时间轴**：按时间倒序展示活动记录
- **使用概览**：今日总使用时长和各状态占比
- **筛选功能**：全部/应用活动/空闲/锁屏
- **详情展开**：点击查看活动详情

#### 应用页面
- **应用排行**：按使用时长排序
- **真实图标**：显示应用图标和名称
- **进度条**：可视化使用占比

#### 设置
- **权限状态**：检查 Usage Access 权限
- **关于**：版本信息

### 权限要求

- `PACKAGE_USAGE_STATS`：读取应用使用统计
- `QUERY_ALL_PACKAGES`：查询应用信息（Android 11+）

### 构建与安装

```bash
# 设置环境变量
export JAVA_HOME=/opt/android-studio/jbr
export ANDROID_HOME=~/Android/Sdk

# 构建
cd android
./gradlew :app:assembleDebug

# APK 位置
# android/app/build/outputs/apk/debug/app-debug.apk
```

### 技术栈

| 类别 | 技术 |
|---|---|
| 语言 | Kotlin |
| UI | Jetpack Compose + Material 3 |
| 架构 | MVVM + Repository |
| 异步 | Coroutines + Flow |
| 存储 | JSONL 文件 |

### 已知限制

1. **窗口标题**：Android UsageStatsManager API 不提供窗口标题
2. **未知状态**：某些场景下系统无法判断用户状态
3. **日期切换**：当前仅支持今日数据

---

## Linux 端

**v0.0.4 Stage A–D 开发及用户验收通过，等待人工 Git 提交和标签。** 用户在 Arch Linux、Plasma 6.8.3、KWin Wayland 上验证了采集入口，并用两份真实文件核对了运行边界和时长守恒。软件包版本为 0.0.4，事件格式为 `schema_version=1`。见[最终验收记录](docs/TEST_PLAN.md)。

### 快速开始

需要 Python 3.12+、uv、`qdbus6` 和 KDE Plasma 6 Wayland 用户会话。空闲检测使用 PyWayland 及合成器公布的 `ext_idle_notifier_v1`。以下命令在项目根目录用 Bash 执行，无需 root 权限。使用 fish 时，先在每个执行示例的终端输入 `bash`，再复制命令。

```bash
uv sync --locked
uv run --locked daytrace

```

Collector 启动后自动订阅空闲、锁屏及睡眠流程通知。锁屏和睡眠流程使用现有的 `dbus-next` 依赖，无需额外的脚本或参数。输入空闲阈值默认为 300 秒，可在启动时设置为 1 至 4294967 之间的整数秒。如要验证 10 秒阈值，启动服务时改用下面的命令，将数据写入临时文件。

```bash
test_dir=$(mktemp -d)
uv run --locked daytrace --idle-timeout 10 --output "$test_dir/events.jsonl"

```

看到 `DayTrace is listening on the session bus.` 后，在同一桌面会话的另一个终端加载脚本。固定脚本名 `daytrace` 让 KWin 拒绝重复加载。

```bash
script_id=$(qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript "$PWD/kwin/daytrace.js" daytrace)
if [[ "$script_id" =~ ^[0-9]+$ ]]; then
    qdbus6 org.kde.KWin "/Scripting/Script${script_id}" org.kde.kwin.Script.run
fi

```

如果 `loadScript` 返回 `-1`，可以用下面的第一条命令确认是否已加载。停止采集时执行第二条命令，再执行第三条确认结果为 `false`。更新脚本时，在卸载完成后重新加载。

```bash
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded daytrace
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.unloadScript daytrace
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded daytrace

```

卸载脚本后窗口采集停止，Collector 继续接收空闲、锁屏和睡眠流程通知。在接收服务所在终端按 `Ctrl+C`，或向服务发送 `SIGTERM`，即可停止各项监听并退出。KWin 脚本通过 D-Bus 临时加载，退出桌面会话后失效。

### 离线分析

从项目根目录运行 `uv run --locked daytrace replay --input /path/to/events.jsonl`。默认展示 Overview、Activity States、Applications 和 Data Quality。加 `--sessions` 查看按 run 分组的区间，加 `--sessions --show-titles` 显式显示 ACTIVE 的窗口标题。帮助见 `uv run --locked daytrace replay --help`。

请使用已停止采集的普通本地文件。分析只读显式指定的路径；正在追加写入的输入没有一致性快照保证。所有时长保留整数毫秒。状态占比的分母为可计算覆盖，应用占比的分母为 ACTIVE；零分母显示 n/a。状态 UNKNOWN 已有可定位的时间边界，运行间的未采集时间与无法量化的缺失单独处理。退出码 0 表示完成（可含数据质量诊断），1 表示致命错误，2 表示参数错误。

### 本地数据

默认文件是 `${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl`。可以用 `uv run --locked daytrace --output /path/to/events.jsonl` 指定文件。新文件的权限为 `0600`。已有输出文件必须是当前用户拥有的普通文件，且组和其他用户的权限均为空。

```bash
tail -n 10 -- "${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl"

```

每行带运行号、运行内序号和 Collector 观测时间。以下是一条合成窗口记录。

```jsonl
{"timestamp":"2026-12-05T02:00:10.123Z","event_type":"window_activated","app":"example","title":"示例窗口","schema_version":1,"run_id":"7454f898-761b-4b00-a501-877f066f9501","sequence":7,"observed_at":"2026-12-05T02:00:10.127Z","elapsed_ms":10127,"source":"window","current":true}

```

每次运行由 `collector_started` 开始，正常退出以 `collector_stopped` 结束。监控基线和失效分别记为 `source_snapshot` 与 `source_unavailable`。同一文件可以包含旧四字段记录。Python 的 `daytrace.events.read_record` 可读两种格式。旧行的运行与观测边界未知。完整字段及重放约束见[事件契约 ADR](docs/adr/0004-event-contract.md)。

锁屏和睡眠流程也使用空的 `app` 和 `title`。`screen_locked`、`screen_unlocked` 记录 KScreenLocker 确认的状态变化。`system_suspended` 表示 logind 即将进入睡眠，`system_resumed` 表示睡眠流程返回。唤醒后仍可能处于锁屏和输入空闲状态。

采集端只将标题写入指定的本地活动文件，脚本和接收服务的日志不包含事件字段。离线回放显式启用 `--sessions --show-titles` 时，标题会写到标准输出。原型采集窗口元数据，不采集键盘输入、密码或截图。应用可能把敏感信息放进自己的标题，联调请使用测试窗口。

### 当前限制

- Collector 离线期间，KWin 发出的事件可能丢失，恢复服务后不会补发。
- Wayland 协议版本 2 使用输入空闲通知。正在阅读文档或观看视频的人也可能达到空闲阈值。版本 1 的空闲通知还受 idle inhibitor（阻止进入空闲状态的机制）影响。
- Wayland 连接中断时，Collector 报告错误并继续接收窗口事件。检测器会重新订阅，断线期间的输入状态未知。如果提示缺少 PyWayland 空闲协议绑定，运行 `uv sync --locked` 后重新启动 Collector。
- 启动或恢复订阅时，Collector 用查询结果建立当前状态。即使启动时已锁屏，文件中也不会出现推测的锁屏时间。监控接口中断期间的锁屏和睡眠事件可能丢失。
- Collector 被动监听 logind，不申请休眠抑制锁。系统可能在 Collector 处理通知或将事件写入持久化介质之前进入睡眠。
- 长期连续运行的稳定性尚未验证。

Stage A 的窗口快照每 60 秒重读一次当前前台。静默卸载后，最后可信样本最多有效 90 秒；精确卸载时间未知。唤醒、解锁、恢复输入后等待新的窗口证据。

各运行的时长独立相加，跨运行合计不能用作去重后的自然日覆盖。大文件回放的峰值内存及耗时上限尚无实测。异常退出时只知道最后可靠记录的时刻。

事件语义与活动区间的计算规则见 [PRD](docs/PRD.md)。接口与采集设计见[技术栈](docs/TECH_STACK.md)、[窗口采集 ADR](docs/adr/0001-activity-collection.md)、[空闲检测 ADR](docs/adr/0002-idle-detection.md) 和[会话生命周期 ADR](docs/adr/0003-session-lifecycle.md)。
