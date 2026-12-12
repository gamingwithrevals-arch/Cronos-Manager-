package com.cronoszip.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cronoszip.app.data.AppPrefs
import com.cronoszip.app.data.ThemeMode
import com.cronoszip.app.ui.theme.CronosBlue
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.SolidSurface
import com.cronoszip.app.ui.theme.SolidSurfaceRim
import com.cronoszip.app.ui.theme.Success
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary

enum class MainTab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Rounded.Home),
    Browse("Browse", Icons.Rounded.Folder),
    Tasks("Tasks", Icons.Rounded.Sync),
    Settings("Settings", Icons.Rounded.Settings),
}

@Composable
fun BottomNav(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    hasActiveTasks: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(32.dp)
    val bgColor = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
        AppPrefs.amoled -> Color(0xFF0E1016)
        else -> Color(0xFF121723)
    }
    val borderColor = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        SolidSurfaceRim
    } else {
        Color.White.copy(alpha = 0.11f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .clip(shape)
            .background(bgColor)
            .border(0.8.dp, borderColor, shape)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MainTab.entries.forEach { tab ->
            BottomNavItem(
                tab = tab,
                selected = tab == selected,
                showBadge = tab == MainTab.Tasks && hasActiveTasks,
                onClick = { onSelect(tab) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BottomNavItem(
    tab: MainTab,
    selected: Boolean,
    showBadge: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val pillShape = RoundedCornerShape(24.dp)
    val pillColor by animateColorAsState(
        targetValue = if (selected) CronosBlue.copy(alpha = 0.22f) else Color.Transparent,
        animationSpec = tween(160),
        label = "tabPill",
    )
    val tintColor by animateColorAsState(
        targetValue = if (selected) CronosCyan else TextSecondary,
        animationSpec = tween(160),
        label = "tabTint",
    )

    Column(
        modifier = modifier
            .clip(pillShape)
            .background(pillColor)
            .bounceClick(pressedScale = 0.94f, onClick = onClick)
            .padding(vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(
                imageVector = tab.icon,
                contentDescription = tab.label,
                tint = tintColor,
                modifier = Modifier.size(21.dp),
            )
            if (showBadge) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Success),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = tab.label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) TextPrimary else TextSecondary,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}
