package org.daytrace.android.presentation.home.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.daytrace.android.presentation.theme.DayTraceColors
import org.daytrace.android.presentation.theme.DayTraceSpacing
import org.daytrace.android.presentation.theme.DurationFormatter

/**
 * 数据质量和采集状态区域
 */
@Composable
fun DataQualitySection(
    highConfidenceRatio: Double,
    hasPermission: Boolean,
    isServiceRunning: Boolean,
    hasData: Boolean = true,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DayTraceSpacing.InnerSpacing)
    ) {
        Text(
            text = "数据状态",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        
        // 数据质量卡片
        QualityCard(
            ratio = if (hasData) highConfidenceRatio else 0.0,
            hasData = hasData
        )
        
        // 状态行
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusChip(
                icon = if (hasPermission) Icons.Default.CheckCircle else Icons.Default.Cancel,
                label = if (hasPermission) "已授权" else "未授权",
                color = if (hasPermission) DayTraceColors.Success else DayTraceColors.Error
            )
            
            StatusChip(
                icon = if (isServiceRunning) Icons.Default.PlayCircle else Icons.Default.PauseCircle,
                label = if (isServiceRunning) "采集中" else "已暂停",
                color = if (isServiceRunning) DayTraceColors.Info else DayTraceColors.Unknown
            )
        }
    }
}

@Composable
private fun QualityCard(
    ratio: Double,
    hasData: Boolean,
    modifier: Modifier = Modifier
) {
    val (label, color) = when {
        !hasData -> "暂无数据" to DayTraceColors.Unknown
        ratio >= 0.8 -> "高质量" to DayTraceColors.Success
        ratio >= 0.5 -> "中质量" to DayTraceColors.Warning
        else -> "低质量" to DayTraceColors.Error
    }
    
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DayTraceSpacing.CardCornerRadius),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(DayTraceSpacing.InnerSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Analytics,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(20.dp)
                )
                
                Text(
                    text = "数据质量: $label",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
            }
            
            Text(
                text = if (hasData) DurationFormatter.formatRatio(ratio) else "--",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = color
            )
        }
    }
}

@Composable
private fun StatusChip(
    icon: ImageVector,
    label: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = color.copy(alpha = 0.1f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(16.dp)
            )
            
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = color
            )
        }
    }
}
