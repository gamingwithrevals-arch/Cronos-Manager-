package com.cronosmanager.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.download.DownloadFilenameResolver
import com.cronosmanager.app.download.DownloadItem
import com.cronosmanager.app.download.DownloadManager
import com.cronosmanager.app.download.DownloadProgressSnapshot
import com.cronosmanager.app.download.DownloadRequestSpec
import com.cronosmanager.app.download.DownloadStatus
import com.cronosmanager.app.download.DuplicateDownloadSheet
import com.cronosmanager.app.download.DuplicateResolution
import com.cronosmanager.app.download.ProbeResult
import com.cronosmanager.app.download.openDownloadItem
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.formatDuration

private enum class DownloadFilter(val label: String) {
    Active("Active"),
    Queued("Queued"),
    Completed("Done"),
    Failed("Failed"),
}

@Composable
fun DownloadManagerScreen(
    onBack: () -> Unit,
    onOpenDownloadsFolder: () -> Unit,
) {
    val context = LocalContext.current
    val allItems by DownloadManager.items.collectAsState()
    val summary by DownloadManager.summary.collectAsState()
    var filter by remember { mutableStateOf(DownloadFilter.Active) }
    var showAddSheet by remember { mutableStateOf(false) }
    var updateLinkTarget by remember { mutableStateOf<DownloadItem?>(null) }

    val filtered = remember(allItems, filter) {
        when (filter) {
            DownloadFilter.Active -> allItems.filter { it.isActive || it.status == DownloadStatus.PAUSED }
            DownloadFilter.Queued -> allItems.filter { it.status == DownloadStatus.QUEUED }
            DownloadFilter.Completed -> allItems.filter { it.status == DownloadStatus.COMPLETED }
            DownloadFilter.Failed -> allItems.filter { it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
        ) {
            ScreenHeader(
                title = "Downloads",
                subtitle = when {
                    summary.activeCount > 0 && summary.totalSpeedBps > 0L ->
                        "${summary.activeCount} active · ${formatBytes(summary.totalSpeedBps)}/s"
                    summary.activeCount > 0 -> "${summary.activeCount} active"
                    summary.queuedCount > 0 -> "${summary.queuedCount} queued"
                    else -> "Cronos Download Manager"
                },
                onBack = onBack,
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (summary.activeCount > 0) {
                            HeaderIconButton(
                                icon = Icons.Rounded.Pause,
                                contentDescription = "Pause all",
                                tint = Warning,
                                onClick = { DownloadManager.pauseAll() },
                            )
                        } else if (summary.pausedCount > 0) {
                            HeaderIconButton(
                                icon = Icons.Rounded.PlayArrow,
                                contentDescription = "Resume all",
                                tint = Success,
                                onClick = { DownloadManager.resumeAll() },
                            )
                        }
                        HeaderIconButton(
                            icon = Icons.Rounded.FolderOpen,
                            contentDescription = "Browse Downloads folder",
                            tint = CronosCyan,
                            onClick = onOpenDownloadsFolder,
                        )
                        if (filter == DownloadFilter.Completed && filtered.isNotEmpty()) {
                            HeaderIconButton(
                                icon = Icons.Rounded.DeleteSweep,
                                contentDescription = "Clear completed",
                                tint = TextSecondary,
                                onClick = { DownloadManager.clearCompleted() },
                            )
                        }
                        HeaderIconButton(
                            icon = Icons.Rounded.Add,
                            contentDescription = "Add download URL",
                            tint = CronosBlue,
                            onClick = { showAddSheet = true },
                        )
                    }
                },
            )

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DownloadFilter.entries.forEach { tab ->
                    val selected = filter == tab
                    val count = when (tab) {
                        DownloadFilter.Active -> summary.activeCount + summary.pausedCount
                        DownloadFilter.Queued -> summary.queuedCount
                        DownloadFilter.Completed -> summary.completedCount
                        DownloadFilter.Failed -> summary.failedCount
                    }
                    val pillBg = if (selected) CronosBlue.copy(alpha = 0.22f) else glassTrackColor(0.08f)
                    val pillBorder = if (selected) CronosCyan.copy(alpha = 0.65f) else glassHairlineColor(0.10f)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(pillBg)
                            .border(0.8.dp, pillBorder, RoundedCornerShape(14.dp))
                            .bounceClick(onClick = { filter = tab })
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (count > 0) "${tab.label} ($count)" else tab.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) TextPrimary else TextSecondary,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            tint = TextSecondary.copy(alpha = 0.55f),
                            modifier = Modifier.size(44.dp),
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = when (filter) {
                                DownloadFilter.Active -> "No active downloads"
                                DownloadFilter.Queued -> "Queue is empty"
                                DownloadFilter.Completed -> "No completed downloads"
                                DownloadFilter.Failed -> "No failed downloads"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Tap + to add a URL or share a link from any browser",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                        Spacer(Modifier.height(16.dp))
                        PrimaryButton(text = "Add URL", onClick = { showAddSheet = true })
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(filtered, key = { it.id }, contentType = { "downloadCard" }) { item ->
                        DownloadCardLeaf(
                            item = item,
                            onOpenCompleted = { openDownloadItem(context, item) },
                            onUpdateLink = { updateLinkTarget = item },
                        )
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        AddDownloadSheet(
            onDismiss = { showAddSheet = false },
            onEnqueued = {
                showAddSheet = false
                filter = DownloadFilter.Active
            },
        )
    }

    val linkTarget = updateLinkTarget
    if (linkTarget != null) {
        UpdateDownloadLinkSheet(
            item = linkTarget,
            onDismiss = { updateLinkTarget = null },
            onUpdate = { newUrl ->
                DownloadManager.updateDownloadUrl(linkTarget.id, newUrl)
                updateLinkTarget = null
                filter = DownloadFilter.Active
            },
        )
    }
}

/** Leaf composable collecting live progress strictly for a single download card. */
@Composable
private fun DownloadCardLeaf(
    item: DownloadItem,
    onOpenCompleted: () -> Unit,
    onUpdateLink: () -> Unit,
) {
    val progressMap by DownloadManager.progressMap.collectAsState()
    val live: DownloadProgressSnapshot? = progressMap[item.id]
    val downloaded = live?.downloadedBytes ?: item.downloadedBytes
    val total = live?.totalBytes?.takeIf { it > 0L } ?: item.totalBytes
    val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    val speedBps = if (item.isActive) (live?.speedBps ?: 0L) else 0L
    val etaSec = if (item.isActive) live?.etaSeconds else null

    val accent = when (item.status) {
        DownloadStatus.COMPLETED -> Success
        DownloadStatus.FAILED, DownloadStatus.CANCELLED -> Danger
        DownloadStatus.PAUSED -> Warning
        else -> CronosCyan
    }

    val cardMod = if (item.status == DownloadStatus.COMPLETED) {
        Modifier.fillMaxWidth().bounceClick(onClick = onOpenCompleted)
    } else {
        Modifier.fillMaxWidth()
    }

    GlassCard(modifier = cardMod) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val meta = buildString {
                    append(formatBytes(downloaded))
                    if (total > 0L) append(" / ${formatBytes(total)}")
                    if (speedBps > 0L) append(" · ${formatBytes(speedBps)}/s")
                    if (etaSec != null && etaSec > 0L) append(" · ${formatDuration(etaSec)}")
                }
                Text(
                    text = item.errorMessage?.takeIf { item.status == DownloadStatus.FAILED } ?: meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (item.status == DownloadStatus.FAILED) Danger else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (item.status) {
                    DownloadStatus.RUNNING, DownloadStatus.PROBING, DownloadStatus.QUEUED -> {
                        CardActionButton(Icons.Rounded.Pause, "Pause", accent) { DownloadManager.pause(item.id) }
                    }
                    DownloadStatus.PAUSED -> {
                        CardActionButton(Icons.Rounded.Link, "Update link", TextSecondary, onUpdateLink)
                        CardActionButton(Icons.Rounded.PlayArrow, "Resume", CronosCyan) { DownloadManager.resume(item.id) }
                    }
                    DownloadStatus.FAILED -> {
                        CardActionButton(Icons.Rounded.Link, "Update link", CronosCyan, onUpdateLink)
                        CardActionButton(Icons.Rounded.Refresh, "Retry", Warning) { DownloadManager.retry(item.id) }
                    }
                    else -> Unit
                }
                CardActionButton(Icons.Rounded.Close, "Remove", TextSecondary) {
                    DownloadManager.cancel(item.id, deletePartial = item.status != DownloadStatus.COMPLETED)
                }
            }
        }

        if (item.status != DownloadStatus.COMPLETED) {
            Spacer(Modifier.height(10.dp))
            if (total > 0L) {
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                    color = accent,
                    trackColor = glassTrackColor(0.12f),
                )
            } else if (item.isActive) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                    color = accent,
                    trackColor = glassTrackColor(0.12f),
                )
            }
        }
    }
}

@Composable
private fun HeaderIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(glassTrackColor(0.10f))
            .bounceClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun CardActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(glassTrackColor(0.10f))
            .bounceClick(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = tint, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun AddDownloadSheet(
    onDismiss: () -> Unit,
    onEnqueued: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var url by remember { mutableStateOf("") }
    var fileName by remember { mutableStateOf("") }
    var destinationDir by remember { mutableStateOf(DownloadManager.defaultDownloadDir()) }
    var connections by remember { mutableIntStateOf(4) }
    var wifiOnly by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var probeResult by remember { mutableStateOf<ProbeResult?>(null) }
    var conflictItem by remember { mutableStateOf<DownloadItem?>(null) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            destinationDir = uri.toString()
        }
    }

    LaunchedEffect(url) {
        val trimmed = url.trim()
        probeResult = if (DownloadFilenameResolver.isValidHttpUrl(trimmed)) {
            DownloadManager.probePreview(trimmed)
        } else null
        if (probeResult != null && fileName.isBlank()) {
            val resolved = DownloadFilenameResolver.resolve(
                url = probeResult!!.finalUrl,
                contentDisposition = probeResult!!.contentDisposition,
                mimeType = probeResult!!.mimeType,
            )
            if (resolved.isNotBlank() && resolved != "download.bin") {
                fileName = resolved
            }
        }
    }

    fun trySubmit(overrideName: String? = null, overwriteId: String? = null) {
        val trimmed = url.trim()
        if (!DownloadFilenameResolver.isValidHttpUrl(trimmed)) {
            errorText = "Enter a valid http:// or https:// URL"
            return
        }
        val chosenName = (overrideName ?: fileName.trim()).takeIf { it.isNotEmpty() }
            ?: DownloadFilenameResolver.resolve(trimmed, probeResult?.contentDisposition, probeResult?.mimeType)
        val spec = DownloadRequestSpec(
            url = trimmed,
            suggestedFileName = chosenName,
            destinationDir = destinationDir,
            mimeType = probeResult?.mimeType,
            maxConnections = connections,
            wifiOnly = wifiOnly,
            startImmediately = true,
        )
        if (overwriteId != null) {
            DownloadManager.enqueueOverwrite(overwriteId, spec)
            onEnqueued()
            return
        }
        val dup = DownloadManager.findExistingConflict(trimmed, chosenName, destinationDir)
        if (dup != null && overrideName == null) {
            conflictItem = dup
            return
        }
        DownloadManager.enqueue(spec)
        onEnqueued()
    }

    CronosBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "New Download",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                probeResult?.let { pr ->
                    val lbl = buildString {
                        if (pr.totalBytes > 0L) append("${formatBytes(pr.totalBytes)} · ")
                        append(if (pr.supportsRange) "Resume: Yes" else "Resume: No")
                    }
                    StatusPill(text = lbl, color = if (pr.supportsRange) Success else Warning)
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = url,
                onValueChange = {
                    url = it
                    errorText = null
                },
                label = { Text("HTTP / HTTPS URL") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                trailingIcon = {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .bounceClick {
                                val pasted = clipboard.getText()?.text
                                val extracted = DownloadFilenameResolver.extractValidUrlFromText(pasted) ?: pasted.orEmpty()
                                url = extracted
                                errorText = null
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste URL", tint = CronosCyan, modifier = Modifier.size(18.dp))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (errorText != null) {
                Spacer(Modifier.height(4.dp))
                Text(errorText.orEmpty(), style = MaterialTheme.typography.labelSmall, color = Danger)
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = fileName,
                onValueChange = { fileName = it },
                label = { Text("Custom file name (optional)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Folder, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = SafStorage.locationLabel(context, destinationDir),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                SecondaryButton(text = "Folder", onClick = { folderPicker.launch(null) })
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Segments: ${connections}x", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 4, 8, 16).forEach { count ->
                        val active = connections == count
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) CronosBlue.copy(alpha = 0.25f) else glassTrackColor(0.08f))
                                .border(0.8.dp, if (active) CronosCyan else glassHairlineColor(0.10f), RoundedCornerShape(10.dp))
                                .bounceClick { connections = count }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text("${count}x", style = MaterialTheme.typography.labelMedium, color = if (active) TextPrimary else TextSecondary)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Wi-Fi only", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryButton(text = "Cancel", modifier = Modifier.weight(1f), onClick = onDismiss)
                PrimaryButton(
                    text = "Start",
                    modifier = Modifier.weight(1f),
                    onClick = { trySubmit() },
                )
            }
        }
    }

    val existing = conflictItem
    if (existing != null) {
        DuplicateDownloadSheet(
            existing = existing,
            onDismiss = { conflictItem = null },
            onConfirm = { choice ->
                conflictItem = null
                when (choice) {
                    DuplicateResolution.DO_NOTHING -> onDismiss()
                    DuplicateResolution.NUMBERED_DUPLICATE -> {
                        val numbered = DownloadManager.nextNumberedFileName(fileName.ifBlank { existing.fileName }, destinationDir)
                        trySubmit(overrideName = numbered)
                    }
                    DuplicateResolution.RENAME_AND_DOWNLOAD -> {
                        fileName = DownloadManager.nextNumberedFileName(fileName.ifBlank { existing.fileName }, destinationDir)
                    }
                    DuplicateResolution.OVERWRITE_EXISTING -> {
                        trySubmit(overwriteId = existing.id)
                    }
                    DuplicateResolution.OPEN_EXISTING -> {
                        openDownloadItem(context, existing)
                        onDismiss()
                    }
                }
            },
        )
    }
}

@Composable
private fun UpdateDownloadLinkSheet(
    item: DownloadItem,
    onDismiss: () -> Unit,
    onUpdate: (String) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var newUrl by remember(item.id) { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        Text(
            text = "Update Download Link",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Paste a fresh URL for ${item.fileName} to resume from saved progress.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = newUrl,
            onValueChange = {
                newUrl = it
                errorText = null
            },
            label = { Text("New HTTP / HTTPS URL") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            trailingIcon = {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .bounceClick {
                            val pasted = clipboard.getText()?.text
                            newUrl = DownloadFilenameResolver.extractValidUrlFromText(pasted) ?: pasted.orEmpty()
                            errorText = null
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste URL", tint = CronosCyan, modifier = Modifier.size(18.dp))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (errorText != null) {
            Spacer(Modifier.height(4.dp))
            Text(errorText.orEmpty(), style = MaterialTheme.typography.labelSmall, color = Danger)
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SecondaryButton(text = "Cancel", modifier = Modifier.weight(1f), onClick = onDismiss)
            PrimaryButton(
                text = "Resume",
                modifier = Modifier.weight(1f),
                onClick = {
                    val trimmed = newUrl.trim()
                    if (!DownloadFilenameResolver.isValidHttpUrl(trimmed)) {
                        errorText = "Enter a valid http:// or https:// URL"
                        return@PrimaryButton
                    }
                    onUpdate(trimmed)
                },
            )
        }
    }
}
