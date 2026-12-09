package com.cronoszip.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.cronoszip.app.data.BatchExtractor
import com.cronoszip.app.data.BatchStatus
import com.cronoszip.app.data.FileTransfer
import com.cronoszip.app.data.HalfExtracted
import com.cronoszip.app.data.HistoryEntry
import com.cronoszip.app.data.InterruptedArchive
import com.cronoszip.app.data.LiveTaskStore
import com.cronoszip.app.ui.components.GlassCard
import com.cronoszip.app.ui.components.GlassModalCard
import com.cronoszip.app.ui.components.PrimaryButton
import com.cronoszip.app.ui.components.ScreenHeader
import com.cronoszip.app.ui.components.SecondaryButton
import com.cronoszip.app.ui.components.SectionLabel
import com.cronoszip.app.ui.components.StatusPill
import com.cronoszip.app.ui.theme.CronosBlue
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.Danger
import com.cronoszip.app.ui.theme.GlassWhite
import com.cronoszip.app.ui.theme.Success
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary
import com.cronoszip.app.ui.theme.Warning
import com.cronoszip.app.util.formatBytes
import com.cronoszip.app.util.formatTime
import com.cronoszip.app.viewmodel.CronosViewModel
import kotlinx.coroutines.launch

/** Live task center showing active extractions, batch queues, background transfers, half-extracted recovery & history. */
@Composable
fun TasksScreen(
    viewModel: CronosViewModel,
    onOpenExtractScreen: () -> Unit,
) {
    val extraction by viewModel.extraction.collectAsState()
    val batch by BatchExtractor.state.collectAsState()
    val transfer by LiveTaskStore.transfer.collectAsState()
    val history = viewModel.history
    val scope = rememberCoroutineScope()
    var confirmClear by remember { mutableStateOf(false) }
    var interrupted by remember { mutableStateOf<List<InterruptedArchive>>(emptyList()) }
    var recoveryBusy by remember { mutableStateOf<String?>(null) }
    var recoveryNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(extraction.running, history.size) {
        if (!extraction.running) {
            interrupted = HalfExtracted.scan(history.map { it.path })
        }
    }

    val hasExtraction = extraction.running || extraction.paused
    val hasBatch = batch.items.isNotEmpty()
    val hasTransfer = transfer != null
    val hasAnyActive = hasExtraction || hasBatch || hasTransfer

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ScreenHeader(
            title = "Tasks",
            subtitle = "Live transfers, extractions, recovery & history",
        )

        recoveryNotice?.let { notice ->
            Text(
                text = notice,
                style = MaterialTheme.typography.bodySmall,
                color = CronosCyan,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        // Half-Extracted Recovery cards (shown only if an interrupted extraction journal is detected)
        if (interrupted.isNotEmpty() && !extraction.running) {
            SectionLabel("Interrupted extractions", trailing = interrupted.size.toString())
            interrupted.forEach { broken ->
                val isBusy = recoveryBusy == broken.archivePath
                GlassCard(modifier = Modifier.fillMaxWidth(), glow = Warning, contentPadding = PaddingValues(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = Warning, modifier = Modifier.size(21.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(broken.archiveName, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Interrupted · ${formatTime(broken.modified)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                        StatusPill("Recovery", Warning)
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
                                    recoveryNotice = res.fold(
                                        onSuccess = { it },
                                        onFailure = { it.message ?: "Restore failed." },
                                    )
                                    interrupted = HalfExtracted.scan(history.map { it.path })
                                }
                            },
                        )
                    }
                }
            }
        }

        if (!hasAnyActive) {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Success.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Success, modifier = Modifier.size(23.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("No active tasks", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "Active extractions, batch queues, and background copy/move/delete jobs appear here live.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                    }
                }
            }
        }

        if (hasExtraction) {
            val fraction = extraction.fraction.coerceIn(0f, 1f)
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Archive, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (extraction.paused) "Extraction paused" else "Extracting archive",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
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
                    modifier = Modifier.fillMaxWidth(),
                    color = CronosCyan,
                    trackColor = Color.White.copy(alpha = 0.08f),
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

        if (hasBatch) {
            val doneCount = batch.items.count { it.status != BatchStatus.Waiting && it.status != BatchStatus.Working }
            val fraction = if (batch.items.isNotEmpty()) doneCount.toFloat() / batch.items.size.toFloat() else 0f
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosBlue, contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Sync, contentDescription = null, tint = CronosBlue, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (batch.running) "Batch extraction" else "Batch finished",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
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
                    modifier = Modifier.fillMaxWidth(),
                    color = CronosBlue,
                    trackColor = Color.White.copy(alpha = 0.08f),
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
                        Text(item.status.name, style = MaterialTheme.typography.labelSmall, color = statusColor)
                    }
                }
                Spacer(Modifier.height(12.dp))
                if (batch.running) {
                    SecondaryButton("Stop batch", Modifier.fillMaxWidth(), onClick = { BatchExtractor.stop() })
                } else {
                    SecondaryButton("Clear", Modifier.fillMaxWidth(), onClick = { BatchExtractor.clear() })
                }
            }
        }

        transfer?.let { p ->
            val fraction = when {
                p.totalBytes > 0L -> (p.doneBytes.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f)
                p.totalItems > 0 -> (p.doneItems.toFloat() / p.totalItems.toFloat()).coerceIn(0f, 1f)
                else -> 0f
            }
            GlassCard(modifier = Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.DriveFileMove, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("${p.title} (${p.doneItems}/${p.totalItems})", style = MaterialTheme.typography.titleMedium, color = TextPrimary, modifier = Modifier.weight(1f))
                    StatusPill("${(fraction * 100).toInt()}%", CronosCyan)
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = CronosCyan,
                    trackColor = Color.White.copy(alpha = 0.08f),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (p.totalBytes > 0L) "${formatBytes(p.doneBytes)} / ${formatBytes(p.totalBytes)} · ${p.current}" else p.current,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                SecondaryButton("Cancel", Modifier.fillMaxWidth(), onClick = { FileTransfer.cancel() })
            }
        }

        SectionLabel("Recent archives", trailing = history.size.toString())
        if (history.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Extracted and checked archives will appear here.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
        } else {
            GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                history.forEachIndexed { index, entry ->
                    if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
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

    if (confirmClear) {
        Dialog(onDismissRequest = { confirmClear = false }) {
            GlassModalCard(glow = Danger) {
                Text("Clear recent archives?", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text("This clears the history list only. Your archive files are not modified.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                Spacer(Modifier.height(18.dp))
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
}

@Composable
private fun TaskHistoryRow(entry: HistoryEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.History, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${entry.status} · ${formatTime(entry.timestamp)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            text = entry.format.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = if (entry.status.startsWith("Extracted")) Success else CronosCyan,
        )
    }
}
