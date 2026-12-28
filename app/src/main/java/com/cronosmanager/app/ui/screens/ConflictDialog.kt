package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.ui.theme.Danger
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.ConflictPolicy
import com.cronosmanager.app.data.ConflictScan
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning

@Composable
fun ConflictDialog(
    scan: ConflictScan,
    onChoose: (ConflictPolicy) -> Unit,
    onCancel: () -> Unit,
) {
    val shown = scan.names.take(3).joinToString(", ") +
        if (scan.names.size > 3) " and ${scan.names.size - 3} more" else ""
    val hasCounts = scan.matchingFiles >= 0 && scan.newFiles >= 0
    val plus = if (scan.scanComplete) "" else "+"

    CronosBottomSheet(onDismissRequest = onCancel, glow = Warning) {
        Text(
            text = if (scan.hasFolders) "Same files found" else "File already exists",
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            val detailText = when {
                scan.hasFolders && scan.sampleMatchingFiles.isNotEmpty() -> {
                    val sample = scan.sampleMatchingFiles.joinToString(", ")
                    val more = if (scan.matchingFiles > scan.sampleMatchingFiles.size) " and more" else ""
                    "Inside $shown, matching files like $sample$more already exist."
                }
                scan.names.size == 1 -> "$shown already exists here."
                else -> "These already exist here: $shown"
            }
            Text(
                text = detailText,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
            )

            if (hasCounts && (scan.matchingFiles > 0 || scan.newFiles > 0 || scan.incompatibleCount > 0)) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (scan.matchingFiles > 0) {
                        ConflictCountChip(
                            value = "${scan.matchingFiles}$plus",
                            label = if (scan.matchingFiles == 1 && plus.isEmpty()) "same file" else "same files",
                            accent = Warning,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (scan.newFiles > 0) {
                        ConflictCountChip(
                            value = "+${scan.newFiles}$plus",
                            label = if (scan.newFiles == 1 && plus.isEmpty()) "new file" else "new files",
                            accent = CronosCyan,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (scan.incompatibleCount > 0) {
                        ConflictCountChip(
                            value = "${scan.incompatibleCount}$plus",
                            label = "type clash",
                            accent = Danger,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            if (scan.hasIncompatible) {
                val sample = scan.sampleIncompatible.joinToString(", ")
                Spacer(Modifier.height(10.dp))
                ConflictWarningNotice(
                    text = if (sample.isNotEmpty()) {
                        "File/folder mismatch ($sample): cannot swap a file with a folder. Choose Keep both to rename safely."
                    } else {
                        "File/folder mismatch detected: cannot swap a file with a folder. Choose Keep both to rename safely."
                    },
                    accent = Danger,
                )
            }

            if (!scan.destinationWritable) {
                Spacer(Modifier.height(10.dp))
                ConflictWarningNotice(
                    text = "Destination folder is read-only — copying here may fail.",
                    accent = Danger,
                )
            } else if (scan.insufficientSpace) {
                Spacer(Modifier.height(10.dp))
                ConflictWarningNotice(
                    text = "Not enough free space here (need ${formatBytes(scan.requiredBytes)}, have ${formatBytes(scan.availableBytes)}).",
                    accent = Danger,
                )
            }

            if (scan.hasFolders) {
                Spacer(Modifier.height(10.dp))
                SafeFolderNotice(
                    text = "Other files inside your folder stay 100% safe — nothing unrelated is ever deleted.",
                )
            }

            Spacer(Modifier.height(14.dp))
            ConflictOptionRow(
                icon = Icons.Rounded.SwapHoriz,
                title = if (scan.hasFolders) "Replace same files & add new ones" else "Replace file",
                subtitle = if (scan.hasFolders) {
                    "Updates matching files and puts new files beside them. Nothing else is deleted."
                } else {
                    "Replaces the old file with the new one."
                },
                accent = CronosCyan,
                primary = true,
                onClick = { onChoose(ConflictPolicy.Replace) },
            )
            Spacer(Modifier.height(8.dp))
            ConflictOptionRow(
                icon = Icons.Rounded.SkipNext,
                title = if (scan.hasFolders) "Keep old files & add only new ones" else "Skip file",
                subtitle = if (scan.hasFolders) {
                    "Leaves matching files alone and copies only brand-new files."
                } else {
                    "Keeps the old file untouched."
                },
                accent = TextSecondary,
                primary = false,
                onClick = { onChoose(ConflictPolicy.Skip) },
            )
            Spacer(Modifier.height(8.dp))
            ConflictOptionRow(
                icon = Icons.Rounded.ContentCopy,
                title = "Keep both (rename new ones)",
                subtitle = "Saves a separate copy so nothing gets changed.",
                accent = TextSecondary,
                primary = false,
                onClick = { onChoose(ConflictPolicy.KeepBoth) },
            )
        }
        Spacer(Modifier.height(12.dp))
        SecondaryButton(
            text = "Cancel",
            modifier = Modifier.fillMaxWidth(),
            onClick = onCancel,
        )
    }
}

@Composable
private fun ConflictWarningNotice(text: String, accent: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(accent.copy(alpha = 0.12f))
            .border(0.8.dp, accent.copy(alpha = 0.36f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Warning,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
        )
    }
}

@Composable
internal fun SafeFolderNotice(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Success.copy(alpha = 0.10f))
            .border(0.8.dp, Success.copy(alpha = 0.30f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Shield,
            contentDescription = null,
            tint = Success,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
        )
    }
}

@Composable
private fun ConflictCountChip(
    value: String,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.10f))
            .border(0.8.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            color = accent,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ConflictOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (primary) CronosBlue.copy(alpha = 0.22f) else GlassWhite.copy(alpha = 0.06f))
            .border(
                width = if (primary) 1.dp else 0.8.dp,
                color = if (primary) CronosCyan.copy(alpha = 0.50f) else glassHairlineColor(0.11f),
                shape = shape,
            )
            .bounceClick(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (primary) CronosCyan.copy(alpha = 0.16f) else GlassWhite.copy(alpha = 0.07f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (primary) CronosCyan else accent,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }
    }
}
