package org.daytrace.android.presentation.reports

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.daytrace.android.DailyReport
import org.daytrace.android.ReportGenerator
import org.daytrace.android.SettingsManager
import org.daytrace.android.data.ActivityRepository
import org.daytrace.android.data.AppContainer
import org.daytrace.android.presentation.ReportsUiState
import java.text.SimpleDateFormat
import java.util.*

class ReportsViewModel(application: Application) : AndroidViewModel(application) {
    
    private val repository: ActivityRepository = AppContainer.getRepository(application)
    
    private val _uiState = MutableStateFlow(ReportsUiState())
    val uiState: StateFlow<ReportsUiState> = _uiState.asStateFlow()
    
    init {
        loadData()
    }
    
    fun loadData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            
            try {
                val summary = withContext(Dispatchers.IO) {
                    repository.getSummary()
                }
                
                val statsText = buildStatsText(summary)
                
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    statsText = statsText,
                    errorMessage = null
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    errorMessage = "加载数据失败: ${e.message}"
                )
            }
        }
    }
    
    fun generateDailyReport() {
        val app = getApplication<Application>()
        val settings = SettingsManager.getSettings(app)
        
        if (settings.apiKey.isBlank()) {
            Toast.makeText(app, "请先在设置中配置 API Key", Toast.LENGTH_LONG).show()
            return
        }
        
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isGenerating = true)
            
            try {
                val summary = withContext(Dispatchers.IO) {
                    repository.getSummary()
                }
                
                val statsText = buildStatsText(summary)
                val report = ReportGenerator.generateReportWithText(app, statsText)
                
                _uiState.value = _uiState.value.copy(
                    isGenerating = false,
                    reportText = report.summary,
                    suggestions = report.suggestions
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isGenerating = false,
                    errorMessage = "生成报告失败: ${e.message}"
                )
                Toast.makeText(app, "生成失败: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
    
    private fun buildStatsText(summary: org.daytrace.android.AndroidActivitySummary): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        val date = sdf.format(Date())
        
        return """
            |日期: $date
            |
            |统计概览:
            |- 总事件数: ${summary.totalEvents}
            |- 活跃时间: ${ActivityRepository.formatDuration(summary.activeMs)}
            |- 空闲时间: ${ActivityRepository.formatDuration(summary.idleMs)}
            |- 锁屏时间: ${ActivityRepository.formatDuration(summary.lockedMs)}
            |- 数据质量: ${(summary.highConfidenceRatio * 100).toInt()}%
            |
            |应用使用排行:
            |${summary.applications.take(10).joinToString("\n") { 
                "- ${it.packageName.substringAfterLast(".")}: ${ActivityRepository.formatDuration(it.durationMs)}" 
            }}
        """.trimMargin()
    }
    
    fun refresh() {
        loadData()
    }
}
