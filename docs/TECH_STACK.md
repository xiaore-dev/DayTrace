# 技术栈与传输约定

| 层 | 技术 | 职责 |
| --- | --- | --- |
| 桌面 | Arch Linux、KDE Plasma 6.8.3、KWin 6.8.3、Wayland | 提供窗口属性及焦点、标题变化信号。 |
| 发送端 | KWin Scripting JavaScript | 监听 `windowActivated` 和窗口 `captionChanged`，通过 `callDBus` 发送四个字符串。 |
| 接收端 | Python 3.12+、`asyncio`、`dbus-next` | 在用户会话总线上导出接口，校验事件并写入本地文件。 |
| 工具 | uv、pytest、Node.js（可选） | 锁定依赖、运行 Python 测试，以及用模拟 KWin 对象测试 JavaScript。 |

## D-Bus 接口

| 项目 | 值 |
| --- | --- |
| 总线 | 用户会话总线 |
| 服务名与接口名 | `org.daytrace.Collector` |
| 对象路径 | `/org/daytrace/Collector` |
| 方法 | `RecordEvent` |
| 入参签名 | `ssss`，顺序为 `timestamp`、`event_type`、`app`、`title` |
| 返回签名 | `b`。成功追加返回 `true`，校验或写入失败返回 `false`。 |

KWin 用 `Date.toISOString()` 在事件源生成 UTC 时间戳。服务校验日期时间并统一为 `Z` 后缀，接受秒精度和一至六位小数秒。`event_type` 只接受 [PRD](PRD.md) 中列出的类型。`app` 的最大长度为 256 个字符且不能全是空白。`title` 的最大长度为 4096 个字符且允许为空。两个字段都禁止 NUL 字符。

脚本用 `WeakSet` 确保每个激活过的窗口只连接一次标题信号。收到标题信号时先判断窗口是否活跃，再读取元数据。新建窗口获得焦点时由 `windowActivated` 处理。应用标识为空白，或应用标识、标题包含 D-Bus 字符串无法表示的 NUL 时，脚本跳过本次发送。

接收服务独占 D-Bus 名称，同一用户会话只有一个接收实例。输出为追加式 UTF-8 JSONL。脚本异步发送，服务离线或写入失败期间的事件可能丢失。会话内能访问该服务的其他进程也可以构造事件。原型使用同一受信用户会话作为边界。

接口参考 [KWin Scripting API](https://develop.kde.org/docs/plasma/kwin/api/)、[KWin 6.8.3 脚本实现](https://github.com/KDE/kwin/blob/v6.8.3/src/scripting/scripting.cpp) 和 [dbus-next 服务文档](https://python-dbus-next.readthedocs.io/en/latest/high-level-service/index.html)。
