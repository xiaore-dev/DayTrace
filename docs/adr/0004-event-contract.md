# ADR 0004 · 原始事件契约与观测边界

v0.0.4 Stage A 采用逐行版本化、单文件追加。每次成功取得服务名和文件写锁后开始一个 run。旧格式原地保留。v0.0.4 沿用原依赖，事件格式独立使用整数版本 1。业务事件的定义见 [PRD](../PRD.md)。

## 行格式

| 字段 | 契约 |
| --- | --- |
| `schema_version` | 整数 1，独立于软件版本。 |
| `run_id`、`sequence` | 每次运行生成新 UUIDv4。单线程同步写入，成功写入才占用序号，从 1 连续递增。 |
| `source` | `collector`、`window`、`idle`、`screen` 或 `sleep`。 |
| `event_type` | 原九种业务事件，或下述五种控制记录。 |
| `timestamp`、`observed_at` | 前者为 KWin 生成样本的时间，本地通知和控制记录用 Collector 处理时间。后者为 Collector 处理本次记录的 UTC 墙钟。新行均使用三位小数秒、Z 后缀。旧 IPC 的零偏移、秒及微秒输入仍接受，更细小数向下截至毫秒。 |
| `elapsed_ms` | 从本 run 开始采样的 Linux CLOCK_BOOTTIME 差值（毫秒，包含睡眠）。与相邻 observed_at 的差值对照可发现墙钟跳变。跨 run 无可比性。 |
| `app`、`title` | 每行都有。三类窗口业务事件和 present 快照填写元数据，其余为空串。 |
| `state` | 仅 source_snapshot 有，枚举值见下表。 |
| `current` | 仅 KWin 发来的样本有。false 保留原始事实，但不能更新当前状态、续期或闭合区间。true 也仅确认采样时刻。 |
| `on_load` | 脚本初次观察为空或无法识别时在快照写 true。有效窗口沿用 initial_window 表示加载。其他行省略。 |

按 run 和 sequence 重放。相邻序号缺口、损坏行、未来版本均构成证据中断。消费者应显式报告并隔离不完整的观察期。不能按 timestamp 或 UUID 跨 run 排序配对。观察延迟可由 observed_at 与 timestamp 对照；系统时钟调节、排队和调度延迟不能仅凭两者完全区分。遇到时钟冲突保持时长未知。

`read_record(line)` 逐行返回 Record 或单独的旧类型 ActivityEvent。历史四字段保留原有时间精度，只有发生过该业务观察可知，运行、序号、接收时间、基线与截止均未知。非法行抛出固定 ValueError。该入口校验单行；序号连续性和区间处理属于下阶段。

## 生命周期与来源

| 记录 | 可据此确定 |
| --- | --- |
| collector_started | sequence=1。四路状态全部重置为未知，分别等待证据。 |
| collector_stopped | 正常接到 SIGINT/SIGTERM 的截止点。同步关闭接收门，后续取消监控不写记录。 |
| source_snapshot | 以下枚举描述当前基线或重新确认。重连可以得到与旧订阅相同的值，两次基线之间仍有间断。 |
| source_unavailable | 指定来源的基线失效或尚不可用，等待新证据。同一连续不可用期间合并重复报告。 |
| window_cleared | KWin 焦点信号明确给出空窗口。无前台窗口是已知状态。 |

| 来源 | 确认 | 失效和重新确认 |
| --- | --- | --- |
| window | initial_window、激活和前台标题变化包含完整窗口元数据。首次/周期快照可为 present、none、unknown。unknown 表示脚本能回应，但此样本无法识别窗口。 | 启动先写 unavailable。监听 KWin NameOwnerChanged，拒绝已经换下的所有者通过窗口接口迟到的调用。焦点为空立即上报；每 60 秒重读一次实际 activeWindow，可覆盖 Collector 重启、无新激活及失联恢复。 |
| idle | Wayland 往返确认后写 active 或 idle。按协议，新订阅从非空闲开始；确认前已派发的通知折叠进基线。基线无法还原订阅前的输入历史。 | seat/notifier 移除、连接或绑定失败时失效。可重试的故障 30 秒后重新订阅，用新对象隔离旧回调。重复转换不落盘。 |
| screen | 当前 KScreenLocker 唯一所有者的 GetActive 结果为 locked / unlocked。启动时已锁只写快照。 | 换主、接口/连接失效后独立重订阅。所有者、代数和查询期间的信号计数保护基线。唤醒时继续核对锁屏状态，已知连续期内核对发现变化按此时记录转换。 |
| sleep | logind 当前 PreparingForSleep 为 preparing / awake；awake 表示当前未处于睡眠准备流程。 | 与 screen 独立，换主与断线后重新确认。保留 PrepareForSleep 信号原语义；准备时间与硬件真正入睡可能不同，返回后仍可能锁定或空闲。 |

每条 idle、screen、sleep 的业务转换和已确认快照同时使先前的窗口推断到期；有已确认样本时紧随其后写窗口失效行。即使两行之间进程退出，第一行本身已是边界。解锁、唤醒和恢复输入后，需要新的窗口样本。窗口首次加载也从新观察开始，卸载到重载之间的连续性未知。

## KWin 消息与有效期

RecordEvent(ssss) → b 的白名单仍为三种窗口业务事件。新增窄接口 WindowSnapshot(ssss) → b，参数依次为时间、窗口状态、应用、标题。present、none、unknown 报告采样结果，initial_none / initial_unknown 标记加载时基线，cleared 来自空焦点信号。所有非 present 状态要求空元数据。两个接口均在原受信用户会话内，true 表示本次追加成功。source、运行号、序号和本地生命周期事件均由 Collector 决定。

KWin 6.8.3 为 JS 提供 QTimer。脚本随焦点和标题变化即时发送，每分钟重新采样一次。callDBus 异步返回；传输错误不会交给 JS 成功回调。脚本不重发旧载荷，也不打印调用参数。没有可靠的脚本卸载 JS 回调。isScriptLoaded 的单次查询只能证明查询时加载过，无法证明窗口事件送达，因此采用携带实际状态的低频快照。[KWin 6.8.3 脚本实现](https://raw.githubusercontent.com/KDE/kwin/v6.8.3/src/scripting/scripting.cpp)

窗口样本须在接收时已发生、年龄小于 90 秒，严格晚于运行/失效边界，且不早于上个可信窗口样本。边界同毫秒的样本保守标记 current=false，等待下一次确认。按样本当时的年龄扣减剩余有效期，Collector 到期时写 unavailable。读者以 elapsed_ms 加剩余有效期计算最远上界，调度延迟可使实际失效行更晚。墙钟回拨后可能需要等待时间追平才能确认新窗口。

有效期是外推上限。两次成功消息之间仍可能发生静默卸载、消息丢失或短暂切换，快照只恢复当下。需要严格连续证据的统计应将无法确认的间隔单列。旧脚本仍能上报原事件，静止窗口没有周期续期。建议同时更新脚本和 Collector。

## 退出与持久化

正常停止追加末行并关闭入口。主总线断开、SIGKILL、写入故障和崩溃都可能留下没有 stopped 的 run。异常运行的证据止于最后一条完整记录，之后未知；最后一条不是精确崩溃时间。新 run 不能补闭旧 run。

文件沿用私有普通文件、属主和末级路径拒绝符号链接约束。取得独占建议锁后读取最后一个字节，阻止两个 Collector 共写或在截断行后继续拼接；已有文件需对属主可读写。尾行不完整时保留原件并报错，可指定另一私有文件继续采集。短写或写入异常尽力截回原长度，输出固定诊断并关闭本 run，避免监控在漏写转换后继续声称连续。成功追加表示交给内核；不逐行 fsync，也不申请休眠抑制锁。
