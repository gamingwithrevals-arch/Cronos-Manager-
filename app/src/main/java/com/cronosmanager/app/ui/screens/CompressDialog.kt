package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.data.ZipEncryptionMode
import android.os.StatFs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.ArchiveFormat
import com.cronosmanager.app.data.CompressProgress
import com.cronosmanager.app.data.CompressionLevel
import com.cronosmanager.app.data.DEFAULT_KEEP_FREE
import com.cronosmanager.app.ui.KeepScreenOn
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.onAccentColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.util.formatBytes
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Deflater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class AdvancedCompressRequest(
    val fileName: String,
    val format: ArchiveFormat,
    val level: CompressionLevel,
    val password: String?,
    val splitBytes: Long,
    val keepSources: Boolean = true,
    val encryption: ZipEncryptionMode = ZipEncryptionMode.Aes256,
    val encryptHeaders: Boolean = true,
    val rawSingleFile: Boolean = false,
)

private data class SplitPreset(val label: String, val bytes: Long)

private val splitPresets = listOf(
    SplitPreset("Single", 0L),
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
    val isSingleDirectory: Boolean,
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
    val isSingleDir = inputs.size == 1 && File(inputs.first()).isDirectory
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
        return SampleScanResult(totalBytes, largestFileBytes, freeBytes, fallbackCount, isSingleDir, 1.0, 1.0, 1.0)
    }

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
        return SampleScanResult(totalBytes, largestFileBytes, freeBytes, allFiles.size.coerceAtLeast(fallbackCount), isSingleDir, 1.0, 1.0, 1.0)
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
        isSingleDirectory = isSingleDir,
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
        ArchiveFormat.TarBz2 -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> (fastRatio * 0.96).coerceIn(0.05, 0.99)
            CompressionLevel.Normal -> (normalRatio * 0.92).coerceIn(0.05, 0.99)
            CompressionLevel.Maximum, CompressionLevel.Extreme -> (maxRatio * 0.88).coerceIn(0.05, 0.99)
        }
        ArchiveFormat.TarXz -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> (fastRatio * 0.92).coerceIn(0.04, 0.99)
            CompressionLevel.Normal -> (normalRatio * 0.86).coerceIn(0.04, 0.99)
            CompressionLevel.Maximum -> (maxRatio * 0.82).coerceIn(0.04, 0.99)
            CompressionLevel.Extreme -> (maxRatio * 0.78).coerceIn(0.04, 0.99)
        }
        ArchiveFormat.TarZst -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> fastRatio
            CompressionLevel.Normal -> (normalRatio * 0.95).coerceIn(0.05, 0.99)
            CompressionLevel.Maximum -> (maxRatio * 0.90).coerceIn(0.05, 0.99)
            CompressionLevel.Extreme -> (maxRatio * 0.85).coerceIn(0.05, 0.99)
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

private fun formatCapabilityHint(format: ArchiveFormat): String = when (format) {
    ArchiveFormat.Zip -> "Universal · Shrink-in-place"
    ArchiveFormat.SevenZ -> "LZMA2 MT · AES-256 & headers"
    ArchiveFormat.Rar -> "RAR5 · Shrink-in-place & AES"
    ArchiveFormat.Tar -> "Uncompressed bundle"
    ArchiveFormat.TarGz -> "Gzip tarball"
    ArchiveFormat.TarBz2 -> "Bzip2 tarball"
    ArchiveFormat.TarXz -> "Multi-threaded XZ · High ratio"
    ArchiveFormat.TarZst -> "Zstd tarball · Fast & modern"
}

private fun levelEngineHint(
    format: ArchiveFormat,
    level: CompressionLevel,
    isShrinkInPlaceZip: Boolean,
): String = when (level) {
    CompressionLevel.Store -> "No compression · Instant"
    CompressionLevel.Fast -> when (format) {
        ArchiveFormat.Zip -> "Deflate 1 · Fastest"
        ArchiveFormat.SevenZ -> "LZMA2 L1 · Fast"
        ArchiveFormat.Rar -> "RAR5 L1 · Fast"
        ArchiveFormat.TarGz -> "Gzip 1 · Fastest"
        ArchiveFormat.TarBz2 -> "Bzip2 1 · Fast"
        ArchiveFormat.TarXz -> "XZ MT 1 · Fast"
        ArchiveFormat.TarZst -> "Zstd 1 · Ultra-fast"
        ArchiveFormat.Tar -> "No compression"
    }
    CompressionLevel.Normal -> when (format) {
        ArchiveFormat.Zip -> "Deflate 6 · Balanced"
        ArchiveFormat.SevenZ -> "LZMA2 L5 · Balanced"
        ArchiveFormat.Rar -> "RAR5 L3 · Balanced"
        ArchiveFormat.TarGz -> "Gzip 6 · Balanced"
        ArchiveFormat.TarBz2 -> "Bzip2 6 · Balanced"
        ArchiveFormat.TarXz -> "XZ MT 6 · Balanced"
        ArchiveFormat.TarZst -> "Zstd 3 · Balanced"
        ArchiveFormat.Tar -> "No compression"
    }
    CompressionLevel.Maximum -> when (format) {
        ArchiveFormat.Zip -> "Deflate 9 · Tight"
        ArchiveFormat.SevenZ -> "LZMA2 L7 · Tight"
        ArchiveFormat.Rar -> "RAR5 L4 · Tight"
        ArchiveFormat.TarGz -> "Gzip 9 · Tight"
        ArchiveFormat.TarBz2 -> "Bzip2 9 · Tight"
        ArchiveFormat.TarXz -> "XZ MT 9 · Tight"
        ArchiveFormat.TarZst -> "Zstd 10 · Tight"
        ArchiveFormat.Tar -> "No compression"
    }
    CompressionLevel.Extreme -> when (format) {
        ArchiveFormat.Zip -> if (isShrinkInPlaceZip) "Deflate 9 · Shrink-in-place" else "Zstd 19 · Ultra-tight"
        ArchiveFormat.SevenZ -> "LZMA2 L9 · Max ratio"
        ArchiveFormat.Rar -> if (isShrinkInPlaceZip) "RAR5 L5 · Shrink-in-place" else "RAR5 L5 Solid · Max ratio"
        ArchiveFormat.TarGz -> "Gzip 9 · Max ratio"
        ArchiveFormat.TarBz2 -> "Bzip2 9 · Max ratio"
        ArchiveFormat.TarXz -> "XZ MT 9 · Ultra ratio"
        ArchiveFormat.TarZst -> "Zstd 19 · Ultra ratio"
        ArchiveFormat.Tar -> "No compression"
    }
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
    val haptic = LocalHapticFeedback.current
    var format by remember { mutableStateOf(ArchiveFormat.Zip) }
    var level by remember { mutableStateOf(CompressionLevel.Normal) }
    var password by remember { mutableStateOf("") }
    var zipEncryption by remember { mutableStateOf(ZipEncryptionMode.Aes256) }
    var encryptHeaders by remember { mutableStateOf(true) }
    var rawSingleFile by remember { mutableStateOf(false) }
    var split by remember { mutableStateOf(splitPresets.first()) }
    val isSingleFile = remember(inputs) { inputs.size == 1 && File(inputs[0]).isFile }
    var keepSources by remember { mutableStateOf(true) }
    var showAdvanced by remember { mutableStateOf(false) }

    var scanning by remember { mutableStateOf(inputs.isNotEmpty()) }
    var totalSourceBytes by remember { mutableLongStateOf(0L) }
    var largestFileBytes by remember { mutableLongStateOf(0L) }
    var freeBytes by remember { mutableLongStateOf(0L) }
    var totalEntries by remember { mutableIntStateOf(count) }
    var isSingleDirectory by remember { mutableStateOf(false) }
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
        isSingleDirectory = scan.isSingleDirectory
        fastRatio = scan.deflateFastRatio
        normalRatio = scan.deflateNormalRatio
        maxRatio = scan.deflateMaxRatio
        scanning = false
    }

    fun stripArchiveExtension(raw: String): String {
        val suffixes = listOf(
            ".tar.gz", ".tar.bz2", ".tar.xz", ".tar.zst",
            ".tgz", ".tbz2", ".txz", ".tzst",
            ".tar", ".zip", ".7z", ".rar",
            ".gz", ".bz2", ".xz", ".zst",
        )
        var s = raw.trim()
        for (ext in suffixes) {
            if (s.endsWith(ext, ignoreCase = true) && s.length > ext.length) {
                s = s.dropLast(ext.length)
                break
            }
        }
        return s.ifBlank { "Archive" }
    }

    fun switchFormat(next: ArchiveFormat) {
        val currentBase = stripArchiveExtension(name)
        format = next
        val useRaw = rawSingleFile && isSingleFile && next.rawExtension != null
        if (!useRaw) rawSingleFile = false
        val targetExt = if (useRaw) next.rawExtension!! else next.extension
        onName(currentBase + targetExt)
    }

    val supportsShrinkInPlace = when (format) {
        ArchiveFormat.Zip -> password.isEmpty() && isSingleDirectory && totalEntries > 1
        ArchiveFormat.Rar -> totalEntries > 1
        else -> false
    }
    val isTrueShrinkInPlace = !keepSources &&
        split.bytes == 0L &&
        supportsShrinkInPlace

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
    val reclaimedBytes = (totalSourceBytes - estOutputBytes).coerceAtLeast(0L)

    // True shrink-in-place only needs working room for one batch (largest single file's packed
    // size or 256 MB batch cap for RAR) + small header/journal overhead, never more than estOutputBytes.
    val largestEstPacked = if (totalSourceBytes > 0L && largestFileBytes > 0L) {
        ((largestFileBytes.toDouble() / totalSourceBytes.toDouble()) * estOutputBytes.toDouble())
            .toLong()
            .coerceAtLeast(1L)
    } else {
        largestFileBytes
    }
    val shrinkOverhead = (largestFileBytes / 20L).coerceIn(4L * 1024L, 8L * 1024L * 1024L)
    val shrinkWorkingPeak = when (format) {
        ArchiveFormat.Rar -> maxOf(largestEstPacked, minOf(estOutputBytes, 256L * 1024L * 1024L)) + shrinkOverhead
        else -> largestEstPacked + shrinkOverhead
    }.coerceAtMost(estOutputBytes)
    val peakNeeded = if (isTrueShrinkInPlace) shrinkWorkingPeak else estOutputBytes
    val requiredTotal = peakNeeded + keepFree
    val fits = freeBytes >= requiredTotal
    val shortByBytes = (requiredTotal - freeBytes).coerceAtLeast(0L)
    val dividerColor = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.08f)

    CronosBottomSheet(onDismissRequest = { if (!busy) onCancel() }, glow = CronosCyan) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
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
                if (isTrueShrinkInPlace) {
                    StatusPill(text = "Shrink in place", color = Success)
                    Spacer(Modifier.width(6.dp))
                }
                StatusPill(text = format.label, color = CronosCyan)
            }

            Spacer(Modifier.height(10.dp))

            // Hero Card: live Source, Archive Estimate, and Disk Impact (updates live with Keep source files)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(22.dp, glow = if (isTrueShrinkInPlace) Success else CronosCyan)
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
                        val ratioSuffix = if (!scanning && savedPercent > 0) " · -$savedPercent%" else ""
                        Text(
                            text = "${format.label} · $totalEntries ${if (totalEntries == 1) "entry" else "entries"} · ${effectiveLevel.label}$ratioSuffix",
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
                    CompressStatTile(
                        label = "SOURCE",
                        value = if (scanning) "…" else formatBytes(totalSourceBytes),
                        valueColor = TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    CompressStatTile(
                        label = "ARCHIVE",
                        value = if (scanning) "…" else formatBytes(estOutputBytes),
                        valueColor = if (!scanning && savedPercent > 0) CronosCyan else TextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    val impactLabel = if (keepSources) "EXTRA" else "SAVED"
                    val impactValue = when {
                        scanning -> "…"
                        keepSources -> formatBytes(estOutputBytes)
                        reclaimedBytes > 0L -> formatBytes(reclaimedBytes)
                        else -> "0 B"
                    }
                    val impactColor = when {
                        scanning -> TextSecondary
                        !keepSources && reclaimedBytes > 0L -> Success
                        else -> TextPrimary
                    }
                    CompressStatTile(
                        label = impactLabel,
                        value = impactValue,
                        valueColor = impactColor,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(10.dp))
                val spaceColor = if (scanning) CronosCyan else if (fits) Success else Danger
                val spaceRatio = if (freeBytes > 0L) {
                    (requiredTotal.toFloat() / freeBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    1f
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(spaceColor.copy(alpha = 0.10f))
                        .border(0.8.dp, spaceColor.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(spaceColor),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            text = when {
                                scanning -> "Checking storage…"
                                !fits -> "Not enough space"
                                isTrueShrinkInPlace -> "Fits · Shrink in place"
                                else -> "Fits safely"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (scanning) TextSecondary else spaceColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!scanning) {
                            Text(
                                text = "Free ${formatBytes(freeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                    if (!scanning) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { spaceRatio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape),
                            color = spaceColor,
                            trackColor = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.10f) else Color.White.copy(alpha = 0.10f),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (isTrueShrinkInPlace) {
                                    "Peak needed: ${formatBytes(peakNeeded)}"
                                } else {
                                    "Needs: ${formatBytes(peakNeeded)} (+${formatBytes(keepFree)} buffer)"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = TextPrimary,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!fits) {
                                Text(
                                    text = "Short ${formatBytes(shortByBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Danger,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            } else if (!keepSources && reclaimedBytes > 0L) {
                                Text(
                                    text = "Frees ~${formatBytes(reclaimedBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Success,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                        }
                        val tipText = when {
                            !fits && keepSources && supportsShrinkInPlace && split.bytes == 0L ->
                                "Turn off Keep source files below for shrink-in-place (~${formatBytes(shrinkWorkingPeak)} peak)."
                            !fits && !keepSources && !isTrueShrinkInPlace && totalEntries > 1 && split.bytes == 0L ->
                                "${format.label} packs as one stream. Switch to ZIP or RAR for shrink-in-place."
                            else -> null
                        }
                        if (tipText != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = tipText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (keepSources) CronosCyan else TextSecondary,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                            )
                        }
                    }
                }
            }

            ArchiveSectionLabel("Compression Settings")

            // Overhauled Settings Card: full-width sliding segmented bars with zero clipping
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

                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(0.6.dp).background(dividerColor))
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "FORMAT",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = formatCapabilityHint(format),
                        style = MaterialTheme.typography.labelSmall,
                        color = CronosCyan,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                val row1Formats = listOf(ArchiveFormat.Zip, ArchiveFormat.SevenZ, ArchiveFormat.Rar, ArchiveFormat.Tar)
                val row2Formats = listOf(ArchiveFormat.TarGz, ArchiveFormat.TarBz2, ArchiveFormat.TarXz, ArchiveFormat.TarZst)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(row1Formats, row2Formats).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            rowItems.forEach { itemFmt ->
                                val picked = itemFmt == format
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                        .clip(RoundedCornerShape(11.dp))
                                        .background(if (picked) CronosBlue else GlassWhite.copy(alpha = 0.05f))
                                        .border(
                                            0.8.dp,
                                            if (picked) CronosCyan.copy(alpha = 0.45f) else dividerColor,
                                            RoundedCornerShape(11.dp),
                                        )
                                        .bounceClick(enabled = !busy, pressedScale = 0.94f) {
                                            if (itemFmt != format) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                switchFormat(itemFmt)
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = itemFmt.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (picked) onAccentColor() else TextSecondary,
                                        fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = format != ArchiveFormat.Tar,
                    enter = fadeIn(tween(170)) + expandVertically(spring(dampingRatio = 0.84f, stiffness = 440f)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(150)),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(12.dp))
                        Box(Modifier.fillMaxWidth().height(0.6.dp).background(dividerColor))
                        Spacer(Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "COMPRESSION",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp,
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = levelEngineHint(format, level, isTrueShrinkInPlace),
                                style = MaterialTheme.typography.labelSmall,
                                color = CronosCyan,
                                fontWeight = FontWeight.Medium,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        CompressSegmentedBar(
                            options = CompressionLevel.entries.map { it.name to it.label },
                            selectedKey = level.name,
                            enabled = !busy,
                            onSelect = { key ->
                                CompressionLevel.entries.firstOrNull { it.name == key }?.let { chosen ->
                                    if (chosen != level) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        level = chosen
                                    }
                                }
                            },
                        )
                        Spacer(Modifier.height(7.dp))
                        CompressionStrengthMeter(
                            activeSteps = CompressionLevel.entries.indexOf(level) + 1,
                            totalSteps = CompressionLevel.entries.size,
                        )
                    }
                }

                if (isSingleFile && format.rawExtension != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .bounceClick(enabled = !busy, pressedScale = 0.98f) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val nextRaw = !rawSingleFile
                                rawSingleFile = nextRaw
                                val baseName = stripArchiveExtension(name)
                                val ext = if (nextRaw) format.rawExtension!! else format.extension
                                onName(baseName + ext)
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Raw ${format.rawExtension} stream (no TAR)",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Direct single-file stream — ideal for .iso, .img, .sql or logs.",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Switch(
                            checked = rawSingleFile,
                            enabled = !busy,
                            onCheckedChange = { nextRaw ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                rawSingleFile = nextRaw
                                val baseName = stripArchiveExtension(name)
                                val ext = if (nextRaw) format.rawExtension!! else format.extension
                                onName(baseName + ext)
                            },
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(0.6.dp).background(dividerColor))
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .bounceClick(enabled = !busy, pressedScale = 0.98f) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            keepSources = !keepSources
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Keep source files",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = when {
                                keepSources -> "Originals stay untouched after packing."
                                isTrueShrinkInPlace && format == ArchiveFormat.Rar ->
                                    "Batched RAR5 shrink-in-place — verifies & frees space as files pack."
                                isTrueShrinkInPlace ->
                                    "Journaled shrink-in-place — verifies & frees space as files pack."
                                format == ArchiveFormat.Zip || format == ArchiveFormat.Rar ->
                                    "Safely deletes originals once packing finishes."
                                else ->
                                    "Deletes originals after packing finishes (shrink-in-place: ZIP or RAR)."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isTrueShrinkInPlace) Success else TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = keepSources,
                        enabled = !busy,
                        onCheckedChange = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            keepSources = it
                        },
                    )
                }

                Spacer(Modifier.height(10.dp))
                Box(Modifier.fillMaxWidth().height(0.6.dp).background(dividerColor))
                Spacer(Modifier.height(8.dp))

                // Collapsible Advanced section (Password + Split Volumes)
                val advSummary = buildList {
                    if (password.isNotEmpty() && format.supportsPassword) {
                        add(if (format == ArchiveFormat.Zip) zipEncryption.label else "AES-256")
                    }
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
                        if (format.supportsPassword) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text("Password (optional)") },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            )
                            if (password.isNotEmpty() && format == ArchiveFormat.Zip) {
                                Spacer(Modifier.height(8.dp))
                                CompressSegmentedBar(
                                    options = ZipEncryptionMode.entries.map { it.id to it.label },
                                    selectedKey = zipEncryption.id,
                                    enabled = !busy,
                                    onSelect = { id ->
                                        ZipEncryptionMode.entries.firstOrNull { it.id == id }?.let { zipEncryption = it }
                                    },
                                )
                            }
                            if (password.isNotEmpty() && format == ArchiveFormat.SevenZ) {
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Encrypt file names (headers)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Switch(
                                        checked = encryptHeaders,
                                        enabled = !busy,
                                        onCheckedChange = { encryptHeaders = it },
                                    )
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                        Text(
                            text = "SPLIT VOLUMES",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.8.sp,
                        )
                        Spacer(Modifier.height(6.dp))
                        SplitPresetGrid(
                            presets = splitPresets,
                            selected = split,
                            enabled = !busy,
                            onSelect = { chosen ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                split = chosen
                            },
                        )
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
                    trackColor = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.10f) else Color.White.copy(alpha = 0.10f),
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
                    val useRaw = rawSingleFile && isSingleFile && format.rawExtension != null
                    val wantExt = if (useRaw) format.rawExtension!! else format.extension
                    val finalName = if (trimmed.endsWith(wantExt, ignoreCase = true)) {
                        trimmed
                    } else {
                        trimmed + wantExt
                    }
                    onCompress(
                        AdvancedCompressRequest(
                            fileName = finalName,
                            format = format,
                            level = effectiveLevel,
                            password = password.takeIf { it.isNotEmpty() && format.supportsPassword },
                            splitBytes = split.bytes,
                            keepSources = keepSources,
                            encryption = zipEncryption,
                            encryptHeaders = encryptHeaders,
                            rawSingleFile = useRaw,
                        ),
                    )
                },
            )
        }
    }
}

@Composable
private fun CompressStatTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val animatedValueColor by animateColorAsState(
        targetValue = valueColor,
        animationSpec = tween(180),
        label = "compressStatColor",
    )
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .border(
                width = 0.8.dp,
                color = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.08f),
                shape = RoundedCornerShape(16.dp),
            )
            .padding(horizontal = 8.dp, vertical = 9.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            fontSize = 10.sp,
            letterSpacing = 0.5.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = animatedValueColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompressSegmentedBar(
    options: List<Pair<String, String>>,
    selectedKey: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    if (options.isEmpty()) return
    val fgSelected = onAccentColor()
    val selectedIdx = options.indexOfFirst { it.first == selectedKey }.coerceAtLeast(0)
    val animatedIdx by animateFloatAsState(
        targetValue = selectedIdx.toFloat(),
        animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.76f, stiffness = 460f) else tween(0),
        label = "compressSegSlide",
    )
    val trackBorder = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.10f) else Color.White.copy(alpha = 0.10f)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.06f))
            .border(0.8.dp, trackBorder, RoundedCornerShape(14.dp))
            .padding(3.dp),
    ) {
        val slotWidth = maxWidth / options.size
        val slotPx = with(LocalDensity.current) { slotWidth.toPx() }
        val pillBrush = remember(CronosBlue, CronosCyan) {
            Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))
        }

        Box(
            modifier = Modifier
                .width(slotWidth)
                .height(34.dp)
                .graphicsLayer { translationX = animatedIdx * slotPx }
                .padding(horizontal = 1.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(pillBrush),
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { (key, label) ->
                val selected = key == selectedKey
                val labelColor by animateColorAsState(
                    targetValue = if (selected) fgSelected else TextSecondary,
                    animationSpec = tween(150),
                    label = "compressSegLabel",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .bounceClick(enabled = enabled, pressedScale = 0.94f) { onSelect(key) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = labelColor,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompressionStrengthMeter(
    activeSteps: Int,
    totalSteps: Int,
) {
    val inactiveColor = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.08f)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 1..totalSteps) {
            val active = i <= activeSteps
            val segColor by animateColorAsState(
                targetValue = when {
                    !active -> inactiveColor
                    i == totalSteps -> CronosCyan
                    else -> CronosBlue.copy(alpha = 0.65f + (i.toFloat() / totalSteps.toFloat()) * 0.35f)
                },
                animationSpec = tween(180),
                label = "strengthStep",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(segColor),
            )
        }
    }
}

@Composable
private fun SplitPresetGrid(
    presets: List<SplitPreset>,
    selected: SplitPreset,
    enabled: Boolean,
    onSelect: (SplitPreset) -> Unit,
) {
    val rows = remember(presets) { presets.chunked(4) }
    val fgSelected = onAccentColor()
    val pillBrush = remember(CronosBlue, CronosCyan) {
        Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))
    }
    val borderInactive = if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.10f) else Color.White.copy(alpha = 0.10f)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { rowPresets ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowPresets.forEach { preset ->
                    val isSelected = preset == selected
                    val bgMod = if (isSelected) {
                        Modifier.background(pillBrush)
                    } else {
                        Modifier
                            .background(GlassWhite.copy(alpha = 0.06f))
                            .border(0.8.dp, borderInactive, RoundedCornerShape(11.dp))
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(32.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .then(bgMod)
                            .bounceClick(enabled = enabled, pressedScale = 0.94f) { onSelect(preset) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) fgSelected else TextSecondary,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                repeat(4 - rowPresets.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
