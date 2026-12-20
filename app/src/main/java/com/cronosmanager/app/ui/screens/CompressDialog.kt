package com.cronosmanager.app.ui.screens

import android.os.StatFs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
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

private val alreadyCompressedExts = setOf(
    "zip", "7z", "rar", "gz", "tgz", "xz", "zst", "bz2", "lz4",
    "apk", "xapk", "apks", "aab", "jar", "ipa", "dmg", "pkg",
    "mp4", "mkv", "webm", "mov", "avi", "m4v",
    "mp3", "aac", "ogg", "opus", "m4a", "flac",
    "jpg", "jpeg", "png", "webp", "heic", "avif", "gif", "pdf",
)

private fun estimateCompressedSize(
    compressibleBytes: Long,
    incompressibleBytes: Long,
    format: ArchiveFormat,
    level: CompressionLevel,
    isShrinkInPlaceZip: Boolean,
): Long {
    val total = compressibleBytes + incompressibleBytes
    if (total <= 0L) return 0L
    if (format == ArchiveFormat.Tar || level == CompressionLevel.Store) {
        return total
    }
    val compRatio = when (format) {
        ArchiveFormat.SevenZ -> when (level) {
            CompressionLevel.Store -> 1.00
            CompressionLevel.Fast -> 0.54
            CompressionLevel.Normal -> 0.40
            CompressionLevel.Maximum -> 0.34
            CompressionLevel.Extreme -> 0.27
        }
        ArchiveFormat.Zip -> when (level) {
            CompressionLevel.Store -> 1.00
            CompressionLevel.Fast -> 0.64
            CompressionLevel.Normal -> 0.52
            CompressionLevel.Maximum -> 0.47
            CompressionLevel.Extreme -> if (isShrinkInPlaceZip) 0.47 else 0.37
        }
        ArchiveFormat.TarGz -> when (level) {
            CompressionLevel.Store -> 1.00
            CompressionLevel.Fast -> 0.63
            CompressionLevel.Normal -> 0.51
            CompressionLevel.Maximum, CompressionLevel.Extreme -> 0.46
        }
        ArchiveFormat.Tar -> 1.00
    }
    val incompRatio = when {
        format == ArchiveFormat.SevenZ && level == CompressionLevel.Extreme -> 0.96
        format == ArchiveFormat.Zip && level == CompressionLevel.Extreme && !isShrinkInPlaceZip -> 0.97
        else -> 0.99
    }
    val est = (compressibleBytes * compRatio + incompressibleBytes * incompRatio).toLong()
    return est.coerceIn(1L, total)
}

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
    var showAdvanced by remember { mutableStateOf(false) }

    var scanning by remember { mutableStateOf(inputs.isNotEmpty()) }
    var totalSourceBytes by remember { mutableLongStateOf(0L) }
    var compressibleBytes by remember { mutableLongStateOf(0L) }
    var incompressibleBytes by remember { mutableLongStateOf(0L) }
    var largestFileBytes by remember { mutableLongStateOf(0L) }
    var totalEntries by remember { mutableIntStateOf(count) }
    var freeBytes by remember { mutableLongStateOf(0L) }

    LaunchedEffect(inputs, destDir) {
        scanning = true
        val stats = withContext(Dispatchers.IO) {
            var total = 0L
            var comp = 0L
            var incomp = 0L
            var largest = 0L
            var files = 0
            fun walk(f: File) {
                if (f.isDirectory) {
                    f.listFiles()?.forEach { walk(it) }
                } else if (f.isFile) {
                    val len = f.length().coerceAtLeast(0L)
                    total += len
                    if (f.extension.lowercase() in alreadyCompressedExts) {
                        incomp += len
                    } else {
                        comp += len
                    }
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
            longArrayOf(total, comp, incomp, largest, files.toLong(), free)
        }
        totalSourceBytes = stats[0]
        compressibleBytes = stats[1]
        incompressibleBytes = stats[2]
        largestFileBytes = stats[3]
        totalEntries = stats[4].toInt().coerceAtLeast(count)
        freeBytes = stats[5]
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

    val effectiveLevel = if (format == ArchiveFormat.Tar) CompressionLevel.Store else level
    val estOutputBytes = estimateCompressedSize(
        compressibleBytes = compressibleBytes,
        incompressibleBytes = incompressibleBytes,
        format = format,
        level = effectiveLevel,
        isShrinkInPlaceZip = isTrueShrinkInPlace,
    )
    val savedPercent = if (totalSourceBytes > 0L) {
        (((totalSourceBytes - estOutputBytes) * 100L) / totalSourceBytes).toInt().coerceIn(0, 99)
    } else {
        0
    }
    val peakNeeded = if (isTrueShrinkInPlace) {
        (largestFileBytes + 8L * 1024L * 1024L).coerceAtMost(estOutputBytes.coerceAtLeast(largestFileBytes))
    } else {
        estOutputBytes
    }
    val fits = freeBytes >= peakNeeded + keepFree

    CronosBottomSheet(onDismissRequest = { if (!busy) onCancel() }, glow = CronosCyan) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            // Clean header matching Extract Archive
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

            Spacer(Modifier.height(10.dp))

            // Compact Hero Card (single-line ellipsized filename, no awkward wrap)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(22.dp, glow = CronosCyan)
                    .padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(CronosCyan.copy(alpha = 0.14f))
                            .border(1.dp, CronosCyan.copy(alpha = 0.35f), RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Archive,
                            contentDescription = null,
                            tint = CronosCyan,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = name.trim().ifBlank { "Archive${format.extension}" },
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${format.label} · $totalEntries ${if (totalEntries == 1) "entry" else "entries"} · ${effectiveLevel.label}",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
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
                        label = "EST. SIZE",
                        value = if (scanning) "…" else "~${formatBytes(estOutputBytes)}",
                        modifier = Modifier.weight(1f),
                        highlight = !scanning && savedPercent > 0,
                    )
                    ArchiveStatBox(
                        label = "SAVED",
                        value = if (scanning) "…" else if (savedPercent > 0) "-$savedPercent%" else "0%",
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Space Plan Card (live per-level estimate + peak + free)
            val planGlow = when {
                scanning -> CronosBlue
                fits -> CronosCyan
                else -> Danger
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(22.dp, glow = planGlow)
                    .padding(14.dp),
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
                            text = "Analyzing storage & compression plan…",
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
                    Spacer(Modifier.height(10.dp))
                    PlanBar(
                        free = freeBytes,
                        needed = peakNeeded,
                        keepFree = keepFree,
                        fits = fits,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ArchiveStatBox(
                            label = "PEAK",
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

            // Decluttered Settings Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(22.dp, glow = CronosBlue)
                    .padding(14.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = onName,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Archive name") },
                    singleLine = true,
                )

                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(10.dp))

                Text("FORMAT", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(ArchiveFormat.entries) { f ->
                        GlassChip(text = f.label, selected = format == f) { switchFormat(f) }
                    }
                }

                if (format != ArchiveFormat.Tar) {
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                    Spacer(Modifier.height(10.dp))

                    Text("COMPRESSION LEVEL", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(CompressionLevel.entries) { lvl ->
                            GlassChip(text = lvl.label, selected = level == lvl) { level = lvl }
                        }
                    }
                    if (level == CompressionLevel.Extreme) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = when (format) {
                                ArchiveFormat.SevenZ -> "LZMA2 Ultra (level 9) — max ratio."
                                ArchiveFormat.Zip -> if (isTrueShrinkInPlace) {
                                    "Shrink-in-place ZIP uses max Deflate (level 9)."
                                } else {
                                    "Zstandard (level 19) — ultra-tight ZIP."
                                }
                                else -> "Maximum Gzip (level 9)."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = CronosCyan,
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(10.dp))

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
                                "Standard mode — originals stay untouched."
                            } else if (isTrueShrinkInPlace) {
                                "Shrinks in place — frees space as files pack."
                            } else {
                                "Deletes source files once packing finishes."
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

                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(0.6.dp).background(Color.White.copy(alpha = 0.08f)))
                Spacer(Modifier.height(8.dp))

                // Collapsible Advanced section (Password + Split Volumes) to keep sheet clean
                val advSummary = buildList {
                    if (password.isNotEmpty() && format == ArchiveFormat.Zip) add("AES-256")
                    if (split.bytes > 0L) add("Split ${split.label}")
                }.joinToString(" · ")

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showAdvanced = !showAdvanced }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Advanced (Password & Split)",
                            style = MaterialTheme.typography.labelMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (advSummary.isNotEmpty()) {
                            Text(
                                text = advSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = CronosCyan,
                            )
                        }
                    }
                    Icon(
                        imageVector = if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary,
                    )
                }

                AnimatedVisibility(visible = showAdvanced) {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        if (format == ArchiveFormat.Zip) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("AES-256 password (optional)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        Text("SPLIT VOLUMES", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(splitPresets) { preset ->
                                GlassChip(text = preset.label, selected = split == preset) { split = preset }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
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
                            level = effectiveLevel,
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
