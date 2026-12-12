package com.cronoszip.app.ui.screens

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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronoszip.app.data.CheckData
import com.cronoszip.app.ui.components.GlassCard
import com.cronoszip.app.ui.components.GlassChip
import com.cronoszip.app.ui.components.CronosBottomSheet
import com.cronoszip.app.ui.components.PlanBar
import com.cronoszip.app.ui.components.PrimaryButton
import com.cronoszip.app.ui.components.ScreenHeader
import com.cronoszip.app.ui.components.SecondaryButton
import com.cronoszip.app.ui.components.SectionLabel
import com.cronoszip.app.ui.components.StatusPill
import com.cronoszip.app.ui.theme.CronosBlue
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.Danger
import com.cronoszip.app.ui.theme.GlassWhite
import com.cronoszip.app.ui.theme.Success
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary
import com.cronoszip.app.ui.theme.Warning
import com.cronoszip.app.util.formatBytes
import com.cronoszip.app.util.formatCount
import com.cronoszip.app.util.prettyFormat
import com.cronoszip.app.viewmodel.CronosViewModel

@Composable
fun ExtractSetupScreen(
    viewModel: CronosViewModel,
    onBack: () -> Unit,
    onChooseFolder: () -> Unit,
    onViewContents: () -> Unit,
) {
    val check = viewModel.currentCheck
    val options = viewModel.options
    var confirmRestore by remember { mutableStateOf(false) }

    if (check == null) {
        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
            GlassCard(modifier = Modifier.padding(24.dp)) {
                Text("No archive is selected", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text("Go back and choose an archive first.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                Spacer(Modifier.height(16.dp))
                SecondaryButton(text = "Back", modifier = Modifier.fillMaxWidth(), onClick = onBack)
            }
        }
        return
    }

    val blocked = when {
        check.orphan -> null
        !check.plan.fits -> "Not enough free space. Nothing will be changed."
        check.inPlaceRefusal != null && !options.keepArchive -> "Enable \"Keep the archive\" to extract this archive."
        check.existingCount > 0 && options.replaceMode == "none" -> "Choose what happens to the existing files."
        else -> null
    }

    Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
    LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ScreenHeader(
                title = "Extraction plan",
                subtitle = check.displayName,
                onBack = onBack,
            )
        }

        item {
            GlassCard(glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(Brush.linearGradient(listOf(CronosBlue.copy(alpha = 0.34f), CronosCyan.copy(alpha = 0.12f))))
                            .border(1.dp, CronosBlue.copy(alpha = 0.35f), RoundedCornerShape(15.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Archive, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = check.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StatusPill(text = prettyFormat(check.format), color = CronosCyan)
                            if (check.encrypted) StatusPill(text = "Encrypted", color = Warning)
                            if (check.resuming) StatusPill(text = "Resuming", color = CronosBlue)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(GlassWhite.copy(alpha = 0.05f))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
                        .padding(vertical = 10.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    PlanMetric("ENTRIES", formatCount(check.entryCount), Modifier.weight(1f))
                    Box(Modifier.width(1.dp).height(30.dp).background(Color.White.copy(alpha = 0.10f)))
                    PlanMetric("OUTPUT", formatBytes(check.uncompressedSize), Modifier.weight(1f))
                    Box(Modifier.width(1.dp).height(30.dp).background(Color.White.copy(alpha = 0.10f)))
                    PlanMetric("ARCHIVE", formatBytes(check.archiveSize), Modifier.weight(1f))
                }
                if (check.resuming) {
                    Spacer(Modifier.height(12.dp))
                    InfoNote(
                        icon = Icons.Rounded.Restore,
                        color = CronosBlue,
                        text = "A partial extraction was found. This run continues from the saved journal.",
                    )
                }
            }
        }

        item { SectionLabel(text = "Destination") }
        item {
            GlassCard(contentPadding = PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Folder, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(21.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Extract into", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        Spacer(Modifier.height(2.dp))
                        Text(check.output, style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    GlassChip(text = "Change", onClick = onChooseFolder)
                }
            }
        }

        item {
            SectionLabel(
                text = "Space plan",
                trailing = if (viewModel.isRefreshingPlan) "Rechecking…" else null,
            )
        }
        item { ArchivePlanCard(plan = check.plan, refreshing = viewModel.isRefreshingPlan, inPlaceRefusal = check.inPlaceRefusal) }

        if (check.inPlaceRefusal != null && !options.keepArchive) {
            item {
                WarningCard(
                    title = "This archive cannot shrink in place",
                    body = check.inPlaceRefusal ?: "",
                    color = Warning,
                )
            }
        }

        item { SectionLabel(text = "Options") }
        item {
            GlassCard(contentPadding = PaddingValues(16.dp)) {
                OptionSwitch(
                    title = "Keep the archive",
                    body = if (options.keepArchive) {
                        "The archive stays untouched. Free space must hold all extracted files."
                    } else {
                        "The archive shrinks as files land (in-place mode, needs the least free space)."
                    },
                    checked = options.keepArchive,
                    enabled = !check.resuming && !check.orphan,
                    onCheckedChange = { viewModel.updateOptions(options.copy(keepArchive = it)) },
                )
                if (check.resuming) {
                    Text(
                        text = "This setting is fixed by the extraction already in progress.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary.copy(alpha = 0.7f),
                    )
                }

                Spacer(Modifier.height(14.dp))
                Text("Keep free space", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Text("A safety margin the engine never uses.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 2, 5, 10).forEach { gigabytes ->
                        GlassChip(
                            text = "$gigabytes GB",
                            selected = options.keepFree == gigabytes * 1024L * 1024L * 1024L,
                            onClick = { viewModel.updateOptions(options.copy(keepFree = gigabytes * 1024L * 1024L * 1024L)) },
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                OptionSwitch(
                    title = "Verify before extracting",
                    body = "Check every checksum before anything is modified.",
                    checked = options.verifyFirst,
                    enabled = !check.resuming && !check.orphan,
                    onCheckedChange = { viewModel.updateOptions(options.copy(verifyFirst = it)) },
                )
            }
        }

        if (check.existingCount > 0) {
            item {
                GlassCard(glow = Warning, contentPadding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Info, contentDescription = null, tint = Warning, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = "${check.existingCount} existing ${if (check.existingCount == 1) "file" else "files"}",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = check.existingFiles.take(3).joinToString("\n") { "· $it" },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassChip("Replace them", selected = options.replaceMode == "replace") {
                            viewModel.updateOptions(options.copy(replaceMode = "replace"))
                        }
                        GlassChip("Keep existing", selected = options.replaceMode == "skip") {
                            viewModel.updateOptions(options.copy(replaceMode = "skip"))
                        }
                    }
                    if (options.replaceMode == "none") {
                        Spacer(Modifier.height(8.dp))
                        Text("Choose what happens before extracting.", style = MaterialTheme.typography.bodySmall, color = Warning)
                    }
                }
            }
        }

        if (check.orphan) {
            item {
                InfoNote(
                    icon = Icons.Rounded.CheckCircle,
                    color = Success,
                    text = "The extraction already finished. Tap Finish cleanup below to remove the journal.",
                )
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton(
                    text = "View contents",
                    icon = Icons.Rounded.List,
                    modifier = Modifier.weight(1f),
                    enabled = !check.orphan,
                    onClick = onViewContents,
                )
                if (check.resuming) {
                    SecondaryButton(
                        text = "Restore",
                        icon = Icons.Rounded.Restore,
                        modifier = Modifier.weight(1f),
                        onClick = { confirmRestore = true },
                    )
                }
            }
        }
    }

    Box(Modifier.fillMaxWidth().height(0.8.dp).background(Color.White.copy(alpha = 0.08f)))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        if (blocked != null) {
            Text(
                text = blocked,
                style = MaterialTheme.typography.bodySmall,
                color = if (!check.plan.fits) Danger else Warning,
            )
            Spacer(Modifier.height(6.dp))
        }
        PrimaryButton(
            text = when {
                check.orphan -> "Finish cleanup"
                check.resuming -> "Resume extraction"
                options.keepArchive -> "Extract and keep archive"
                else -> "Extract in place"
            },
            icon = if (check.orphan) Icons.Rounded.CheckCircle else Icons.Rounded.Shield,
            modifier = Modifier.fillMaxWidth(),
            enabled = blocked == null,
            onClick = { viewModel.startExtraction() },
        )
    }
    }

    if (confirmRestore) {
        CronosBottomSheet(onDismissRequest = { confirmRestore = false }, glow = Danger) {
            Text("Restore the archive?", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "The parts not extracted yet become a standard archive again. Files already extracted stay in the destination folder.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { confirmRestore = false }
                PrimaryButton("Restore", Modifier.weight(1f)) {
                    confirmRestore = false
                    viewModel.restoreArchive()
                }
            }
        }
    }
}

@Composable
private fun PlanMetric(label: String, value: String, modifier: Modifier) {
    Column(modifier = modifier.padding(horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontSize = 10.sp, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Text(value, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SpacePlanCard(check: CheckData, refreshing: Boolean) {
    val plan = check.plan
    GlassCard(glow = if (plan.fits) CronosBlue else Danger, contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Will it fit?", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            if (refreshing) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = CronosCyan, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            StatusPill(text = if (plan.fits) "Fits" else "Not enough space", color = if (plan.fits) Success else Danger)
        }
        Spacer(Modifier.height(12.dp))
        PlanBar(free = plan.free, needed = plan.needed, keepFree = plan.keepFree, fits = plan.fits)
        Spacer(Modifier.height(12.dp))
        SpaceRow("Free now", formatBytes(plan.free))
        SpaceRow("Archive peak needed", formatBytes(plan.needed))
        SpaceRow("Kept free (reserve)", formatBytes(plan.keepFree))
        SpaceRow("Total free required", formatBytes(plan.required))
        if (plan.fits) {
            SpaceRow("Free when finished", formatBytes(plan.freeAfter), color = Success)
        } else {
            SpaceRow("Still needed", formatBytes((plan.required - plan.free).coerceAtLeast(0L)), color = Danger)
        }
        if (plan.archiveKeptWhole) {
            Spacer(Modifier.height(10.dp))
            InfoNote(Icons.Rounded.Info, Warning, "Compressed tar streams stay whole until the end, so standard extraction space is needed.")
        } else if (!plan.reclaims) {
            Spacer(Modifier.height(10.dp))
            InfoNote(Icons.Rounded.Info, Warning, "Destination is on another volume, so standard extraction space is needed.")
        } else if (plan.solidBlockBound) {
            Spacer(Modifier.height(10.dp))
            InfoNote(Icons.Rounded.Info, Warning, "A solid block is larger than free space; space is freed once the block finishes decoding.")
        }
    }
}

@Composable
private fun SpaceRow(label: String, value: String, color: Color = TextPrimary) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = TextSecondary, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun OptionSwitch(
    title: String,
    body: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Spacer(Modifier.height(2.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun InfoNote(icon: ImageVector, color: Color, text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(color.copy(alpha = 0.08f))
            .border(1.dp, color.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
            .padding(11.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(9.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
}

@Composable
private fun WarningCard(title: String, body: String, color: Color) {
    GlassCard(glow = color, contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
        }
        Spacer(Modifier.height(8.dp))
        Text(body, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
}
