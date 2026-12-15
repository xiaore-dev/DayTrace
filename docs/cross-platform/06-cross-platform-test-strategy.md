# 跨平台一致性测试策略

## 规范夹具

在 `fixtures/` 已建立十三组平台无关或平台能力示例 JSONL 输入和 `expected.json`，覆盖 ACTIVE→IDLE 守恒、睡眠/锁屏优先级、窗口 TTL、sequence gap 与 UNKNOWN 恢复、墙钟异常、旧格式、同毫秒、多 run、无界缺口、零时长 run、Android idle/sleep 未观测，以及历史回填造成的 elapsed 回退。通过 v0.0.4 Python 回放器核对，说明见 [`fixtures/README.md`](fixtures/README.md)。

**建议：**继续扩展夹具。固定 UUID、UTC 字符串、run 内 elapsed_ms、物理行号；禁止使用真实窗口标题或个人日志。覆盖 `04-core-business-rules.md` 黄金样例及：所有字段边界、旧格式、未知 schema、重复/冲突、缺号/回退、交错 run、残缺尾行、时钟跳变、current=false、TTL 精确边界、同毫秒多事件、来源失效、缺口有界/无界、open run、空覆盖和排序平手。

## Python/Kotlin 一致性

Python 当前实现作为 v0.0.4 oracle；Kotlin 实现完成后逐夹具比较规范化 JSON 结果：诊断 code/行号、每 run cutoff、状态点坐标/状态/归属/质量、session 边界与字段、全部统计整数及稳定排序。时间均用整数毫秒，禁止浮点累计。差异须先判断是实现偏差还是需走规范修订，不能仅更新单侧期望。

## 兼容与采集层测试

- schema 1 固定兼容样例须在每个读取器中读取；未知 schema 安全拒绝；旧四字段只提供有限历史事件，不推断 run。
- Collector 单元测试使用合成事件，不含用户标题；模拟权限失效、服务重启和持久化失败，不要求真实平台 API。
- 平台适配另测 API 语义、权限授权/撤销、后台暂停与重启；报告真实设备/OS/OEM。自动化测试不能替代 Android 实机验收。
- Android 另测设备 OS 重启（不同于 force-stop）：UsageEvents 保留范围、DEVICE_SHUTDOWN/STARTUP 语义、elapsedRealtime 归零后 run 分割、查询游标持久化/去重，以及旧 run 尾部缺失不得被伪造为精确截止。
- Android 另测 Collector force-stop/重启后的事件回补策略：查询到的历史事件可能早于新 run 的 `collector_started`。夹具需验证“不回补并保留 gap”或经批准的 backfill 契约，禁止产生 sequence/elapsed 回退或伪造 start。
- Android 原型本地日志测试与跨平台 Replay oracle 分开；按 [08 Android local journal contract](08-android-local-journal-contract.md) 覆盖空/损坏/残缺尾行、字段/关联、原子写失败、清除、同毫秒重复和重叠查询。schema 1 解析器逐行读取共享 `fixtures/*.jsonl`，并验证旧格式、重复 key、未知版本、来源/状态、类型、时间、Unicode 和安全诊断。UiAutomator 覆盖启动提示、清除确认、权限撤销刷新/拒绝记录、损坏日志同步错误、重启 Activity 后列表恢复、typed observations 显示及拒绝同步后保留历史事件。Replay/Session/Statistics 对全部 13 个共享夹具直接比对 `expected.json` 中诊断、运行、区间和统计输出；另测序号冲突/回退、run 交错、墙钟异常、窗口样本年龄及 `current=false`。typed normalizer 测试十类候选事实映射及输入顺序保留，不将它们提升为统一状态。API 34 当前 34 个 instrumentation 用例全部通过：10 个日志仓储用例、7 个 schema 解析用例、9 个 Replay/Session/Statistics 用例、2 个 normalizer 用例、6 个界面/权限用例。
- Session/Statistics 必须满足：所有正时长、`coverage = 五分类总和`、`classified = coverage - unknown`、应用合计等于 ACTIVE、运行间隔不计入覆盖、边界左闭右开。
- 平台专有观察量若与五分类 Activity 并行输出，必须有不同字段名和单独的不变量；Android 多窗口 Activity 区间可重叠，不能拿它们凑互斥 coverage 或 ACTIVE 应用守恒。

纯 JVM 现有 10 项：4 项验证分类优先级，6 项验证 wall/elapsed bridge 的锚点、同 boot 范围、漂移阈值和拒绝条件。桥接器没有默认漂移阈值，且合成测试未验证系统是否提供可靠 boot identity，也不等于真机时钟变化测试。Kotlin Replay/Session/Statistics 已对 13 个共享夹具完成端到端 oracle 核对；parser/core instrumentation 运行于 Android 14 模拟器。当前仍不覆盖完整 UI 状态、真实 UsageStats 行为或 OEM 差异。现有 Python 测试结果记录在最终交付中。

真实 Android/OEM 验证的设备矩阵、逐场景步骤和进入实现的门槛见 [07-android-validation-plan.md](07-android-validation-plan.md)。
