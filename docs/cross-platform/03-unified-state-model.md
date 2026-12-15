# 统一四维状态模型

## 状态（代码证实）

| 维度 | 值 | Linux 证据 |
| --- | --- | --- |
| Window | PRESENT / ABSENT / UNKNOWN | KWin present/none/unknown、空焦点、失效、90 秒 TTL。 |
| Idle | ACTIVE / IDLE / UNKNOWN | Wayland idle notifier；订阅初值只代表新观察期。 |
| Screen | UNLOCKED / LOCKED / UNKNOWN | KScreenLocker 基线及变化。 |
| Sleep | AWAKE / PREPARING / UNKNOWN | logind `PreparingForSleep` 与信号。 |

分类按首个足以决定的条件：Sleep PREPARING → SUSPENDED；Sleep UNKNOWN → UNKNOWN；已知 awake 后 Screen LOCKED → LOCKED；Screen UNKNOWN → UNKNOWN；已知解锁后 Idle IDLE → IDLE；Idle ACTIVE 且 Window PRESENT/有效 → ACTIVE；其余 UNKNOWN。ACTIVE 仅表示条件成立，不代表生产力。

idle/screen/sleep 转换和快照会清空旧窗口证据；源失效只使该维未知。窗口过期为 UNKNOWN 窗口。除 ACTIVE 外不向外暴露 app/title。UNKNOWN 表示证据不足，不能解释成用户不活跃或应用为空。

## Kotlin 核心分类器进度

2026-12-15 已在 `android/app/src/main/java/org/daytrace/core/UnifiedStateModel.kt` 实现纯 Kotlin `UnifiedStateClassifier`，只接受四维已归一化状态，按以上优先级返回五类 Activity。JVM 测试覆盖 Sleep 优先级、Screen 优先级、Idle/Window 条件和 ACTIVE 基线。Replay、Session 和 Statistics 也已实现，并通过 13 组共享夹具与 Python v0.0.4 黄金输出核对。Android UsageEvents 采集层仍未调用这些核心模块；Android 的 idle/sleep 未知时仍不得伪造输入状态。

## 平台映射建议

| 维度 | Linux | Android 候选 | 映射原则 |
| --- | --- | --- | --- |
| Window | KWin 前台窗口 | UsageStats 可见/前台应用事件候选 | 包名属于应用归属；不可声称有窗口标题，能力不足时 UNKNOWN。 |
| Idle | Wayland 输入空闲 | 无已确认等价证据 | 不由“应用在后台”推断 IDLE；未观测则 UNKNOWN。 |
| Screen | KScreenLocker | `KEYGUARD_SHOWN/HIDDEN` 候选；模拟器已观察到 | 需真实设备核对 keyguard 语义；`SCREEN_INTERACTIVE` 不能代替 unlocked，`SCREEN_NON_INTERACTIVE` 不能代替 locked。 |
| Sleep | logind 准备/返回睡眠 | 系统休眠前后候选信号待核实 | 不用进程暂停或事件间隔代替睡眠事实。 |

**建议：**能力缺失、权限撤销、用户未授权、采集被系统暂停均显式表示来源不可用/UNKNOWN，并记录观察边界；不能填造状态。各平台分别定义源能力声明和适用质量标记，不改变共同分类优先级。

## Android 的 ACTIVE 语义冲突

现行 `classify()` 要求 idle=ACTIVE 才可能得到 Activity ACTIVE。Android UsageEvents 的 `USER_INTERACTION` 官方定义只是某 package 曾“以某种方式被用户交互”，并非连续输入活跃/空闲状态；不能直接映射为 idle=ACTIVE。[UsageEvents.Event](https://developer.android.com/reference/android/app/usage/UsageEvents.Event)

此外，分类第一步就是 Sleep：Sleep=UNKNOWN 会在检查 screen、idle 和 window 前直接得到 UNKNOWN。当前 Android 候选事件没有证实能提供与 logind 准备/返回流程一致的 Sleep 状态。`SCREEN_NON_INTERACTIVE` 包括屏幕关闭或 ambient 等状态，不是系统挂起信号；UsageEvents 的 `DEVICE_SHUTDOWN` 描述运行时关机流程，且其时间戳是数据库持久化时刻，不是精确的断电/睡眠边界。[UsageEvents.Event](https://developer.android.com/reference/android/app/usage/UsageEvents.Event)

所以只要 Android 无法给出 sleep=AWAKE 的可靠基线，分类就会始终 UNKNOWN；即使 sleep 基线可确认，idle 未观测也独立阻止 ACTIVE。夹具 [`android-foreground-idle-unknown.jsonl`](fixtures/android-foreground-idle-unknown.jsonl) 与 [`android-sleep-unknown.jsonl`](fixtures/android-sleep-unknown.jsonl) 分别展示两个阻断条件。

需在 Android 产品范围确认前选定方向：保持当前 Activity 语义并接受 Android 分类统计暂不可用，同时单独展示“观察到的前台应用”；或新增 `NOT_MEASURED/NOT_APPLICABLE` 能力语义及平台分类策略并评估统计可比性；或重新定义 ACTIVE（这会改变 Linux 已有含义，需要单独产品/兼容性决策）。本审计不代替产品作决定。

若后续选择单列 Android 前台观察指标，建议称为 `Activity resumed observation` 或同等明确名称，不复用 Statistics 中只累计 ACTIVE 的 `applications`。多窗口时多个 Activity 区间可能重叠，按 app 统计不能被当作互斥总量，也不应与五类 coverage 相加；先定义去重与归属策略再展示。

## 多窗口归属

官方文档说明 Android 10/API 29 起支持 multi-resume：多窗口中多个 Activity 可同时处于 RESUMED 状态。[Support multi-window mode](https://developer.android.com/develop/adaptive-apps/guides/support-multi-window-mode) `ACTIVITY_RESUMED` 事件因此不能在这些场景里自然构成唯一的 `window=PRESENT` 应用。若产品要覆盖分屏/桌面模式，需定义一个主应用选择规则或扩展为多项前台归属；UsageStats 当前证据不能给出 Linux KWin activeWindow 的等价焦点。
