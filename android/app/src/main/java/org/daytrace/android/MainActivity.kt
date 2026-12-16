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
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.daytrace.android.TimelineCalculator
import org.daytrace.android.TimelineChart

class MainActivity : ComponentActivity() {
    private val eventStore by lazy { RawUsageEventStore(filesDir) }
    private var hasUsageAccess by mutableStateOf(false)
    private var rows by mutableStateOf<List<StoredUsageRow>>(emptyList())
    private var serviceRunning by mutableStateOf(false)
    private var syncing by mutableStateOf(false)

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
                    MainScreen()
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

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text("DayTrace", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("记录你的数字生活", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                }
            }

            item {
                if (stats.totalEvents > 0) {
                    StatsCard(stats = stats)
                    
                    // 时间线
                    val timeline = remember(rows) { TimelineCalculator.calculateSegments(rows) }
                    if (timeline.isNotEmpty()) {
                        TimelineChart(segments = timeline)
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
                Text("${app.eventCount} 次", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            }
        }
    }

    private fun refreshPermission() { hasUsageAccess = hasUsageAccess(this) }

    private fun loadStoredCount() {
        lifecycleScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) { eventStore.snapshot(200) }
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
            } catch (_: Exception) { } finally { syncing = false }
        }
    }

    private fun startCollectionService() {
        val intent = Intent(this, CollectionService::class.java).apply { action = CollectionService.ACTION_START }
        startForegroundService(intent)
        serviceRunning = true
    }

    private fun stopCollectionService() {
        val intent = Intent(this, CollectionService::class.java).apply { action = CollectionService.ACTION_STOP }
        startService(intent)
        serviceRunning = false
    }
}
