package com.cronoszip.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cronoszip.app.data.AppPrefs
import com.cronoszip.app.data.ThemeMode
import com.cronoszip.app.ui.theme.CronosBlue
import com.cronoszip.app.ui.theme.SolidSurface
import com.cronoszip.app.ui.theme.SolidSurfaceRim

/** Unified card surface used across Browse, File Browser, and all panels to match GlassCard. */
fun Modifier.liquidGlass(radius: Dp = 22.dp, glow: Color = CronosBlue): Modifier {
    val shape = RoundedCornerShape(radius)
    return when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> this
            .clip(shape)
            .background(SolidSurface)
            .border(1.dp, SolidSurfaceRim, shape)

        AppPrefs.amoled -> this
            .clip(shape)
            .background(Color(0xFF0A0E17))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.22f),
                        Color.White.copy(alpha = 0.05f),
                        glow.copy(alpha = 0.28f),
                    ),
                ),
                shape = shape,
            )

        else -> this
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0E2340),
                        Color(0xFF0A1A30),
                        Color(0xFF071324),
                    ),
                ),
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.28f),
                        Color.White.copy(alpha = 0.06f),
                        glow.copy(alpha = 0.30f),
                    ),
                ),
                shape = shape,
            )
    }
}
