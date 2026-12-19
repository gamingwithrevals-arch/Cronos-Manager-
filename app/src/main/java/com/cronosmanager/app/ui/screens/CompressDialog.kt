package com.cronosmanager.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.ArchiveFormat
import com.cronosmanager.app.data.CompressionLevel
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary

data class AdvancedCompressRequest(
    val fileName: String,
    val format: ArchiveFormat,
    val level: CompressionLevel,
    val password: String?,
    val splitBytes: Long,
    val keepSources: Boolean = true,
)

private data class SplitPreset(val label: String, val bytes: Long)

private val splitPresets = listOf(
    SplitPreset("Single file", 0L),
    SplitPreset("10 MB", 10L * 1024L * 1024L),
    SplitPreset("50 MB", 50L * 1024L * 1024L),
    SplitPreset("100 MB", 100L * 1024L * 1024L),
    SplitPreset("500 MB", 500L * 1024L * 1024L),
    SplitPreset("2 GB", 2L * 1024L * 1024L * 1024L),
    SplitPreset("4 GB", 4L * 1024L * 1024L * 1024L),
)

@Composable
fun CompressDialog(
    count: Int,
    busy: Boolean,
    name: String,
    onName: (String) -> Unit,
    onCancel: () -> Unit,
    onCompress: (AdvancedCompressRequest) -> Unit,
) {
    var format by remember { mutableStateOf(ArchiveFormat.Zip) }
    var level by remember { mutableStateOf(CompressionLevel.Normal) }
    var password by remember { mutableStateOf("") }
    var split by remember { mutableStateOf(splitPresets.first()) }
    var keepSources by remember { mutableStateOf(true) }

    fun switchFormat(next: ArchiveFormat) {
        val currentBase = name.trim()
            .removeSuffix(".tar.gz")
            .removeSuffix(".tgz")
            .removeSuffix(".tar")
            .removeSuffix(".zip")
            .removeSuffix(".7z")
            .ifBlank { "Archive" }
        format = next
        onName(currentBase + next.extension)
    }

    CronosBottomSheet(onDismissRequest = { if (!busy) onCancel() }, glow = CronosCyan) {
        Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(
                text = "Create archive",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = "Packing $count ${if (count == 1) "item" else "items"} into the active folder.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = name,
                onValueChange = onName,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Archive name", color = TextSecondary) },
                singleLine = true,
            )
            Spacer(Modifier.height(14.dp))

            Text("FORMAT", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ArchiveFormat.entries) { f ->
                    GlassChip(text = f.label, selected = format == f) { switchFormat(f) }
                }
            }

            if (format == ArchiveFormat.Zip || format == ArchiveFormat.TarGz) {
                Spacer(Modifier.height(14.dp))
                Text("COMPRESSION LEVEL", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(CompressionLevel.entries) { lvl ->
                        GlassChip(text = lvl.label, selected = level == lvl) { level = lvl }
                    }
                }
            }

            if (format == ArchiveFormat.Zip) {
                Spacer(Modifier.height(14.dp))
                Text("AES-256 PASSWORD (OPTIONAL)", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Leave blank for no encryption", color = TextSecondary) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }

            Spacer(Modifier.height(14.dp))
            Text("SPLIT VOLUMES", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(splitPresets) { preset ->
                    GlassChip(text = preset.label, selected = split == preset) { split = preset }
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Keep source files",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = if (keepSources) {
                            "Standard mode — original files stay untouched."
                        } else if (format == ArchiveFormat.Zip && password.isEmpty() && split.bytes == 0L) {
                            "Shrinks in place — removes files as they're safely packed."
                        } else {
                            "Deletes source files once the archive finishes."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = keepSources,
                    enabled = !busy,
                    onCheckedChange = { keepSources = it },
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(text = "Cancel", modifier = Modifier.weight(1f), onClick = { if (!busy) onCancel() })
            PrimaryButton(
                text = if (busy) "Packing…" else "Compress",
                modifier = Modifier.weight(1f),
                enabled = !busy && name.isNotBlank() && count > 0,
                onClick = {
                    val trimmed = name.trim()
                    val finalName = if (trimmed.endsWith(format.extension, ignoreCase = true)) {
                        trimmed
                    } else {
                        trimmed + format.extension
                    }
                    onCompress(
                        AdvancedCompressRequest(
                            fileName = finalName,
                            format = format,
                            level = if (format == ArchiveFormat.Tar) CompressionLevel.Store else level,
                            password = password.takeIf { it.isNotEmpty() && format == ArchiveFormat.Zip },
                            splitBytes = split.bytes,
                            keepSources = keepSources,
                        ),
                    )
                },
            )
        }
    }
}
