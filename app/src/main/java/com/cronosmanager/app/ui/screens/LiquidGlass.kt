package com.cronosmanager.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim

fun Modifier.liquidGlass(radius: Dp = 22.dp, glow: Color = CronosBlue): Modifier {
    val shape = RoundedCornerShape(radius)
    return when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> this
            .clip(shape)
            .background(SolidSurface)
            .border(0.8.dp, SolidSurfaceRim, shape)

        IsLightTheme -> this
            .clip(shape)
            .background(Color.White.copy(alpha = 0.90f))
            .border(
                width = 0.9.dp,
                color = if (glow == CronosBlue) Color(0xFF0F172A).copy(alpha = 0.09f) else glow.copy(alpha = 0.30f),
                shape = shape,
            )

        AppPrefs.amoled -> this
            .clip(shape)
            .background(Color(0xFF0D0F14).copy(alpha = 0.86f))
            .border(
                width = 0.8.dp,
                color = if (glow == CronosBlue) Color.White.copy(alpha = 0.09f) else glow.copy(alpha = 0.24f),
                shape = shape,
            )

        else -> this
            .clip(shape)
            .background(Color(0xFF111622).copy(alpha = 0.86f))
            .border(
                width = 0.8.dp,
                color = if (glow == CronosBlue) Color.White.copy(alpha = 0.10f) else glow.copy(alpha = 0.24f),
                shape = shape,
            )
    }
}
