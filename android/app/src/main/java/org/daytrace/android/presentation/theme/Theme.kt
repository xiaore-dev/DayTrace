package org.daytrace.android.presentation.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * DayTrace 设计颜色规范
 * 
 * 状态颜色必须统一，同一种状态在首页、时间线、报告中使用相同颜色。
 */
object DayTraceColors {
    // 品牌主色 - 靛紫色
    val Brand = Color(0xFF6750A4)
    val BrandLight = Color(0xFFEADDFF)
    
    // 状态颜色
    val Active = Color(0xFF4CAF50)      // 活跃 - 绿色
    val Idle = Color(0xFFFFC107)        // 空闲 - 琥珀色
    val Locked = Color(0xFF607D8B)      // 锁屏 - 蓝灰色
    val Unknown = Color(0xFF9E9E9E)     // 未知 - 中性灰
    
    // 状态背景色（浅色版本）
    val ActiveBackground = Color(0xFFE8F5E9)
    val IdleBackground = Color(0xFFFFF8E1)
    val LockedBackground = Color(0xFFECEFF1)
    val UnknownBackground = Color(0xFFF5F5F5)
    
    // 语义颜色
    val Success = Color(0xFF4CAF50)
    val Warning = Color(0xFFFFC107)
    val Error = Color(0xFFF44336)
    val Info = Color(0xFF2196F3)
    
    // 中性色
    val Background = Color(0xFFFAFAFA)
    val Surface = Color(0xFFFFFFFF)
    val SurfaceVariant = Color(0xFFF5F5F5)
    val OnSurface = Color(0xFF1C1B1F)
    val OnSurfaceVariant = Color(0xFF49454F)
    val Outline = Color(0xFF79747E)
    val OutlineVariant = Color(0xFFCAC4D0)
}

/**
 * 间距规范
 */
object DayTraceSpacing {
    // 页面边距
    val ScreenHorizontal = 16.dp
    val ScreenVertical = 16.dp
    
    // 卡片
    val CardPadding = 16.dp
    val CardCornerRadius = 16.dp
    val CardElevation = 2.dp
    
    // 组件间距
    val SectionSpacing = 24.dp
    val ItemSpacing = 12.dp
    val InnerSpacing = 8.dp
    
    // 图标
    val IconSmall = 24.dp
    val IconMedium = 32.dp
    val IconLarge = 48.dp
}

/**
 * 时长格式化工具
 */
object DurationFormatter {
    
    /**
     * 格式化时长 - 紧凑格式
     * 
     * 示例：
     * - 1小时32分钟 → "1h 32m"
     * - 45分钟 → "45m"
     * - 30秒 → "<1m"
     */
    fun formatCompact(ms: Long): String {
        val seconds = ms / 1000
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        
        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            minutes > 0 -> "${minutes}m"
            else -> "<1m"
        }
    }
    
    /**
     * 格式化时长 - 完整格式
     * 
     * 示例：
     * - 1小时32分钟 → "1小时32分钟"
     * - 45分钟 → "45分钟"
     * - 30秒 → "<1分钟"
     */
    fun formatFull(ms: Long): String {
        val seconds = ms / 1000
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        
        return when {
            hours > 0 && minutes > 0 -> "${hours}小时${minutes}分钟"
            hours > 0 -> "${hours}小时"
            minutes > 0 -> "${minutes}分钟"
            else -> "<1分钟"
        }
    }
    
    /**
     * 格式化百分比
     */
    fun formatPercent(numerator: Long, denominator: Long): String {
        if (denominator == 0L) return "0%"
        return "${(numerator * 100 / denominator)}%"
    }
    
    /**
     * 格式化比例（保留一位小数）
     */
    fun formatRatio(value: Double): String {
        return "${(value * 100).toInt()}%"
    }
}
