package com.cronosmanager.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim

@Composable
fun SolidDialogCard(
    modifier: Modifier = Modifier,
    glow: Color = CronosBlue,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    val bg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
        IsLightTheme -> Color(0xFFF6F8FC).copy(alpha = 0.98f)
        AppPrefs.amoled -> Color(0xFF0C0E13).copy(alpha = 0.97f)
        else -> Color(0xFF10131B).copy(alpha = 0.97f)
    }
    val rim = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        SolidSurfaceRim
    } else {
        glow.copy(alpha = 0.26f)
    }
    Column(
        modifier = modifier
            .widthIn(max = 380.dp)
            .clip(shape)
            .background(bg)
            .border(0.9.dp, rim, shape)
            .padding(20.dp),
        content = content,
    )
}
