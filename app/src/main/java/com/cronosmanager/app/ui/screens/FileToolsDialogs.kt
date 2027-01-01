package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.CronosSquishSwitch
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.CronosMotion
import com.cronosmanager.app.data.BatchRenamePreview
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.glassMarkerColor
import com.cronosmanager.app.ui.components.glassHairlineColor
import androidx.compose.runtime.produceState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.DeviceStorageSpace
import com.cronosmanager.app.data.FileOperations
import com.cronosmanager.app.data.PrivilegedFileAccess
import com.cronosmanager.app.data.ShizukuHelper
import com.cronosmanager.app.data.StorageAnalyzerCache
import com.cronosmanager.app.data.StorageCategoryStat
import com.cronosmanager.app.data.buildRenamePreview
import com.cronosmanager.app.data.deepAnalyzeStorage
import com.cronosmanager.app.data.findDuplicateFiles
import com.cronosmanager.app.data.hasUsageStatsPermission
import com.cronosmanager.app.data.quickAnalyzeStorage
import com.cronosmanager.app.data.readDeviceStorageSpace
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.cronosmanager.app.ui.components.bounceClick
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.rounded.CleaningServices
import com.cronosmanager.app.data.CacheCleanResult
import com.cronosmanager.app.data.CacheCleaner
import com.cronosmanager.app.data.CacheScanReport
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.collectAsState
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.graphicsLayer
import com.cronosmanager.app.service.CacheCleanerAccessibilityService

@Composable
fun StorageUsageRing(
    fraction: Float,
    size: Dp = 104.dp,
    strokeWidth: Dp = 11.dp,
) {
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    val animatedFraction by animateFloatAsState(
        targetValue = if (started) fraction.coerceIn(0f, 1f) else 0f,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosNavSpring() else tween(0),
        label = "storageRing",
    )
    val ringBrush = remember(CronosBlue, CronosCyan) { Brush.sweepGradient(listOf(CronosBlue, CronosCyan, CronosBlue)) }
    val percent = (animatedFraction * 100f).roundToInt()
    Box(Modifier.size(size), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            drawArc(
                glassTrackColor(0.10f),
                -90f,
                360f,
                false,
                Offset(inset, inset),
                arcSize,
                style = Stroke(strokePx, cap = StrokeCap.Round),
            )
            if (animatedFraction > 0f) {
                drawArc(
                    ringBrush,
                    -90f,
                    360f * animatedFraction,
                    false,
                    Offset(inset, inset),
                    arcSize,
                    style = Stroke(strokePx, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$percent%",
                style = if (size >= 100.dp) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Text("Used", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
    }
}

@Composable
fun BatchRenameDialog(
    paths: List<String>,
    onDone: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val renameSeed by produceState(
        initialValue = Triple<List<File>, Set<String>, Map<String, Boolean>>(emptyList(), emptySet(), emptyMap()),
        paths,
    ) {
        value = withContext(Dispatchers.IO) {
            val valid = paths.map { File(it) }.filter { it.exists() || PrivilegedFileAccess.supports(it.absolutePath) }
            val siblings = valid.firstOrNull()?.parentFile?.list()?.toSet().orEmpty()
            val fileFlags = valid.associate { it.absolutePath to it.isFile }
            Triple(valid, siblings, fileFlags)
        }
    }
    val files = renameSeed.first
    val siblingNames = renameSeed.second
    val isFileMap = renameSeed.third
    var prefix by remember { mutableStateOf("") }
    var suffix by remember { mutableStateOf("") }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var useNumbering by remember { mutableStateOf(true) }
    var keepExtension by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }

    val preview = remember(files, siblingNames, isFileMap, prefix, suffix, useNumbering, findText, replaceText, keepExtension) {
        buildRenamePreview(
            files = files,
            prefix = prefix,
            suffix = suffix,
            startIndex = if (useNumbering) 1 else -1,
            findText = findText,
            replaceText = replaceText,
            keepExtension = keepExtension,
            siblingNames = siblingNames,
            isFileMap = isFileMap,
        )
    }
    val collisions = preview.count { it.collision }
    val changedCount = preview.count { it.targetName != it.source.name }

    CronosBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, glow = CronosCyan) {
            Text("Batch rename", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Text("${files.size} selected items", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(10.dp))

            Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = prefix,
                        onValueChange = { prefix = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Prefix", color = TextSecondary) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = suffix,
                        onValueChange = { suffix = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Suffix", color = TextSecondary) },
                        singleLine = true,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = findText,
                        onValueChange = { findText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Find", color = TextSecondary) },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = replaceText,
                        onValueChange = { replaceText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Replace", color = TextSecondary) },
                        singleLine = true,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Add numbering (_01, _02)", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    CronosSquishSwitch(checked = useNumbering, onCheckedChange = { useNumbering = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Keep file extension", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    CronosSquishSwitch(checked = keepExtension, onCheckedChange = { keepExtension = it })
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (collisions > 0) "Preview ($collisions name conflicts)" else "Preview",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (collisions > 0) Warning else CronosCyan,
                )
                Spacer(Modifier.height(6.dp))
                preview.take(8).forEach { item ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(GlassWhite.copy(alpha = 0.05f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = item.source.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = item.targetName,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (item.collision) Warning else TextPrimary,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (preview.size > 8) {
                    Text(
                        text = "+${preview.size - 8} more items",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { if (!busy) onDismiss() }
                PrimaryButton(
                    text = when {
                        busy -> "Renaming…"
                        changedCount == 0 && preview.isNotEmpty() -> "No changes"
                        else -> "Apply ($changedCount)"
                    },
                    modifier = Modifier.weight(1f),
                    enabled = !busy && changedCount > 0 && collisions == 0,
                ) {
                    busy = true
                    scope.launch {
                        val renamed = withContext(Dispatchers.IO) {
                            val todo = preview.filter { it.targetName != it.source.name }
                            val sourceLower = todo.mapTo(HashSet(todo.size)) { it.source.name.lowercase() }
                            val needsTwoPass = todo.any { it.targetName.lowercase() in sourceLower }
                            var ok = 0
                            if (!needsTwoPass) {
                                for (item in todo) {
                                    if (FileOperations.rename(item.source, item.targetName).isSuccess) ok++
                                }
                            } else {
                                // Atomic 2-pass hop so shifted sequences (02,03 -> 01,02) or swaps never collide
                                val stamp = System.nanoTime()
                                val staged = ArrayList<Pair<File, BatchRenamePreview>>(todo.size)
                                todo.forEachIndexed { idx, item ->
                                    val tempName = ".cronos-batch-$stamp-$idx-${item.source.name}"
                                    val moved = FileOperations.rename(item.source, tempName).getOrNull()
                                    if (moved != null) staged.add(moved to item)
                                }
                                for ((tempFile, item) in staged) {
                                    if (FileOperations.rename(tempFile, item.targetName).isSuccess) {
                                        ok++
                                    } else {
                                        // Restore original name if final hop failed
                                        FileOperations.rename(tempFile, item.source.name)
                                    }
                                }
                            }
                            ok
                        }
                        busy = false
                        onDone("Renamed $renamed of $changedCount items.")
                    }
                }
            }
    }
}
private fun categoryAccent(key: String): Color = when (key) {
    "images" -> Color(0xFFE94F7A)
    "videos" -> Color(0xFF9B5DE5)
    "apks" -> Color(0xFF4ADE80)
    "archives" -> Color(0xFF38BDF8)
    "documents" -> Color(0xFFFBBF24)
    "audio" -> Color(0xFFFB923C)
    "apps" -> Color(0xFF2DD4BF)
    "system" -> Color(0xFF7C83B8)
    "other" -> Color(0xFF60A5FA)
    else -> Color(0xFF94A3B8)
}

@Composable
private fun CategoryStackedBar(
    categories: List<StorageCategoryStat>,
    usedBytes: Long,
    totalBytes: Long,
) {
    val safeTotal = totalBytes.coerceAtLeast(usedBytes).coerceAtLeast(1L)
    val usedFraction = (usedBytes.toFloat() / safeTotal.toFloat()).coerceIn(0f, 1f)
    val nonZero = categories.filter { it.bytes > 0L }
    val sumCat = nonZero.sumOf { it.bytes }.coerceAtLeast(1L)

    val fallbackColors = remember(CronosBlue, CronosCyan) { listOf(CronosBlue, CronosCyan) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(50))
            .background(glassTrackColor(0.08f))
            .drawWithCache {
                val fallbackBrush = Brush.horizontalGradient(fallbackColors)
                onDrawBehind {
                    val usedWidth = size.width * usedFraction
                    if (nonZero.isEmpty()) {
                        if (usedWidth > 0f) {
                            drawRect(
                                brush = fallbackBrush,
                                size = Size(usedWidth, size.height),
                            )
                        }
                        return@onDrawBehind
                    }
        var x = 0f
        nonZero.forEach { stat ->
            val slice = usedWidth * (stat.bytes.toFloat() / sumCat.toFloat())
            val w = slice.coerceAtMost(usedWidth - x)
            if (w > 0f) {
                drawRect(
                    color = categoryAccent(stat.key),
                    topLeft = Offset(x, 0f),
                    size = Size(w, size.height),
                )
                x += w
            }
        }
                    }
            },
    )
}

@Composable
private fun AnalyzerTabPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                if (selected) {
                    Brush.horizontalGradient(
                        listOf(CronosBlue.copy(alpha = 0.36f), CronosCyan.copy(alpha = 0.20f)),
                    )
                } else {
                    Brush.horizontalGradient(
                        listOf(GlassWhite.copy(alpha = 0.08f), GlassWhite.copy(alpha = 0.03f)),
                    )
                },
            )
            .border(
                1.dp,
                if (selected) CronosCyan.copy(alpha = 0.55f) else glassHairlineColor(0.14f),
                shape,
            )
            .bounceClick(pressedScale = 0.95f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) TextPrimary else TextSecondary,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun StorageAnalyzerDialog(
    rootPath: String,
    initialSpace: DeviceStorageSpace? = null,
    onOpenFolder: (String) -> Unit,
    onOpenCategory: (String) -> Unit = {},
    onOpenApps: () -> Unit = {},
    onDeleteFiles: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var tab by remember { mutableIntStateOf(0) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var forceRefresh by remember { mutableStateOf(false) }

    val initialCached = remember(rootPath) {
        StorageAnalyzerCache.getValidReport(rootPath, hasUsageStatsPermission(context))
    }
    var space by remember(rootPath) {
        mutableStateOf(initialSpace ?: DeviceStorageSpace(total = 0L, free = 0L, fsTotal = 0L, fsFree = 0L))
    }
    var report by remember(rootPath) { mutableStateOf(initialCached) }
    var indexedFiles by remember(rootPath) {
        mutableStateOf(StorageAnalyzerCache.getValidFiles(rootPath))
    }
    var duplicates by remember(rootPath) {
        mutableStateOf(StorageAnalyzerCache.getValidDuplicates(rootPath))
    }
    var duplicatesLoading by remember { mutableStateOf(false) }
    var duplicateStatus by remember { mutableStateOf("Checking duplicates…") }
    var deepScanning by remember { mutableStateOf(initialCached?.deepScanned != true) }
    val scope = rememberCoroutineScope()
    var cacheReport by remember { mutableStateOf<CacheScanReport?>(null) }
    var cacheScanning by remember { mutableStateOf(false) }
    var cacheCleaning by remember { mutableStateOf(false) }
    val cacheProgress by CacheCleaner.progress.collectAsState()
    var cacheResult by remember { mutableStateOf<CacheCleanResult?>(null) }
    var cacheError by remember { mutableStateOf<String?>(null) }
    var shizukuReady by remember { mutableStateOf(PrivilegedFileAccess.canUseElevatedAccess()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (report?.hasUsageAccess == false && hasUsageStatsPermission(context)) {
                    StorageAnalyzerCache.invalidate()
                    forceRefresh = true
                    refreshTick++
                } else if (tab == 5) {
                    StorageAnalyzerCache.invalidate()
                    refreshTick++
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(rootPath, refreshTick) {
        val force = forceRefresh
        forceRefresh = false
        val rootFile = File(rootPath)
        val freshSpace = withContext(Dispatchers.IO) { readDeviceStorageSpace(context, rootPath) }
        space = freshSpace
        if (force || report == null) {
            report = quickAnalyzeStorage(context, rootFile)
        }
        val needDeep = force || report?.deepScanned != true || indexedFiles == null
        if (needDeep) {
            deepScanning = true
            val (deepReport, files) = deepAnalyzeStorage(context, rootFile, forceRefresh = force)
            report = deepReport
            indexedFiles = files
            deepScanning = false
        } else {
            deepScanning = false
        }
    }

    LaunchedEffect(tab, refreshTick) {
        if (tab != 5) return@LaunchedEffect
        shizukuReady = withContext(Dispatchers.IO) {
            val status = PrivilegedFileAccess.detect(forceRefresh = true)
            PrivilegedFileAccess.isRootActive() || status.shizukuPermission
        }
        cacheScanning = true
        cacheReport = CacheCleaner.scan(context)
        cacheScanning = false
    }

    LaunchedEffect(tab, indexedFiles, refreshTick) {
        if (tab != 3) return@LaunchedEffect
        val files = indexedFiles ?: return@LaunchedEffect
        val cachedDup = StorageAnalyzerCache.getValidDuplicates(rootPath)
        if (cachedDup != null) {
            duplicates = cachedDup
            duplicatesLoading = false
            return@LaunchedEffect
        }
        duplicatesLoading = true
        duplicateStatus = "Checking duplicate files…"
        duplicates = findDuplicateFiles(rootPath, files) { status ->
            withContext(Dispatchers.Main) { duplicateStatus = status }
        }
        duplicatesLoading = false
    }

    val fileSizeCache by produceState<Map<String, Long>>(initialValue = emptyMap(), report, duplicates) {
        val large = report?.largeFiles.orEmpty()
        val dupSamples = duplicates.orEmpty().mapNotNull { it.firstOrNull() }
        value = if (large.isEmpty() && dupSamples.isEmpty()) {
            emptyMap()
        } else {
            withContext(Dispatchers.IO) {
                val out = HashMap<String, Long>(large.size + dupSamples.size)
                for (f in large) out[f.absolutePath] = f.length().coerceAtLeast(0L)
                for (f in dupSamples) out[f.absolutePath] = f.length().coerceAtLeast(0L)
                out
            }
        }
    }

    val displayTotal = report?.totalDeviceBytes?.takeIf { it > 0L } ?: space.total
    val displayUsed = report?.usedDeviceBytes?.takeIf { displayTotal > 0L } ?: space.used
    val displayFree = report?.freeDeviceBytes?.takeIf { displayTotal > 0L } ?: space.free
    val displayFraction = if (displayTotal <= 0L) 0f else (displayUsed.toDouble() / displayTotal.toDouble()).toFloat().coerceIn(0f, 1f)

    CronosBottomSheet(
        onDismissRequest = onDismiss,
        glow = CronosCyan,
    ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Storage details",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                val refreshSpin by animateFloatAsState(
                    targetValue = refreshTick * 360f,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 260f),
                    label = "storageRefreshSpin",
                )
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .bounceClick(pressedScale = 0.85f) {
                            StorageAnalyzerCache.invalidate()
                            duplicates = null
                            indexedFiles = null
                            forceRefresh = true
                            refreshTick++
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = "Refresh storage",
                        tint = CronosCyan,
                        modifier = Modifier
                            .size(19.dp)
                            .graphicsLayer { rotationZ = refreshSpin },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))

            val analyzerCfg = LocalConfiguration.current
            val isLandscapeSheet = analyzerCfg.screenWidthDp >= 600 && analyzerCfg.screenHeightDp < 540

            val summaryBlock: @Composable (Boolean) -> Unit = { stacked ->
                if (stacked) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        StorageUsageRing(fraction = displayFraction, size = 82.dp, strokeWidth = 9.dp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "Internal Storage",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (displayTotal > 0L) "${formatBytes(displayUsed)} / ${formatBytes(displayTotal)}" else "Storage info unavailable",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                        Spacer(Modifier.height(8.dp))
                        CategoryStackedBar(
                            categories = report?.categories.orEmpty(),
                            usedBytes = displayUsed,
                            totalBytes = displayTotal,
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(CronosBlue))
                            Spacer(Modifier.width(6.dp))
                            Text("Used", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(1f))
                            Text(formatBytes(displayUsed), style = MaterialTheme.typography.labelSmall, color = TextPrimary, fontWeight = FontWeight.Medium)
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(glassMarkerColor(0.35f)))
                            Spacer(Modifier.width(6.dp))
                            Text("Free", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(1f))
                            Text(formatBytes(displayFree), style = MaterialTheme.typography.labelSmall, color = TextPrimary, fontWeight = FontWeight.Medium)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StorageUsageRing(fraction = displayFraction, size = 94.dp, strokeWidth = 10.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Internal Storage",
                                style = MaterialTheme.typography.titleSmall,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (displayTotal > 0L) "${formatBytes(displayUsed)} / ${formatBytes(displayTotal)}" else "Storage info unavailable",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                            Spacer(Modifier.height(9.dp))
                            CategoryStackedBar(
                                categories = report?.categories.orEmpty(),
                                usedBytes = displayUsed,
                                totalBytes = displayTotal,
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(CronosBlue))
                                Spacer(Modifier.width(6.dp))
                                Text("Used", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(1f))
                                Text(formatBytes(displayUsed), style = MaterialTheme.typography.labelSmall, color = TextPrimary, fontWeight = FontWeight.Medium)
                            }
                            Spacer(Modifier.height(2.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(glassMarkerColor(0.35f)))
                                Spacer(Modifier.width(6.dp))
                                Text("Free", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.weight(1f))
                                Text(formatBytes(displayFree), style = MaterialTheme.typography.labelSmall, color = TextPrimary, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }

            val tabsStrip: @Composable () -> Unit = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AnalyzerTabPill("Overview", selected = tab == 0) { tab = 0 }
                    AnalyzerTabPill("Cache", selected = tab == 5) { tab = 5 }
                    AnalyzerTabPill("Map", selected = tab == 4) { tab = 4 }
                    AnalyzerTabPill("Folders", selected = tab == 1) { tab = 1 }
                    AnalyzerTabPill("Large", selected = tab == 2) { tab = 2 }
                    AnalyzerTabPill("Duplicates", selected = tab == 3) { tab = 3 }
                }
            }

            val data = report
            val tabOrder = listOf(0, 5, 4, 1, 2, 3)
            val tabContent: @Composable () -> Unit = {
            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = if (isLandscapeSheet) 240.dp else 360.dp)) {
                AnimatedContent(
                    targetState = if (data == null) -1 else tab,
                    transitionSpec = {
                        val oldIdx = tabOrder.indexOf(initialState).coerceAtLeast(0)
                        val newIdx = tabOrder.indexOf(targetState).coerceAtLeast(0)
                        val dir = if (newIdx >= oldIdx) 1 else -1
                        (fadeIn(tween(170)) + slideInHorizontally(tween(210, easing = FastOutSlowInEasing)) { dir * it / 6 }) togetherWith
                            (fadeOut(tween(120)) + slideOutHorizontally(tween(160)) { -dir * it / 7 })
                    },
                    label = "storageAnalyzerTab",
                ) { activeTab ->
                when {
                    activeTab == -1 || data == null -> Column(
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.5.dp)
                        Spacer(Modifier.height(10.dp))
                        Text("Loading storage stats…", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                    activeTab == 0 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        data.categories.forEach { stat ->
                            val tappable = stat.browseCategory != null || stat.isApps || stat.isOther
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(GlassWhite.copy(alpha = 0.04f))
                                    .then(
                                        if (tappable) {
                                            Modifier.bounceClick(pressedScale = 0.98f) {
                                                when {
                                                    stat.browseCategory != null -> {
                                                        onDismiss()
                                                        onOpenCategory(stat.browseCategory)
                                                    }
                                                    stat.isApps -> {
                                                        onDismiss()
                                                        onOpenApps()
                                                    }
                                                    stat.isOther -> tab = 1
                                                }
                                            }
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(categoryAccent(stat.key)),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = stat.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = formatBytes(stat.bytes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                if (tappable) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = TextSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                        if (!data.hasUsageAccess) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(CronosCyan.copy(alpha = 0.12f))
                                    .bounceClick(pressedScale = 0.97f) {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                },
                                            )
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Grant Usage Access for exact App & data sizes",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                    color = CronosCyan,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(Icons.Rounded.ChevronRight, null, tint = CronosCyan, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    activeTab == 1 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        if (deepScanning && data.folderSizes.isEmpty()) {
                            Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                            }
                        } else if (data.folderSizes.isEmpty()) {
                            Text("No subfolders found here.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        } else {
                            data.folderSizes.forEach { (name, size) ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GlassWhite.copy(alpha = 0.05f))
                                        .bounceClick(pressedScale = 0.98f) {
                                            onDismiss()
                                            onOpenFolder(File(rootPath, name).absolutePath)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Folder, null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = name,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(formatBytes(size), style = MaterialTheme.typography.labelSmall, color = CronosCyan)
                                }
                            }
                        }
                    }
                    activeTab == 5 -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        val cr = cacheReport
                        val canClean = shizukuReady && !cacheCleaning
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(GlassWhite.copy(alpha = 0.05f))
                                .border(0.9.dp, CronosCyan.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
                                .padding(14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(CronosCyan.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.CleaningServices, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = when {
                                            cacheScanning && cr == null -> "Scanning app caches…"
                                            cr != null && cr.hasUsageAccess -> formatBytes(cr.totalCacheBytes)
                                            else -> "Ready to trim"
                                        },
                                        style = MaterialTheme.typography.titleMedium,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    val accConnectedNow by CacheCleanerAccessibilityService.connected.collectAsState()
                                    val anyCleanReady = shizukuReady || accConnectedNow
                                    Text(
                                        text = when {
                                            PrivilegedFileAccess.isRootActive() -> "Root active · Full cache clean"
                                            shizukuReady && accConnectedNow -> "Shizuku + Accessibility · Full cache clean"
                                            shizukuReady -> "Shizuku active · Safe cache trim"
                                            accConnectedNow -> "Accessibility active · Auto cache clean"
                                            CacheCleanerAccessibilityService.isEnabledInSettings(context) -> "Accessibility disconnected · Re-toggle in Settings"
                                            else -> "Requires Shizuku, Root, or Accessibility"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (anyCleanReady) Success else Warning,
                                    )
                                }
                            }

                            val accReadyNow by CacheCleanerAccessibilityService.connected.collectAsState()
                            val anyReadyNow = shizukuReady || accReadyNow

                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = if (accReadyNow) {
                                    "Cleans public Android/data caches via Shizuku, then automatically taps Clear cache in Settings for any leftover private app caches."
                                } else {
                                    "Cleans public Android/data caches via Shizuku/Root. Enable Accessibility automation to auto-clear leftover private app caches without Root."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                            Spacer(Modifier.height(12.dp))

                            if (anyReadyNow) {
                                PrimaryButton(
                                    text = if (cacheCleaning) "Cleaning all app caches…" else "Clean all app cache",
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !cacheCleaning,
                                ) {
                                    cacheCleaning = true
                                    cacheError = null
                                    cacheResult = null
                                    scope.launch {
                                        val res = CacheCleaner.cleanAll(context, rootPath)
                                        res.onSuccess { cleanRes ->
                                            cacheResult = cleanRes
                                            cacheReport = CacheCleaner.scan(context)
                                            forceRefresh = true
                                            refreshTick++
                                        }.onFailure { err ->
                                            cacheError = err.message ?: "Cache clean failed."
                                        }
                                        cacheCleaning = false
                                    }
                                }
                                if (!PrivilegedFileAccess.isRootActive() && !accReadyNow) {
                                    Spacer(Modifier.height(8.dp))
                                    SecondaryButton(
                                        text = "Enable Accessibility (deep clean)",
                                        modifier = Modifier.fillMaxWidth(),
                                        onClick = { CacheCleanerAccessibilityService.openAccessibilitySettings(context) },
                                    )
                                }
                            } else {
                                PrimaryButton(
                                    text = if (ShizukuHelper.isRunning()) "Grant Shizuku permission" else "Enable Accessibility",
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    if (ShizukuHelper.isRunning()) {
                                        ShizukuHelper.requestPermission()
                                    } else {
                                        CacheCleanerAccessibilityService.openAccessibilitySettings(context)
                                    }
                                }
                            }

                            cacheProgress?.let { prog ->
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Clearing ${prog.currentLabel}…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "${prog.doneCount}/${prog.totalCount}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CronosCyan,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Spacer(Modifier.height(5.dp))
                                LinearProgressIndicator(
                                    progress = { prog.fraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(50)),
                                    color = CronosCyan,
                                    trackColor = GlassWhite.copy(alpha = 0.12f),
                                )
                                if (prog.freedSoFar > 0L) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Freed so far: ${formatBytes(prog.freedSoFar)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Success,
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                SecondaryButton(
                                    text = "Stop cleaning",
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = { CacheCleaner.cancel() },
                                )
                            }

                            cacheResult?.let { res ->
                                Spacer(Modifier.height(8.dp))
                                val msg = when {
                                    res.freedBytes > 0L && res.remainingApps > 0 ->
                                        "Freed ${formatBytes(res.freedBytes)} via ${res.method}. Remaining apps hold private sandbox cache — tap Clear on any app to open its Storage settings."
                                    res.freedBytes > 0L ->
                                        "Freed ${formatBytes(res.freedBytes)} via ${res.method}."
                                    res.remainingApps > 0 ->
                                        "External & trimmable cache cleaned via ${res.method}. Remaining cache is inside private app sandboxes — tap Clear on an app to clear it in Android Settings."
                                    else ->
                                        "Cache clean finished via ${res.method}. Storage is clean."
                                }
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (res.freedBytes > 0L) Success else TextSecondary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            cacheError?.let { err ->
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Danger,
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        if (cr != null && !cr.hasUsageAccess) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(CronosCyan.copy(alpha = 0.12f))
                                    .bounceClick(pressedScale = 0.97f) {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                            )
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Grant Usage Access to see exact cache size per app",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CronosCyan,
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(Icons.Rounded.ChevronRight, null, tint = CronosCyan, modifier = Modifier.size(16.dp))
                            }
                        } else if (cr != null && cr.apps.isNotEmpty()) {
                            Text(
                                text = "Top app caches",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
                            )
                            cr.apps.take(25).forEach { app ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GlassWhite.copy(alpha = 0.04f))
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.label,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = app.packageName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = formatBytes(app.cacheBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CronosCyan,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    if (shizukuReady && app.packageName != context.packageName) {
                                        Spacer(Modifier.width(8.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(CronosCyan.copy(alpha = 0.14f))
                                                .bounceClick(enabled = !cacheCleaning, pressedScale = 0.90f) {
                                                    cacheCleaning = true
                                                    cacheError = null
                                                    scope.launch {
                                                        CacheCleaner.cleanApp(context, app.packageName, app.label)
                                                            .onSuccess { single ->
                                                                cacheReport = CacheCleaner.scan(context)
                                                                cacheResult = CacheCleanResult(
                                                                    freedBytes = single.freedBytes,
                                                                    beforeCacheBytes = app.cacheBytes,
                                                                    afterCacheBytes = single.remainingBytes,
                                                                    method = if (PrivilegedFileAccess.isRootActive()) "Root" else "Shizuku",
                                                                    clearedApps = if (single.freedBytes > 0L) 1 else 0,
                                                                    remainingApps = if (single.remainingBytes >= 512L * 1024L) 1 else 0,
                                                                )
                                                                if (single.needsSystemSettings) {
                                                                    runCatching {
                                                                        context.startActivity(
                                                                            Intent(
                                                                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                                                                Uri.fromParts("package", app.packageName, null),
                                                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                                        )
                                                                    }
                                                                }
                                                                forceRefresh = true
                                                                refreshTick++
                                                            }
                                                            .onFailure { err ->
                                                                cacheError = err.message ?: "Could not clear ${app.label} cache."
                                                            }
                                                        cacheCleaning = false
                                                    }
                                                }
                                                .padding(horizontal = 8.dp, vertical = 4.dp),
                                        ) {
                                            Text("Clear", style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        } else if (!cacheScanning) {
                            Text(
                                text = "No large app caches (>512 KB) detected.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                        }
                    }
                    activeTab == 4 -> StorageHeatMapView(
                        rootPath = rootPath,
                        indexedFiles = indexedFiles,
                        deepScanning = deepScanning,
                        onOpenFolder = { path ->
                            onDismiss()
                            onOpenFolder(path)
                        },
                        onDeleteFile = { path ->
                            onDismiss()
                            onDeleteFiles(listOf(path))
                        },
                    )
                    activeTab == 2 -> when {
                        deepScanning && data.largeFiles.isEmpty() -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                        }
                        data.largeFiles.isEmpty() -> Box(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                            Text("No files over 100 MB found.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        else -> LazyColumn(Modifier.fillMaxWidth()) {
                            items(data.largeFiles, key = { it.absolutePath }) { file ->
                                val sz = fileSizeCache[file.absolutePath] ?: 0L
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GlassWhite.copy(alpha = 0.05f))
                                        .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.InsertDriveFile, null, tint = Warning, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = file.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (sz > 0L) formatBytes(sz) else "…",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            StorageAnalyzerCache.invalidate()
                                            onDismiss()
                                            onDeleteFiles(listOf(file.absolutePath))
                                        },
                                        modifier = Modifier.size(30.dp),
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, "Delete", tint = Danger, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val dupList = duplicates
                        when {
                            deepScanning || duplicatesLoading || dupList == null -> Column(
                                modifier = Modifier.fillMaxWidth().height(160.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = if (deepScanning) "Indexing files…" else duplicateStatus,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                )
                            }
                            dupList.isEmpty() -> Column(Modifier.verticalScroll(rememberScrollState())) {
                                Text("No exact duplicates found.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            else -> LazyColumn(Modifier.fillMaxWidth()) {
                                items(dupList, key = { g -> g.firstOrNull()?.absolutePath ?: g.hashCode().toString() }) { group ->
                                    val sample = group.firstOrNull() ?: return@items
                                    val sz = fileSizeCache[sample.absolutePath] ?: 0L
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(GlassWhite.copy(alpha = 0.05f))
                                            .padding(10.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = if (sz > 0L) "${group.size} copies · ${formatBytes(sz)}" else "${group.size} copies",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Warning,
                                                modifier = Modifier.weight(1f),
                                            )
                                            GlassChip("Keep 1") {
                                                StorageAnalyzerCache.invalidate()
                                                onDismiss()
                                                onDeleteFiles(group.drop(1).map { it.absolutePath })
                                            }
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        group.forEach { dup ->
                                            Text(
                                                text = dup.name,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }

            }

            if (isLandscapeSheet) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(0.40f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        summaryBlock(true)
                        SecondaryButton("Close", Modifier.fillMaxWidth(), onClick = onDismiss)
                    }
                    Column(modifier = Modifier.weight(0.60f)) {
                        tabsStrip()
                        Spacer(Modifier.height(8.dp))
                        tabContent()
                    }
                }
            } else {
                summaryBlock(false)
                Spacer(Modifier.height(12.dp))
                tabsStrip()
                Spacer(Modifier.height(10.dp))
                tabContent()
                Spacer(Modifier.height(14.dp))
                SecondaryButton("Close", Modifier.fillMaxWidth(), onClick = onDismiss)
            }
    }
}

@Composable
fun ShizukuErrorPanel(
    path: String,
    error: String,
    onRefresh: () -> Unit,
) {
    val isProtected = remember(path) { PrivilegedFileAccess.requiresElevatedListing(path) }
    val running = remember(path) { runCatching { ShizukuHelper.isRunning() }.getOrDefault(false) }
    val granted = remember(path) { runCatching { ShizukuHelper.hasPermission() }.getOrDefault(false) }
    val rootActive = AppPrefs.rootAccessEnabled && PrivilegedFileAccess.rootAvailableFromCache()

    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (isProtected) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = null,
                tint = if (granted || rootActive) Success else CronosCyan,
                modifier = Modifier.size(28.dp),
            )
            Spacer(Modifier.height(8.dp))
        }
        Text(
            text = error,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            textAlign = TextAlign.Center,
        )
        if (isProtected) {
            Spacer(Modifier.height(12.dp))
            when {
                !rootActive && !granted && !running -> {
                    Text(
                        text = "Enable detected Root access in Settings or start Shizuku to browse protected paths.",
                        style = MaterialTheme.typography.labelSmall,
                        color = CronosCyan,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Refresh", onClick = onRefresh)
                }
                !rootActive && !granted -> {
                    PrimaryButton("Grant Shizuku") {
                        runCatching { ShizukuHelper.requestPermission() }
                    }
                    Spacer(Modifier.height(8.dp))
                    SecondaryButton("Refresh", onClick = onRefresh)
                }
                else -> SecondaryButton("Refresh", onClick = onRefresh)
            }
        }
    }
}
