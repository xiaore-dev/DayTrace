package org.daytrace.android.presentation.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.daytrace.android.ActivityState
import org.daytrace.android.presentation.theme.DayTraceColors
import org.daytrace.android.presentation.theme.DayTraceSpacing
import org.daytrace.android.presentation.theme.DurationFormatter

/**
 * 统计网格 - 2x2 布局
 * 
 * 显示四种状态的时间统计：
 * - 活跃
 * - 空闲
 * - 锁屏
 * - 未知
 */
@Composable
fun SummaryGrid(
    activeMs: Long,
    idleMs: Long,
    lockedMs: Long,
    unknownMs: Long,
    hasData: Boolean = true,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(DayTraceSpacing.InnerSpacing)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DayTraceSpacing.InnerSpacing)
        ) {
            StatCard(
                modifier = Modifier.weight(1f),
                label = "活跃",
                value = if (hasData) DurationFormatter.formatCompact(activeMs) else "--",
                color = DayTraceColors.Active,
                backgroundColor = DayTraceColors.ActiveBackground
            )
            
            StatCard(
                modifier = Modifier.weight(1f),
                label = "空闲",
                value = if (hasData) DurationFormatter.formatCompact(idleMs) else "--",
                color = DayTraceColors.Idle,
                backgroundColor = DayTraceColors.IdleBackground
            )
        }
        
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DayTraceSpacing.InnerSpacing)
        ) {
            StatCard(
                modifier = Modifier.weight(1f),
                label = "锁屏",
                value = if (hasData) DurationFormatter.formatCompact(lockedMs) else "--",
                color = DayTraceColors.Locked,
                backgroundColor = DayTraceColors.LockedBackground
            )
            
            StatCard(
                modifier = Modifier.weight(1f),
                label = "未知",
                value = if (hasData) DurationFormatter.formatCompact(unknownMs) else "--",
                color = DayTraceColors.Unknown,
                backgroundColor = DayTraceColors.UnknownBackground
            )
        }
    }
}

@Composable
private fun StatCard(
    label: String,
    value: String,
    color: Color,
    backgroundColor: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(DayTraceSpacing.CardCornerRadius),
        colors = CardDefaults.cardColors(containerColor = backgroundColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DayTraceSpacing.InnerSpacing),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = color,
                maxLines = 1,
                textAlign = TextAlign.Center
            )
            
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = color.copy(alpha = 0.8f),
                maxLines = 1
            )
        }
    }
}

/**
 * 辅助统计信息
 * 
 * 显示事件数量、覆盖时长等
 */
@Composable
fun AuxiliaryStats(
    totalEvents: Int,
    coverageMs: Long,
    hasData: Boolean = true,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        AuxItem(
            label = "事件",
            value = if (hasData) totalEvents.toString() else "--"
        )
        
        AuxItem(
            label = "覆盖",
            value = if (hasData) DurationFormatter.formatCompact(coverageMs) else "--"
        )
    }
}

@Composable
private fun AuxItem(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
    }
}
