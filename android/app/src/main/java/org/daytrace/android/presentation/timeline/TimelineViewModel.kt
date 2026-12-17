package org.daytrace.android.presentation.timeline

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.daytrace.android.data.ActivityRepository
import org.daytrace.android.data.AppContainer
import org.daytrace.android.presentation.TimelineUiState

class TimelineViewModel(application: Application) : AndroidViewModel(application) {
    
    // 使用共享的 Repository 实例
    private val repository: ActivityRepository = AppContainer.getRepository(application)
    
    private val _uiState = MutableStateFlow(TimelineUiState())
    val uiState: StateFlow<TimelineUiState> = _uiState.asStateFlow()
    
    init {
        loadData()
    }
    
    fun loadData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            
            try {
                val sessions = repository.getTimelineSessions()
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    sessions = sessions,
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
    
    fun refresh() {
        loadData()
    }
    
    fun selectDate(timestamp: Long) {
        _uiState.value = _uiState.value.copy(selectedDate = timestamp)
        loadData()
    }
}
