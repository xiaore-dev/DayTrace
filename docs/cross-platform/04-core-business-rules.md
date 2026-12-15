# 核心业务规则：Replay、Session、Statistics

本文描述 `v0.0.4` 代码语义，目标是跨语言复现同一输入输出。

## Replay

- 每个 UUID 独立初始化四维 UNKNOWN；无跨 run 推断。sequence=1 与 started 配对；stop 是可信截止，无 stop 则截止最后可靠完整记录。无 start 时只能局部恢复。
- 物理顺序重放，不按 timestamp 排序。同序同载荷副本去重；同序不同载荷均不可信并切连续性。缺号保留 gap 并从右端新证据恢复；序号回退、elapsed 回退行拒绝。交错 run/stop 后记录诊断。
- 不完整行、损坏/未知记录、旧四字段记录不作可靠端点。可能漏转换的错误在相邻可靠 elapsed_ms 之间建立缺口，清空状态；缺口一端未知时缺失时长不可量化。
- observed_at 倒退或与 elapsed 增量差超过 1000 ms 标记 wall_clock_anomaly；elapsed 仍为时间轴。timestamp 用于窗口样本年龄，不用墙钟直接累加时长。
- window 样本年龄 `observed_at - timestamp` 不得为负且须小于 90,000 ms；有效截止为样本 elapsed 加剩余 TTL。到期在下一记录前插入状态边界。`current=false` 不应用。
- 来源 unavailable 使对应维 UNKNOWN；idle/screen/sleep 的直接观察使旧 window 失效。状态不确定性按优先级传播，不以旧应用补齐。

## Session

每 run 从首个可靠状态点开始，延续到下一个点；末段到可信 cutoff。区间为 `[start_elapsed_ms, end_elapsed_ms)`，整数毫秒相减。无可靠 cutoff 或零长度不产出正时长；run 间不填充。分类、app/title、质量完全相同且无强制边界的相邻区间才合并。缺口端点、窗口到期、来源失效、窗口清除/加载、墙钟异常等可构成切点。只有 ACTIVE 有 app/title；有界但未知时长进入 UNKNOWN，未界定缺失单列诊断。

## Statistics

五分类互斥。coverage 是五类毫秒之和；classified=coverage−unknown。classified_share 分母为 coverage，coverage=0 时为 null。应用仅累计 ACTIVE，所有 app 时长之和等于 active_ms；active_ms=0 时无应用行。应用按 duration 降序、app 升序稳定排序。各 run 独立计算后求和；run_count 含零覆盖运行。session_count 计合并后的正时长区间。不得将运行间空档计入 UNKNOWN，也不把累计覆盖称为自然日去重时长。

## 可复用黄金样例

以下省略固定 UUID 的具体值时，sequence 和毫秒仍为规范输入；测试夹具应填固定 UUID，并断言下列精确结果：

| 输入关键记录（同一 run） | 期望状态/统计 |
| --- | --- |
| started@0；确认 awake/unlocked/active/present@0；stop@1000 | ACTIVE `[0,1000)`；coverage=1000、active=1000、app=1000。 |
| 以上条件但 window `none` | UNKNOWN；不产生应用归属。 |
| idle_started@400；其他 ACTIVE 条件@0；stop@1000 | ACTIVE 400 ms、IDLE 600 ms；总 coverage 1000。 |
| screen_locked@300；idle_started@400；sleep preparing@700；stop@1000 | ACTIVE/LOCKED/IDLE/SUSPENDED 按优先级分段；每毫秒仅计一个分类。 |
| 窗口样本@0、observed_at=0；无后续记录至 stop@90000 | TTL 在 90000 到期；末端不生成零长度 session。 |
| elapsed 100 与 300 之间损坏一行，右端恢复证据 | gap 有界，受影响段 UNKNOWN；gap 诊断保留。 |
| 两 run 分别覆盖 1000、500 ms，中间长空档 | coverage=1500，不含运行间隔。 |

以上样例依据 `v0.0.4` Python 规则整理。Android 子项目现有纯 Kotlin 四维分类器、schema 1/legacy parser、Replay、Session、Statistics。API 34 模拟器 instrumentation 将 13 个共享 JSONL 夹具逐项和 `expected.json` 比较，覆盖 run 数、正常停止数、诊断码、Session 边界/状态/归属/质量、五分类时长与应用时长/排序；目前全部一致。Python v0.0.4 仍作为规范 oracle。真实 Android UsageStats 数据尚未接入这些核心逻辑。
