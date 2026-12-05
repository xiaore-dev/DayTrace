# 被动监听 KDE 锁屏状态和 logind 睡眠流程

v0.0.3 沿用 `dbus-next` 和 `asyncio`。锁屏是用户会话的状态，睡眠流程是系统级状态。一次唤醒可伴随仍锁定的桌面，输入空闲也可以同时成立，因此 Collector 为三个来源分别维护状态。

## 接口选择

- **锁屏**采用会话总线上的 KScreenLocker。`GetActive()` 读取当前锁屏状态，`ActiveChanged(b)` 报告变化。logind 的会话级 `Lock` 和 `Unlock` 是向桌面发送的操作请求，接收请求的一刻无法确认桌面已经完成转换。[KScreenLocker 接口实现](https://github.com/KDE/kscreenlocker/blob/v6.8.3/interface.cpp)
- **睡眠流程**采用系统总线上的 logind。`PreparingForSleep` 适合读取初值，该属性的变化没有对应的 `PropertiesChanged` 通知。后续使用 `PrepareForSleep(b)` 信号，避免轮询漏掉短暂转换。`true` 产生 `system_suspended`，记录准备睡眠。`false` 产生 `system_resumed`，记录睡眠流程返回。两条信号都不能确定硬件实际睡眠的时长。[systemd-logind 接口文档](https://www.freedesktop.org/software/systemd/man/latest/org.freedesktop.login1.html)
- **写入**沿用 Collector 的本地 JSONL 追加路径。延迟型休眠抑制锁可让应用在睡眠前争取处理时间，但会介入系统的电源管理时序。DayTrace 被动接收通知，由系统自行决定何时睡眠。进程可能到唤醒后才处理已排队的通知，休眠前事件也没有在进入睡眠前完成落盘的保证。

在 Arch Linux、Plasma/KWin 6.8.3 上，通过只读 D-Bus 内省确认了 KScreenLocker 6.8.3 与 systemd-logind 262.2 的上述接口及签名。普通用户成功读取两项布尔状态。随后，用户在真实 Wayland 会话完成了锁屏、解锁、休眠与唤醒操作，四类事件均通过验收。见[验收记录](../TEST_PLAN.md)。

专用连接适配了锁文件中的 dbus-next 0.2.3。监控端处理认证中途的 EOF、回收写请求的异常，并在取消时关闭套接字，避免一条连接的故障阻塞其他采集任务。升级该依赖时可用私有总线的断线和资源释放用例复核这些行为。

## 观察边界

每路监控先确认服务所有者并建立订阅，首次成功查询只设定基线。此后仅记录已知状态之间的变化，唤醒后根据 KScreenLocker 核对结果独立更新锁屏状态。JSONL 时间戳表示收到通知或核对结果的时刻。核对结果不能还原屏幕在休眠期间发生变化的具体时刻。

连接丢失、服务更换所有者或接口失效时，该来源的状态回到未知。重新订阅和重启都会开始新的观察期。退出时可能有尚未配对的记录。v0.0.4 在构建区间时须将中断期间保留为未知，避免借用新订阅的首个事件去闭合旧区间。原始事件没有连接边界标记，仅凭两个相邻时间戳不能推定此间采集连续。
