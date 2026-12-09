package com.cronoszip.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cronoszip.app.data.AppPrefs
import com.cronoszip.app.data.ThemeMode
import com.cronoszip.app.ui.components.GlassCard
import com.cronoszip.app.ui.components.ScreenHeader
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary
import com.cronoszip.app.viewmodel.CronosViewModel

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
            title = "Theme & colours",
            subtitle = "Palette, AMOLED black & liquid background motion",
            onBack = onBack,
        )

        ThemeMode.entries.forEach { mode ->
            val selected = mode == currentMode
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { AppPrefs.setTheme(context, mode) },
                glow = if (selected) CronosCyan else Color.Transparent,
                contentPadding = PaddingValues(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(mode.label, style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(3.dp))
                        Text(mode.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    if (selected) {
                        Spacer(Modifier.width(12.dp))
                        Box(
                            modifier = Modifier.size(28.dp).clip(CircleShape).background(CronosCyan.copy(alpha = 0.20f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                        }
                    }
                }

                if (mode == ThemeMode.Custom) {
                    Spacer(Modifier.height(14.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(customSwatches) { argb ->
                            val picked = argb == currentColor
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Color(argb))
                                    .border(
                                        width = if (picked) 2.5.dp else 1.dp,
                                        color = if (picked) Color.White else Color.White.copy(alpha = 0.25f),
                                        shape = CircleShape,
                                    )
                                    .clickable { AppPrefs.setTheme(context, ThemeMode.Custom, argb) },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (picked) Icon(Icons.Rounded.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { AppPrefs.setAmoled(context, !AppPrefs.amoled) }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("AMOLED black", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text("Pure #000000 canvas behind every screen.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = AppPrefs.amoled, onCheckedChange = { AppPrefs.setAmoled(context, it) })
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.updateSettings(settings.copy(animations = !settings.animations)) }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Liquid background motion", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text("Animate the background waves and glow.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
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
