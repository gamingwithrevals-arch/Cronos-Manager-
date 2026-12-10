package com.cronoszip.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.cronoszip.app.data.ArchiveFormat
import com.cronoszip.app.data.CompressionLevel
import com.cronoszip.app.ui.components.GlassChip
import com.cronoszip.app.ui.components.GlassModalCard
import com.cronoszip.app.ui.components.PrimaryButton
import com.cronoszip.app.ui.components.SecondaryButton
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary

data class AdvancedCompressRequest(
    val fileName: String,
    val format: ArchiveFormat,
    val level: CompressionLevel,
    val password: String?,
    val splitBytes: Long,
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

/** Frosted-glass Advanced Compression dialog supporting ZIP/7Z/TAR/TAR.GZ, levels, AES-256 encryption & split volumes. */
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

    Dialog(onDismissRequest = { if (!busy) onCancel() }) {
        GlassModalCard(glow = CronosCyan) {
            Column(modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Text("Create archive", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Packing $count item(s) into the active folder.",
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
                Spacer(Modifier.height(12.dp))

                Text("FORMAT", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ArchiveFormat.entries) { f ->
                        GlassChip(text = f.label, selected = format == f) { switchFormat(f) }
                    }
                }

                if (format == ArchiveFormat.Zip || format == ArchiveFormat.TarGz) {
                    Spacer(Modifier.height(12.dp))
                    Text("COMPRESSION LEVEL", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(CompressionLevel.entries) { lvl ->
                            GlassChip(text = lvl.label, selected = level == lvl) { level = lvl }
                        }
                    }
                }

                if (format == ArchiveFormat.Zip) {
                    Spacer(Modifier.height(12.dp))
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

                Spacer(Modifier.height(12.dp))
                Text("SPLIT VOLUMES", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(splitPresets) { preset ->
                        GlassChip(text = preset.label, selected = split == preset) { split = preset }
                    }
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
                            ),
                        )
                    },
                )
            }
        }
    }
}
