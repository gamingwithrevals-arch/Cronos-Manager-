package com.cronosmanager.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.StatFs
import android.widget.Toast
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.download.DownloadFilenameResolver
import com.cronosmanager.app.download.DownloadItem
import com.cronosmanager.app.download.DownloadManager
import com.cronosmanager.app.download.DownloadProgressSnapshot
import com.cronosmanager.app.download.DownloadRequestSpec
import com.cronosmanager.app.download.DownloadSettings
import com.cronosmanager.app.download.TransportMode
import com.cronosmanager.app.download.DownloadStatus
import com.cronosmanager.app.download.DuplicateDownloadSheet
import com.cronosmanager.app.download.DuplicateResolution
import com.cronosmanager.app.download.ProbeResult
import com.cronosmanager.app.download.openDownloadItem
import com.cronosmanager.app.download.resolveFileTypeLabel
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
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class DownloadFilter(val label: String) {
    Active("Active"),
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
    var showSettingsSheet by remember { mutableStateOf(false) }
    var updateLinkTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var detailsTarget by remember { mutableStateOf<DownloadItem?>(null) }
    var cancelTarget by remember { mutableStateOf<DownloadItem?>(null) }

    val filtered = remember(allItems, filter) {
        when (filter) {
            DownloadFilter.Active -> allItems.filter {
                it.isActive || it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PAUSED
            }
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
                        "${formatBytes(summary.totalSpeedBps)}/s"
                    summary.activeCount > 0 -> "${summary.activeCount} active"
                    summary.queuedCount > 0 -> "${summary.queuedCount} queued"
                    else -> "Cronos Downloads"
                },
                onBack = onBack,
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                        if (filter == DownloadFilter.Completed && filtered.isNotEmpty()) {
                            HeaderIconButton(
                                icon = Icons.Rounded.DeleteSweep,
                                contentDescription = "Clear completed",
                                tint = TextSecondary,
                                onClick = { DownloadManager.clearCompleted() },
                            )
                        }
                        if (filter == DownloadFilter.Failed && filtered.isNotEmpty()) {
                            HeaderIconButton(
                                icon = Icons.Rounded.Refresh,
                                contentDescription = "Retry all failed",
                                tint = Warning,
                                onClick = {
                                    filtered.filter { it.status == DownloadStatus.FAILED }
                                        .forEach { DownloadManager.retry(it.id) }
                                    filter = DownloadFilter.Active
                                },
                            )
                            HeaderIconButton(
                                icon = Icons.Rounded.DeleteSweep,
                                contentDescription = "Clear failed",
                                tint = TextSecondary,
                                onClick = {
                                    filtered.forEach { DownloadManager.cancel(it.id, deletePartial = true) }
                                },
                            )
                        }
                        HeaderIconButton(
                            icon = Icons.Rounded.FolderOpen,
                            contentDescription = "Browse Downloads folder",
                            tint = CronosCyan,
                            onClick = onOpenDownloadsFolder,
                        )
                        HeaderIconButton(
                            icon = Icons.Rounded.Settings,
                            contentDescription = "Download settings",
                            tint = TextSecondary,
                            onClick = { showSettingsSheet = true },
                        )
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
                        DownloadFilter.Active -> summary.activeCount + summary.queuedCount + summary.pausedCount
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
                                DownloadFilter.Completed -> "No completed downloads"
                                DownloadFilter.Failed -> "No failed downloads"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "Tap + to add a link or download directly from your browser",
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
                            onOpenDetails = { detailsTarget = item },
                            onUpdateLink = { updateLinkTarget = item },
                            onRequestRemove = { needsConfirm ->
                                if (needsConfirm) {
                                    cancelTarget = item
                                } else {
                                    DownloadManager.cancel(item.id, deletePartial = item.status != DownloadStatus.COMPLETED)
                                }
                            },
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

    if (showSettingsSheet) {
        DownloadSettingsSheet(onDismiss = { showSettingsSheet = false })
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

    val details = detailsTarget
    if (details != null) {
        DownloadDetailsSheet(
            item = details,
            onDismiss = { detailsTarget = null },
            onUpdateLink = {
                detailsTarget = null
                updateLinkTarget = details
            },
        )
    }

    val toCancel = cancelTarget
    if (toCancel != null) {
        ConfirmCancelDownloadSheet(
            item = toCancel,
            onDismiss = { cancelTarget = null },
            onConfirmDelete = {
                DownloadManager.cancel(toCancel.id, deletePartial = true)
                cancelTarget = null
            },
        )
    }
}

@Composable
private fun DownloadCardLeaf(
    item: DownloadItem,
    onOpenCompleted: () -> Unit,
    onOpenDetails: () -> Unit,
    onUpdateLink: () -> Unit,
    onRequestRemove: (needsConfirm: Boolean) -> Unit,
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
        Modifier.fillMaxWidth().bounceClick(onClick = onOpenDetails)
    }

    val pct = if (total > 0L) (frac * 100f).toInt().coerceIn(0, 100) else null

    GlassCard(modifier = cardMod) {
        // Row 1: Full-width filename + clean action buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = item.fileName,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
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
                    val needsConfirm = item.status != DownloadStatus.COMPLETED &&
                        (item.isActive || downloaded > 0L)
                    onRequestRemove(needsConfirm)
                }
            }
        }

        // Row 2: Progress bar (for non-completed items)
        if (item.status != DownloadStatus.COMPLETED) {
            Spacer(Modifier.height(10.dp))
            if (total > 0L) {
                LinearProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                    color = accent,
                    trackColor = glassTrackColor(0.12f),
                )
            } else if (item.isActive) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(4.dp)),
                    color = accent,
                    trackColor = glassTrackColor(0.12f),
                )
            }
        }

        // Row 3: Dedicated breathable stats row (zero truncation on speed or ETA)
        Spacer(Modifier.height(8.dp))
        if (item.status == DownloadStatus.FAILED) {
            Text(
                text = item.errorMessage ?: "Download failed — tap Retry",
                style = MaterialTheme.typography.labelSmall,
                color = Danger,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            val leftMeta = when (item.status) {
                DownloadStatus.QUEUED -> "Queued"
                DownloadStatus.FINALIZING -> "Saving file…"
                DownloadStatus.COMPLETED -> if (total > 0L) formatBytes(total) else formatBytes(downloaded)
                else -> buildString {
                    if (item.status == DownloadStatus.PAUSED) append("Paused · ")
                    append(formatBytes(downloaded))
                    if (total > 0L) append(" / ${formatBytes(total)}")
                    if (pct != null && item.status != DownloadStatus.PAUSED) append(" · $pct%")
                }
            }
            val rightMeta = when {
                item.status == DownloadStatus.COMPLETED -> "Done"
                item.isActive && speedBps > 0L -> buildString {
                    append("${formatBytes(speedBps)}/s")
                    if (etaSec != null && etaSec > 0L) append(" · ${formatDuration(etaSec)}")
                }
                item.isActive -> "Connecting…"
                else -> ""
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = leftMeta,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (rightMeta.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = rightMeta,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.status == DownloadStatus.COMPLETED) Success else CronosCyan,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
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
    val settings = DownloadSettings.state.value
    val initialClipUrl = remember {
        DownloadFilenameResolver.extractValidUrlFromText(clipboard.getText()?.text).orEmpty()
    }
    var url by remember { mutableStateOf(initialClipUrl) }
    var fileName by remember { mutableStateOf("") }
    var destinationDir by remember {
        mutableStateOf(settings.defaultFolder.takeIf { it.isNotBlank() } ?: DownloadManager.defaultDownloadDir())
    }
    var errorText by remember { mutableStateOf<String?>(null) }
    var probeResult by remember { mutableStateOf<ProbeResult?>(null) }
    var freeBytes by remember(destinationDir) { mutableStateOf<Long?>(null) }
    var conflictItem by remember { mutableStateOf<DownloadItem?>(null) }

    LaunchedEffect(destinationDir) {
        freeBytes = withContext(Dispatchers.IO) {
            val dir = if (SafStorage.isSaf(destinationDir)) context.filesDir else File(destinationDir)
            runCatching { StatFs(dir.absolutePath).availableBytes }.getOrNull()
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            destinationDir = uri.toString()
            DownloadSettings.rememberFolder(destinationDir)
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
        DownloadSettings.rememberFolder(destinationDir)
        val spec = DownloadRequestSpec(
            url = trimmed,
            suggestedFileName = chosenName,
            destinationDir = destinationDir,
            mimeType = probeResult?.mimeType,
            wifiOnly = settings.wifiOnly,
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
            val probedSize = probeResult?.totalBytes?.takeIf { it > 0L }
            val safetyHeadroom = 32L * 1024L * 1024L
            val wontFit = probedSize != null && freeBytes != null && freeBytes!! < (probedSize + safetyHeadroom)
            val fitsCleanly = probedSize != null && freeBytes != null && !wontFit
            val typeLabel = resolveFileTypeLabel(
                fileName.ifBlank { DownloadFilenameResolver.resolve(url.trim(), probeResult?.contentDisposition, probeResult?.mimeType) },
                probeResult?.mimeType,
            )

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
                when {
                    wontFit -> StatusPill("Won't fit", Danger)
                    fitsCleanly -> StatusPill("$typeLabel · ${formatBytes(probedSize!!)}", Success)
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
                                url = DownloadFilenameResolver.extractValidUrlFromText(pasted) ?: pasted.orEmpty()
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
                label = { Text("File name (optional)") },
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
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryButton(text = "Cancel", modifier = Modifier.weight(1f), onClick = onDismiss)
                if (wontFit) {
                    SecondaryButton(
                        text = "Not enough space",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            Toast.makeText(context, "Free up space or choose another folder", Toast.LENGTH_SHORT).show()
                        },
                    )
                } else {
                    PrimaryButton(text = "Download", modifier = Modifier.weight(1f), onClick = { trySubmit() })
                }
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

/**
 * Clean 6-setting Download Settings sheet (with collapsed Advanced Diagnostics).
 */
@Composable
private fun DownloadSettingsSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val settings by DownloadSettings.state.collectAsState()
    var showAdvanced by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            DownloadSettings.rememberFolder(uri.toString())
        }
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Download Settings",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )

            // 1. Maximum simultaneous downloads
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Simultaneous downloads", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 2, 3, 5).forEach { count ->
                        val active = settings.maxSimultaneousDownloads == count
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) CronosBlue.copy(alpha = 0.25f) else glassTrackColor(0.08f))
                                .border(0.8.dp, if (active) CronosCyan else glassHairlineColor(0.10f), RoundedCornerShape(10.dp))
                                .bounceClick { DownloadSettings.update { it.copy(maxSimultaneousDownloads = count) } }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text("$count", style = MaterialTheme.typography.labelMedium, color = if (active) TextPrimary else TextSecondary)
                        }
                    }
                }
            }

            // 2. Download location
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Download location", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Text(
                        text = SafStorage.locationLabel(
                            context,
                            settings.defaultFolder.ifBlank { DownloadManager.defaultDownloadDir() },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                SecondaryButton(text = "Change", onClick = { folderPicker.launch(null) })
            }

            // 3. Wi-Fi only
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Wi-Fi only", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Switch(
                    checked = settings.wifiOnly,
                    onCheckedChange = { v -> DownloadSettings.update { it.copy(wifiOnly = v) } },
                )
            }

            // 4. Automatic retry & resume
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Auto retry & resume", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Switch(
                    checked = settings.autoRetryAndResume,
                    onCheckedChange = { v -> DownloadSettings.update { it.copy(autoRetryAndResume = v) } },
                )
            }

            // 5. Download notifications
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Download notifications", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Switch(
                    checked = settings.notificationsEnabled,
                    onCheckedChange = { v -> DownloadSettings.update { it.copy(notificationsEnabled = v) } },
                )
            }

            // 6. Download speed limit
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Speed limit", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val presets = listOf(
                        0L to "Unlimited",
                        2L * 1024L * 1024L to "2 MB/s",
                        5L * 1024L * 1024L to "5 MB/s",
                        15L * 1024L * 1024L to "15 MB/s",
                    )
                    presets.forEach { (bps, label) ->
                        val active = settings.speedLimitBps == bps
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) CronosBlue.copy(alpha = 0.25f) else glassTrackColor(0.08f))
                                .border(0.8.dp, if (active) CronosCyan else glassHairlineColor(0.10f), RoundedCornerShape(10.dp))
                                .bounceClick { DownloadSettings.update { it.copy(speedLimitBps = bps) } }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) TextPrimary else TextSecondary)
                        }
                    }
                }
            }

            // Optional hidden Advanced Diagnostics section
            Text(
                text = if (showAdvanced) "Hide advanced" else "Advanced",
                style = MaterialTheme.typography.labelMedium,
                color = CronosCyan,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .bounceClick { showAdvanced = !showAdvanced }
                    .padding(vertical = 4.dp),
            )
            if (showAdvanced) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Benchmark transport", style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    Text("Auto uses independent HTTP/1.1 sockets for ranges; HTTP/2 forces multiplexed streams", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val modes = listOf(
                            TransportMode.AUTO_OKHTTP to "Auto",
                            TransportMode.OKHTTP_HTTP2 to "HTTP/2",
                        )
                        modes.forEach { (mode, label) ->
                            val active = settings.transportMode == mode
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) CronosBlue.copy(alpha = 0.25f) else glassTrackColor(0.08f))
                                    .border(0.8.dp, if (active) CronosCyan else glassHairlineColor(0.10f), RoundedCornerShape(10.dp))
                                    .bounceClick { DownloadSettings.update { it.copy(transportMode = mode) } }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(label, style = MaterialTheme.typography.labelSmall, color = if (active) TextPrimary else TextSecondary)
                            }
                        }
                    }
                }
            }

            PrimaryButton(text = "Done", modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
        }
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

@Composable
private fun DownloadDetailsSheet(
    item: DownloadItem,
    onDismiss: () -> Unit,
    onUpdateLink: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val typeLabel = resolveFileTypeLabel(item.fileName, item.mimeType)
    val sizeText = if (item.totalBytes > 0L) {
        "${formatBytes(item.downloadedBytes)} / ${formatBytes(item.totalBytes)}"
    } else {
        formatBytes(item.downloadedBytes)
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Download Details",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                StatusPill(typeLabel, CronosCyan)
            }

            Text(
                text = item.fileName,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
            )

            Text(
                text = "Size: $sizeText",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )

            Text(
                text = "Folder: ${SafStorage.locationLabel(context, item.destinationDir)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            val metricsSnap = remember(item.id, item.updatedAtMs) {
                DownloadManager.metricsSnapshotFor(item.id)
            }
            if (metricsSnap != null && (metricsSnap.sustainedBps > 0L || metricsSnap.ttfbMs > 0L)) {
                Text(
                    text = "Engine: ${metricsSnap.compactSummary()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (!item.errorMessage.isNullOrBlank() && item.status == DownloadStatus.FAILED) {
                Text(
                    text = item.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = Danger,
                )
            }

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = item.url,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(glassTrackColor(0.10f))
                            .bounceClick {
                                clipboard.setText(AnnotatedString(item.url))
                                Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.ContentCopy,
                            contentDescription = "Copy link",
                            tint = CronosCyan,
                            modifier = Modifier.size(17.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryButton(
                    text = "Update link",
                    modifier = Modifier.weight(1f),
                    onClick = onUpdateLink,
                )
                PrimaryButton(
                    text = "Close",
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun ConfirmCancelDownloadSheet(
    item: DownloadItem,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    CronosBottomSheet(onDismissRequest = onDismiss, glow = Danger) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Cancel download?",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = item.fileName,
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "This will stop the download and delete its partial file.",
                style = MaterialTheme.typography.bodySmall,
                color = Danger,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryButton(text = "Keep", modifier = Modifier.weight(1f), onClick = onDismiss)
                PrimaryButton(text = "Delete", modifier = Modifier.weight(1f), onClick = onConfirmDelete)
            }
        }
    }
}
