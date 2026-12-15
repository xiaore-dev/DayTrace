# v0.0.4 Event 契约与 Android 适配

审计依据：`events.py`、`service.py`、ADR 0004/0005，以及 `v0.0.4` tag。schema_version 当前为整数 1。

## 字段

| 字段 | 实际含义与约束（代码证实） |
| --- | --- |
| schema_version | 必须为精确整数 1；未知版本拒绝。旧格式以字段缺失识别。 |
| event_type | 9 种业务观察：`initial_window`、`window_activated`、`title_changed`、`idle_started`、`idle_ended`、`screen_locked`、`screen_unlocked`、`system_suspended`、`system_resumed`；另有 collector 控制行、`source_snapshot`、`source_unavailable`、`window_cleared`。 |
| source | 窗口事件归 `window`；idle、screen、sleep 分别归对应源；开始/停止归 `collector`。 |
| timestamp | UTC 时间。窗口观察用源样本时间；非窗口记录与 observed_at 相同。校验接受 UTC 秒至微秒输入，Record 必须规范化到毫秒 Z。 |
| observed_at | Collector 接受/写入时刻，UTC 毫秒；用于墙钟异常分析及样本年龄。 |
| elapsed_ms | run 内非负整数单调毫秒，采集端由 Linux `CLOCK_BOOTTIME` 差值产生，包含睡眠时间。 |
| sequence | 每 run 从 1 连续分配；1 必须为 `collector_started`。回放检测重复、冲突、缺号、回退。 |
| run_id | 标准小写格式 UUID，标识一次 Collector 运行。 |
| current | 仅窗口样本要求布尔值；false 表示迟到/过期/越边界样本，不更新窗口状态。 |
| state | 快照状态：window `present/none/unknown`，idle `active/idle`，screen `locked/unlocked`，sleep `preparing/awake`。其他类型不得带 state。 |
| on_load | 可选 true，只允许 window `source_snapshot` 且状态 none/unknown，表示脚本加载初始结果。 |
| app/title | 窗口元数据：app 非空白、最多 256 字符；title 可空、最多 4096 字符；均禁 NUL 和无效 UTF-8 标量。非窗口元数据必须为空。 |

非窗口控制行使用 timestamp=observed_at。原始四字段历史行仍按旧校验器读取，不会被提升为 schema 1，也不能赋予伪造的 run/sequence。

## Kotlin 解析器进度

2026-12-15 新增 `android/app/src/main/java/org/daytrace/core/DayTraceRecordParser.kt`：解码 v0.0.4 四字段 legacy 与 schema 1 记录，检查重复 JSON key、精确字段集合、时间/UUID/sequence、来源/状态/current/on_load 和 app/title 规则；输出安全诊断，不回显输入内容。未知版本返回 `unknown_schema`，未知事件返回 `unknown_event`，缺少换行的物理尾行返回 `incomplete_line`。解析器不做 Replay/Session/Statistics，不将 Android 私有 raw journal 当作 schema 1。

API 34 instrumentation 测试读取 `docs/cross-platform/fixtures/*.jsonl` 共用夹具，覆盖所有夹具行、legacy 保留、重复 key、未知版本、安全错误上下文、source/state/current、字段类型、错误时间、UTF-8、码点长度、NUL 和孤立代理项。Kotlin 解析器当前以 Android `JsonReader` 解码，业务模型字段独立于采集 API；与 Python `read_record` 的完整边界对照还需扩展。

## Android 适配与 schema 2 评估

**建议：**首版 Android 可经规范化器输出 schema 1 所表达的共同语义；source 名称、事件时间与观测时间、run、sequence、四维状态和质量诊断必须保持可解释。Android 特有证据如采集批次/权限变化，若 schema 1 无法无损表达，应先列出具体反例及消费者影响。

**schema 2 尚无充分理由直接确定。**若可用独立 source 名称、现有事件类型/快照、timestamp/observed_at 和本地 sidecar 元数据表达，则不升级，保护兼容性。若 Android 需要不同时间基准、权限/可见性置信度、批次缺失语义，且无法避免误读，提出版本化变更提案；不得改写 schema 1 历史行。需定义双读策略、迁移/导出行为和一致性样例后再决策。

**待验证：**UsageStats 事件是否能提供可信的源发生时刻、稳定包名及休眠跨越后可比较的单调时间；该答案决定是否需要额外字段。

## Android 时间轴适配（官方语义与架构建议）

官方文档定义 `UsageEvents.Event.getTimeStamp()` 为自 Unix epoch 起的毫秒数；UsageStats 查询范围同样使用 wall-clock 时间。Android `SystemClock.elapsedRealtime()` 则自本次启动起单调递增且包含 deep sleep。[UsageEvents.Event](https://developer.android.com/reference/android/app/usage/UsageEvents.Event) · [SystemClock](https://developer.android.com/reference/android/os/SystemClock)

**架构建议：**如果 Android 采集器轮询查询并收到历史事件，`timestamp` 应保留事件时间，`observed_at` 写读取/接收时间；不能把所有批量历史事件的 elapsed_ms 直接设为当前时刻。可在查询锚点采集 `(currentTimeMillis, elapsedRealtime)`，在同一启动周期且 wall clock 未跳变时把事件时间映射到启动内单调毫秒，排序后追加；进程重启沿用同一 boot 时间轴仍需稳定 run 设计。时间改变、负映射、boot 变化或无法判断的时间范围必须标记不确定并切断/保守处理。

2026-12-15 新增纯 Kotlin `WallElapsedClockBridge` 算法原型和 JVM 合成测试。函数要求两个锚点具有相同且非空的调用方 boot epoch ID，事件时间必须落在锚点 wall 时间范围内，并由调用方显式给出最大容忍漂移；通过检查后按整数比例映射，拒绝跨 boot、wall 回拨、elapsed 不递增、漂移超限及锚点外事件。它没有默认漂移阈值，也没有接入 UsageStats 采集流程。测试只验证合成算术和拒绝策略，不证明 Android 能可靠获得 boot ID，也不证明线性插值能准确还原系统事件的真实发生时刻；端点采样一致也无法排除两个锚点之间发生后又恢复的墙钟跳变。

当前原型每次同步只保存查询完成后的一个 `(observed_at_epoch_ms, observed_elapsed_ms)` 锚点。最近 24 小时查询中的历史事件位于该时刻之前，不在双锚点覆盖范围内，因此桥接器会拒绝这些行；不能用本次单锚点外推伪造 elapsed。若采用实时轮询，可为连续观测窗口保存成对锚点，但采集频率、漂移阈值、设备 boot 身份和轮询断档规则仍须实机验证。

**兼容性含义：**schema 1 字段在表达层面足以分别存事件时间、观测时间和单调坐标，但 v0.0.4 Collector 目前生成的是接收顺序 elapsed_ms，Replay 也要求 sequence/elapsed 关系有效。Android 若要回补历史事件，需新的平台归一化与持久 run/排序设计；不能将 Android 事件直接写入并假定 Python v0.0.4 会正确处理。应先用黄金样例验证该适配，之后再判断是否需要 schema 2 字段（例如显式时间坐标/估算质量）。

更具体的约束是：schema 1 要求 `sequence=1` 为 `collector_started`，其后序号顺序必须对应不回退的 run 内 elapsed_ms。Android 进程启动后查到的 UsageEvents 可能早于本 Collector 进程启动。以进程启动为 run 起点会让补录事件的 elapsed_ms 早于 started；把它们按查询顺序追加则违背单调时间排序；新进程又不能无状态续写旧 run 的 sequence。不能把这三种冲突用 elapsed=0 或伪造 started 行掩盖。

**架构取舍（待定）：**若 Android 选择只采集当前 Collector 运行内的新事件并把之前缺口保留为 UNKNOWN，schema 1 可能继续可用。若承诺进程重启后回补之前的 UsageEvents，则需要设计历史导入/独立 backfill run/持久化采集 run 及重复去重机制；这可能要求 schema 2 或独立的导入记录契约。因此 schema 2 是否必要，取决于 Android 是否要承诺历史补录，当前不能结论为“不需要”。

**待验证：**模拟器测试未改变系统时钟，也未跨设备重启、时区变化或 RTC 校时；本节映射只是建议，不是已实现行为。

## Run 边界与设备重启

Android `elapsedRealtime()` 随本次设备启动计时，设备重启后归零。**建议**每个 boot epoch 使用独立 run_id/单调坐标；采集进程被系统杀死再启动但设备未重启时，是否沿用 boot 轴还是建立新 run，需和 `collector_started/stopped`、sequence 持久化策略一起定义。UsageEvents 的 `DEVICE_SHUTDOWN` 不能代表精确关机点，旧 run cutoff 应止于最后可靠采集证据，未知尾部不外推。[Android UsageEvents.Event](https://developer.android.com/reference/android/app/usage/UsageEvents.Event)
