# Android 采集能力验证计划

本计划用于决定 Android 事件映射、采集连续性与 schema 选择。它是审计/验收计划，不是 API 能力保证或 Android 实现。官方 API 定义与模拟器当前实测分别见 [05 Android mapping](05-android-event-mapping.md)。

## 验证设备与记录

| 级别 | 环境 | 用途 |
| --- | --- | --- |
| 基线 | 已连接的 Google Android 14 / API 34 emulator | 回归权限、事件类型、测试探针、clock 映射。 |
| 产品最低版本 | 产品确定 minSdk 后，至少一台对应版本真机 | 验证最低支持版本权限行为和事件映射。 |
| OEM 差异 | 至少两台不同厂商、不同 Android 版本真机 | 后台限制、权限设置、长时间事件留存和进程回收差异。 |
| 多窗口 | 支持 split-screen/PiP 的设备或模拟器 | 判断多 resumed activity、唯一前台归属和重叠时长。 |

每轮保留：设备型号、厂商、Android/API/安全补丁版本、target SDK、权限前后状态、当地时区、wall-clock 与 elapsedRealtime 锚点、操作时间线、queryEvents 原始类型/包名/时间戳、探针查询时间、无个人内容的脱敏结果。标题和用户真实应用标识不得进入夹具或报告。

## 验证矩阵

| 场景 | 操作 | 需要观察 | 通过条件 |
| --- | --- | --- | --- |
| Usage Access 未授权 | 安装探针，不授予 Usage Access，查询固定时间范围 | AppOp/权限状态、null/空/异常结果 | 能明确区分权限未授予与授权但无事件；不得仅凭空列表推导“无活动”。 |
| 授权与撤销 | 在系统设置授予；查询；运行期间撤销；再次查询 | 授权状态刷新时机、返回值和延迟 | 撤销后在有限时间内识别能力失效并开始数据缺口；不得继续沿用旧 app 状态。 |
| Activity 转换 | 单窗口下依次打开应用 A/B、返回 Home、恢复 A | RESUMED/PAUSED/STOPPED 的顺序、包名、时间戳 | 映射得到的 app 边界与观察操作可对齐；同一毫秒多事件有确定处理。 |
| Keyguard 与屏幕 | 分别锁屏/解锁、关屏/亮屏、ambient/常亮显示 | KEYGUARD 与 SCREEN_INTERACTIVE 类事件是否独立出现 | 不把 screen off 等同 keyguard lock 或 system sleep；状态源缺失时 UNKNOWN。 |
| 输入空闲 | 前台静置、持续触屏/按键、阅读静止 | UsageEvents 是否存在连续空闲/恢复事件 | 如不能直接表示连续输入阈值，明确 Idle 不可观测；单次 USER_INTERACTION 不作为持续 ACTIVE 状态。 |
| 后台进程中止 | force-stop、系统回收、重启 Collector 后查询同一范围 | 回补事件范围、旧事件顺序、重复、查询游标 | 明确采用 gap 或已批准的独立 backfill 契约；不得制造 sequence/elapsed 回退。 |
| OS 重启与历史保留 | 重启设备；立即和延后查询；超过数天再查询 | DEVICE_SHUTDOWN/STARTUP、事件留存和缺失尾部 | 新 boot 使用新单调轴；旧 run 不以 shutdown 记录伪造精确截止；保留期外缺失明确不可量化。 |
| 时钟变化 | 手动前拨/回拨 wall clock；改变时区；保持设备运行 | epoch event timestamp、elapsedRealtime、事件排序 | 时区改变不误作时长变化；wall/elapsed 映射漂移可诊断，不能把回拨事件静默重排成可信时间。 |
| 多窗口/PiP | 同时展示两个应用、焦点切换、通知栏覆盖 | 同时 RESUMED Activity 数量、前台/焦点信号 | 选定唯一归属规则或明确多归属；无规则前不得把应用时长当互斥统计。 |

## 已完成的原型验证（Android 14 / API 34 Google Emulator）

- Usage Access 授权后，原型主动查询最近 24 小时并在 app-private JSONL 保存 62 条白名单事件；第二次查询后仍为 62 条 event 记录，checkpoint 仍会逐次追加。
- 清除流程需要用户确认；确认后私有日志文件消失、UI 计数归零。验证结束卸载 APK。
- 二十一个 instrumentation 用例在该模拟器通过：21 passed、0 failed。其中 10 项覆盖日志仓储边界（含快照恢复）；7 项覆盖共享 JSONL 解析及 schema/legacy/时间/字段/Unicode 边界；4 项覆盖启动提示、确认清除、权限撤销后的刷新/拒绝检查点及损坏日志下同步失败。
- 验证范围只涵盖当前模拟器短时间数据、授权查询、持久化、重复查询和清除。未验证损坏日志恢复、权限运行时撤销、多次重启、时钟改变、长期积累、多窗口、真实 OEM 行为。
- 本地日志格式和原型去重局限见 [08 Android local journal contract](08-android-local-journal-contract.md)。该格式不是 schema 1，以上结果不能作为 UsageEvents 完整性证明。

## 完成门槛

1. Android 最低 API、目标设备列表和 Usage Access 权限引导有产品记录。
2. 每个状态维度标为“可直接观察”“仅候选/需映射”或“不可观测”；不得以 UNKNOWN 的缺省状态冒充已验证 AWAKE/ACTIVE。
3. 设备重启、wall clock 改变、权限撤销和 Collector 重启的 run/gap 规则有明确结果，并有对应 JSONL 黄金夹具。
4. 进程重启后是否承诺历史补录已决定。若承诺，完成 event time 到 elapsed 映射、去重、run/sequence 契约和 schema 兼容提案；否则明确只保留缺口。
5. 多窗口归属和 Android 前台观察指标的统计名称/是否展示已决定；不能把重叠观测直接纳入互斥五类 coverage。
6. 同一批合成和设备脱敏样例通过 Python oracle 与 Kotlin 实现一致性比较。实机测试不能替代共享黄金样例。

完成以上门槛前，不应承诺 Android Activity 分类时长与 Linux `ACTIVE` 同口径，也不应把 UsageStats 回补视为完整离线恢复。
