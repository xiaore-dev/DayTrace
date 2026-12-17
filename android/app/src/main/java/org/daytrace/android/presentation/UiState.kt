package org.daytrace.android.presentation

import org.daytrace.android.AndroidActivitySummary
import org.daytrace.android.AndroidAppUsage
import org.daytrace.android.AndroidActivitySession

/**
 * 页面加载状态
 */
sealed interface LoadState {
    data object Loading : LoadState
    data class Success<T>(val data: T) : LoadState
    data class Error(val message: String) : LoadState
}

/**
 * 首页 UI 状态
 */
data class HomeUiState(
    val isLoading: Boolean = true,
    val summary: AndroidActivitySummary? = null,
    val errorMessage: String? = null,
    val isSyncing: Boolean = false,
    val syncMessage: String? = null,
    val hasPermission: Boolean = false,
    val selectedDate: Long = System.currentTimeMillis(),
) {
    val hasData: Boolean get() = summary != null && summary.totalEvents > 0
    val coverageMs: Long get() = summary?.coverageMs ?: 0L
    val activeMs: Long get() = summary?.activeMs ?: 0L
    val idleMs: Long get() = summary?.idleMs ?: 0L
    val lockedMs: Long get() = summary?.lockedMs ?: 0L
    val unknownMs: Long get() = summary?.unknownMs ?: 0L
    val applications: List<AndroidAppUsage> get() = summary?.applications ?: emptyList()
    val sessions: List<AndroidActivitySession> get() = summary?.sessions ?: emptyList()
    val highConfidenceRatio: Double get() = summary?.highConfidenceRatio ?: 0.0
}

/**
 * 时间线 UI 状态
 */
data class TimelineUiState(
    val isLoading: Boolean = true,
    val sessions: List<AndroidActivitySession> = emptyList(),
    val errorMessage: String? = null,
    val selectedDate: Long = System.currentTimeMillis(),
)

/**
 * 应用页面 UI 状态
 */
data class AppsUiState(
    val isLoading: Boolean = true,
    val applications: List<AndroidAppUsage> = emptyList(),
    val errorMessage: String? = null,
    val selectedDate: Long = System.currentTimeMillis(),
)

/**
 * 报告页面 UI 状态
 */
data class ReportsUiState(
    val isLoading: Boolean = true,
    val reportText: String? = null,
    val errorMessage: String? = null,
    val isGenerating: Boolean = false,
    val statsText: String? = null,
    val suggestions: List<String> = emptyList(),
)
