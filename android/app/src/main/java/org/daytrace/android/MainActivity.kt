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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    private val eventStore by lazy { RawUsageEventStore(filesDir) }
    private var hasUsageAccess by mutableStateOf(false)
    private var rows by mutableStateOf<List<StoredUsageRow>>(emptyList())
    private var serviceRunning by mutableStateOf(false)
    private var syncing by mutableStateOf(false)
    private var generatingReport by mutableStateOf(false)
    private var dailyReport by mutableStateOf<DailyReport?>(null)
    private var showSettings by mutableStateOf(false)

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
        refreshPermission()
        loadStoredCount()
        refreshServiceStatus()

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (showSettings) {
                        SettingsScreen(onBack = { showSettings = false })
                    } else {
                        MainScreen()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermission()
        refreshServiceStatus()
    }

    @Composable
    private fun MainScreen() {
        val stats = remember(rows) { ActivityStatsCalculator.calculate(rows) }
        val timeline = remember(rows) { TimelineCalculator.calculateSegments(rows) }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("DayTrace", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text("记录你的数字生活", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "设置"
                        )
                    }
                }
            }

            item {
                StatusCard(
                    title = "权限状态",
                    isGranted = hasUsageAccess,
                    grantedText = "已授权",
                    notGrantedText = "未授权"
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!hasUsageAccess) {
                        Button(onClick = { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, modifier = Modifier.fillMaxWidth()) {
                            Text("授权访问使用记录")
                        }
                    }
                    Button(onClick = ::syncRecentEvents, enabled = hasUsageAccess && !syncing, modifier = Modifier.fillMaxWidth()) {
                        Text(if (syncing) "同步中..." else "同步最近24小时")
                    }
                    Button(
                        onClick = { if (serviceRunning) stopCollectionService() else startCollectionService() },
                        enabled = hasUsageAccess && !syncing,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (serviceRunning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Text(if (serviceRunning) "停止后台采集" else "开启后台采集")
                    }
                    
                    if (stats.totalEvents > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = ::generateReport,
                                enabled = !generatingReport,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                            ) {
                                Text(if (generatingReport) "生成中..." else "AI日报")
                            }
                            Button(
                                onClick = ::exportData,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.tertiary)
                            ) {
                                Text("导出")
                            }
                        }
                        Button(
                            onClick = ::clearData,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                        ) {
                            Text("清除数据", color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            }

            item {
                if (stats.totalEvents > 0) {
                    StatsCard(stats = stats)
                    if (timeline.isNotEmpty()) {
                        TimelineChart(segments = timeline)
                    }
                    val report = dailyReport
                    if (report != null) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
                        ) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("AI 日报", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(report.summary, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                } else {
                    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Box(modifier = Modifier.padding(32.dp).fillMaxWidth()) {
                            Text("点击「同步」开始记录活动", modifier = Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (stats.topApps.isNotEmpty()) {
                item {
                    Text("应用使用详情", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                items(stats.topApps.take(10)) { app -> AppUsageItem(app = app) }
            }
        }
    }

    @Composable
    private fun SettingsScreen(onBack: () -> Unit) {
        val settings = remember { SettingsManager.getSettings(this@MainActivity) }
        var apiUrl by remember { mutableStateOf(settings.apiBaseUrl) }
        var apiKey by remember { mutableStateOf(settings.apiKey) }
        var apiModel by remember { mutableStateOf(settings.apiModel) }
        var collectionInterval by remember { mutableStateOf((settings.collectionIntervalMs / 1000).toString()) }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                    Text("设置", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("AI 服务配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        
                        OutlinedTextField(
                            value = apiUrl,
                            onValueChange = { apiUrl = it },
                            label = { Text("API 地址") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            supportingText = { Text("例如: https://api.openai.com/v1") }
                        )
                        
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("API Key") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            supportingText = { Text("你的 API 密钥") }
                        )
                        
                        OutlinedTextField(
                            value = apiModel,
                            onValueChange = { apiModel = it },
                            label = { Text("模型名称") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            supportingText = { Text("例如: gpt-4o-mini, gpt-4o, deepseek-chat") }
                        )
                        
                        Button(
                            onClick = {
                                SettingsManager.saveApiConfig(this@MainActivity, apiUrl, apiKey, apiModel)
                                Toast.makeText(this@MainActivity, "已保存", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("保存 AI 配置")
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("采集配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        
                        OutlinedTextField(
                            value = collectionInterval,
                            onValueChange = { collectionInterval = it.filter { c -> c.isDigit() } },
                            label = { Text("采集间隔（秒）") },
                            modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true
                        )
                        
                        Button(
                            onClick = {
                                val intervalSec = collectionInterval.toLongOrNull() ?: 60
                                SettingsManager.saveCollectionInterval(this@MainActivity, intervalSec * 1000)
                                Toast.makeText(this@MainActivity, "已保存", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("保存采集配置")
                        }
                    }
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("关于", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("DayTrace v0.0.4", style = MaterialTheme.typography.bodyMedium)
                        Text("本地优先的数字生活轨迹工具", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("支持 OpenAI 兼容的云端 API", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    @Composable
    private fun StatusCard(title: String, isGranted: Boolean, grantedText: String, notGrantedText: String) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = if (isGranted) Color(0xFFE8F5E9) else Color(0xFFFFEBEE))
        ) {
            Row(modifier = Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(if (isGranted) grantedText else notGrantedText, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold, color = if (isGranted) Color(0xFF2E7D32) else Color(0xFFC62828))
            }
        }
    }

    @Composable
    private fun StatsCard(stats: ActivityStats) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("今日统计", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    StatItem(label = "事件", value = stats.totalEvents.toString())
                    StatItem(label = "活跃", value = ActivityStatsCalculator.formatDuration(stats.activeTimeMs))
                }
                if (stats.idleTimeMs > 0 || stats.lockedTimeMs > 0) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        if (stats.idleTimeMs > 0) StatItem(label = "空闲", value = ActivityStatsCalculator.formatDuration(stats.idleTimeMs))
                        if (stats.lockedTimeMs > 0) StatItem(label = "锁屏", value = ActivityStatsCalculator.formatDuration(stats.lockedTimeMs))
                    }
                }
            }
        }
    }

    @Composable
    private fun StatItem(label: String, value: String) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }

    @Composable
    private fun AppUsageItem(app: AppUsage) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(modifier = Modifier.padding(12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(app.packageName.substringAfterLast("."), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(ActivityStatsCalculator.formatDuration(app.durationMs), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            }
        }
    }

    private fun refreshPermission() { hasUsageAccess = hasUsageAccess(this) }

    private fun loadStoredCount() {
        lifecycleScope.launch {
            try {
                val settings = SettingsManager.getSettings(this@MainActivity)
                val snapshot = withContext(Dispatchers.IO) { eventStore.snapshot(settings.maxEventsDisplay) }
                rows = snapshot.recentRows
            } catch (_: Exception) { }
        }
    }

    private fun refreshServiceStatus() { serviceRunning = CollectionService.isServiceEnabled(this) }

    private fun syncRecentEvents() {
        syncing = true
        lifecycleScope.launch {
            try {
                val endTime = System.currentTimeMillis()
                val startTime = endTime - 24 * 60 * 60 * 1000
                val candidates = queryUsageEvents(this@MainActivity, startTime, endTime)
                withContext(Dispatchers.IO) {
                    eventStore.recordSync(true, startTime, endTime, System.currentTimeMillis(), SystemClock.elapsedRealtime(), "read_success", candidates)
                }
                loadStoredCount()
                Toast.makeText(this@MainActivity, "已同步 ${candidates.size} 条事件", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "同步失败: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally { syncing = false }
        }
    }

    private fun startCollectionService() {
        val intent = Intent(this, CollectionService::class.java).apply { action = CollectionService.ACTION_START }
        startForegroundService(intent)
        serviceRunning = true
        Toast.makeText(this, "后台采集已启动", Toast.LENGTH_SHORT).show()
    }

    private fun stopCollectionService() {
        val intent = Intent(this, CollectionService::class.java).apply { action = CollectionService.ACTION_STOP }
        startService(intent)
        serviceRunning = false
        Toast.makeText(this, "后台采集已停止", Toast.LENGTH_SHORT).show()
    }

    private fun generateReport() {
        val stats = ActivityStatsCalculator.calculate(rows)
        generatingReport = true
        lifecycleScope.launch {
            try {
                dailyReport = ReportGenerator.generateReport(this@MainActivity, stats)
                Toast.makeText(this@MainActivity, "日报已生成", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "生成报告失败: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                generatingReport = false
            }
        }
    }

    private fun exportData() {
        lifecycleScope.launch {
            try {
                val jsonlFile = File(filesDir, RawUsageEventStore.FILE_NAME)
                if (!jsonlFile.exists()) {
                    Toast.makeText(this@MainActivity, "没有数据可导出", Toast.LENGTH_SHORT).show()
                    return@launch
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
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "导出失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun clearData() {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val jsonlFile = File(filesDir, RawUsageEventStore.FILE_NAME)
                    if (jsonlFile.exists()) {
                        jsonlFile.delete()
                    }
                }
                rows = emptyList()
                dailyReport = null
                Toast.makeText(this@MainActivity, "数据已清除", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@MainActivity, "清除失败: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
