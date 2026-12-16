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
    
    private val RESUMED_EVENT = "ACTIVITY_RESUMED"
    private val PAUSED_EVENT = "ACTIVITY_PAUSED"
    
    /**
     * 计算活动统计，使用 ACTIVITY_RESUMED/PAUSED 配对计算时长
     */
    internal fun calculate(events: List<StoredUsageRow>): ActivityStats {
        if (events.isEmpty()) {
            return ActivityStats(0, 0L, 0L, 0L, 0L, 0L, emptyList())
        }
        
        // 按时间排序
        val sortedEvents = events.sortedBy { it.eventTimeMs }
        
        // 计算应用时长（通过 RESUMED/PAUSED 配对）
        val appStartTimes = mutableMapOf<String, Long>()
        val appDurations = mutableMapOf<String, Long>()
        val appCounts = mutableMapOf<String, Int>()
        var totalActiveTime = 0L
        var currentApp: String? = null
        
        // 计算状态时长
        var totalIdleTime = 0L
        var totalLockedTime = 0L
        var lastIdleStart: Long? = null
        var lastLockedStart: Long? = null
        
        for (event in sortedEvents) {
            when (event.eventType) {
                RESUMED_EVENT -> {
                    // 如果有之前的应用在运行，先结束它
                    currentApp?.let { pkg ->
                        appStartTimes[pkg]?.let { startTime ->
                            val duration = event.eventTimeMs - startTime
                            appDurations[pkg] = (appDurations[pkg] ?: 0L) + duration
                            totalActiveTime += duration
                        }
                    }
                    // 开始新应用
                    currentApp = event.packageName
                    appStartTimes[event.packageName] = event.eventTimeMs
                    appCounts[event.packageName] = (appCounts[event.packageName] ?: 0) + 1
                }
                PAUSED_EVENT -> {
                    // 结束当前应用
                    if (currentApp == event.packageName) {
                        appStartTimes[event.packageName]?.let { startTime ->
                            val duration = event.eventTimeMs - startTime
                            appDurations[event.packageName] = (appDurations[event.packageName] ?: 0L) + duration
                            totalActiveTime += duration
                        }
                        appStartTimes.remove(event.packageName)
                        currentApp = null
                    }
                }
                "KEYGUARD_SHOWN" -> {
                    lastLockedStart = event.eventTimeMs
                }
                "KEYGUARD_HIDDEN" -> {
                    lastLockedStart?.let { start ->
                        totalLockedTime += event.eventTimeMs - start
                    }
                    lastLockedStart = null
                }
                "SCREEN_NON_INTERACTIVE" -> {
                    lastIdleStart = event.eventTimeMs
                }
                "SCREEN_INTERACTIVE" -> {
                    lastIdleStart?.let { start ->
                        totalIdleTime += event.eventTimeMs - start
                    }
                    lastIdleStart = null
                }
                else -> {
                    // 其他事件计数
                    event.packageName?.let { pkg ->
                        appCounts[pkg] = (appCounts[pkg] ?: 0) + 1
                    }
                }
            }
        }
        
        // 处理未结束的应用（使用最后一个事件时间作为结束）
        val lastEventTime = sortedEvents.last().eventTimeMs
        currentApp?.let { pkg ->
            appStartTimes[pkg]?.let { startTime ->
                val duration = lastEventTime - startTime
                appDurations[pkg] = (appDurations[pkg] ?: 0L) + duration
                totalActiveTime += duration
            }
        }
        
        // 处理未结束的状态
        lastLockedStart?.let { start ->
            totalLockedTime += lastEventTime - start
        }
        lastIdleStart?.let { start ->
            totalIdleTime += lastEventTime - start
        }
        
        val topApps = appDurations.entries
            .sortedByDescending { it.value }
            .take(5)
            .map { AppUsage(it.key, it.value, appCounts[it.key] ?: 0) }
        
        return ActivityStats(
            totalEvents = events.size,
            activeTimeMs = totalActiveTime,
            idleTimeMs = totalIdleTime,
            lockedTimeMs = totalLockedTime,
            suspendedTimeMs = 0L,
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
            secs > 0 -> "${secs}秒"
            else -> "<1秒"
        }
    }
    
    fun formatPercent(numerator: Long, denominator: Long): String {
        if (denominator == 0L) return "0%"
        return "${(numerator * 100 / denominator)}%"
    }
}
