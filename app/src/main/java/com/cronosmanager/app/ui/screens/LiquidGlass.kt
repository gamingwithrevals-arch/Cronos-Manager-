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
import com.cronosmanager.app.ui.components.cronosSpecularBorder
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
            .background(Color(0xFFF2F5FA).copy(alpha = 0.92f))
            .border(0.9.dp, cronosSpecularBorder(true), shape)

        else -> this
            .clip(shape)
            .background(Color(0xFF0A0A0D).copy(alpha = 0.84f))
            .border(0.9.dp, cronosSpecularBorder(false), shape)
    }
}
