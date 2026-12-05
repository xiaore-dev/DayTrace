# ADR 0005 · 按运行重放原始观察

v0.0.4 Stage B 采用只读 Python 库。输入沿用 [ADR 0004](0004-event-contract.md) 的 schema_version=1。处理结果可在没有 KWin、D-Bus 或 Collector 的进程中生成。输出止于状态变化和证据边界。

## 顺序与覆盖

`daytrace.processor.replay_file(Path(...))` 以二进制只读方式打开文件。`replay(lines)` 接受保留换行符的物理行。第一遍调用 `read_record()` 验证每行，并索引同一 UUID 中的序号冲突；第二遍按各 run 在文件中的原顺序处理。预先识别冲突可撤销先出现的冲突副本。内存用量随输入与输出增长，适合对有限文件做离线分析。

每个 run 独立从四维 UNKNOWN 开始。序号 1 和 collector_started 必须对应。正常截止取 collector_stopped；缺少停止行时取最后一条可靠完整行。缺少开始行时 started 为空，只能从首条可靠证据起局部重建。两个 run 之间没有相连的观察期。无可靠记录时截止为空。

状态点坐标为运行内 elapsed_ms。代码核对确认采集端使用 Linux CLOCK_BOOTTIME；本次没有独立校准硬件实际休眠时长。对每对相邻可靠记录计算 observed_at 增量。墙钟倒退，或该增量与 elapsed_ms 增量相差**超过 1000 ms**，即报告 wall_clock_anomaly，保留两行原有 UTC 证据。阈值容许小幅调时与采样抖动。此标记从发现点保留到该 run 结束；单调轴仍可用。timestamp 只提供来源证据及窗口样本年龄。

## 状态与归属

| 检查顺序 | 可确认的条件 | 分类 |
| --- | --- | --- |
| 1 | sleep=PREPARING / UNKNOWN | SUSPENDED / UNKNOWN |
| 2 | 已知 AWAKE，screen=LOCKED / UNKNOWN | LOCKED / UNKNOWN |
| 3 | 已知 AWAKE、UNLOCKED，idle=IDLE / UNKNOWN | IDLE / UNKNOWN |
| 4 | 已知 AWAKE、UNLOCKED、ACTIVE，window=PRESENT 且有效 | ACTIVE |
| 5 | 窗口为空、未知或已失效 | UNKNOWN |

四维可独立观测。分类在第一个足以决定结果的条件处结束。SUSPENDED 描述准备至返回的通知区间，ACTIVE 只说明各条件成立。仅 ACTIVE 状态点提供可归属的 app/title，其他状态点清空窗口元数据。关闭最后窗口得到 ABSENT，源不可用得到 UNKNOWN。

状态快照只确认当下。来源失效只清空该维度。idle、screen、sleep 的已知转换和这三路的新快照同时清空窗口证据，等待新的窗口样本。重复的同状态业务通知幂等，随后的显式失效行仍独立生效。可信 initial_window 和带 on_load 的快照标记 window_loaded。脚本静默卸载发生在何时仍未知。current=false 保留证据和诊断，窗口归属与有效期均不更新。

## 窗口有效期与同毫秒

采集和处理共用 events.WINDOW_TTL_SECONDS。无传输延迟时，窗口上界为样本的 elapsed_ms + 90000。依照 Stage A 的年龄扣减，若真实样本到达时已有 d 毫秒，则上界提前 d 毫秒，d 取该行 observed_at − timestamp。这与用墙钟差计算活动时长有不同用途。标为 current=true 但年龄为负或达到 90 秒时，记录 invalid_window_age 并使窗口未知。

处理下一条可靠记录前检查上界。如果该行已达到或越过上界，就在上界写出推导的 window_expired 状态点。它不占原始序号，也不进入 evidence。更早的失效行立即生效；后续采样只确认其到达时的状态。开放 run 在截止时停止检查。因此 28549 ms 的零延迟样本在 118549 ms 到期，即使 Collector 在 118628 ms 才写失效行。

同一毫秒先应用到期，再按 sequence 应用原始行；该坐标最多保留一个最终状态点。系统同时保留该毫秒所有接受行的证据。定时快照可以更新窗口期限；分类及 ACTIVE 归属均相同时 activity_changed 为 false。ACTIVE 内应用或标题变化保留归属边界。

## 异常与恢复

| 诊断 | 处理 |
| --- | --- |
| duplicate / sequence_conflict | 相同序号且校验后字段完全相同的副本只用一次。同序号不同载荷的各版本均不可信，切断连续性。若停止行有争议，截止于此前可靠证据。 |
| sequence_gap / sequence_regression / elapsed_regression | 跳号时保留缺口并处理右端新证据。序号回退或单调时间回拨的行不应用。后续行须超过已见序号高水位且时间达到最后可靠坐标。 |
| interleaved_run / after_stop | 文件顺序重入先前 run 时报告交错，并在恢复处切断连续性。已结束的 run 拒绝后续行。 |
| invalid_json / incomplete_line / invalid_fields / unknown_event / unknown_schema | 记录安全诊断，损坏或未知行不能成为可靠时间端点。缺换行的尾行即使可解析也视为未完成追加。 |
| legacy_record | 旧四字段行经原校验器识别。只报告行号；不分配 UUID、时间轴或初值。 |
| missing_start / open_run | 分别保留缺失的起点或正常停止边界，使用已知证据限定处理范围。 |

遇到可能遗漏转换的错误，先记录原因。发现下一条可靠行时，使用前后两个可靠 elapsed_ms 作为 Gap 的上下界。从左端起四维清为 UNKNOWN，右端开始仅应用新证据；左端那条瞬时观察仍可在 evidence 定位。仅有一端时另一端为 None；没有右端就不生成未来状态点。未能可靠识别来源的坏行或夹在 run 内的旧行采用相同的保守策略。无对应可信 UUID 的诊断保留空 ID。

data_gap 表示仍有受影响维度等待直接证据。高优先级维度已确认时，可先恢复 SUSPENDED 等分类；各维度重新收到快照、业务证据或明确失效后清除该标记。Gap 历史永久保留。诊断仅包含固定类别、物理行号、可校验的 UUID、序号和可用的时间证据。

## Stage C 输入

- Replay.runs 按 UUID 首次出现的文件顺序排列；diagnostics 按物理行号排列。
- Run.started、cutoff、normal_stop 描述边界。continuous 表达已观察范围内的记录结构连续性；clock_anomaly 和 gaps 分别描述时钟与缺口。各来源仍可独立失效。
- Run.points 提供 StatePoint(run_id, elapsed_ms, dimensions, activity, activity_changed, reasons, quality)。通过 app/title 取归属，通过 dimensions.window.observed_ms / expires_ms 取当时的证据边界。首个状态点的 activity_changed 为真。
- Run.evidence 提供接受行的行号、序号、单调坐标、两个原始 UTC 字段、类型与来源，可回到原文件核对。Stage C 补充 observation_boundary，用于保留同毫秒内实际发生的来源中断。标记的适用条件见[ADR 0006](0006-activity-sessions.md)。所有公共结果使用冻结模型、tuple 或 frozenset。

Stage C 消费状态点时需同时遵守本 run 的截止、质量和缺口边界。90 秒上界无法证明期间每个窗口变化都已送达。真实连接故障、长期运行、极端调时、静默消息丢失和异常退出确切时刻仍有待验证或不可还原。
