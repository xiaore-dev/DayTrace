# DayTrace 测试计划与验收记录

## v0.0.4 最终用户验收

**Stage A–D 开发及用户验收通过，等待人工 Git 提交和标签。** 以下为用户在 Arch Linux、KDE Plasma 6.8.3、KWin Wayland 上实际执行的结果。Stage A 两轮实机验收另见下文。

| 用户执行项 | 实际结果 |
| --- | --- |
| `uv sync --locked` | 成功 |
| Stage B/C 专项 | 148 passed，0.10 s |
| CLI 专项 | 25 passed，1.39 s |
| 启用私有 D-Bus 的全量 Python | 257 passed，3.57 s，包含上述专项 |
| JavaScript、`git diff --check` | 4 passed、0 failed；差异检查无错误输出 |
| Collector 与 replay 帮助、采集入口 | 两种帮助正常，新入口实际启动、采集及离线分析成功 |

### 用户回放结果

运行内截止坐标和时长均使用毫秒。真实文件只记录汇总与核验所需的区间。

| 输入 | 正常 / 开放 run | 区间数 | 覆盖 | 已分类 | ACTIVE | IDLE | LOCKED | SUSPENDED | UNKNOWN | ACTIVE 应用合计 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| 合成案例 A | 1 / 0 | 7 | 60000 | 57000（95.00%） | 22000 | 10000 | 15000 | 10000 | 3000 | 22000 |
| 真实文件一 | 2 / 0 | 31 | 334302 | 158601（47.44%） | 122057 | 10837 | 20551 | 5156 | 175701 | 122057 |
| 真实文件二（新采集） | 1 / 0 | 11 | 112551 | 37512 | 37512 | 0 | 0 | 0 | 75039 | 37512 |

- 合成案例 A 的七段与预期一致，chrome 12000 ms、vscode 10000 ms，缺口与时钟异常均为零，Diagnostics 为 none。默认报告与 `--sessions` 均隐藏标题，组合 `--sessions --show-titles` 显示合成标题。单独使用 `--show-titles` 退出码为 2。分析后 SHA-256 校验为 OK。
- 真实文件一的独立截止为 326412 ms 和 7890 ms。恢复输入后有 1094 ms 等待新证据；睡眠流程返回后仍锁定了 8339 ms。六个用户核对的区间如下。文件一的 Diagnostics 为 none。
- 两份真实文件的缺口、无界缺口、时钟异常运行数均为零。分别核对了运行边界、五类状态之和等于覆盖、应用时长之和等于 ACTIVE。

| 文件一的运行内区间（左闭右开，ms） | 分类 | 时长（ms） |
| --- | --- | ---: |
| [148085, 157661) | IDLE | 9576 |
| [157661, 158755) | UNKNOWN | 1094 |
| [173172, 185384) | LOCKED | 12212 |
| [195194, 200350) | SUSPENDED | 5156 |
| [200350, 208689) | LOCKED | 8339 |
| [208689, 217579) | UNKNOWN | 8890 |

用户在 fish 中直接执行 Bash 赋值时遇到错误，进入 Bash 后正常。KWin 首次加载返回 0，重复加载返回 -1，卸载返回 true。另一个历史文件未能读取，变量或路径问题的具体原因未确认。以上均未阻塞两份真实文件的验收。

### 版本更新后的独立回归

Codex 使用 `uv lock --offline` 更新项目版本，再执行 `uv sync --locked`。安装元数据显示 daytrace 0.0.4，入口为 `daytrace.cli:main`。锁文件只更改本项目版本。

| 验证 | 0.0.4 实际结果 |
| --- | --- |
| `uv run --locked pytest` | 242 passed，15 skipped，1.62 s |
| `DAYTRACE_DBUS_TEST=1 uv run --locked pytest` | 257 passed，3.64 s |
| `node tests/kwin.test.cjs` | 4 passed，0 failed |
| `daytrace --help`、`daytrace replay --help`、安装入口回放合成 A | 两种帮助正常，7 段、60000 ms、已分类 95.00%。标题开关、错误退出码与 SHA-256 检查通过。 |
| `git diff --check` | 无错误输出 |

长期运行稳定性、大文件回放的内存及耗时上限、真实监控断线与极端调时仍缺少完整实测。静默消息丢失可能无法识别，异常退出只能定位到最后可靠记录。休眠前写入的持久化没有保证。SUSPENDED 计量睡眠准备至流程返回的通知区间，硬件睡眠时长未知。跨运行覆盖按各运行相加，无法据此去重自然日墙钟时间。正在追加的 JSONL 没有一致性快照保证。

## v0.0.4 Stage D · 工程测试与复验步骤

下表保留包版本更新前 Codex 在 Arch Linux、Python 3.12.16 环境执行的 Stage D 工程测试。

| 命令 | 结果 |
| --- | --- |
| `uv sync --locked` | 成功安装新入口，无依赖改动，包与锁文件均为 0.0.3。 |
| `uv run --locked pytest -q tests/test_cli.py` | 25 passed。实际安装命令读取合成 JSONL，覆盖参数、退出码、隐私、故障与 A–E 全链路。 |
| `uv run --locked pytest` | 242 passed，15 skipped。 |
| `DAYTRACE_DBUS_TEST=1 uv run --locked pytest` | 257 passed，包含原有 232 项。 |
| `node tests/kwin.test.cjs`、`git diff --check` | 4 项 JS 通过，补丁检查通过。 |

CLI 在缺失桌面连接的环境中运行；专项还禁止导入 Collector 和桌面依赖验证独立性。案例 A 输出如下文所述；B 的续期共 180000 ms、1 段，C 的标题变化共 30000 ms、3 段，D 为 ACTIVE 148173、UNKNOWN 53133、覆盖 201306 ms，E 的两次运行只累计 50 ms。诊断用例包含空文件、旧行、未知 schema、坏行、截断尾行、开放运行、无界缺口、墙钟异常和不可读文件。测试使用临时合成输入。

### 最终验收 · 合成文件

以下命令使用 Bash。fish 用户先在每个执行示例的终端输入 `bash`，并在同一会话中完成变量赋值及其引用。先复验 Stage B/C，再通过安装入口生成报告。以下命令不需要桌面连接。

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

## v0.0.4 Stage C · 活动区间与统计

本轮为 Stage C 开发时 Codex 在 Arch Linux 项目虚拟环境运行的自动化测试。Stage B、C 后续用户复验结果见本文开头。Stage A 的真实桌面验收单独记录在下文。本轮所有时间线与标题均为合成输入。

| 命令 | 实际结果 |
| --- | --- |
| `uv sync --locked` | 同步成功，无依赖或包版本变动。 |
| `uv run --locked pytest -q tests/test_sessions.py tests/test_statistics.py` | 38 项通过。 |
| `uv run --locked pytest` | 217 passed，15 个私有总线用例按配置跳过。 |
| `DAYTRACE_DBUS_TEST=1 uv run --locked pytest` | 232 passed，包含原有 192 项、38 项 Stage C 专项及 2 项 Stage B 证据回归。 |
| `node tests/kwin.test.cjs` | 4 项脚本模拟通过。 |
| `git diff --check` | 通过。 |

### 指定案例的实际输出（毫秒）

| 案例 | 区间数 | ACTIVE | IDLE | LOCKED | SUSPENDED | UNKNOWN | 覆盖 | ACTIVE 应用时长 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |
| A · 60 秒重叠状态 | 7 | 22000 | 10000 | 15000 | 10000 | 3000 | 60000 | chrome 12000，vscode 10000 |
| B · 每分钟续期 | 1 | 180000 | 0 | 0 | 0 | 0 | 180000 | vscode 180000 |
| C · 标题切换并返回 | 3 | 30000 | 0 | 0 | 0 | 0 | 30000 | vscode 30000 |
| D · 实机时间点的合成回归 | 4 | 148173 | 0 | 0 | 0 | 53133 | 201306 | editor 148173 |
| E · 两个独立 run | 2 | 50 | 0 | 0 | 0 | 0 | 50 | vscode 50，两段分别为 30 和 20 |

D 在 13544 首次识别窗口，28549 续期，118549 转为 UNKNOWN，158138 重新确认窗口。118628 的失效通知没有增加 ACTIVE 时长。另一个样本在 2000 接收、年龄 1000 ms，区间在 91000 到期。

### 用户复验

在项目根目录运行上表的两文件专项命令，预期 38 passed。单独运行 `uv run --locked pytest -q tests/test_statistics.py -k required_cases`，预期 A–E 五项通过。测试同时断言五类状态时长守恒、应用时长守恒，以及同标题快照、改名、运行隔离的区间数。

专项还覆盖空及纯旧格式输入、立即停止、开放 run、缺失起点、无界缺口、有界缺口的两端、同毫秒中断、冲突、乱序、单调回拨、重复墙钟跳变、停止后记录、整数大于 2⁶³、应用并列排序和零分母。八组固定种子的混合输入复核无重叠、正时长、可信截止及重放一致性。

## v0.0.4 Stage B · 离线处理验收

| 检查 | 本轮结果 |
| --- | --- |
| `uv sync --locked` | 通过；包和锁仍为 0.0.3。 |
| `uv run --locked pytest tests/test_processor.py -q` | 108 项合成回放测试通过，包含四维取值的 81 种组合。 |
| `uv run --locked pytest` | 177 项通过，15 项私有总线用例按配置跳过。 |
| `DAYTRACE_DBUS_TEST=1 uv run --locked pytest` | 192 项全部通过，包含 Stage A 的 84 项基线。 |
| `node tests/kwin.test.cjs`、`git diff --check` | 4 项 JS 通过，补丁检查通过。 |

在 Arch Linux、Python 3.12.16 的项目虚拟环境运行。Stage B 本轮验证使用合成数据和私有总线。虚拟 KWin 链路属于 Stage A 已有结果。本轮未读取真实活动文件。

复测两个实机时间点案例可运行 `uv run --locked pytest -q tests/test_processor.py -k desktop`，预期两项通过。下表是合成输入的实际处理结果。第一组另设一个合成锁屏时刻，使唤醒时已有锁屏证据。

| 合成输入 | 实际边界 |
| --- | --- |
| 148085 空闲、157661 恢复输入、158755 窗口 | IDLE → UNKNOWN → ACTIVE。190086 同归属窗口快照续期，activity_changed 为 false。 |
| 195194 睡眠准备、200350 流程返回、208689 解锁 | SUSPENDED → LOCKED → UNKNOWN。 |
| 28549 最后窗口、118628 失效行、158138 重载、201306 停止 | 28549 ACTIVE，118549 推导 UNKNOWN，158138 ACTIVE，截止 201306。原始证据中只有 118628 的失效行。 |

其他用例覆盖同毫秒批处理、迟到样本、剩余 TTL、归属变化、文件只读、开放 run、缺少起点、停止后的记录、交错、重复与冲突、时间回拨、坏行及旧行隔离。损坏载荷及标题不进入诊断。长文件内存规模与真实极端故障仍待验证。

## v0.0.4 Stage A · 契约与观测边界

本次在 Arch Linux、Python 3.12.16、uv 0.13.13、pytest 9.2.0、Node.js 26.13.1、D-Bus 1.16.4 和虚拟 KWin 6.8.3 验证。测试数据使用合成标题。Stage A 核心实机验收结果另列于下。下文 v0.0.1 至 v0.0.3 的实测数字保留对应版本含义。

| 层级 | 命令或环境 | 实际结果 |
| --- | --- | --- |
| 锁定依赖 | `uv sync --locked` | 同步成功，包版本与锁文件均为 0.0.3。 |
| Python 与模拟 Wayland | `uv run --locked pytest` | 69 通过，15 个私有总线用例按配置跳过。覆盖新旧行读取、顺序、时钟回拨、迟到窗口、四路边界、有效期、I/O 故障与私有路径。 |
| 私有总线 | `DAYTRACE_DBUS_TEST=1 uv run --locked pytest` | 全部 84 通过，包含上述 69 项。独立测试总线和模拟 KScreenLocker/logind 覆盖锁定启动、缺失来源、重启、换主、迟到查询和重复通知；实际 Collector 进程验证正常停止、SIGKILL、主总线丢失、窄 IPC、文件短写后返回 false 并异常退出。 |
| KWin 脚本模拟 | `node tests/kwin.test.cjs` | 4 通过。检查瞬时事件、单次监听、空焦点、非法元数据、定时重新读取当前窗口。 |
| 虚拟桌面 | 私有 D-Bus，`kwin_wayland --virtual --no-lockscreen`，真实脚本、Collector 和合成 Qt 窗口 | 启动无窗口得到 none 加载快照，打开窗口得到激活；真实定时器得到 present 快照。关闭最后窗口收到 window_cleared。卸载脚本后，在最后可信样本的 90 秒有效期结束时收到窗口失效。SIGTERM 写入停止行。Collector 与 KWin 的捕获输出均未出现合成标题。 |
| 补丁检查 | `git diff --check` | 通过。 |

### Stage A 核心实机验收通过

以下数字来自用户在真实桌面的两轮验收，合计三个运行周期、84 条记录。

| 实测项目 | 结果（运行内毫秒） |
| --- | --- |
| 第一轮启停 | 两次运行分别 49 条、6 条，UUID 不同。均由 collector_started 至 collector_stopped，sequence 连续、elapsed_ms 非递减，退出后 NameHasOwner 返回 b false。 |
| 基线与定时观察 | 初始 idle=active、sleep=awake、screen=unlocked。窗口快照位于 130085 和 190086，相隔 60001 ms。 |
| 恢复输入 | 148085 空闲开始，157661 恢复。直到 158755 才出现新的有效窗口观察。 |
| 睡眠与解锁 | 195194 收到准备通知，200350 收到流程返回，相隔 5156 ms。208689 解锁，比流程返回晚 8339 ms。通知间隔不能确定硬件实际睡眠时长。 |
| 第二轮独立窗口有效期 | 使用 `--idle-timeout 600`，共 29 条。最后有效窗口样本 28549，窗口失效记录 118628，相隔 90079 ms。158138 重载得到 current=true 的 initial_window，之后继续收到激活事件。201306 正常停止。期间无空闲、锁屏、睡眠转换干扰。 |

长期运行、真实连接故障、极端时钟变化、静默丢失以及异常退出的精确时刻仍有限制。下面保留用户可重复执行的步骤。

### Stage A 用户桌面验收

1. 在 Bash 运行 `test_dir=$(mktemp -d)`，再运行 `uv run --locked daytrace --idle-timeout 10 --output "$test_dir/events.jsonl"`。等监控就绪，再按 README 从另一终端加载本次脚本。预期首行为 collector_started，窗口待确认；可用的 idle、screen、sleep 各有基线。缺失来源有 source_unavailable。若需验证启动已锁，按下方 v0.0.3 的延时启动步骤手动操作，预期先有 locked 快照，随后实际解锁产生 screen_unlocked。
2. 切换两个合成标题窗口，再关闭前台。若焦点落到另一窗口，预期为激活；若 KWin 报告空焦点，预期为 window_cleared。静置越过阈值再恢复输入，预期 idle_started / idle_ended，每种转换一次。恢复时旧窗口失效，随后由新事件或周期快照确认。
3. 按 README 卸载脚本并确认 isScriptLoaded 为 false。保持 Collector 运行，等满 90 秒并留出调度时间，预期窗口为 unavailable（若已失效可无重复行）。重载脚本，预期 initial_window 或带 on_load 的窗口快照。正常运行约一分钟可看到窗口重新采样。
4. 在方便时手动锁屏、解锁、睡眠并唤醒，按实际发生顺序分别核对 screen 和 sleep 来源。唤醒时仍锁定则继续等待实际解锁；输入与窗口也各自等待证据。本次实机结果见上表。
5. 在服务终端按 Ctrl+C。再用同一文件启动并正常结束一次。每次 run 的序号从 1 连续到 collector_stopped，UUID 不同。以下只列元数据，检查过程无需打印标题。

   ```bash
   .venv/bin/python - "$test_dir/events.jsonl" <<'PYTHON'
   import sys
   from daytrace.events import Record, read_record
   with open(sys.argv[1], "rb") as stream:
       for line in stream:
           row = read_record(line)
           if isinstance(row, Record):
               print(row.run_id, row.sequence, row.source, row.event_type, row.state, row.current)
           else:
               print("legacy", row.event_type)
   PYTHON
   stat -c '%a' "$test_dir/events.jsonl"
   ```

   新文件权限预期为 600。异常退出和启动残缺文件的路径可用私有 D-Bus 测试复核。长时间连续运行、实际休眠前持久化、精确卸载时间均未验证。

## v0.0.3 会话生命周期

### 真实桌面验收记录

**锁屏、解锁、休眠与唤醒已通过真实桌面验收。** 用户在 Arch Linux 的 KDE Plasma 6.8.3 Wayland 会话中完成验收，使用 KWin 6.8.3 和 Python 3.12.16。

| 检查项 | 实际结果 |
| --- | --- |
| 生命周期事件 | JSONL 共记录 8 条生命周期事件。其中 `screen_locked` 3 条、`screen_unlocked` 3 条、`system_suspended` 1 条、`system_resumed` 1 条。本轮未出现重复状态转换。 |
| 锁屏与解锁 | 前两次锁屏通知到对应解锁通知的间隔分别为 16.464 秒和 12.458 秒。 |
| 休眠与唤醒 | 休眠准备通知与恢复通知相隔 29.776 秒。该值衡量 Collector 收到两条通知的间隔。 |
| 锁屏与休眠重叠 | 休眠准备通知与第三次锁屏通知相隔 2 毫秒。恢复通知后经过 8.071 秒才收到解锁通知，期间屏幕仍处于锁定状态。 |
| 事件字段 | 8 条生命周期事件均使用 UTC 毫秒时间戳，`app` 和 `title` 均为空字符串。 |
| 退出与资源释放 | 按 `Ctrl+C` 后 Collector 正常退出。用户会话总线对 `org.daytrace.Collector` 的 `NameHasOwner` 查询返回 `b false`。 |

此次验收覆盖上述桌面操作。长期运行稳定性仍待验证。Collector 被动监听 logind，系统进入休眠前的写入和持久化时机没有保证。监控断线期间的变化可能缺失，重连时仅重新建立基线。

### 本机只读探针

在 Arch Linux、Plasma/KWin/KScreenLocker 6.8.3、systemd 262.2 和 Python 3.12.16 下实测。通过 `busctl introspect` 确认 KScreenLocker 提供 `GetActive() → b` 与 `ActiveChanged(b)`，logind 提供 `PreparingForSleep` 布尔属性与 `PrepareForSleep(b)`。以下两个只读查询均成功返回 `b false`。这个值只代表查询当时的状态。

```bash
busctl --user --auto-start=no call org.freedesktop.ScreenSaver /ScreenSaver \
    org.freedesktop.ScreenSaver GetActive
busctl --system --auto-start=no get-property org.freedesktop.login1 /org/freedesktop/login1 \
    org.freedesktop.login1.Manager PreparingForSleep
```

在同一桌面以生产监控模块被动订阅，两路均报告就绪，随后取消任务并退出。此项覆盖订阅与初始化。

### 自动化测试结果

| 环境和命令 | 实际结果 |
| --- | --- |
| 改动前的 `v0.0.2` 标签 | 完整 pytest 39 项通过，KWin JavaScript 测试 3 项通过。 |
| v0.0.3 · `uv run --locked pytest` | 44 项通过，10 项私有总线联调按默认配置跳过。涵盖四类新事件的字段校验、与空闲和窗口事件交错写入同一 JSONL、UTC 毫秒时间戳。 |
| v0.0.3 · `DAYTRACE_DBUS_TEST=1 uv run --locked pytest` | **54 项全部通过**。以独立的私有会话总线和模拟系统总线运行生命周期联调，其中一项通过 Collector 的实际命令行入口写入 JSONL。 |
| v0.0.3 · `node tests/kwin.test.cjs` | 原有 3 项 KWin 脚本模拟测试全部通过。 |

模拟 KScreenLocker 和 logind 覆盖了启动时已锁屏或正在准备睡眠、重复通知、唤醒后仍锁屏、唤醒核对发现变化，以及迟到的查询结果与新信号竞争。故障用例覆盖接口缺失、服务换主、旧所有者信号和认证中断。分别重启两条私有总线时，独立运行的监控模块能够重新订阅，另一来源仍可接收事件。取消监控后，两条总线的连接名称列表均恢复至启动前。另有 Collector 回归用例验证其导出窗口接口的主连接丢失后会退出。

### 真实桌面复测步骤

1. 在日常 Plasma Wayland 会话的项目目录中启动 Collector，使用私有临时文件。等终端分别出现 `DayTrace screen monitor ready.` 和 `DayTrace sleep monitor ready.`。核对启动本身没有生成生命周期事件。

   ```bash
   uv sync --locked
   test_dir=$(mktemp -d)
   .venv/bin/daytrace --output "$test_dir/events.jsonl"
   ```

2. 手动使用 Plasma 菜单锁屏，随后正常解锁。预期记录一条 `screen_locked` 和一条 `screen_unlocked`。如需同时验证兼容性，可按 README 加载 KWin 脚本，使用合成标题的测试窗口核对窗口事件。
3. 由用户在方便时通过桌面菜单让系统睡眠，再手动唤醒。预期出现 `system_suspended` 和 `system_resumed`。根据现有桌面设置核对屏幕状态。若唤醒后仍锁屏，应等用户实际解锁才出现 `screen_unlocked`。保留两种来源各自的观察顺序，不要求它们以固定顺序到达。
4. 返回终端按 `Ctrl+C`。下面的命令只显示本次生命周期事件的时间和类型，并核对空字段。记录本次观察到的顺序及条数即可。

   ```bash
   .venv/bin/python - "$test_dir/events.jsonl" <<'PY'
   import json, sys
   with open(sys.argv[1], encoding="utf-8") as events:
       for line in events:
           row = json.loads(line)
           if row["event_type"] in {"screen_locked", "screen_unlocked", "system_suspended", "system_resumed"}:
               assert row["app"] == row["title"] == ""
               print(row["timestamp"], row["event_type"])
   PY
   ```

5. 如需复测“启动时已锁屏”，使用另一个空文件，在 Bash 运行 `(sleep 15 && exec .venv/bin/daytrace --output "$test_dir/already-locked.jsonl") &`，保存 `collector_pid=$!`。在 15 秒内由用户手动锁屏，等服务完成订阅后解锁，随后 `kill -TERM "$collector_pid"` 并 `wait "$collector_pid"`。预期首条锁屏来源的事件是此次解锁，没有历史锁屏时间。

## v0.0.2 真实桌面验收记录

**输入空闲检测已通过真实桌面验收。** 用户在 Arch Linux 的 KDE Plasma 6.8.3 Wayland 会话中完成验收，使用 KWin 6.8.3、`ext_idle_notifier_v1` v2 和 Python 3.12.16。

| 检查项 | 实际结果 |
| --- | --- |
| 启动与订阅 | Collector 以 `--idle-timeout 10` 正常启动，输出 `DayTrace idle detection ready: input idle (v2).`。 |
| 状态转换 | 连续记录两轮 `idle_started` 和 `idle_ended`，每轮各一条，无重复空闲事件。 |
| 空闲区间 | 从各轮 `idle_started` 到对应 `idle_ended`，第一轮 12.723 秒，第二轮 9.844 秒，累计已检测空闲时长为 22.567 秒。10 秒阈值用于触发开始通知，区间从收到开始通知时计时。 |
| 窗口采集与写入 | 原有窗口活动采集正常。JSONL 共写入 11 条事件，其中窗口事件 7 条、空闲事件 4 条。 |
| 卸载与退出 | KWin 脚本成功卸载，`isScriptLoaded` 返回 `false`。按 `Ctrl+C` 后 Collector 退出并返回终端。 |

Python 自动化测试 39 项通过，JavaScript 测试 3 项通过。长期连续运行的稳定性尚未验证。

## v0.0.2 实际验证范围

在 Arch Linux、KWin 6.8.3、Wayland 和 Python 3.12.16 下执行。项目使用 uv 锁定的 PyWayland 0.4.19。

| 层级 | 已执行的检查与结果 |
| --- | --- |
| v0.0.1 回归基线 | 改动前在 `v0.0.1` 标签上运行全部 pytest，启用私有 D-Bus 时 19 项通过。Node.js 的 3 项 KWin 测试通过。 |
| v0.0.2 单元及模拟测试 | `uv run --locked pytest` 得到 36 项通过、3 项私有总线测试跳过。覆盖阈值边界、三态转换与去重、绑定或全局对象缺失、版本协商、断开与取消、UTC 时间戳和共用 JSONL 写入。Node.js 的 3 项 KWin 模拟测试全部通过。 |
| v0.0.2 私有 D-Bus 集成 | `DAYTRACE_DBUS_TEST=1 uv run --locked pytest` 得到 39 项通过。联调使用不存在的 Wayland 套接字，确认 Collector 报告错误后继续处理窗口事件，拒绝通过 D-Bus 注入空闲事件，并保留名称冲突、断线和信号退出行为。 |
| 当前桌面协议探针 | `wayland-info` 显示一个 `wl_seat` v11 和 `ext_idle_notifier_v1` v2。独立 Python 探针使用 v2 请求注册 10 秒通知成功，20 秒观察期内未收到转换。另一次 1 秒阈值探针实际收到 `idled` 和 `resumed`。 |
| 空闲抑制器集成 | 在虚拟 KWin 6.8.3 中，让可见测试窗口持有 Wayland idle inhibitor。v2 输入通知仍收到空闲及恢复。并行订阅的旧请求 `get_idle_notification` 在释放抑制器后才收到空闲。此项在 v2 合成器执行，尚未使用只公布 v1 的真实桌面验收。 |
| 虚拟 KWin 完整链路 | 使用私有 D-Bus、实际 Collector 和 KWin 脚本，阈值 1 秒。在隔离会话内产生一次合成输入，同一 JSONL 依次出现 `initial_window`、`idle_started`、`idle_ended`、`idle_started`。终止虚拟合成器后没有补写结束事件，窗口 D-Bus 调用仍返回 `b true` 并落盘。Collector 处理 `SIGTERM` 后以 0 退出，`NameHasOwner` 返回 `b false`。 |
| 断线后恢复 | 在相同套接字重新启动虚拟 KWin，Collector 在 30 秒重试后自行建立新订阅。断线期间写入的窗口事件之后出现了新的一对 `idle_started`、`idle_ended`。旧空闲区间保持未闭合。 |

### 真实 Plasma 桌面 10 秒阈值复测步骤

1. 在项目目录的 Bash 中运行下列命令。确认同时看到 D-Bus 监听就绪和 `DayTrace idle detection ready: input idle (v2).`。保留此终端。只公布 v1 的桌面会提示 `compositor idle (v1, respects idle inhibitors)`，测试时先解除空闲抑制器。

   ```bash
   uv sync --locked
   test_dir=$(mktemp -d)
   .venv/bin/daytrace --idle-timeout 10 --output "$test_dir/events.jsonl" &
   collector_pid=$!
   ```

2. 按 [README](../README.md) 加载脚本，在两个合成标题的窗口间切换。保持鼠标、键盘等输入设备静止 15 秒，再多等 10 秒。随后移动一次鼠标。预期持续空闲期间只有一条 `idle_started`，恢复输入时出现一条 `idle_ended`。重复一轮，检查每轮只有一对转换。
3. 卸载 KWin 脚本后再执行一轮静置与恢复。预期仍有空闲事件，窗口事件停止。让 Collector 处于活跃状态后，在保留的终端运行以下命令，检查 JSONL。确认窗口记录字段与 v0.0.1 兼容，空闲记录的 `app` 和 `title` 均为空串，UTC 时间戳带 `Z`，对应实际收到通知的时刻。

   ```bash
   kill -TERM "$collector_pid"
   wait "$collector_pid"
   cat -- "$test_dir/events.jsonl"
   busctl --user call org.freedesktop.DBus /org/freedesktop/DBus org.freedesktop.DBus \
       NameHasOwner s org.daytrace.Collector
   ```

4. 使用上述 `SIGTERM` 复测退出时，预期总线名称查询返回 `b false`。记录使用的版本、阈值和观察到的事件顺序。

## v0.0.1 真实桌面验收记录

**v0.0.1 实机验收通过。** 用户在 Arch Linux 的 KDE Plasma 6.8.3 Wayland 会话中完成以下检查，使用 KWin 6.8.3 和 Python 3.12.16。

| 检查项 | 实际结果 |
| --- | --- |
| 服务启动与脚本加载 | Python Collector 正常启动。KWin 首次加载脚本返回 `0`，重复加载返回 `-1`。脚本正常运行，`isScriptLoaded` 返回 `true`。 |
| 事件与时间戳 | `initial_window`、`window_activated` 和 `title_changed` 均写入 JSONL，UTC 时间戳正确。 |
| 桌面应用 | Chrome 标签页切换、VS Code 文件切换和 Konsole 标题变化均成功采集。 |
| 后台标题变化 | 后台延时改名后，测试标记 `DAYTRACE_BACKGROUND_PROBE` 仅出现在切回窗口的 `window_activated` 事件中。 |
| 脚本卸载 | `unloadScript` 返回 `true`，随后 `isScriptLoaded` 返回 `false`。卸载前后 JSONL 文件行数均为 42。 |
| 日志检查 | 验收期间，用户 journal 和当前用户可读的全部 journal 中均未检出测试标记。 |
| 接收服务退出 | `SIGTERM` 正常停止 Collector。查询 D-Bus 名称 `org.daytrace.Collector` 时，`NameHasOwner` 返回 `b false`。 |

本次 v0.0.1 验收只覆盖窗口采集。接收服务离线期间可能丢失事件。

## v0.0.1 已有测试结果

自动化测试与虚拟 KWin 联调于 2026-12-05 在 Arch Linux 上执行。项目虚拟环境使用 Python 3.12.16、uv 0.13.13、pytest 9.2.0 和 dbus-next 0.2.3。桌面软件包为 Plasma 6.8.3 和 KWin 6.8.3。

| 范围 | 状态 | 依据 |
| --- | --- | --- |
| KWin 窗口属性和信号 | 用户已实机验证 | `activeWindow`、`windowActivated`、`resourceClass`、`caption`、`captionChanged`、`windowAdded`。 |
| JavaScript 事件生成与监听去重 | 3 项通过 | Node.js 26.13.1 模拟焦点切换、前后台改名、空焦点及元数据校验，检查监听数量、方法参数和 UTC 时间戳。 |
| Python 校验与写入 | 16 项通过 | 校验事件、JSONL 编码、文件权限和追加写入；模拟短写回滚并检查固定错误文本。 |
| Python 会话 D-Bus | 3 项通过 | 使用 dbus-daemon 1.16.4 和 busctl 调用接收服务，覆盖正常收发和故障退出。 |
| 虚拟 KWin → D-Bus → JSONL | 通过 | 在私有会话总线上运行 `kwin_wayland --virtual`，用 `qdbus6` 加载仓库脚本。两个 Qt 测试窗口每 200 ms 改名，共收到 12 条记录。初始记录、切换、前台改名和后台过滤符合预期。重复加载返回 `-1`，卸载后文件行数稳定。KWin 和接收端的标准输出及错误输出均无合成标题。 |

## 自动测试

在项目根目录执行。自动 D-Bus 联调需要 `dbus-daemon` 和 `busctl`，JavaScript 模拟测试需要 Node.js。

```bash
uv sync --locked
uv run --locked pytest
DAYTRACE_DBUS_TEST=1 uv run --locked pytest
node tests/kwin.test.cjs
```

v0.0.1 默认运行结果为 16 项通过、3 项联调跳过。设置 `DAYTRACE_DBUS_TEST=1` 后，19 项全部通过。每项联调启动自己的私有总线，检查三类窗口事件的 `b true` 响应、拒绝无效事件后的继续接收、名称冲突、输出隐私、总线断开，以及 `SIGINT` 和 `SIGTERM` 后的名称释放。

## 手工 D-Bus 联调

可以先验证接收接口。在项目目录启动一个私有会话 shell。

```bash
uv sync --locked
dbus-run-session -- bash
test_dir=$(mktemp -d)
env -u WAYLAND_SOCKET WAYLAND_DISPLAY="$test_dir/absent" DBUS_SYSTEM_BUS_ADDRESS="$DBUS_SESSION_BUS_ADDRESS" \
    .venv/bin/daytrace --output "$test_dir/events.jsonl" &
collector_pid=$!
```

以上命令使用不存在的 Wayland 套接字，两条 D-Bus 地址均指向测试总线。服务报告 D-Bus 就绪后执行以下调用。预期依次返回 `b true`、`b false`，窗口业务事件中只有第一条消息，另有 Collector 与各来源的控制记录。

```bash
busctl --user call org.daytrace.Collector /org/daytrace/Collector org.daytrace.Collector \
    RecordEvent ssss '2026-12-05T02:00:00.123Z' initial_window daytrace-test '合成标题'
busctl --user call org.daytrace.Collector /org/daytrace/Collector org.daytrace.Collector \
    RecordEvent ssss '2026-12-05T02:00:00+08:00' title_changed daytrace-test '应拒绝'
cat -- "$test_dir/events.jsonl"
kill -TERM "$collector_pid"
wait "$collector_pid"
exit
```

## KDE Plasma Wayland 桌面复测步骤

在日常 Plasma Wayland 会话的项目目录中打开 Bash，准备两个具有不同合成标题的测试窗口。运行以下命令，保留此终端用于加载、卸载及核对结果。

```bash
uv sync --locked
test_dir=$(mktemp -d)
since=$(date --iso-8601=seconds)
.venv/bin/daytrace --output "$test_dir/events.jsonl" &
collector_pid=$!
```

1. 等待服务输出 `DayTrace is listening on the session bus.`。
2. 按 [README](../README.md) 加载 KWin 脚本。记下加载时的活跃窗口，使按 `event_type` 筛选，检查加载时的窗口业务记录为 `initial_window`，应用和标题与该窗口一致。
3. 在两个窗口间切换数次，再新开一个窗口并激活它。检查每次对应的 `window_activated`。核对入参齐全，时间戳以 `Z` 结尾。
4. 修改前台窗口标题。可以切换到不同标题的浏览器标签，或改动测试文档的标题。检查每次 KWin 标题变化只有一条 `title_changed`。随后重复切换窗口并再次改标题，检查监听没有重复注册。
5. 安排后台窗口延时改标题。可在浏览器打开本地测试 HTML，使用 `<button onclick="setTimeout(() => { document.title = 'DAYTRACE_BACKGROUND_PROBE'; }, 5000)">延时改标题</button>`。点击后切到另一个窗口并等待五秒。检查输出没有包含该标记的 `title_changed`。切回浏览器后，预期 `window_activated` 包含新标题。
6. 通过 README 的命令卸载脚本，等 `isScriptLoaded` 返回 `false`。待最后的窗口事件写入后，执行 `grep -Ec '"event_type": "(initial_window|window_activated|title_changed)"' "$test_dir/events.jsonl"`，再次切换窗口并修改标题，重复计数，预期窗口记录行数相同。v0.0.2 的空闲通知仍可继续写入。运行 `cat -- "$test_dir/events.jsonl"` 核对以上各步。
7. 在活动文件中确认激活事件确实含有测试标记后，用下列命令分别检查用户 journal 和当前用户可读的全部 journal。预期均无匹配项。停止接收服务后，最后一条命令预期返回 `b false`。

```bash
journalctl --user --since "$since" --grep 'DAYTRACE_BACKGROUND_PROBE' --no-pager
journalctl --since "$since" --grep 'DAYTRACE_BACKGROUND_PROBE' --no-pager
kill -TERM "$collector_pid"
wait "$collector_pid"
busctl --user call org.freedesktop.DBus /org/freedesktop/DBus org.freedesktop.DBus \
    NameHasOwner s org.daytrace.Collector
```
