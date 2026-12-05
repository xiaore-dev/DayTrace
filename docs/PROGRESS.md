# 开发进度 · v0.0.4 最终验收通过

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
