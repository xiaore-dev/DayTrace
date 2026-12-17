package org.daytrace.android.presentation.components

import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.daytrace.android.presentation.theme.DayTraceSpacing

/**
 * 应用图标组件
 * 
 * 使用 PackageManager 加载真实应用图标。
 * 加载失败时显示默认图标。
 */
@Composable
fun AppIcon(
    packageName: String,
    modifier: Modifier = Modifier,
    size: AppIconSize = AppIconSize.Medium
) {
    val context = LocalContext.current
    val iconSize = when (size) {
        AppIconSize.Small -> DayTraceSpacing.IconSmall
        AppIconSize.Medium -> DayTraceSpacing.IconMedium
        AppIconSize.Large -> DayTraceSpacing.IconLarge
    }
    
    var appIcon by remember(packageName) {
        mutableStateOf<Bitmap?>(null)
    }
    
    LaunchedEffect(packageName) {
        try {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            val sizePx = iconSize.value.toInt()
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, sizePx, sizePx)
            drawable.draw(canvas)
            appIcon = bitmap
        } catch (e: PackageManager.NameNotFoundException) {
            appIcon = null
        }
    }
    
    Box(
        modifier = modifier
            .size(iconSize)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        if (appIcon != null) {
            Image(
                bitmap = appIcon!!.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(iconSize)
            )
        } else {
            Icon(
                imageVector = Icons.Default.Android,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(iconSize * 0.6f)
            )
        }
    }
}

enum class AppIconSize {
    Small,   // 24dp
    Medium,  // 32dp
    Large    // 48dp
}

/**
 * 应用图标 + 名称组件
 */
@Composable
fun AppIconWithName(
    packageName: String,
    appName: String? = null,
    modifier: Modifier = Modifier,
    iconSize: AppIconSize = AppIconSize.Medium
) {
    val context = LocalContext.current
    val displayName = appName ?: remember(packageName) {
        try {
            context.packageManager.getApplicationLabel(
                context.packageManager.getApplicationInfo(packageName, 0)
            ).toString()
        } catch (e: Exception) {
            packageName.substringAfterLast(".")
        }
    }
    
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AppIcon(
            packageName = packageName,
            size = iconSize
        )
        
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = displayName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1
            )
        }
    }
}
