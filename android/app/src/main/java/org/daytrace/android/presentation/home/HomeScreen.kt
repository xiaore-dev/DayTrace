package org.daytrace.android.presentation.home

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import org.daytrace.android.MainActivity
import org.daytrace.android.R
import org.daytrace.android.data.ActivityRepository
import org.daytrace.android.presentation.home.components.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel = viewModel(),
    onNavigateToSettings: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val scrollState = rememberLazyListState()
    
    LaunchedEffect(Unit) {
        viewModel.checkPermission()
    }
    
    Scaffold(
        topBar = {
            HeaderSection(onSettingsClick = onNavigateToSettings)
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { viewModel.syncLast24Hours() },
                icon = {
                    Icon(
                        imageVector = if (uiState.isSyncing) Icons.Default.Refresh else Icons.Default.Sync,
                        contentDescription = null
                    )
                },
                text = { Text(if (uiState.isSyncing) "同步中..." else "同步") },
                expanded = !scrollState.isScrollInProgress,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    ) { paddingValues ->
        LazyColumn(
            state = scrollState,
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 核心统计
            item {
                SummaryGrid(
                    activeMs = uiState.activeMs,
                    idleMs = uiState.idleMs,
                    lockedMs = uiState.lockedMs,
                    unknownMs = uiState.unknownMs
                )
            }
            
            // 24小时活动图
            item {
                ActivityChart(
                    sessions = uiState.sessions,
                    hasData = uiState.hasData
                )
            }
            
            // 应用排行
            item {
                AppUsageSection(
                    applications = uiState.applications,
                    totalActiveMs = uiState.activeMs,
                    hasData = uiState.hasData
                )
            }
            
            // 数据质量
            item {
                DataQualitySection(
                    highConfidenceRatio = uiState.highConfidenceRatio,
                    hasPermission = uiState.hasPermission,
                    isServiceRunning = false, // 后台采集已删除
                    hasData = uiState.hasData
                )
            }
            
            // 底部间距
            item {
                Spacer(modifier = Modifier.height(80.dp))
            }
        }
    }
}
