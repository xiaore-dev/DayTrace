# DayTrace

DayTrace 在用户会话内将窗口活动、输入空闲、锁屏和系统睡眠流程写入同一个本地 JSON Lines（JSONL）文件。离线命令可按运行查看活动区间、五类状态时长和 ACTIVE 应用时长。

**v0.0.4 Stage A–D 开发及用户验收通过，等待人工 Git 提交和标签。** 用户在 Arch Linux、Plasma 6.8.3、KWin Wayland 上验证了采集入口，并用两份真实文件核对了运行边界和时长守恒。软件包版本为 0.0.4，事件格式为 `schema_version=1`。见[最终验收记录](docs/TEST_PLAN.md)。

## 快速开始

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

## 离线分析

从项目根目录运行 `uv run --locked daytrace replay --input /path/to/events.jsonl`。默认展示 Overview、Activity States、Applications 和 Data Quality。加 `--sessions` 查看按 run 分组的区间，加 `--sessions --show-titles` 显式显示 ACTIVE 的窗口标题。帮助见 `uv run --locked daytrace replay --help`。

请使用已停止采集的普通本地文件。分析只读显式指定的路径；正在追加写入的输入没有一致性快照保证。所有时长保留整数毫秒。状态占比的分母为可计算覆盖，应用占比的分母为 ACTIVE；零分母显示 n/a。状态 UNKNOWN 已有可定位的时间边界，运行间的未采集时间与无法量化的缺失单独处理。退出码 0 表示完成（可含数据质量诊断），1 表示致命错误，2 表示参数错误。

## 本地数据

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

## 离线读取状态边界

在项目的 Python 环境中可直接使用库接口。此示例只读取指定文件，只打印分类发生变化或 ACTIVE 归属发生变化的坐标。

```python
from pathlib import Path
from daytrace.processor import replay_file

result = replay_file(Path("events.jsonl"))
for run in result.runs:
    for point in run.points:
        if point.activity_changed:
            print(run.run_id, point.elapsed_ms, point.activity.value)
for issue in result.diagnostics:
    print(issue.line, issue.code, issue.run_id, issue.sequence)

```

旧四字段行只有诊断；缺失正常停止的运行截止于最后可靠记录。完整的质量标记、证据与边界接口见[事件处理 ADR](docs/adr/0005-event-processor.md)。

## 活动区间与基础统计

已有上述 `result` 后，可在同一 Python 进程中构建活动区间和汇总。

```python
from daytrace.sessions import build_sessions
from daytrace.statistics import summarize_sessions

sessions = build_sessions(result)
summary = summarize_sessions(sessions)
print(summary.coverage_ms, summary.classified_ms, summary.unknown_ms)
for app in summary.applications:
    print(app.app, app.duration_ms, app.session_count)

```

时长单位均为整数毫秒。每次运行只计算到自身可信截止；未知活动、无界缺口和运行间未采集时间有各自的处理规则。按应用汇总仅使用 ACTIVE 归属。区间与比例口径见[活动区间 ADR](docs/adr/0006-activity-sessions.md)。

## 当前限制

- Collector 离线期间，KWin 发出的事件可能丢失，恢复服务后不会补发。
- Wayland 协议版本 2 使用输入空闲通知。正在阅读文档或观看视频的人也可能达到空闲阈值。版本 1 的空闲通知还受 idle inhibitor（阻止进入空闲状态的机制）影响。
- Wayland 连接中断时，Collector 报告错误并继续接收窗口事件。检测器会重新订阅，断线期间的输入状态未知。如果提示缺少 PyWayland 空闲协议绑定，运行 `uv sync --locked` 后重新启动 Collector。
- 启动或恢复订阅时，Collector 用查询结果建立当前状态。即使启动时已锁屏，文件中也不会出现推测的锁屏时间。监控接口中断期间的锁屏和睡眠事件可能丢失。
- Collector 被动监听 logind，不申请休眠抑制锁。系统可能在 Collector 处理通知或将事件写入持久化介质之前进入睡眠。
- 长期连续运行的稳定性尚未验证。

Stage A 的窗口快照每 60 秒重读一次当前前台。静默卸载后，最后可信样本最多有效 90 秒；精确卸载时间未知。唤醒、解锁、恢复输入后等待新的窗口证据。

各运行的时长独立相加，跨运行合计不能用作去重后的自然日覆盖。大文件回放的峰值内存及耗时上限尚无实测。异常退出时只知道最后可靠记录的时刻。

事件语义与活动区间的计算规则见 [PRD](docs/PRD.md)。接口与采集设计见[技术栈](docs/TECH_STACK.md)、[窗口采集 ADR](docs/adr/0001-activity-collection.md)、[空闲检测 ADR](docs/adr/0002-idle-detection.md) 和[会话生命周期 ADR](docs/adr/0003-session-lifecycle.md)。

## v0.0.4 用户最终验收

### 最终验收 · 合成文件

以下验收步骤使用 Bash。fish 用户先运行 `bash`，在同一会话中完成变量赋值及其引用。先复验 Stage B/C，再通过安装入口生成报告。以下命令不需要桌面连接。

```bash
uv sync --locked
uv run --locked pytest -q tests/test_processor.py tests/test_sessions.py tests/test_statistics.py
uv run --locked pytest -q tests/test_cli.py
uv run --locked daytrace replay --help
test_dir=$(mktemp -d)
sample="$test_dir/sample.jsonl"
uv run --locked python tests/synthetic_events.py > "$sample"
sha256sum -- "$sample" > "$test_dir/input.sha256"
uv run --locked daytrace replay --input "$sample" > "$test_dir/overview.txt"
uv run --locked daytrace replay --input "$sample" --sessions > "$test_dir/sessions.txt"
uv run --locked daytrace replay --input "$sample" --sessions --show-titles > "$test_dir/titles.txt"
cat "$test_dir/overview.txt" "$test_dir/sessions.txt"
(
    set -eu
    if grep -Fq 'main.py' "$test_dir/overview.txt" "$test_dir/sessions.txt"; then
        echo 'Unexpected synthetic title' >&2
        exit 1
    fi
    grep -Fq 'main.py' "$test_dir/titles.txt"
    sha256sum --check "$test_dir/input.sha256"
    echo 'Title and input checks passed.'
)

```

预期专项分别为 148 passed、25 passed。合成案例 A 为一个正常 run、7 段、覆盖 60000 ms。ACTIVE 22000、IDLE 10000、LOCKED 15000、SUSPENDED 10000、UNKNOWN 3000，已分类覆盖率 95.00%。应用 chrome 12000 ms、vscode 10000 ms。仅第三份报告含合成标题，哈希检查返回 OK。

### 最终验收 · 本机活动文件

在本机选择已停止采集的 Stage A 临时 JSONL。只需记录检查是否通过及诊断类别，原文件、应用清单和标题留在本机。两项守恒与跨 run 隔离可用以下命令复核。

```bash
read -r -p '已停止采集的 JSONL 路径：' real_file
uv run --locked daytrace replay --input "$real_file" --sessions
uv run --locked python - "$real_file" <<'PY'
import sys
from pathlib import Path
from daytrace.processor import replay_file
from daytrace.sessions import build_sessions
from daytrace.statistics import summarize_sessions

result = build_sessions(replay_file(Path(sys.argv[1])))
s = summarize_sessions(result)
assert sum(r.coverage_ms for r in result.runs) == s.coverage_ms
assert sum((s.active_ms, s.idle_ms, s.locked_ms, s.suspended_ms, s.unknown_ms)) == s.coverage_ms
assert sum(a.duration_ms for a in s.applications) == s.active_ms
for r in result.runs:
    assert all(x.run_id == r.run.run_id and x.duration_ms > 0 for x in r.sessions)
    assert all(a.end_elapsed_ms == b.start_elapsed_ms for a, b in zip(r.sessions, r.sessions[1:]))
    if r.sessions:
        assert r.sessions[0].start_elapsed_ms == r.run.points[0].elapsed_ms
        assert r.sessions[-1].end_elapsed_ms == r.run.cutoff.elapsed_ms
print("Verified coverage and attribution:", s.run_count, "runs,", s.coverage_ms, "ms")
PY

```

若旧文件已清理，可在普通 Plasma Wayland 桌面做一次短采集。终端一运行下列命令并等待 Collector 就绪。

```bash
real_file="$(mktemp -d)/short.jsonl"
printf '%s\n' "$real_file"
uv run --locked daytrace --output "$real_file"

```

终端二从项目根目录加载窗口脚本。

```bash
script_id=$(qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript "$PWD/kwin/daytrace.js" daytrace)
if [[ "$script_id" =~ ^[0-9]+$ ]]; then
    qdbus6 org.kde.KWin "/Scripting/Script${script_id}" org.kde.kwin.Script.run
fi

```

切换两个普通窗口，稍等几秒。终端二仅卸载本次新加载的脚本，然后在终端一按 Ctrl+C。用刚才打印的路径执行上面的本机验收命令即可，无需重新锁屏或睡眠。

```bash
if [[ "$script_id" =~ ^[0-9]+$ ]]; then
    qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.unloadScript daytrace
fi

```

## Android 端

DayTrace 提供 Android 客户端，用于在手机上追踪应用使用情况。

```bash
cd android
export JAVA_HOME=/opt/android-studio/jbr
export ANDROID_HOME=~/Android/Sdk
./gradlew :app:assembleDebug

```

APK 位置：`android/app/build/outputs/apk/debug/app-debug.apk`

### 功能

- 后台采集应用使用事件
- 今日统计与时间线可视化
- AI 日报（支持云端 API 或本地 Ollama）
- 数据导出

详见 [android/README.md](android/README.md)。

## 活动时间线

`daytrace timeline --input events.jsonl` 显示可视化时间线：

```bash
uv run --locked daytrace timeline --input events.jsonl
uv run --locked daytrace timeline --input events.jsonl --show-titles

```

输出包含每日摘要和时间线详情。

## 数据导出

`daytrace export` 将 JSONL 导出为 SQLite 数据库：

```bash
uv run --locked daytrace export --input events.jsonl --output events.db

```

## 每日活动报告

`daytrace report` 生成每日活动摘要：

```bash
# 基础报告
uv run --locked daytrace report --input events.jsonl

# 使用本地 LLM 生成智能摘要（需要 Ollama）
uv run --locked daytrace report --input events.jsonl --llm --model llama3.2

```

