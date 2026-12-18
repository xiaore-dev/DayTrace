package org.daytrace.android.presentation.timeline

import android.content.pm.PackageManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.viewmodel.compose.viewModel
import org.daytrace.android.AndroidActivitySession
import org.daytrace.android.AndroidActivitySummary
import org.daytrace.android.ActivityState
import org.daytrace.android.data.ActivityRepository
import java.text.SimpleDateFormat
import java.util.*

// ============ 颜色体系 ============
private val ActiveColor = Color(0xFF4285F4)
private val ActiveBgColor = Color(0xFFEEF4FF)
private val IdleColor = Color(0xFF98A2B3)
private val IdleBgColor = Color(0xFFF2F4F7)
private val LockedColor = Color(0xFF9B5DE5)
private val LockedBgColor = Color(0xFFF4EDFF)
private val PageBgColor = Color(0xFFF5F7FC)
private val CardBgColor = Color(0xFFFFFFFF)
private val PrimaryTextColor = Color(0xFF18233B)
private val SecondaryTextColor = Color(0xFF667085)
private val DividerColor = Color(0xFFE8ECF4)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    viewModel: TimelineViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val pm = context.packageManager
    val scope = rememberCoroutineScope()
    
    // 获取应用名称和图标的缓存
    val appNameCache = remember { mutableMapOf<String, String>() }
    val appIconCache = remember { mutableMapOf<String, android.graphics.drawable.Drawable?>() }
    
    LaunchedEffect(uiState.sessions) {
        withContext(Dispatchers.IO) {
            uiState.sessions.forEach { session ->
                session.packageName?.let { pkg ->
                    if (appNameCache[pkg] == null) {
                        try {
                            val appInfo = pm.getApplicationInfo(pkg, 0)
                            val name = pm.getApplicationLabel(appInfo).toString()
                            val icon = pm.getApplicationIcon(appInfo)
                            appNameCache[pkg] = name
                            appIconCache[pkg] = icon
                        } catch (e: PackageManager.NameNotFoundException) {
                            appNameCache[pkg] = pkg.substringAfterLast(".")
                        } catch (e: Exception) {
                            appNameCache[pkg] = pkg.substringAfterLast(".")
                        }
                    }
                }
            }
        }
    }
    
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PageBgColor)
    ) {
        // 顶部导航
        TimelineHeader(
            selectedDate = uiState.selectedDate,
            onYesterday = { viewModel.selectDate(uiState.selectedDate - 24 * 60 * 60 * 1000) },
            onToday = { viewModel.selectDate(System.currentTimeMillis()) }
        )
        
        when {
            uiState.isLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = ActiveColor)
                }
            }
            uiState.errorMessage != null -> {
                ErrorState(message = uiState.errorMessage!!) {
                    viewModel.refresh()
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // 使用概览卡片
                    item {
                        val summary = viewModel.getSummary()
                        if (summary != null) {
                            UsageOverviewCard(summary = summary)
                        }
                    }
                    
                    // 筛选器
                    item {
                        TimelineFilter(
                            currentFilter = uiState.filter,
                            onFilterChange = { viewModel.setFilter(it) }
                        )
                    }
                    
                    // 时间轴列表（倒序）
                    if (uiState.sessions.isEmpty()) {
                        item {
                            EmptyState(filter = uiState.filter)
                        }
                    } else {
                        items(uiState.sessions.sortedByDescending { it.startMs }, key = { it.startMs }) { session ->
                            TimelineItem(
                                session = session,
                                appName = session.packageName?.let { pkg -> appNameCache[pkg] ?: pkg.substringAfterLast(".") } ?: when (session.state) {
                                    ActivityState.LOCKED -> "锁屏"
                                    ActivityState.IDLE -> "空闲"
                                    else -> "未知"
                                },
                                appIcon = session.packageName?.let { appIconCache[it] }
                            )
                        }
                    }
                    
                    // 底部留白
                    item {
                        Spacer(modifier = Modifier.height(80.dp))
                    }
                }
            }
        }
    }
}

// ============ 顶部导航 ============
@Composable
private fun TimelineHeader(
    selectedDate: Long,
    onYesterday: () -> Unit,
    onToday: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = CardBgColor,
        shadowElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // 品牌名
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "DayTrace",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = ActiveColor
                )
                Icon(
                    imageVector = Icons.Default.CalendarMonth,
                    contentDescription = null,
                    tint = SecondaryTextColor
                )
            }
            
            Spacer(modifier = Modifier.height(12.dp))
            
            // 日期选择
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onYesterday) {
                    Icon(Icons.Default.ChevronLeft, contentDescription = "前一天")
                }
                
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = formatDate(selectedDate),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium,
                        color = PrimaryTextColor
                    )
                }
                
                IconButton(onClick = onToday) {
                    Icon(Icons.Default.Today, contentDescription = "今天")
                }
            }
        }
    }
}

// ============ 使用概览卡片 ============
@Composable
private fun UsageOverviewCard(summary: AndroidActivitySummary) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBgColor),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp)
        ) {
            Text(
                text = "今日使用概览",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = PrimaryTextColor
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            // 总时长
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = ActivityRepository.formatDuration(summary.activeMs + summary.idleMs),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = ActiveColor
                    )
                    Text(
                        text = "总使用时长",
                        style = MaterialTheme.typography.bodySmall,
                        color = SecondaryTextColor
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            HorizontalDivider(color = DividerColor)
            Spacer(modifier = Modifier.height(16.dp))
            
            // 各状态时长
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                StatItem(
                    label = "活跃",
                    duration = summary.activeMs,
                    color = ActiveColor,
                    total = summary.coverageMs
                )
                StatItem(
                    label = "空闲",
                    duration = summary.idleMs,
                    color = IdleColor,
                    total = summary.coverageMs
                )
                StatItem(
                    label = "锁屏",
                    duration = summary.lockedMs,
                    color = LockedColor,
                    total = summary.coverageMs
                )
            }
        }
    }
}

@Composable
private fun StatItem(
    label: String,
    duration: Long,
    color: Color,
    total: Long
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(color, CircleShape)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = ActivityRepository.formatDuration(duration),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = PrimaryTextColor
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = SecondaryTextColor
        )
        if (total > 0) {
            Text(
                text = "${(duration * 100 / total)}%",
                style = MaterialTheme.typography.labelSmall,
                color = SecondaryTextColor
            )
        }
    }
}

// ============ 筛选器 ============
@Composable
private fun TimelineFilter(
    currentFilter: String,
    onFilterChange: (String) -> Unit
) {
    val filters = listOf(
        "all" to "全部",
        "active" to "应用活动",
        "idle" to "空闲",
        "locked" to "锁屏"
    )
    
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        filters.forEach { (key, label) ->
            FilterChip(
                selected = currentFilter == key,
                onClick = { onFilterChange(key) },
                label = { Text(label, fontSize = 13.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = ActiveColor,
                    selectedLabelColor = Color.White
                ),
                modifier = Modifier.height(32.dp)
            )
        }
    }
}

// ============ 时间轴项目 ============
@Composable
private fun TimelineItem(
    session: AndroidActivitySession,
    appName: String,
    appIcon: android.graphics.drawable.Drawable?
) {
    var expanded by remember { mutableStateOf(false) }
    
    val (stateColor, stateBgColor, stateLabel) = when (session.state) {
        ActivityState.ACTIVE -> Triple(ActiveColor, ActiveBgColor, "活跃")
        ActivityState.IDLE -> Triple(IdleColor, IdleBgColor, "空闲")
        ActivityState.LOCKED -> Triple(LockedColor, LockedBgColor, "锁屏")
        ActivityState.UNKNOWN -> Triple(SecondaryTextColor, IdleBgColor, "未知")
    }
    
    Row(
        modifier = Modifier.fillMaxWidth()
    ) {
        // 左侧时间轴
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.width(60.dp)
        ) {
            Text(
                text = formatTime(session.startMs),
                style = MaterialTheme.typography.labelSmall,
                color = SecondaryTextColor
            )
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .background(stateColor, CircleShape)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(40.dp)
                    .background(DividerColor)
            )
        }
        
        // 右侧卡片
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp),
            colors = CardDefaults.cardColors(containerColor = stateBgColor),
            shape = RoundedCornerShape(12.dp),
            onClick = { expanded = !expanded }
        ) {
            Column(
                modifier = Modifier.padding(12.dp)
            ) {
                // 顶部：应用信息
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        // 应用图标
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(CardBgColor)
                        ) {
                            if (appIcon != null) {
                                androidx.compose.foundation.Image(
                                    painter = BitmapPainter(appIcon.toBitmap().asImageBitmap()),
                                    contentDescription = appName,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = when (session.state) {
                                        ActivityState.LOCKED -> Icons.Default.Lock
                                        ActivityState.IDLE -> Icons.Default.Pause
                                        else -> Icons.Default.Apps
                                    },
                                    contentDescription = null,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(8.dp),
                                    tint = stateColor
                                )
                            }
                        }
                        
                        Spacer(modifier = Modifier.width(12.dp))
                        
                        Column {
                            Text(
                                text = appName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = PrimaryTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = ActivityRepository.formatDuration(session.durationMs),
                                style = MaterialTheme.typography.bodySmall,
                                color = SecondaryTextColor
                            )
                        }
                    }
                    
                    // 展开箭头
                    Icon(
                        imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = SecondaryTextColor
                    )
                }
                
                // 展开详情
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                    ) {
                        HorizontalDivider(color = DividerColor, modifier = Modifier.padding(bottom = 12.dp))
                        
                        DetailRow(label = "开始时间", value = formatTimeFull(session.startMs))
                        DetailRow(label = "结束时间", value = formatTimeFull(session.endMs))
                        DetailRow(label = "持续时间", value = ActivityRepository.formatDuration(session.durationMs))
                        DetailRow(label = "状态", value = stateLabel)
                        if (session.state == ActivityState.ACTIVE && session.packageName != null) {
                            DetailRow(label = "应用包名", value = session.packageName)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = SecondaryTextColor
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = PrimaryTextColor
        )
    }
}

// ============ 空状态 ============
@Composable
private fun EmptyState(filter: String) {
    val message = when (filter) {
        "active" -> "暂无应用活动记录"
        "idle" -> "暂无空闲记录"
        "locked" -> "暂无锁屏记录"
        else -> "暂无时间线数据"
    }
    
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = CardBgColor),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.Timeline,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = SecondaryTextColor
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = SecondaryTextColor
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "请先在首页同步数据",
                style = MaterialTheme.typography.bodySmall,
                color = SecondaryTextColor
            )
        }
    }
}

// ============ 错误状态 ============
@Composable
private fun ErrorState(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Error,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = Color.Red
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(text = message, color = Color.Red)
        Spacer(modifier = Modifier.height(16.dp))
        Button(onClick = onRetry) {
            Text("重试")
        }
    }
}

// ============ 辅助函数 ============
private fun formatTime(timestamp: Long): String {
    val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
    return sdf.format(Date(timestamp))
}

private fun formatTimeFull(timestamp: Long): String {
    val sdf = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    return sdf.format(Date(timestamp))
}

private fun formatDate(timestamp: Long): String {
    val sdf = SimpleDateFormat("yyyy年M月d日 EEEE", Locale.getDefault())
    return sdf.format(Date(timestamp))
}
