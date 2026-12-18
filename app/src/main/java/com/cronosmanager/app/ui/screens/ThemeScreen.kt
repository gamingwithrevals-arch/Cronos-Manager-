package com.cronosmanager.app.ui.screens

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.SectionLabel
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.staggeredEntrance
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.viewmodel.CronosViewModel
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private val customSwatches = listOf(
    0xFF2F7CFF.toInt(),
    0xFF00C2FF.toInt(),
    0xFF7C4DFF.toInt(),
    0xFFA855F7.toInt(),
    0xFFFF4D8D.toInt(),
    0xFFFF6B6B.toInt(),
    0xFFFF9F43.toInt(),
    0xFFFACC15.toInt(),
    0xFF4ADE80.toInt(),
    0xFF14B8A6.toInt(),
    0xFF0EA5E9.toInt(),
    0xFFEC4899.toInt(),
)

private val wheelHueColors = listOf(
    Color(0xFFFF0000),
    Color(0xFFFFFF00),
    Color(0xFF00FF00),
    Color(0xFF00FFFF),
    Color(0xFF0000FF),
    Color(0xFFFF00FF),
    Color(0xFFFF0000),
)

@Composable
fun ThemeScreen(
    viewModel: CronosViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val currentMode = AppPrefs.themeMode
    val currentColor = AppPrefs.customThemeColor
    val lightMode = AppPrefs.lightMode
    val settings = viewModel.settings

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader(
            title = "Appearance",
            subtitle = "Light & dark canvas, color wheel & transitions",
            onBack = onBack,
        )

        GlassCard(modifier = Modifier.staggeredEntrance(0), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Brush.linearGradient(listOf(CronosBlue, CronosCyan))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Archive, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = currentMode.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when {
                            lightMode -> "Light / White canvas"
                            AppPrefs.amoled -> "AMOLED pitch-black canvas"
                            else -> "Tonal dark canvas"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                StatusPill("Active", Success)
            }
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(GlassWhite.copy(alpha = 0.08f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))),
                )
            }
        }

        SectionLabel("Color Style")
        GlassCard(modifier = Modifier.staggeredEntrance(1), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            ThemeMode.entries.forEachIndexed { index, mode ->
                if (index > 0) {
                    Box(Modifier.fillMaxWidth().height(0.6.dp).background(GlassWhite.copy(alpha = 0.08f)))
                }
                val selected = mode == currentMode
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bounceClick(pressedScale = 0.98f) { AppPrefs.setTheme(context, mode) }
                        .padding(vertical = 12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = mode.label,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (selected) TextPrimary else TextPrimary.copy(alpha = 0.9f),
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(mode.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        Spacer(Modifier.width(12.dp))
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(if (selected) CronosCyan.copy(alpha = 0.22f) else GlassWhite.copy(alpha = 0.05f))
                                .border(
                                    0.8.dp,
                                    if (selected) CronosCyan else GlassWhite.copy(alpha = 0.16f),
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    if (mode == ThemeMode.Custom) {
                        Spacer(Modifier.height(12.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(customSwatches, key = { it }) { argb ->
                                val picked = argb == currentColor && currentMode == ThemeMode.Custom
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(Color(argb))
                                        .border(
                                            width = if (picked) 2.5.dp else 1.dp,
                                            color = if (picked) TextPrimary else GlassWhite.copy(alpha = 0.22f),
                                            shape = CircleShape,
                                        )
                                        .bounceClick(pressedScale = 0.9f) {
                                            AppPrefs.setCustomThemeColor(context, argb)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (picked) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        HsvColorWheelPicker(
                            colorArgb = currentColor,
                            onColorChanged = { argb -> AppPrefs.setCustomThemeColor(context, argb) },
                        )
                    }
                }
            }
        }

        SectionLabel("Surface & Motion")
        GlassCard(modifier = Modifier.staggeredEntrance(2), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Light mode (White theme)", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("Crisp white surfaces that adapt to your custom accent color.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = AppPrefs.lightMode,
                    onCheckedChange = { AppPrefs.setLightMode(context, it) },
                )
            }
            Box(Modifier.fillMaxWidth().height(0.6.dp).background(GlassWhite.copy(alpha = 0.08f)))
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("AMOLED black", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("True pitch-black backdrop for OLED displays.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = AppPrefs.amoled,
                    onCheckedChange = { AppPrefs.setAmoled(context, it) },
                )
            }
            Box(Modifier.fillMaxWidth().height(0.6.dp).background(GlassWhite.copy(alpha = 0.08f)))
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Smooth animations", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("Spring transitions across tabs, cards and sheets.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = settings.animations,
                    onCheckedChange = { viewModel.updateSettings(settings.copy(animations = it)) },
                )
            }
        }
    }
}

@Composable
private fun HsvColorWheelPicker(
    colorArgb: Int,
    onColorChanged: (Int) -> Unit,
) {
    val hsv = remember(colorArgb) {
        FloatArray(3).also { AndroidColor.colorToHSV(colorArgb, it) }
    }
    var hue by remember(colorArgb) { mutableFloatStateOf(hsv[0]) }
    var sat by remember(colorArgb) { mutableFloatStateOf(hsv[1]) }
    var value by remember(colorArgb) { mutableFloatStateOf(hsv[2].coerceIn(0.25f, 1f)) }

    fun emit(h: Float, s: Float, v: Float) {
        hue = h
        sat = s
        value = v
        onColorChanged(AndroidColor.HSVToColor(floatArrayOf(h, s, v)))
    }

    val hexLabel = remember(colorArgb) {
        String.format("#%06X", 0xFFFFFF and colorArgb)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Color wheel",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
                fontWeight = FontWeight.SemiBold,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(colorArgb))
                        .border(1.dp, GlassWhite.copy(alpha = 0.25f), CircleShape),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = hexLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .size(210.dp)
                .clip(CircleShape)
                .pointerInput(value) {
                    fun updateAt(pos: Offset) {
                        val r = size.width / 2f
                        val dx = pos.x - r
                        val dy = pos.y - r
                        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                        val newSat = (dist / r).coerceIn(0f, 1f)
                        val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                        val newHue = (angle + 360f) % 360f
                        emit(newHue, newSat, value)
                    }
                    detectTapGestures { offset -> updateAt(offset) }
                }
                .pointerInput(value) {
                    fun updateAt(pos: Offset) {
                        val r = size.width / 2f
                        val dx = pos.x - r
                        val dy = pos.y - r
                        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                        val newSat = (dist / r).coerceIn(0f, 1f)
                        val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                        val newHue = (angle + 360f) % 360f
                        emit(newHue, newSat, value)
                    }
                    detectDragGestures { change, _ ->
                        change.consume()
                        updateAt(change.position)
                    }
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)

                // Hue sweep gradient
                drawCircle(
                    brush = Brush.sweepGradient(wheelHueColors, center = center),
                    radius = radius,
                    center = center,
                )
                // White center radial fade for saturation
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White, Color.Transparent),
                        center = center,
                        radius = radius,
                    ),
                    radius = radius,
                    center = center,
                )
                // Darken overlay for brightness (value)
                if (value < 1f) {
                    drawCircle(
                        color = Color.Black.copy(alpha = (1f - value).coerceIn(0f, 0.75f)),
                        radius = radius,
                        center = center,
                    )
                }

                // Selector thumb
                val rad = hue * PI / 180.0
                val thumbX = center.x + (cos(rad) * sat * radius).toFloat()
                val thumbY = center.y + (sin(rad) * sat * radius).toFloat()
                val thumbCenter = Offset(thumbX, thumbY)

                drawCircle(
                    color = Color(colorArgb),
                    radius = 11.dp.toPx(),
                    center = thumbCenter,
                )
                drawCircle(
                    color = Color.White,
                    radius = 11.dp.toPx(),
                    center = thumbCenter,
                    style = Stroke(width = 2.5.dp.toPx()),
                )
                drawCircle(
                    color = Color.Black.copy(alpha = 0.35f),
                    radius = 12.5.dp.toPx(),
                    center = thumbCenter,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Brightness",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
            Spacer(Modifier.width(10.dp))
            Slider(
                value = value,
                onValueChange = { newV -> emit(hue, sat, newV.coerceIn(0.25f, 1f)) },
                valueRange = 0.25f..1f,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
