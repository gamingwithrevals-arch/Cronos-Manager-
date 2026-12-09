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

/** True translucent frosted glass modifier matching GlassCard across Browse and all sub-screens. */
fun Modifier.liquidGlass(radius: Dp = 22.dp, glow: Color = CronosBlue): Modifier {
    val shape = RoundedCornerShape(radius)
    return when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> this
            .clip(shape)
            .background(SolidSurface)
            .border(1.dp, SolidSurfaceRim, shape)

        AppPrefs.amoled -> this
            .clip(shape)
            .background(Color(0xFF0D0F14).copy(alpha = 0.90f))
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.04f),
                        glow.copy(alpha = 0.24f),
                    ),
                ),
                shape = shape,
            )

        else -> this
            .clip(shape)
            .background(Color(0xFF0A0D14).copy(alpha = 0.36f))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.12f),
                        Color.White.copy(alpha = 0.04f),
                    ),
                ),
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.28f),
                        Color.White.copy(alpha = 0.07f),
                        glow.copy(alpha = 0.28f),
                    ),
                ),
                shape = shape,
            )
    }
}
