# DayTrace 项目上下文交接文档

> 交接版本：2026-12-05 · v0.0.3 实机验收完成后，v0.0.4 开发前
>
> 用途：将本文完整交给新会话，使其能够延续 DayTrace 的产品设计、技术决策、工程开发、测试与版本管理工作，而不需要重复之前的讨论。

## 0. 接手摘要

DayTrace 是一个本地优先的个人数字生活轨迹工具。当前首发平台为 Arch Linux + KDE Plasma + Wayland。项目已完成窗口活动采集、输入空闲检测、锁屏与解锁检测、系统睡眠准备与恢复检测。四条采集链路汇入 Python Collector，原始记录写入本地 JSONL。

**下一阶段是 v0.0.4：事件处理与活动区间构建（Event Processing & Sessionization）。** 此阶段不再只是采集事件，而是将离散事件转化为不重叠、可统计的活动时间区间，并完善原始记录中缺失的状态基线、监控中断与运行边界契约。

v0.0.3 已通过真实桌面的两轮手动锁屏/解锁和一轮睡眠/唤醒测试；上一会话已提供文档更新及 Git 封版指令，但用户尚未明确反馈 v0.0.3 文档更新、Commit、Tag 已完成。新会话应先确认本地版本状态，再进入 v0.0.4，不必重复已完成的实机测试。

### 信息可信度约定

- **已确认**：用户提供的真实终端输出、明确确认过的产品约束或开发决策。
- **已报告**：Codex 开发报告中的实现与测试结果；未在本会话中独立重跑或审查完整源码。
- **待验证**：尚未完成的实机、长期运行、异常场景测试，或尚未核对的仓库状态。
- **待定/建议**：下一阶段提出的方案，不代表已经实现或最终批准。

原先的 ChatGPT DayTrace 项目曾被误删，本交接以重建后的会话、用户提供的实测结果和仓库文档为依据，而非声称恢复了被删除项目的全部记录。当前 Git 仓库及其文档是工程事实的主要来源。

## 1. 项目背景与核心目标

- 项目名称：DayTrace（数字生活轨迹）。2026-12-02 确定产品方向。
- 产品定位：个人电脑活动自动记录、时间线回顾与智能分析工具。
- 核心目标：做一个开发者自己每天能够使用的产品，减少手工记录工作与学习活动的成本，回答「今天在电脑上做了什么、时间花在哪里」。
- 开发策略：先实现自用的最小可用产品，再逐步增加功能并考虑面向其他用户；不追求一开始就跨平台或实现大量 AI 功能。
- 产品特点：本地存储优先、隐私优先、事件驱动、低资源消耗、核心记录功能不依赖大模型。
- 竞品说明：当前恢复后的方案没有进行系统竞品分析；无法确认被删除会话中的原始答复。用户此前明确要求按原有计划继续，不需要先开展竞品研究。

## 2. 已确定的需求和约束

### 2.1 MVP 功能范围

| 功能 | 优先级/阶段 | 当前状态 |
| --- | --- | --- |
| 活跃应用与窗口标题采集 | P0 | 已实现并实机验证 |
| 同一活跃窗口标题变化 | P0 | 已实现并实机验证 |
| 输入空闲及恢复检测 | P0 | 已实现并实机验证 |
| 锁屏、解锁、睡眠准备、睡眠流程返回 | P0 | 已实现并实机验证核心操作 |
| 活动区间构建、去重与使用时长计算 | P0 | v0.0.4 待开发 |
| SQLite 本地持久化 | P0 | v0.0.5 待开发；当前为 JSONL |
| 后台常驻、自动启动、暂停/恢复记录 | P0 | 待开发 |
| 每日时间线、应用统计、仪表盘 | P0 | 待开发 |
| 本地大模型日报 | P1 | 待开发 |
| 周报 | P1，后续迭代 | 待开发 |
| 历史活动自然语言查询 | P2 | 后续迭代 |
| 浏览器深度采集（URL 等）、文件与命令历史 | 后续扩展 | 当前未实现 |
| 多设备同步、跨平台支持 | P3 | 暂不考虑 |

### 2.2 产品和工程约束

- 第一版以 KDE Plasma Wayland 为目标；不为 Windows/macOS 或其他 Linux 桌面提前构建复杂抽象。
- 所有产品活动数据留在本地；AI 功能使用本地模型服务，不向云端模型传输活动记录。Codex 是辅助开发工具，不是产品运行依赖。
- 不采集具体键盘输入、密码、截图、鼠标坐标；不访问 `/dev/input`，不要求 root 权限。
- 仅记录前台/活跃窗口的标题变化，过滤后台窗口改名；不能将窗口标题当作网页 URL、文件完整路径、文件内容或用户意图。
- 窗口标题本身可能包含敏感信息；不将原始标题写入系统日志，不提交真实个人活动记录，不承诺绝对无敏感信息。
- 核心采集与前端、AI 解耦；关闭网页或未启动模型时，采集应仍能工作（正式常驻机制尚未实现）。
- 事件驱动优先，避免高频轮询；不使用轮询模拟已经可订阅的系统事件。
- 时间统一按 UTC 存储，展示时转换本地时区。用户测试日志采用北京时间 UTC+8。
- 按版本小步迭代：设计 → Codex 实现 → 自动化测试 → 用户实机/功能验收 → 更新文档 → 人工 Git Commit/Tag。
- 暂不引入 Redis、Docker、PostgreSQL、向量数据库、LangChain、LangGraph 或微服务；避免过度封装。
- 暂缓 `docs/knowledge/` 技术知识库建设，优先完成产品功能。必要技术决策继续写入现有项目文档与 ADR。

## 3. 技术选型与架构

### 3.1 开发环境（已确认/已报告）

| 项目 | 当前情况 |
| --- | --- |
| 操作系统 | Arch Linux |
| 桌面/窗口管理器 | KDE Plasma 6.8.3 / KWin 6.8.3 |
| 显示协议 | Wayland |
| Python | 3.12.16（测试环境）；项目要求 Python 3.12+ |
| 包管理 | uv，使用 `uv.lock` 锁定依赖 |
| Shell | 默认 fish；README 中多条命令采用 Bash，先执行小写 `bash` |
| 编辑器/开发助手 | VS Code / Codex CLI |
| D-Bus 客户端 | dbus-next 0.2.3（v0.0.1 测试记录） |
| Wayland 客户端 | PyWayland 0.4.19（v0.0.2 报告） |
| 自动测试 | pytest、Node.js JavaScript 测试、私有 D-Bus、虚拟 KWin |
| 版本管理 | Git，main 分支，计划通过 GitHub 管理；远程地址/推送状态未核实 |
| 项目路径 | `~/projects/daytrace`（终端可能缩写为 `~/p/daytrace`） |

### 3.2 当前实际运行架构（v0.0.3）

```mermaid
flowchart TD
    A["KWin Scripting：窗口活动"] -->|"Session D-Bus / RecordEvent"| E["Python Collector"]
    B["Wayland ext-idle-notify-v1：输入空闲"] -->|"PyWayland / asyncio"| E
    C["KScreenLocker：锁屏与解锁"] -->|"Session D-Bus"| E
    D["systemd-logind：睡眠准备与恢复"] -->|"System D-Bus"| E
    E --> F["事件校验与 JSONL Writer"]
    F --> G["本地 events.jsonl"]
```

- KWin JavaScript 运行在窗口管理器中，Python Collector 是独立进程。
- Python 使用 `asyncio` 等待 D-Bus/Wayland 通知，将事件校验并追加写入 JSONL。
- 目前不是完整 systemd 常驻服务，不应假定关闭终端后仍能运行或自动恢复。

### 3.3 目标架构（规划，尚未实现）

```mermaid
flowchart TD
    A["平台采集器：KWin / Wayland / D-Bus"] --> B["Collector：统一接收与校验"]
    B --> C["本地原始事件存储"]
    C --> D["Event Processor / Session Builder"]
    D --> E["SQLite：活动区间与数据查询"]
    E --> F["Analytics / FastAPI"]
    E --> G["Report Engine"]
    G <-->|"本机 OpenAI 兼容 API"| H["llama.cpp / Local LLM"]
    G --> F
    F <-->|"本机 HTTP API"| I["React Dashboard / Timeline / Reports"]
```

| 目标模块 | 初步选型 | 状态 |
| --- | --- | --- |
| 活动处理、数据模型 | Python；Pydantic 曾作为规划 | 待实现/实际依赖待核对 |
| 本地数据库 | SQLite + SQLAlchemy | 规划 |
| 后端 | FastAPI，REST API，仅本机监听 | 规划 |
| 前端 | React + TypeScript + Vite | 规划 |
| UI 样式 | Tailwind CSS | 初步选型 |
| 图表 | ECharts | 初步选型 |
| AI 推理 | llama.cpp，通过 OpenAI SDK 调用本地兼容接口 | 规划；具体模型待定 |
| 后台常驻 | systemd --user | 规划；需考虑桌面会话生命周期 |

目标结构采用模块化单体业务代码与少量本地进程，不拆分为网络微服务。数据库表结构、API、前端细节尚未定稿。

### 3.4 当前仓库结构与文档职责

以下结构依据用户此前 `ls -la`、README 和 Codex 报告整理，不虚构尚未查看的完整目录树；源码实际模块路径以本地仓库为准。

```text
daytrace/
├── .gitignore
├── .python-version
├── AGENTS.md
├── README.md
├── ROADMAP.md
├── pyproject.toml
├── uv.lock
├── kwin/
│   └── daytrace.js
├── src/                         # Python 源码
├── tests/
│   ├── kwin.test.cjs
│   ├── test_idle.py
│   ├── test_lifecycle_dbus.py
│   ├── test_events.py
│   ├── test_service.py
│   └── test_dbus.py
└── docs/
    ├── PRD.md
    ├── TECH_STACK.md
    ├── TEST_PLAN.md
    └── adr/
        └── 0001-activity-collection.md
```

Codex 报告还确认新增空闲检测 ADR、生命周期 ADR，以及 Python 模块 `idle.py`、`lifecycle.py`；`events.py`、`service.py` 已持续更新。具体位置、ADR 编号和完整目录需要读取仓库确认。`docs/ARCHITECTURE.md`、`docs/DATABASE.md`、`docs/API.md` 属于既有文档规划，不能假设文件已创建。

- `README.md`：启动/加载/卸载、数据位置、使用说明及文档入口。
- `AGENTS.md`：Codex 开发规范及阶段约束。
- `ROADMAP.md`：版本路线和当前状态。
- `docs/PRD.md`：需求、功能边界与事件语义。
- `docs/TECH_STACK.md`：技术选型、传输与依赖约定。
- `docs/TEST_PLAN.md`：真实测试结果、验收步骤和待验证事项。
- `docs/adr/`：重要架构决策、原因及限制。

## 4. 当前数据契约与重要技术决策

### 4.1 窗口活动（v0.0.1）

- 采用 KWin Scripting，而非 xdotool、xprop、wmctrl 等主要面向 X11 的方案，因为目标桌面是 Wayland。
- `workspace.activeWindow`：初始活跃窗口；`workspace.windowActivated`：焦点变化；`window.resourceClass`：应用标识；`window.caption`：标题；`window.captionChanged`：标题变化；`workspace.windowAdded`：为新窗口注册监听。
- 只记录活跃窗口的标题变化；重复加载/重复监听有保护。空焦点等异常分支已有模拟测试，但当前九种业务事件没有显式的「无前台窗口」记录；后续应核查实际代码是否能够表达此边界。
- KWin 使用 `callDBus()` 调用 Python；原设计曾考虑单个 JSON 字符串，实际实现已改为四字符串参数 `ssss`，不要回退到过时方案。
- D-Bus 接口（已通过实际命令/报告确认）：

```text
Bus:       Session Bus
Service:   org.daytrace.Collector
Path:      /org/daytrace/Collector
Interface: org.daytrace.Collector
Method:    RecordEvent
Input:     ssss (timestamp, event_type, app, title)
Output:    b (true 接受 / false 拒绝)
```

- 窗口事件发送是异步的，Collector 离线、写入失败等可能丢失数据。不可将 D-Bus 调用发出等同于持久化成功。
- `RecordEvent` 保持向后兼容；空闲与生命周期事件由 Python 本地监控模块产生，不应在未核对源码时假定外部调用也能提交这些类型。

### 4.2 输入空闲（v0.0.2）

- 实测 Plasma 公布 `ext_idle_notifier_v1` v2、一个 `wl_seat` v11；PyWayland 已自带所需绑定。
- v2 优先使用 `get_input_idle_notification`，忽略空闲抑制器；仅支持 v1 时使用 `get_idle_notification`，可能受空闲抑制器影响。
- `idled` / `resumed` 通知映射为 `idle_started` / `idle_ended`。
- 默认阈值 300 秒，CLI `--idle-timeout` 可配置，实机测试使用 10 秒。
- 新订阅从协议定义的非空闲状态开始，不写初始事件；重复通知过滤；Wayland 断开后变为未知，30 秒后重新订阅，不补造旧区间的结束事件。
- 事件时间为 Collector 收到通知时的 UTC 毫秒时间；当前不回推最后输入时刻，因此阈值之前的时间不计入已检测空闲区间。
- 只观察第一个 seat；阅读、观看视频时也可能进入输入空闲。`ACTIVE` 不等同生产力，`IDLE` 不等同实际离开电脑。

### 4.3 锁屏与睡眠（v0.0.3）

| 数据来源 | 接口 |
| --- | --- |
| KScreenLocker | Session Bus，`org.freedesktop.ScreenSaver`，`/ScreenSaver`，接口 `org.freedesktop.ScreenSaver` |
| 锁屏初始化/监听 | `GetActive()`、`ActiveChanged(b)` |
| systemd-logind | System Bus，`org.freedesktop.login1`，`/org/freedesktop/login1`，接口 `org.freedesktop.login1.Manager` |
| 睡眠初始化/监听 | 属性 `PreparingForSleep`、信号 `PrepareForSleep(b)` |

- 首次状态查询只建立基线，不写历史转换事件。
- `screen_locked` / `screen_unlocked`：后续确认锁屏状态变化。
- `system_suspended`：收到 `PrepareForSleep(true)`，表示即将睡眠，不代表硬件已睡眠。
- `system_resumed`：收到 `PrepareForSleep(false)`，表示睡眠流程返回，不等于解锁或恢复用户操作，也不能保证实际发生过睡眠。
- 唤醒后重新核对锁屏状态；若仍锁屏，不产生解锁事件。
- 空闲、锁屏、休眠独立管理，可能同时成立；不能简单相加时长。
- 被动监听，不申请 delay inhibitor，不改变电源管理设置，休眠前持久化不保证。
- 专用监控连接/服务断开时重订阅，内部状态变为未知，不补造历史转换。Collector 主会话连接（导出 `RecordEvent`）丢失时，进程仍沿用退出行为。
- v0.0.3 没有新增依赖。报告称覆盖服务换主、查询迟到、异常重连等测试。

### 4.4 JSONL 原始事件格式（已确认）

每一行一个 JSON 对象，当前九种业务事件均使用四个字段：

```json
{"timestamp":"2026-12-05T06:36:47.302Z","event_type":"title_changed","app":"com.microsoft.VSCode","title":"README.md - daytrace - Visual Studio Code"}
```

| event_type | 含义 | 版本 |
| --- | --- | --- |
| `initial_window` | 脚本启动时获取当前窗口 | v0.0.1 |
| `window_activated` | 活跃窗口变化 | v0.0.1 |
| `title_changed` | 活跃窗口标题变化 | v0.0.1 |
| `idle_started` | 达到输入空闲阈值 | v0.0.2 |
| `idle_ended` | 恢复输入 | v0.0.2 |
| `screen_locked` | 屏幕锁定 | v0.0.3 |
| `screen_unlocked` | 屏幕解锁 | v0.0.3 |
| `system_suspended` | 睡眠准备通知 | v0.0.3 |
| `system_resumed` | 睡眠流程返回通知 | v0.0.3 |

非窗口事件 `app`、`title` 均为空字符串，而非缺失或 null；后续应保持兼容或提供明确迁移。窗口事件时间戳由 KWin 生成，空闲/生命周期事件时间戳由 Python 在接收通知或核对结果时生成。它们均为 UTC，但不保证不同数据源的事件到达顺序与实际发生顺序完全相同。

默认原始数据文件：`${XDG_STATE_HOME:-$HOME/.local/state}/daytrace/events.jsonl`。`--output` 可指定其他路径。新文件权限 `0600`，已有文件须为当前用户拥有的普通文件，组和其他用户无权限。JSONL 便于前期验证与离线重放；尚未引入 SQLite。

## 5. 已完成的工作及证据

### 5.1 PoC：核心技术可行性

- 用户在 KDE Plasma 6.8.3 Wayland 通过 `plasma-interactiveconsole --kwin` 运行窗口监听脚本，初始化约 6ms。
- 真实日志捕获 Chrome、VS Code、Konsole、Plasma Shell 等应用；活跃窗口切换及标题变化均成功。
- 早期 PoC 曾将标题打印到 journal，正式实现已改为 D-Bus 传输并避免记录原始标题。若旧临时脚本仍存在，应清理；不能宣称历史日志从未包含标题。

### 5.2 v0.0.1：窗口活动采集与 D-Bus

**自动化测试（Codex 已报告）**：19 项 Python 测试（启用私有 D-Bus），3 项 JavaScript 测试全部通过；虚拟 KWin 端到端通过，后台改名过滤、重复加载拒绝、卸载停止增长符合预期。

**真实桌面（已确认）**：

- Python Collector 启动成功；首次 KWin 加载 ID 为 `0`，重复加载返回 `-1`，执行 run 后可采集。
- 三类窗口事件均实际写入 JSONL；Chrome 标签切换、VS Code 文件标题切换、Konsole 标题变化成功。
- 使用合成 HTML 标题 `DAYTRACE_BACKGROUND_PROBE` 测试：该标记只出现在 `window_activated`，未出现 `title_changed`。
- `unloadScript` 返回 `true`，`isScriptLoaded` 返回 `false`；文件行数稳定为 42。
- 用户 journal 和当前用户可读 journal 查询该合成标题，均为 `-- No entries --`（仅证明该测试标记未出现在所查日志中）。
- SIGTERM 正常退出，D-Bus `NameHasOwner` 返回 `b false`。
- 用户明确回复 v0.0.1 封版已完成。

### 5.3 v0.0.2：输入空闲检测

**自动化测试（Codex 已报告）**：默认 36 项通过、3 项联调跳过；启用联调 39 项全部通过；JS 3 项通过。虚拟 KWin 完整采集、断线降级、30 秒自动重连和 SIGTERM 退出已通过。v0.0.1 回归基线 19+3 通过。

**真实桌面（已确认）**：10 秒阈值启动，出现 `DayTrace idle detection ready: input idle (v2).`，共 11 条事件（窗口 7、空闲 4）。

| UTC 时间（2026-12-05） | 事件 |
| --- | --- |
| 07:14:41.502Z | idle_started |
| 07:14:54.225Z | idle_ended |
| 07:15:04.501Z | idle_started |
| 07:15:14.345Z | idle_ended |

- 两轮已检测空闲时长分别为 12.723s、9.844s，累计 22.567s；阈值前时间未回推。
- 无重复空闲转换；KWin 脚本卸载成功，Collector Ctrl+C 后返回终端。
- Codex v0.0.3 报告已在 v0.0.2 原标签重跑测试，因此 v0.0.2 标签在当时已存在。

### 5.4 v0.0.3：锁屏、睡眠与恢复

**自动化测试（Codex 已报告）**：默认 44 项通过、10 项私有总线联调跳过；启用联调 54 项全部通过；JS 3 项通过。私有双总线联调覆盖启动已锁屏、重复通知、唤醒仍锁屏、迟到查询、服务换主、接口缺失、认证中断、重连和退出。真实桌面只读订阅、接口签名和状态查询正常。`git diff --check`、文档本地链接检查通过。包版本已更新为 0.0.3，无新增依赖。

**真实桌面（已确认）**：用户完成核心操作验收，共 8 条生命周期事件，所有 `app` 和 `title` 为空字符串。

| UTC 时间（2026-12-05） | 事件 |
| --- | --- |
| 08:12:38.557Z | screen_locked |
| 08:12:55.021Z | screen_unlocked |
| 08:13:13.288Z | screen_locked |
| 08:13:25.746Z | screen_unlocked |
| 08:14:56.744Z | system_suspended |
| 08:14:56.746Z | screen_locked |
| 08:15:26.520Z | system_resumed |
| 08:15:34.591Z | screen_unlocked |

- 锁屏 3 条、解锁 3 条、睡眠准备与返回各 1 条，配对正确；本轮未发现重复事件。
- 前两次锁屏分别为 16.464s 和 12.458s。
- 睡眠准备与返回通知间隔 29.776s（不是精确硬件睡眠时长）；睡眠准备与第三次锁屏相隔 2ms。
- 返回后 8.071s 才解锁，证明本轮睡眠恢复未被误认为解锁。
- Ctrl+C 退出，D-Bus `NameHasOwner` 返回 `b false`。
- 启动时已经锁屏的真实桌面复测、真实断线/重连、长期运行稳定性仍未完成；不应把自动化通过写成上述实机测试已通过。

## 6. 当前项目状态与常用命令

### 6.1 状态

| 事项 | 状态 |
| --- | --- |
| v0.0.1 | 实机通过，用户确认封版 |
| v0.0.2 | 实机通过，Codex 报告原标签存在 |
| v0.0.3 | 核心实机验收通过；最后的文档更新与 Git Commit/Tag 尚未收到完成确认 |
| v0.0.4 | 下一阶段，未开始编码/验收 |
| Git 远程及推送 | 未核实，不擅自推送 |
| 完整源码审查 | 本会话尚未直接审查全部源码 |
| 真实活动数据 | 本地 JSONL；此前验收使用临时目录，不应提交 |

### 6.2 新会话开始时检查（在项目根目录）

```bash
cd ~/projects/daytrace
git status --short
git log -5 --oneline --decorate
git tag --list 'v0.0.*'
```

若 v0.0.3 尚未封版，先让 Codex 根据第 5.4 节更新 README、ROADMAP、TEST_PLAN 等状态文档，保留限制并执行 `git diff --check`，不提前实现 v0.0.4。然后检查暂存文件，人工提交与打标签：

```bash
git status
git add .
git diff --cached --stat
git diff --cached --name-only
# 确认没有 .venv、缓存、真实活动数据、测试临时文件及无关改动后执行：
git commit -m "feat: implement session lifecycle monitoring"
git tag -a v0.0.3 -m "Screen lock and system sleep monitoring validated"
git log --oneline --decorate
```

若已完成则跳过，不重复创建标签或覆盖历史。实际操作前核对当前改动；`git add .` 不应盲目将下一版本或无关用户修改一起提交。

### 6.3 启动、查看与卸载（Bash 示例）

默认 shell 为 fish，请先输入 `bash`（小写），在同一个 Bash 会话中保留临时目录变量。

```bash
cd ~/projects/daytrace
uv sync --locked
test_dir=$(mktemp -d)
echo "$test_dir"
uv run --locked daytrace --idle-timeout 10 --output "$test_dir/events.jsonl"
```

预期就绪信息（顺序可能不同）：

```text
DayTrace is listening on the session bus.
DayTrace idle detection ready: input idle (v2).
DayTrace screen monitor ready.
DayTrace sleep monitor ready.
```

需要采集窗口事件时，在同一桌面会话的另一个终端中进入 Bash 和项目目录：

```bash
cd ~/projects/daytrace
script_id=$(qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.loadScript "$PWD/kwin/daytrace.js" daytrace)
echo "$script_id"
if [[ "$script_id" =~ ^[0-9]+$ ]]; then
    qdbus6 org.kde.KWin "/Scripting/Script${script_id}" org.kde.kwin.Script.run
fi
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded daytrace
```

`loadScript` 与 `run` 是不同操作。`-1` 表示加载失败（在已验证的重复加载场景为拒绝重复）；不要覆盖有效 ID 后继续使用错误路径。脚本名固定为 `daytrace`。

测试完成先卸载窗口脚本，再在 Collector 终端 Ctrl+C：

```bash
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.unloadScript daytrace
qdbus6 org.kde.KWin /Scripting org.kde.kwin.Scripting.isScriptLoaded daytrace
```

第二条预期 `false`。回到保留 `$test_dir` 的原 Bash 终端查看数据：

```bash
cat "$test_dir/events.jsonl"
grep -E 'idle_started|idle_ended|screen_locked|screen_unlocked|system_suspended|system_resumed' "$test_dir/events.jsonl"
busctl --user call org.freedesktop.DBus /org/freedesktop/DBus org.freedesktop.DBus NameHasOwner s org.daytrace.Collector
```

服务退出后最后一条预期 `b false`。`tail -f` 可用于实时查看；Ctrl+C 停止前台 tail 不等于停止另一个后台 Collector。

自动化测试基线：

```bash
uv sync --locked
uv run --locked pytest
DAYTRACE_DBUS_TEST=1 uv run --locked pytest
node tests/kwin.test.cjs
git diff --check
```

以实际 README/TEST_PLAN 与当前源码为准。测试时使用合成标题，避免暴露真实活动数据。

## 7. 尚未解决的问题

### 7.1 v0.0.4 必须正视的数据完整性缺口

这是当前最重要的技术债务，不是简单的时间戳相减能够解决。

| 缺口 | 对活动统计的影响 |
| --- | --- |
| Collector 启动/停止、重启边界未通过九种业务事件完整表达 | 不能把上次停止到下次启动之间算作持续使用 |
| 初始锁屏/睡眠基线只在内存中，未写入业务事件 | 仅凭事件文件不能确定启动时是否锁屏或处于睡眠流程 |
| 空闲监控初始、断线、恢复状态缺乏持久化边界 | 不能从没有 idle 事件推断始终活跃；断线前的空闲不能无限延续 |
| 生命周期监控服务断开/换主及重订阅可能缺少持久化标记 | 缺失期间不能假装已解锁或正常活动 |
| KWin 脚本加载/卸载、无焦点、发送失败的可观察性不足 | 上一次窗口可能已经失效，不能无限沿用应用/标题 |
| 没有可靠的最后观测边界与崩溃边界 | 最后一条事件后持续时间不可凭当前时间自动补齐 |
| 事件异步传输、时钟调整、跨来源先后顺序 | 可能出现同时间戳、迟到或乱序；不可盲目全局排序或丢弃 |
| 默认 JSONL 可能追加多个运行周期 | 需要运行身份或其他可靠边界，不能跨运行直接配对 |

现有历史 JSONL 的缺失信息无法凭算法还原。新增记录可通过完善采集契约改善，但旧数据必须采用保守解释并明确 `UNKNOWN` 或数据质量限制。

### 7.2 其他未解决问题

- KWin 异步发送与 Collector 离线期间可能丢失事件；没有可靠补发机制。
- 被动休眠监听不保证硬件睡眠成功，也不保证睡眠前已持久化；睡眠通知间隔不能称为精确睡眠时间。
- 多 seat 支持尚未实现，v1/v2 语义不同，需要记录或展示其局限。
- 正式后台常驻、自动重启、暂停/恢复采集、长期 CPU/内存/磁盘消耗与稳定性尚未验证。
- JSONL 文件长期增长、存储保留期限、删除/导出、敏感标题过滤策略尚未设计完整。
- 无浏览器 URL、完整文件路径、具体终端命令等深度采集能力；不是当前版本目标。
- SQLite 数据库设计、API、前端、AI 日报未实现。
- 技术知识库延后；架构文档是否已创建需核对。

## 8. 下一步开发计划

### 8.1 v0.0.4：Event Processing & Activity Session Builder

**目标**：把原始事件转换为可重放、可验证、无重叠、可统计的活动区间。先解决数据契约与核心算法，再考虑数据库和前端。本节为建议设计，实施前由 Codex 阅读源码、输出简短实施计划并明确取舍。

#### A. 先完善可观测边界（不能只靠九种旧事件推断）

- 核查当前事件验证、写入逻辑、初始化状态、异常处理及 KWin 采集边界。
- 设计最小兼容的记录扩展：考虑 Collector 运行 ID、开始/正常停止、各数据源初始快照、失联/恢复、焦点未知、脚本生命周期及观测截止时间等。
- 具体字段、新记录类型、版本化 JSONL 或独立元数据记录/文件尚未确定。优先选择最简单、可可靠重放的设计，并写 ADR；保留旧四字段业务事件和 D-Bus `RecordEvent(ssss)->b` 兼容性。
- 基线是某时刻观察到的状态，不是历史状态转换，不应伪造锁屏/解锁或空闲开始/结束事件。
- 识别没有可观测边界的异常退出、静默丢失等仍存在的限制。若确实需要心跳/检查点，先说明它解决的可观察性问题和开销，不要改为高频轮询。
- 跨运行、断线和数据缺失区间不能自动推断为活跃或空闲。旧格式的导入需要显式说明可推断程度，不伪造信息。

#### B. 独立状态与优先级

建议分别维护窗口、输入空闲、锁屏、睡眠流程各维度状态，并记录各自是否已知/可信。有效状态的初步优先级如下：

```text
SUSPENDED > LOCKED > IDLE > ACTIVE
UNKNOWN 为数据不足或状态无法确定的独立分类/质量信息。
```

| 状态 | 初步判定原则 |
| --- | --- |
| SUSPENDED | 睡眠准备到睡眠流程返回通知区间；命名不代表精确硬件睡眠 |
| LOCKED | 已知屏幕锁定，且能够排除更高优先级的睡眠状态 |
| IDLE | 已知输入空闲，且能够排除睡眠、锁屏 |
| ACTIVE | 已知有效前台窗口，已知非空闲、未锁屏、非睡眠；仅代表可归属前台时长 |
| UNKNOWN | 缺少必要基线、数据源失联、焦点未知或无法可靠判定 |

未知信息的传播规则应按数据维度明确定义：如果未知的高优先级状态可能改变最终分类，就不能盲目落入较低状态；已知的最高优先级状态则可能足以决定分类。数据质量与互斥统计类别可分别表达。

唤醒、解锁、空闲恢复并不自动证明窗口仍有效。应根据可用快照重新核对窗口/输入状态，无法确认时标记未知，而不是随意恢复旧应用。

#### C. 区间构建与统计契约

- 建议输出半开区间 `[start, end)`，采用整数毫秒或其他明确的时间精度，避免浮点累计误差。
- 区间包含起止时间、持续时长、分类状态；仅在有可靠归属时包含 app/title。来源、运行标识、未知原因等字段具体待定。
- 不同状态的统计区间互斥；任何时刻最多归入一个统计类别。不得重复累计锁屏、休眠和空闲重叠部分。
- 保证区间非负、无重叠；在定义好的观测范围内，分类时长（含未知）总和等于覆盖时长。
- 相同有效状态和归属的相邻区间可以合并，前提是不会掩盖数据质量、运行边界或用户可见标题变化。
- 同一时间戳多事件采用确定性的批处理/排序约定；原始追加顺序和事件发生时间不同，不能假定所有源存在完美全序。
- 对重复、乱序、迟到、非法 JSONL、未知事件类型、时钟回拨/跳变制定明确策略。不能通过简单丢弃相同类型事件来消除正常重复访问。
- 最后一段只在有可靠观测截止时刻时关闭；不自动延伸至分析执行时刻。
- 每日分组需考虑本地时区及跨日切分，是否本版本实现可根据范围评估；内部仍使用 UTC。
- 空闲时间采用通知阈值到恢复的语义，不擅自回推 300 秒；未来若调整应独立决策，说明影响。
- 先实现可离线重放/测试的纯 Python 核心；可以提供最小 CLI 或合成示例用于验收，具体 CLI 命名和输出格式待定。不引入 SQLite、FastAPI、React、AI。

#### D. 测试与验收建议

- 原有 54 项 Python（启用私有联调）+ 3 项 JS 全部回归通过；不要假设新增测试数量。
- 合成数据测试：正常窗口切换、标题变化、空闲/锁屏/睡眠重叠、唤醒仍锁屏、未知状态、重复信号、同一时间戳、跨运行、断线重连、无焦点、异常退出、最后开放区间、旧 JSONL 兼容及异常记录。
- 使用第 5.4 节的生命周期记录作为回归样例：睡眠流程与第三次锁屏仅差 2ms，睡眠返回后锁屏仍持续 8.071s。对已知覆盖范围进行非重叠计算；该样例没有完整窗口与空闲基线，不能据此宣称有完整活跃时长。
- 校验总时长守恒、无重叠、可重复重放、无负时长，不把缺失数据当作活跃。
- 使用合成完整事件流给出期望区间和聚合统计，再由用户核对真实样例。严禁将模拟测试冒充真实测试。
- 更新 README、ROADMAP、PRD、TECH_STACK、TEST_PLAN 和 ADR；将包版本与 `uv.lock` 对齐 0.0.4；最终用户验收后人工提交和 Tag。

### 8.2 总体版本路线图

| 版本 | 开发目标 | 交接状态 |
| --- | --- | --- |
| PoC | KWin 技术验证 | 完成 |
| v0.0.1 | 窗口活动采集与 D-Bus | 实机通过，已封版 |
| v0.0.2 | 输入空闲检测 | 实机通过，标签已报告存在 |
| v0.0.3 | 锁屏、睡眠准备与返回检测 | 核心实机通过，封版状态待核对 |
| v0.0.4 | 事件处理、数据边界、活动区间构建 | 下一阶段 |
| v0.0.5 | SQLite 持久化 | 规划 |
| v0.1.0 | 完整后台采集服务（常驻、自动启动等） | 规划 |
| v0.2.0 | FastAPI 本地后端 | 规划 |
| v0.3.0 | React 可视化界面 | 规划 |
| v0.4.0 | 本地 AI 日报 | 规划 |
| v1.0.0 | 首个正式可用产品 | 规划 |

版本划分为当前开发路线，可在确有技术理由并与用户明确沟通后调整；不要一次性让 Codex 实现整个路线图。

## 9. 新会话需要遵守的规则

1. **分工**：ChatGPT 负责产品需求、架构、技术取舍、Codex Prompt、代码审查建议和验收；Codex 在本地仓库实施、编写测试和更新文档；用户负责实机操作、最终验收和 Git 封版。
2. **承接进度**：已验收事项不重复从头测试。先核对 v0.0.3 Git 状态，然后进入 v0.0.4，不重新开展立项、技术栈讨论或竞品分析。
3. **以仓库为准**：让 Codex 首先读取 `AGENTS.md`、`README.md`、`ROADMAP.md`、PRD、TECH_STACK、TEST_PLAN、ADR 和当前源代码。不能仅凭交接文档虚构函数、文件、测试结果或已经实现的行为。
4. **先设计再实现**：明确本版本目标、数据契约、边界、验收标准及范围；给 Codex 可直接执行的开发 Prompt，不让它自行扩大功能。
5. **实事求是**：区分用户实测、Codex 报告、模拟/私有联调、未验证和计划。没有运行的测试不得标为通过，未阅读的源码不得声称已经审查。
6. **逐步验收和版本管理**：保留历史回归，增加新功能测试，提供真实环境或合成重放验收命令；完成后更新文档，再由用户执行 Git Commit/Tag，不自动 push、commit、tag。
7. **隐私与本地优先**：不上传个人活动文件；不要求提供无关私密标题；不把日志、虚拟环境、缓存、真实 JSONL 或临时文件纳入 Git；AI 使用本地推理接口。
8. **操作安全**：Codex 不主动触发真实桌面的锁屏、睡眠、重启，不改系统电源配置，不要求 root。用户进行睡眠测试前保存工作；此前 KDE Wayland 出现过黑屏问题。
9. **控制范围**：目前不创建技术知识库、不开发 SQLite/FastAPI/React/AI，不引入无关依赖或复杂架构；v0.0.4 可以为区间准确性完善最小采集契约，但不提前建设完整常驻服务。
10. **教学风格**：使用中文，保留必要英文技术术语；命令给出可复制的形式、必要解释和预期输出；优先结合实际代码讲技术，不堆概念、不重复大段架构图。
11. **跨会话持久化**：重要决策、事件语义、已知限制和测试证据应沉淀到 Git 文档，不只保留在 ChatGPT 聊天中。交接文档建议放入 `docs/CONTEXT_HANDOFF.md`，是否纳入仓库由用户决定。

## 10. 可直接发送给新会话的启动指令

> 请阅读随附的 DayTrace 项目上下文交接文档，延续当前开发工作。v0.0.3 已通过真实锁屏、解锁、休眠和唤醒核心验收，Git 封版状态需要核对。若已封版，直接进入 v0.0.4 事件处理与活动区间构建；若未封版，先完成状态文档更新及人工 Git 提交/标签。请优先设计采集运行边界、状态基线、断线/恢复和 UNKNOWN 的数据契约，再设计无重叠的区间计算与测试。先给出清晰的阶段设计和可交给 Codex 的 Prompt，不提前开发数据库、前端、AI 或技术知识库。以本地真实源码为准，严格区分已确认事实、Codex 报告、待验证事项和建议设计。

