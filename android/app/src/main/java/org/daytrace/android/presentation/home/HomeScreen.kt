package org.daytrace.android.presentation.home

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.daytrace.android.CollectionService
import org.daytrace.android.data.ActivityRepository
import org.daytrace.android.presentation.home.components.*
import org.daytrace.android.presentation.theme.DayTraceSpacing
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onNavigateToSettings: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scrollState = rememberScrollState()
    
    var serviceRunning by remember { mutableStateOf(false) }
    var showClearDialog by remember { mutableStateOf(false) }
    
    // 显示同步消息的 Toast
    LaunchedEffect(uiState.syncMessage) {
        uiState.syncMessage?.let { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            viewModel.clearSyncMessage()
        }
    }
    
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.refresh()
                    serviceRunning = CollectionService.isServiceEnabled(context)
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    
    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { 
                    android.util.Log.d("DayTrace", "FAB clicked")
                    viewModel.syncLast24Hours() 
                },
                icon = {
                    Icon(
                        imageVector = if (uiState.isSyncing) Icons.Default.Refresh else Icons.Default.Sync,
                        contentDescription = null
                    )
                },
                text = {
                    Text(if (uiState.isSyncing) "同步中..." else "同步")
                },
                expanded = !scrollState.isScrollInProgress,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(scrollState)
                .padding(horizontal = DayTraceSpacing.ScreenHorizontal)
                .padding(vertical = DayTraceSpacing.ScreenVertical),
            verticalArrangement = Arrangement.spacedBy(DayTraceSpacing.SectionSpacing)
        ) {
            HeaderSection(onSettingsClick = onNavigateToSettings)
            
            if (!uiState.hasPermission) {
                PermissionBanner(
                    onRequestPermission = {
                        context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    }
                )
            }
            
            // 显示错误消息
            uiState.errorMessage?.let { error ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Error,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
            
            if (uiState.isLoading) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(120.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else {
                SummaryGrid(
                    activeMs = uiState.activeMs,
                    idleMs = uiState.idleMs,
                    lockedMs = uiState.lockedMs,
                    unknownMs = uiState.unknownMs,
                    hasData = uiState.hasData
                )
                
                AuxiliaryStats(
                    totalEvents = uiState.summary?.totalEvents ?: 0,
                    coverageMs = uiState.coverageMs,
                    hasData = uiState.hasData
                )
                
                ActivityChart(
                    sessions = uiState.sessions,
                    hasData = uiState.hasData
                )
                
                AppUsageSection(
                    applications = uiState.applications,
                    totalActiveMs = uiState.activeMs,
                    hasData = uiState.hasData
                )
                
                DataQualitySection(
                    highConfidenceRatio = uiState.highConfidenceRatio,
                    hasPermission = uiState.hasPermission,
                    isServiceRunning = serviceRunning,
                    hasData = uiState.hasData
                )
            }
            
            ActionSection(
                serviceRunning = serviceRunning,
                hasData = uiState.hasData,
                onToggleService = {
                    if (serviceRunning) {
                        val intent = Intent(context, CollectionService::class.java).apply {
                            action = CollectionService.ACTION_STOP
                        }
                        context.startService(intent)
                        serviceRunning = false
                        Toast.makeText(context, "后台采集已停止", Toast.LENGTH_SHORT).show()
                    } else {
                        val intent = Intent(context, CollectionService::class.java).apply {
                            action = CollectionService.ACTION_START
                        }
                        context.startForegroundService(intent)
                        serviceRunning = true
                        Toast.makeText(context, "后台采集已启动", Toast.LENGTH_SHORT).show()
                    }
                },
                onExport = {
                    try {
                        val jsonlFile = File(context.filesDir, "android-usage-events.jsonl")
                        if (!jsonlFile.exists()) {
                            Toast.makeText(context, "没有数据可导出", Toast.LENGTH_SHORT).show()
                        } else {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(
                                    Intent.EXTRA_STREAM,
                                    FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        jsonlFile
                                    )
                                )
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "导出数据"))
                        }
                    } catch (e: Exception) {
                        Toast.makeText(context, "导出失败: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                },
                onClear = { showClearDialog = true }
            )
        }
    }
    
    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("确认清除数据") },
            text = { Text("此操作将删除所有本地活动记录，无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        val repository = ActivityRepository(context)
                        repository.clearAllData()
                        viewModel.refresh()
                        Toast.makeText(context, "数据已清除", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text("清除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun PermissionBanner(
    onRequestPermission: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "需要使用记录权限",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Text(
                    text = "授权后才能采集活动数据",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f)
                )
            }
            TextButton(onClick = onRequestPermission) {
                Text("授权", color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}
