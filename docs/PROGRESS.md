# 开发进度 · v0.0.4 最终验收通过
## Android UI 改版 · 2026-12-18

### 整体架构重构

- 采用 **MVVM 架构**：UI 层、ViewModel 层、Repository 层、Data 层分离
- 新增 **三 Tab 底部导航**：今日、时间线、应用
- 使用 **Jetpack Compose + Material 3** 现代化 UI
- 所有统计数据来自真实数据，不使用模拟数据

### 首页（今日）

- 2×2 统计网格：活跃/空闲/锁屏/未知时长
- 24 小时活动分布图（Canvas 绘制）
- Top 5 应用排行（真实图标和名称）
- 数据质量显示
- 同步按钮（获取最近 24 小时数据）

### 时间线页面（全新设计）

- 纵向时间轴，时间倒序排列（最新在上）
- 蓝白主色调，卡片式布局
- 使用概览卡片：总使用时长、各状态占比
- 筛选器：全部/应用活动/空闲/锁屏
- 可展开的活动详情：时间、持续时间、状态、应用信息
- 状态颜色体系：活跃蓝 #4285F4、空闲灰 #98A2B3、锁屏紫 #9B5DE5

### 应用页面

- 应用排行列表
- 真实应用图标和名称
- 使用时长和占比进度条

### 设置页面

- 权限状态检查
- 去设置授权按钮
- 关于信息（版本号 0.1.0）

### 删除的功能

- 后台采集服务（CollectionService）
- AI 日报功能
- 报告页面
- 数据导出和清除

### 新增/修改文件

```
android/app/src/main/java/org/daytrace/android/
├── data/
│   ├── ActivityRepository.kt      # 数据仓库
│   └── AppContainer.kt            # 依赖容器
├── presentation/
│   ├── UiState.kt                 # UI 状态定义
│   ├── home/                      # 首页
│   ├── timeline/                  # 时间线
│   ├── apps/                      # 应用页
│   ├── settings/                  # 设置页
│   └── navigation/                # 导航
└── MainActivity.kt                # 简化后的主入口
```

### App 图标

- 蓝色时钟设计
- 品牌色 #4285F4
- 自适应图标（Android 8.0+）

### 已知限制

1. **窗口标题无法获取**：Android UsageStatsManager API 不提供窗口标题
2. **未知状态**：系统无法判断状态时显示"未知"（如刚开机、App 暂停时）
3. **日期切换**：仅支持今日数据，历史日期查询待实现

### 测试结果

- 构建：BUILD SUCCESSFUL ✅
- 真机验收：vivo Android 设备通过 ✅



## Linux SQLite 与时间线 · 2026-12-16

- 新增 `database.py` SQLite 持久化模块，支持 WAL 模式和外键约束。
- 新增 `storage.py` 存储抽象层，支持 JSONL、SQLite 和双写模式。
- 新增 `migrate.py` JSONL 到 SQLite 迁移工具。
- 新增 `daytrace timeline` CLI 命令，显示可视化活动时间线。
- 时间线展示：时间范围、状态条、持续时间、应用名称、质量标志。
- 每日摘要：总追踪时间、各状态占比、活跃应用排行。
- 测试：252 passed, 15 skipped。

## Android 后台采集服务 · 2026-12-16

- 新增 `CollectionService` 前台服务，支持后台定时采集 UsageEvents。
- 新增 `BootReceiver` 实现设备重启后自动启动服务。
- 主界面增加服务控制按钮："Start/Stop background collection"。
- 服务运行时在通知栏显示持续通知，符合 Android 前台服务要求。
- 新增权限：FOREGROUND_SERVICE、FOGROUND_SERVICE_SPECIAL_USE、RECEIVE_BOOT_COMPLETED、POST_NOTIFICATIONS。
- 在 Android 14 真机验证通过：服务启动、定时采集、通知显示、停止服务均正常工作。
- 更新 `android/README.md` 说明后台服务功能。

## Android 实机验证 · 2026-12-16

- 在 Android 14 真机验证 Usage Access 授权、事件查询、去重和清除功能。
- 验证时间显示带 UTC offset 正常工作。
- 验证同步检查点 UI 展示正确。
- 验证 Activity resumed 信号概览显示正常。
- 确认原型在真实设备上功能完整，符合模拟器验证预期。

## Android 本地观察概览 · 2026-12-15

- 在原始 UsageEvents 原型界面增加 Activity resumed signal 概览：按最近显示的最多 200 条事件计数，列出前五个 package；并明确标注为事件次数，不是使用时长或 DayTrace `ACTIVE` 时间。无 signal 时显示空样本提示。
- 将主界面调整为单一纵向 LazyColumn，确保权限说明、同步/清除操作、概览卡片和事件列表在长内容/小屏下可滚动访问。
- `UsageObservationSummary` 只计 `ACTIVITY_RESUMED` 且 package 非空的行；按次数降序、package 名升序稳定排序。未推导时长、互斥应用归属或统一状态。
- 新增合成回归验证过滤、计数和稳定排序；更新 UI instrumentation 断言概览及示例包名。主页面改为单一纵向滚动列表，小屏/大字体下各部分可滚动访问。
- 日志快照现在恢复最近一个同步检查点；界面呈现查询区间、观测时间、查询状态、查询时权限快照、白名单过滤后的候选事件数和实际新增数。无同步记录时显示明确空态；清除日志后检查点一起消失。
- 可展开查看最新 10 个同步检查点；视图仅限制列表长度，不删除更早的本地日志记录。最近同步仍单独置顶展示。
- 查询和事件的界面时间使用设备本地时区并显式显示 UTC offset；底层 epoch 时间和 JSONL schema 不变。新增 UTC 与 GMT+08:00 格式单元测试。
- JDK 25、Gradle 9.6、本地 API 37 SDK 构建 `:app:assembleDebug` 成功；Android JVM 测试 12 passed，API 34 Pixel 6 模拟器 instrumentation 38 passed、0 failed。测试使用合成行，未查询模拟器实际 UsageStats。
- 测试 runner 在结束时卸载了目标 APK，并将 Usage Access AppOp 恢复默认。跨设备/OEM、真实权限/采集验证未因此新增。debug APK 可重新安装用于展示。
- 本次只改 Android UI/本地快照与相关测试，不动 Linux 业务/schema 1/tag。尚待决策仍见跨平台规范：是否独立提供前台时间指标、历史回补契约、Android minSdk、多窗口归属及日志保留策略。

## Android 检查点计数口径 · 2026-12-15

- 核对发现 checkpoint `returned_event_count` 来自过滤后的 `UsageCandidate` 列表，只包含已知 event type 且 package 非空的候选事件，不等同 Android UsageEvents API 原始 stream 记录总数；`empty_result` 也指过滤后无候选记录。
- 保持 `record_version=1` 字段不变，以免破坏本地日志兼容；UI 与文档改称 “matching events/candidates”，并说明该计数为去重前数量，新增数为去重后实际写入数量。
- API 34 instrumentation 验证无权限 checkpoint 展示为 0 matching / 0 newly saved；当前 suite 36 passed。实际 `UsageStats` 原始 stream 中未知类型总数仍未采集统计。
- 另加可展开的最近 10 次 sync checkpoint 列表，不改日志记录和保留策略；合成 UI 用例验证新旧查询结果均可见。完整 API 34 instrumentation suite 增至 38 passed。

## Android 本地事件原型 · 2026-12-15

在跨平台审计基础上新增 `android/` Kotlin + Jetpack Compose 子项目，并从内存展示推进到用户主动同步及 app-private JSONL 持久化。当前仍是能力原型：不写 DayTrace schema 1、不推导统一状态、不运行后台服务。子项目实现和限制见 [`android/README.md`](../android/README.md)。

- 使用 JDK 25、Gradle 9.6、AGP 9.5.3、API 37.0 SDK 和 Compose BOM 2026.09.00；最新 2026.12.00 BOM 依赖要求 compileSdk 37.1，本机未安装，暂固定兼容版本。
- 用户点击后查询最近 24 小时白名单 UsageEvents；原始事件与查询检查点保存到 `filesDir/android-usage-events.jsonl`，通过 `AtomicFile` 写入并以稳定 SHA-256 ID 去重。记录事件 epoch 时间、观察 epoch/elapsed 时间、类型和 package name；class name 只参与 ID，不持久化。未申请网络权限，不采集标题/输入内容。
- Android 14/API 34 Google 模拟器：早期版本首轮保存 62 条并成功重复去重；加入同签名出现序号后重新安装验证为首轮 63 条、第二轮新增 0 条且总数保持 63；用户确认清除后文件移除且 UI 计数归零。测试 APK 随后卸载。此前的无权限/授权读取行为也已验证。
- Android instrumentation 现有 34 个用例并在 API 34 模拟器全部通过（34 passed、0 failed）：10 项覆盖原始日志仓储边界，7 项 parser，9 项 Replay/Session/Statistics 及异常边界，2 项原始 UsageEvents typed normalizer，6 项 UiAutomator UI/权限/typed signal 展示边界。测试仅修改应用 AppOp 并在结束时恢复默认。`connectedDebugAndroidTest` 构建并运行成功。
- 纯 Kotlin 核心现有四维状态模型/分类器、schema 1 与 legacy parser、Replay、Session、Statistics。Replay 对照 v0.0.4 的 run/sequence/elapsed/gap/UNKNOWN/TTL/wall-clock 规则；Session 用半开整数毫秒区间及 gap/观察边界；Statistics 对 run 独立求和并守恒 ACTIVE 应用时长。4 个 JVM 分类器测试通过。
- 新增 `WallElapsedClockBridge` 纯 Kotlin 双锚点映射原型，要求相同且非空的调用方 boot epoch ID、事件时间落在锚点内、并由调用方显式给出漂移上限；时间外不外推，跨 boot、回拨、elapsed 不递增、漂移超限均拒绝。6 个 JVM 测试通过。算法未接入采集器；当前每次 24 小时查询只保存完成时的一个锚点，不能用它映射此前历史事件；线性插值、boot identity 获取方式及漂移策略仍待实机验证。
- 主界面现在调用 `UsageObservationNormalizer` 展示 Activity、Keyguard、屏幕交互、设备 marker 和用户交互 typed facts，并显示每类信号的解释限制；明确注明不是 DayTrace Activity state。Normalizer 合成测试验证 typed facts 与适配边界，UI 测试验证本地 resumed 事件概览及非 `ACTIVE` 文案。
- 同步成功、权限拒绝和空结果后，主界面统一从 app-private journal snapshot 恢复最近事件，避免把“本次查询返回数”误当成本地存量并清空旧数据显示。新增 UI 回归验证拒绝同步后旧事件仍可见。
- 在 Android 14/API 34 模拟器用最新 debug APK 实际授权并查询最近 24 小时：UsageStats 返回并保存 339 条白名单事件，界面展示最近 200 条 typed observations，确认真实 Activity 生命周期信号按候选事实显示而未标成 ACTIVE。随后测试清理阶段清空了 app-private 日志并卸载应用；Usage Access 恢复默认。该短时模拟器观察不代表真实设备或 OEM 的完整性。
- API 34 instrumentation 直接载入 `docs/cross-platform/fixtures/*.jsonl` 和 `expected.json`，13 组均核对 run 数、正常停止数、诊断码、所有 session 边界/分类/app/title/质量标志、五类统计及 app 时长/排序，全部一致。该规则核心暂未接入原始 Android UsageEvents；Android idle/sleep 仍未观测、没有补造状态。
- 三次 `:app:assembleDebug` 均成功；模拟器 UI 检查发现并修复了窄屏按钮横向溢出。Linux `uv run --locked pytest`：242 passed、15 skipped。没有修改 Linux 业务代码、schema 1 或 v0.0.4 tag。
- 新增 [`08-android-local-journal-contract.md`](cross-platform/08-android-local-journal-contract.md)，定义私有 JSONL 记录、时间字段、检查点和去重边界。实现格式/字段、时间/计数、UUID、event ID、类型与 checkpoint-event 关联校验；AtomicFile 故障注入验证提交失败后旧日志保留。UsageEvents 没有已验证的跨查询全局 ID；若系统重排/漏事件仍可能重复或误去重。日志当前不设保留期限且全量重写，容量策略待决。
- 原型没有后台采集、持久游标、历史回补、跨重启连续 run，也没有把原始 UsageEvents typed facts 转换为 DayTrace schema 1。Replay 的异常边界专项已覆盖序号冲突/回退、交错 run、墙钟异常、无效窗口年龄与 current=false。真实设备/OEM 行为与产品最低 Android 版本仍未验证；下一步按实机计划验证权限、时钟变化、重启和多窗口，再决定采集承诺与 schema。

## 跨平台核心规范审计 · 2026-12-14

以 tag `v0.0.4`（`e3b416e`）审计 Linux 现有实现并新增 `docs/cross-platform/` 七份规范文档。未修改 Linux 业务代码、事件 schema、Git tag；未提交。本阶段 Android 验证仅使用 `/tmp/daytrace-usagestats-probe` 临时副本和 Android 14/API 34 Google 模拟器，原 Android Studio 模板及 DayTrace 仓库未修改。

- 完成 Event、四维 State、Replay、Session、Statistics 的代码核对和黄金样例草案；schema 1 暂不升级，需基于 Android 真实语义缺口再决定。
- 新增十三组 schema 1/历史/Android 能力 JSONL 黄金夹具及机器可读期望结果，覆盖 ACTIVE→IDLE 守恒、睡眠返回后仍锁屏、TTL、sequence gap、墙钟异常、旧格式、同毫秒、多 run、无界缺口、零时长 run、Android 能力缺失和历史回填回退；由 v0.0.4 Python 离线回放器逐项核对，供未来 Kotlin 对照。
- 增补 Android 前台已知但 idle 未知的第十一条夹具，明确当前分类会给 UNKNOWN；该问题列为 Android 统计口径产品决策，未改既有规则。
- 增加 Android sleep 未知的第十二条夹具，确认高优先级 Sleep UNKNOWN 足以阻断全部 Activity 分类；核实 Android multi-resume 可能同时有多个 RESUMED Activity，单一窗口归属尚无映射规则。
- 增加 Android 历史回填 elapsed 回退的第十三条夹具：v0.0.4 拒绝旧事件并保留 UNKNOWN gap，明确当前 run 契约不能直接容纳 Collector 启动前的查询结果。
- 补充 Android OS 重启边界：UsageEvents 仅留存数天，DEVICE_SHUTDOWN 时间是最后持久化时间而非精确关机边界；需按 boot 分 run 并保留旧 run 未知尾部，真实重启测试尚未执行。
- 明确 schema 1 与 Android 历史补录的结构冲突：旧 UsageEvents 可能早于新 Collector 的 started，但 schema 1 sequence/elapsed 要求按 run 单调；是否承诺补录将决定只用 schema 1 gap 还是设计 backfill/import 契约及评估 schema 2。
- 在 DECISIONS.md 增加分类口径 A/B/C 与历史补录 A/B/C 方案及建议默认路线，供 Android 正式采集实现前确认产品语义。
- 新增 Android 验证计划，明确真机/OEM 矩阵、权限、Activity、Keyguard、输入空闲、force-stop/OS 重启、时钟、多窗口场景及进入实现的验收门槛。
- UsageStats 临时探针验证到 Activity 前后台、屏幕交互、Keyguard 显示/隐藏事件；无权限时 queryEvents 仍返回非空空结果，需独立检查授权状态。强制停止后重启可在短时间窗口查询到历史事件。
- 官方时间契约核对确认 UsageEvents 使用 epoch wall-clock 毫秒，而 `SystemClock.elapsedRealtime()` 是包含 deep sleep 的启动内单调毫秒。Android 历史补查需建立 wall/elapsed 锚点、处理校时和 boot 边界、按事件 elapsed 排序；v0.0.4 Collector/Replay 不可直接接收任意乱序补写。
- 模拟器临时 PIN 已清除、锁屏恢复原态、探针已卸载。真实设备/OEM 的权限 UX、长期后台连续性和长时间事件保留仍未验证；idle 和 system sleep 尚无等价证据。
- `uv run --locked pytest`：242 passed、15 skipped；默认跳过私有 D-Bus 用例。`git diff --check` 通过。临时探针 `assembleDebug` 成功；未运行 Android 自动化测试或真实设备验收。
- 下一步：在目标真实设备验证 Usage Access 授权/撤销、前后台和 Keyguard 事件延迟、后台长时间停止与恢复及重启后的缺口；再确定 Android 首版能力承诺、最低系统版本和数据呈现。结果明确前不定 schema 2。

2026-12-05。以本地 v0.0.3 标签 1d2c333 为基线，HEAD、main 与本地 origin/main 指向同一提交。v0.0.3 的实机验收和 54 项 Python / 3 项 JS 基线见测试计划。开发前已有 AGENTS.md 的进度约定及未跟踪的 docs/DayTrace_CONTEXT_HANDOFF.md。此次工作未提交或打标签。

## 最终状态

Stage A–D 已完成工程实现并通过用户验收，等待人工 Git 提交和创建 v0.0.4 标签。封版收尾更新了 README、ROADMAP、PRD、TECH_STACK、TEST_PLAN、相关 ADR 与本进度记录。pyproject.toml 和 uv.lock 中的项目版本均为 0.0.4，依赖版本保持一致，事件格式为 schema_version=1。

用户在 Arch Linux、Plasma 6.8.3、KWin Wayland 上完成专项与全量联调，验证合成案例 A、真实采集及两份真实文件的回放。第一份累计覆盖 334302 ms，第二份覆盖 112551 ms，两份均满足状态与应用时长守恒。详细结果及非阻塞事项见[测试计划](TEST_PLAN.md)。

版本更新后，Codex 确认安装入口为 daytrace.cli:main，默认 Python 测试 242 通过、15 跳过，私有 D-Bus 全量 257 通过，JS 4 通过。两种帮助、合成重放、标题开关和输入 SHA-256 检查通过。以下保留各开发阶段当时的自动化基线。

## Stage A 已实现

| 文件 | 本次工作 |
| --- | --- |
| src/daytrace/events.py | 版本化行、状态载荷与来源校验；可逐行读取旧文件，缺失边界保持未知。 |
| src/daytrace/service.py | 单 run 同步分配序号，区分事件时间与观测时间，正常停止关门、写失败终止；窗口来源失效、有效期与窄 D-Bus 接口。 |
| src/daytrace/idle.py、src/daytrace/lifecycle.py | 订阅确认、换主及断连写入基线或失效；旧订阅与迟到结果隔离。 |
| kwin/daytrace.js | 显式空焦点、不可识别窗口与脚本加载；低频重采样。 |
| tests/test_events.py、tests/test_service.py、tests/test_idle.py、tests/test_dbus.py、tests/test_lifecycle_dbus.py、tests/kwin.test.cjs | 更新原回归断言，新增契约、乱序/故障、观察边界与脚本测试。 |
| README.md、ROADMAP.md、docs/PRD.md、docs/TECH_STACK.md、docs/TEST_PLAN.md、本进度文档、docs/adr/0004-event-contract.md | 使用说明、字段与决策、验证层级、实机步骤及下一阶段。 |

## Stage A 验证

- Arch Linux，Python 3.12.16。uv sync --locked 通过；默认 pytest 69 项通过、15 项跳过；启用私有总线后全部 84 项通过；Node.js 脚本模拟 4 项通过；git diff --check 通过。
- 私有总线联调覆盖真实 Collector 进程、模拟生命周期服务、异常退出和真正的文件大小限制。隔离的虚拟 KWin 6.8.3 覆盖无窗口启动、单窗口激活、分钟快照、关闭后空焦点、卸载后到期失效及正常停止。
- 用户已完成两轮核心实机验收。第一轮两次正常运行分别 49 与 6 条；第二轮独立验证窗口有效期，29 条。三次共 84 条。实际通知相隔 90079 ms，重载后重新确认窗口。完整时间点和观察范围见[测试计划](TEST_PLAN.md)。

## Stage B 已实现并测试

- 新增 src/daytrace/state.py、src/daytrace/processor.py 和 tests/test_processor.py。只读回放输出各 run 的可信截止、四维状态点、有效活动归属、时间证据和质量诊断。缺口切断连续性，旧行保持未知。
- events.py 在原校验入口提供安全的错误类别、运行号和序号，service.py 引用同一份 90 秒常量。Stage A 接口和采集策略延续既有契约。
- 已更新 README、ROADMAP、PRD、TECH_STACK、TEST_PLAN 和进度，新增[事件处理 ADR](adr/0005-event-processor.md)。
- Arch Linux、Python 3.12.16。锁定同步通过。默认 pytest 177 通过、15 跳过；启用私有 D-Bus 后 192 全部通过；其中 Stage B 合成测试 108 项。原有 4 项 JS 通过，git diff --check 通过。
- Stage B 开发时使用包版本 0.0.3 验证输出契约及核心实机时间点的合成回归。长期运行、真实连接故障、静默丢失、极端时钟变化和异常退出确切时刻仍有限制。大文件回放内存占用尚无实测上限。

## Stage C 已实现并通过自动化回归

- 新增 src/daytrace/sessions.py、statistics.py，以及 tests/test_sessions.py、test_statistics.py。按 run 构建整数毫秒区间，汇总五类状态和 ACTIVE 应用时长。tests/synthetic_events.py 复用处理器测试已有的合成记录构造器。
- src/daytrace/processor.py 的 Evidence 增加 observation_boundary，保留同毫秒失联并恢复时的连续性边界；tests/test_processor.py 增加两个专项回归。采集协议、依赖与包版本沿用原值。
- 使用说明、路线、需求、技术栈与验收步骤已同步，新增[ADR 0006](adr/0006-activity-sessions.md)。五个合成案例的实际输出见[测试计划](TEST_PLAN.md)。
- Codex 自动化验证：Stage C 专项 38 项通过。默认 Python 217 通过、15 跳过；启用私有 D-Bus 后全部 232 项通过，包含此前的 192 项。JS 4 项通过，锁定同步与补丁检查通过。
- Stage A 核心实机验收已通过。Stage B、C 后续通过用户专项复验。真实长期负载、缺失端点和静默丢失仍有限制。

## Stage D 工程与用户最终验收通过

- 新增 src/daytrace/cli.py 和 tests/test_cli.py。pyproject.toml 分派安装入口；service.py 帮助增加回放提示。processor.py 对已打开的只读输入检查普通文件类型，避免在 FIFO 上等待。tests/synthetic_events.py 可生成验收样本并复用 A–E 输入。
- 默认报告包含概览、五类状态、ACTIVE 应用汇总和质量诊断。区间按 run 分组，显式选择标题显示时才输出经转义的 ACTIVE 标题。接口决策见[ADR 0007](adr/0007-offline-cli.md)。
- 已更新 README、ROADMAP、PRD、TECH_STACK 和 TEST_PLAN。锁定同步通过；CLI 专项 25 passed；默认 242 passed、15 skipped；私有总线全量 257 passed；JS 4 项通过，git diff --check 通过。命令行通过临时合成 JSONL 验证，未读取个人活动文件。
- 用户已完成[最终验收](TEST_PLAN.md)，包括新入口下的实际桌面采集。实时追加的一致性、长文件资源上限、静默丢失和异常退出确切时刻仍有限制。

## Android 功能补齐 · 2026-12-16

### 新增功能

- **设置界面**：右上角设置按钮，可配置 AI 服务地址、模型名称、采集间隔
- **数据导出**：通过系统分享功能导出 JSONL 数据
- **数据清除**：一键清除本地数据

### 改进

- **AI 日报**：使用可配置的 Ollama 地址，支持真机和模拟器
  - 真机默认配置：`http://10.0.2.2:11434`（模拟器访问主机）
  - 用户可在设置中自定义地址
- **统计计算**：通过 ACTIVITY_RESUMED/PAUSED 配对计算更准确的时长
  - 应用时长显示实际使用时间而非事件计数
  - 支持空闲时间、锁屏时间统计
- **UI 改进**：
  - 添加设置按钮
  - 改进按钮布局（AI日报/导出并排）
  - 应用详情显示时长而非事件数
  - 添加 INTERNET 权限支持 AI 服务

### 新增文件

- `SettingsManager.kt`：设置管理
- `res/xml/file_paths.xml`：FileProvider 配置

### 测试

- Linux pytest：252 passed, 15 skipped
- Android 构建：成功

## Android 数据处理管道 · 2026-12-16

### 新增功能

- **统一数据处理管道**：UI 和日报共用同一套统计逻辑
- **状态机处理**：正确处理 LOCKED > IDLE > ACTIVE 优先级
- **UNKNOWN 状态**：数据不足时不伪造状态
- **置信度标记**：区分确定和推断的状态

### 新增文件

- `AndroidEventProcessor.kt`：核心事件处理引擎（状态机 + Session 构建 + 统计）
- `AndroidDataPipeline.kt`：数据管道桥接（存储→处理器）
- `AndroidEventProcessorTest.kt`：13 个测试用例

### 修改文件

- `MainActivity.kt`：使用新的数据处理管道
- `DailyReport.kt`：支持新的统计文本输入

### 设计原则

1. 保持原始事件可追溯
2. 不伪造缺失数据
3. 重复处理结果一致
4. UI 和日报使用同一套统计

### 测试覆盖

| 场景 | 测试 |
|------|------|
| 正常应用切换（含屏幕状态） | ✅ |
| 同应用多 Activity | ✅ |
| 缺失 PAUSED | ✅ |
| 锁屏状态优先级 | ✅ |
| 屏幕熄灭导致 IDLE | ✅ |
| 解锁后状态恢复 | ✅ |
| 用户交互确认活跃 | ✅ |
| 缺少屏幕信息保持 UNKNOWN | ✅ |
| 重复处理一致性 | ✅ |
| 时长守恒 | ✅ |
| 空数据 | ✅ |
| 高置信度计算 | ✅ |
| 屏幕熄灭时的 RESUMED | ✅ |

### 测试结果

- JVM 单元测试：22 passed ✅
- Linux pytest：252 passed ✅
- Android 构建：BUILD SUCCESSFUL ✅

### AI 服务变更

- 从本地 Ollama 改为云端 API（OpenAI 兼容）
- 默认：`https://api.openai.com/v1`，模型 `gpt-4o-mini`
- 用户可配置：OpenAI、DeepSeek、本地 Ollama 等
