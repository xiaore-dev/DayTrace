# Android 候选事件映射与验证清单

本文件不把候选信号认定为 Linux 等价物。Linux 输入以 ADR 0004 和 `kwin/daytrace.js` 为准。Android 原型已持久化 UsageEvents 白名单，并新增一个保留原始顺序与事件时间的 Kotlin typed normalizer；它只输出平台观察事实，不构造 DayTrace schema 1 事件、run、sequence 或 elapsed_ms。

| Linux 原始事件 | 共同语义 | Android 候选映射 | 结论 |
| --- | --- | --- | --- |
| initial_window / window_activated / title_changed | 当前可归属前台应用及变化 | UsageStats 前台/可见应用事件候选；应用包名可作 app | 不直接等价；标题没有已证实来源，title 留空或不提供。 |
| window snapshot present/none/unknown | 当前窗口快照 | 查询/事件流中的前台包候选 | 需验证查询粒度、权限、事件延迟及多窗口/画中画语义。 |
| idle_started / idle_ended | 输入静默阈值状态 | 暂无确认的 UsageStats 等价事件；`USER_INTERACTION` 是某包发生某种用户交互的事件 | 不从前后台切换或单次包交互推断持续输入 idle；缺失时 UNKNOWN。当前规则下这会阻止 Android 得到 Activity ACTIVE。 |
| screen_locked / unlocked | 屏幕锁定变化 | UsageEvents `KEYGUARD_SHOWN/HIDDEN` 候选 | 模拟器实测可查询；keyguard 事件不代表所有设备锁定策略均已验证。SCREEN_INTERACTIVE/NON_INTERACTIVE 是屏幕状态，不能直接替代 locked/unlocked。 |
| system_suspended / resumed | 系统睡眠流程边界 | 电源/启动接收器等候选 | SCREEN_NON_INTERACTIVE 不是系统睡眠。无证据证明可获得与 logind 相同准备/返回语义；不得伪造。 |
| source_snapshot/unavailable | 观察基线与失效 | 权限状态、服务启动/停止、进程重启记录 | 应表达实际观察连续性；基线不回填历史。 |

## 当前原型实现边界

`android/app/src/main/java/org/daytrace/android/UsageObservationNormalizer.kt` 将已保存的十类 UsageEvents 转成类型化信号：Activity 生命周期、Keyguard、屏幕交互、设备启动/关闭标记、包级 USER_INTERACTION。该映射保留输入顺序，不假设 API 返回顺序可重排，也不从这些信号直接设置 UnifiedState。输出同时携带 DayTrace disposition：Activity 生命周期没有唯一 Window 映射；Keyguard 只是待验证的 Screen 候选；显示交互不是锁屏；设备 marker 不是精确 boot 边界；USER_INTERACTION 不是 idle 转换。

`android/app/src/main/java/org/daytrace/core/WallElapsedClockBridge.kt` 提供另一个未接入的算法原型：只接受两个同 boot、明确标识的 `(wall, elapsed)` 锚点范围内的事件；漂移阈值由调用方提供；范围外拒绝外推。JVM 测试覆盖数学边界，不等同 Android 设备验证；两个端点相符不能排除区间内发生又恢复的墙钟跳变。当前同步格式仅有查询结束锚点，无法为此前 24 小时历史事件提供两个包围锚点；不得调用单锚点外推并伪称映射成功。

因此 normalizer 是结构化事实层，不是 Android 到统一事件的最终适配器。输出不能直接送入 Replay 或 Session。转成 schema 1 前仍需决定历史查询与 elapsed 的换算、run/sequence 分配、同时间多 Activity 归属和权限/查询缺口表示，并由实机验证关键系统语义。

## UsageStatsManager 边界

**官方文档已证实：**`UsageStatsManager.queryEvents(begin,end)` 要求 `PACKAGE_USAGE_STATS` 使用访问权限，事件只保留数天；Android R 起，用户未解锁时查询可能返回 null。事件时间范围参数以 Unix wall-clock 毫秒定义。[UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager)

`UsageEvents.Event` 列出 `ACTIVITY_RESUMED`（Activity 移至前台）、`ACTIVITY_PAUSED`、`ACTIVITY_STOPPED`、`KEYGUARD_SHOWN/HIDDEN` 以及 `SCREEN_INTERACTIVE/NON_INTERACTIVE` 等事件。[UsageEvents.Event](https://developer.android.com/reference/android/app/usage/UsageEvents.Event) 这些事件提供了应用前台、keyguard 和屏幕交互状态的候选信号，但官方描述不足以证明它们等价于 Linux KWin Window、KScreenLocker 锁定或 logind 睡眠流程。

**尚未证实：**上述查询对所有目标 Android/OEM 的延迟、事件连续性、后台采集行为、多窗口语义、权限撤销时的回调，以及当前前台状态的可靠重建。Android 文档说明事件保留数天，不应据此假设任意长离线缺口均可补回。

## 本轮设备核查记录

2026-12-14，通过 ADB 连接 `emulator-5554`：Android 14 / API 34，Google `sdk_gphone64_x86_64` 模拟器。临时探针复制到 `/tmp`，声明 `PACKAGE_USAGE_STATS`，调用 `UsageStatsManager.queryEvents`，探针 APK 测试后已卸载。未经授权（AppOp default/reject）时 queryEvents 返回非 null，但 0 条事件；临时授权后返回非 null、302 条历史事件，其中 31 条为目标事件。执行 Home→返回探针后再次查询，得到 308 条，其中包含探针与 Launcher 的 ACTIVITY_PAUSED/RESUMED/STOPPED 转换。屏幕关闭/唤醒后得到 313 条，增加 SCREEN_NON_INTERACTIVE 与 SCREEN_INTERACTIVE。

随后在原本无凭据的模拟器临时设置 PIN 并启用锁屏，锁定/解锁后查询结果包含 `KEYGUARD_SHOWN` 和 `KEYGUARD_HIDDEN`；同一轮也包含独立的 screen interactive/non-interactive 事件。强制停止探针、等待后重新启动，再查到其停止/恢复的 Activity 事件和此前的 keyguard/screen 事件，说明在该模拟器上，应用重启后可用历史查询追补停机期间的一部分系统事件。把 AppOp 设为 ignore 后查询再度返回非 null、0 条。故“无权限”和“该区间无事件”不能仅由空结果区分，必须独立检查 Usage Access 能力状态。

以上只证明 Android 14 Google 模拟器在约数分钟的实验中可追读这些历史事件；不证明查询实时到达、任意长离线均不丢、真实设备/OEM 后台连续性或权限设置 UX。PIN 已清除并恢复模拟器原有禁用锁屏状态，探针 APK 已卸载。

2026-12-15 使用 DayTrace 最新 debug APK 在同一 API 34 模拟器完成一次真实 UI 查询：授权后 queryEvents 最近 24 小时返回 339 条白名单事件，原型日志保存 339 条，列表展示最近 200 条 typed observations；页面看到真实 `ACTIVITY_RESUMED`、`ACTIVITY_PAUSED`、`ACTIVITY_STOPPED` 并附“不是唯一前台窗口”限制。测试结束时 app-private 日志已清理、APK 已卸载、Usage Access 回到默认。此结果只验证该模拟器当时返回的事件和 UI 路径，不证明真实设备完整性或持续采集。

`dumpsys usagestats` 的近 24 小时系统快照亦可见 `ACTIVITY_RESUMED`、`SCREEN_INTERACTIVE` 等事件；它是系统 dump，不等于第三方 API 查询能力。

已发现的 `/home/lipengyang/AndroidStudioProjects/DayTraceAndroid` 是空白 Android 模板：minSdk 34、targetSdk 37；Manifest 未声明 Usage Stats 权限，MainActivity 未调用 UsageStats API。它保持未修改。临时探针的源码和构建产物只在 `/tmp/daytrace-usagestats-probe`。

**待验证事项：**在目标 Android 版本和真实设备上实测：用户授予/撤销 Usage Access；查询边界和返回 null/空结果的含义；事件延迟、顺序及缺口；屏幕关闭/设备重启/应用被杀后的恢复；后台执行限制与重启恢复；包名可见性；多用户/工作资料夹及多窗口。记录 OS 版本、厂商、权限状态和测试时间。

**映射原则：**候选 API 事件只有在语义、时间轴和缺口边界经验证后才规范化。观测能力不足时 source unavailable/UNKNOWN，保留明确缺口，不合成标题、输入活动、锁屏或睡眠事实。Android 候选事件的精确定义、所需权限和生命周期属于实机验证后决策。

**分类影响：**在不改变 v0.0.4 五类 Activity 语义时，sleep 未知会先行阻止所有分类；即使 sleep 可确认，idle 未知仍会阻止 ACTIVE。故 UsageStats 前台应用时长可能需要作为独立口径展示，不能无提示等同 Linux ACTIVE。Android 10/API 29 起允许多 Activity 同时 RESUMED，多窗口也没有已证实的唯一 KWin 式 activeWindow 对应。解决方案属于产品决策，见 [DECISIONS](DECISIONS.md)。[Android multi-window 文档](https://developer.android.com/develop/adaptive-apps/guides/support-multi-window-mode)

## 历史查询与时间映射

UsageEvents 事件时间戳是 epoch wall-clock 毫秒，但 DayTrace replay 以每 run elapsed_ms 作为状态区间坐标。实时轮询只能在相邻、同 boot 的已保存 wall/elapsed 锚点间尝试换算；转换后同批事件需稳定排序再写入。更早的停机历史事件不在最近采样锚点的范围内，需另有可信历史 clock calibration 才能换算，否则应保留未映射。直接用“查询时刻 elapsed”给每条历史记录赋值会把事件压在同一时刻，破坏 Session 时长；直接按源时间排序但不处理系统时钟改动也不可靠。

重启会使 elapsedRealtime 从新启动周期开始；wall clock 被手动/网络校时也可能跳变。需按 boot 边界分 run 或定义新 run 元数据，维护查询游标/去重，检测时间桥跳变并将不可映射部分留作 gap。v0.0.4 Processor 不支持 Android 任意乱序的回填写入，因此需在 Android Event Normalizer 中先完成排序与质量标记。双锚点插值尚未实机验证，也未证明 schema 1 足以标注时间映射的不确定性。

## 重启与可信截止

官方文档说明 `queryEvents` 事件只保留数天；`DEVICE_SHUTDOWN` 的 timestamp 是 UsageStats 数据库最后持久化时间，实际 shutdown 前后的部分事件可能没有持久化。[UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager) · [UsageEvents.Event](https://developer.android.com/reference/android/app/usage/UsageEvents.Event)

**设计结论：**不能把 DEVICE_SHUTDOWN 的记录时间当作设备实际关机时间，也不能把重启后第一次查询的 wall time 当作旧 run 的精确 cutoff。旧 run 若无采集端持久化的可靠末记录，应保留 open_run/未知尾部；新 boot 建立独立运行内单调时钟轴。超过系统事件保留窗口、权限缺失或查不到事件的部分必须作为不可量化缺口，不能用每日 UsageStats 汇总回填成事件时间线。

另外，Collector 重启后查询到的事件可能早于当前 run 的 `collector_started`。schema 1 要求 sequence=1 是 started 且后续 elapsed 单调非减，故不能直接将这些旧事件混进当前 run。若产品需要 force-stop 后补录，需要持久化查询游标并定义历史事件导入的 run/sequence 身份；如果不需要回补，必须把停止期间当作 gap，不能把 queryEvents 返回的旧事件假装为当前 run 的实时证据。短期模拟器已看到历史查询可得，不等于现有契约可直接表示它。

**待验证：**模拟器探针只模拟进程 force-stop，不曾重启 Android OS，也未观察 DEVICE_SHUTDOWN/STARTUP。真实重启后的留存、事件顺序和具体缺失范围仍需实机测试。
