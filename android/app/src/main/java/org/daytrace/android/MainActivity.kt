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
        // 使用新的数据处理管道
        val summary = remember(rows) { AndroidDataPipeline.processRows(rows) }
        val sessions = remember { derivedStateOf { summary.sessions } }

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
                    
                    if (summary.totalEvents > 0) {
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
                if (summary.totalEvents > 0) {
                    // 使用新处理器的统计
                    NewStatsCard(summary = summary)
                    
                    // 时间线
                    if (sessions.value.isNotEmpty()) {
                        SessionTimelineCard(sessions = sessions.value.take(10))
                    }
                    
                    // 数据质量指示
                    QualityIndicator(summary = summary)
                    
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

            if (summary.applications.isNotEmpty()) {
                item {
                    Text("应用使用详情", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                items(summary.applications.take(10)) { app -> 
                    NewAppUsageItem(app = app) 
                }
            }
        }
    }

    @Composable
    private fun NewStatsCard(summary: AndroidActivitySummary) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("今日统计", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                
                // 第一行：事件和覆盖时间
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    StatItem(label = "事件", value = summary.totalEvents.toString())
                    StatItem(label = "覆盖", value = formatDuration(summary.coverageMs))
                }
                
                // 第二行：状态分布
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    StatItem(label = "活跃", value = formatDuration(summary.activeMs), color = Color(0xFF4CAF50))
                    StatItem(label = "空闲", value = formatDuration(summary.idleMs), color = Color(0xFFFFC107))
                    StatItem(label = "锁屏", value = formatDuration(summary.lockedMs), color = Color(0xFF9E9E9E))
                }
                
                // 第三行：未知时间
                if (summary.unknownMs > 0) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        StatItem(label = "未知", value = formatDuration(summary.unknownMs), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    @Composable
    private fun SessionTimelineCard(sessions: List<AndroidActivitySession>) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("活动时间线", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                
                // 时间条
                val totalDuration = sessions.sumOf { it.durationMs }.toFloat()
                if (totalDuration > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))
                    ) {
                        sessions.forEach { session ->
                            val weight = (session.durationMs / totalDuration).coerceIn(0.01f, 1f)
                            val color = when (session.state) {
                                ActivityState.ACTIVE -> Color(0xFF4CAF50)
                                ActivityState.IDLE -> Color(0xFFFFC107)
                                ActivityState.LOCKED -> Color(0xFF9E9E9E)
                                ActivityState.UNKNOWN -> Color(0xFFBDBDBD)
                            }
                            Box(
                                modifier = Modifier
                                    .weight(weight)
                                    .fillMaxHeight()
                                    .background(color, RoundedCornerShape(4.dp))
                            )
                        }
                    }
                    
                    // 图例
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        LegendItem(color = Color(0xFF4CAF50), label = "活跃")
                        LegendItem(color = Color(0xFFFFC107), label = "空闲")
                        LegendItem(color = Color(0xFF9E9E9E), label = "锁屏")
                        LegendItem(color = Color(0xFFBDBDBD), label = "未知")
                    }
                }
                
                // 详情
                sessions.take(5).forEach { session ->
                    SessionItem(session = session)
                }
            }
        }
    }

    @Composable
    private fun SessionItem(session: AndroidActivitySession) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val color = when (session.state) {
                    ActivityState.ACTIVE -> Color(0xFF4CAF50)
                    ActivityState.IDLE -> Color(0xFFFFC107)
                    ActivityState.LOCKED -> Color(0xFF9E9E9E)
                    ActivityState.UNKNOWN -> Color(0xFFBDBDBD)
                }
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .background(color, RoundedCornerShape(2.dp))
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    when (session.state) {
                        ActivityState.ACTIVE -> "活跃"
                        ActivityState.IDLE -> "空闲"
                        ActivityState.LOCKED -> "锁屏"
                        ActivityState.UNKNOWN -> "未知"
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                session.packageName?.let {
                    Text(" · ${it.substringAfterLast(".")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(formatDuration(session.durationMs), style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun QualityIndicator(summary: AndroidActivitySummary) {
        val qualityText = when {
            summary.highConfidenceRatio > 0.8 -> "数据质量: 高"
            summary.highConfidenceRatio > 0.5 -> "数据质量: 中"
            else -> "数据质量: 低"
        }
        val qualityColor = when {
            summary.highConfidenceRatio > 0.8 -> Color(0xFF4CAF50)
            summary.highConfidenceRatio > 0.5 -> Color(0xFFFFC107)
            else -> Color(0xFFF44336)
        }
        
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Row(
                modifier = Modifier.padding(12.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(qualityText, style = MaterialTheme.typography.bodyMedium)
                Text("${(summary.highConfidenceRatio * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = qualityColor)
            }
        }
    }

    @Composable
    private fun LegendItem(color: Color, label: String) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(12.dp).background(color, RoundedCornerShape(2.dp)))
            Spacer(modifier = Modifier.width(4.dp))
            Text(label, style = MaterialTheme.typography.bodySmall)
        }
    }

    @Composable
    private fun NewAppUsageItem(app: AndroidAppUsage) {
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Row(modifier = Modifier.padding(12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(app.packageName.substringAfterLast("."), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(formatDuration(app.durationMs), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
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
    private fun StatItem(label: String, value: String, color: Color = MaterialTheme.colorScheme.onPrimaryContainer) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = color)
            Text(label, style = MaterialTheme.typography.bodySmall, color = color)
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
        val summary = AndroidDataPipeline.processRows(rows)
        generatingReport = true
        lifecycleScope.launch {
            try {
                val statsText = AndroidDataPipeline.generateStatsText(summary)
                dailyReport = ReportGenerator.generateReportWithText(this@MainActivity, statsText)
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
    
    private fun formatDuration(ms: Long): String {
        val seconds = ms / 1000
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        
        return when {
            hours > 0 -> "${hours}小时${minutes}分钟"
            minutes > 0 -> "${minutes}分钟${secs}秒"
            secs > 0 -> "${secs}秒"
            else -> "<1秒"
        }
    }
}
