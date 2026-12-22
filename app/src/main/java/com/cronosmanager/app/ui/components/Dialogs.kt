package com.cronosmanager.app.ui.components

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim
import com.cronosmanager.app.ui.theme.IsLightTheme

@Composable
fun SolidDialogCard(
    modifier: Modifier = Modifier,
    glow: Color = CronosBlue,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(26.dp)
    val view = LocalView.current
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply {
                blurBehindRadius = 44
            }
        }
    }
    val bg = when {
        AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
        IsLightTheme -> Color(0xFFFAFBFD).copy(alpha = 0.98f)
        AppPrefs.amoled -> Color(0xFF0E0F13).copy(alpha = 0.97f)
        else -> Color(0xFF13151C).copy(alpha = 0.97f)
    }
    val rim = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        SolidSurfaceRim
    } else if (IsLightTheme) {
        Color(0xFF0F172A).copy(alpha = 0.14f)
    } else {
        Color.White.copy(alpha = 0.20f)
    }
    Column(
        modifier = modifier
            .widthIn(max = 380.dp)
            .clip(shape)
            .background(bg)
            .border(0.8.dp, rim, shape)
            .padding(20.dp),
        content = content,
    )
}
