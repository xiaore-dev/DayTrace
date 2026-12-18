package org.daytrace.android.presentation.timeline

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.daytrace.android.AndroidActivitySession
import org.daytrace.android.AndroidActivitySummary
import org.daytrace.android.ActivityState
import org.daytrace.android.data.ActivityRepository
import org.daytrace.android.data.AppContainer
import org.daytrace.android.presentation.TimelineUiState

class TimelineViewModel(application: Application) : AndroidViewModel(application) {
    
    private val repository: ActivityRepository = AppContainer.getRepository(application)
    
    private val _uiState = MutableStateFlow(TimelineUiState())
    val uiState: StateFlow<TimelineUiState> = _uiState.asStateFlow()
    
    // 保存完整数据用于筛选
    private var allSessions: List<AndroidActivitySession> = emptyList()
    private var summary: AndroidActivitySummary? = null
    
    init {
        loadData()
    }
    
    fun loadData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            
            try {
                summary = repository.getTodaySummary()
                allSessions = summary?.sessions ?: emptyList()
                
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    sessions = filterSessions(allSessions, _uiState.value.filter),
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
    
    fun setFilter(filter: String) {
        _uiState.value = _uiState.value.copy(
            filter = filter,
            sessions = filterSessions(allSessions, filter)
        )
    }
    
    private fun filterSessions(sessions: List<AndroidActivitySession>, filter: String): List<AndroidActivitySession> {
        return when (filter) {
            "active" -> sessions.filter { it.state == ActivityState.ACTIVE }
            "idle" -> sessions.filter { it.state == ActivityState.IDLE }
            "locked" -> sessions.filter { it.state == ActivityState.LOCKED }
            else -> sessions
        }
    }
    
    fun getSummary(): AndroidActivitySummary? = summary
    
    fun refresh() {
        loadData()
    }
    
    fun selectDate(timestamp: Long) {
        _uiState.value = _uiState.value.copy(selectedDate = timestamp)
        loadData()
    }
}
