package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.CronosSquishSwitch
import com.cronosmanager.app.data.Compressor
import com.cronosmanager.app.ui.components.cronosExpandExit
import com.cronosmanager.app.ui.components.cronosExpandEnter
import com.cronosmanager.app.ui.components.CronosMotion
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.foundation.layout.heightIn
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.ui.components.GlassChip
import java.nio.file.Files
import androidx.compose.runtime.produceState
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.data.ZipEncryptionMode
import android.os.StatFs
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
    val zipInPlaceSupported: Boolean,
    val deflateFastRatio: Double,
    val deflateNormalRatio: Double,
    val deflateMaxRatio: Double,
)

/**
 * Samples interior 64 KiB slices from the largest source files using 64-bit Long offsets
 * (safe for >2 GB game assets) and computes a size-weighted Deflate compressibility ratio.
 * Avoids offset-0 header bias and never promises fake savings on pre-compressed game packs.
 */
private fun sampleRealCompressibility(inputs: List<String>, destDir: String, fallbackCount: Int): SampleScanResult {
    val isSingleDir = inputs.size == 1 && File(inputs.first()).isDirectory
    val zipInPlaceSupported = isSingleDir && Compressor.supportsZipInPlace(inputs.first(), destDir)
    val allFiles = ArrayList<File>()
    var totalBytes = 0L
    var largestFileBytes = 0L
    fun walk(f: File) {
        if (Files.isSymbolicLink(f.toPath())) return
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
        return SampleScanResult(totalBytes, largestFileBytes, freeBytes, fallbackCount, isSingleDir, zipInPlaceSupported, 1.0, 1.0, 1.0)
    }

    fun measureDeflate(bytes: ByteArray, level: Int): Double {
        if (bytes.isEmpty()) return 1.0
        val deflater = Deflater(level, true)
        try {
            deflater.setInput(bytes)
            deflater.finish()
            val outBuf = ByteArray(32 * 1024)
            var compressed = 0L
            while (!deflater.finished()) {
                val n = deflater.deflate(outBuf)
                if (n == 0 && deflater.needsInput()) break
                compressed += n
            }
            return (compressed.toDouble() / bytes.size.toDouble()).coerceIn(0.05, 1.0)
        } finally {
            deflater.end()
        }
    }

    val sliceSize = 64 * 1024
    val maxSlicesPerFile = 3
    val topFiles = allFiles.sortedByDescending { it.length() }.take(12)
    val sliceBuf = ByteArray(sliceSize)
    var weightSum = 0.0
    var wFast = 0.0
    var wNormal = 0.0
    var wMax = 0.0

    for (f in topFiles) {
        val len = f.length()
        if (len <= 0L) continue
        val fileSample = runCatching {
            val out = ByteArrayOutputStream(minOf(len, (sliceSize * maxSlicesPerFile).toLong()).toInt())
            RandomAccessFile(f, "r").use { raf ->
                if (len <= sliceSize.toLong() * maxSlicesPerFile.toLong()) {
                    val buf = ByteArray(len.toInt())
                    raf.readFully(buf)
                    out.write(buf)
                } else {
                    val usable = (len - sliceSize.toLong()).coerceAtLeast(0L)
                    val anchors = doubleArrayOf(0.15, 0.48, 0.78)
                    for (frac in anchors) {
                        val pos = (usable.toDouble() * frac).toLong().coerceIn(0L, usable)
                        raf.seek(pos)
                        val k = raf.read(sliceBuf, 0, sliceSize)
                        if (k > 0) out.write(sliceBuf, 0, k)
                    }
                }
            }
            out.toByteArray()
        }.getOrNull() ?: continue
        if (fileSample.isEmpty()) continue

        val weight = len.toDouble()
        weightSum += weight
        wFast += measureDeflate(fileSample, 1) * weight
        wNormal += measureDeflate(fileSample, 6) * weight
        wMax += measureDeflate(fileSample, 9) * weight
    }

    if (weightSum <= 0.0) {
        return SampleScanResult(totalBytes, largestFileBytes, freeBytes, allFiles.size.coerceAtLeast(fallbackCount), isSingleDir, zipInPlaceSupported, 1.0, 1.0, 1.0)
    }

    return SampleScanResult(
        totalBytes = totalBytes,
        largestFileBytes = largestFileBytes,
        freeBytes = freeBytes,
        fileCount = allFiles.size.coerceAtLeast(fallbackCount),
        isSingleDirectory = isSingleDir,
        zipInPlaceSupported = zipInPlaceSupported,
        deflateFastRatio = (wFast / weightSum).coerceIn(0.05, 1.0),
        deflateNormalRatio = (wNormal / weightSum).coerceIn(0.05, 1.0),
        deflateMaxRatio = (wMax / weightSum).coerceIn(0.05, 1.0),
    )
}

/**
 * Scales extra codec efficiency strictly against the actually compressible fraction `(1 - baseRatio)`
 * so pre-compressed data (high-entropy game assets, video, encrypted blobs) never shows fake savings.
 */
private fun scaleCodecGain(baseRatio: Double, extraFractionOfCompressible: Double): Double {
    val compressible = (1.0 - baseRatio).coerceIn(0.0, 1.0)
    val extraSaved = compressible * extraFractionOfCompressible
    return (baseRatio - extraSaved).coerceIn(0.04, 1.0)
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
            CompressionLevel.Extreme -> if (isShrinkInPlaceZip) maxRatio else scaleCodecGain(maxRatio, 0.14)
        }
        ArchiveFormat.TarGz -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> fastRatio
            CompressionLevel.Normal -> normalRatio
            CompressionLevel.Maximum, CompressionLevel.Extreme -> maxRatio
        }
        ArchiveFormat.TarBz2 -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> scaleCodecGain(fastRatio, 0.08)
            CompressionLevel.Normal -> scaleCodecGain(normalRatio, 0.14)
            CompressionLevel.Maximum, CompressionLevel.Extreme -> scaleCodecGain(maxRatio, 0.18)
        }
        ArchiveFormat.TarXz -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> scaleCodecGain(fastRatio, 0.14)
            CompressionLevel.Normal -> scaleCodecGain(normalRatio, 0.22)
            CompressionLevel.Maximum -> scaleCodecGain(maxRatio, 0.28)
            CompressionLevel.Extreme -> scaleCodecGain(maxRatio, 0.34)
        }
        ArchiveFormat.TarZst -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> fastRatio
            CompressionLevel.Normal -> scaleCodecGain(normalRatio, 0.10)
            CompressionLevel.Maximum -> scaleCodecGain(maxRatio, 0.16)
            CompressionLevel.Extreme -> scaleCodecGain(maxRatio, 0.22)
        }
        ArchiveFormat.SevenZ -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> scaleCodecGain(fastRatio, 0.14)
            CompressionLevel.Normal -> scaleCodecGain(normalRatio, 0.22)
            CompressionLevel.Maximum -> scaleCodecGain(maxRatio, 0.28)
            CompressionLevel.Extreme -> scaleCodecGain(maxRatio, 0.34)
        }
        ArchiveFormat.Rar -> when (level) {
            CompressionLevel.Store -> 1.0
            CompressionLevel.Fast -> scaleCodecGain(fastRatio, 0.08)
            CompressionLevel.Normal -> scaleCodecGain(normalRatio, 0.14)
            CompressionLevel.Maximum -> scaleCodecGain(maxRatio, 0.20)
            CompressionLevel.Extreme -> if (isShrinkInPlaceZip) scaleCodecGain(maxRatio, 0.22) else scaleCodecGain(maxRatio, 0.28)
        }
        ArchiveFormat.Tar -> 1.0
    }
    return (totalBytes.toDouble() * ratio).toLong().coerceIn(1L, totalBytes)
}

private fun formatCapabilityHint(format: ArchiveFormat): String = when (format) {
    ArchiveFormat.Zip -> "Works everywhere · Saves space"
    ArchiveFormat.SevenZ -> "Smallest size · Password"
    ArchiveFormat.Rar -> "RAR5 · Saves space & Password"
    ArchiveFormat.Tar -> "Fast bundle · No compression"
    ArchiveFormat.TarGz -> "Standard Linux archive"
    ArchiveFormat.TarBz2 -> "Smaller Linux archive"
    ArchiveFormat.TarXz -> "High compression · Multi-core"
    ArchiveFormat.TarZst -> "Very fast · Modern compression"
}

private fun levelEngineHint(
    format: ArchiveFormat,
    level: CompressionLevel,
    isShrinkInPlaceZip: Boolean,
): String = when (level) {
    CompressionLevel.Store -> "No compression · Instant"
    CompressionLevel.Fast -> when (format) {
        ArchiveFormat.Tar -> "No compression"
        ArchiveFormat.TarZst -> "Ultra-fast"
        ArchiveFormat.Zip, ArchiveFormat.TarGz -> "Fastest"
        ArchiveFormat.SevenZ, ArchiveFormat.Rar, ArchiveFormat.TarBz2, ArchiveFormat.TarXz -> "Fast"
    }
    CompressionLevel.Normal -> when (format) {
        ArchiveFormat.Tar -> "No compression"
        ArchiveFormat.Zip, ArchiveFormat.SevenZ, ArchiveFormat.Rar,
        ArchiveFormat.TarGz, ArchiveFormat.TarBz2, ArchiveFormat.TarXz, ArchiveFormat.TarZst -> "Balanced speed & size"
    }
    CompressionLevel.Maximum -> when (format) {
        ArchiveFormat.Tar -> "No compression"
        ArchiveFormat.Zip, ArchiveFormat.SevenZ, ArchiveFormat.Rar,
        ArchiveFormat.TarGz, ArchiveFormat.TarBz2, ArchiveFormat.TarXz, ArchiveFormat.TarZst -> "Smaller size"
    }
    CompressionLevel.Extreme -> when (format) {
        ArchiveFormat.Zip -> if (isShrinkInPlaceZip) "Maximum · Saves space" else "Smallest size"
        ArchiveFormat.Rar -> if (isShrinkInPlaceZip) "Maximum · Saves space" else "Smallest solid RAR5"
        ArchiveFormat.Tar -> "No compression"
        ArchiveFormat.SevenZ, ArchiveFormat.TarGz, ArchiveFormat.TarBz2,
        ArchiveFormat.TarXz, ArchiveFormat.TarZst -> "Smallest size"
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
    var showPassword by remember { mutableStateOf(false) }
    var zipEncryption by remember { mutableStateOf(ZipEncryptionMode.Aes256) }
    var encryptHeaders by remember { mutableStateOf(true) }
    var rawSingleFile by remember { mutableStateOf(false) }
    var split by remember { mutableStateOf(splitPresets.first()) }
    val isSingleFile by produceState(initialValue = false, inputs) {
        value = if (inputs.size == 1) {
            withContext(Dispatchers.IO) { File(inputs[0]).isFile }
        } else {
            false
        }
    }
    var keepSources by remember { mutableStateOf(true) }
    var showAdvanced by remember { mutableStateOf(false) }

    var scanning by remember { mutableStateOf(inputs.isNotEmpty()) }
    var totalSourceBytes by remember { mutableLongStateOf(0L) }
    var largestFileBytes by remember { mutableLongStateOf(0L) }
    var freeBytes by remember { mutableLongStateOf(0L) }
    var totalEntries by remember { mutableIntStateOf(count) }
    var isSingleDirectory by remember { mutableStateOf(false) }
    var zipInPlaceSupported by remember { mutableStateOf(false) }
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
        zipInPlaceSupported = scan.zipInPlaceSupported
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
        val targetExt = if (useRaw) (next.rawExtension ?: next.extension) else next.extension
        onName(currentBase + targetExt)
    }

    val supportsShrinkInPlace = when (format) {
        ArchiveFormat.Zip -> password.isEmpty() && isSingleDirectory && totalEntries > 1 && zipInPlaceSupported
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
    // Split volumes write the full staged archive before splitting into .001/.002 parts.
    val peakNeeded = when {
        isTrueShrinkInPlace -> shrinkWorkingPeak
        split.bytes > 0L -> estOutputBytes * 2L
        else -> estOutputBytes
    }
    val requiredTotal = peakNeeded + keepFree
    val fits = freeBytes >= requiredTotal
    val shortByBytes = (requiredTotal - freeBytes).coerceAtLeast(0L)
    val dividerColor = glassHairlineColor(0.08f)
    val pendingRarResumeBytes by produceState<Long?>(initialValue = null, destDir, name, format, isTrueShrinkInPlace) {
        value = if (format == ArchiveFormat.Rar && isTrueShrinkInPlace && name.isNotBlank()) {
            val trimmed = name.trim()
            val rarName = if (trimmed.endsWith(".rar", ignoreCase = true)) trimmed else "$trimmed.rar"
            withContext(Dispatchers.IO) {
                val f = File(destDir, "$rarName.cronos-rar-packing")
                if (f.isFile) f.length() else null
            }
        } else {
            null
        }
    }
    val isIncompressibleData = !scanning && totalSourceBytes > 0L && maxRatio >= 0.92 &&
        format != ArchiveFormat.Tar && effectiveLevel != CompressionLevel.Store

    CronosBottomSheet(onDismissRequest = onCancel, glow = CronosCyan) {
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
                            trackColor = glassTrackColor(0.10f),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = when {
                                    isTrueShrinkInPlace -> "Peak needed: ${formatBytes(peakNeeded)}"
                                    split.bytes > 0L -> "Split peak: ${formatBytes(peakNeeded)} (+${formatBytes(keepFree)} buffer)"
                                    else -> "Needs: ${formatBytes(peakNeeded)} (+${formatBytes(keepFree)} buffer)"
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
                        val canSuggestShrinkPack = !fits && keepSources && supportsShrinkInPlace && split.bytes == 0L
                        val canSuggestRarShrink = !fits && !isTrueShrinkInPlace && format != ArchiveFormat.Rar && totalEntries > 1 && split.bytes == 0L
                        val tipText = when {
                            canSuggestShrinkPack ->
                                "Shrink-in-place fits in ~${formatBytes(shrinkWorkingPeak)} peak."
                            canSuggestRarShrink ->
                                "${format.label} needs full space on this storage. Switch to RAR5 for batched shrink-in-place."
                            else -> null
                        }
                        if (tipText != null) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = tipText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (canSuggestShrinkPack) CronosCyan else TextSecondary,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                if (canSuggestShrinkPack && !busy) {
                                    GlassChip(text = "Shrink-in-Place", selected = true) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        keepSources = false
                                    }
                                } else if (canSuggestRarShrink && !busy) {
                                    GlassChip(text = "Use RAR5", selected = true) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        keepSources = false
                                        switchFormat(ArchiveFormat.Rar)
                                    }
                                }
                            }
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
                                        .heightIn(min = 36.dp)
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
                                        }
                                        .padding(horizontal = 4.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = itemFmt.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (picked) onAccentColor() else TextSecondary,
                                        fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = format != ArchiveFormat.Tar,
                    enter = cronosExpandEnter(),
                    exit = cronosExpandExit(),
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
                                val ext = if (nextRaw) (format.rawExtension ?: format.extension) else format.extension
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
                        CronosSquishSwitch(
                            checked = rawSingleFile,
                            enabled = !busy,
                            onCheckedChange = { nextRaw ->
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                rawSingleFile = nextRaw
                                val baseName = stripArchiveExtension(name)
                                val ext = if (nextRaw) (format.rawExtension ?: format.extension) else format.extension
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
                                format == ArchiveFormat.Zip ->
                                    "Verifies full ZIP archive before deleting originals."
                                format == ArchiveFormat.Rar ->
                                    "Safely deletes originals once packing finishes."
                                else ->
                                    "Deletes originals after packing finishes (shrink-in-place: ZIP or RAR)."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isTrueShrinkInPlace) Success else TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    CronosSquishSwitch(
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
                    val advChevDeg by animateFloatAsState(
                        targetValue = if (showAdvanced) 180f else 0f,
                        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosMicroSpring() else tween(0),
                        label = "compressAdvChevron",
                    )
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.graphicsLayer { rotationZ = advChevDeg },
                    )
                }

                AnimatedVisibility(
                    visible = showAdvanced,
                    enter = cronosExpandEnter(),
                    exit = cronosExpandExit(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        if (format.supportsPassword) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !busy,
                                label = { Text("Password (optional)") },
                                singleLine = true,
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = if (showPassword) "Hide password" else "Show password",
                                            tint = TextSecondary,
                                        )
                                    }
                                },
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
                                    CronosSquishSwitch(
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
            Spacer(Modifier.height(6.dp))
        }

        Box(Modifier.fillMaxWidth().height(0.8.dp).background(dividerColor))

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
                val smoothFrac by animateFloatAsState(
                    targetValue = frac,
                    animationSpec = if (MotionPrefs.enabled) CronosMotion.iosSpatialSpring() else tween(0),
                    label = "compressProgress",
                )
                LinearProgressIndicator(
                    progress = { smoothFrac },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                    color = CronosCyan,
                    trackColor = glassTrackColor(0.10f),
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

        val resumeSize = pendingRarResumeBytes
        if (resumeSize != null && !busy) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Found interrupted RAR (${formatBytes(resumeSize)}) — tapping Resume will continue cleanly without re-packing finished files.",
                style = MaterialTheme.typography.labelSmall,
                color = CronosCyan,
            )
        } else if (isIncompressibleData && !busy) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Already compressed (~${100 - (maxRatio * 100).toInt()}% shrinkable). Store finishes fastest with minimal heat.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Warning,
                    modifier = Modifier.weight(1f),
                )
                GlassChip(text = "Use Store", selected = true) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    level = CompressionLevel.Store
                }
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
                text = when {
                    busy -> "Packing…"
                    resumeSize != null -> "Resume RAR packing"
                    else -> "Compress archive"
                },
                modifier = Modifier.weight(0.62f),
                enabled = !busy && name.isNotBlank() && count > 0,
                onClick = {
                    val trimmed = name.trim()
                    val useRaw = rawSingleFile && isSingleFile && format.rawExtension != null
                    val wantExt = if (useRaw) (format.rawExtension ?: format.extension) else format.extension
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
                color = glassHairlineColor(0.08f),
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
    val trackBorder = glassHairlineColor(0.10f)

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
                .height(36.dp)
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
                        .height(36.dp)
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
    val inactiveColor = glassTrackColor(0.08f)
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
    val borderInactive = glassHairlineColor(0.10f)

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
                            .heightIn(min = 34.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .then(bgMod)
                            .bounceClick(enabled = enabled, pressedScale = 0.94f) { onSelect(preset) }
                            .padding(horizontal = 4.dp, vertical = 5.dp),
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
