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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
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
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(32.dp)
    val blurBg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
        IsLightTheme -> Color(0xFFF2F5FA)
        else -> Color.Black
    }
    val blurTintColor = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface.copy(alpha = 0.92f)
        IsLightTheme -> Color(0xFFF2F5FA).copy(alpha = 0.72f)
        else -> Color.Black.copy(alpha = 0.44f)
    }
    val fallbackBg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface.copy(alpha = 0.95f)
        IsLightTheme -> Color(0xFFF2F5FA).copy(alpha = 0.92f)
        else -> Color(0xFF0A0A0D).copy(alpha = 0.84f)
    }
    val borderBrush = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        Brush.verticalGradient(listOf(SolidSurfaceRim, SolidSurfaceRim))
    } else if (IsLightTheme) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF0F172A).copy(alpha = 0.18f),
                Color(0xFF0F172A).copy(alpha = 0.08f),
                Color(0xFF0F172A).copy(alpha = 0.20f),
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.36f),
                Color.White.copy(alpha = 0.10f),
                Color.White.copy(alpha = 0.24f),
            ),
        )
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

    val dockSurfaceMod = if (hazeState != null) {
        Modifier
            .fillMaxWidth()
            .shadow(elevation = if (IsLightTheme) 14.dp else 18.dp, shape = shape, clip = false)
            .clip(shape)
            .hazeChild(
                state = hazeState,
                style = HazeStyle(
                    backgroundColor = blurBg,
                    tints = listOf(HazeTint(blurTintColor)),
                    blurRadius = 20.dp,
                ),
            )
            .border(1.dp, borderBrush, shape)
    } else {
        Modifier
            .fillMaxWidth()
            .shadow(elevation = if (IsLightTheme) 14.dp else 18.dp, shape = shape, clip = false)
            .clip(shape)
            .background(fallbackBg)
            .border(1.dp, borderBrush, shape)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 8.dp),
    ) {
        Box(modifier = dockSurfaceMod) {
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
                            modifier = Modifier.weight(1f).height(48.dp),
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
            .clip(RoundedCornerShape(24.dp))
            .bounceClick(pressedScale = 0.92f) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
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

/** Floating smoked-blur vertical dock for landscape phones, foldables, and tablets (screenWidthDp >= 600). */
@Composable
fun CronosNavRail(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    hasActiveTasks: Boolean = false,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(30.dp)
    val blurBg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
        IsLightTheme -> Color(0xFFF2F5FA)
        else -> Color.Black
    }
    val blurTintColor = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface.copy(alpha = 0.92f)
        IsLightTheme -> Color(0xFFF2F5FA).copy(alpha = 0.72f)
        else -> Color.Black.copy(alpha = 0.44f)
    }
    val fallbackBg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface.copy(alpha = 0.95f)
        IsLightTheme -> Color(0xFFF2F5FA).copy(alpha = 0.92f)
        else -> Color(0xFF0A0A0D).copy(alpha = 0.84f)
    }
    val borderBrush = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        Brush.verticalGradient(listOf(SolidSurfaceRim, SolidSurfaceRim))
    } else if (IsLightTheme) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF0F172A).copy(alpha = 0.18f),
                Color(0xFF0F172A).copy(alpha = 0.08f),
                Color(0xFF0F172A).copy(alpha = 0.20f),
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.36f),
                Color.White.copy(alpha = 0.10f),
                Color.White.copy(alpha = 0.24f),
            ),
        )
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
        label = "railIndicator",
    )

    val railSurfaceMod = if (hazeState != null) {
        Modifier
            .width(74.dp)
            .heightIn(max = 336.dp)
            .fillMaxHeight()
            .shadow(elevation = if (IsLightTheme) 14.dp else 18.dp, shape = shape, clip = false)
            .clip(shape)
            .hazeChild(
                state = hazeState,
                style = HazeStyle(
                    backgroundColor = blurBg,
                    tints = listOf(HazeTint(blurTintColor)),
                    blurRadius = 20.dp,
                ),
            )
            .border(1.dp, borderBrush, shape)
    } else {
        Modifier
            .width(74.dp)
            .heightIn(max = 336.dp)
            .fillMaxHeight()
            .shadow(elevation = if (IsLightTheme) 14.dp else 18.dp, shape = shape, clip = false)
            .clip(shape)
            .background(fallbackBg)
            .border(1.dp, borderBrush, shape)
    }

    Box(
        modifier = modifier
            .fillMaxHeight()
            .displayCutoutPadding()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(start = 10.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = railSurfaceMod) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth()
                    .padding(horizontal = 5.dp, vertical = 6.dp),
            ) {
                val slotHeight = maxHeight / tabs.size
                val slotPx = with(LocalDensity.current) { slotHeight.toPx() }
                val pillShape = RoundedCornerShape(22.dp)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(slotHeight)
                        .graphicsLayer {
                            translationY = animatedIndex * slotPx
                        }
                        .padding(vertical = 2.dp)
                        .clip(pillShape)
                        .background(CronosBlue.copy(alpha = 0.24f))
                        .border(0.8.dp, CronosCyan.copy(alpha = 0.34f), pillShape),
                )

                Column(
                    modifier = Modifier.fillMaxHeight().fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    tabs.forEach { tab ->
                        BottomNavItem(
                            tab = tab,
                            selected = tab == selected,
                            showBadge = tab == MainTab.Tasks && hasActiveTasks,
                            onClick = { onSelect(tab) },
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}
