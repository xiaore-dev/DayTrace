# DayTrace Android UI 改版 — Stage 1B 修复报告

**完成日期**: 2026-12-17  
**阶段目标**: 修复真机验收发现的空数据首页问题

---

## 一、问题分析

### 1.1 原始问题

从 vivo 真机截图发现：
- 首页只显示「暂无活动数据」
- 统计卡片、24 小时活动图、应用排行、数据质量模块全部隐藏
- 页面退化成单一空状态卡片

### 1.2 根本原因

```kotlin
// 错误的条件判断
if (uiState.hasData && !uiState.isLoading) {
    // 所有统计组件
}
```

此条件导致空数据时所有模块被隐藏。

---

## 二、修复方案

### 2.1 核心原则

- **所有模块始终显示**，不因数据状态隐藏
- 空数据时显示合理占位符（如 `--` 或提示文字）
- 各模块独立处理空状态，不依赖全局条件

### 2.2 修改内容

| 组件 | 修改 |
|------|------|
| `HomeScreen` | 移除 `if (uiState.hasData)` 包裹，始终渲染所有模块 |
| `SummaryGrid` | 添加 `hasData` 参数，空数据显示 `--` |
| `ActivityChart` | 添加 `hasData` 参数，空数据显示提示文字 |
| `AppUsageSection` | 添加 `hasData` 参数，空数据显示占位卡片 |
| `DataQualitySection` | 添加 `hasData` 参数，无数据时显示「暂无数据」|
| `ActionSection` | 新增组件，降低底部操作区视觉权重 |

---

## 三、视觉优化

### 3.1 空状态卡片

- 缩小高度（60-80dp）
- 简洁提示文字
- 保持模块结构完整

### 3.2 底部操作区

- 移到独立 `ActionSection` 组件
- 使用淡色背景
- 紧凑按钮布局
- Switch 高度减小

---

## 四、新增/修改文件

### 4.1 修改文件

| 文件 | 修改内容 |
|------|----------|
| `HomeScreen.kt` | 移除全局 `hasData` 条件，添加 `ActionSection` |
| `SummaryGrid.kt` | 添加 `hasData` 参数 |
| `ActivityChart.kt` | 添加 `hasData` 参数，优化空状态 |
| `AppUsageSection.kt` | 添加 `hasData` 参数 |
| `DataQualitySection.kt` | 添加 `hasData` 参数 |

### 4.2 新增文件

| 文件 | 说明 |
|------|------|
| `ActionSection.kt` | 底部操作区域（后台采集、导出、清除）|

---

## 五、构建和测试

### 5.1 构建

```
./gradlew :app:assembleDebug
BUILD SUCCESSFUL in 1s
```

**APK**: `android/app/build/outputs/apk/debug/app-debug.apk`

### 5.2 单元测试

```
./gradlew :app:testDebugUnitTest
BUILD SUCCESSFUL in 1s
```

**结果**: 25 tests passed

---

## 六、首页结构（空数据状态）

| 区域 | 空数据显示 |
|------|-----------|
| 顶部 | 正常显示（品牌、日期） |
| 统计网格 | 四个 `--` |
| 辅助统计 | 事件 `--`、覆盖 `--` |
| 活动图 | 「暂无活动数据，点击同步获取」|
| 应用排行 | 「暂无应用使用数据」|
| 数据质量 | 「暂无数据」+ 权限/采集状态 |
| 底部操作 | 后台采集开关、导出、清除 |

---

## 七、仍需真机验证

- [ ] 空数据时所有模块正常显示
- [ ] 同步后数据正确更新
- [ ] 数字不换行
- [ ] 24 小时活动图正确绘制
- [ ] 应用图标加载
- [ ] 后台采集状态准确
- [ ] 深色模式

---

## 八、文件清单

### 修改文件（5 个）

- `android/app/src/main/java/org/daytrace/android/presentation/home/HomeScreen.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/home/components/SummaryGrid.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/home/components/ActivityChart.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/home/components/AppUsageSection.kt`
- `android/app/src/main/java/org/daytrace/android/presentation/home/components/DataQualitySection.kt`

### 新增文件（1 个）

- `android/app/src/main/java/org/daytrace/android/presentation/home/components/ActionSection.kt`

---

**修复完成，等待再次真机验收。**
