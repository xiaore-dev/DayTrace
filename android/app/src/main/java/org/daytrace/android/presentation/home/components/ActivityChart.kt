package org.daytrace.android.presentation.home.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.daytrace.android.ActivityState
import org.daytrace.android.AndroidActivitySession
import org.daytrace.android.presentation.theme.DayTraceColors
import org.daytrace.android.presentation.theme.DayTraceSpacing
import java.util.Calendar

/**
 * 24 小时活动图
 * 
 * 使用 Canvas 绘制，横向展示 00:00 至 24:00 的活动状态。
 */
@Composable
fun ActivityChart(
    sessions: List<AndroidActivitySession>,
    hasData: Boolean = true,
    modifier: Modifier = Modifier
) {
    val dayStartMs = remember { getTodayStartMs() }
    val dayEndMs = remember { getTodayEndMs() }
    
    // 过滤今天的 session
    val todaySessions = remember(sessions, dayStartMs, dayEndMs) {
        if (!hasData) emptyList()
        else sessions.filter { session ->
            session.endMs > dayStartMs && session.startMs < dayEndMs
        }.map { session ->
            session.copy(
                startMs = maxOf(session.startMs, dayStartMs),
                endMs = minOf(session.endMs, dayEndMs)
            )
        }
    }
    
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DayTraceSpacing.CardCornerRadius),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = DayTraceSpacing.CardElevation)
    ) {
        Column(
            modifier = Modifier.padding(DayTraceSpacing.CardPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "今日活动",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            
            if (!hasData) {
                // 空数据提示 - 缩小高度
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(8.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "暂无活动数据，点击同步获取",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (todaySessions.isEmpty()) {
                // 有数据但今天没有 session
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant,
                            RoundedCornerShape(8.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "今天暂无活动记录",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                // 时间图
                ActivityTimeline(
                    sessions = todaySessions,
                    dayStartMs = dayStartMs,
                    dayEndMs = dayEndMs,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp)
                )
            }
            
            // 时间刻度
            TimeAxis(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
            )
            
            // 图例
            ChartLegend()
        }
    }
}

/**
 * 活动时间线
 */
@Composable
private fun ActivityTimeline(
    sessions: List<AndroidActivitySession>,
    dayStartMs: Long,
    dayEndMs: Long,
    modifier: Modifier = Modifier
) {
    val dayDuration = (dayEndMs - dayStartMs).toFloat()
    
    Canvas(modifier = modifier) {
        val chartWidth = size.width
        val chartHeight = size.height
        val cornerRadius = 4.dp.toPx()
        
        // 绘制每个 session
        sessions.forEach { session ->
            val startRatio = (session.startMs - dayStartMs) / dayDuration
            val endRatio = (session.endMs - dayStartMs) / dayDuration
            
            val left = startRatio * chartWidth
            val right = endRatio * chartWidth
            val width = right - left
            
            if (width > 0) {
                val color = when (session.state) {
                    ActivityState.ACTIVE -> DayTraceColors.Active
                    ActivityState.IDLE -> DayTraceColors.Idle
                    ActivityState.LOCKED -> DayTraceColors.Locked
                    ActivityState.UNKNOWN -> DayTraceColors.Unknown
                }
                
                drawRoundRect(
                    color = color,
                    topLeft = Offset(left, 0f),
                    size = Size(width.coerceAtLeast(2.dp.toPx()), chartHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerRadius)
                )
            }
        }
    }
}

/**
 * 时间轴
 */
@Composable
private fun TimeAxis(modifier: Modifier = Modifier) {
    val labels = listOf("0", "6", "12", "18", "24")
    
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        labels.forEach { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                maxLines = 1
            )
        }
    }
}

/**
 * 图例
 */
@Composable
private fun ChartLegend() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        LegendItem(color = DayTraceColors.Active, label = "活跃")
        LegendItem(color = DayTraceColors.Idle, label = "空闲")
        LegendItem(color = DayTraceColors.Locked, label = "锁屏")
        LegendItem(color = DayTraceColors.Unknown, label = "未知")
    }
}

@Composable
private fun LegendItem(
    color: Color,
    label: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .background(color, RoundedCornerShape(2.dp))
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// ============ 辅助函数 ============

private fun getTodayStartMs(): Long {
    val calendar = Calendar.getInstance()
    calendar.set(Calendar.HOUR_OF_DAY, 0)
    calendar.set(Calendar.MINUTE, 0)
    calendar.set(Calendar.SECOND, 0)
    calendar.set(Calendar.MILLISECOND, 0)
    return calendar.timeInMillis
}

private fun getTodayEndMs(): Long {
    val calendar = Calendar.getInstance()
    calendar.set(Calendar.HOUR_OF_DAY, 23)
    calendar.set(Calendar.MINUTE, 59)
    calendar.set(Calendar.SECOND, 59)
    calendar.set(Calendar.MILLISECOND, 999)
    return calendar.timeInMillis
}
