# 跨平台规范决策记录

## 已确定

- 产品优先 Android，Linux 继续维护；Android 采用 Kotlin + Jetpack Compose。
- Local-first；跨平台共享数据规范、业务语义及测试标准，不要求统一语言或共享源码。
- 本阶段仅审计/设计；基准为 `v0.0.4` / `e3b416e`，不改 Linux 业务逻辑、tag 或 schema 1 历史兼容。
- 不引入 Flutter、Kotlin Multiplatform 或云端后端。
- 代码证实的共同模型为四维状态、五类 Activity、按 run 的保守重放、左闭右开 session 和整数毫秒统计。

## 建议但尚待产品/技术确认

- 先以 schema 1 语义作为跨端核心，不立即宣布 schema 2；待 Android 真实事件能力和 schema 1 表达缺口明确后评审。
- 共享黄金输入/输出夹具作为 Python 与 Kotlin 的规范 oracle。
- Android 不能观测的维度显式 UNKNOWN/source unavailable，永不推断填充。
- Android 首版应用归属使用经验证的包标识；是否显示/存储标题需产品隐私决策，Linux 既有标题本地存储行为另行保留。
- 建议保留现有五类 Activity 和 Linux ACTIVE 含义。Android 在 Sleep/Idle 能力未补足前不要将前台事件写成 ACTIVE；如需首版价值，可单独评估“Activity resumed observation”指标，明确多窗口可能重叠且不纳入五类 coverage/application ACTIVE 守恒。

### 分类口径方案

| 方案 | 做法 | 优点 | 代价 |
| --- | --- | --- | --- |
| A · 保持核心语义（建议） | ACTIVE 仍要求现有全部条件。Android 未观测到 Sleep/Idle 时保留 UNKNOWN；按需另报前台 Activity 观察量。 | 不改变 Linux 统计和历史解释；跨端分类含义一致。 | Android 五类统计可分类覆盖可能很少；前台指标单独设计，多窗口需要去重规则。 |
| B · 能力感知分类 | 增加 NOT_MEASURED/NOT_APPLICABLE 状态，并允许各平台使用不同条件推导分类。 | Android 可从前台/锁屏信号提供更多分类时长。 | ACTIVE 的证据强度随平台不同；统计比较需携带能力配置，状态模型和测试标准都要扩展。 |
| C · 改写 ACTIVE 定义 | 统一把 ACTIVE 定义为前台应用可见，不要求输入活跃或相同 sleep 证据。 | Android UsageStats 候选信号较接近该口径。 | 改变 Linux v0.0.4 ACTIVE 含义与生产力解释；需要版本化统计语义及历史重算/区分。 |

**建议路线：**首个 Android 实现先只提供经验证的原始/前台观察和质量边界；核心 Activity 分类严格保留当前定义。等产品验证是否接受单独的前台观察指标后，再决定 Android 首版报告是否展示它。不要在 normalizer 里把未知维度默认填成 ACTIVE/awake。

### 历史补录方案

| 方案 | 做法 | 主要影响 |
| --- | --- | --- |
| A · 实时边界（建议先选） | 每个 Collector run 只接收启动后事件；停止期间数据留 gap，不将回查到的旧事件写进该 run。 | schema 1 最易兼容；Android 运行中断会有明确未知时长。 |
| B · 独立历史导入 | 本地保存 UsageStats 查询游标，回查事件进入独立 backfill/import 记录流，带事件时间、观测时间及时间映射质量；由专门 importer 生成分析时间线。 | 需定义导入幂等、与实时流去重、排序和 run 生命周期，可能需要 schema 2 或平行导入契约。 |
| C · 合并为持久 run | 持久化 boot/run ID、sequence 和 elapsed/wall 映射，允许 Collector 重启后延续一条逻辑观察流。 | 与 schema 1 `sequence=1` 必须 started、单调追加及进程退出边界存在冲突，较可能需要协议升级。 |

**建议路线：**Android 技术原型先测 UsageEvents 延迟及系统历史留存，再决定 A/B/C；在此之前不承诺 force-stop 或设备重启后可补全时长。schema 2 的评估必须以选择 B/C 为输入，而不是预先扩充字段。

## 风险与未解决问题

- 官方 API 文档确认 UsageStats 查询要求用户授权的 `PACKAGE_USAGE_STATS`，事件仅保留数天；`UsageEvents.Event` 包含应用生命周期、keyguard 和屏幕交互候选事件。但与 Linux 四维状态的等价关系、事件连续性及后台限制尚未实机验证。
- 当前工作环境发现 `/home/lipengyang/AndroidStudioProjects/DayTraceAndroid` 已有 Android Studio 项目（minSdk 34、targetSdk 37），但它是未声明 Usage Stats 权限、未调用相关 API 的空白模板；模拟器未安装该包。是否作为正式 Android 首版基线及 API 级别是否为产品决策，需确认。
- 2026-12-14 在 Android 14/API 34 Google 模拟器完成临时应用级 UsageStats 查询：授权时可取回历史 ACTIVITY_RESUMED/PAUSED/STOPPED、SCREEN_INTERACTIVE/NON_INTERACTIVE 与 KEYGUARD_SHOWN/HIDDEN；Home→返回及临时 PIN 锁屏产生预期候选事件。强制停止后重启探针，可查询停机期间历史事件。未授权/撤销授权后 API 仍返回非 null 空结果，因此必须独立检查 Usage Access 状态。实验后 PIN 已清除、锁屏恢复原态、探针已卸载。只验证数分钟模拟器场景，真实设备及 OEM 后台连续性/长期保留仍待测试。
- 2026-12-15 DayTrace 原型在同一 API 34 模拟器验证用户触发查询、app-private JSONL 原子替换、重叠查询去重和确认清除：首轮保存 62 条，重复查询仍为 62 条，清除后文件移除；APK 已卸载。私有日志契约记录于 [08 Android local journal contract](08-android-local-journal-contract.md)。这是短时模拟器验证，不证明真实系统事件无漏报或跨设备稳定 ID。
- Android 原型当前的 SHA-256 ID 用本次查询中的相同签名出现序号区分同毫秒完全相同的事件；UsageEvents 没有已验证的全局事件 ID，查询重排/丢失可能引起重复或误去重。该去重只用于原型重叠窗口，不应对外承诺 exactly-once。
- Android 本地日志当前无保留期限且每次追加都完整读写，文件和内存成本随累计使用增加。容量上限、自动保留周期、损坏恢复策略待产品/实现决策，不能静默擅自裁剪历史。
- Android 前台应用是否足以映射 Linux Window PRESENT/ABSENT；没有窗口标题的报告形态待定。
- Android 是否能可靠表达 idle、screen locked、sleep 边界尚未确认。
- 当前分类把 idle=ACTIVE 作为 Activity ACTIVE 的必要条件；官方 `USER_INTERACTION` 仅表示某 package 发生某种用户交互，不是连续输入状态。因此 Android 只能确认前台包但 idle 未知时会统计为 UNKNOWN，不计入 ACTIVE 应用时长。需产品决定：接受此差异并展示独立前台时长；增加 NOT_MEASURED/NOT_APPLICABLE 与平台分类策略；或另行重定义 ACTIVE。审计建议暂不改变既有 Linux ACTIVE 语义，先评估独立 Android 前台指标的可理解性。
- Sleep 是当前分类最高优先级；Sleep UNKNOWN 单独就使所有区间 UNKNOWN。Android UsageStats 的 SCREEN_NON_INTERACTIVE 不是睡眠，DEVICE_SHUTDOWN 也不是精确 suspend 边界，因此 Android 是否能建立可靠 awake 基线/睡眠边界未确认。即使 idle 问题解决，Sleep 未知仍阻止统一分类。
- Android 10/API 29+ multi-resume 允许多个 Activity 同时 RESUMED；UsageEvents 不能在多窗口场景天然选出单一活动 app。是否支持分屏/多窗口，以及归属选主规则或多归属模型，尚待产品确定。
- UsageEvents 历史保留只有数天；官方说明 DEVICE_SHUTDOWN timestamp 是 UsageStats 最近持久化时间，实际 shutdown 前后事件可能缺失。设备重启后 elapsedRealtime 重置，Android run_id、sequence、查询游标持久化和旧 run 可信截止必须明确；不能按 shutdown 事件时间伪造准确终点。
- schema 1 的 started/sequence/elapsed 约束不允许把新 Collector 启动后查询到的旧 UsageEvents 直接插进当前 run。若产品要求 force-stop 后历史回补，需单独设计 backfill/import run 或升级事件生命周期契约；若不要求，则应将离线区间留作 gap。该决策是 schema 2 必要性评估的关键输入。
- schema 1 的 `elapsed_ms` 明确来自 Linux BOOTTIME 语义；跨平台需定义可比单调时钟及重启分 run 方式。不能将 UTC 差值冒充单调时间。
- Android UsageEvents 使用 epoch wall-clock 时间，而 DayTrace 区间需要启动内单调毫秒。schema 1 有 timestamp/observed_at/elapsed_ms 三字段，但 v0.0.4 Processor 不直接支持乱序历史回填；Android 需验证 wall/elapsed 锚点映射、boot 边界、时钟调整、批排序和查询去重后，才能决定 schema 1 是否足够或是否需要显式时间质量字段。
- 已有纯 Kotlin 双锚点映射原型，只测试合成输入；Android boot identity 来源、可接受 drift 阈值、真机时钟变化和插值准确性未验证。当前 UsageStats 原型每次同步只存结束锚点，无法据此映射历史查询结果。
- 未来若需机器可读导出、日历日统计或跨设备合并，属于新需求；当前统计不能解释为去重墙钟时长。
- 尚待产品确定 Android 最低 OS 版本、权限引导、采集启停/常驻预期、标题策略及质量状态 UI。

## 下一



阶段验证入口

开始 Android collector 设计前，按 [07-android-validation-plan.md](07-android-validation-plan.md) 执行真实设备矩阵和完成门槛。模拟器已覆盖部分 API 行为，但不能替代最低版本真机、OEM 后台限制、真实 OS 重启及多窗口验证。
