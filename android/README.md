# DayTrace Android · 本地 UsageEvents 原型

这是 Android 能力验证原型，不是完整采集器或可发布版本。项目使用 Kotlin + Jetpack Compose。用户主动点击同步后，应用查询最近 24 小时的 `UsageEvents`，把返回的白名单原始事件和查询检查点写入应用私有文件。

## 当前行为

- 显示 Usage Access 状态，提供系统设置入口，并在 Activity 返回前台时重新检查授权。
- 支持两种采集模式：
  - **手动同步**：点击"Save last 24 hours locally"查询最近 24 小时事件。
  - **后台服务**：点击"Start background collection"启动前台服务，每分钟自动采集事件。服务在通知栏显示持续通知，支持开机自启动。
- 查询区间为点击时刻前 24 小时。系统结果可能延迟、缺失或为空；空结果、无权限、空流和读取错误分别记录，不解释成“没有活动”。
- 支持白名单事件：Activity resumed/paused/stopped、Keyguard shown/hidden、screen interactive/non-interactive、device startup/shutdown、user interaction。未知类型跳过。
- 数据写在 `filesDir/android-usage-events.jsonl`，使用 `AtomicFile` 完整替换以避免半写文件；每次同步先记检查点，再写新事件。SHA-256 ID 使用事件时间、类型、package、class 与本次查询中相同签名的出现序号构造；class 仅参与哈希、不落盘。它是启发式去重，不保证系统重排/漏事件情况下 exactly-once。
- 每条事件保存系统事件时间（epoch 毫秒）、观察时间（epoch 毫秒）、观察时 `elapsedRealtime`、package name、事件类型与 sync ID。检查点保存查询区间、授权状态、符合事件白名单且 package 有效的候选事件数（去重前）、新增持久化数和查询结果状态；候选数不是 Android API 原始 stream 总记录数。
- 界面时间按设备本地时区格式化并附 UTC offset；日志始终存 epoch 毫秒，时区变化不会改写原始时间。
- 记录只在应用私有存储，不申请网络权限，不读取窗口标题或输入内容。Package name 可暴露设备使用信息；卸载应用或使用“Clear local data”会移除原型日志。
- 当前没有自动保留期限；空间清理/保留策略待确定。重新打开应用会恢复日志中最近追加的最多 200 条事件；完整原始日志另行保存在私有文件。
- 界面恢复并展示最近一个同步检查点的查询区间、观察时间、查询状态、权限状态、匹配候选数和新增数；可展开查看最近 10 次检查点。展示上限不删除更早记录。它描述本地查询结果，不代表系统原始返回总数、数据完整性或活动时长。
- 数据格式标记为 `record_format=daytrace.android.usage-event`、`record_version=1`，是 Android 原始观察日志，不是 DayTrace `schema_version=1`；当前 UI 不将这些原始事件归一化为四维状态或 Activity/Session/Statistics。
- 子项目另含纯 Kotlin 四维状态模型、分类器、schema 1/legacy 行解析器、Replay、Session 和 Statistics。Replay 保留物理顺序，以 run 分组并执行 sequence/elapsed 检查、重复/冲突处理、gap/UNKNOWN、窗口 TTL 与墙钟诊断；Session 使用左闭右开整数毫秒边界，Statistics 不累计 run 间空档。
- 这些核心规则按 Linux v0.0.4 实现，尚未接入原始 Android UsageEvents；分类器有 4 个 JVM 单元测试，instrumentation 使用共享夹具核对 Replay、Session 与 Statistics 输出。Android idle/sleep 能力仍未知，不会由核心逻辑推造。
- `UsageObservationNormalizer` 将原型十类原始 UsageEvents 转成带类型的观察事实，标记其 DayTrace 适配边界；不会直接生成 schema 1，也不推导 idle、sleep 或唯一前台窗口。UsageEvents epoch 时间仍未桥接为 DayTrace 的 run 内 elapsed 时间。
- 纯 Kotlin `WallElapsedClockBridge` 提供有界双锚点映射：只映射同一已识别 boot 的两个 wall/elapsed 锚点之间的事件，调用者必须传入可接受漂移阈值；缺少 boot identity、跨 boot、回拨、漂移超限或锚点外事件均拒绝。算法未接入采集器。当前每个查询检查点仅有查询结束时一个锚点，不能据此映射此前 24 小时事件。

## 构建与验证

本机已用 Android Studio JBR / JDK 25、Android SDK API 37.0、Gradle wrapper 9.6 构建。SDK 路径放在本机 `local.properties` 或 `ANDROID_HOME`，不提交机器路径。

```sh
./gradlew :app:assembleDebug
./gradlew :app:connectedDebugAndroidTest
./gradlew :app:testDebugUnitTest
```

在 Google Android 14 / API 34 模拟器实测：早期构建授权查询首次保存 62 条，重复同步仍为 62 条；加入同签名出现序号后的构建首次保存 63 条，重复同步新增 0 条、总数仍为 63；确认清除后 UI 计数归零且日志文件被移除。完成后测试 APK 已卸载。此验证不代表真实设备/OEM 的长期可用性、精确事件边界或后台连续性。

instrumentation 测试在 API 34 模拟器运行，38 项通过、0 失败：12 项覆盖日志仓储边界（含检查点快照恢复和最近检查点排序）；7 项通过 UiAutomator 验证权限、清除、本地恢复、概览/同步历史展示和拒绝同步后保留历史记录；7 项覆盖 schema parser；9 项覆盖 Replay/Session/Statistics oracle 与异常边界；3 项覆盖原始事件 normalizer/summary。它们不覆盖真实 UsageStats API、长日志性能或设备/OEM 差异。纯 JVM 有 12 项通过 `:app:testDebugUnitTest`，其中 4 项覆盖状态分类器、6 项覆盖 wall/elapsed 锚点映射、2 项覆盖本地时区显示偏移。

当前 `minSdk=34` 仅表示原型构建设置，不代表产品最低版本已经确定；`targetSdk=34` 同样是原型设置，发布配置另待决策。Compose BOM 固定为 2026.09.00，因为本机 SDK API 37.0 编译时 2026.12.00 BOM 的部分库要求 API 37.1。升级前需匹配 compileSdk 并实际构建验证。

原始格式目前不承诺历史补录、跨重启 run 连续性或永久去重；最近 24 小时窗口存在重叠，稳定 ID 只解决已看到记录的重复写入。查询结果完整性、设备重启与墙钟校正仍须实机验证。产品语义见 [`../docs/cross-platform/DECISIONS.md`](../docs/cross-platform/DECISIONS.md)，实机门槛见 [`../docs/cross-platform/07-android-validation-plan.md`](../docs/cross-platform/07-android-validation-plan.md)。
