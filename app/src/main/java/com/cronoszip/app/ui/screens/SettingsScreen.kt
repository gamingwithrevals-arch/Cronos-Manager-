package com.cronoszip.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronoszip.app.BuildConfig
import com.cronoszip.app.data.AppPrefs
import com.cronoszip.app.data.HistoryEntry
import com.cronoszip.app.ui.components.GlassCard
import com.cronoszip.app.ui.components.PrimaryButton
import com.cronoszip.app.ui.components.ScreenHeader
import com.cronoszip.app.ui.components.SecondaryButton
import com.cronoszip.app.ui.components.StatusPill
import com.cronoszip.app.ui.theme.CronosBlue
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.Danger
import com.cronoszip.app.ui.theme.GlassWhite
import com.cronoszip.app.ui.theme.Success
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary
import com.cronoszip.app.util.formatBytes
import com.cronoszip.app.util.formatTime
import com.cronoszip.app.util.hasStorageAccess
import com.cronoszip.app.util.requestAllFilesAccess
import com.cronoszip.app.viewmodel.CronosViewModel
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    viewModel: CronosViewModel,
    onOpenTheme: () -> Unit,
    onOpenUpdate: () -> Unit,
) {
    val settings = viewModel.settings
    val history = viewModel.history
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var storageGranted by remember { mutableStateOf(hasStorageAccess(context)) }
    var confirmClear by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) storageGranted = hasStorageAccess(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ScreenHeader(
                title = "Settings",
                subtitle = "Appearance, browsing, extraction safety & updates",
            )
        }

        item {
            GlassCard(glow = CronosBlue, contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Memory, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Extraction engine", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                        Text(
                            if (viewModel.engineAvailable) "Rust core loaded and ready" else "Native library is unavailable in this build",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    StatusPill(
                        text = if (viewModel.engineAvailable) "Ready" else "Unavailable",
                        color = if (viewModel.engineAvailable) Success else Danger,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text("Version ${viewModel.appVersion} (code ${viewModel.appVersionCode})", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Storage, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("All files access", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(
                            if (storageGranted) "File access is enabled." else "Grant access to browse files outside the app folder.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    if (storageGranted) StatusPill("Granted", Success)
                    else SecondaryButton("Grant access", onClick = { requestAllFilesAccess(context) })
                }
            }
        }

        item { SectionTitle("Appearance & browsing") }
        item {
            GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                ThemeEntryRow(onClick = onOpenTheme)
                Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
                SettingSwitch(
                    title = "Show hidden files",
                    detail = "Display dot-files and hidden folders in Browse.",
                    checked = AppPrefs.showHidden,
                    onCheckedChange = { AppPrefs.setShowHidden(context, it) },
                )
                SettingSwitch(
                    title = "AMOLED black",
                    detail = "Use a pure black background throughout the app.",
                    checked = AppPrefs.amoled,
                    onCheckedChange = { AppPrefs.setAmoled(context, it) },
                )
                SettingSwitch(
                    title = "Liquid background motion",
                    detail = "Animate the background waves and glow.",
                    checked = settings.animations,
                    onCheckedChange = { viewModel.updateSettings(settings.copy(animations = it)) },
                    last = true,
                )
            }
        }

        item { SectionTitle("Space safety") }
        item {
            GlassCard(contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(9.dp))
                    Text("Always keep free", style = MaterialTheme.typography.titleMedium, color = TextPrimary, modifier = Modifier.weight(1f))
                    Text("${settings.keepFreeGb} GB", style = MaterialTheme.typography.titleMedium, color = CronosCyan, fontWeight = FontWeight.Bold)
                }
                Text("Extraction stops before the device runs out of space.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Slider(
                    value = settings.keepFreeGb.toFloat(),
                    onValueChange = { value ->
                        val gb = value.roundToInt().coerceIn(1, 50)
                        if (gb != settings.keepFreeGb) viewModel.updateSettings(settings.copy(keepFreeGb = gb))
                    },
                    valueRange = 1f..50f,
                    steps = 48,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("1 GB", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text("Reserve ${formatBytes(settings.keepFreeBytes)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Text("50 GB", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
            }
        }

        item { SectionTitle("Extraction defaults") }
        item {
            GlassCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
                SettingSwitch(
                    title = "Keep archives by default",
                    detail = "Keep the original archive after extraction.",
                    checked = settings.keepArchiveByDefault,
                    onCheckedChange = { viewModel.updateSettings(settings.copy(keepArchiveByDefault = it)) },
                )
                SettingSwitch(
                    title = "Verify before extracting",
                    detail = "Check archive data before writing extracted files.",
                    checked = settings.verifyFirstByDefault,
                    onCheckedChange = { viewModel.updateSettings(settings.copy(verifyFirstByDefault = it)) },
                    last = true,
                )
            }
        }

        item { SectionTitle("Recent archives", trailing = history.size.toString()) }
        if (history.isEmpty()) {
            item {
                GlassCard(contentPadding = PaddingValues(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.History, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Checked archives will appear here.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                }
            }
        } else {
            items(history, key = { it.path }) { entry ->
                HistoryRow(entry = entry, onClick = { viewModel.checkArchive(entry.path) })
            }
            item {
                SecondaryButton(
                    text = "Clear history",
                    icon = Icons.Rounded.DeleteOutline,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { confirmClear = true },
                )
            }
        }

        item { SectionTitle("About & updates") }
        item {
            GlassCard(contentPadding = PaddingValues(18.dp)) {
                Text("Cronos Manager", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Text("CronosZip ${BuildConfig.VERSION_NAME} · Local file management and extraction", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Spacer(Modifier.height(10.dp))
                Text(
                    "Archives stay on this device. The extraction engine checks free space and archive integrity before processing.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(14.dp))
                PrimaryButton("Check for updates", modifier = Modifier.fillMaxWidth(), onClick = onOpenUpdate)
            }
        }
    }

    if (confirmClear) {
        Dialog(onDismissRequest = { confirmClear = false }) {
            GlassCard(glow = Danger) {
                Text("Clear recent archives?", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text("This clears the list only. Archive files will not be changed.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Cancel", Modifier.weight(1f), onClick = { confirmClear = false })
                    PrimaryButton("Clear", Modifier.weight(1f), onClick = {
                        confirmClear = false
                        viewModel.clearHistory()
                    })
                }
            }
        }
    }
}

@Composable
private fun ThemeEntryRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Palette, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Theme & colours", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(AppPrefs.themeMode.label, style = MaterialTheme.typography.bodySmall, color = CronosCyan)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SectionTitle(title: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelSmall, color = CronosCyan)
    }
}

@Composable
private fun SettingSwitch(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    last: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onCheckedChange(!checked) }.padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
    if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
}

@Composable
private fun HistoryRow(entry: HistoryEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(GlassWhite.copy(alpha = 0.035f))
            .clickable(onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.History, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${entry.status} · ${formatTime(entry.timestamp)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(8.dp))
        Text(entry.format.uppercase(), style = MaterialTheme.typography.labelSmall, color = if (entry.status.startsWith("Extracted")) Success else CronosCyan)
    }
}
