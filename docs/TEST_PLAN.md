# DayTrace v0.0.1 测试计划与验收记录

## 真实桌面验收记录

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

长期运行稳定性尚未验证。接收服务离线期间可能丢失事件。v0.0.1 尚未实现用户空闲检测，该功能列入 v0.0.2 规划。

## 已有测试结果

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

默认运行结果为 16 项通过、3 项联调跳过。设置 `DAYTRACE_DBUS_TEST=1` 后，19 项全部通过。每项联调启动自己的私有总线，检查三类事件的 `b true` 响应、拒绝无效事件后的继续接收、名称冲突、输出隐私、总线断开，以及 `SIGINT` 和 `SIGTERM` 后的名称释放。

## 手工 D-Bus 联调

可以先验证接收接口。在项目目录启动一个私有会话 shell。

```bash
uv sync --locked
dbus-run-session -- bash
test_dir=$(mktemp -d)
.venv/bin/daytrace --output "$test_dir/events.jsonl" &
collector_pid=$!
```

服务报告监听就绪后执行。预期两次调用依次返回 `b true`、`b false`，输出文件只有第一条消息。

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
6. 通过 README 的命令卸载脚本，等 `isScriptLoaded` 返回 `false`。待最后的事件写入后，执行 `wc -l < "$test_dir/events.jsonl"`，再次切换窗口并修改标题，重复计数，预期行数相同。运行 `cat -- "$test_dir/events.jsonl"` 核对以上各步。
7. 在活动文件中确认激活事件确实含有测试标记后，用下列命令分别检查用户 journal 和当前用户可读的全部 journal。预期均无匹配项。停止接收服务后，最后一条命令预期返回 `b false`。

```bash
journalctl --user --since "$since" --grep 'DAYTRACE_BACKGROUND_PROBE' --no-pager
journalctl --since "$since" --grep 'DAYTRACE_BACKGROUND_PROBE' --no-pager
kill -TERM "$collector_pid"
wait "$collector_pid"
busctl --user call org.freedesktop.DBus /org/freedesktop/DBus org.freedesktop.DBus \
    NameHasOwner s org.daytrace.Collector
```
