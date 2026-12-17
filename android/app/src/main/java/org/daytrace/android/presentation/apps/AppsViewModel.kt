package org.daytrace.android.presentation.apps

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.daytrace.android.AndroidAppUsage
import org.daytrace.android.data.ActivityRepository
import org.daytrace.android.data.AppContainer
import org.daytrace.android.presentation.AppsUiState

class AppsViewModel(application: Application) : AndroidViewModel(application) {
    
    private val repository: ActivityRepository = AppContainer.getRepository(application)
    private val packageManager = application.packageManager
    
    private val _uiState = MutableStateFlow(AppsUiState())
    val uiState: StateFlow<AppsUiState> = _uiState.asStateFlow()
    
    // 应用图标缓存
    private val iconCache = mutableMapOf<String, Drawable>()
    
    init {
        loadData()
    }
    
    fun loadData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
            
            try {
                val applications = withContext(Dispatchers.IO) {
                    repository.getAppUsage()
                }
                
                // 预加载应用图标
                withContext(Dispatchers.IO) {
                    applications.take(20).forEach { app ->
                        if (iconCache[app.packageName] == null) {
                            try {
                                val appInfo = packageManager.getApplicationInfo(app.packageName, 0)
                                iconCache[app.packageName] = packageManager.getApplicationIcon(appInfo)
                            } catch (e: PackageManager.NameNotFoundException) {
                                // 使用默认图标
                            }
                        }
                    }
                }
                
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    applications = applications,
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
    
    fun getAppIcon(packageName: String): Drawable? {
        return iconCache[packageName] ?: run {
            try {
                val appInfo = packageManager.getApplicationInfo(packageName, 0)
                val icon = packageManager.getApplicationIcon(appInfo)
                iconCache[packageName] = icon
                icon
            } catch (e: PackageManager.NameNotFoundException) {
                null
            }
        }
    }
    
    fun getAppName(packageName: String): String {
        return try {
            val appInfo = packageManager.getApplicationInfo(packageName, 0)
            packageManager.getApplicationLabel(appInfo).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            packageName.substringAfterLast(".")
        }
    }
}
