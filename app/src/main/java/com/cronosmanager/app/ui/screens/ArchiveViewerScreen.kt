package com.cronosmanager.app.ui.screens

import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.ContentCopy
import com.cronosmanager.app.ui.components.cronosExpandExit
import com.cronosmanager.app.ui.components.cronosExpandEnter
import com.cronosmanager.app.ui.components.CronosMotion
import com.cronosmanager.app.ui.components.glassTrackColor
import androidx.compose.material.icons.rounded.SwapHoriz
import com.cronosmanager.app.data.ArchiveFormat
import com.cronosmanager.app.util.FileOpener
import com.cronosmanager.app.ui.components.GlassChip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckBox
import androidx.activity.compose.BackHandler
import android.view.WindowManager
import android.graphics.drawable.ColorDrawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Dialog
import com.cronosmanager.app.data.EntryData
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.service.etaText
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.background.LiquidBackground
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.staggeredEntrance
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.prettyFormat
import com.cronosmanager.app.util.isArchive
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.viewmodel.CronosViewModel
import com.cronosmanager.app.ui.components.bounceClick
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import java.io.File

private const val ARCHIVE_MAX_SHOWN = 300

private fun archiveNameOf(path: String): String = path.substringAfterLast('/').ifEmpty { path }

@Composable
fun ArchiveViewerScreen(
    viewModel: CronosViewModel,
    path: String,
    onBack: () -> Unit,
    onChooseFolder: () -> Unit,
    onDone: () -> Unit,
    asPopup: Boolean = false,
    onFullscreen: (() -> Unit)? = null,
) {
    val extraction by viewModel.extraction.collectAsState()
    val detailsState by viewModel.details.collectAsState()
    val activeCheck = viewModel.currentCheck?.takeIf { it.archive == path }
    val options = viewModel.options
    var expanded by remember(path) { mutableStateOf(false) }
    var query by remember(path) { mutableStateOf("") }
    var started by remember(path) { mutableStateOf(viewModel.extraction.value.let { (it.running || it.paused) && (it.archive == path || it.archive.isBlank()) }) }
    var showConflictDialog by remember(path) { mutableStateOf(false) }
    var extracted by remember(path) { mutableStateOf<Set<String>>(emptySet()) }
    val context = LocalContext.current
    var latestExtracted by remember(path) { mutableStateOf<String?>(null) }
    var previewingEntry by remember(path) { mutableStateOf<String?>(null) }
    var previewMessage by remember(path) { mutableStateOf<String?>(null) }
    var selectingEntries by remember(path) { mutableStateOf(false) }
    var selectedEntries by remember(path) { mutableStateOf<Set<String>>(emptySet()) }

    fun previewEntry(entryPath: String) {
        if (previewingEntry != null || extraction.running) return
        previewingEntry = entryPath
        previewMessage = null
        viewModel.extractEntryToCache(path, entryPath) { res ->
            previewingEntry = null
            res.onSuccess { file ->
                val opened = FileOpener.open(context, file.absolutePath)
                if (opened.isFailure) {
                    previewMessage = opened.exceptionOrNull()?.message ?: "No app available to open ${file.name}."
                }
            }.onFailure { err ->
                previewMessage = err.message ?: "Could not preview file."
            }
        }
    }

    val listing = detailsState.list?.takeIf { it.archive == path }
    val loadError = if (listing == null) detailsState.error else null
    val entries = listing?.entries.orEmpty()
    val formatStr = listing?.format ?: activeCheck?.format.orEmpty()

    BackHandler(enabled = query.isNotBlank()) {
        query = ""
    }

    LaunchedEffect(path) {
        if (viewModel.currentCheck?.archive != path) {
            viewModel.checkArchive(path)
        }
    }

    LaunchedEffect(viewModel.lastCheckFailure, path) {
        val failed = viewModel.lastCheckFailure ?: return@LaunchedEffect
        if (failed.first == path) {
            viewModel.clearCheckFailure()
            onBack()
        }
    }

    LaunchedEffect(activeCheck?.archive, activeCheck?.encrypted) {
        if (activeCheck != null && listing == null && !detailsState.loading) {
            viewModel.openDetails()
        }
    }

    LaunchedEffect(extraction.currentFile) {
        val file = extraction.currentFile
        if (started && file != null) {
            latestExtracted = file
            if (file !in extracted) extracted = extracted + file
        }
    }

    LaunchedEffect(extraction.success) {
        if (started && extraction.success) {
            extracted = entries.mapTo(HashSet(entries.size)) { it.path }
        }
    }

    LaunchedEffect(extraction.running) {
        if (started && extraction.running) expanded = true
    }

    LaunchedEffect(extraction.errorCode) {
        if (started && !extraction.running && extraction.errorCode == "EXISTS") {
            showConflictDialog = true
        }
    }

    val running = started && extraction.running
    val paused = started && extraction.paused && !extraction.running
    val finished = started && extraction.success && !extraction.running
    val failure = if (started && !extraction.running && !extraction.success) extraction.errorMessage else null
    val blockedInPlace = activeCheck?.inPlaceRefusal != null && !options.keepArchive
    val canEnableKeep = blockedInPlace && activeCheck?.resuming != true && !viewModel.isChecking && !viewModel.isRefreshingPlan && !running
    val canSuggestShrink = options.keepArchive && activeCheck != null && !activeCheck.plan.fits && activeCheck.inPlaceRefusal == null && !activeCheck.resuming && !viewModel.isChecking && !viewModel.isRefreshingPlan && !running
    val canStart = activeCheck != null && activeCheck.plan.fits && !blockedInPlace && !viewModel.isChecking && !viewModel.isRefreshingPlan && !running
    var currentDir by remember(path) { mutableStateOf("") }
    var showFullscreenContents by remember(path) { mutableStateOf(false) }
    val folderNodes = remember(entries, currentDir) {
        buildArchiveFolderNodes(entries, currentDir)
    }
    val searchNodes = remember(entries, query) {
        if (query.isBlank()) {
            emptyList()
        } else {
            entries
                .filter { it.path.contains(query, ignoreCase = true) }
                .sortedWith(compareBy<EntryData>({ it.kind != "dir" }, { it.path.lowercase() }))
                .take(ARCHIVE_MAX_SHOWN)
        }
    }

    fun extractWithMode(mode: String) {
        showConflictDialog = false
        viewModel.updateReplaceMode(mode)
        started = true
        extracted = emptySet()
        latestExtracted = null
        viewModel.startExtraction()
    }

    val rootMod = if (asPopup) {
        Modifier.fillMaxWidth().fillMaxHeight(0.86f)
    } else {
        Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)
    }
    Column(modifier = rootMod) {
        if (asPopup) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Extract Archive",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (onFullscreen != null) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(glassTrackColor(0.08f))
                            .bounceClick(pressedScale = 0.92f, onClick = onFullscreen),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Open full app",
                            tint = TextPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                }
                if (formatStr.isNotBlank()) {
                    StatusPill(text = prettyFormat(formatStr), color = CronosCyan)
                }
            }
        } else {
            ScreenHeader(
                title = "Archive",
                onBack = onBack,
                trailing = {
                    if (formatStr.isNotBlank()) {
                        StatusPill(text = prettyFormat(formatStr), color = CronosCyan)
                    }
                },
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            Spacer(Modifier.height(6.dp))
            Box(Modifier.staggeredEntrance(0)) {
                ArchiveHeroCard(
                    name = listing?.displayName ?: activeCheck?.displayName ?: archiveNameOf(path),
                    format = formatStr,
                    entries = listing?.entryCount ?: activeCheck?.entryCount ?: 0,
                    packed = listing?.archiveSize ?: activeCheck?.archiveSize ?: 0L,
                    unpacked = listing?.totalSize ?: activeCheck?.uncompressedSize ?: 0L,
                )
            }

            loadError?.let { errText ->
                var salvaging by remember(path) { mutableStateOf(false) }
                var salvageNote by remember(path) { mutableStateOf<String?>(null) }
                Spacer(Modifier.height(10.dp))
                Text(text = errText, style = MaterialTheme.typography.bodySmall, color = Warning)
                if (errText.contains("has no record of starting it", ignoreCase = true)) {
                    Spacer(Modifier.height(10.dp))
                    PrimaryButton(
                        text = "Trust & Resume Extraction",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { viewModel.adoptUntrackedAndResume(path) },
                    )
                }
                if (path.lowercase().endsWith(".zip")) {
                    Spacer(Modifier.height(10.dp))
                    SecondaryButton(
                        text = if (salvaging) "Salvaging intact files…" else "Salvage intact files",
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !salvaging,
                    ) {
                        salvaging = true
                        salvageNote = null
                        viewModel.salvageZip(
                            path = path,
                            onDone = { res ->
                                salvaging = false
                                salvageNote = "Recovered ${res.files} file(s) to ${res.output}."
                            },
                            onError = { msg ->
                                salvaging = false
                                salvageNote = msg
                            },
                        )
                    }
                    salvageNote?.let { note ->
                        Spacer(Modifier.height(8.dp))
                        Text(note, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                }
            }

            if (started) {
                Spacer(Modifier.height(12.dp))
                if (failure != null && !running) {
                    val isUntracked = failure.contains("has no record of starting it", ignoreCase = true)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(24.dp, glow = Danger)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (isUntracked) "Previous Extraction Detected" else "Extraction Stopped",
                            style = MaterialTheme.typography.titleSmall,
                            color = Danger,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = failure,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary,
                        )
                        if (isUntracked) {
                            Spacer(Modifier.height(4.dp))
                            PrimaryButton(
                                text = "Trust & Resume Extraction",
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { viewModel.adoptUntrackedAndResume(path) },
                            )
                        }
                    }
                } else {
                    ArchiveProgressCard(
                        status = when {
                            running -> "Extracting · ${etaText(extraction.done, extraction.total, extraction.speed)}"
                            paused -> "Paused"
                            finished -> "Extraction complete"
                            else -> "Ready"
                        },
                        fraction = extraction.fraction,
                        done = extraction.done,
                        total = extraction.total,
                        speed = extraction.speed,
                        latest = latestExtracted ?: extraction.currentFile,
                        count = maxOf(
                            extracted.size,
                            extraction.extractedCount,
                            if (finished && entries.isNotEmpty()) entries.size
                            else if (entries.isNotEmpty() && extraction.fraction > 0f) (entries.size * extraction.fraction).toInt().coerceAtLeast(1)
                            else 0,
                        ),
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Box(Modifier.staggeredEntrance(1)) {
                ArchivePlanCard(
                    plan = activeCheck?.plan,
                    refreshing = viewModel.isRefreshingPlan,
                    inPlaceRefusal = activeCheck?.inPlaceRefusal,
                    error = loadError,
                )
            }

            Box(Modifier.staggeredEntrance(2)) { ArchiveSectionLabel("Extraction Settings") }
            Box(Modifier.staggeredEntrance(2)) {
            val isZipFormat = activeCheck?.format?.lowercase()?.startsWith("zip") == true
            ArchiveUnifiedSettingsCard(
                output = activeCheck?.output.orEmpty(),
                keepArchive = options.keepArchive,
                keepFreeBytes = options.keepFree,
                replaceMode = options.replaceMode,
                enabled = !running && activeCheck != null,
                canChangeOptions = !running && activeCheck != null && activeCheck.resuming != true,
                onChangeFolder = onChooseFolder,
                onKeepArchive = { viewModel.updateOptions(options.copy(keepArchive = it)) },
                onKeepFree = { viewModel.updateOptions(options.copy(keepFree = it)) },
                onReplaceMode = { viewModel.updateReplaceMode(it) },
                skipDamaged = options.skipDamaged,
                onSkipDamaged = { viewModel.updateSkipDamaged(it) },
                showNameEncoding = isZipFormat,
                nameEncoding = options.nameEncoding ?: activeCheck?.detectedEncoding,
                onNameEncoding = { viewModel.updateNameEncoding(it) },
            )
            }

            val fmtLower = activeCheck?.format?.lowercase().orEmpty()
            val canConvertInPlace = !running &&
                !finished &&
                activeCheck != null &&
                !activeCheck.resuming &&
                !activeCheck.orphan &&
                activeCheck.inPlaceRefusal == null &&
                (fmtLower.isNotEmpty() && fmtLower != "dmg" && fmtLower != "iso" && fmtLower != "pkg")
            if (canConvertInPlace) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(20.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = null,
                        tint = CronosCyan,
                        modifier = Modifier.size(19.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Convert in-place",
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Repack directly on low storage",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                    if (!fmtLower.startsWith("zip")) {
                        GlassChip(text = "→ ZIP") {
                            started = true
                            viewModel.convertArchiveInPlace(ArchiveFormat.Zip)
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    if (fmtLower != "rar") {
                        GlassChip(text = "→ RAR5") {
                            started = true
                            viewModel.convertArchiveInPlace(ArchiveFormat.Rar)
                        }
                    }
                }
            }

            Box(Modifier.staggeredEntrance(3)) { ArchiveSectionLabel("Contents") }
            Column(modifier = Modifier.fillMaxWidth().liquidGlass(22.dp).padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().bounceClick(pressedScale = 0.98f) { expanded = !expanded },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val count = listing?.entryCount ?: activeCheck?.entryCount ?: entries.size
                    Text(
                        text = "$count ${if (count == 1) "file or folder" else "files and folders"}",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    if (!running && entries.isNotEmpty() && activeCheck?.resuming != true) {
                        GlassChip(
                            text = if (selectingEntries) "Cancel" else "Select",
                            selected = selectingEntries,
                            onClick = {
                                selectingEntries = !selectingEntries
                                if (!selectingEntries) selectedEntries = emptySet()
                                if (selectingEntries) expanded = true
                            },
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    IconButton(
                        onClick = { showFullscreenContents = true },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInFull,
                            contentDescription = "Fullscreen archive browser",
                            tint = CronosCyan,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    val chevronDeg by animateFloatAsState(
                        targetValue = if (expanded) 180f else 0f,
                        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosMicroSpring() else tween(0),
                        label = "chevronRot",
                    )
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        tint = CronosCyan,
                        modifier = Modifier.graphicsLayer { rotationZ = chevronDeg },
                    )
                }
                AnimatedVisibility(
                    visible = expanded,
                    enter = cronosExpandEnter(),
                    exit = cronosExpandExit(),
                ) {
                    Column {
                        if (previewingEntry != null || previewMessage != null) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = previewingEntry?.let { "Opening ${it.substringAfterLast('/')}…" } ?: previewMessage.orEmpty(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (previewingEntry != null) CronosCyan else Warning,
                            )
                        }
                        if (selectingEntries && selectedEntries.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SecondaryButton(
                                    text = "Copy (${selectedEntries.size})",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val chosen = selectedEntries.toList()
                                        selectingEntries = false
                                        selectedEntries = emptySet()
                                        viewModel.copyEntriesToClipboard(chosen)
                                        previewMessage = "Copied ${chosen.size} item(s) — open any folder in Files and tap Paste."
                                    },
                                )
                                PrimaryButton(
                                    text = "Extract (${selectedEntries.size})",
                                    modifier = Modifier.weight(1f),
                                    onClick = {
                                        val chosen = selectedEntries.toList()
                                        selectingEntries = false
                                        selectedEntries = emptySet()
                                        started = true
                                        viewModel.extractSelectedEntries(chosen)
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Filter by name", color = TextSecondary) },
                            singleLine = true,
                        )
                        Spacer(Modifier.height(10.dp))
                        if (query.isBlank()) {
                            if (currentDir.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(GlassWhite.copy(alpha = 0.06f))
                                        .bounceClick(pressedScale = 0.98f) {
                                            currentDir = currentDir.substringBeforeLast('/', "")
                                        }
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowUpward,
                                        contentDescription = "Up one folder",
                                        tint = CronosCyan,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = ".. Up one folder",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "/$currentDir",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = CronosCyan,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                            }
                            if (folderNodes.size > ARCHIVE_MAX_SHOWN) {
                                Text(
                                    text = "Showing the first $ARCHIVE_MAX_SHOWN of ${folderNodes.size} items in this folder.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Warning,
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                            folderNodes.take(ARCHIVE_MAX_SHOWN).forEach { node ->
                                AnimatedVisibility(
                                    visible = node.fullPath !in extracted,
                                    exit = fadeOut(tween(450)) + shrinkVertically(tween(450)),
                                ) {
                                    Column {
                                        ArchiveTreeRow(
                                            node = node,
                                            selecting = selectingEntries,
                                            selected = node.fullPath in selectedEntries,
                                            onToggleSelect = {
                                                selectedEntries = if (node.fullPath in selectedEntries) {
                                                    selectedEntries - node.fullPath
                                                } else {
                                                    selectedEntries + node.fullPath
                                                }
                                            },
                                            onOpenDir = { currentDir = node.fullPath },
                                            onPreviewFile = { previewEntry(node.fullPath) },
                                        )
                                        Spacer(Modifier.height(6.dp))
                                    }
                                }
                            }
                        } else {
                            if (searchNodes.isEmpty()) {
                                Text(
                                    text = "No matching files or folders.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            } else {
                                searchNodes.forEach { entry ->
                                    AnimatedVisibility(
                                        visible = entry.path !in extracted,
                                        exit = fadeOut(tween(450)) + shrinkVertically(tween(450)),
                                    ) {
                                        Column {
                                            ArchiveEntryLine(entry)
                                            Spacer(Modifier.height(6.dp))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.8.dp)
                .background(glassTrackColor(0.08f)),
        )
        Spacer(Modifier.height(10.dp))
        when {
            finished -> PrimaryButton(
                text = "Open in Files",
                icon = Icons.Rounded.FolderOpen,
                modifier = Modifier.fillMaxWidth(),
                onClick = onDone,
            )
            running -> SecondaryButton(
                text = "Pause",
                modifier = Modifier.fillMaxWidth(),
                onClick = { viewModel.cancelExtraction() },
            )
            paused -> PrimaryButton(
                text = "Resume",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    started = true
                    viewModel.resumeExtraction()
                },
            )
            else -> PrimaryButton(
                text = when {
                    viewModel.isChecking || viewModel.isRefreshingPlan -> "Checking space…"
                    canEnableKeep -> "Enable Keep archive"
                    canSuggestShrink -> "Use Shrink-in-Place"
                    activeCheck != null && !activeCheck.plan.fits -> "Not enough space"
                    blockedInPlace -> "Enable Keep archive first"
                    options.keepArchive -> "Extract & keep archive"
                    else -> "Extract archive"
                },
                icon = Icons.Rounded.Upload,
                modifier = Modifier.fillMaxWidth(),
                enabled = canStart || canEnableKeep || canSuggestShrink,
                onClick = {
                    when {
                        canEnableKeep -> viewModel.updateOptions(options.copy(keepArchive = true))
                        canSuggestShrink -> viewModel.updateOptions(options.copy(keepArchive = false))
                        else -> {
                            started = true
                            extracted = emptySet()
                            latestExtracted = null
                            viewModel.startExtraction()
                        }
                    }
                },
            )
        }
        Spacer(Modifier.height(10.dp))
    }

    if (showFullscreenContents) {
        FullscreenArchiveBrowserDialog(
            archiveName = File(path).name,
            entries = entries,
            currentDir = currentDir,
            onDirChange = { currentDir = it },
            onPreviewFile = { entryPath -> previewEntry(entryPath) },
            onCopySelected = { chosen ->
                showFullscreenContents = false
                viewModel.copyEntriesToClipboard(chosen)
                previewMessage = "Copied ${chosen.size} item(s) — open any folder in Files and tap Paste."
            },
            onExtractSelected = { chosen ->
                showFullscreenContents = false
                started = true
                viewModel.extractSelectedEntries(chosen)
            },
            onDismiss = { showFullscreenContents = false },
        )
    }

    if (showConflictDialog) {
        CronosBottomSheet(onDismissRequest = { showConflictDialog = false }, glow = Warning) {
            Text(
                text = "Same files found",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(
                    text = "Some files from this archive already exist in the destination folder.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(10.dp))
                SafeFolderNotice(
                    text = "Other files in this folder stay 100% safe — nothing unrelated is ever deleted.",
                )
                Spacer(Modifier.height(14.dp))
                ConflictOptionRow(
                    icon = Icons.Rounded.SwapHoriz,
                    title = "Replace same files & add new ones",
                    subtitle = "Updates matching files and puts new files beside them. Nothing else is deleted.",
                    accent = CronosCyan,
                    primary = true,
                    onClick = { extractWithMode("replace") },
                )
                Spacer(Modifier.height(8.dp))
                ConflictOptionRow(
                    icon = Icons.Rounded.SkipNext,
                    title = "Keep old files & add only new ones",
                    subtitle = "Leaves matching files alone and extracts only brand-new files.",
                    accent = TextSecondary,
                    primary = false,
                    onClick = { extractWithMode("skip") },
                )
                Spacer(Modifier.height(8.dp))
                ConflictOptionRow(
                    icon = Icons.Rounded.ContentCopy,
                    title = "Keep both (rename new ones)",
                    subtitle = "Saves renamed copies beside your old files.",
                    accent = TextSecondary,
                    primary = false,
                    onClick = { extractWithMode("both") },
                )
            }
            Spacer(Modifier.height(12.dp))
            SecondaryButton(
                text = "Cancel",
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    showConflictDialog = false
                    viewModel.resetExtraction()
                    started = false
                },
            )
        }
    }
}

private data class ArchiveTreeNode(
    val name: String,
    val fullPath: String,
    val isDir: Boolean,
    val size: Long,
    val itemCount: Int = 0,
    val isNestedArchive: Boolean = false,
)

private fun buildArchiveFolderNodes(
    entries: List<EntryData>,
    currentDir: String,
): List<ArchiveTreeNode> {
    val prefix = if (currentDir.isEmpty()) "" else "$currentDir/"
    val dirCounts = LinkedHashMap<String, Int>()
    val files = LinkedHashMap<String, ArchiveTreeNode>()

    for (entry in entries) {
        val norm = entry.path.replace('\\', '/').trim('/')
        if (norm.isEmpty()) continue
        if (prefix.isNotEmpty() && !norm.startsWith(prefix)) continue
        val rel = if (prefix.isEmpty()) norm else norm.removePrefix(prefix)
        if (rel.isEmpty()) continue
        val slash = rel.indexOf('/')
        if (slash >= 0) {
            val childDir = rel.substring(0, slash)
            dirCounts[childDir] = (dirCounts[childDir] ?: 0) + 1
        } else if (entry.kind == "dir") {
            dirCounts.putIfAbsent(rel, 0)
        } else {
            val fullPath = if (prefix.isEmpty()) rel else "$prefix$rel"
            files[rel] = ArchiveTreeNode(
                name = rel,
                fullPath = fullPath,
                isDir = false,
                size = entry.size,
                isNestedArchive = isArchive(rel),
            )
        }
    }

    val dirs = dirCounts.entries
        .map { (name, count) ->
            ArchiveTreeNode(
                name = name,
                fullPath = if (prefix.isEmpty()) name else "$prefix$name",
                isDir = true,
                size = 0L,
                itemCount = count,
            )
        }
        .sortedBy { it.name.lowercase() }

    val sortedFiles = files.values.sortedBy { it.name.lowercase() }
    return dirs + sortedFiles
}

@Composable
private fun ArchiveTreeRow(
    node: ArchiveTreeNode,
    onOpenDir: () -> Unit,
    selecting: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onPreviewFile: (() -> Unit)? = null,
) {
    val clickAction: (() -> Unit)? = when {
        selecting -> onToggleSelect
        node.isDir -> onOpenDir
        else -> onPreviewFile
    }
    val rowMod = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(if (selected) CronosCyan.copy(alpha = 0.14f) else GlassWhite.copy(alpha = 0.04f))
        .let { base -> if (clickAction != null) base.bounceClick(pressedScale = 0.98f, onClick = clickAction) else base }
        .padding(horizontal = 10.dp, vertical = 9.dp)

    Row(
        modifier = rowMod,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Icon(
                imageVector = if (selected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                contentDescription = if (selected) "Selected" else "Not selected",
                tint = if (selected) CronosCyan else TextSecondary,
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        val (entryIcon, entryTint) = if (node.isDir) {
            Icons.Rounded.Folder to CronosCyan
        } else {
            archiveFileVisual(node.name, node.isNestedArchive)
        }
        Icon(
            imageVector = entryIcon,
            contentDescription = null,
            tint = entryTint,
            modifier = Modifier.size(19.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = node.name,
            style = MaterialTheme.typography.bodyMedium,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = when {
                node.isDir && node.itemCount > 0 -> "${node.itemCount} ${if (node.itemCount == 1) "item" else "items"}"
                node.isDir -> "Folder"
                node.isNestedArchive -> "Archive · ${formatBytes(node.size)}"
                else -> formatBytes(node.size)
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (node.isNestedArchive) Warning else TextSecondary,
        )
        if (node.isDir) {
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(16.dp),
            )
        } else if (!selecting && onPreviewFile != null) {
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.Visibility,
                contentDescription = "Preview file",
                tint = CronosCyan.copy(alpha = 0.72f),
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

private fun archiveFileVisual(name: String, isNestedArchive: Boolean): Pair<ImageVector, Color> {
    if (isNestedArchive) return Icons.Rounded.Archive to Warning
    return when (name.substringAfterLast('.', "").lowercase()) {
        "apk", "xapk", "apks", "apkm" -> Icons.Rounded.Android to Success
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "svg" -> Icons.Rounded.Image to Color(0xFF38BDF8)
        "mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v" -> Icons.Rounded.Movie to Color(0xFFA78BFA)
        "mp3", "flac", "wav", "ogg", "m4a", "aac", "opus" -> Icons.Rounded.MusicNote to Color(0xFFF472B6)
        "pdf" -> Icons.Rounded.PictureAsPdf to Color(0xFFF87171)
        "json", "xml", "kt", "java", "rs", "py", "js", "ts", "html", "css", "ini", "cfg", "yaml", "yml", "sh" ->
            Icons.Rounded.Code to CronosCyan
        else -> Icons.Rounded.Description to Color(0xFF9CC7FF)
    }
}

@Composable
private fun FullscreenArchiveBrowserDialog(
    archiveName: String,
    entries: List<EntryData>,
    currentDir: String,
    onDirChange: (String) -> Unit,
    onPreviewFile: (String) -> Unit = {},
    onCopySelected: (List<String>) -> Unit = {},
    onExtractSelected: (List<String>) -> Unit = {},
    onDismiss: () -> Unit,
) {
    var search by remember { mutableStateOf("") }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    val nodes = remember(entries, currentDir) { buildArchiveFolderNodes(entries, currentDir) }
    val searchMatches = remember(entries, search) {
        if (search.isBlank()) {
            emptyList()
        } else {
            entries
                .filter { it.path.contains(search, ignoreCase = true) }
                .sortedWith(compareBy<EntryData>({ it.kind != "dir" }, { it.path.lowercase() }))
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogView = LocalView.current
        SideEffect {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            if (window != null) {
                window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                window.setDimAmount(0f)
                window.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                )
            }
        }
        Box(Modifier.fillMaxSize()) {
            when {
                AppPrefs.themeMode == ThemeMode.PureMaterial -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                AppPrefs.amoled && !AppPrefs.lightMode -> Box(Modifier.fillMaxSize().background(Color.Black))
                else -> LiquidBackground(animate = false)
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = archiveName,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (currentDir.isEmpty()) "/ · ${nodes.size} items" else "/$currentDir · ${nodes.size} items",
                        style = MaterialTheme.typography.labelSmall,
                        color = CronosCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                GlassChip(
                    text = if (selecting) "Done" else "Select",
                    selected = selecting,
                    onClick = {
                        selecting = !selecting
                        if (!selecting) selected = emptySet()
                    },
                )
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close fullscreen browser",
                        tint = TextPrimary,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search inside archive…", color = TextSecondary) },
                singleLine = true,
            )
            Spacer(Modifier.height(10.dp))
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (search.isBlank()) {
                    if (currentDir.isNotEmpty()) {
                        item(key = "..up..", contentType = "up") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(glassTrackColor(0.06f))
                                    .bounceClick(pressedScale = 0.98f) {
                                        onDirChange(currentDir.substringBeforeLast('/', ""))
                                    }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ArrowUpward,
                                    contentDescription = "Up one folder",
                                    tint = CronosCyan,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = ".. Up one folder",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                    itemsIndexed(nodes, key = { idx, node -> "${node.fullPath}#$idx" }, contentType = { _, _ -> "node" }) { _, node ->
                        ArchiveTreeRow(
                            node = node,
                            selecting = selecting,
                            selected = node.fullPath in selected,
                            onToggleSelect = {
                                selected = if (node.fullPath in selected) selected - node.fullPath else selected + node.fullPath
                            },
                            onOpenDir = { onDirChange(node.fullPath) },
                            onPreviewFile = { onPreviewFile(node.fullPath) },
                        )
                    }
                } else {
                    itemsIndexed(searchMatches, key = { idx, entry -> "${entry.path}#$idx" }, contentType = { _, _ -> "searchMatch" }) { _, entry ->
                        val isDir = entry.kind == "dir"
                        val name = entry.path.substringAfterLast('/').ifEmpty { entry.path }
                        ArchiveTreeRow(
                            node = ArchiveTreeNode(
                                name = entry.path,
                                fullPath = entry.path.trim('/'),
                                isDir = isDir,
                                size = entry.size,
                                isNestedArchive = !isDir && isArchive(name),
                            ),
                            selecting = selecting,
                            selected = entry.path.trim('/') in selected,
                            onToggleSelect = {
                                val p = entry.path.trim('/')
                                selected = if (p in selected) selected - p else selected + p
                            },
                            onOpenDir = {
                                search = ""
                                onDirChange(entry.path.trim('/'))
                            },
                            onPreviewFile = { onPreviewFile(entry.path.trim('/')) },
                        )
                    }
                }
            }
            if (selecting && selected.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton(
                        text = "Copy (${selected.size})",
                        modifier = Modifier.weight(1f),
                        onClick = { onCopySelected(selected.toList()) },
                    )
                    PrimaryButton(
                        text = "Extract (${selected.size})",
                        modifier = Modifier.weight(1f),
                        onClick = { onExtractSelected(selected.toList()) },
                    )
                }
            }
            }
        }
    }
}
