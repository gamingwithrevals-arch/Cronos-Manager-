package com.cronosmanager.app.ui.screens

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.lan.LanServerService
import androidx.compose.material.icons.rounded.Wifi
import com.cronosmanager.app.download.DownloadManager
import com.cronosmanager.app.lan.LanShare
import com.cronosmanager.app.util.formatDuration
import com.cronosmanager.app.lan.LanTransferManager
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.BatchExtractor
import com.cronosmanager.app.data.BatchStatus
import com.cronosmanager.app.data.Compressor
import com.cronosmanager.app.data.FileTransfer
import com.cronosmanager.app.data.HalfExtracted
import com.cronosmanager.app.data.HistoryEntry
import com.cronosmanager.app.data.InterruptedArchive
import com.cronosmanager.app.data.LiveTaskStore
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.SectionLabel
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.formatTime
import com.cronosmanager.app.util.prettyFormat
import com.cronosmanager.app.viewmodel.CronosViewModel
import kotlinx.coroutines.launch
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.staggeredEntrance
import androidx.compose.material.icons.rounded.CleaningServices
import com.cronosmanager.app.data.CacheCleaner

@Composable
fun TasksScreen(
    viewModel: CronosViewModel,
    onOpenExtractScreen: () -> Unit,
    onOpenBatchScreen: () -> Unit = {},
    onOpenLan: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
) {
    val extraction by viewModel.extraction.collectAsState()
    val batch by BatchExtractor.state.collectAsState()
    val transfer by LiveTaskStore.transfer.collectAsState()
    val compression by LiveTaskStore.compression.collectAsState()
    val cacheProgress by CacheCleaner.progress.collectAsState()
    val lanTransfer by LanTransferManager.state.collectAsState()
    val lanServerStatus by LanShare.status.collectAsState()
    val lanServerAct by LanShare.activity.collectAsState()
    val downloadSummary by DownloadManager.summary.collectAsState()
    val history = viewModel.history
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }
    var interrupted by remember { mutableStateOf<List<InterruptedArchive>>(emptyList()) }
    val context = LocalContext.current
    var recoveryBusy by remember { mutableStateOf<String?>(null) }
    var recoveryNotice by remember { mutableStateOf<String?>(null) }
    var untrackedRestorePath by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(extraction.running, history.size) {
        if (!extraction.running) {
            val roots = withContext(Dispatchers.IO) { HalfExtracted.externalRoots(context) }
            interrupted = HalfExtracted.scan(
                knownPaths = history.map { it.path },
                extraRoots = roots,
            )
        }
    }

    val hasExtraction = extraction.running || extraction.paused
    val hasBatchCard = batch.items.isNotEmpty()
    val hasActiveBatch = batch.running
    val hasTransfer = transfer != null
    val hasCompression = compression != null
    val hasCacheClean = cacheProgress?.running == true
    val hasDownloads = downloadSummary.activeCount > 0 || downloadSummary.queuedCount > 0
    val hasLanTransfer = (lanTransfer.active && lanTransfer.progress != null) || lanServerAct.activeTransfer != null
    val hasLanLive = lanServerStatus.running
    val hasAnyActive = hasExtraction || hasActiveBatch || hasTransfer || hasCompression || hasCacheClean || hasDownloads || hasLanTransfer || hasLanLive

    Box(
        modifier = Modifier
            .fillMaxSize()
            .displayCutoutPadding()
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
        ScreenHeader(
            title = "Activity",
            subtitle = "Live transfers, extractions & history",
            trailing = {
                StatusPill(
                    text = if (hasAnyActive) "Running" else "Idle",
                    color = if (hasAnyActive) CronosCyan else Success,
                )
            },
        )

        recoveryNotice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = CronosCyan,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        if (hasDownloads) {
            GlassCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .bounceClick(onClick = onOpenDownloads),
                glow = CronosCyan,
                contentPadding = PaddingValues(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Downloads",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = if (downloadSummary.activeCount > 0) {
                                "${downloadSummary.activeCount} active · ${formatBytes(downloadSummary.totalSpeedBps)}/s"
                            } else {
                                "${downloadSummary.queuedCount} queued"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                    StatusPill("Open", CronosCyan)
                }
            }
        }

        if (interrupted.isNotEmpty() && !extraction.running) {
            SectionLabel("Recovery", trailing = interrupted.size.toString())
            interrupted.forEach { broken ->
                val isBusy = recoveryBusy == broken.archivePath
                GlassCard(modifier = Modifier.fillMaxWidth(), glow = Warning, contentPadding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(Warning.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Warning, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(broken.archiveName, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Paused · ${formatTime(broken.modified)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        StatusPill("Resume", Warning)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton(
                            text = "Resume",
                            modifier = Modifier.weight(1f),
                            enabled = !isBusy,
                            onClick = { viewModel.checkArchive(broken.archivePath) },
                        )
                        SecondaryButton(
                            text = if (isBusy) "Restoring…" else "Restore original",
                            modifier = Modifier.weight(1f),
                            enabled = !isBusy,
                            onClick = {
                                recoveryBusy = broken.archivePath
                                scope.launch {
                                    val res = HalfExtracted.restore(broken.archivePath)
                                    recoveryBusy = null
                                    res.fold(
                                        onSuccess = { msg ->
                                            untrackedRestorePath = null
                                            recoveryNotice = msg
                                        },
                                        onFailure = { err ->
                                            val msg = err.message ?: "Restore failed."
                                            recoveryNotice = msg
                                            if (msg.contains("has no record of starting it", ignoreCase = true)) {
                                                untrackedRestorePath = broken.archivePath
                                            }
                                        },
                                    )
                                    interrupted = HalfExtracted.scan(
                                        knownPaths = history.map { it.path },
                                        extraRoots = HalfExtracted.externalRoots(context),
                                    )
                                }
                            },
                        )
                    }
                    if (untrackedRestorePath == broken.archivePath) {
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(
                            text = if (isBusy) "Restoring…" else "Trust & Restore Original",
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !isBusy,
                            onClick = {
                                recoveryBusy = broken.archivePath
                                scope.launch {
                                    val res = HalfExtracted.adoptAndRestore(broken.archivePath)
                                    recoveryBusy = null
                                    untrackedRestorePath = null
                                    recoveryNotice = res.fold(
                                        onSuccess = { it },
                                        onFailure = { it.message ?: "Restore failed." },
                                    )
                                    interrupted = HalfExtracted.scan(
                                        knownPaths = history.map { it.path },
                                        extraRoots = HalfExtracted.externalRoots(context),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        if (!hasAnyActive) {
            GlassCard(modifier = Modifier.fillMaxWidth().staggeredEntrance(0), contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(Success.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Success, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("All caught up", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Live extractions, compressions, batch queues, and file transfers show up here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                }
            }
        }

        cacheProgress?.takeIf { it.running }?.let { prog ->
            val pct = (prog.fraction * 100f).toInt().coerceIn(0, 100)
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(CronosCyan.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.CleaningServices, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Cleaning app caches",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Clearing ${prog.currentLabel}…",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    StatusPill(text = "${prog.doneCount}/${prog.totalCount}", color = CronosCyan)
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { prog.fraction },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = CronosCyan,
                    trackColor = glassTrackColor(0.08f),
                )
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = if (prog.freedSoFar > 0L) "Freed so far: ${formatBytes(prog.freedSoFar)}" else "Trimming temporary caches…",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (prog.freedSoFar > 0L) Success else TextSecondary,
                    )
                    Text(
                        text = "$pct%",
                        style = MaterialTheme.typography.labelSmall,
                        color = CronosCyan,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        if (hasExtraction) {
            val fraction = extraction.fraction.coerceIn(0f, 1f)
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(CronosCyan.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Archive, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Text(
                        text = if (extraction.paused) "Extraction paused" else "Extracting archive",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(
                        text = "${(fraction * 100).toInt()}%",
                        color = if (extraction.paused) Warning else CronosCyan,
                    )
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = CronosCyan,
                    trackColor = glassTrackColor(0.08f),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = extraction.currentFile.orEmpty().ifBlank { extraction.message },
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("Open", Modifier.weight(1f), onClick = onOpenExtractScreen)
                    if (extraction.running) {
                        SecondaryButton("Pause", Modifier.weight(1f), onClick = { viewModel.cancelExtraction() })
                    } else if (extraction.paused) {
                        SecondaryButton("Resume", Modifier.weight(1f), onClick = { viewModel.resumeExtraction() })
                    }
                }
            }
        }

        if (hasBatchCard) {
            val doneCount = batch.items.count { it.status != BatchStatus.Waiting && it.status != BatchStatus.Working }
            val fraction = if (batch.items.isNotEmpty()) doneCount.toFloat() / batch.items.size.toFloat() else 0f
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosBlue, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(CronosBlue.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Text(
                        text = if (batch.running) "Batch extraction" else "Batch finished",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(
                        text = "$doneCount / ${batch.items.size}",
                        color = if (batch.running) CronosCyan else Success,
                    )
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = CronosBlue,
                    trackColor = glassTrackColor(0.08f),
                )
                Spacer(Modifier.height(10.dp))
                batch.items.forEach { item ->
                    val statusColor = when (item.status) {
                        BatchStatus.Done -> Success
                        BatchStatus.Failed -> Danger
                        BatchStatus.Skipped, BatchStatus.Paused -> Warning
                        BatchStatus.Working -> CronosCyan
                        BatchStatus.Waiting -> TextSecondary
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(GlassWhite.copy(alpha = 0.05f))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(item.name, style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Text(item.status.name, style = MaterialTheme.typography.labelSmall, color = statusColor, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PrimaryButton("Open", Modifier.weight(1f), onClick = {
                        BatchExtractRequest.paths = emptyList()
                        onOpenBatchScreen()
                    })
                    if (batch.running) {
                        SecondaryButton("Stop", Modifier.weight(1f), onClick = { BatchExtractor.stop() })
                    } else {
                        SecondaryButton("Clear", Modifier.weight(1f), onClick = { BatchExtractor.clear() })
                    }
                }
            }
        }

        compression?.let { c ->
            val determinate = c.total > 0L
            val fraction = if (determinate) (c.done.toFloat() / c.total.toFloat()).coerceIn(0f, 1f) else 0f
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(CronosCyan.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Archive, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Compressing ${c.fileName}",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (c.speedBps > 0L) "${c.formatLabel} · ${formatBytes(c.speedBps)}/s" else c.formatLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    StatusPill(if (determinate) "${(fraction * 100).toInt()}%" else "…", CronosCyan)
                }
                Spacer(Modifier.height(10.dp))
                if (determinate) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        color = CronosCyan,
                        trackColor = glassTrackColor(0.08f),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        color = CronosCyan,
                        trackColor = glassTrackColor(0.08f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                val cur = c.current?.takeIf { it.isNotBlank() }
                val detail = when {
                    c.total > 0L && cur != null -> "${formatBytes(c.done)} / ${formatBytes(c.total)} · $cur"
                    c.total > 0L -> "${formatBytes(c.done)} / ${formatBytes(c.total)}"
                    cur != null -> cur
                    else -> "Preparing archive…"
                }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                SecondaryButton("Stop", Modifier.fillMaxWidth(), onClick = { Compressor.cancel() })
            }
        }

        transfer?.let { p ->
            val determinate = p.totalBytes > 0L || (p.totalItems > 0 && p.doneItems > 0)
            val fraction = when {
                p.totalBytes > 0L -> (p.doneBytes.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f)
                p.totalItems > 0 -> (p.doneItems.toFloat() / p.totalItems.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(CronosCyan.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.DriveFileMove, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Text("${p.title} (${p.doneItems}/${p.totalItems})", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    StatusPill(if (determinate) "${(fraction * 100).toInt()}%" else "…", CronosCyan)
                }
                Spacer(Modifier.height(10.dp))
                if (determinate) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        color = CronosCyan,
                        trackColor = glassTrackColor(0.08f),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                        color = CronosCyan,
                        trackColor = glassTrackColor(0.08f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                val detail = when {
                    p.totalBytes > 0L -> "${formatBytes(p.doneBytes)} / ${formatBytes(p.totalBytes)} · ${p.current}"
                    p.doneBytes > 0L -> "${formatBytes(p.doneBytes)} · ${p.current}"
                    else -> p.current
                }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                SecondaryButton("Cancel", Modifier.fillMaxWidth(), onClick = { FileTransfer.cancel() })
            }
        }

        lanTransfer.progress?.takeIf { lanTransfer.active }?.let { lp ->
            val pct = (lp.fraction * 100f).toInt().coerceIn(0, 100)
            val speedStr = if (lp.speedBytesPerSec > 1024.0) "${formatBytes(lp.speedBytesPerSec.toLong())}/s" else "…"
            val etaStr = if (lp.etaSeconds > 0L) " · ${formatDuration(lp.etaSeconds)} left" else ""
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${lp.title} (Cronos Share) · $speedStr",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(text = "$pct%", color = CronosCyan)
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { lp.fraction },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = CronosCyan,
                    trackColor = glassTrackColor(0.08f),
                )
                Spacer(Modifier.height(8.dp))
                val detail = lp.statusNote ?: if (lp.totalBytes > 0L) {
                    "${formatBytes(lp.doneBytes)} / ${formatBytes(lp.totalBytes)}$etaStr · ${lp.currentFile}"
                } else {
                    lp.currentFile
                }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (lp.statusNote != null) Warning else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Cancel", Modifier.weight(1f), onClick = { LanTransferManager.cancel() })
                    PrimaryButton("Open", Modifier.weight(1f), onClick = onOpenLan)
                }
            }
        }

        lanServerAct.activeTransfer?.let { sx ->
            val pct = (sx.fraction * 100f).toInt().coerceIn(0, 100)
            val speedStr = if (sx.speedBytesPerSec > 1024.0) "${formatBytes(sx.speedBytesPerSec.toLong())}/s" else "…"
            val etaStr = if (sx.etaSeconds > 0L) " · ${formatDuration(sx.etaSeconds)} left" else ""
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${sx.mode.serverLabel} · $speedStr",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    StatusPill(text = "$pct%", color = CronosCyan)
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { sx.fraction },
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                    color = CronosCyan,
                    trackColor = glassTrackColor(0.08f),
                )
                Spacer(Modifier.height(8.dp))
                val detail = if (sx.totalBytes > 0L) {
                    "${formatBytes(sx.doneBytes)} / ${formatBytes(sx.totalBytes)}$etaStr · ${sx.currentFile}"
                } else {
                    "${formatBytes(sx.doneBytes)} · ${sx.currentFile}"
                }
                Text(
                    text = "${sx.peerName} · $detail",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                SecondaryButton("Open Cronos Share", Modifier.fillMaxWidth(), onClick = onOpenLan)
            }
        }

        if (lanServerStatus.running && lanServerAct.activeTransfer == null) {
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(CronosCyan.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Wifi, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Cronos Share · Receiving",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = if (lanServerAct.connectedPeers > 0) {
                                "${lanServerAct.connectedPeers} connected · ${lanServerAct.peerNames.joinToString(", ")}"
                            } else {
                                "Visible to nearby devices on your Wi-Fi or Hotspot"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    StatusPill("Live", Success)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (lanServerAct.connectedPeers == 0) {
                        SecondaryButton("Stop", Modifier.weight(0.8f)) { LanServerService.stop(context) }
                    }
                    PrimaryButton("Open", Modifier.weight(1.2f), onClick = onOpenLan)
                }
            }
        }

        SectionLabel("Recent Archives", trailing = history.size.toString())
        if (history.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Extracted and checked archives will appear here.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
        } else {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                history.forEachIndexed { index, entry ->
                    if (index > 0) {
                        Box(Modifier.fillMaxWidth().padding(start = 46.dp).height(0.6.dp).background(glassHairlineColor(0.07f)))
                    }
                    TaskHistoryRow(entry = entry, onClick = { viewModel.checkArchive(entry.path) })
                }
            }
            SecondaryButton(
                text = "Clear history",
                icon = Icons.Rounded.DeleteOutline,
                modifier = Modifier.fillMaxWidth(),
                onClick = { confirmClear = true },
            )
        }
        }
    }

    if (confirmClear) {
        CronosBottomSheet(onDismissRequest = { confirmClear = false }, glow = Danger) {
            Text("Clear recent archives?", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("This clears the history list only. Your archive files are not modified.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f), onClick = { confirmClear = false })
                PrimaryButton("Clear", Modifier.weight(1f), onClick = {
                    confirmClear = false
                    viewModel.clearHistory()
                })
            }
        }
    }
}

@Composable
private fun TaskHistoryRow(entry: HistoryEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .bounceClick(pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(CronosCyan.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.History, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${entry.status} · ${formatTime(entry.timestamp)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(8.dp))
        val badgeColor = if (entry.status.startsWith("Extracted")) Success else CronosCyan
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(badgeColor.copy(alpha = 0.14f))
                .padding(horizontal = 7.dp, vertical = 3.dp),
        ) {
            Text(
                text = prettyFormat(entry.format),
                style = MaterialTheme.typography.labelSmall,
                color = badgeColor,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
