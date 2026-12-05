# ADR 0006 · 活动区间与基础统计

v0.0.4 Stage C 采用两个标准库纯函数。输入为 [Stage B 的 Replay](0005-event-processor.md)，可在没有 KWin、Wayland 连接和 D-Bus 的 Python 进程中运行。

## 区间和证据

`build_sessions(replay)` 返回冻结的 SessionResult。runs 按 Replay 的顺序保存 RunSessions，每项持有原 Run、该运行的 sessions 和计算得到的 coverage_ms。SessionResult.sessions 可取得全部区间；diagnostics 保留原回放诊断。通过原 Run 可以核对开始证据、可信截止、正常退出、连续性、时钟异常、缺口及接受行。

| ActivitySession 字段 | 含义 |
| --- | --- |
| run_id、start_elapsed_ms、end_elapsed_ms | 本 run 单调坐标上的左闭右开区间。duration_ms 直接用结束减开始得到，单位为整数毫秒。 |
| state、app、title | Stage B 的最终分类及归属。只有 ACTIVE 携带实际应用标识和标题，其他分类的两项均为 None。 |
| quality_flags | 区间适用的 Stage B 质量标记，类型为 frozenset。 |
| start_point_index | 提供起始状态的 Run.points 下标。这个状态点可早于额外的缺口或诊断切点。原始 UTC、行号及序号可通过 Run.evidence 核对；逻辑失效只有运行内坐标。 |

从首个可靠状态点起，每个状态延续至下一状态点，末段止于 Run.cutoff。缺少启动行时只计算已观察的局部范围，缺少停止行时只使用最后可靠记录。无可靠截止或上下界相等时没有正时长区间。同一毫秒沿用 Stage B 的最终状态和原有顺序。

## 切分、合并与已知缺口

相邻候选段只有在同一 run 内、首尾相接、分类与 app/title 及质量标记都相同，并且中间没有强制边界时才合并。同归属定时快照通常只续期；标题变更、应用切换和返回旧应用均保留相应的区间。activity_changed 仅描述分类或归属变化，不能单独表示来源连续。

强制边界包括缺口的已知端点、逻辑窗口到期、可信脚本加载、实际来源失效、旧窗口证据被本地状态观察清除，以及可靠记录上报告的墙钟跳变或窗口年龄矛盾。相同毫秒只切一次。重复的失效通知在状态已经未知时可仅作为原始证据保留。即使墙钟异常标记在 run 内持续，多次跳变仍各自保留切点。

Stage B 会把同毫秒的失联与恢复合并为一个最终状态，有时该时刻连状态点也无需输出。为区分这类中断和重复通知，已接受的 Evidence 增加 `observation_boundary`，默认 false。处理器在实际来源失效、清除旧窗口或可信加载时设置该标记。此项只扩展离线证据，原始 JSONL 与采集行为沿用 Stage A。构建器只对额外的切点坐标排序，状态及窗口有效期均由 Stage B 决定。

| 情况 | 覆盖与统计处理 |
| --- | --- |
| 有可靠上下界，活动未知 | 计入 UNKNOWN 和 coverage_ms。Stage B 会将有界缺口从左端置为 UNKNOWN，右端能确认的更高优先级状态可立即生效。两端均阻止跨缺口合并。 |
| Gap 有一端或两端未知 | 在 Run.gaps 和统计结果的 unbounded_gaps 中保留 UUID、已知端点和原因。缺失部分没有可计算时长。 |
| 两个运行之间 | 各 run 内独立求和。运行间隔没有对应 session 或 UNKNOWN 毫秒。 |
| 旧行、损坏行、乱序或回拨 | 保留 Stage B 诊断及其提供的缺口；被拒绝行的时间不能作为区间端点。旧格式单独出现时，覆盖为零，旧行诊断仍可见。 |
| 开放 run | normal_stop 为 false，保留 open_run 诊断。最后可信记录之后的尾部长度未知。 |

## 统计口径

`summarize_sessions(result)` 返回冻结的 ActivitySummary。五类状态互斥。coverage_ms 等于 ACTIVE、IDLE、LOCKED、SUSPENDED、UNKNOWN 五项整数毫秒之和；classified_ms 等于 coverage_ms 减 unknown_ms。classified_share 的分母为 coverage_ms，零覆盖时为 None。该比例衡量可分类覆盖的份额。

应用表只累计 ACTIVE，以实际 app 字符串为键。每项包括 duration_ms、active_share、session_count。其分母为全部 ACTIVE 毫秒，ACTIVE 为零时应用表为空。各应用毫秒之和等于 active_ms，按毫秒降序排列，同值按 app 字符串升序排列。session_count 计数合并后的正时长区间；run_count 包含 Replay 中零覆盖的 run。统计保留 diagnostics。上述关系在五个指定案例与确定性多组合时间线中均有不变量断言。

## 限制

ACTIVE 可包含静止阅读，SUSPENDED 描述睡眠准备至流程返回的通知范围。90 秒窗口有效期允许未观察到的短暂变化。跨运行合计表示独立采集覆盖的算术和，无法用于推出已去重的自然日墙钟覆盖。Stage C 不换算本地时区、不切分自然日。真实长文件的内存和耗时尚无实测上限。Stage B、C 用户复验通过，真实文件的运行边界和两项时长守恒结果见[最终验收记录](../TEST_PLAN.md)。
