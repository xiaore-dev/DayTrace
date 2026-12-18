package org.daytrace.android.presentation.home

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
import org.daytrace.android.MainActivity
import org.daytrace.android.data.ActivityRepository
import org.daytrace.android.data.AppContainer
import org.daytrace.android.presentation.HomeUiState

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    
    private val repository: ActivityRepository = AppContainer.getRepository(application)
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()
    
    init {
        checkPermission()
        loadData()
    }
    
    fun checkPermission() {
        _uiState.value = _uiState.value.copy(
            hasPermission = MainActivity.hasUsageAccess(getApplication())
        )
    }
    
    fun loadData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true)
            try {
                val summary = repository.getTodaySummary()
                _uiState.value = _uiState.value.copy(isLoading = false, summary = summary)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(isLoading = false)
                Toast.makeText(getApplication(), "加载失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }
    
    fun refresh() {
        checkPermission()
        loadData()
    }
    
    fun syncLast24Hours() {
        val app = getApplication<Application>()
        
        // 立即显示 Toast 确认按钮被点击
        Toast.makeText(app, "开始同步...", Toast.LENGTH_SHORT).show()
        
        if (!_uiState.value.hasPermission) {
            Toast.makeText(app, "没有权限", Toast.LENGTH_SHORT).show()
            return
        }
        
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSyncing = true)
            
            try {
                // 在 IO 线程执行同步
                val result = withContext(Dispatchers.IO) {
                    repository.syncLast24Hours()
                }
                
                val summary = withContext(Dispatchers.IO) {
                    repository.getSummary()
                }
                
                _uiState.value = _uiState.value.copy(
                    isSyncing = false,
                    summary = summary
                )
                
                // 显示结果
                Toast.makeText(
                    app,
                    "同步完成: ${result.newlyStoredEvents} 条事件, 共 ${result.returnedEvents} 条",
                    Toast.LENGTH_LONG
                ).show()
                
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(isSyncing = false)
                Toast.makeText(
                    app,
                    "同步出错: ${e.javaClass.simpleName}: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }
    
    fun clearSyncMessage() {
        // 不再需要
    }
    
    fun selectDate(timestamp: Long) {
        _uiState.value = _uiState.value.copy(selectedDate = timestamp)
        loadData()
    }
    
    fun formatDuration(ms: Long): String = ActivityRepository.formatDuration(ms)
    fun formatPercent(n: Long, d: Long): String = ActivityRepository.formatPercent(n, d)
}
