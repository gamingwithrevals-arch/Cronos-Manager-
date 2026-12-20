package com.cronosmanager.app.ui.screens

import android.os.StatFs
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.ArchiveFormat
import com.cronosmanager.app.data.CompressionLevel
import com.cronosmanager.app.data.DEFAULT_KEEP_FREE
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.PlanBar
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.liquidGlass
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.util.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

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
    inputs: List<String> = emptyList(),
    destDir: String = "/storage/emulated/0",
    keepFree: Long = DEFAULT_KEEP_FREE,
) {
    var format by remember { mutableStateOf(ArchiveFormat.Zip) }
    var level by remember { mutableStateOf(CompressionLevel.Normal) }
    var password by remember { mutableStateOf("") }
    var split by remember { mutableStateOf(splitPresets.first()) }
    var keepSources by remember { mutableStateOf(true) }

    var scanning by remember { mutableStateOf(inputs.isNotEmpty()) }
    var totalSourceBytes by remember { mutableLongStateOf(0L) }
    var largestFileBytes by remember { mutableLongStateOf(0L) }
    var totalEntries by remember { mutableIntStateOf(count) }
    var freeBytes by remember { mutableLongStateOf(0L) }

    LaunchedEffect(inputs, destDir) {
        scanning = true
        val stats = withContext(Dispatchers.IO) {
            var total = 0L
            var largest = 0L
            var files = 0
            fun walk(f: File) {
                if (f.isDirectory) {
                    f.listFiles()?.forEach { walk(it) }
                } else if (f.isFile) {
                    val len = f.length().coerceAtLeast(0L)
                    total += len
                    if (len > largest) largest = len
                    files++
                }
            }
            inputs.forEach { walk(File(it)) }
            val free = runCatching {
                var cur: File? = File(destDir)
                while (cur != null && !cur.exists()) cur = cur.parentFile
                StatFs((cur ?: File("/storage/emulated/0")).absolutePath).availableBytes
            }.getOrDefault(0L)
            arrayOf(total, largest, files.toLong(), free)
        }
        totalSourceBytes = stats[0]
        largestFileBytes = stats[1]
        totalEntries = stats[2].toInt().coerceAtLeast(count)
        freeBytes = stats[3]
        scanning = false
    }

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

    val isTrueShrinkInPlace = !keepSources &&
        format == ArchiveFormat.Zip &&
        password.isEmpty() &&
        split.bytes == 0L &&
        inputs.size == 1 &&
        File(inputs.first()).isDirectory

    val peakNeeded = if (isTrueShrinkInPlace) {
        (largestFileBytes + 8L * 1024L * 1024L).coerceAtMost(totalSourceBytes.coerceAtLeast(largestFileBytes))
    } else {
        totalSourceBytes
    }
    val fits = freeBytes >= peakNeeded + keepFree

    CronosBottomSheet(onDismissRequest = { if (!busy) onCancel() }, glow = CronosCyan) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            // Top bar matching Extract Archive
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Create Archive",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(text = format.label, color = CronosCyan)
            }

            Spacer(Modifier.height(12.dp))

            // Hero Card matching ArchiveHeroCard
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(24.dp, glow = CronosCyan)
                    .padding(16.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(CronosCyan.copy(alpha = 0.14f))
                            .border(1.dp, CronosCyan.copy(alpha = 0.35f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Archive,
                            contentDescription = null,
                            tint = CronosCyan,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = name.trim().ifBlank { "Archive${format.extension}" },
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${format.label} · $totalEntries ${if (totalEntries == 1) "entry" else "entries"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ArchiveStatBox(
                        label = "SOURCE",
                        value = if (scanning) "…" else formatBytes(totalSourceBytes),
                        modifier = Modifier.weight(1f),
                    )
                    ArchiveStatBox(
                        label = "LEVEL",
                        value = if (format == ArchiveFormat.Tar) "Store" else level.label,
                        modifier = Modifier.weight(1f),
                        highlight = level == CompressionLevel.Extreme && format != ArchiveFormat.Tar,
                    )
                    ArchiveStatBox(
                        label = "ITEMS",
                        value = totalEntries.toString(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Space Plan Card matching ArchivePlanCard
            val planGlow = when {
                scanning -> CronosBlue
                fits -> CronosCyan
                else -> Danger
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(24.dp, glow = planGlow)
                    .padding(16.dp),
            ) {
                if (scanning) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = CronosCyan,
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Analyzing storage & safety plan…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary,
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Space Plan",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        StatusPill(
                            text = if (fits) "Fits" else "Low space",
                            color = if (fits) Success else Danger,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    PlanBar(
                        free = freeBytes,
                        needed = peakNeeded,
                        keepFree = keepFree,
                        fits = fits,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ArchiveStatBox(
                            label = "PEAK NEEDED",
                            value = formatBytes(peakNeeded),
                            modifier = Modifier.weight(1f),
                            highlight = !fits,
                        )
                        ArchiveStatBox(
                            label = "RESERVE",
                            value = formatBytes(keepFree),
                            modifier = Modifier.weight(1f),
                        )
                        ArchiveStatBox(
                            label = "FREE NOW",
                            value = formatBytes(freeBytes),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            ArchiveSectionLabel("Compression Settings")

            // Unified Settings Card matching ArchiveUnifiedSettingsCard
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(24.dp, glow = CronosBlue)
                    .padding(16.dp),
            ) {
                Text("ARCHIVE NAME", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = onName,
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Archive name", color = TextSecondary) },
                    singleLine = true,
                )

                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(12.dp))

                Text("FORMAT", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(7.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ArchiveFormat.entries) { f ->
                        GlassChip(text = f.label, selected = format == f) { switchFormat(f) }
                    }
                }

                if (format != ArchiveFormat.Tar) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                    Spacer(Modifier.height(12.dp))

                    Text("COMPRESSION LEVEL", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(7.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(CompressionLevel.entries) { lvl ->
                            GlassChip(text = lvl.label, selected = level == lvl) { level = lvl }
                        }
                    }
                    if (level == CompressionLevel.Extreme) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when (format) {
                                ArchiveFormat.SevenZ -> "Extreme uses LZMA2 Ultra (level 9) for maximum ratio."
                                ArchiveFormat.Zip -> if (isTrueShrinkInPlace) {
                                    "Shrink-in-place ZIP uses max Deflate (level 9) for safe resume."
                                } else {
                                    "Extreme uses Zstandard (level 19) for ultra-tight ZIP compression."
                                }
                                else -> "Extreme uses maximum Gzip (level 9) compression."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = CronosCyan,
                        )
                    }
                }

                if (format == ArchiveFormat.Zip) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                    Spacer(Modifier.height(12.dp))

                    Text("AES-256 PASSWORD (OPTIONAL)", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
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
                Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(12.dp))

                Text("SPLIT VOLUMES", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(7.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(splitPresets) { preset ->
                        GlassChip(text = preset.label, selected = split == preset) { split = preset }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(12.dp))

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
                            } else if (isTrueShrinkInPlace) {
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
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(text = "Cancel", modifier = Modifier.weight(0.38f), onClick = { if (!busy) onCancel() })
            PrimaryButton(
                text = if (busy) "Packing…" else "Compress archive",
                modifier = Modifier.weight(0.62f),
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
