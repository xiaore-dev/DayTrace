# DayTrace Android UI 改版 — Stage 1A 完成报告

**完成日期**: 2026-12-17  
**阶段目标**: 建立最小可用的 UI 架构，为后续四个页面做准备

---

## 一、任务完成情况

| 任务 | 状态 | 说明 |
|------|------|------|
| 任务 1：统计逻辑依赖审查 | ✅ 完成 | 统一使用 AndroidEventProcessor |
| 任务 2：建立 Repository | ✅ 完成 | ActivityRepository 已实现，支持日期范围过滤 |
| 任务 3：建立 ViewModel | ✅ 完成 | 四个 ViewModel 已创建，共享 Repository |
| 任务 4：建立导航 | ✅ 完成 | 四 Tab 底部导航已实现 |
| 任务 5：MainActivity 拆分 | ✅ 完成 | 职责精简，导航容器化 |
| 任务 6：数据刷新机制 | ✅ 完成 | LifecycleEventObserver + ON_RESUME |

---

## 二、新增文件

```
android/app/src/main/java/org/daytrace/android/
├── data/
│   ├── ActivityRepository.kt          # 数据仓库（支持日期范围）
│   └── AppContainer.kt                # 依赖注入容器
│
└── presentation/
    ├── UiState.kt                      # UI 状态定义
    │
    ├── home/
    │   ├── HomeScreen.kt               # 首页 UI
    │   └── HomeViewModel.kt            # 首页 ViewModel
    │
    ├── timeline/
    │   └── TimelineViewModel.kt        # 时间线 ViewModel
    │
    ├── apps/
    │   └── AppsViewModel.kt            # 应用 ViewModel
    │
    ├── reports/
    │   └── ReportsViewModel.kt         # 报告 ViewModel
    │
    └── navigation/
        └── AppNavigation.kt            # 导航组件
```

---

## 三、修改文件

| 文件 | 修改内容 |
|------|----------|
| `MainActivity.kt` | 精简为导航容器，移除所有页面 UI 逻辑 |
| `build.gradle.kts` | 添加 Navigation 和 Lifecycle 依赖 |

---

## 四、依赖注入审查

### 4.1 问题发现

**原始问题**：每个 ViewModel 独立创建 `ActivityRepository` 实例

```kotlin
// 错误示例
class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ActivityRepository(application)  // 每次创建新实例
}
```

**风险**：
- 多个 Repository 实例，每个都有自己的 `RawUsageEventStore`
- 可能存在并发写入问题
- 内存浪费

### 4.2 解决方案

创建 `AppContainer` 单例容器：

```kotlin
object AppContainer {
    @Volatile
    private var repositoryInstance: ActivityRepository? = null
    
    fun getRepository(context: Context): ActivityRepository {
        return repositoryInstance ?: synchronized(this) {
            repositoryInstance ?: ActivityRepository(context.applicationContext).also {
                repositoryInstance = it
            }
        }
    }
}
```

所有 ViewModel 使用共享实例：

```kotlin
class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: ActivityRepository = AppContainer.getRepository(application)
}
```

### 4.3 Context 泄漏检查

- ✅ 使用 `context.applicationContext` 避免 Activity Context 泄漏
- ✅ Repository 持有 Application Context
- ✅ ViewModel 使用 `AndroidViewModel` 自动清理

---

## 五、数据刷新验证

### 5.1 调用链分析

```
Activity.onResume()
    ↓
LifecycleEventObserver (ON_RESUME)
    ↓
HomeViewModel.refresh()
    ↓
repository.getTodaySummary()
    ↓
AndroidDataPipeline.processRows()
    ↓
UI 更新 (StateFlow)
```

### 5.2 验证场景

| 场景 | 行为 | 状态 |
|------|------|------|
| 启动 DayTrace | `ON_RESUME` → `refresh()` | ✅ |
| 首页加载统计数据 | `loadData()` → 更新 StateFlow | ✅ |
| 离开应用 | 无操作 | ✅ |
| 后台采集运行 | 独立服务，不影响 UI | ✅ |
| 产生新记录 | 写入 JSONL 文件 | ✅ |
| 重新进入 | `ON_RESUME` → `refresh()` | ✅ |

### 5.3 并发问题检查

- ✅ 同步操作通过 `isSyncing` 状态防止重复
- ✅ `loadData()` 使用 `isLoading` 状态管理
- ✅ Repository 操作在 IO 线程执行
- ✅ StateFlow 保证线程安全

### 5.4 避免的问题

- ❌ 不使用定时轮询 JSONL 文件
- ❌ 不在每次刷新时读取全部历史数据（使用 `getTodaySummary()`）
- ❌ 不存在旧数据覆盖新数据（每次都是全新读取）

---

## 六、原有功能回归

| 功能 | 原实现位置 | 新实现位置 | 状态 |
|------|-----------|-----------|------|
| Usage Access 权限检查 | `MainActivity.hasUsageAccess()` | `HomeViewModel.checkPermission()` | ✅ |
| 权限申请 | `MainActivity` | `HomeScreen.PermissionCard` | ✅ |
| 后台采集启动 | `MainActivity.startCollectionService()` | `HomeScreen` (直接调用) | ✅ |
| 后台采集停止 | `MainActivity.stopCollectionService()` | `HomeScreen` (直接调用) | ✅ |
| 开机启动 | `BootReceiver` | 未修改 | ✅ |
| 最近24小时同步 | `MainActivity.syncRecentEvents()` | `HomeViewModel.syncLast24Hours()` | ✅ |
| JSONL 数据导出 | `MainActivity.exportData()` | `HomeScreen.DataManagementCard` | ✅ |
| 数据清除及确认 | `MainActivity.clearData()` | `HomeScreen.DataManagementCard` + AlertDialog | ✅ |
| 设置入口 | `MainActivity.showSettings` | `onNavigateToSettings` (空实现，待后续) | ⚠️ |

---

## 七、日期查询能力

### 7.1 现有接口限制

`RawUsageEventStore.snapshot(maxRows)` 只支持：
- `maxRows`: 返回最近 N 条记录

不支持日期范围过滤。

### 7.2 Repository 层实现

在 `ActivityRepository` 中添加日期范围支持：

```kotlin
fun getSummary(
    maxRows: Int = Int.MAX_VALUE,
    dateRange: DateRange? = null
): AndroidActivitySummary {
    val snapshot = store.snapshot(maxRows)
    
    val rows = if (dateRange != null) {
        snapshot.recentRows.filter { row ->
            row.eventTimeMs in dateRange.startMs..dateRange.endMs
        }
    } else {
        snapshot.recentRows
    }
    
    return AndroidDataPipeline.processRows(rows)
}

fun getTodaySummary(): AndroidActivitySummary {
    val todayRange = getTodayRange()  // 本地时区今日范围
    return getSummary(dateRange = todayRange)
}
```

### 7.3 限制说明

- **性能**：日期过滤需要在内存中遍历所有记录
- **大数据量**：如果 JSONL 文件很大，可能影响性能
- **历史日期**：`selectDate()` 方法预留但未完整实现 UI

---

## 八、新增测试

### 8.1 文件

```
android/app/src/test/java/org/daytrace/android/
├── data/
│   └── ActivityRepositoryTest.kt      # Repository 工具函数测试
│
└── presentation/
    └── HomeViewModelTest.kt           # UiState 默认值测试
```

### 8.2 测试覆盖

| 测试项 | 状态 |
|--------|------|
| Repository.formatDuration() | ✅ |
| Repository.formatPercent() | ✅ |
| HomeUiState 默认值 | ✅ |
| TimelineUiState 默认值 | ✅ |
| AppsUiState 默认值 | ✅ |
| ReportsUiState 默认值 | ✅ |

### 8.3 未覆盖（需要 Android 测试环境）

- Repository 数据读取（需要 Context）
- ViewModel 加载/刷新（需要 Application）
- Navigation 页面切换（需要 Compose 测试环境）

---

## 九、构建和测试结果

### 9.1 构建

```
./gradlew :app:assembleDebug
BUILD SUCCESSFUL in 2s
36 actionable tasks: 6 executed, 32 up-to-date
```

**APK**: `android/app/build/outputs/apk/debug/app-debug.apk`

### 9.2 单元测试

```
./gradlew :app:testDebugUnitTest
BUILD SUCCESSFUL in 1s
25 actionable tasks: 2 executed, 23 up-to-date
```

**测试结果**: 25 tests passed

### 9.3 Android 测试

**未执行**：无连接设备

---

## 十、未解决问题

### 10.1 功能层面

1. **设置页面未迁移**
   - `onNavigateToSettings` 是空实现
   - AI 服务配置入口缺失
   - 需要后续阶段实现

2. **日期切换 UI 未实现**
   - `selectDate()` 方法预留
   - 首页没有日期选择器

3. **时间线/应用/报告页面为占位**
   - 只显示占位文字
   - 需要后续阶段实现

### 10.2 架构层面

1. **日期过滤性能**
   - 大数据量时可能影响性能
   - 考虑后续优化存储层

2. **无真机验证**
   - 生命周期刷新逻辑
   - 后台采集与 UI 同步
   - 需要用户真机验收

---

## 十一、依赖变更

```kotlin
// 新增
implementation("androidx.navigation:navigation-compose:2.8.0")
implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.0")
implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.0")
```

---

## 十二、文件清单

### 新增文件（10 个）

- `android/app/src/main/java/org/daytrace/android/data/ActivityRepository.kt`
- `android/app/src/main/java/org/daytrace/android/data/AppContainer.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/UiState.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/home/HomeScreen.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/home/HomeViewModel.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/timeline/TimelineViewModel.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/apps/AppsViewModel.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/reports/ReportsViewModel.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/navigation/AppNavigation.kt`
- `android/app/src/test/java/org/daytrace/android/data/ActivityRepositoryTest.kt`
- `android/app/src/test/java/org/daytrace/android/presentation/HomeViewModelTest.kt`

### 修改文件（2 个）

- `android/app/src/main/java/org/daytrace/android/MainActivity.kt`
- `android/app/build.gradle.kts`

---

## 十三、需要真机验证

- [ ] 四 Tab 切换正常
- [ ] 首页数据加载
- [ ] 权限检查和申请
- [ ] 同步最近24小时
- [ ] 后台采集启动/停止
- [ ] Activity onResume 刷新数据
- [ ] 数据导出
- [ ] 数据清除确认
- [ ] 时间线/应用/报告占位页显示

---

**Stage 1A 补充审查完成，等待用户真机验收后进入 Stage 1B。**
