# 用 Wayland 空闲通知记录输入状态转换

v0.0.2 采用 `ext-idle-notify-v1`。窗口焦点和标题都可能在没有输入时变化，无法单独用于判断输入空闲。Wayland 合成器可以直接为 seat 提供达到阈值和恢复活动两种通知。客户端只订阅这两个事件，无需读取具体按键、鼠标坐标或设备文件。

## 选择依据

- 官方 XML 将超时定义为通知对象创建后计算的最短无活动时间，单位为毫秒。版本 2 增加了只看输入并忽略 idle inhibitor 的 `get_input_idle_notification`。版本 1 的 `get_idle_notification` 受 inhibitor 约束，合成器还可以将其他活动计入判断。[上游协议定义](https://gitlab.freedesktop.org/wayland/wayland-protocols/-/blob/main/staging/ext-idle-notify/ext-idle-notify-v1.xml) · [XML 镜像](https://raw.githubusercontent.com/wayland-mirror/wayland-protocols/main/staging/ext-idle-notify/ext-idle-notify-v1.xml)
- 在 Arch Linux、KDE Plasma 6.8.3、KWin 6.8.3 的真实 Wayland 会话中，`wayland-info` 显示 `ext_idle_notifier_v1` 版本 2 和一个版本 11 的 `wl_seat`。部署时以当前连接的注册表为准。
- 验证前项目虚拟环境中没有 PyWayland，系统也没有 `wayland-protocols` XML 包。在临时 uv 环境实际安装 PyWayland 0.4.19，其发行包可以导入 `ExtIdleNotifierV1`，接口版本为 2，客户端代理具有 `get_input_idle_notification`。项目将该依赖交给 uv 锁定。此环境可直接使用随包提供的扩展绑定，无需本地生成协议代码。[PyWayland 发行包](https://pypi.org/project/pywayland/0.4.19/)
- 独立探针在上述会话创建了 10 秒阈值的版本 2 订阅，并完成 Wayland 往返确认。20 秒观察期内未收到转换通知。将探针阈值改为 1 秒后，在订阅后约 2.27 秒收到 `idled`，约 2.86 秒收到 `resumed`。探针仅记录通知名称和相对时间。真实桌面上使用 10 秒阈值验证 Collector 写入 JSONL 的步骤见[测试计划](../TEST_PLAN.md)。

## 记录与恢复

每次连接选择第一个公布的 seat，只为它建立一个通知对象。订阅建立时按协议初始化为活跃，开始等待阈值，不写初始事件。一项新的观察无法还原订阅前的输入历史。空闲和恢复各写一条转换事件，同一状态内重复收到通知时跳过写入。时间戳是收到通知时的 UTC 时间，包含协议派发及进程调度的延迟。

两类事件沿用 JSONL 的四个字段，应用和标题留空。窗口脚本和 D-Bus 窗口接口沿用 v0.0.1 的传输约定。Wayland 断开或选定的全局对象失效时，检测状态回到未知并定时尝试重新订阅。重新连接后重新计时，发生故障的空闲区间可能只有一端记录。仅凭事件无法还原服务中断期间的时长。

v0.0.2 已在公布版本 2 的真实 Plasma 桌面通过 10 秒阈值验收。版本 1 的结果受媒体播放等应用设置的空闲抑制影响，多个 seat 的活动也不做合并。检测描述所选 seat 的状态，无法证明人是否在场，或判断锁屏与休眠。长期运行稳定性仍待验证。见[验收记录](../TEST_PLAN.md)。
