# DayTrace Android UI 改版审查报告

**审查日期**: 2026-12-17  
**审查范围**: Android 项目结构、现有 UI、数据流、架构  
**目标**: 为 UI 改版提供实施基础

---

## 一、Git 状态

```
分支: main
状态: 干净（无未提交更改）
远程: origin/main
```

**结论**: 可以安全开始开发，无需担心未提交更改冲突。

---

## 二、项目结构

### 2.1 源码目录

```
android/app/src/main/java/org/daytrace/
├── android/                          # Android 特定代码
│   ├── MainActivity.kt               # 主 Activity（含所有 UI）
│   ├── AndroidEventProcessor.kt      # 事件处理器（核心统计）
│   ├── AndroidDataPipeline.kt        # 数据管道
│   ├── RawUsageEventStore.kt         # JSONL 存储
│   ├── ActivityStats.kt              # 统计计算（旧）
│   ├── TimelineView.kt               # 时间线组件
│   ├── DailyReport.kt                # 日报生成
│   ├── SettingsManager.kt            # 设置管理
│   ├── CollectionService.kt          # 后台采集服务
│   ├── BootReceiver.kt               # 开机启动
│   ├── EventDatabase.kt              # SQLite 定义（未使用）
│   ├── LocalTimestampFormatter.kt    # 时间格式化
│   └── UsageObservationNormalizer.kt # 事件标准化
│
└── core/                             # 跨平台核心逻辑
    ├── DayTraceRecordParser.kt       # 记录解析
    ├── ReplayEngine.kt               # 回放引擎
    ├── SessionBuilder.kt             # 区间构建
    ├── StatisticsEngine.kt           # 统计引擎
    ├── UnifiedStateModel.kt          # 统一状态模型
    └── WallElapsedClockBridge.kt     # 时钟桥接
```

### 2.2 测试目录

```
android/app/src/test/java/org/daytrace/
├── android/
│   └── LocalTimestampFormatterTest.kt
└── core/
    ├── UnifiedStateClassifierTest.kt
    └── WallElapsedClockBridgeTest.kt

android/app/src/androidTest/java/org/daytrace/
├── android/
│   ├── AndroidEventProcessorTest.kt
│   ├── MainActivityTest.kt
│   ├── RawUsageEventStoreTest.kt
│   └── UsageObservationNormalizerTest.kt
└── core/
    ├── DayTraceRecordParserTest.kt
    └── ReplayEngineTest.kt
```

---

## 三、现有 UI 分析

### 3.1 MainActivity.kt（唯一页面）

**文件大小**: 31,517 字节（约 700+ 行）

**问题**:
1. 所有 UI 逻辑集中在一个文件
2. 没有页面分层，没有导航
3. 使用 `showSettings` 布尔切换主界面/设置
4. 大量操作按钮占据首页主要区域
5. 统计卡片布局不合理，数字可能换行

**现有 Composable**:
- `MainScreen()` - 主界面
- `SettingsScreen()` - 设置界面
- `StatusCard()` - 状态卡片
- `NewStatsCard()` - 统计卡片
- `SessionTimelineCard()` - 时间线卡片
- `QualityIndicator()` - 质量指示
- `NewAppUsageItem()` - 应用使用项
- `LegendItem()` - 图例项
- `SessionItem()` - 会话项
- `StatItem()` - 统计项

### 3.2 状态管理

**方式**: ComponentActivity + mutableStateOf

```kotlin
private var hasUsageAccess by mutableStateOf(false)
private var rows by mutableStateOf<List<StoredUsageRow>>(emptyList())
private var serviceRunning by mutableStateOf(false)
private var syncing by mutableStateOf(false)
private var generatingReport by mutableStateOf(false)
private var dailyReport by mutableStateOf<DailyReport?>(null)
private var showSettings by mutableStateOf(false)
```

**问题**:
- 没有 ViewModel 层
- 状态分散在 Activity 中
- 无法响应后台采集数据更新
- `onResume()` 不刷新数据（已知缺陷）

### 3.3 导航

**方式**: 无框架，用布尔状态切换

```kotlin
if (showSettings) {
    SettingsScreen(onBack = { showSettings = false })
} else {
    MainScreen()
}
```

**问题**:
- 无法支持多级导航
- 无返回栈
- 无法支持底部 Tab 导航

---

## 四、数据处理分析

### 4.1 数据流

```
UsageStatsManager.queryEvents()
        ↓
    UsageCandidate
        ↓
RawUsageEventStore.recordSync() → JSONL 文件
        ↓
RawUsageEventStore.snapshot() → StoredUsageRow
        ↓
AndroidDataPipeline.processRows()
        ↓
AndroidEventProcessor.process()
        ↓
AndroidActivitySummary
        ↓
UI 显示
```

### 4.2 已实现的数据模型

**AndroidEventProcessor.kt**（推荐使用）:
- `AndroidStandardEvent` - 标准化事件
- `ActivityState` - 活动状态枚举（ACTIVE, IDLE, LOCKED, UNKNOWN）
- `StateTransition` - 状态转换
- `AndroidActivitySession` - 活动区间
- `AndroidActivitySummary` - 统计汇总
- `AndroidAppUsage` - 应用使用统计

**ActivityStats.kt**（旧实现）:
- `ActivityStats` - 统计结果
- `AppUsage` - 应用使用
- `ActivityStatsCalculator` - 计算器

**结论**: 存在两套统计逻辑，建议统一使用 `AndroidEventProcessor`。

### 4.3 数据质量

**问题**:
1. `onResume()` 不调用 `loadStoredCount()`，后台采集数据不刷新
2. 没有 Flow/LiveData，无法观察数据变化
3. 每次都重新计算，没有缓存

---

## 五、技术栈现状

### 5.1 已引入

| 技术 | 状态 | 版本 |
|------|------|------|
| Kotlin | ✅ | - |
| Jetpack Compose | ✅ | BOM 2026.09.00 |
| Material 3 | ✅ | 随 Compose BOM |
| Coroutines | ✅ | 用于异步 |
| Material Icons Extended | ✅ | - |

### 5.2 未引入

| 技术 | PRD 要求 | 当前状态 |
|------|----------|----------|
| ViewModel | 要求 | ❌ 未使用 |
| Repository | 要求 | ❌ 未使用 |
| Hilt | 可选 | ❌ 未使用 |
| DataStore | 要求 | ❌ 未使用（用 SharedPreferences） |
| Room | 可选 | ❌ 定义了但未使用 |
| Flow | 要求 | ❌ 未使用 |
| Navigation | 必须 | ❌ 未使用 |
| 图表库 | 可选 | ❌ 未使用 |

### 5.3 build.gradle.kts 依赖

```kotlin
implementation(platform("androidx.compose:compose-bom:2026.09.00"))
implementation("androidx.activity:activity-compose:1.13.0")
implementation("androidx.compose.material3:material3")
implementation("androidx.compose.foundation:foundation")
implementation("androidx.compose.ui:ui")
implementation("androidx.compose.material:material-icons-extended")
```

---

## 六、需要新增的页面

| 页面 | 状态 | 说明 |
|------|------|------|
| 今日（首页） | 需重构 | 现有 MainActivity 需大幅改造 |
| 时间线 | 需重构 | TimelineView.kt 有基础，需独立页面 |
| 应用 | 需新增 | 无独立应用页面 |
| 报告 | 需新增 | 无报告页面，DailyReport 只在首页显示 |
| 设置 | 需重构 | 现有设置需要扩展 |

---

## 七、可复用的组件和逻辑

### 7.1 完全可复用

| 文件 | 说明 |
|------|------|
| `AndroidEventProcessor.kt` | 核心统计逻辑，保持不变 |
| `AndroidDataPipeline.kt` | 数据管道，保持不变 |
| `RawUsageEventStore.kt` | JSONL 存储，保持不变 |
| `CollectionService.kt` | 后台采集，保持不变 |
| `BootReceiver.kt` | 开机启动，保持不变 |
| `SettingsManager.kt` | 设置管理（可能需要扩展） |
| `DailyReport.kt` | 日报生成，保持不变 |
| `core/` 目录下所有文件 | 跨平台逻辑，保持不变 |

### 7.2 需要重构

| 文件 | 说明 |
|------|------|
| `MainActivity.kt` | 需要拆分为多个页面和组件 |
| `ActivityStats.kt` | 可能废弃（与 AndroidEventProcessor 重复） |
| `TimelineView.kt` | 需要整合到新时间线页面 |

### 7.3 需要新增

- Navigation 组件
- ViewModel 层
- Repository 层
- 底部 Tab 导航
- 24 小时活动图表组件
- 应用图标加载组件
- 空状态、加载状态组件
- 图表组件（可能）

---

## 八、潜在风险

### 8.1 高风险

1. **两套统计逻辑并存**
   - `ActivityStatsCalculator` 和 `AndroidEventProcessor`
   - 可能导致数据不一致
   - 建议：统一使用 `AndroidEventProcessor`

2. **无架构基础**
   - 没有 ViewModel/Repository
   - 重构需要引入完整架构
   - 风险：改动量大

3. **`onResume()` 不刷新数据**
   - 后台采集数据不会自动显示
   - 用户可能认为数据丢失
   - 需要修复

### 8.2 中风险

1. **无导航框架**
   - 需要从零搭建
   - 可能影响现有返回逻辑

2. **无图表库**
   - 24 小时活动图需要实现
   - 评估 Canvas vs 第三方库

3. **应用图标加载**
   - 需要用 PackageManager 获取图标
   - 需要处理异步加载

### 8.3 低风险

1. **设置存储**
   - 当前用 SharedPreferences
   - 可以继续使用或迁移到 DataStore

2. **测试覆盖**
   - 现有测试需要适配新架构
   - 不影响核心功能

---

## 九、建议实施方案

### 9.1 架构改造

```
presentation/
├── MainActivity.kt          # 只作为容器
├── navigation/
│   └── AppNavigation.kt     # 导航图
├── home/
│   ├── HomeScreen.kt        # 今日页面
│   └── HomeViewModel.kt     # 今日 ViewModel
├── timeline/
│   ├── TimelineScreen.kt    # 时间线页面
│   └── TimelineViewModel.kt
├── apps/
│   ├── AppsScreen.kt        # 应用页面
│   └── AppsViewModel.kt
├── reports/
│   ├── ReportsScreen.kt     # 报告页面
│   └── ReportsViewModel.kt
├── settings/
│   └── SettingsScreen.kt    # 设置页面
└── components/              # 共享组件
    ├── StatCard.kt
    ├── ActivityChart.kt
    ├── AppUsageRow.kt
    ├── StatusIndicator.kt
    ├── EmptyState.kt
    └── LoadingState.kt

data/
├── repository/
│   └── ActivityRepository.kt # 数据仓库
└── model/                    # 现有数据模型
```

### 9.2 数据层改造

1. **创建 Repository**
   ```kotlin
   class ActivityRepository(context: Context) {
       private val store = RawUsageEventStore(context.filesDir)
       
       fun getEventsFlow(): Flow<List<StoredUsageRow>>
       fun snapshot(): List<StoredUsageRow>
       suspend fun sync24Hours(): SyncOutcome
   }
   ```

2. **修复 onResume 问题**
   - 在 Repository 中使用 Flow
   - ViewModel 观察 Flow
   - UI 自动更新

### 9.3 分阶段实施建议

| 阶段 | 内容 | 风险 |
|------|------|------|
| Stage 1 | 引入 Navigation + ViewModel + Repository | 中 |
| Stage 2 | 首页重构（底部 Tab + 今日页面） | 高 |
| Stage 3 | 时间线页面 | 低 |
| Stage 4 | 应用页面 | 低 |
| Stage 5 | 报告和设置 | 低 |
| Stage 6 | 测试和验收 | 中 |

### 9.4 数据接口建议

保持现有 `AndroidEventProcessor` 和 `AndroidDataPipeline`，在 Repository 层封装：

```kotlin
class ActivityRepository(private val context: Context) {
    private val store = RawUsageEventStore(context.filesDir)
    
    fun getSummary(): AndroidActivitySummary {
        val snapshot = store.snapshot(Int.MAX_VALUE)
        return AndroidDataPipeline.processRows(snapshot.recentRows)
    }
    
    fun getSummaryFlow(): Flow<AndroidActivitySummary> = callbackFlow {
        // 定时轮询或监听文件变化
    }
}
```

---

## 十、需要用户确认的问题

1. **统计逻辑统一**：是否废弃 `ActivityStatsCalculator`，统一使用 `AndroidEventProcessor`？

2. **图表库选择**：24 小时活动图使用 Canvas 自定义还是引入第三方库？

3. **DayTrace 自身是否参与排行**：PRD 提到需要根据产品定义处理。

4. **是否需要迁移到 DataStore**：当前 SharedPreferences 可用，是否迁移？

5. **Hilt 依赖注入**：是否引入？PRD 写「以现有实现为准」，当前无。

---

## 十一、总结

| 维度 | 现状 | 改版需求 |
|------|------|----------|
| 页面结构 | 单 Activity | 四 Tab 导航 |
| 状态管理 | mutableStateOf | ViewModel + StateFlow |
| 数据层 | 无 Repository | Repository 封装 |
| 导航 | 无 | Navigation Compose |
| UI 组件 | 混合在 Activity 中 | 独立组件化 |
| 图表 | 无 | 24 小时活动图 |

**核心原则**：
- 保护 `AndroidEventProcessor`、`AndroidDataPipeline`、`RawUsageEventStore`
- 不修改事件结构和统计逻辑
- 在 UI 层进行架构升级

**预估工作量**：中高（需要完整架构改造）

---

**审查完成，等待用户确认后开始 Stage 1。**
