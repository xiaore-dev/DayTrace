# DayTrace

DayTrace 在用户会话内记录窗口活动和输入空闲状态，两类事件写入同一个本地 JSON Lines（JSONL）文件。**v0.0.2 已通过真实 KDE Plasma Wayland 桌面验收。** 在 10 秒阈值下，Collector 记录了两轮完整的空闲与恢复，原有窗口采集也正常工作。v0.0.1 和 v0.0.2 的实测结果见[测试计划](docs/TEST_PLAN.md)。

## 快速开始

需要 Python 3.12+、uv、`qdbus6` 和 KDE Plasma 6 Wayland 用户会话。空闲检测使用 PyWayland 及合成器公布的 `ext_idle_notifier_v1`。以下命令在项目根目录用 Bash 执行，无需 root 权限。

```bash
uv sync --locked
uv run --locked daytrace
```

Collector 启动后自动订阅空闲通知。默认阈值为 300 秒，可在启动时设置为 1 至 4294967 之间的整数秒。如要验证 10 秒阈值，启动服务时改用下面的命令，将数据写入临时文件。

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

卸载脚本后窗口采集停止，Collector 继续接收空闲通知。在接收服务所在终端按 `Ctrl+C`，或向服务发送 `SIGTERM`，即可停止空闲检测并退出。KWin 脚本通过 D-Bus 临时加载，退出桌面会话后失效。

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

窗口标题仅存入本地活动文件，脚本和接收服务的日志不包含事件字段。原型采集窗口元数据，不采集键盘输入、密码或截图。应用可能把敏感信息放进自己的标题，联调请使用测试窗口。

## 当前限制与下一阶段

- Collector 离线期间，KWin 发出的事件可能丢失，恢复服务后不会补发。
- Wayland 协议版本 2 使用输入空闲通知。正在阅读文档或观看视频的人也可能达到空闲阈值。版本 1 的空闲通知还受 idle inhibitor（阻止进入空闲状态的机制）影响。
- Wayland 连接中断时，Collector 报告错误并继续接收窗口事件。检测器会重新订阅，断线期间的输入状态未知。如果提示缺少 PyWayland 空闲协议绑定，运行 `uv sync --locked` 后重新启动 Collector。
- 长期连续运行的稳定性尚未验证。

下一阶段 v0.0.3 计划检测锁屏、休眠与唤醒。见[路线图](ROADMAP.md)。

事件语义与未来活动区间的计算规则见 [PRD](docs/PRD.md)。接口与采集设计见[技术栈](docs/TECH_STACK.md)、[窗口采集 ADR](docs/adr/0001-activity-collection.md) 和[空闲检测 ADR](docs/adr/0002-idle-detection.md)。
