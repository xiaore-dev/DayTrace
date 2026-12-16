package org.daytrace.android

data class ActivityStats(
    val totalEvents: Int,
    val activeTimeMs: Long,
    val idleTimeMs: Long,
    val lockedTimeMs: Long,
    val suspendedTimeMs: Long,
    val unknownTimeMs: Long,
    val topApps: List<AppUsage>
)

data class AppUsage(
    val packageName: String,
    val durationMs: Long,
    val eventCount: Int
)

object ActivityStatsCalculator {
    
    private val ACTIVE_EVENTS = setOf(
        "ACTIVITY_RESUMED", "ACTIVITY_PAUSED", "ACTIVITY_STOPPED"
    )
    
    private val IDLE_EVENTS = setOf(
        "SCREEN_NON_INTERACTIVE"
    )
    
    private val LOCKED_EVENTS = setOf(
        "KEYGUARD_SHOWN", "KEYGUARD_HIDDEN"
    )
    
    private val SUSPENDED_EVENTS = setOf(
        "DEVICE_SHUTDOWN", "DEVICE_STARTUP"
    )
    
    internal fun calculate(events: List<StoredUsageRow>): ActivityStats {
        var activeCount = 0
        var idleCount = 0
        var lockedCount = 0
        var suspendedCount = 0
        val appDurations = mutableMapOf<String, Long>()
        val appCounts = mutableMapOf<String, Int>()
        
        for (event in events) {
            when {
                event.eventType in ACTIVE_EVENTS -> {
                    activeCount++
                    event.packageName?.let { pkg ->
                        appDurations[pkg] = (appDurations[pkg] ?: 0L) + 1
                        appCounts[pkg] = (appCounts[pkg] ?: 0) + 1
                    }
                }
                event.eventType in IDLE_EVENTS -> idleCount++
                event.eventType in LOCKED_EVENTS -> lockedCount++
                event.eventType in SUSPENDED_EVENTS -> suspendedCount++
            }
        }
        
        val topApps = appDurations.entries
            .sortedByDescending { it.value }
            .take(5)
            .map { AppUsage(it.key, it.value, appCounts[it.key] ?: 0) }
        
        return ActivityStats(
            totalEvents = events.size,
            activeTimeMs = activeCount * 1000L, // 简化计算
            idleTimeMs = idleCount * 1000L,
            lockedTimeMs = lockedCount * 1000L,
            suspendedTimeMs = suspendedCount * 1000L,
            unknownTimeMs = 0L,
            topApps = topApps
        )
    }
    
    fun formatDuration(ms: Long): String {
        val seconds = ms / 1000
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        
        return when {
            hours > 0 -> "${hours}小时${minutes}分钟"
            minutes > 0 -> "${minutes}分钟${secs}秒"
            else -> "${secs}秒"
        }
    }
    
    fun formatPercent(numerator: Long, denominator: Long): String {
        if (denominator == 0L) return "0%"
        return "${(numerator * 100 / denominator)}%"
    }
}
