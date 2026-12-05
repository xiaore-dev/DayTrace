# DayTrace 开发约定

- 使用 Python 3.12+ 和 uv。依赖在 `pyproject.toml` 声明，并随依赖变动更新 `uv.lock`。
- KWin 脚本负责观察窗口和发送活动事件。`src/daytrace/events.py` 负责事件校验，`src/daytrace/service.py` 负责用户会话 D-Bus 和本地文件写入。新增逻辑沿用现有模块边界和类型注解。
- 用户会话内完成采集。事件时间戳使用 UTC。标题只写入指定的本地活动文件。日志和错误响应使用固定文本，测试使用合成标题。
- v0.0.2 的输入空闲检测在 `src/daytrace/idle.py` 中订阅 Wayland 通知。D-Bus 接口继续只接收窗口事件。状态和阈值语义以 [PRD](docs/PRD.md) 为准。数据库、前端、FastAPI 和 AI 摘要属于后续阶段。
- `src/daytrace/lifecycle.py` 在用户会话总线上监听 KScreenLocker，在系统总线上被动监听 logind，两路状态独立。初始和重连快照只建立基线。自动化测试使用私有总线和模拟服务，真实锁屏、休眠与唤醒由用户手动验收。
- 修改事件名、字段、签名或采集行为时，同步更新脚本、服务、测试以及 [技术栈](docs/TECH_STACK.md) 和 [测试计划](docs/TEST_PLAN.md)。
- 提交前运行 `uv run --locked pytest`。D-Bus 联调使用 `DAYTRACE_DBUS_TEST=1 uv run --locked pytest`，用例自行创建私有总线。KWin 脚本模拟测试使用 `node tests/kwin.test.cjs`，桌面验收按测试计划执行。更新状态时注明验证环境和实际覆盖范围。
- 由用户决定 Git 提交和推送。
