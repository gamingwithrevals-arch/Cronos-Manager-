package com.cronosmanager.app.ui.components

import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Arrangement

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
    val scrimBase = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
        IsLightTheme -> Color(0xFFF4F6FB)
        AppPrefs.amoled -> Color.Black
        else -> Color(0xFF0A0D16)
    }
    val frostTop = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface.copy(alpha = 0.96f)
        IsLightTheme -> Color.White.copy(alpha = 0.96f)
        AppPrefs.amoled -> Color(0xFF141720).copy(alpha = 0.95f)
        else -> Color(0xFF1A2030).copy(alpha = 0.95f)
    }
    val frostBottom = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface.copy(alpha = 0.98f)
        IsLightTheme -> Color(0xFFF6F8FC).copy(alpha = 0.98f)
        AppPrefs.amoled -> Color(0xFF0B0D13).copy(alpha = 0.97f)
        else -> Color(0xFF101522).copy(alpha = 0.97f)
    }
    val borderBrush = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        Brush.verticalGradient(listOf(SolidSurfaceRim, SolidSurfaceRim))
    } else if (IsLightTheme) {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.9f), Color(0xFF0F172A).copy(alpha = 0.12f)))
    } else {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.24f), Color.White.copy(alpha = 0.06f)))
    }
    val tabs = MainTab.entries
    val selectedIndex = tabs.indexOf(selected).coerceAtLeast(0)
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (MotionPrefs.enabled) {
            spring(dampingRatio = 0.74f, stiffness = 420f)
        } else {
            tween(0)
        },
        label = "navIndicator",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        scrimBase.copy(alpha = 0.62f),
                        scrimBase.copy(alpha = 0.92f),
                    ),
                ),
            )
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(elevation = 18.dp, shape = shape, clip = false)
                .clip(shape)
                .background(Brush.verticalGradient(listOf(frostTop, frostBottom)))
                .border(0.9.dp, borderBrush, shape),
        ) {
            // Soft blurred ambient sheen inside the frosted dock (iOS-style depth)
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .blur(20.dp)
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                CronosBlue.copy(alpha = if (IsLightTheme) 0.06f else 0.10f),
                                Color.Transparent,
                                CronosCyan.copy(alpha = if (IsLightTheme) 0.06f else 0.10f),
                            ),
                        ),
                    ),
            )

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            ) {
                val slotWidth = maxWidth / tabs.size
                val slotPx = with(LocalDensity.current) { slotWidth.toPx() }
                val pillShape = RoundedCornerShape(24.dp)

                Box(
                    modifier = Modifier
                        .width(slotWidth)
                        .height(48.dp)
                        .graphicsLayer {
                            translationX = animatedIndex * slotPx
                        }
                        .padding(horizontal = 2.dp)
                        .clip(pillShape)
                        .background(CronosBlue.copy(alpha = 0.24f))
                        .border(0.8.dp, CronosCyan.copy(alpha = 0.34f), pillShape),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tabs.forEach { tab ->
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
    val haptic = LocalHapticFeedback.current
    val tintColor by animateColorAsState(
        targetValue = if (selected) CronosCyan else TextSecondary,
        animationSpec = tween(170),
        label = "tabTint",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) TextPrimary else TextSecondary,
        animationSpec = tween(170),
        label = "tabLabel",
    )
    val iconScale by animateFloatAsState(
        targetValue = if (selected && MotionPrefs.enabled) 1.12f else 1f,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 460f),
        label = "tabIconScale",
    )

    Column(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .bounceClick(pressedScale = 0.92f) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(
                imageVector = tab.icon,
                contentDescription = tab.label,
                tint = tintColor,
                modifier = Modifier
                    .size(21.dp)
                    .graphicsLayer {
                        scaleX = iconScale
                        scaleY = iconScale
                    },
            )
            if (showBadge) {
                ActiveTaskDot(modifier = Modifier.align(Alignment.TopEnd))
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = tab.label,
            style = MaterialTheme.typography.labelSmall,
            color = labelColor,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun ActiveTaskDot(modifier: Modifier = Modifier) {
    val pulse = if (MotionPrefs.enabled) {
        rememberInfiniteTransition(label = "taskDot").animateFloat(
            initialValue = 0.82f,
            targetValue = 1.25f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "dotScale",
        ).value
    } else {
        1f
    }

    Box(
        modifier = modifier
            .size(7.dp)
            .graphicsLayer {
                scaleX = pulse
                scaleY = pulse
            }
            .clip(CircleShape)
            .background(Success),
    )
}

/** Vertical navigation rail for landscape phones, foldables, and tablets (screenWidthDp >= 600). */
@Composable
fun CronosNavRail(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    hasActiveTasks: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(28.dp)
    val bgColor = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
        IsLightTheme -> Color.White
        AppPrefs.amoled -> Color(0xFF0E1016)
        else -> Color(0xFF121723)
    }
    val borderColor = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurfaceRim
        IsLightTheme -> Color(0xFF0F172A).copy(alpha = 0.09f)
        else -> Color.White.copy(alpha = 0.11f)
    }
    val tabs = MainTab.entries

    Column(
        modifier = modifier
            .fillMaxHeight()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
            .width(76.dp)
            .clip(shape)
            .background(bgColor)
            .border(0.8.dp, borderColor, shape)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly,
    ) {
        tabs.forEach { tab ->
            val active = tab == selected
            val pillShape = RoundedCornerShape(18.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(pillShape)
                    .background(if (active) CronosBlue.copy(alpha = 0.22f) else Color.Transparent)
                    .border(
                        width = if (active) 0.8.dp else 0.dp,
                        color = if (active) CronosCyan.copy(alpha = 0.32f) else Color.Transparent,
                        shape = pillShape,
                    )
                    .padding(vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                BottomNavItem(
                    tab = tab,
                    selected = active,
                    showBadge = tab == MainTab.Tasks && hasActiveTasks,
                    onClick = { onSelect(tab) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
