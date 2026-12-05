# DayTrace

DayTrace 在用户会话内将窗口活动、输入空闲、锁屏和系统睡眠流程写入同一个本地 JSON Lines（JSONL）文件。**v0.0.3 已通过真实 KDE Plasma Wayland 桌面的锁屏、解锁、休眠与唤醒验收。** 本轮记录了 8 条生命周期事件。睡眠流程返回后，屏幕又保持锁定 8.071 秒才解锁。各版本的实机和自动化测试结果见[验收记录](docs/TEST_PLAN.md)。

## 快速开始

需要 Python 3.12+、uv、`qdbus6` 和 KDE Plasma 6 Wayland 用户会话。空闲检测使用 PyWayland 及合成器公布的 `ext_idle_notifier_v1`。以下命令在项目根目录用 Bash 执行，无需 root 权限。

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

## 本地数据

默认文件是 `${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl`。可以用 `uv run --locked daytrace --output /path/to/events.jsonl` 指定文件。新文件的权限为 `0600`。已有输出文件必须是当前用户拥有的普通文件，且组和其他用户的权限均为空。

```bash
tail -n 10 -- "${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl"
```

```json
{"timestamp":"2026-12-05T02:00:00.123Z","event_type":"window_activated","app":"example","title":"示例窗口"}
```

空闲通知与窗口无关，`app` 和 `title` 均为空字符串。时间戳为 Collector 收到转换通知时的 UTC 时间。以下为两条示例记录。

```jsonl
{"timestamp":"2026-12-05T02:00:10.134Z","event_type":"idle_started","app":"","title":""}
{"timestamp":"2026-12-05T02:00:15.567Z","event_type":"idle_ended","app":"","title":""}
```

锁屏和睡眠流程也使用空的 `app` 和 `title`。`screen_locked`、`screen_unlocked` 记录 KScreenLocker 确认的状态变化。`system_suspended` 表示 logind 即将进入睡眠，`system_resumed` 表示睡眠流程返回。唤醒后仍可能处于锁屏和输入空闲状态。

窗口标题仅存入本地活动文件，脚本和接收服务的日志不包含事件字段。原型采集窗口元数据，不采集键盘输入、密码或截图。应用可能把敏感信息放进自己的标题，联调请使用测试窗口。

## 当前限制与下一阶段

- Collector 离线期间，KWin 发出的事件可能丢失，恢复服务后不会补发。
- Wayland 协议版本 2 使用输入空闲通知。正在阅读文档或观看视频的人也可能达到空闲阈值。版本 1 的空闲通知还受 idle inhibitor（阻止进入空闲状态的机制）影响。
- Wayland 连接中断时，Collector 报告错误并继续接收窗口事件。检测器会重新订阅，断线期间的输入状态未知。如果提示缺少 PyWayland 空闲协议绑定，运行 `uv sync --locked` 后重新启动 Collector。
- 启动或恢复订阅时，Collector 用查询结果建立当前状态。即使启动时已锁屏，文件中也不会出现推测的锁屏时间。监控接口中断期间的锁屏和睡眠事件可能丢失。
- Collector 被动监听 logind，不申请休眠抑制锁。系统可能在 Collector 处理通知或将事件写入持久化介质之前进入睡眠。
- 长期连续运行的稳定性尚未验证。

下一阶段 v0.0.4 计划处理事件并构建活动区间。统计总时长时，空闲、锁屏与睡眠流程重叠的时间只计一次，状态未知的时段单列。见[路线图](ROADMAP.md)。

事件语义与未来活动区间的计算规则见 [PRD](docs/PRD.md)。接口与采集设计见[技术栈](docs/TECH_STACK.md)、[窗口采集 ADR](docs/adr/0001-activity-collection.md)、[空闲检测 ADR](docs/adr/0002-idle-detection.md) 和[会话生命周期 ADR](docs/adr/0003-session-lifecycle.md)。
