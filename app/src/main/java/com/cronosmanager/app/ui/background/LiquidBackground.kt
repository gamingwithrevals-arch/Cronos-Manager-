package com.cronosmanager.app.ui.background

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.IsLightTheme

private val DarkBaseGradient = listOf(
    Color(0xFF070A10),
    Color(0xFF05070C),
    Color(0xFF030508),
)

private val LightBaseGradient = listOf(
    Color(0xFFF8FAFE),
    Color(0xFFF2F6FC),
    Color(0xFFECF2FA),
)

@Composable
fun LiquidBackground(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") animate: Boolean = true,
) {
    val light = IsLightTheme
    val baseGradient = if (light) LightBaseGradient else DarkBaseGradient
    val topGlow = CronosBlue.copy(alpha = if (light) 0.11f else 0.14f)
    val sideGlow = CronosCyan.copy(alpha = if (light) 0.08f else 0.08f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val verticalBrush = Brush.verticalGradient(
                    colors = baseGradient,
                    startY = 0f,
                    endY = size.height,
                )
                val span = size.minDimension
                val topCenter = Offset(size.width * 0.22f, size.height * 0.08f)
                val topRadius = span * 0.85f
                val topBrush = Brush.radialGradient(
                    colors = listOf(topGlow, topGlow.copy(alpha = 0.03f), Color.Transparent),
                    center = topCenter,
                    radius = topRadius,
                )
                val sideCenter = Offset(size.width * 0.88f, size.height * 0.28f)
                val sideRadius = span * 0.65f
                val sideBrush = Brush.radialGradient(
                    colors = listOf(sideGlow, Color.Transparent),
                    center = sideCenter,
                    radius = sideRadius,
                )
                onDrawBehind {
                    drawRect(brush = verticalBrush)
                    drawCircle(brush = topBrush, radius = topRadius, center = topCenter)
                    drawCircle(brush = sideBrush, radius = sideRadius, center = sideCenter)
                }
            },
    )
}
