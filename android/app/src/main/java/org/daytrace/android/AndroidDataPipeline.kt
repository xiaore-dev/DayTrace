package org.daytrace.android

/**
 * Android 数据处理管道
 * 
 * 连接原始存储和事件处理器，提供统一的数据接口给 UI 和日报使用。
 */
object AndroidDataPipeline {
    
    /**
     * 直接从存储行处理数据
     */
    internal fun processRows(rows: List<StoredUsageRow>): AndroidActivitySummary {
        if (rows.isEmpty()) {
            return AndroidEventProcessor.process(emptyList())
        }
        
        // 转换为标准化事件，过滤未知类型
        val events = rows.mapNotNull { row ->
            val eventType = mapEventType(row.eventType) ?: return@mapNotNull null
            AndroidStandardEvent(
                eventId = generateEventId(row),
                timestampMs = row.eventTimeMs,
                eventType = eventType,
                packageName = row.packageName.takeIf { it.isNotBlank() },
                className = null,
                syncId = "direct",
                observedAtMs = System.currentTimeMillis(),
            )
        }
        
        return AndroidEventProcessor.process(events)
    }
    
    /**
     * 生成统计文本（供日报使用）
     */
    fun generateStatsText(summary: AndroidActivitySummary): String {
        return buildString {
            appendLine("活动统计报告")
            appendLine()
            appendLine("总事件数: ${summary.totalEvents}")
            appendLine("数据覆盖: ${formatDuration(summary.coverageMs)}")
            appendLine()
            appendLine("状态分布:")
            appendLine("  活跃: ${formatDuration(summary.activeMs)} (${formatPercent(summary.activeMs, summary.coverageMs)})")
            appendLine("  空闲: ${formatDuration(summary.idleMs)} (${formatPercent(summary.idleMs, summary.coverageMs)})")
            appendLine("  锁屏: ${formatDuration(summary.lockedMs)} (${formatPercent(summary.lockedMs, summary.coverageMs)})")
            appendLine("  未知: ${formatDuration(summary.unknownMs)} (${formatPercent(summary.unknownMs, summary.coverageMs)})")
            appendLine()
            appendLine("数据质量: 高置信度 ${(summary.highConfidenceRatio * 100).toInt()}%")
            
            if (summary.applications.isNotEmpty()) {
                appendLine()
                appendLine("应用使用:")
                summary.applications.take(5).forEach { app ->
                    appendLine("  ${app.packageName.substringAfterLast(".")}: ${formatDuration(app.durationMs)}")
                }
            }
            
            // 添加数据质量说明
            if (summary.unknownMs > 0) {
                appendLine()
                appendLine("注意: 部分时间因事件不完整无法确定状态")
            }
        }
    }
    
    private fun mapEventType(type: String): AndroidEventType? = when (type) {
        "ACTIVITY_RESUMED" -> AndroidEventType.ACTIVITY_RESUMED
        "ACTIVITY_PAUSED" -> AndroidEventType.ACTIVITY_PAUSED
        "ACTIVITY_STOPPED" -> AndroidEventType.ACTIVITY_STOPPED
        "KEYGUARD_SHOWN" -> AndroidEventType.KEYGUARD_SHOWN
        "KEYGUARD_HIDDEN" -> AndroidEventType.KEYGUARD_HIDDEN
        "SCREEN_INTERACTIVE" -> AndroidEventType.SCREEN_INTERACTIVE
        "SCREEN_NON_INTERACTIVE" -> AndroidEventType.SCREEN_NON_INTERACTIVE
        "USER_INTERACTION" -> AndroidEventType.USER_INTERACTION
        "DEVICE_STARTUP" -> AndroidEventType.DEVICE_STARTUP
        "DEVICE_SHUTDOWN" -> AndroidEventType.DEVICE_SHUTDOWN
        else -> null // 过滤未知类型，而非假设
    }
    
    private fun generateEventId(row: StoredUsageRow): String {
        val signature = "${row.eventTimeMs}:${row.eventType}:${row.packageName}"
        return signature.hashCode().toString(16).padStart(16, '0')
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
    
    private fun formatPercent(numerator: Long, denominator: Long): String {
        if (denominator == 0L) return "0%"
        return "${(numerator * 100 / denominator)}%"
    }
}
