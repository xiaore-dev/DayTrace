# DayTrace 跨平台架构审计（v0.0.4）

## 基准与结论分类

审计基准为 tag `v0.0.4`，提交 `e3b416e`。以下标注“代码证实”来自该提交；“建议”为目标设计；“待验证”表示当前材料不足以定论。工作区其他未提交文件不属于基准。

## 当前架构（代码证实）

| 模块 | 职责 |
| --- | --- |
| `kwin/daytrace.js` | 观察活跃窗口、标题、空焦点及每分钟快照，经用户会话 D-Bus 发送窗口观察。 |
| `events.py` | 校验旧四字段事件与 schema 1 JSONL；规范化 UTC 毫秒、事件字段及来源状态。 |
| `service.py` | 用户会话 Collector；生成 run UUID、连续 sequence、UTC observed_at 与 Linux BOOTTIME elapsed_ms；串行追加本地文件。 |
| `idle.py` / `lifecycle.py` | Wayland idle 通知、KScreenLocker 会话总线及 logind 系统总线观察。 |
| `processor.py` | 只读、按物理行和 run 重放，校验顺序与缺口并产生诊断和状态点。 |
| `state.py` | 四维状态、转换及 Activity 纯函数推导。 |
| `sessions.py` | 将状态点和质量边界转为左闭右开区间。 |
| `statistics.py` | 整数毫秒的分类与应用汇总。 |
| `cli.py` | 本地文件离线报告；默认隐藏标题，显式参数才输出标题。 |

## 已完成能力（代码与 v0.0.4 文档交叉核对）

版本化采集、窗口 TTL、输入 idle、锁屏/睡眠流程、离线 replay、Session、Statistics 和命令行报告均已实现。旧四字段行仍可读取，但没有 run、顺序或观测边界，不能还原完整时间线。文档记录 Stage A–D 已通过用户验收；本次自动测试只验证自动化范围，不重复声称实机验收。

## 平台依赖与目标分层

Linux 采集依赖 KWin API、Wayland `ext-idle-notify-v1`、KScreenLocker D-Bus、systemd-logind、Python `CLOCK_BOOTTIME` 和本地 JSONL。回放、状态推导、会话及统计模块只依赖标准库和统一记录模型，适合作为跨平台语义参考。

**架构建议：**保留 Platform Collector → Raw Event → Event Normalizer → Unified State Model → Replay Engine → Session Builder → Statistics Engine → Presentation 的逻辑边界。Android 单独以 Kotlin + Compose 实现采集及 UI；规范、样例、固定诊断和算法结果跨语言共享。不要求共用源码。

**待验证：**端侧持久化/崩溃恢复语义、各平台时间源映射、后台采集限制和权限生命周期，需逐平台实验。无须为分层增加服务端或共享代码框架。
