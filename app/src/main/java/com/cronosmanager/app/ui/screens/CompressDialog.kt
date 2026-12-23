package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.components.bounceClick
import android.os.StatFs
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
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
import com.cronosmanager.app.data.CompressProgress
import com.cronosmanager.app.data.CompressionLevel
import com.cronosmanager.app.data.DEFAULT_KEEP_FREE
import com.cronosmanager.app.ui.KeepScreenOn
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassChip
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Deflater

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

private data class SampleScanResult(
    val totalBytes: Long,
    val largestFileBytes: Long,
    val freeBytes: Long,
    val fileCount: Int,
    val deflateFastRatio: Double,
    val deflateNormalRatio: Double,
    val deflateMaxRatio: Double,
)

/**
 * Samples evenly-spaced 64 KiB slices from the actual source files (up to 512 KiB total)
 * and runs real Deflate compression on those bytes so estimates reflect real content
 * (including APKs with uncompressed native .so libraries, game assets, etc.).
 */
private fun sampleRealCompressibility(inputs: List<String>, destDir: String, fallbackCount: Int): SampleScanResult {
    val allFiles = ArrayList<File>()
    var totalBytes = 0L
    var largestFileBytes = 0L
    fun walk(f: File) {
        if (f.isDirectory) {
            f.listFiles()?.forEach { walk(it) }
        } else if (f.isFile) {
            val len = f.length().coerceAtLeast(0L)
            totalBytes += len
            if (len > largestFileBytes) largestFileBytes = len
            if (len > 0L) allFiles.add(f)
        }
    }
    inputs.forEach { walk(File(it)) }

    val freeBytes = runCatching {
        var cur: File? = File(destDir)
        while (cur != null && !cur.exists()) cur = cur.parentFile
        StatFs((cur ?: File("/storage/emulated/0")).absolutePath).availableBytes
    }.getOrDefault(0L)

    if (totalBytes <= 0L || allFiles.isEmpty()) {
        return SampleScanResult(totalBytes, largestFileBytes, freeBytes, fallbackCount, 1.0, 1.0, 1.0)
    }

    // Collect up to 512 KiB of representative slices across the largest files
    val maxSampleTotal = 512 * 1024
    val sliceSize = 64 * 1024
    val sampleOut = ByteArrayOutputStream(minOf(totalBytes, maxSampleTotal.toLong()).toInt())
    val topFiles = allFiles.sortedByDescending { it.length() }.take(8)
    val perFileBudget = (maxSampleTotal / topFiles.size).coerceAtLeast(sliceSize)

    for (f in topFiles) {
        if (sampleOut.size() >= maxSampleTotal) break
        val len = f.length()
        val budget = minOf(len.toInt(), perFileBudget, maxSampleTotal - sampleOut.size())
        if (budget <= 0) continue
        runCatching {
            RandomAccessFile(f, "r").use { raf ->
                if (len <= budget) {
                    val buf = ByteArray(len.toInt())
                    raf.readFully(buf)
                    sampleOut.write(buf)
                } else {
                    val slices = (budget / sliceSize).coerceAtLeast(1)
                    val buf = ByteArray(sliceSize)
                    val step = (len - sliceSize).coerceAtLeast(1L) / slices.coerceAtLeast(1)
                    for (i in 0 until slices) {
                        val pos = (i * step).coerceAtMost(len - sliceSize)
                        raf.seek(pos)
                        val k = raf.read(buf, 0, sliceSize)
                        if (k > 0) sampleOut.write(buf, 0, k)
                    }
                }
            }
        }
    }

    val sample = sampleOut.toByteArray()
    if (sample.isEmpty()) {
        return SampleScanResult(totalBytes, largestFileBytes, freeBytes, allFiles.size.coerceAtLeast(fallbackCount), 1.0, 1.0, 1.0)
    }

    fun measureDeflate(level: Int): Double {
        val deflater = Deflater(level, true)
        try {
            deflater.setInput(sample)
            deflater.finish()
            val outBuf = ByteArray(32 * 1024)
            var compressed = 0L
            while (!deflater.finished()) {
                val n = deflater.deflate(outBuf)
                if (n == 0 && deflater.needsInput()) break
                compressed += n
            }
            return (compressed.toDouble() / sample.size.toDouble()).coerceIn(0.05, 1.0)
        } finally {
            deflater.end()
        }
    }

    val fast = measureDeflate(1)
    val normal = measureDeflate(6)
    val max = measureDeflate(9)
    return SampleScanResult(
        totalBytes = totalBytes,
        largestFileBytes = largestFileBytes,
        freeBytes = freeBytes,
        fileCount = allFiles.size.coerceAtLeast(fallbackCount),
        deflateFastRatio = fast,
        deflateNormalRatio = normal,
        deflateMaxRatio = max,
    )
}

private fun estimateFromMeasuredRatio(
    totalBytes: Long,
    fastRatio: Double,
    normalRatio: Double,
    maxRatio: Double,
    format: ArchiveFormat,
    level: CompressionLevel,
    isShrinkInPlaceZip: Boolean,
): Long {
    if (totalBytes <= 0L) return 0L
    if (format == ArchiveFormat.Tar || level == CompressionLevel.Store) {
        return totalBytes
    }
    val ratio = when (format) {
        ArchiveFormat.Zip -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> fastRatio
            CompressionLevel.Normal -> normalRatio
            CompressionLevel.Maximum -> maxRatio
            CompressionLevel.Extreme -> if (isShrinkInPlaceZip) maxRatio else (maxRatio * 0.90).coerceIn(0.04, 0.99)
        }
        ArchiveFormat.TarGz -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> fastRatio
            CompressionLevel.Normal -> normalRatio
            CompressionLevel.Maximum, CompressionLevel.Extreme -> maxRatio
        }
        ArchiveFormat.SevenZ -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> (fastRatio * 0.92).coerceIn(0.04, 0.99)
            CompressionLevel.Normal -> (normalRatio * 0.86).coerceIn(0.04, 0.99)
            CompressionLevel.Maximum -> (maxRatio * 0.82).coerceIn(0.04, 0.99)
            CompressionLevel.Extreme -> (maxRatio * 0.78).coerceIn(0.04, 0.99)
        }
        ArchiveFormat.Rar -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> (fastRatio * 0.95).coerceIn(0.04, 0.99)
            CompressionLevel.Normal -> (normalRatio * 0.89).coerceIn(0.04, 0.99)
            CompressionLevel.Maximum -> (maxRatio * 0.85).coerceIn(0.04, 0.99)
            CompressionLevel.Extreme -> (maxRatio * 0.80).coerceIn(0.04, 0.99)
        }
        ArchiveFormat.Tar -> 1.0
    }
    return (totalBytes.toDouble() * ratio).toLong().coerceIn(1L, totalBytes)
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
    progress: CompressProgress? = null,
    speedBps: Long = 0L,
    onCancelCompress: () -> Unit = {},
) {
    KeepScreenOn(active = busy)
    var format by remember { mutableStateOf(ArchiveFormat.Zip) }
    var level by remember { mutableStateOf(CompressionLevel.Normal) }
    var password by remember { mutableStateOf("") }
    var split by remember { mutableStateOf(splitPresets.first()) }
    var keepSources by remember { mutableStateOf(true) }
    var showAdvanced by remember { mutableStateOf(false) }

    var scanning by remember { mutableStateOf(inputs.isNotEmpty()) }
    var totalSourceBytes by remember { mutableLongStateOf(0L) }
    var largestFileBytes by remember { mutableLongStateOf(0L) }
    var freeBytes by remember { mutableLongStateOf(0L) }
    var totalEntries by remember { mutableIntStateOf(count) }
    var fastRatio by remember { mutableDoubleStateOf(1.0) }
    var normalRatio by remember { mutableDoubleStateOf(1.0) }
    var maxRatio by remember { mutableDoubleStateOf(1.0) }

    LaunchedEffect(inputs, destDir, keepFree) {
        scanning = true
        val scan = withContext(Dispatchers.IO) {
            sampleRealCompressibility(inputs, destDir, count)
        }
        totalSourceBytes = scan.totalBytes
        largestFileBytes = scan.largestFileBytes
        freeBytes = scan.freeBytes
        totalEntries = scan.fileCount
        fastRatio = scan.deflateFastRatio
        normalRatio = scan.deflateNormalRatio
        maxRatio = scan.deflateMaxRatio
        scanning = false
    }

    fun switchFormat(next: ArchiveFormat) {
        val currentBase = name.trim()
            .removeSuffix(".tar.gz")
            .removeSuffix(".tgz")
            .removeSuffix(".tar")
            .removeSuffix(".zip")
            .removeSuffix(".7z")
            .removeSuffix(".rar")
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
    val estOutputBytes = estimateFromMeasuredRatio(
        totalBytes = totalSourceBytes,
        fastRatio = fastRatio,
        normalRatio = normalRatio,
        maxRatio = maxRatio,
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

            // Compact Hero Card with real sample-based EST. SIZE & SAVED %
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
                        value = if (scanning) "…" else formatBytes(estOutputBytes),
                        modifier = Modifier.weight(1f),
                        highlight = !scanning && savedPercent > 0,
                    )
                    ArchiveStatBox(
                        label = "SAVED",
                        value = if (scanning) "…" else if (savedPercent > 0) "-$savedPercent%" else "0%",
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(10.dp))
                val spaceColor = if (scanning) CronosCyan else if (fits) Success else Danger
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(spaceColor.copy(alpha = 0.10f))
                        .border(0.8.dp, spaceColor.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when {
                            scanning -> "Checking free space…"
                            fits -> "Fits safely · Peak ${formatBytes(peakNeeded)} / Free ${formatBytes(freeBytes)}"
                            else -> "Low space · Needs ${formatBytes(peakNeeded)} (+${formatBytes(keepFree)} reserve)"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (scanning) TextSecondary else spaceColor,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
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
                Box(Modifier.fillMaxWidth().height(0.6.dp).background((if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.08f))))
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
                    Box(Modifier.fillMaxWidth().height(0.6.dp).background((if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.08f))))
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
                                ArchiveFormat.Rar -> "RAR5 Solid Ultra (level 5) — max ratio."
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
                Box(Modifier.fillMaxWidth().height(0.6.dp).background((if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.08f))))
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
                Box(Modifier.fillMaxWidth().height(0.6.dp).background((if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.08f))))
                Spacer(Modifier.height(8.dp))

                // Collapsible Advanced section (Password + Split Volumes)
                val advSummary = buildList {
                    if (password.isNotEmpty() && (format == ArchiveFormat.Zip || format == ArchiveFormat.Rar)) add("AES-256")
                    if (split.bytes > 0L) add("Split ${split.label}")
                }.joinToString(" · ")

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .bounceClick(pressedScale = 0.98f) { showAdvanced = !showAdvanced }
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
                        if (format == ArchiveFormat.Zip || format == ArchiveFormat.Rar) {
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

        if (busy) {
            Spacer(Modifier.height(10.dp))
            val done = progress?.done ?: 0L
            val total = (progress?.total ?: totalSourceBytes).coerceAtLeast(1L)
            val frac = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            val pct = (frac * 100f).toInt()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(18.dp, glow = CronosCyan)
                    .padding(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (speedBps > 0L) "Packing · ${formatBytes(speedBps)}/s" else "Packing…",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.labelMedium,
                        color = CronosCyan,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                    color = CronosCyan,
                    trackColor = Color.White.copy(alpha = 0.10f),
                )
                Spacer(Modifier.height(5.dp))
                val cur = progress?.current?.takeIf { it.isNotBlank() }
                Text(
                    text = if (cur != null) "${formatBytes(done)} / ${formatBytes(total)} · $cur" else "${formatBytes(done)} / ${formatBytes(total)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(
                text = if (busy) "Stop" else "Cancel",
                modifier = Modifier.weight(0.38f),
                onClick = { if (busy) onCancelCompress() else onCancel() },
            )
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
                            password = password.takeIf { it.isNotEmpty() && (format == ArchiveFormat.Zip || format == ArchiveFormat.Rar) },
                            splitBytes = split.bytes,
                            keepSources = keepSources,
                        ),
                    )
                },
            )
        }
    }
}
