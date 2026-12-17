package org.daytrace.android

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.rememberNavController
import org.daytrace.android.data.ActivityRepository
import org.daytrace.android.presentation.home.HomeViewModel
import org.daytrace.android.presentation.navigation.AppNavHost
import org.daytrace.android.presentation.navigation.BottomNavigationBar
import java.io.File

/**
 * 主 Activity
 * 
 * 职责：
 * - Activity 生命周期管理
 * - 权限检查和申请流程
 * - Compose 根入口
 * - 导航容器
 */
class MainActivity : ComponentActivity() {
    
    companion object {
        fun hasUsageAccess(context: Context): Boolean {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
            return mode == AppOpsManager.MODE_ALLOWED
        }

        fun queryUsageEvents(context: Context, startTime: Long, endTime: Long): List<UsageCandidate> {
            val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val stream = manager.queryEvents(startTime, endTime) ?: return emptyList()
            val event = UsageEvents.Event()
            val result = mutableListOf<UsageCandidate>()
            while (stream.hasNextEvent()) {
                stream.getNextEvent(event)
                val type = eventTypeName(event.eventType) ?: continue
                val packageName = event.packageName?.takeIf(String::isNotBlank) ?: continue
                result += UsageCandidate(event.timeStamp, type, packageName, event.className.orEmpty())
            }
            return result
        }

        private fun eventTypeName(type: Int): String? = when (type) {
            UsageEvents.Event.ACTIVITY_RESUMED -> "ACTIVITY_RESUMED"
            UsageEvents.Event.ACTIVITY_PAUSED -> "ACTIVITY_PAUSED"
            UsageEvents.Event.ACTIVITY_STOPPED -> "ACTIVITY_STOPPED"
            UsageEvents.Event.KEYGUARD_SHOWN -> "KEYGUARD_SHOWN"
            UsageEvents.Event.KEYGUARD_HIDDEN -> "KEYGUARD_HIDDEN"
            UsageEvents.Event.SCREEN_INTERACTIVE -> "SCREEN_INTERACTIVE"
            UsageEvents.Event.SCREEN_NON_INTERACTIVE -> "SCREEN_NON_INTERACTIVE"
            UsageEvents.Event.USER_INTERACTION -> "USER_INTERACTION"
            else -> null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        
        setContent {
            MaterialTheme {
                val navController = rememberNavController()
                
                Scaffold(
                    bottomBar = { BottomNavigationBar(navController) }
                ) { paddingValues ->
                    AppNavHost(
                        navController = navController,
                        modifier = Modifier.padding(paddingValues)
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 刷新权限状态
        // ViewModel 会自动处理数据刷新
    }
    
    // ============ 辅助方法（供其他组件使用） ============
    
    /**
     * 启动后台采集服务
     */
    fun startCollectionService() {
        val intent = Intent(this, CollectionService::class.java).apply { 
            action = CollectionService.ACTION_START 
        }
        startForegroundService(intent)
        Toast.makeText(this, "后台采集已启动", Toast.LENGTH_SHORT).show()
    }

    /**
     * 停止后台采集服务
     */
    fun stopCollectionService() {
        val intent = Intent(this, CollectionService::class.java).apply { 
            action = CollectionService.ACTION_STOP 
        }
        startService(intent)
        Toast.makeText(this, "后台采集已停止", Toast.LENGTH_SHORT).show()
    }
    
    /**
     * 检查后台采集服务状态
     */
    fun isCollectionServiceRunning(): Boolean {
        return CollectionService.isServiceEnabled(this)
    }
    
    /**
     * 导出数据
     */
    fun exportData() {
        val jsonlFile = File(filesDir, RawUsageEventStore.FILE_NAME)
        if (!jsonlFile.exists()) {
            Toast.makeText(this, "没有数据可导出", Toast.LENGTH_SHORT).show()
            return
        }
        
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(
                this@MainActivity,
                "${packageName}.fileprovider",
                jsonlFile
            ))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "导出数据"))
    }
    
    /**
     * 清除数据
     */
    fun clearData() {
        val repository = ActivityRepository(this)
        repository.clearAllData()
        Toast.makeText(this, "数据已清除", Toast.LENGTH_SHORT).show()
    }
}
