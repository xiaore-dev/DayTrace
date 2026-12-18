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
import org.daytrace.android.presentation.timeline.TimelineScreen
import org.daytrace.android.presentation.apps.AppsScreen
import org.daytrace.android.presentation.settings.SettingsScreen

sealed class BottomNavItem(
    val route: String,
    val icon: ImageVector,
    val label: String
) {
    data object Home : BottomNavItem("home", Icons.Default.Home, "今日")
    data object Timeline : BottomNavItem("timeline", Icons.Default.Timeline, "时间线")
    data object Apps : BottomNavItem("apps", Icons.Default.Apps, "应用")
}

@Composable
fun BottomNavigationBar(navController: NavHostController) {
    val items = listOf(BottomNavItem.Home, BottomNavItem.Timeline, BottomNavItem.Apps)
    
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
                        popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            )
        }
    }
}

@Composable
fun AppNavHost(
    navController: NavHostController,
    modifier: Modifier = Modifier,
    startDestination: String = BottomNavItem.Home.route
) {
    NavHost(navController = navController, startDestination = startDestination, modifier = modifier) {
        composable(BottomNavItem.Home.route) {
            HomeScreen(viewModel = viewModel(), onNavigateToSettings = { navController.navigate("settings") })
        }
        composable(BottomNavItem.Timeline.route) {
            TimelineScreen()
        }
        composable(BottomNavItem.Apps.route) {
            AppsScreen()
        }
        composable("settings") {
            SettingsScreen(onNavigateBack = { navController.popBackStack() })
        }
    }
}
