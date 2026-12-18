package com.cronosmanager.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode

private data class AccentSet(
    val blue: Color,
    val blueDeep: Color,
    val cyan: Color,
    val blueSoft: Color,
)

private val cronosDarkAccents = AccentSet(
    blue = Color(0xFF2F7CFF),
    blueDeep = Color(0xFF0B3D91),
    cyan = Color(0xFF35D6FF),
    blueSoft = Color(0xFF8FC2FF),
)

private val cronosLightAccents = AccentSet(
    blue = Color(0xFF2563EB),
    blueDeep = Color(0xFF1D4ED8),
    cyan = Color(0xFF0284C7),
    blueSoft = Color(0xFF3B82F6),
)

private fun customAccents(seed: Color, light: Boolean): AccentSet = if (light) {
    AccentSet(
        blue = seed,
        blueDeep = lerp(seed, Color.Black, 0.30f),
        cyan = lerp(seed, Color.Black, 0.14f),
        blueSoft = lerp(seed, Color.White, 0.25f),
    )
} else {
    AccentSet(
        blue = seed,
        blueDeep = lerp(seed, Color.Black, 0.45f),
        cyan = lerp(seed, Color.White, 0.25f),
        blueSoft = lerp(seed, Color.White, 0.55f),
    )
}

private fun materialAccents(scheme: ColorScheme, light: Boolean): AccentSet = AccentSet(
    blue = scheme.primary,
    blueDeep = scheme.primaryContainer,
    cyan = scheme.tertiary,
    blueSoft = if (light) lerp(scheme.primary, Color.Black, 0.15f) else lerp(scheme.primary, Color.White, 0.35f),
)

private fun applySurfaceTokens(light: Boolean) {
    IsLightTheme = light
    if (light) {
        Ink = Color(0xFFF6F8FC)
        InkBlue = Color(0xFFEDF2FA)
        NightBlue = Color(0xFFFFFFFF)
        GlassWhite = Color(0xFF0F172A)
        TextPrimary = Color(0xFF0F172A)
        TextSecondary = Color(0xFF475569)
    } else {
        Ink = Color(0xFF02060D)
        InkBlue = Color(0xFF061529)
        NightBlue = Color(0xFF081A30)
        GlassWhite = Color(0xFFFFFFFF)
        TextPrimary = Color(0xFFF2F7FF)
        TextSecondary = Color(0xFFA9BEDB)
    }
}

private fun applyAccents(set: AccentSet) {
    CronosBlue = set.blue
    CronosBlueDeep = set.blueDeep
    CronosCyan = set.cyan
    CronosBlueSoft = set.blueSoft
}

private fun cronosDarkScheme(): ColorScheme = darkColorScheme(
    primary = CronosBlue,
    onPrimary = Color(0xFFF2F7FF),
    primaryContainer = CronosBlueDeep,
    onPrimaryContainer = ColorTokens.onPrimaryContainer,
    secondary = CronosCyan,
    onSecondary = Color(0xFF02060D),
    secondaryContainer = Color(0xFF081A30),
    onSecondaryContainer = CronosBlueSoft,
    tertiary = CronosCyan,
    onTertiary = Color(0xFF02060D),
    background = Color(0xFF02060D),
    onBackground = Color(0xFFF2F7FF),
    surface = Color(0xFF081A30),
    onSurface = Color(0xFFF2F7FF),
    surfaceVariant = ColorTokens.surfaceVariant,
    onSurfaceVariant = Color(0xFFA9BEDB),
    surfaceTint = CronosBlue,
    outline = ColorTokens.outline,
    outlineVariant = ColorTokens.outlineVariant,
    error = Danger,
    onError = Color(0xFF02060D),
    errorContainer = ColorTokens.errorContainer,
    onErrorContainer = ColorTokens.onErrorContainer,
    scrim = Color(0xFF02060D),
)

private fun cronosLightScheme(): ColorScheme = lightColorScheme(
    primary = CronosBlue,
    onPrimary = Color.White,
    primaryContainer = lerp(CronosBlue, Color.White, 0.82f),
    onPrimaryContainer = CronosBlueDeep,
    secondary = CronosCyan,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8EFFA),
    onSecondaryContainer = Color(0xFF0F172A),
    tertiary = CronosCyan,
    onTertiary = Color.White,
    background = Color(0xFFF6F8FC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE9EEF6),
    onSurfaceVariant = Color(0xFF475569),
    surfaceTint = CronosBlue,
    outline = Color(0xFFCBD5E1),
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFDC2626),
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    scrim = Color(0xFF0F172A),
)

private fun buildTheme(
    context: Context,
    mode: ThemeMode,
    customArgb: Int,
    lightMode: Boolean,
): ColorScheme {
    applySurfaceTokens(lightMode)
    val baseScheme = { if (lightMode) cronosLightScheme() else cronosDarkScheme() }
    val defaultAccents = if (lightMode) cronosLightAccents else cronosDarkAccents

    return when (mode) {
        ThemeMode.Cronos -> {
            applyAccents(defaultAccents)
            baseScheme()
        }
        ThemeMode.Custom -> {
            applyAccents(customAccents(Color(customArgb), lightMode))
            baseScheme()
        }
        ThemeMode.PureMaterial -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val wallpaper = if (lightMode) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context)
                applyAccents(materialAccents(wallpaper, lightMode))
                SolidSurface = wallpaper.surfaceContainer
                SolidSurfaceRim = wallpaper.outlineVariant
                wallpaper
            } else {
                applyAccents(defaultAccents)
                SolidSurface = if (lightMode) Color.White else Color(0xFF081A30)
                SolidSurfaceRim = if (lightMode) Color(0xFFE2E8F0) else Color(0x33FFFFFF)
                baseScheme()
            }
        }
        ThemeMode.Material -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val wallpaper = if (lightMode) dynamicLightColorScheme(context) else dynamicDarkColorScheme(context)
                applyAccents(materialAccents(wallpaper, lightMode))
                wallpaper
            } else {
                applyAccents(defaultAccents)
                baseScheme()
            }
        }
    }
}

private object ColorTokens {
    val onPrimaryContainer = Color(0xFFD9E8FF)
    val surfaceVariant = Color(0xFF102238)
    val outline = Color(0xFF3A5478)
    val outlineVariant = Color(0xFF1C3350)
    val errorContainer = Color(0xFF4A1420)
    val onErrorContainer = Color(0xFFFFD9DD)
}

private val CronosShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityOrNull()
    else -> null
}

@Composable
fun CronosManagerTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    remember(context) { AppPrefs.load(context) }
    val mode = AppPrefs.themeMode
    val customArgb = AppPrefs.customThemeColor
    val lightMode = AppPrefs.lightMode
    val scheme = remember(context, mode, customArgb, lightMode) {
        buildTheme(context, mode, customArgb, lightMode)
    }

    SideEffect {
        val window = context.findActivityOrNull()?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = lightMode
        controller.isAppearanceLightNavigationBars = lightMode
    }

    MaterialTheme(
        colorScheme = scheme,
        typography = CronosTypography,
        shapes = CronosShapes,
        content = content,
    )
}
