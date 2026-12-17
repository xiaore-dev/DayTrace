package org.daytrace.android.presentation.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import org.daytrace.android.presentation.home.HomeScreen
import org.daytrace.android.presentation.home.HomeViewModel
import org.daytrace.android.presentation.timeline.TimelineScreen
import org.daytrace.android.presentation.timeline.TimelineViewModel
import org.daytrace.android.presentation.apps.AppsScreen
import org.daytrace.android.presentation.apps.AppsViewModel
import org.daytrace.android.presentation.reports.ReportsScreen
import org.daytrace.android.presentation.reports.ReportsViewModel
import org.daytrace.android.presentation.settings.SettingsScreen

/**
 * 底部导航项
 */
sealed class BottomNavItem(
    val route: String,
    val icon: ImageVector,
    val label: String
) {
    data object Home : BottomNavItem(
        route = "home",
        icon = Icons.Default.Home,
        label = "今日"
    )
    
    data object Timeline : BottomNavItem(
        route = "timeline",
        icon = Icons.Default.Timeline,
        label = "时间线"
    )
    
    data object Apps : BottomNavItem(
        route = "apps",
        icon = Icons.Default.Apps,
        label = "应用"
    )
    
    data object Reports : BottomNavItem(
        route = "reports",
        icon = Icons.Default.Assessment,
        label = "报告"
    )
}

/**
 * 底部导航栏
 */
@Composable
fun BottomNavigationBar(navController: NavHostController) {
    val items = listOf(
        BottomNavItem.Home,
        BottomNavItem.Timeline,
        BottomNavItem.Apps,
        BottomNavItem.Reports
    )
    
    NavigationBar {
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = navBackStackEntry?.destination
        
        items.forEach { item ->
            val selected = currentDestination?.hierarchy?.any { it.route == item.route } == true
            
            NavigationBarItem(
                icon = { Icon(item.icon, contentDescription = item.label) },
                label = { Text(item.label) },
                selected = selected,
                onClick = {
                    navController.navigate(item.route) {
                        // 避免重复创建同一页面
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            )
        }
    }
}

/**
 * 主导航图
 */
@Composable
fun AppNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    startDestination: String = BottomNavItem.Home.route
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier
    ) {
        composable(BottomNavItem.Home.route) {
            HomeScreen(
                viewModel = viewModel(),
                onNavigateToSettings = { navController.navigate("settings") }
            )
        }
        
        composable("settings") {
            SettingsScreen(
                onNavigateBack = { navController.popBackStack() }
            )
        }
        
        composable(BottomNavItem.Timeline.route) {
            TimelineScreen()
        }
        
        composable(BottomNavItem.Apps.route) {
            AppsScreen()
        }
        
        composable(BottomNavItem.Reports.route) {
            ReportsScreen()
        }
    }
}

