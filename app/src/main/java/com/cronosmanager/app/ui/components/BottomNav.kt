package com.cronosmanager.app.ui.components

import kotlin.math.abs
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.HazeStyle
import androidx.compose.ui.draw.shadow
import androidx.compose.runtime.remember
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import dev.chrisbanes.haze.HazeState

enum class MainTab(
    val label: String,
    val icon: ImageVector,
) {
    Home("Home", Icons.Rounded.Home),
    Browse("Browse", Icons.Rounded.Folder),
    Tasks("Tasks", Icons.Rounded.Sync),
    Settings("Settings", Icons.Rounded.Settings),
}

/**
 * Unified floating smoked-blur full-capsule pill dock for Portrait phones,
 * Landscape phones, Foldables, and Tablets. Always bottom-centered for thumb reach.
 */
@Composable
fun BottomNav(
    selected: MainTab,
    onSelect: (MainTab) -> Unit,
    hasActiveTasks: Boolean = false,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier,
) {
    val cfg = LocalConfiguration.current
    val isWide = cfg.screenWidthDp >= 600
    val isCompactHeight = cfg.screenHeightDp < 480
    val inlineLabels = isWide
    val itemHeight = when {
        isWide && isCompactHeight -> 42.dp
        isWide -> 46.dp
        else -> 48.dp
    }
    val dockMaxWidth = when {
        isWide && !isCompactHeight -> 468.dp
        isWide -> 420.dp
        else -> 440.dp
    }
    val shape = CircleShape
    val dockHazeStyle = remember(IsLightTheme, AppPrefs.themeMode, SolidSurface) {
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
        HazeStyle(
            backgroundColor = blurBg,
            tints = listOf(HazeTint(blurTintColor)),
            blurRadius = 20.dp,
        )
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
    val animatedIndexState = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosLiquidSpring() else tween(0),
        label = "navIndicator",
    )

    val dockSurfaceMod = if (hazeState != null && AppPrefs.themeMode != ThemeMode.PureMaterial) {
        Modifier
            .widthIn(max = dockMaxWidth)
            .fillMaxWidth()
            .shadow(elevation = if (IsLightTheme) 14.dp else 18.dp, shape = shape, clip = false)
            .clip(shape)
            .hazeChild(state = hazeState, style = dockHazeStyle)
            .border(1.dp, borderBrush, shape)
    } else {
        Modifier
            .widthIn(max = dockMaxWidth)
            .fillMaxWidth()
            .shadow(elevation = if (IsLightTheme) 14.dp else 18.dp, shape = shape, clip = false)
            .clip(shape)
            .background(fallbackBg)
            .border(1.dp, borderBrush, shape)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .displayCutoutPadding()
            .navigationBarsPadding()
            .padding(
                horizontal = if (isWide) 24.dp else 18.dp,
                vertical = if (isCompactHeight) 6.dp else 8.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(modifier = dockSurfaceMod) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 5.dp, vertical = 5.dp),
            ) {
                val slotWidth = maxWidth / tabs.size
                val slotPx = with(LocalDensity.current) { slotWidth.toPx() }

                Box(
                    modifier = Modifier
                        .width(slotWidth)
                        .height(itemHeight)
                        .graphicsLayer {
                            val idx = animatedIndexState.value
                            translationX = idx * slotPx
                            if (MotionPrefs.enabled) {
                                val travel = abs(selectedIndex.toFloat() - idx)
                                scaleX = 1f + (travel * 0.08f).coerceAtMost(0.14f)
                                scaleY = 1f - (travel * 0.04f).coerceAtMost(0.06f)
                            }
                        }
                        .padding(horizontal = 2.dp)
                        .clip(CircleShape)
                        .background(CronosBlue.copy(alpha = 0.24f))
                        .border(0.8.dp, CronosCyan.copy(alpha = 0.34f), CircleShape),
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
                            inlineLabel = inlineLabels,
                            onClick = { onSelect(tab) },
                            modifier = Modifier
                                .weight(1f)
                                .height(itemHeight),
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
    inlineLabel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val tintColor by animateColorAsState(
        targetValue = if (selected) CronosCyan else TextSecondary,
        animationSpec = CronosMotion.fastTween(),
        label = "tabTint",
    )
    val labelColor by animateColorAsState(
        targetValue = if (selected) TextPrimary else TextSecondary,
        animationSpec = CronosMotion.fastTween(),
        label = "tabLabel",
    )
    val iconScaleState = animateFloatAsState(
        targetValue = if (selected && MotionPrefs.enabled) 1.10f else 1f,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosMicroSpring() else tween(0),
        label = "tabIconScale",
    )

    if (inlineLabel) {
        Row(
            modifier = modifier
                .clip(CircleShape)
                .bounceClick(pressedScale = 0.93f) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Box {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tab.label,
                    tint = tintColor,
                    modifier = Modifier
                        .size(19.dp)
                        .graphicsLayer {
                            val s = iconScaleState.value
                            scaleX = s
                            scaleY = s
                        },
                )
                if (showBadge) {
                    ActiveTaskDot(modifier = Modifier.align(Alignment.TopEnd))
                }
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = tab.label,
                style = MaterialTheme.typography.labelMedium,
                color = labelColor,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    } else {
        Column(
            modifier = modifier
                .clip(CircleShape)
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
                            val s = iconScaleState.value
                            scaleX = s
                            scaleY = s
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
}

@Composable
private fun ActiveTaskDot(modifier: Modifier = Modifier) {
    val pulseState = if (MotionPrefs.enabled) {
        rememberInfiniteTransition(label = "taskDot").animateFloat(
            initialValue = 0.82f,
            targetValue = 1.25f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "dotScale",
        )
    } else {
        null
    }

    Box(
        modifier = modifier
            .size(7.dp)
            .graphicsLayer {
                val p = pulseState?.value ?: 1f
                scaleX = p
                scaleY = p
            }
            .clip(CircleShape)
            .background(Success),
    )
}
