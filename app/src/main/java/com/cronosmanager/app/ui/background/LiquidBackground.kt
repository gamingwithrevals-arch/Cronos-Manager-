package com.cronosmanager.app.ui.background

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan

private val BaseGradient = listOf(
    Color(0xFF070A10),
    Color(0xFF05070C),
    Color(0xFF030508),
)

@Composable
fun LiquidBackground(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") animate: Boolean = true,
) {
    val topGlow = CronosBlue.copy(alpha = 0.14f)
    val sideGlow = CronosCyan.copy(alpha = 0.08f)

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = BaseGradient,
                startY = 0f,
                endY = size.height,
            ),
        )

        val span = size.minDimension
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(topGlow, topGlow.copy(alpha = 0.04f), Color.Transparent),
                center = Offset(size.width * 0.22f, size.height * 0.08f),
                radius = span * 0.85f,
            ),
            radius = span * 0.85f,
            center = Offset(size.width * 0.22f, size.height * 0.08f),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(sideGlow, Color.Transparent),
                center = Offset(size.width * 0.88f, size.height * 0.28f),
                radius = span * 0.65f,
            ),
            radius = span * 0.65f,
            center = Offset(size.width * 0.88f, size.height * 0.28f),
        )
    }
}
