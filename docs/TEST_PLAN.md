# DayTrace 测试计划与验收记录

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

以上命令使用不存在的 Wayland 套接字，两条 D-Bus 地址均指向测试总线。服务报告 D-Bus 就绪后执行以下调用。预期依次返回 `b true`、`b false`，输出文件只有第一条消息。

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
2. 按 [README](../README.md) 加载 KWin 脚本。记下加载时的活跃窗口，使用 `head -n 1 "$test_dir/events.jsonl"` 检查首条记录为 `initial_window`，应用和标题与该窗口一致。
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
