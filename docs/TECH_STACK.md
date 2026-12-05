# 技术栈与传输约定

| 层 | 技术 | 职责 |
| --- | --- | --- |
| 桌面 | Arch Linux、KDE Plasma 6.8.3、KWin 6.8.3、Wayland | 提供窗口属性及焦点、标题变化信号。 |
| 发送端 | KWin Scripting JavaScript | 监听 `windowActivated` 和窗口 `captionChanged`，通过 `callDBus` 发送四个字符串。 |
| 空闲检测 | PyWayland 0.4.19、Wayland `ext-idle-notify-v1` | 在当前用户的 Wayland 连接上监听所选 seat 的 `idled`、`resumed`。 |
| 会话生命周期 | `asyncio`、`dbus-next`、KScreenLocker、systemd-logind | 通过独立的会话总线及系统总线连接查询基线，订阅锁屏和睡眠流程信号。 |
| 接收端 | Python 3.12+、`asyncio`、`dbus-next` | 在用户会话总线上导出接口，校验事件并写入本地文件。 |
| 工具 | uv、pytest、Node.js（可选） | 锁定依赖、运行 Python 测试，以及用模拟 KWin 对象测试 JavaScript。 |

## 窗口事件 D-Bus 接口

| 项目 | 值 |
| --- | --- |
| 总线 | 用户会话总线 |
| 服务名与接口名 | `org.daytrace.Collector` |
| 对象路径 | `/org/daytrace/Collector` |
| 方法 | `RecordEvent` |
| 入参签名 | `ssss`，顺序为 `timestamp`、`event_type`、`app`、`title` |
| 返回签名 | `b`。成功追加返回 `true`，校验或写入失败返回 `false`。 |

KWin 用 `Date.toISOString()` 在事件源生成 UTC 时间戳。服务校验日期时间并统一为 `Z` 后缀，接受秒精度和一至六位小数秒。`RecordEvent` 接受 `initial_window`、`window_activated` 和 `title_changed`。`app` 的最大长度为 256 个字符且不能全是空白。`title` 的最大长度为 4096 个字符且允许为空。两个字段都禁止 NUL 字符。

脚本用 `WeakSet` 确保每个激活过的窗口只连接一次标题信号。收到标题信号时先判断窗口是否活跃，再读取元数据。新建窗口获得焦点时由 `windowActivated` 处理。应用标识为空白，或应用标识、标题包含 D-Bus 字符串无法表示的 NUL 时，脚本跳过本次发送。

接收服务独占 D-Bus 名称，同一用户会话只有一个接收实例。输出为追加式 UTF-8 JSONL。脚本异步发送，服务离线或写入失败期间的事件可能丢失。会话内能访问该服务的其他进程也可以构造事件。原型使用同一受信用户会话作为边界。

接口参考 [KWin Scripting API](https://develop.kde.org/docs/plasma/kwin/api/)、[KWin 6.8.3 脚本实现](https://github.com/KDE/kwin/blob/v6.8.3/src/scripting/scripting.cpp) 和 [dbus-next 服务文档](https://python-dbus-next.readthedocs.io/en/latest/high-level-service/index.html)。

## Wayland 空闲通知

启动时从注册表选择第一个公布的 `wl_seat`，按合成器公布的 `ext_idle_notifier_v1` 版本选择请求。接口名称中的 `v1` 是协议名称的一部分，注册表中的版本决定可以发送哪些请求。

| 合成器公布的版本 | 请求 | 语义 |
| --- | --- | --- |
| 2 或更高 | 以版本 2 绑定，调用 `get_input_idle_notification` | 通过指定 seat 的输入活动判断空闲，忽略 idle inhibitor。 |
| 1 | `get_idle_notification` | 活动由合成器定义。存在有效 idle inhibitor 时，合成器不得将通知对象置为空闲。 |
| 缺少 notifier 或 seat | 无订阅 | 状态为未知，报告错误，窗口事件仍可写入。 |

协议阈值为无符号 32 位毫秒数。CLI 接受正整数秒并乘以 1000，所以上限为 4294967 秒。检测器借助 `asyncio` 等待 Wayland 文件描述符可读，有通知时才派发。连接失败、所选全局对象移除或合成器缺少协议时，检测器释放连接并在 30 秒后重试。缺少 Python 绑定时会输出固定错误，当前进程停止空闲检测。新订阅的状态从协议初始值开始，断线和退出本身不产生恢复事件。

Collector 将状态转换直接追加到窗口事件使用的 JSONL 文件。`idle_started` 和 `idle_ended` 的 `app`、`title` 均为 `""`。`timestamp` 取 Collector 处理通知时的 UTC 时间，保留三位小数秒。协议事件没有原始输入时间戳。D-Bus 方法收到空闲事件名会返回 `false`。

绑定与版本的选择依据见[空闲检测 ADR](adr/0002-idle-detection.md)。时序及验收标准见 [PRD](PRD.md) 和[测试计划](TEST_PLAN.md)。

## 锁屏与睡眠流程

| 来源 | 总线、服务及对象路径 | 接口 | 初始读取 | 订阅 |
| --- | --- | --- | --- | --- |
| KScreenLocker | Session Bus · `org.freedesktop.ScreenSaver` · `/ScreenSaver` | `org.freedesktop.ScreenSaver` | `GetActive() → b` | `ActiveChanged(b)` |
| systemd-logind | System Bus · `org.freedesktop.login1` · `/org/freedesktop/login1` | `org.freedesktop.login1.Manager` | `org.freedesktop.DBus.Properties.Get` 读取 `PreparingForSleep`，返回包含布尔值的 variant | `PrepareForSleep(b)` |

两路监控分别绑定当前服务所有者，成功订阅并取得初始状态后只写变化。连接失败、接口不可用或服务所有者变化时，该来源进入未知状态并报告固定诊断。恢复后重新订阅并查询基线。睡眠流程返回时，锁屏监控再向当前 KScreenLocker 核对状态。

这些专用连接与 Collector 持有 `org.daytrace.Collector` 名称的主连接独立。某路监控失败时，其他可用来源继续工作。若主连接丢失，Collector 按原有行为退出，本次进程的全部观察期结束。每次退出均释放生命周期监控的监听器、连接和异步任务。

四类生命周期事件由 Collector 直接追加到同一 JSONL 文件，时间戳精确到 UTC 毫秒，应用和标题留空。`RecordEvent(ssss) → b` 仍只接收三类窗口事件。语义与限制见[会话生命周期 ADR](adr/0003-session-lifecycle.md)。
