package com.cronosmanager.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.viewmodel.CronosViewModel
import com.cronosmanager.app.ui.components.staggeredEntrance

private val customSwatches = listOf(
    0xFF2F7CFF.toInt(),
    0xFF00C2FF.toInt(),
    0xFF7C4DFF.toInt(),
    0xFFFF4D8D.toInt(),
    0xFFFF6B6B.toInt(),
    0xFFFF9F43.toInt(),
    0xFF4ADE80.toInt(),
    0xFF14B8A6.toInt(),
)

@Composable
fun ThemeScreen(
    viewModel: CronosViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val currentMode = AppPrefs.themeMode
    val currentColor = AppPrefs.customThemeColor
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
            subtitle = "Palette, AMOLED canvas & transitions",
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
                        text = if (AppPrefs.amoled) "AMOLED pitch-black canvas" else "Tonal dark canvas",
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
                    .background(Color.White.copy(alpha = 0.08f)),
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
                    Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.07f)))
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
                                .background(if (selected) CronosCyan.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f))
                                .border(
                                    0.8.dp,
                                    if (selected) CronosCyan else Color.White.copy(alpha = 0.14f),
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
                                            color = if (picked) Color.White else Color.White.copy(alpha = 0.22f),
                                            shape = CircleShape,
                                        )
                                        .bounceClick(pressedScale = 0.90f) {
                                            AppPrefs.setTheme(context, ThemeMode.Custom, argb)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (picked) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        SectionLabel("Display & Motion")
        GlassCard(modifier = Modifier.staggeredEntrance(2), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .bounceClick(pressedScale = 0.98f) { AppPrefs.setAmoled(context, !AppPrefs.amoled) }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("AMOLED black", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("True #000000 canvas behind every screen.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = AppPrefs.amoled, onCheckedChange = { AppPrefs.setAmoled(context, it) })
            }
            Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.07f)))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .bounceClick(pressedScale = 0.98f) { viewModel.updateSettings(settings.copy(animations = !settings.animations)) }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Screen transitions", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text("Smooth slide animations between screens.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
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
