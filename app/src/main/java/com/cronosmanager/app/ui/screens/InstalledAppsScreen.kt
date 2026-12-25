package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.glassHairlineColor
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.clickable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.AppExtraction
import com.cronosmanager.app.data.InstalledApp
import com.cronosmanager.app.data.InstalledApps
import com.cronosmanager.app.ui.components.FastScrollbar
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.cronosDockEnter
import com.cronosmanager.app.ui.components.cronosDockExit
import com.cronosmanager.app.ui.components.onAccentColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.util.formatBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AppRowShape = RoundedCornerShape(14.dp)

@Composable
fun InstalledAppsScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val byteProgress = remember { MutableStateFlow(0L to 0L) }
    val progress by byteProgress.collectAsState()
    val copiedBytes = progress.first
    val totalBytes = progress.second

    val initialCached = remember { InstalledApps.cachedOrNull() }
    var apps by remember { mutableStateOf(initialCached.orEmpty()) }
    var loading by remember { mutableStateOf(initialCached == null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }
    var sortBySize by remember { mutableStateOf(false) }
    var activePackage by remember { mutableStateOf<String?>(null) }
    var batchRunning by remember { mutableStateOf(false) }
    var batchDone by remember { mutableIntStateOf(0) }
    var batchTotal by remember { mutableIntStateOf(0) }
    var selectMode by remember { mutableStateOf(false) }
    val selectedPackages = remember { mutableStateListOf<String>() }
    var message by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = selectMode || query.isNotBlank()) {
        when {
            selectMode -> {
                selectMode = false
                selectedPackages.clear()
            }
            query.isNotBlank() -> query = ""
        }
    }

    LaunchedEffect(context, refreshTick) {
        val force = refreshTick > 0
        if (force || apps.isEmpty()) loading = true
        apps = InstalledApps.listAsync(context, forceRefresh = force)
        loading = false
    }

    val visibleApps = remember(apps, showSystemApps, query, sortBySize) {
        val filtered = apps.filter { app ->
            (showSystemApps == app.isSystem) &&
                (query.isBlank() || app.label.contains(query, ignoreCase = true) ||
                    app.packageName.contains(query, ignoreCase = true))
        }
        if (sortBySize) {
            filtered.sortedByDescending { it.totalBytes }
        } else {
            filtered.sortedBy { it.label.lowercase() }
        }
    }

    val userCount = remember(apps) { apps.count { !it.isSystem } }
    val systemCount = remember(apps) { apps.count { it.isSystem } }
    val busy = activePackage != null || batchRunning

    fun backupSingle(app: InstalledApp) {
        if (busy) return
        activePackage = app.packageName
        message = "Backing up ${app.label}…"
        byteProgress.value = 0L to app.totalBytes
        scope.launch {
            val result: Result<AppExtraction> = withContext(Dispatchers.IO) {
                InstalledApps.extract(app) { copied, total ->
                    byteProgress.value = copied to total
                }
            }
            message = result.fold(
                onSuccess = { backup ->
                    "Saved ${app.label} (${backup.files} file(s)) to ${backup.folder}"
                },
                onFailure = { error -> error.message ?: "Backup failed." },
            )
            activePackage = null
        }
    }

    fun backupSelected() {
        if (busy || selectedPackages.isEmpty()) return
        val targets = apps.filter { it.packageName in selectedPackages }
        if (targets.isEmpty()) return
        selectMode = false
        selectedPackages.clear()
        batchRunning = true
        batchDone = 0
        batchTotal = targets.size
        scope.launch {
            var ok = 0
            var lastFolder = ""
            for (app in targets) {
                activePackage = app.packageName
                byteProgress.value = 0L to app.totalBytes
                val res = withContext(Dispatchers.IO) {
                    InstalledApps.extract(app) { copied, total ->
                        byteProgress.value = copied to total
                    }
                }
                res.onSuccess {
                    ok += 1
                    lastFolder = it.folder
                }
                batchDone += 1
            }
            activePackage = null
            batchRunning = false
            message = if (lastFolder.isNotEmpty()) {
                "Backed up $ok of ${targets.size} apps to $lastFolder"
            } else {
                "Backed up $ok of ${targets.size} apps."
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        ScreenHeader(
            title = "Backup Apps",
            subtitle = "${visibleApps.size} ${if (showSystemApps) "system" else "user"} apps",
            onBack = onClose,
            trailing = {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(if (selectMode) CronosBlue.copy(alpha = 0.28f) else GlassWhite.copy(alpha = 0.08f))
                        .border(0.8.dp, if (selectMode) CronosCyan.copy(alpha = 0.55f) else glassHairlineColor(0.12f), CircleShape)
                        .bounceClick(enabled = !busy, pressedScale = 0.90f) {
                            selectMode = !selectMode
                            if (!selectMode) selectedPackages.clear()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SelectAll,
                        contentDescription = "Select apps",
                        tint = if (selectMode) CronosCyan else TextPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(GlassWhite.copy(alpha = 0.08f))
                        .border(0.8.dp, glassHairlineColor(0.12f), CircleShape)
                        .bounceClick(enabled = !busy, pressedScale = 0.90f) { refreshTick += 1 },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "Refresh apps",
                        tint = TextPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .liquidGlass(15.dp)
                .padding(start = 13.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                cursorBrush = SolidColor(CronosCyan),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, color = TextPrimary),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text("Search installed apps or packages…", color = TextSecondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        inner()
                    }
                },
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { query = "" }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear search", tint = TextSecondary, modifier = Modifier.size(17.dp))
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val segIndex by animateFloatAsState(
                targetValue = if (showSystemApps) 1f else 0f,
                animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.76f, stiffness = 440f) else tween(0),
                label = "appsSegSlide",
            )
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(GlassWhite.copy(alpha = 0.06f))
                    .border(0.8.dp, glassHairlineColor(0.10f), RoundedCornerShape(50))
                    .padding(3.dp),
            ) {
                val halfWidth = maxWidth / 2
                val halfPx = with(LocalDensity.current) { halfWidth.toPx() }
                Box(
                    modifier = Modifier
                        .width(halfWidth)
                        .height(34.dp)
                        .graphicsLayer { translationX = segIndex * halfPx }
                        .clip(RoundedCornerShape(50))
                        .background(Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))),
                )
                Row(Modifier.fillMaxWidth()) {
                    AppsSegmentPill(
                        label = "User ($userCount)",
                        selected = !showSystemApps,
                        modifier = Modifier.weight(1f),
                        onClick = { showSystemApps = false },
                    )
                    AppsSegmentPill(
                        label = "System ($systemCount)",
                        selected = showSystemApps,
                        modifier = Modifier.weight(1f),
                        onClick = { showSystemApps = true },
                    )
                }
            }
            GlassChip(
                text = if (sortBySize) "Largest" else "A–Z",
                selected = sortBySize,
                onClick = { sortBySize = !sortBySize },
            )
        }

        Spacer(Modifier.height(8.dp))

        message?.let { msg ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(14.dp, glow = Success)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text(text = msg, style = MaterialTheme.typography.bodySmall, color = CronosCyan)
            }
            Spacer(Modifier.height(8.dp))
        }

        if (busy && totalBytes > 0L) {
            val fraction = (copiedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(16.dp, glow = CronosCyan)
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (batchRunning) {
                            "Batch backup ($batchDone/$batchTotal) · ${formatBytes(copiedBytes)} / ${formatBytes(totalBytes)}"
                        } else {
                            "Backing up… ${formatBytes(copiedBytes)} / ${formatBytes(totalBytes)}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = CronosCyan, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = CronosCyan,
                    trackColor = glassTrackColor(0.08f),
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .liquidGlass(22.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
                visibleApps.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (apps.isEmpty()) "No installed apps are visible." else "No apps match your search.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary,
                    )
                }
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        itemsIndexed(visibleApps, key = { _, app -> app.packageName }) { idx, app ->
                            val iconImage by produceState<ImageBitmap?>(initialValue = null, app.packageName) {
                                value = withContext(Dispatchers.IO) {
                                    InstalledApps.icon(context, app.packageName, 112)?.asImageBitmap()
                                }
                            }
                            val isSaving = activePackage == app.packageName
                            val checked = app.packageName in selectedPackages

                            Column(Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(AppRowShape)
                                        .clickable(enabled = selectMode && !busy) {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            if (checked) selectedPackages.remove(app.packageName)
                                            else selectedPackages.add(app.packageName)
                                        }
                                        .padding(horizontal = 4.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (selectMode) {
                                        Icon(
                                            imageVector = if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (checked) CronosCyan else TextSecondary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    val bitmap = iconImage
                                    if (bitmap != null) {
                                        Image(
                                            bitmap = bitmap,
                                            contentDescription = app.label,
                                            modifier = Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)),
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(42.dp)
                                                .clip(RoundedCornerShape(11.dp))
                                                .background(CronosCyan.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = app.label.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = CronosCyan,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(
                                                        if (app.isSplit) CronosBlue.copy(alpha = 0.28f)
                                                        else CronosCyan.copy(alpha = 0.15f),
                                                    )
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    text = if (app.isSplit) "APKS" else "APK",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontSize = 9.sp,
                                                    color = CronosCyan,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                            }
                                            Text(
                                                text = "${formatBytes(app.totalBytes)} · v${app.versionName.ifBlank { "1.0" }}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (!selectMode) {
                                        Spacer(Modifier.width(8.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(
                                                    if (isSaving) CronosCyan.copy(alpha = 0.22f)
                                                    else CronosBlue.copy(alpha = 0.28f),
                                                )
                                                .border(0.8.dp, CronosCyan.copy(alpha = 0.42f), RoundedCornerShape(50))
                                                .clickable(enabled = !busy) { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); backupSingle(app) }
                                                .padding(horizontal = 12.dp, vertical = 7.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = if (isSaving) "Saving…" else "Backup",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = TextPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                    }
                                }
                                if (idx < visibleApps.lastIndex) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = if (selectMode) 82.dp else 58.dp)
                                            .height(0.6.dp)
                                            .background(glassTrackColor(0.06f)),
                                    )
                                }
                            }
                        }
                    }
                    FastScrollbar(
                        listState = listState,
                        totalItems = visibleApps.size,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = selectMode,
            enter = cronosDockEnter(),
            exit = cronosDockExit(),
        ) {
            Column {
                Spacer(Modifier.height(10.dp))
                PrimaryButton(
                    text = if (selectedPackages.isEmpty()) "Select apps to backup" else "Backup ${selectedPackages.size} ${if (selectedPackages.size == 1) "app" else "apps"}",
                    icon = Icons.Rounded.Download,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = selectedPackages.isNotEmpty() && !busy,
                    onClick = ::backupSelected,
                )
            }
        }
    }
}

@Composable
private fun AppsSegmentPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val labelColor by animateColorAsState(
        targetValue = if (selected) onAccentColor() else TextSecondary,
        animationSpec = tween(160),
        label = "appsSegLabel",
    )
    Box(
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(50))
            .bounceClick(pressedScale = 0.95f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = labelColor,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
