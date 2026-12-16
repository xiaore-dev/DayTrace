# Android 原始事件本地日志契约（原型）

本文定义当前 Android 能力原型的 app-private JSONL 格式，便于审查和后续替换。它不是产品级跨平台协议，也不能作为 `schema_version=1` 的输入。格式身份为 `record_format=daytrace.android.usage-event`、`record_version=1`。

## 生命周期与原子性

- 只有用户主动同步时发起最近 24 小时 UsageEvents 查询；每次查询结果形成一个 sync checkpoint。
- 日志路径为 Android `filesDir/android-usage-events.jsonl`，应用卸载或用户确认清除会移除。
- 使用 Android `AtomicFile` 重写完整日志。文件必须由换行结尾；不完整尾行、非法 JSON 或未知格式/版本按损坏处理并拒绝追加，不静默丢弃已有数据。
- 当前没有自动保留期限。每次追加都读入并重写完整日志，存储和内存成本随历史增长；正式实现前需确定保留/清理策略和大文件行为。

## 记录类型

每一行都是独立 JSON 对象，均含格式标识、版本和类型。

### `sync_checkpoint`

字段：`sync_id`、`permission_granted`、`query_start_epoch_ms`、`query_end_epoch_ms`、`observed_at_epoch_ms`、`observed_elapsed_ms`、`query_status`、`returned_event_count`、`newly_stored_event_count`。其中 `returned_event_count` 是本原型在查询结果中过滤出已知 event type 且 package name 非空后的候选事件数，尚未去重；它不是 Android API 原始 `UsageEvents` stream 的总记录数。`newly_stored_event_count` 是去重后新增持久化的事件数。

`query_status` 仅允许：`read_success`、`empty_result`、`null_stream`、`permission_denied`、`read_failed`。`empty_result` 表示过滤后没有候选事件；若系统只返回白名单之外的类型，也会得到该状态。空结果和空流与无权限分开，不表示时间段内没有活动。观察时刻是完成查询后记录时刻；elapsed 是本次设备启动内的 Android `elapsedRealtime` 读数，不能跨 boot 比较。

### `usage_event`

字段：`event_id`、`sync_id`、`event_time_epoch_ms`、`observed_at_epoch_ms`、`observed_elapsed_ms`、`event_type`、`package_name`。

时间是系统 UsageEvents 返回的 wall-clock epoch 毫秒；观察时间和 elapsed 表示本应用查询并保存该记录的时刻，不能把 elapsed 当作事件发生时刻。`package_name` 是本地敏感使用元数据。Activity class 只参与 ID 计算，不持久化；标题和输入内容不采集。

原型允许的 event_type 白名单：`ACTIVITY_RESUMED`、`ACTIVITY_PAUSED`、`ACTIVITY_STOPPED`、`KEYGUARD_SHOWN`、`KEYGUARD_HIDDEN`、`SCREEN_INTERACTIVE`、`SCREEN_NON_INTERACTIVE`、`DEVICE_SHUTDOWN`、`DEVICE_STARTUP`、`USER_INTERACTION`。未识别类型被跳过，不产生记录；该白名单不是状态等价声明。

## 去重与不可保证项

`event_id` 是 SHA-256：先按事件时间、类型、package、class 构造签名，再附加本次查询中同签名事件的出现序号。出现序号避免把完全相同毫秒上的重复事件折叠为一条。相同结果集重复查询时序号稳定，已记录事件不再追加；每次同步仍追加 checkpoint。

UsageEvents 没有由本原型确认的跨查询全局事件 ID。因此，若系统在查询范围内插入/丢弃/重排了同签名事件，出现序号可能变化，可能造成重复或误去重。该算法只是原型幂等启发式，不是无损 exactly-once 契约。真实设备验证及更稳健的游标/重叠窗口策略尚未完成。

日志不提供 schema 1 的 run、sequence 或统一状态。批次中的历史 event time 可能早于 observed time，且设备重启后 elapsed 归零；不得直接送入 v0.0.4 Replay，也不得把 checkpoint 的 observed elapsed 复制为事件发生 elapsed。是否支持历史补录仍是待确认的产品选择。

## 兼容与后续演进

`record_version` 只版本化这个 Android 私有原始格式，与 DayTrace schema_version 独立。版本 1 的读取器遇到未知版本应失败并保留原文件；格式变更需独立迁移或新文件策略，不能通过改写历史 JSONL 冒充 schema 1/2。

当前实现会校验记录类型/版本、非负时间与计数、UUID、event ID 形状、event type/package、checkpoint 与 event 的数量/ID 关联，并对未知字段版本、未知记录类型和损坏行 fail closed。instrumentation 测试覆盖 AtomicFile 提交失败后旧日志恢复。仍未定义 checksum、防止外部编辑、防止超大文件读取、自动恢复或保留期限；这些策略和真实设备上的容量行为仍待产品化前确定。
