package org.daytrace.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

data class TimelineSegment(
    val startTime: Long,
    val durationMs: Long,
    val state: String,
    val packageName: String?
)

object TimelineCalculator {
    internal fun calculateSegments(events: List<StoredUsageRow>): List<TimelineSegment> {
        if (events.isEmpty()) return emptyList()
        
        val segments = mutableListOf<TimelineSegment>()
        var currentState = "UNKNOWN"
        var startTime = events.first().eventTimeMs
        var currentPackage: String? = null
        
        for (event in events) {
            val state = when (event.eventType) {
                "ACTIVITY_RESUMED" -> "ACTIVE"
                "ACTIVITY_PAUSED", "ACTIVITY_STOPPED" -> "IDLE"
                "KEYGUARD_SHOWN" -> "LOCKED"
                "SCREEN_NON_INTERACTIVE" -> "IDLE"
                else -> currentState
            }
            
            if (state != currentState) {
                if (events.indexOf(event) > 0) {
                    segments.add(TimelineSegment(startTime, event.eventTimeMs - startTime, currentState, currentPackage))
                }
                currentState = state
                startTime = event.eventTimeMs
            }
            
            if (event.eventType == "ACTIVITY_RESUMED") {
                currentPackage = event.packageName
            }
        }
        
        // Add final segment
        if (events.isNotEmpty()) {
            segments.add(TimelineSegment(startTime, events.last().eventTimeMs - startTime, currentState, currentPackage))
        }
        
        return segments
    }
    
    fun getStateColor(state: String): Color = when (state) {
        "ACTIVE" -> Color(0xFF4CAF50)
        "IDLE" -> Color(0xFFFFC107)
        "LOCKED" -> Color(0xFF9E9E9E)
        else -> Color(0xFFBDBDBD)
    }
    
    fun getStateLabel(state: String): String = when (state) {
        "ACTIVE" -> "活跃"
        "IDLE" -> "空闲"
        "LOCKED" -> "锁屏"
        else -> "未知"
    }
}

@Composable
fun TimelineChart(segments: List<TimelineSegment>, modifier: Modifier = Modifier) {
    if (segments.isEmpty()) {
        Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Box(modifier = Modifier.padding(32.dp)) {
                Text("暂无时间线数据", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    
    val totalDuration = segments.sumOf { it.durationMs }.toFloat()
    
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("时间线", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            
            // 时间条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))
            ) {
                segments.forEach { segment ->
                    val weight = (segment.durationMs / totalDuration).coerceIn(0.01f, 1f)
                    Box(
                        modifier = Modifier
                            .weight(weight)
                            .fillMaxHeight()
                            .background(TimelineCalculator.getStateColor(segment.state), RoundedCornerShape(4.dp))
                    )
                }
            }
            
            // 图例
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LegendItem(color = Color(0xFF4CAF50), label = "活跃")
                LegendItem(color = Color(0xFFFFC107), label = "空闲")
                LegendItem(color = Color(0xFF9E9E9E), label = "锁屏")
            }
            
            // 详情列表
            segments.take(5).forEach { segment ->
                TimelineSegmentItem(segment)
            }
            if (segments.size > 5) {
                Text("还有 ${segments.size - 5} 条记录...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
private fun TimelineSegmentItem(segment: TimelineSegment) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(TimelineCalculator.getStateColor(segment.state), RoundedCornerShape(2.dp))
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                TimelineCalculator.getStateLabel(segment.state),
                style = MaterialTheme.typography.bodyMedium
            )
            segment.packageName?.let {
                Text(" · ${it.substringAfterLast(".")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            ActivityStatsCalculator.formatDuration(segment.durationMs),
            style = MaterialTheme.typography.bodySmall
        )
    }
}
