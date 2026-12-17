package org.daytrace.android.data

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.daytrace.android.*
import java.io.File
import java.util.Calendar

private const val TAG = "ActivityRepository"

data class SyncResult(
    val syncId: String,
    val returnedEvents: Int,
    val newlyStoredEvents: Int,
    val totalStoredEvents: Int,
    val queryStatus: String,
)

data class DateRange(
    val startMs: Long,
    val endMs: Long
)

class ActivityRepository(private val context: Context) {
    
    private val store: RawUsageEventStore by lazy {
        RawUsageEventStore(File(context.filesDir, RawUsageEventStore.FILE_NAME))
    }
    
    fun getSummary(
        maxRows: Int = Int.MAX_VALUE,
        dateRange: DateRange? = null
    ): AndroidActivitySummary {
        val snapshot = store.snapshot(maxRows)
        
        val rows = if (dateRange != null) {
            snapshot.recentRows.filter { row ->
                row.eventTimeMs in dateRange.startMs..dateRange.endMs
            }
        } else {
            snapshot.recentRows
        }
        
        Log.d(TAG, "getSummary: ${rows.size} rows from store")
        return AndroidDataPipeline.processRows(rows)
    }
    
    fun getTodaySummary(): AndroidActivitySummary {
        val todayRange = getTodayRange()
        return getSummary(dateRange = todayRange)
    }
    
    fun getTimelineSessions(
        maxRows: Int = Int.MAX_VALUE,
        dateRange: DateRange? = null
    ): List<AndroidActivitySession> {
        return getSummary(maxRows, dateRange).sessions
    }
    
    fun getAppUsage(
        maxRows: Int = Int.MAX_VALUE,
        dateRange: DateRange? = null
    ): List<AndroidAppUsage> {
        return getSummary(maxRows, dateRange).applications
    }
    
    /**
     * 同步最近24小时数据
     */
    suspend fun syncLast24Hours(): SyncResult {
        val endTime = System.currentTimeMillis()
        val startTime = endTime - 24 * 60 * 60 * 1000
        
        Log.d(TAG, "syncLast24Hours: start=$startTime, end=$endTime")
        Log.d(TAG, "syncLast24Hours: time range = ${(endTime - startTime) / 1000 / 60} minutes")
        
        // 检查权限
        val hasPermission = MainActivity.hasUsageAccess(context)
        Log.d(TAG, "syncLast24Hours: hasPermission=$hasPermission")
        
        // 查询 UsageEvents
        val candidates = MainActivity.queryUsageEvents(context, startTime, endTime)
        Log.d(TAG, "syncLast24Hours: queryUsageEvents returned ${candidates.size} candidates")
        
        // 如果没有数据，记录原因
        if (candidates.isEmpty()) {
            Log.w(TAG, "syncLast24Hours: No events returned from UsageStatsManager")
            Log.w(TAG, "syncLast24Hours: This could mean:")
            Log.w(TAG, "  1. No activity in the last 24 hours")
            Log.w(TAG, "  2. Permission not actually granted (AppOps)")
            Log.w(TAG, "  3. OEM restrictions (vivo/OPPO/Xiaomi custom restrictions)")
            
            // 返回空结果，不抛异常
            return SyncResult(
                syncId = "empty",
                returnedEvents = 0,
                newlyStoredEvents = 0,
                totalStoredEvents = store.eventCount(),
                queryStatus = "no_events"
            )
        }
        
        // 打印前几条记录（不含隐私内容）
        candidates.take(5).forEachIndexed { index, c ->
            Log.d(TAG, "  candidate[$index]: type=${c.eventType}, pkg=${c.packageName.takeLast(20)}")
        }
        
        val outcome = store.recordSync(
            permissionGranted = hasPermission,
            queryStartMs = startTime,
            queryEndMs = endTime,
            observedAtMs = System.currentTimeMillis(),
            observedElapsedMs = SystemClock.elapsedRealtime(),
            queryStatus = "read_success",
            candidates = candidates
        )
        
        Log.d(TAG, "syncLast24Hours: recordSync completed, newlyStored=${outcome.newlyStoredEvents}")
        
        return SyncResult(
            syncId = outcome.syncId,
            returnedEvents = outcome.returnedEvents,
            newlyStoredEvents = outcome.newlyStoredEvents,
            totalStoredEvents = outcome.totalStoredEvents,
            queryStatus = outcome.queryStatus
        )
    }
    
    fun getEventCount(): Int {
        return store.eventCount()
    }
    
    fun clearAllData() {
        store.clear()
    }
    
    fun hasData(): Boolean {
        return getEventCount() > 0
    }
    
    private fun getTodayRange(): DateRange {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val startMs = calendar.timeInMillis
        
        calendar.set(Calendar.HOUR_OF_DAY, 23)
        calendar.set(Calendar.MINUTE, 59)
        calendar.set(Calendar.SECOND, 59)
        calendar.set(Calendar.MILLISECOND, 999)
        val endMs = calendar.timeInMillis
        
        return DateRange(startMs, endMs)
    }
    
    companion object {
        fun formatDuration(ms: Long): String {
            val seconds = ms / 1000
            val hours = seconds / 3600
            val minutes = (seconds % 3600) / 60
            val secs = seconds % 60
            
            return when {
                hours > 0 -> "${hours}小时${minutes}分钟"
                minutes > 0 -> "${minutes}分钟"
                secs > 0 -> "${secs}秒"
                else -> "<1秒"
            }
        }
        
        fun formatPercent(numerator: Long, denominator: Long): String {
            if (denominator == 0L) return "0%"
            return "${(numerator * 100 / denominator)}%"
        }
    }
}
