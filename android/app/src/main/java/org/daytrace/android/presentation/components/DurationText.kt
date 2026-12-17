package org.daytrace.android.presentation.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.daytrace.android.presentation.theme.DurationFormatter

/**
 * 时长文本组件
 * 
 * 统一显示时长，确保数字不会换行。
 */
@Composable
fun DurationText(
    ms: Long,
    modifier: Modifier = Modifier,
    style: DurationStyle = DurationStyle.Compact,
    color: Color = MaterialTheme.colorScheme.onSurface,
    fontWeight: FontWeight = FontWeight.Normal
) {
    val text = when (style) {
        DurationStyle.Compact -> DurationFormatter.formatCompact(ms)
        DurationStyle.Full -> DurationFormatter.formatFull(ms)
    }
    
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontWeight = fontWeight,
        maxLines = 1
    )
}

enum class DurationStyle {
    Compact,  // "1h 32m"
    Full      // "1小时32分钟"
}

/**
 * 大号时长数字
 */
@Composable
fun DurationNumberLarge(
    ms: Long,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    Text(
        text = DurationFormatter.formatCompact(ms),
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
        color = color,
        maxLines = 1,
        modifier = modifier
    )
}

/**
 * 中号时长数字
 */
@Composable
fun DurationNumberMedium(
    ms: Long,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    Text(
        text = DurationFormatter.formatCompact(ms),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = color,
        maxLines = 1,
        modifier = modifier
    )
}
