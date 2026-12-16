# DayTrace Android · 本地 UsageEvents 原型

这是 Android 能力验证原型，使用 Kotlin + Jetpack Compose。应用查询 `UsageEvents`，把返回的白名单原始事件写入应用私有文件，并提供统计、时间线、AI 日报等功能。

## 功能特性

### 核心功能
- **手动同步**：点击"同步最近24小时"查询并保存事件
- **后台采集**：启动前台服务，按设定间隔自动采集事件
- **开机自启**：设备重启后自动启动后台采集服务
- **数据持久化**：事件保存到本地 JSONL 文件

### 统计分析
- **今日统计**：显示事件数、活跃时间、空闲时间、锁屏时间
- **时间线可视化**：图形化展示活动状态变化
- **应用排行**：按使用时长排序的应用列表

### AI 日报
- 支持本地 Ollama 大模型生成每日报告
- 可配置服务地址和模型名称
- 生成工作总结和改进建议

### 设置功能
- **AI 服务配置**：设置 Ollama 地址和模型
- **采集间隔配置**：设置后台采集频率

## 权限要求

- `PACKAGE_USAGE_STATS`：读取应用使用统计
- `FOREGROUND_SERVICE`：后台采集服务
- `RECEIVE_BOOT_COMPLETED`：开机自启动
- `POST_NOTIFICATIONS`：显示采集通知
- `INTERNET`：AI 服务网络访问

## 构建与安装

```bash
# 设置环境变量
export JAVA_HOME=/opt/android-studio/jbr
export ANDROID_HOME=~/Android/Sdk

# 构建
cd android
./gradlew :app:assembleDebug

# APK 位置
# android/app/build/outputs/apk/debug/app-debug.apk
```

## 使用说明

1. **授权**：首次打开应用，点击"授权访问使用记录"，在系统设置中授予 Usage Access 权限
2. **同步**：点击"同步最近24小时"获取事件数据
3. **后台采集**：点击"开启后台采集"启动自动采集
4. **查看统计**：同步后在主界面查看今日统计和时间线
5. **AI 日报**：点击"AI日报"生成每日报告（需配置 Ollama 服务）
6. **设置**：点击右上角设置图标配置 AI 服务地址和采集间隔

## AI 服务配置

AI 日报功能需要本地 Ollama 服务：

1. 在电脑上运行 Ollama：`ollama serve`
2. 在手机设置中配置：
   - 真机：`http://电脑IP:11434`（例如 `http://192.168.1.100:11434`）
   - 模拟器：`http://10.0.2.2:11434`（模拟器访问主机）

## 数据存储

- 数据存储在应用私有目录：`filesDir/android-usage-events.jsonl`
- 点击"导出"可通过系统分享功能导出数据
- 点击"清除数据"可删除所有本地数据

## 事件类型

支持的事件类型：
- `ACTIVITY_RESUMED` / `ACTIVITY_PAUSED` / `ACTIVITY_STOPPED`
- `KEYGUARD_SHOWN` / `KEYGUARD_HIDDEN`
- `SCREEN_INTERACTIVE` / `SCREEN_NON_INTERACTIVE`
- `USER_INTERACTION`

## 技术栈

- Kotlin + Jetpack Compose
- Material 3 设计
- Coroutines 异步处理
- AndroidX Core
