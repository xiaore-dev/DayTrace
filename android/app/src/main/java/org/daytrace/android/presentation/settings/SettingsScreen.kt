package org.daytrace.android.presentation.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.daytrace.android.CollectionService
import org.daytrace.android.MainActivity
import org.daytrace.android.SettingsManager
import org.daytrace.android.data.AppContainer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val repository = AppContainer.getRepository(context)
    val settings = SettingsManager.getSettings(context)
    
    var isCollecting by remember { mutableStateOf(false) }
    var eventCount by remember { mutableStateOf(0) }
    var showClearConfirm by remember { mutableStateOf(false) }
    
    // 初始化状态
    LaunchedEffect(Unit) {
        eventCount = repository.getEventCount()
        isCollecting = CollectionService.isServiceEnabled(context)
    }
    
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        // 顶部
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.Default.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = "设置",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
        }
        
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 权限状态
            SettingsCard(title = "权限状态", icon = Icons.Default.Security) {
                val hasPermission = MainActivity.hasUsageAccess(context)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Usage Access 权限",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = if (hasPermission) "已授权" else "未授权",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasPermission) 
                                MaterialTheme.colorScheme.primary 
                            else 
                                MaterialTheme.colorScheme.error
                        )
                    }
                    if (!hasPermission) {
                        Button(
                            onClick = {
                                val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                                context.startActivity(intent)
                            }
                        ) {
                            Text("去设置")
                        }
                    }
                }
            }
            
            // 后台采集
            SettingsCard(title = "后台采集", icon = Icons.Default.PlayArrow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = if (isCollecting) "采集中" else "已停止",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isCollecting) 
                                MaterialTheme.colorScheme.primary 
                            else 
                                MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "采集间隔: ${settings.collectionIntervalMs / 1000} 秒",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val intent = Intent(context, MainActivity::class.java)
                                intent.action = "START_COLLECTION"
                                context.startActivity(intent)
                                isCollecting = true
                            },
                            enabled = !isCollecting
                        ) {
                            Text("开始")
                        }
                        OutlinedButton(
                            onClick = {
                                val intent = Intent(context, MainActivity::class.java)
                                intent.action = "STOP_COLLECTION"
                                context.startActivity(intent)
                                isCollecting = false
                            },
                            enabled = isCollecting
                        ) {
                            Text("停止")
                        }
                    }
                }
            }
            
            // 数据管理
            SettingsCard(title = "数据管理", icon = Icons.Default.Storage) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 导出
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(context, MainActivity::class.java)
                            intent.action = "EXPORT_DATA"
                            context.startActivity(intent)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Upload, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("导出数据")
                    }
                    
                    // 清除
                    OutlinedButton(
                        onClick = { showClearConfirm = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("清除数据")
                    }
                }
            }
            
            // 数据诊断
            SettingsCard(title = "数据诊断", icon = Icons.Default.Analytics) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DiagnosticRow(label = "事件数量", value = "$eventCount")
                    DiagnosticRow(label = "权限状态", value = if (MainActivity.hasUsageAccess(context)) "已授权" else "未授权")
                    DiagnosticRow(label = "后台服务", value = if (isCollecting) "运行中" else "已停止")
                }
            }
            
            // API 配置
            SettingsCard(title = "API 配置", icon = Icons.Default.Cloud) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "API Key: ${if (settings.apiKey.isNotBlank()) "已配置" else "未配置"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Model: ${settings.apiModel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Base URL: ${settings.apiBaseUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            
            // 关于
            SettingsCard(title = "关于", icon = Icons.Default.Info) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val versionName = try {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName
                    } catch (e: Exception) { "Unknown" }
                    
                    Text(
                        text = "DayTrace",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "版本 $versionName",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "个人数字生活记录与分析工具",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
    
    // 清除确认对话框
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("确认清除") },
            text = { Text("此操作将删除所有本地活动记录数据，且不可恢复。\n\n确定要清除吗？") },
            confirmButton = {
                Button(
                    onClick = {
                        repository.clearAllData()
                        eventCount = 0
                        showClearConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("清除")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { showClearConfirm = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium
        )
    }
}
