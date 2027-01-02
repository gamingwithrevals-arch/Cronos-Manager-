package com.cronosmanager.app.ui.screens

import kotlinx.coroutines.Job
import com.cronosmanager.app.util.isDedicatedZipContainer
import com.cronosmanager.app.util.detectArchiveSignature
import com.cronosmanager.app.ui.components.cronosSearchExpandExit
import com.cronosmanager.app.ui.components.cronosSearchExpandEnter
import com.cronosmanager.app.ui.components.CronosMotion
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.LocalChromeVisibilityHost
import com.cronosmanager.app.lan.LanTransferManager
import com.cronosmanager.app.download.DownloadManager
import com.cronosmanager.app.lan.LanShare
import androidx.compose.runtime.collectAsState
import com.cronosmanager.app.ui.components.glassTrackColor
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.DeviceStorageSpace
import com.cronosmanager.app.data.FileItem
import com.cronosmanager.app.data.FileScan
import com.cronosmanager.app.data.FileSort
import com.cronosmanager.app.data.HalfExtracted
import com.cronosmanager.app.data.HistoryStore
import com.cronosmanager.app.data.InterruptedArchive
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.data.SafTree
import com.cronosmanager.app.data.SortMode
import com.cronosmanager.app.data.StorageAnalyzerCache
import com.cronosmanager.app.data.quickAnalyzeStorage
import com.cronosmanager.app.data.readDeviceStorageSpace
import com.cronosmanager.app.ui.components.BackCircle
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SectionLabel
import com.cronosmanager.app.ui.components.VolumeSpace
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.staggeredEntrance
import com.cronosmanager.app.ui.components.volumeSpace
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.FileOpener
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.isArchive
import com.cronosmanager.app.util.requestAllFilesAccess
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.cronosmanager.app.ui.theme.Ink
import com.cronosmanager.app.ui.theme.IsLightTheme
import androidx.compose.foundation.layout.fillMaxHeight

private data class ExternalDrive(
    val label: String,
    val path: String?,
    val space: VolumeSpace?,
    val isSdCard: Boolean,
)

private data class BentoSpec(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val color: Color,
    val onClick: () -> Unit,
)

private data class MiniTileSpec(
    val title: String,
    val icon: ImageVector,
    val color: Color,
    val onClick: () -> Unit,
)

@Composable
fun DashboardScreen(
    onOpenBrowse: (category: String?, folder: String?) -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenSearch: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenExtract: () -> Unit,
    onOpenBackupApps: () -> Unit,
    onOpenLan: () -> Unit,
    onOpenDownloads: () -> Unit = { onOpenBrowse("Downloads", null) },
    onOpenArchive: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val compact = configuration.screenWidthDp < 360
    val isWide = configuration.screenWidthDp >= 600
    val rootPath = remember { dashStorageRoot().absolutePath }
    var granted by remember { mutableStateOf(dashHasAllFilesAccess()) }
    var space by remember { mutableStateOf<DeviceStorageSpace?>(null) }
    var externalDrives by remember { mutableStateOf<List<ExternalDrive>>(emptyList()) }
    var pausedArchives by remember { mutableStateOf<List<InterruptedArchive>>(emptyList()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var showSearch by remember { mutableStateOf(false) }
    var showStorageAnalyzer by remember { mutableStateOf(false) }
    val dashboardScope = rememberCoroutineScope()
    var searchOpenJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = dashHasAllFilesAccess()
                refreshTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(rootPath, refreshTick) {
        val (loadedSpace, loadedDrives) = withContext(Dispatchers.IO) {
            readDeviceStorageSpace(context, rootPath) to detectExternalDrives(context)
        }
        space = loadedSpace
        externalDrives = loadedDrives
        if (granted) {
            // Let the first 120Hz frames settle before kicking off background scans
            delay(300L)
            val historyPaths = withContext(Dispatchers.IO) {
                runCatching { HistoryStore(context).load().map { it.path } }.getOrDefault(emptyList())
            }
            val externalRoots = loadedDrives.mapNotNull { drive ->
                drive.path?.let(::File)
            }
            pausedArchives = runCatching {
                HalfExtracted.scan(knownPaths = historyPaths, extraRoots = externalRoots)
            }.getOrDefault(emptyList())
            // Prewarm fast MediaStore summary only; full filesystem deep walk runs on demand in Storage Analyzer.
            runCatching { quickAnalyzeStorage(context, File(rootPath)) }
        }
    }

    val lanStatus by LanShare.status.collectAsState()
    val lanActivity by LanShare.activity.collectAsState()
    val lanTransfer by LanTransferManager.state.collectAsState()
    val shareSubtitle = when {
        lanTransfer.active || lanActivity.activeTransfer != null -> "Transferring…"
        lanStatus.running && lanActivity.connectedPeers > 0 ->
            "Live · ${lanActivity.connectedPeers} connected"
        lanStatus.running -> "Receiving · Live"
        else -> "File sharing"
    }
    val dlSummary by DownloadManager.summary.collectAsState()
    val downloadsSubtitle = when {
        dlSummary.activeCount > 0 && dlSummary.totalSpeedBps > 0L ->
            "${dlSummary.activeCount} active · ${formatBytes(dlSummary.totalSpeedBps)}/s"
        dlSummary.activeCount > 0 -> "${dlSummary.activeCount} active"
        dlSummary.queuedCount > 0 -> "${dlSummary.queuedCount} queued"
        else -> "Recent files"
    }
    val extractSubtitle = if (pausedArchives.isNotEmpty()) {
        "${pausedArchives.size} paused"
    } else {
        "All archives"
    }

    val quickAccessCards = listOf(
        BentoSpec("Quick Extract", extractSubtitle, Icons.Rounded.Archive, Color(0xFFA78BFA)) { onOpenBrowse("Compress", null) },
        BentoSpec("Downloads", downloadsSubtitle, Icons.Rounded.Download, Color(0xFF38BDF8), onOpenDownloads),
        BentoSpec("Cronos Share", shareSubtitle, Icons.Rounded.Wifi, Color(0xFF2DD4BF), onOpenLan),
        BentoSpec("Backup Apps", "Export APK", Icons.Rounded.Apps, Success, onOpenBackupApps),
    )

    val quickMediaRow = listOf(
        MiniTileSpec("Images", Icons.Rounded.Image, Color(0xFF60A5FA)) { onOpenBrowse("Images", null) },
        MiniTileSpec("Videos", Icons.Rounded.PlayArrow, Color(0xFFFF4D8D)) { onOpenBrowse("Movies", null) },
        MiniTileSpec("Audio", Icons.Rounded.MusicNote, Color(0xFFFF9F43)) { onOpenBrowse("Music", null) },
        MiniTileSpec("Docs", Icons.Rounded.Description, Warning) { onOpenBrowse("Documents", null) },
        MiniTileSpec("APKs", Icons.Rounded.Android, Success) { onOpenBrowse("Apk", null) },
    )

    Box(modifier = Modifier.fillMaxSize()) {
        if (isWide) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .displayCutoutPadding()
                    .statusBarsPadding(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 1080.dp)
                        .fillMaxSize()
                        .padding(horizontal = 18.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .navigationBarsPadding()
                            .padding(bottom = 84.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.staggeredEntrance(0, offsetDp = 10f)) { DashHeader() }
                        DashSearchPill(
                            onClick = { showSearch = true },
                            modifier = Modifier.staggeredEntrance(1, offsetDp = 10f),
                        )
                        if (!granted) DashPermissionCard(onAllow = { requestAllFilesAccess(context) })
                        GlassCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .staggeredEntrance(2)
                                .bounceClick(pressedScale = 0.98f) { showStorageAnalyzer = true },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        ) {
                            DashStorageSummary(space = space, compact = false)
                        }
                        pausedArchives.firstOrNull()?.let { paused ->
                            ResumeBannerCard(
                                archive = paused,
                                extraCount = (pausedArchives.size - 1).coerceAtLeast(0),
                                onClick = { onOpenArchive(paused.archivePath) },
                            )
                        }
                        if (externalDrives.isNotEmpty()) {
                            SectionLabel("External Storage", trailing = externalDrives.size.toString())
                            externalDrives.forEach { drive ->
                                ExternalDriveCard(drive = drive) {
                                    drive.path?.let { onOpenBrowse(null, it) }
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .weight(0.58f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .navigationBarsPadding()
                            .padding(bottom = 84.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                    SectionLabel("Quick Access", modifier = Modifier.staggeredEntrance(2, offsetDp = 8f))
                    quickAccessCards.chunked(2).forEachIndexed { rowIdx, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth().staggeredEntrance(3 + rowIdx),
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            pair.forEach { item ->
                                BentoPrimaryCard(spec = item, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().staggeredEntrance(5),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        quickMediaRow.take(3).forEach { item ->
                            MiniCategoryTile(spec = item, modifier = Modifier.weight(1f))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().staggeredEntrance(6),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        quickMediaRow.drop(3).forEach { item ->
                            MiniCategoryTile(spec = item, modifier = Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    }
                }
            }
        } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = if (compact) 12.dp else 16.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 4.dp, bottom = 108.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.staggeredEntrance(0, offsetDp = 10f)) { DashHeader() }

                DashSearchPill(
                    onClick = { showSearch = true },
                    modifier = Modifier.staggeredEntrance(1, offsetDp = 10f),
                )

                if (!granted) DashPermissionCard(onAllow = { requestAllFilesAccess(context) })

                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .staggeredEntrance(1)
                        .bounceClick(pressedScale = 0.98f) { showStorageAnalyzer = true },
                    contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 14.dp, vertical = 12.dp),
                ) {
                    DashStorageSummary(space = space, compact = compact)
                }

                pausedArchives.firstOrNull()?.let { paused ->
                    ResumeBannerCard(
                        archive = paused,
                        extraCount = (pausedArchives.size - 1).coerceAtLeast(0),
                        onClick = { onOpenArchive(paused.archivePath) },
                    )
                }

                if (externalDrives.isNotEmpty()) {
                    SectionLabel("External Storage", trailing = externalDrives.size.toString())
                    externalDrives.forEach { drive ->
                        ExternalDriveCard(drive = drive) {
                            drive.path?.let { onOpenBrowse(null, it) }
                        }
                    }
                }

                SectionLabel("Quick Access", modifier = Modifier.staggeredEntrance(2, offsetDp = 8f))

                quickAccessCards.chunked(2).forEachIndexed { rowIdx, pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth().staggeredEntrance(3 + rowIdx),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        pair.forEach { item ->
                            BentoPrimaryCard(spec = item, modifier = Modifier.weight(1f))
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().staggeredEntrance(5),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    quickMediaRow.take(3).forEach { item ->
                        MiniCategoryTile(spec = item, modifier = Modifier.weight(1f))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().staggeredEntrance(6),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    quickMediaRow.drop(3).forEach { item ->
                        MiniCategoryTile(spec = item, modifier = Modifier.weight(1f))
                    }
                }
            }


        }
        }

        AnimatedVisibility(
            visible = showSearch,
            enter = cronosSearchExpandEnter(),
            exit = cronosSearchExpandExit(),
        ) {
            DashboardSearchOverlay(
                rootPath = rootPath,
                onDismiss = { showSearch = false },
                onOpenFolder = { folder ->
                    showSearch = false
                    onOpenBrowse(null, folder)
                },
                onOpenFile = { item ->
                    searchOpenJob?.cancel()
                    if (SafStorage.isSaf(item.path)) {
                        val uri = Uri.parse(item.path)
                        val parent = SafTree.parentDocumentUri(uri)?.toString()
                            ?: SafTree.treeUriOf(uri)?.let { SafTree.rootDocumentUri(it).toString() }
                            ?: rootPath
                        if (isArchive(item.name)) {
                            showSearch = false
                            onOpenBrowse(null, parent)
                        } else {
                            searchOpenJob = dashboardScope.launch {
                                val detected = if (!isDedicatedZipContainer(item.name)) {
                                    withContext(Dispatchers.IO) { detectArchiveSignature(context, uri) }
                                } else {
                                    null
                                }
                                if (detected != null) {
                                    showSearch = false
                                    onOpenBrowse(null, parent)
                                } else {
                                    runCatching { context.startActivity(SafStorage.viewIntent(context, uri, null)) }
                                        .onFailure {
                                            showSearch = false
                                            onOpenBrowse(null, parent)
                                        }
                                }
                            }
                        }
                    } else if (!isDedicatedZipContainer(item.name) && isArchive(item.name)) {
                        showSearch = false
                        onOpenArchive(item.path)
                    } else {
                        searchOpenJob = dashboardScope.launch {
                            val detectedArch = if (!isDedicatedZipContainer(item.name)) {
                                withContext(Dispatchers.IO) { detectArchiveSignature(File(item.path)) }
                            } else {
                                null
                            }
                            if (detectedArch != null) {
                                showSearch = false
                                onOpenArchive(item.path)
                            } else {
                                FileOpener.open(context, item.path).onFailure {
                                    showSearch = false
                                    onOpenBrowse(null, File(item.path).parent ?: rootPath)
                                }
                            }
                        }
                    }
                },
            )
        }

        if (showStorageAnalyzer) {
            StorageAnalyzerDialog(
                rootPath = rootPath,
                initialSpace = space,
                onOpenFolder = { folder ->
                    showStorageAnalyzer = false
                    onOpenBrowse(null, folder)
                },
                onOpenCategory = { cat ->
                    showStorageAnalyzer = false
                    onOpenBrowse(cat, null)
                },
                onOpenApps = {
                    showStorageAnalyzer = false
                    onOpenBackupApps()
                },
                onDeleteFiles = { targets ->
                    dashboardScope.launch(Dispatchers.IO) {
                        targets.forEach { target -> runCatching { File(target).deleteRecursively() } }
                        StorageAnalyzerCache.invalidate()
                        withContext(Dispatchers.Main) { refreshTick += 1 }
                    }
                },
                onDismiss = { showStorageAnalyzer = false },
            )
        }
    }
}

@Composable
private fun DashHeader() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedCronosLogo(size = 38.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Cronos Manager",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Files · Archives · Transfer",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
    }
}

@Composable
private fun DashSearchPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .liquidGlass(radius = 18.dp, glow = CronosCyan)
            .bounceClick(pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = "Search", tint = CronosCyan, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            text = "Search files, games, archives…",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ResumeBannerCard(
    archive: InterruptedArchive,
    extraCount: Int,
    onClick: () -> Unit,
) {
    GlassCard(
        modifier = Modifier.fillMaxWidth().bounceClick(pressedScale = 0.98f, onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        glow = Warning,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Warning.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.PlayCircle, contentDescription = null, tint = Warning, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (extraCount > 0) "Resume extraction (+$extraCount more)" else "Resume paused extraction",
                    style = MaterialTheme.typography.labelMedium,
                    color = Warning,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = archive.archiveName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun BentoPrimaryCard(
    spec: BentoSpec,
    modifier: Modifier,
) {
    GlassCard(
        modifier = modifier.bounceClick(pressedScale = 0.96f, onClick = spec.onClick),
        shape = RoundedCornerShape(20.dp),
        glow = spec.color,
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(spec.color.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(spec.icon, contentDescription = spec.title, tint = spec.color, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = TextSecondary.copy(alpha = 0.55f),
                modifier = Modifier.size(17.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = spec.title,
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = spec.subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MiniCategoryTile(
    spec: MiniTileSpec,
    modifier: Modifier,
) {
    GlassCard(
        modifier = modifier.bounceClick(pressedScale = 0.95f, onClick = spec.onClick),
        shape = RoundedCornerShape(18.dp),
        glow = spec.color,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(spec.color.copy(alpha = 0.17f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(spec.icon, contentDescription = spec.title, tint = spec.color, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = spec.title,
                style = MaterialTheme.typography.labelMedium,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DashboardSearchOverlay(
    rootPath: String,
    onDismiss: () -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenFile: (FileItem) -> Unit,
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }

    val chromeHost = LocalChromeVisibilityHost.current
    val chromeToken = remember { Any() }
    DisposableEffect(chromeHost, chromeToken) {
        chromeHost?.acquire(chromeToken)
        onDispose { chromeHost?.release(chromeToken) }
    }

    val closeSearch = {
        keyboardController?.hide()
        onDismiss()
    }
    BackHandler(enabled = true) { closeSearch() }

    LaunchedEffect(Unit) {
        delay(80)
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }

    LaunchedEffect(query) {
        val typed = query.trim()
        results = emptyList()
        if (typed.isBlank()) {
            searching = false
            return@LaunchedEffect
        }
        delay(180)
        searching = true
        FileScan.findEverywhere(
            context = context,
            localRoots = listOf(File(rootPath)),
        ) { name -> name.contains(typed, ignoreCase = true) }
            .collect { found ->
                results = withContext(Dispatchers.Default) {
                    FileSort.sort(found.distinctBy { it.path }, SortMode.Name, descending = false)
                }
            }
        searching = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (AppPrefs.amoled && !IsLightTheme) Color.Black else Ink)
            .safeDrawingPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .liquidGlass(20.dp)
                .padding(10.dp),
        ) {
            when {
                query.isBlank() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = CronosCyan.copy(alpha = 0.6f), modifier = Modifier.size(34.dp))
                        Spacer(Modifier.height(8.dp))
                        Text("Search internal, SD/USB & mounted storage", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                }
                searching && results.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.5.dp)
                }
                results.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No matches for \"${query.trim()}\"", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
                else -> Column(Modifier.fillMaxSize()) {
                    Text(
                        text = if (searching) "${results.size} matches so far…" else "${results.size} matches",
                        style = MaterialTheme.typography.labelSmall,
                        color = CronosCyan,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    )
                    val searchHaptics = LocalHapticFeedback.current
                    LazyColumn(modifier = Modifier.weight(1f)) {
                        items(results, key = { it.path }) { item ->
                            val locationLabel = remember(item.path) { FileScan.searchSubtitle(context, item) }
                            val parentTarget = remember(item.path) {
                                if (SafStorage.isSaf(item.path)) {
                                    val uri = Uri.parse(item.path)
                                    SafTree.parentDocumentUri(uri)?.toString()
                                        ?: SafTree.treeUriOf(uri)?.let { SafTree.rootDocumentUri(it).toString() }
                                        ?: rootPath
                                } else {
                                    File(item.path).parent ?: rootPath
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .animateItem(
                                        fadeInSpec = null,
                                        placementSpec = if (MotionPrefs.enabled) CronosMotion.iosPlacementSpring() else null,
                                        fadeOutSpec = null,
                                    )
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .bounceClick(pressedScale = 0.985f, haptic = false) {
                                        searchHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (item.directory) onOpenFolder(item.path)
                                        else onOpenFile(item)
                                    }
                                    .padding(horizontal = 6.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FileThumb(item = item, size = 36.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (item.directory) locationLabel else "${formatBytes(item.size)} · $locationLabel",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (!item.directory) {
                                    IconButton(
                                        onClick = { onOpenFolder(parentTarget) },
                                        modifier = Modifier.size(30.dp),
                                    ) {
                                        Icon(Icons.Rounded.Folder, contentDescription = "Open folder", tint = TextSecondary, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BackCircle(onClick = closeSearch)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .clip(RoundedCornerShape(50))
                    .background(GlassWhite.copy(alpha = 0.08f))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.45f), RoundedCornerShape(50))
                    .padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    singleLine = true,
                    cursorBrush = SolidColor(CronosCyan),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, color = TextPrimary),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text("Search internal, external & app storage…", color = TextSecondary, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            inner()
                        }
                    },
                )
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = TextSecondary, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ExternalDriveCard(drive: ExternalDrive, onClick: () -> Unit) {
    GlassCard(
        modifier = Modifier.fillMaxWidth().bounceClick(pressedScale = 0.97f, onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        glow = CronosCyan,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(CronosCyan.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (drive.isSdCard) Icons.Rounded.SdStorage else Icons.Rounded.Usb,
                    contentDescription = null,
                    tint = CronosCyan,
                    modifier = Modifier.size(21.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(drive.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val info = drive.space?.let { "${formatBytes(it.free)} free of ${formatBytes(it.total)}" } ?: "Connected · Tap to browse"
                Text(info, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
        }
        drive.space?.let {
            Spacer(Modifier.height(10.dp))
            DashUsageBar(it.usedFraction)
        }
    }
}

@Composable
private fun DashStorageSummary(space: DeviceStorageSpace?, compact: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!compact) {
            StorageUsageRing(fraction = space?.usedFraction ?: 0f, size = 84.dp, strokeWidth = 9.dp)
            Spacer(Modifier.width(14.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = space?.let { "${formatBytes(it.free)} free" } ?: "Internal Storage",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
            }
            Text(
                text = if (space == null) "Tap to analyze storage" else "${formatBytes(space.used)} used of ${formatBytes(space.total)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(10.dp))
            DashUsageBar(space?.usedFraction ?: 0f)
        }
    }
}

@Composable
private fun DashUsageBar(fraction: Float) {
    var started by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { started = true }
    val animatedFraction by animateFloatAsState(
        targetValue = if (started) fraction.coerceIn(0f, 1f) else 0f,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosNavSpring() else tween(0),
        label = "storageBar",
    )
    val barBrush = remember(CronosBlue, CronosCyan) { Brush.horizontalGradient(listOf(CronosBlue, CronosCyan)) }
    Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(50)).background(glassTrackColor(0.08f))) {
        Box(
            Modifier
                .fillMaxWidth(animatedFraction)
                .height(7.dp)
                .clip(RoundedCornerShape(50))
                .background(barBrush),
        )
    }
}

@Composable
private fun DashPermissionCard(onAllow: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
        Text("Allow file access", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text("Cronos Manager needs all-files access to browse and extract files.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))
        PrimaryButton("Allow access", Modifier.fillMaxWidth(), onClick = onAllow)
    }
}

private fun dashStorageRoot(): File = Environment.getExternalStorageDirectory()

private fun dashHasAllFilesAccess(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true

private fun detectExternalDrives(context: Context): List<ExternalDrive> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return emptyList()
    val sm = context.getSystemService(StorageManager::class.java) ?: return emptyList()
    val found = LinkedHashMap<String, ExternalDrive>()

    sm.storageVolumes
        .filter { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }
        .forEach { volume ->
            val desc = volume.getDescription(context).takeIf { !it.isNullOrBlank() } ?: "External Storage"
            val dirPath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                volume.directory?.absolutePath
            } else {
                volume.uuid?.let { "/storage/$it" }?.takeIf { File(it).isDirectory }
            }
            val key = dirPath ?: desc
            val space = dirPath?.let { runCatching { volumeSpace(it) }.getOrNull() }
            val isSd = desc.contains("SD", ignoreCase = true) || desc.contains("Card", ignoreCase = true)
            found[key] = ExternalDrive(label = desc, path = dirPath, space = space, isSdCard = isSd)
        }

    File("/storage").listFiles()?.forEach { candidate ->
        val name = candidate.name
        if (candidate.isDirectory && candidate.canRead() &&
            name != "emulated" && name != "self" &&
            !found.containsKey(candidate.absolutePath)
        ) {
            val space = runCatching { volumeSpace(candidate.absolutePath) }.getOrNull()
            if (space != null && space.total > 0L) {
                found[candidate.absolutePath] = ExternalDrive(
                    label = "SD Card ($name)",
                    path = candidate.absolutePath,
                    space = space,
                    isSdCard = true,
                )
            }
        }
    }

    return found.values.toList()
}

@Composable
internal fun AnimatedCronosLogo(
    size: androidx.compose.ui.unit.Dp = 38.dp,
    cornerRadius: androidx.compose.ui.unit.Dp = 11.dp,
) {
    val isLight = IsLightTheme
    val primaryAccent = CronosBlue
    val secondaryAccent = CronosCyan
    val glowAlphaState: androidx.compose.runtime.State<Float>?
    val foldPulseState: androidx.compose.runtime.State<Float>?
    if (MotionPrefs.enabled) {
        val transition = rememberInfiniteTransition(label = "cronosLogo")
        glowAlphaState = transition.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.72f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "cronosLogoGlow",
        )
        foldPulseState = transition.animateFloat(
            initialValue = 0.86f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1800, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "cronosFoldPulse",
        )
    } else {
        glowAlphaState = null
        foldPulseState = null
    }

    val tabPath = remember {
        PathParser().parsePathString(
            "M128,120.5 A18,18 0 0,1 146,102.5 H193 A8,8 0 0,1 200.5,107 L217,127.75 L128,216.75 Z",
        ).toPath()
    }
    val bodyPath = remember {
        PathParser().parsePathString(
            "M128,230 H210 A20,20 0 0,0 230,210 V128 H352 A32,32 0 0,1 384,160 V233 H317 C302,206 282,192 256,192 A64,55 0 0,0 192,247 V290.5 A64,55 0 0,0 256,345.5 C282,345.5 302,331.5 317,304.25 H384 V377.5 A32,32 0 0,1 352,409.5 H160 A32,32 0 0,1 128,377.5 Z",
        ).toPath()
    }
    val foldOuterPath = remember {
        PathParser().parsePathString("M230,128 V210 A20,20 0 0,1 210,230 H128 Z").toPath()
    }
    val foldInnerPath = remember {
        PathParser().parsePathString("M230,128 L213.5,203.5 A10,10 0 0,1 203.5,213.5 L128,230 Z").toPath()
    }

    val tileBg = if (isLight) Color(0xFFF4F6FB) else Color(0xFF0C0C0C)
    val mainGlyphColor = if (isLight) Color(0xFF141B29) else Color(0xFFF4F5FA)
    val tileShape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }

    Box(
        modifier = Modifier
            .size(size)
            .clip(tileShape)
            .background(tileBg)
            .drawWithCache {
                val padPx = 3.dp.toPx()
                val innerSpan = (minOf(this.size.width, this.size.height) - padPx * 2f).coerceAtLeast(1f)
                val scale = innerSpan / 512f
                val strokePx = 1.2.dp.toPx()
                val halfStroke = strokePx / 2f
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx)
                val insetTopLeft = androidx.compose.ui.geometry.Offset(halfStroke, halfStroke)
                val insetSize = androidx.compose.ui.geometry.Size(
                    (this.size.width - strokePx).coerceAtLeast(0f),
                    (this.size.height - strokePx).coerceAtLeast(0f),
                )
                val insetRadius = (cornerRadius.toPx() - halfStroke).coerceAtLeast(0f)
                val cr = androidx.compose.ui.geometry.CornerRadius(insetRadius, insetRadius)
                val borderBrush = Brush.linearGradient(
                    listOf(secondaryAccent, primaryAccent.copy(alpha = 0.85f)),
                )
                onDrawBehind {
                    val foldPulse = foldPulseState?.value ?: 1.0f
                    val glowAlpha = glowAlphaState?.value ?: 0.50f
                    withTransform({
                        translate(left = padPx, top = padPx)
                        scale(scaleX = scale, scaleY = scale, pivot = androidx.compose.ui.geometry.Offset.Zero)
                    }) {
                        drawPath(path = tabPath, color = mainGlyphColor)
                        drawPath(path = bodyPath, color = mainGlyphColor)
                        drawPath(path = foldOuterPath, color = secondaryAccent, alpha = foldPulse)
                        drawPath(path = foldInnerPath, color = primaryAccent, alpha = foldPulse)
                    }
                    drawRoundRect(
                        brush = borderBrush,
                        topLeft = insetTopLeft,
                        size = insetSize,
                        cornerRadius = cr,
                        alpha = glowAlpha,
                        style = stroke,
                    )
                }
            },
    )
}
