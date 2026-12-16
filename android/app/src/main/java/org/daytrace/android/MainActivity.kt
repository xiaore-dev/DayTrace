package org.daytrace.android

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process
import android.content.pm.ServiceInfo
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.app.NotificationManager
import android.content.ComponentName
import android.app.admin.DevicePolicyManager
import android.app.AlarmManager
import android.os.PersistableBundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.daytrace.android.ActivityStatsCalculator

private data class QueryBatch(val status: String, val candidates: List<UsageCandidate>)

class MainActivity : ComponentActivity() {
    private val eventStore by lazy { RawUsageEventStore(filesDir) }
    private var hasUsageAccess by mutableStateOf(false)
    private var status by mutableStateOf("Usage Access has not been checked.")
    private var rows by mutableStateOf<List<StoredUsageRow>>(emptyList())
    private var storedEventCount by mutableStateOf(0)
    private var lastSync by mutableStateOf<StoredSyncSummary?>(null)
    private var recentSyncs by mutableStateOf<List<StoredSyncSummary>>(emptyList())
    private var showSyncHistory by mutableStateOf(false)
    private var syncing by mutableStateOf(false)
    private var confirmClear by mutableStateOf(false)
    private var serviceRunning by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshPermission()
        loadStoredCount()
        refreshServiceStatus()
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val observations = remember(rows) { UsageObservationNormalizer.normalize(rows) }
                    val resumeCounts = remember(rows) { UsageObservationSummary.resumedByPackage(rows) }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("DayTrace Android", style = MaterialTheme.typography.headlineSmall)
                                Text("Raw Android observations stay in app-private local storage.")
                                Text("This journal is not schema 1 and does not classify activity.")
                                Text("Typed observations below are platform signals, not DayTrace activity states.")
                                Text(if (hasUsageAccess) "Usage Access: granted" else "Usage Access: not granted")
                            }
                        }
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Text("Open Usage Access settings")
                                }
                                Button(
                                    onClick = ::syncRecentEvents,
                                    enabled = !syncing,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(if (syncing) "Syncing…" else "Save last 24 hours locally")
                                }
                                Button(
                                    onClick = { confirmClear = true },
                                    enabled = storedEventCount > 0 && !syncing,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text("Clear local data")
                                }
                                Button(
                                    onClick = { if (serviceRunning) stopCollectionService() else startCollectionService() },
                                    enabled = hasUsageAccess && !syncing,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(if (serviceRunning) "Stop background collection" else "Start background collection")
                                }
                            }
                        }
                        item { Text(status, style = MaterialTheme.typography.bodyMedium) }
                        item {
                            val sync = lastSync
                            if (sync == null) {
                                Text("No local sync checkpoint yet.")
                            } else {
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Last local query: ${formatTime(sync.queryStartMs)} – ${formatTime(sync.queryEndMs)}")
                                    Text("Observed at ${formatTime(sync.observedAtMs)} · ${sync.queryStatus}")
                                    Text(
                                        "Usage Access ${if (sync.permissionGranted) "granted" else "not granted"} · " +
                                            "${sync.returnedEvents} matching · ${sync.newlyStoredEvents} newly saved",
                                    )
                                    if (recentSyncs.size > 1) {
                                        TextButton(onClick = { showSyncHistory = !showSyncHistory }) {
                                            Text(if (showSyncHistory) "Hide previous syncs" else "Show previous syncs")
                                        }
                                        if (showSyncHistory) {
                                            recentSyncs.drop(1).forEach { previous ->
                                                Text(
                                                    "${formatTime(previous.observedAtMs)} · ${previous.queryStatus} · " +
                                                        "${previous.returnedEvents} matching / " +
                                                        "${previous.newlyStoredEvents} new",
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item { Text("${rows.size} events shown · $storedEventCount stored locally") }
                        item {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Activity resumed signals", style = MaterialTheme.typography.titleMedium)
                                    Text("Counts in the events shown below; these are not usage durations or ACTIVE time.")
                                    if (resumeCounts.isEmpty()) {
                                        Text("No Activity resumed signals in this sample.")
                                    } else {
                                        resumeCounts.take(5).forEach { item ->
                                            Row(modifier = Modifier.fillMaxWidth()) {
                                                Text(item.packageName, modifier = Modifier.weight(1f))
                                                Text(item.count.toString())
                                            }
                                        }
                                        if (resumeCounts.size > 5) {
                                            Text("${resumeCounts.size - 5} more packages")
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            val stats = remember(rows) { ActivityStatsCalculator.calculate(rows) }
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("活动统计", style = MaterialTheme.typography.titleMedium)
                                    Text("总事件数: ${stats.totalEvents}")
                                    stats.topApps.forEach { app ->
                                        Text("  ${app.packageName}")
                                    }
                                }
                            }
                        }
                        items(observations.asReversed()) { observation ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(10.dp)) {
                                    Text("${formatTime(observation.eventTimeEpochMs)} · ${observation.displayLabel}")
                                    Text(observation.originalType, style = MaterialTheme.typography.bodySmall)
                                    Text(observation.limitation, style = MaterialTheme.typography.bodySmall)
                                    when (observation) {
                                        is NormalizedUsageObservation.ActivityTransition -> Text(
                                            observation.packageName,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        is NormalizedUsageObservation.UserInteraction -> Text(
                                            observation.packageName,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        else -> Unit
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (confirmClear) {
                AlertDialog(
                    onDismissRequest = { confirmClear = false },
                    title = { Text("Clear local event data?") },
                    text = { Text("This removes the app-private raw event journal from this device.") },
                    confirmButton = {
                        TextButton(onClick = ::clearLocalData) { Text("Clear") }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermission()
    }

    private fun refreshPermission() {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            packageName,
        )
        hasUsageAccess = mode == AppOpsManager.MODE_ALLOWED
        if (!hasUsageAccess) status = "Usage Access is unavailable. The next sync will record that observation."
    }

    private fun loadStoredCount() {
        lifecycleScope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) { eventStore.snapshot(MAX_VISIBLE_ROWS) }
                rows = snapshot.recentRows
                storedEventCount = snapshot.totalEventCount
                lastSync = snapshot.lastSync
                recentSyncs = snapshot.recentSyncs
            } catch (_: Exception) {
                status = "The local event journal could not be read. No new events were written."
            }
        }
    }
    
    private fun refreshServiceStatus() {
        serviceRunning = CollectionService.isServiceEnabled(this)
    }
    
    private fun startCollectionService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                status = "Please grant notification permission and try again"
                return
            }
        }
        val intent = Intent(this, CollectionService::class.java).apply {
            action = CollectionService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
        serviceRunning = true
        status = "Background collection started"
        Toast.makeText(this, "Collection service started", Toast.LENGTH_SHORT).show()
    }
    
    private fun stopCollectionService() {
        val intent = Intent(this, CollectionService::class.java).apply {
            action = CollectionService.ACTION_STOP
        }
        startService(intent)
        serviceRunning = false
        status = "Background collection stopped"
        Toast.makeText(this, "Collection service stopped", Toast.LENGTH_SHORT).show()
    }

    private fun syncRecentEvents() {
        if (syncing) return
        syncing = true
        val permissionAtStart = hasUsageAccess
        status = "Reading the previous 24 hours. Results may be incomplete or delayed."
        lifecycleScope.launch {
            try {
                val (outcome, snapshot) = withContext(Dispatchers.IO) {
                    val queryEndMs = System.currentTimeMillis()
                    val queryStartMs = queryEndMs - 24L * 60L * 60L * 1000L
                    val batch = if (permissionAtStart) queryRecentEvents(queryStartMs, queryEndMs)
                        else QueryBatch("permission_denied", emptyList())
                    val outcome = eventStore.recordSync(
                        permissionGranted = permissionAtStart && batch.status != "permission_denied",
                        queryStartMs = queryStartMs,
                        queryEndMs = queryEndMs,
                        observedAtMs = System.currentTimeMillis(),
                        observedElapsedMs = SystemClock.elapsedRealtime(),
                        queryStatus = batch.status,
                        candidates = batch.candidates,
                    )
                    outcome to eventStore.snapshot(MAX_VISIBLE_ROWS)
                }
                rows = snapshot.recentRows
                storedEventCount = snapshot.totalEventCount
                lastSync = snapshot.lastSync
                recentSyncs = snapshot.recentSyncs
                refreshPermission()
                status = when (outcome.queryStatus) {
                    "permission_denied" -> "Usage Access was not granted. No usage events were read."
                    "null_stream" -> "The system returned no event stream. This does not mean there was no activity."
                    "empty_result" -> "The authorized query returned no matching events in this range."
                    "read_failed" -> "The system event query failed. No activity conclusion can be drawn."
                    else -> "Sync ${outcome.syncId.take(8)} saved ${outcome.newlyStoredEvents} new of ${outcome.returnedEvents} matching events."
                }
            } catch (_: Exception) {
                status = "Sync failed. The local journal was left unchanged where the storage operation allowed."
            } finally {
                syncing = false
            }
        }
    }

    private fun clearLocalData() {
        confirmClear = false
        syncing = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { eventStore.clear() }
                rows = emptyList()
                storedEventCount = 0
                lastSync = null
                recentSyncs = emptyList()
                showSyncHistory = false
                status = "Local event data was cleared."
            } catch (_: Exception) {
                status = "The local event journal could not be cleared."
            } finally {
                syncing = false
            }
        }
    }

    private fun queryRecentEvents(begin: Long, end: Long): QueryBatch {
        val manager = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val stream = try {
            manager.queryEvents(begin, end)
        } catch (_: SecurityException) {
            return QueryBatch("permission_denied", emptyList())
        } catch (_: Exception) {
            return QueryBatch("read_failed", emptyList())
        } ?: return QueryBatch("null_stream", emptyList())

        val event = UsageEvents.Event()
        val result = mutableListOf<UsageCandidate>()
        while (stream.hasNextEvent()) {
            stream.getNextEvent(event)
            val type = eventTypeName(event.eventType) ?: continue
            val packageName = event.packageName?.takeIf(String::isNotBlank) ?: continue
            result += UsageCandidate(
                eventTimeMs = event.timeStamp,
                eventType = type,
                packageName = packageName,
                classNameForIdentity = event.className.orEmpty(),
            )
        }
        return QueryBatch(if (result.isEmpty()) "empty_result" else "read_success", result)
    }

    private fun formatTime(timeMs: Long): String = LocalTimestampFormatter.format(timeMs)

    private fun eventTypeName(type: Int): String? = when (type) {
        UsageEvents.Event.ACTIVITY_RESUMED -> "ACTIVITY_RESUMED"
        UsageEvents.Event.ACTIVITY_PAUSED -> "ACTIVITY_PAUSED"
        UsageEvents.Event.ACTIVITY_STOPPED -> "ACTIVITY_STOPPED"
        UsageEvents.Event.KEYGUARD_SHOWN -> "KEYGUARD_SHOWN"
        UsageEvents.Event.KEYGUARD_HIDDEN -> "KEYGUARD_HIDDEN"
        UsageEvents.Event.SCREEN_INTERACTIVE -> "SCREEN_INTERACTIVE"
        UsageEvents.Event.SCREEN_NON_INTERACTIVE -> "SCREEN_NON_INTERACTIVE"
        UsageEvents.Event.DEVICE_SHUTDOWN -> "DEVICE_SHUTDOWN"
        UsageEvents.Event.DEVICE_STARTUP -> "DEVICE_STARTUP"
        UsageEvents.Event.USER_INTERACTION -> "USER_INTERACTION"
        else -> null
    }

    companion object {
        const val MAX_VISIBLE_ROWS = 200
        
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
                val type = eventTypeNameStatic(event.eventType) ?: continue
                val packageName = event.packageName?.takeIf(String::isNotBlank) ?: continue
                result += UsageCandidate(
                    eventTimeMs = event.timeStamp,
                    eventType = type,
                    packageName = packageName,
                    classNameForIdentity = event.className.orEmpty(),
                )
            }
            return result
        }
        
        private fun eventTypeNameStatic(type: Int): String? = when (type) {
            UsageEvents.Event.ACTIVITY_RESUMED -> "ACTIVITY_RESUMED"
            UsageEvents.Event.ACTIVITY_PAUSED -> "ACTIVITY_PAUSED"
            UsageEvents.Event.ACTIVITY_STOPPED -> "ACTIVITY_STOPPED"
            UsageEvents.Event.KEYGUARD_SHOWN -> "KEYGUARD_SHOWN"
            UsageEvents.Event.KEYGUARD_HIDDEN -> "KEYGUARD_HIDDEN"
            UsageEvents.Event.SCREEN_INTERACTIVE -> "SCREEN_INTERACTIVE"
            UsageEvents.Event.SCREEN_NON_INTERACTIVE -> "SCREEN_NON_INTERACTIVE"
            UsageEvents.Event.DEVICE_SHUTDOWN -> "DEVICE_SHUTDOWN"
            UsageEvents.Event.DEVICE_STARTUP -> "DEVICE_STARTUP"
            UsageEvents.Event.USER_INTERACTION -> "USER_INTERACTION"
            else -> null
        }
    }
}
