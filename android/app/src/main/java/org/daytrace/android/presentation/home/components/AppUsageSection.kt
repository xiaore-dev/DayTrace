package org.daytrace.android.presentation.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.daytrace.android.AndroidAppUsage
import org.daytrace.android.presentation.components.AppIcon
import org.daytrace.android.presentation.components.AppIconSize
import org.daytrace.android.presentation.theme.DayTraceColors
import org.daytrace.android.presentation.theme.DayTraceSpacing
import org.daytrace.android.presentation.theme.DurationFormatter

/**
 * 应用使用排行
 */
@Composable
fun AppUsageSection(
    applications: List<AndroidAppUsage>,
    totalActiveMs: Long,
    hasData: Boolean = true,
    modifier: Modifier = Modifier,
    maxItems: Int = 5
) {
    // 过滤掉 DayTrace 自身
    val filteredApps = applications.filter { app ->
        !app.packageName.contains("daytrace", ignoreCase = true)
    }.take(maxItems)
    
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(DayTraceSpacing.InnerSpacing)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "应用排行",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            
            if (hasData && filteredApps.isNotEmpty()) {
                Text(
                    text = "TOP ${filteredApps.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        
        if (!hasData || filteredApps.isEmpty()) {
            // 空状态
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(80.dp)
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(8.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (!hasData) "暂无应用使用数据" else "今天暂无应用使用记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                filteredApps.forEach { app ->
                    AppUsageRow(
                        app = app,
                        totalMs = totalActiveMs
                    )
                }
            }
        }
    }
}

@Composable
private fun AppUsageRow(
    app: AndroidAppUsage,
    totalMs: Long,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    
    val appName = remember(app.packageName) {
        try {
            context.packageManager.getApplicationLabel(
                context.packageManager.getApplicationInfo(app.packageName, 0)
            ).toString()
        } catch (e: Exception) {
            app.packageName.substringAfterLast(".")
        }
    }
    
    val ratio = if (totalMs > 0) {
        app.durationMs.toFloat() / totalMs
    } else {
        0f
    }
    
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AppIcon(
            packageName = app.packageName,
            size = AppIconSize.Medium
        )
        
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = appName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                
                Text(
                    text = DurationFormatter.formatCompact(app.durationMs),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(ratio.coerceIn(0f, 1f))
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(DayTraceColors.Brand)
                )
            }
        }
    }
}
