# DayTrace

DayTrace 是一个本地优先的个人数字生活轨迹工具。**v0.0.1 已通过真实 KDE Plasma Wayland 桌面验收。** KWin 将初始窗口、窗口切换和活跃窗口标题变化通过用户会话 D-Bus 发送给 Python Collector，后者按 UTC 时间戳将事件追加到本地 JSON Lines（JSONL）文件。实机验收覆盖了 Chrome 标签页切换、VS Code 文件切换和 Konsole 标题变化。完整结果见[测试计划](docs/TEST_PLAN.md)。

## 快速开始

需要 Python 3.12+、uv、`qdbus6` 和 KDE Plasma 6 Wayland 用户会话。以下命令在项目根目录用 Bash 执行，无需 root 权限。

```bash
uv sync --locked
uv run --locked daytrace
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

卸载后，在接收服务所在终端按 `Ctrl+C` 退出。`SIGTERM` 也可以正常停止服务。脚本通过 D-Bus 临时加载，退出桌面会话后失效。

## 本地数据

默认文件是 `${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl`。可以用 `uv run --locked daytrace --output /path/to/events.jsonl` 指定文件。新文件的权限为 `0600`。已有输出文件必须是当前用户拥有的普通文件，且组和其他用户的权限均为空。

```bash
tail -n 10 -- "${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl"
```

```json
{"timestamp":"2026-12-05T02:00:00.123Z","event_type":"window_activated","app":"example","title":"示例窗口"}
```

窗口标题仅存入本地活动文件，脚本和接收服务的日志不包含事件字段。原型采集窗口元数据，不采集键盘输入、密码或截图。应用可能把敏感信息放进自己的标题，联调请使用测试窗口。

## 当前限制与下一阶段

- Collector 离线期间，KWin 发出的事件可能丢失，恢复服务后不会补发。
- v0.0.1 尚未实现用户空闲检测。下一阶段 v0.0.2 计划加入这项能力。见[路线图](ROADMAP.md)。
- 长期连续运行的稳定性尚未验证。

三类事件的触发条件见 [PRD](docs/PRD.md)。D-Bus 接口与采集方案见[技术栈](docs/TECH_STACK.md)和[采集 ADR](docs/adr/0001-activity-collection.md)。
