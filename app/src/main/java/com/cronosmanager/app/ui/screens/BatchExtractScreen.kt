package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.CronosSquishSwitch
import kotlinx.coroutines.CancellationException
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.glassMarkerColor
import com.cronosmanager.app.ui.components.glassHairlineColor
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.ArchiveProtection
import com.cronosmanager.app.data.ArchiveRepository
import com.cronosmanager.app.data.BatchExtractor
import com.cronosmanager.app.data.BatchItem
import com.cronosmanager.app.data.BatchStatus
import com.cronosmanager.app.data.CheckConfig
import com.cronosmanager.app.data.CheckData
import com.cronosmanager.app.data.EngineException
import com.cronosmanager.app.ui.components.ArchivePasswordDialog
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.PlanBar
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.cronosDockEnter
import com.cronosmanager.app.ui.components.cronosDockExit
import com.cronosmanager.app.ui.components.staggeredEntrance
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.formatCount
import com.cronosmanager.app.util.prettyFormat
import com.cronosmanager.app.viewmodel.CronosViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.fillMaxHeight
import com.cronosmanager.app.data.DEFAULT_KEEP_FREE

/** Holds the selected archive queue when navigating from Files to BatchExtractScreen. */
object BatchExtractRequest {
    var paths: List<String> = emptyList()
    var passwords: Map<String, String> = emptyMap()
}

private data class BatchItemAudit(
    val path: String,
    val name: String,
    val check: CheckData? = null,
    val locked: Boolean = false,
    val error: String? = null,
)

private data class BatchSpacePlan(
    val free: Long,
    val peakNeeded: Long,
    val keepFree: Long,
    val required: Long,
    val fits: Boolean,
    val freeAfter: Long,
    val readyCount: Int,
    val needsKeepCount: Int,
    val existingConflictCount: Int,
    val lockedCount: Int,
    val errorCount: Int,
    val reclaimsAll: Boolean,
    val keptWholeAny: Boolean,
    val solidBlockAny: Boolean,
)

private fun computeBatchPlan(
    audits: List<BatchItemAudit>,
    keepArchive: Boolean,
    keepFree: Long,
): BatchSpacePlan? {
    val validChecks = audits.mapNotNull { it.check }
    if (validChecks.isEmpty()) return null

    val baseFree = validChecks.first().plan.free
    var cumulativeConsumed = 0L
    var peakNeeded = 0L
    var readyCount = 0
    var needsKeepCount = 0
    var existingConflictCount = 0
    var reclaimsAll = true
    var keptWholeAny = false
    var solidBlockAny = false

    val lockedCount = audits.count { it.locked }
    val errorCount = audits.count { !it.locked && it.error != null }

    for (audit in audits) {
        val check = audit.check ?: continue
        val plan = check.plan
        if (!plan.reclaims) reclaimsAll = false
        if (plan.archiveKeptWhole) keptWholeAny = true
        if (plan.solidBlockBound) solidBlockAny = true

        val blockedInPlace = check.inPlaceRefusal != null && !keepArchive
        if (blockedInPlace) {
            needsKeepCount += 1
            continue
        }
        if (check.existingCount > 0) {
            existingConflictCount += 1
            continue
        }

        readyCount += 1
        val stepPeak = (cumulativeConsumed + plan.needed).coerceAtLeast(0L)
        if (stepPeak > peakNeeded) peakNeeded = stepPeak

        val stepDelta = plan.free - plan.freeAfter
        cumulativeConsumed += stepDelta
    }

    val required = (peakNeeded + keepFree).coerceAtLeast(0L)
    val fits = baseFree >= required
    val freeAfter = (baseFree - cumulativeConsumed).coerceAtLeast(0L)

    return BatchSpacePlan(
        free = baseFree,
        peakNeeded = peakNeeded,
        keepFree = keepFree,
        required = required,
        fits = fits,
        freeAfter = freeAfter,
        readyCount = readyCount,
        needsKeepCount = needsKeepCount,
        existingConflictCount = existingConflictCount,
        lockedCount = lockedCount,
        errorCount = errorCount,
        reclaimsAll = reclaimsAll,
        keptWholeAny = keptWholeAny,
        solidBlockAny = solidBlockAny,
    )
}

@Composable
fun BatchExtractScreen(
    viewModel: CronosViewModel,
    onBack: () -> Unit,
    onDone: () -> Unit,
    asPopup: Boolean = false,
) {
    val repository = remember { ArchiveRepository() }
    val batch by BatchExtractor.state.collectAsState()
    val scope = rememberCoroutineScope()
    val settings = viewModel.settings

    var activePaths by remember {
        val initial = BatchExtractRequest.paths.ifEmpty { batch.items.map { it.path } }
        mutableStateOf(initial)
    }
    var passwords by remember { mutableStateOf(BatchExtractRequest.passwords) }
    var keepArchive by remember { mutableStateOf(settings.keepArchiveByDefault) }
    val keepFree = DEFAULT_KEEP_FREE
    var verifyFirst by remember { mutableStateOf(settings.verifyFirstByDefault) }

    var audits by remember { mutableStateOf<List<BatchItemAudit>>(emptyList()) }
    var fileSizes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var checking by remember { mutableStateOf(false) }
    var checkedCount by remember { mutableStateOf(0) }
    var started by remember {
        val matchingRunning = batch.running || (batch.finished && batch.items.isNotEmpty() && BatchExtractRequest.paths.isEmpty())
        mutableStateOf(matchingRunning)
    }

    var unlockTarget by remember { mutableStateOf<String?>(null) }
    var unlockWrong by remember { mutableStateOf(false) }
    var unlockBusy by remember { mutableStateOf(false) }

    val running = batch.running
    val finished = started && batch.finished && !batch.running

    LaunchedEffect(activePaths, keepArchive, keepFree, passwords, running) {
        if (running || activePaths.isEmpty()) return@LaunchedEffect
        checking = true
        checkedCount = 0
        val out = ArrayList<BatchItemAudit>(activePaths.size)
        for (path in activePaths) {
            if (!isActive) return@LaunchedEffect
            val name = File(path).name.ifBlank { path }
            val result = withContext(Dispatchers.IO) {
                try {
                    val data = repository.check(
                        CheckConfig(
                            archive = path,
                            output = null,
                            keepArchive = keepArchive,
                            keepFree = keepFree,
                            password = passwords[path],
                        ),
                    )
                    BatchItemAudit(path = path, name = data.displayName.ifBlank { name }, check = data)
                } catch (err: EngineException) {
                    if (err.code == "PASSWORD_NEEDED" || err.code == "WRONG_PASSWORD") {
                        BatchItemAudit(path = path, name = name, locked = true, error = "Password required")
                    } else {
                        BatchItemAudit(path = path, name = name, error = err.message)
                    }
                } catch (err: CancellationException) {
                    throw err
                } catch (err: Exception) {
                    BatchItemAudit(path = path, name = name, error = err.message ?: "Could not inspect archive.")
                }
            }
            out.add(result)
            checkedCount = out.size
        }
        audits = out
        checking = false
    }

    val plan = remember(audits, keepArchive, keepFree) {
        computeBatchPlan(audits, keepArchive, keepFree)
    }
    val totalPacked = remember(audits, activePaths, fileSizes) {
        if (audits.isNotEmpty()) {
            audits.sumOf { it.check?.archiveSize ?: (fileSizes[it.path] ?: 0L) }
        } else {
            activePaths.sumOf { fileSizes[it] ?: 0L }
        }
    }
    val totalUnpacked = remember(audits) {
        audits.sumOf { it.check?.uncompressedSize ?: 0L }
    }
    val totalEntries = remember(audits) {
        audits.sumOf { it.check?.entryCount ?: 0 }
    }
    val formatsLabel = remember(audits) {
        val fmts = audits.mapNotNull { it.check?.format?.takeIf { f -> f.isNotBlank() }?.let(::prettyFormat) }.distinct()
        if (fmts.isEmpty()) "Cronos Engine" else fmts.take(4).joinToString(" · ")
    }
    val batchItemByPath = remember(batch.items) {
        batch.items.associateBy { it.path }
    }

    val blockedReason = when {
        activePaths.isEmpty() -> "No archives in queue."
        checking -> null
        plan == null -> "Unlock or fix at least one archive to check space."
        plan.readyCount == 0 && plan.needsKeepCount > 0 && !keepArchive ->
            "Enable \"Keep the archives\" to extract these archives."
        plan.readyCount == 0 && plan.existingConflictCount > 0 ->
            "Destination folders already exist. Extract individually to replace or skip."
        plan.readyCount == 0 -> "No archives are ready to extract."
        !plan.fits -> "Not enough free space — disable Keep archives or remove an item."
        else -> null
    }
    val canFlipKeepOn = !running && !checking && !finished && plan != null && plan.readyCount == 0 && plan.needsKeepCount > 0 && !keepArchive
    val canFlipShrink = !running && !checking && !finished && plan != null && !plan.fits && keepArchive
    val canStart = !running && !checking && plan != null && plan.fits && plan.readyCount > 0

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
                    text = "Batch Extract",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    text = "${activePaths.size} ${if (activePaths.size == 1) "archive" else "archives"}",
                    color = CronosCyan,
                )
            }
        } else {
            ScreenHeader(
                title = "Batch Extract",
                onBack = onBack,
                trailing = {
                    StatusPill(
                        text = "${activePaths.size} ${if (activePaths.size == 1) "archive" else "archives"}",
                        color = CronosCyan,
                    )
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
                BatchHeroCard(
                    count = activePaths.size,
                    formats = formatsLabel,
                    packed = totalPacked,
                    unpacked = totalUnpacked,
                    entries = totalEntries,
                )
            }

            AnimatedVisibility(
                visible = started || running || finished,
                enter = cronosDockEnter(),
                exit = cronosDockExit(),
            ) {
                Column {
                    Spacer(Modifier.height(12.dp))
                    BatchLiveProgressCard(items = batch.items, running = running)
                }
            }

            Spacer(Modifier.height(12.dp))
            Box(Modifier.staggeredEntrance(1)) {
                BatchSpacePlanCard(
                    plan = plan,
                    checking = checking,
                    checkedCount = checkedCount,
                    totalCount = activePaths.size,
                    keepArchive = keepArchive,
                )
            }

            Box(Modifier.staggeredEntrance(2)) { ArchiveSectionLabel("Extraction Settings") }
            Box(Modifier.staggeredEntrance(2)) {
                BatchSettingsCard(
                    keepArchive = keepArchive,
                    keepFreeBytes = keepFree,
                    verifyFirst = verifyFirst,
                    enabled = !running,
                    onKeepArchive = { keepArchive = it },
                    onKeepFree = { },
                    onVerifyFirst = { verifyFirst = it },
                )
            }

            Box(Modifier.staggeredEntrance(3)) {
                ArchiveSectionLabel("Queued Archives (${activePaths.size})")
            }
            Box(Modifier.staggeredEntrance(3)) {
                Column(
                    modifier = Modifier.fillMaxWidth().liquidGlass(24.dp).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (activePaths.isEmpty()) {
                        Text(
                            text = "No archives selected.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            modifier = Modifier.padding(8.dp),
                        )
                    } else {
                        val auditMap = audits.associateBy { it.path }
                        activePaths.forEach { path ->
                            val audit = auditMap[path]
                            val liveItem = if (started || running || finished) batchItemByPath[path] else null
                            BatchQueueRow(
                                path = path,
                                fallbackSize = fileSizes[path] ?: 0L,
                                audit = audit,
                                liveItem = liveItem,
                                keepArchive = keepArchive,
                                canEdit = !running && !finished,
                                onUnlock = {
                                    unlockTarget = path
                                    unlockWrong = false
                                },
                                onRemove = {
                                    activePaths = activePaths.filterNot { it == path }
                                    BatchExtractRequest.paths = activePaths
                                },
                            )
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

        if (!running && !finished && blockedReason != null) {
            Text(
                text = blockedReason,
                style = MaterialTheme.typography.bodySmall,
                color = if (plan != null && !plan.fits) Danger else Warning,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        when {
            running -> SecondaryButton(
                text = "Stop batch",
                modifier = Modifier.fillMaxWidth(),
                onClick = { BatchExtractor.stop() },
            )
            finished -> {
                val retryablePaths = remember(batch.items) {
                    batch.items
                        .filter {
                            it.status == BatchStatus.Failed ||
                                it.status == BatchStatus.Paused ||
                                it.status == BatchStatus.Skipped
                        }
                        .map { it.path }
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (retryablePaths.isNotEmpty()) {
                        SecondaryButton(
                            text = "Retry unfinished (${retryablePaths.size})",
                            icon = Icons.Rounded.Refresh,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                BatchExtractor.clear()
                                activePaths = retryablePaths
                                BatchExtractRequest.paths = retryablePaths
                                BatchExtractRequest.passwords = passwords
                                started = true
                                BatchExtractor.start(
                                    paths = retryablePaths,
                                    keepArchive = keepArchive,
                                    keepFree = keepFree,
                                    verifyFirst = verifyFirst,
                                    passwords = passwords,
                                )
                            },
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SecondaryButton(
                            text = "Clear",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                BatchExtractor.clear()
                                BatchExtractRequest.paths = emptyList()
                                BatchExtractRequest.passwords = emptyMap()
                                onBack()
                            },
                        )
                        PrimaryButton(
                            text = "Open in Files",
                            icon = Icons.Rounded.FolderOpen,
                            modifier = Modifier.weight(1.3f),
                            onClick = {
                                BatchExtractor.clear()
                                BatchExtractRequest.paths = emptyList()
                                BatchExtractRequest.passwords = emptyMap()
                                onDone()
                            },
                        )
                    }
                }
            }
            else -> PrimaryButton(
                text = when {
                    checking -> "Checking space ($checkedCount/${activePaths.size})…"
                    canFlipKeepOn -> "Enable Keep archive (${plan?.needsKeepCount ?: 0})"
                    canFlipShrink -> "Use Shrink-in-Place"
                    plan != null && !plan.fits -> "Not enough space"
                    plan != null && plan.readyCount > 0 ->
                        if (keepArchive) "Extract & keep ${plan.readyCount} archives"
                        else "Extract ${plan.readyCount} archives"
                    else -> "Extract archives"
                },
                icon = Icons.Rounded.Upload,
                modifier = Modifier.fillMaxWidth(),
                enabled = canStart || canFlipKeepOn || canFlipShrink,
                onClick = {
                    when {
                        canFlipKeepOn -> keepArchive = true
                        canFlipShrink -> keepArchive = false
                        else -> {
                            if (!batch.running && batch.items.isNotEmpty()) {
                                BatchExtractor.clear()
                            }
                            BatchExtractRequest.paths = activePaths
                            BatchExtractRequest.passwords = passwords
                            started = true
                            BatchExtractor.start(
                                paths = activePaths,
                                keepArchive = keepArchive,
                                keepFree = keepFree,
                                verifyFirst = verifyFirst,
                                passwords = passwords,
                            )
                        }
                    }
                },
            )
        }
        Spacer(Modifier.height(10.dp))
    }

    unlockTarget?.let { lockedPath ->
        ArchivePasswordDialog(
            archiveName = File(lockedPath).name,
            wrong = unlockWrong,
            busy = unlockBusy,
            onCancel = {
                unlockTarget = null
                unlockWrong = false
            },
            onUnlock = { attempt ->
                unlockBusy = true
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { ArchiveProtection.unlocks(lockedPath, attempt) }
                    unlockBusy = false
                    if (ok) {
                        passwords = passwords + (lockedPath to attempt)
                        BatchExtractRequest.passwords = passwords
                        unlockTarget = null
                        unlockWrong = false
                    } else {
                        unlockWrong = true
                    }
                }
            },
        )
    }
}

@Composable
private fun BatchHeroCard(
    count: Int,
    formats: String,
    packed: Long,
    unpacked: Long,
    entries: Int,
) {
    Column(modifier = Modifier.fillMaxWidth().liquidGlass(24.dp, glow = CronosCyan).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.linearGradient(listOf(CronosBlue.copy(alpha = 0.32f), CronosCyan.copy(alpha = 0.16f))))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.30f), RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Archive, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(23.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$count ${if (count == 1) "archive" else "archives"} queued",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "$formats · Cronos in-place engine",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ArchiveStatBox("Packed", formatBytes(packed), Modifier.weight(1f))
            ArchiveStatBox("Unpacked", if (unpacked > 0L) formatBytes(unpacked) else "…", Modifier.weight(1f), highlight = true)
            ArchiveStatBox("Files", if (entries > 0) formatCount(entries) else "…", Modifier.weight(0.75f))
        }
    }
}

@Composable
private fun BatchLiveProgressCard(
    items: List<BatchItem>,
    running: Boolean,
) {
    val total = items.size.coerceAtLeast(1)
    val doneCount = items.count { it.status != BatchStatus.Waiting && it.status != BatchStatus.Working }
    val working = items.firstOrNull { it.status == BatchStatus.Working }
    val okCount = items.count { it.status == BatchStatus.Done }
    val skipCount = items.count { it.status == BatchStatus.Skipped || it.status == BatchStatus.Paused }
    val failCount = items.count { it.status == BatchStatus.Failed }
    val fraction = (doneCount.toFloat() / total.toFloat()).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = fraction,
        animationSpec = if (MotionPrefs.enabled) tween(220) else tween(0),
        label = "batchProgress",
    )

    Column(modifier = Modifier.fillMaxWidth().liquidGlass(24.dp, glow = CronosCyan).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (running) "Extracting $doneCount of ${items.size}…" else "Batch complete",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${(fraction * 100).toInt()}%",
                style = MaterialTheme.typography.labelLarge,
                color = if (running) CronosCyan else Success,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(50))
                .background(glassTrackColor(0.08f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedFraction)
                    .height(8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = working?.let { "Working on ${it.name}" }
                ?: "$okCount done · $skipCount skipped · $failCount failed",
            style = MaterialTheme.typography.labelSmall,
            color = if (working != null) CronosCyan else TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BatchSpacePlanCard(
    plan: BatchSpacePlan?,
    checking: Boolean,
    checkedCount: Int,
    totalCount: Int,
    keepArchive: Boolean,
) {
    val glowColor = when {
        plan == null -> CronosBlue
        plan.fits -> CronosCyan
        else -> Danger
    }
    Column(modifier = Modifier.fillMaxWidth().liquidGlass(24.dp, glow = glowColor).padding(16.dp)) {
        if (plan == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (checking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = CronosCyan,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                }
                Text(
                    text = if (checking) "Checking $checkedCount of $totalCount…" else "Space plan unavailable",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Will it fit?",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (checking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = CronosCyan,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                StatusPill(
                    text = if (plan.fits) "Fits" else "Low space",
                    color = if (plan.fits) Success else Danger,
                )
            }

            Spacer(Modifier.height(12.dp))
            PlanBar(
                free = plan.free,
                needed = plan.peakNeeded,
                keepFree = plan.keepFree,
                fits = plan.fits,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BatchLegendDot(if (plan.fits) CronosCyan else Danger, "Peak ${formatBytes(plan.peakNeeded)}")
                BatchLegendDot(Warning, "Reserve ${formatBytes(plan.keepFree)}")
                BatchLegendDot(glassMarkerColor(0.85f), "Free ${formatBytes(plan.free)}")
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BatchMetricTile(
                    label = "Peak needed",
                    value = formatBytes(plan.peakNeeded),
                    caption = "With reserve: ${formatBytes(plan.required)}",
                    valueColor = TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (plan.fits) {
                    BatchMetricTile(
                        label = "Free after",
                        value = formatBytes(plan.freeAfter),
                        caption = "Free now: ${formatBytes(plan.free)}",
                        valueColor = Success,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    BatchMetricTile(
                        label = "Short by",
                        value = formatBytes((plan.required - plan.free).coerceAtLeast(0L)),
                        caption = "Free now: ${formatBytes(plan.free)}",
                        valueColor = Danger,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            val warningNote = buildList {
                if (plan.needsKeepCount > 0 && !keepArchive) {
                    add("${plan.needsKeepCount} archive(s) cannot shrink in place — turn on Keep archives or they will be skipped.")
                }
                if (plan.existingConflictCount > 0) {
                    add("${plan.existingConflictCount} archive(s) have existing output files and will be skipped to avoid overwriting.")
                }
                if (plan.lockedCount > 0) {
                    add("${plan.lockedCount} locked archive(s) — tap Unlock below or they will be skipped.")
                }
                if (plan.keptWholeAny && !keepArchive) {
                    add("Compressed tar streams stay whole until finished, so standard extraction space is counted.")
                }
            }.firstOrNull()

            if (warningNote != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Warning.copy(alpha = 0.09f))
                        .border(0.8.dp, Warning.copy(alpha = 0.22f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = Warning, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(text = warningNote, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
        }
    }
}

@Composable
private fun BatchLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            fontSize = 10.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun BatchMetricTile(
    label: String,
    value: String,
    caption: String,
    valueColor: Color,
    modifier: Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(text = label.uppercase(), style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontSize = 10.sp, maxLines = 1)
        Spacer(Modifier.height(3.dp))
        Text(text = value, style = MaterialTheme.typography.titleMedium, color = valueColor, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(text = caption, style = MaterialTheme.typography.labelSmall, color = TextSecondary.copy(alpha = 0.8f), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BatchSettingsCard(
    keepArchive: Boolean,
    keepFreeBytes: Long,
    verifyFirst: Boolean,
    enabled: Boolean,
    onKeepArchive: (Boolean) -> Unit,
    onKeepFree: (Long) -> Unit,
    onVerifyFirst: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().liquidGlass(24.dp).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Keep the archives", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (keepArchive) "Originals stay untouched on disk." else "Shrinks each archive in place for minimum free space.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.width(10.dp))
            CronosSquishSwitch(checked = keepArchive, enabled = enabled, onCheckedChange = onKeepArchive)
        }

        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(0.6.dp).background(glassHairlineColor(0.08f)))
        Spacer(Modifier.height(12.dp))

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "Verify before extracting", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "Check archive integrity before modifying anything.",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            Spacer(Modifier.width(10.dp))
            CronosSquishSwitch(checked = verifyFirst, enabled = enabled, onCheckedChange = onVerifyFirst)
        }
    }
}

@Composable
private fun BatchQueueRow(
    path: String,
    fallbackSize: Long,
    audit: BatchItemAudit?,
    liveItem: BatchItem?,
    keepArchive: Boolean,
    canEdit: Boolean,
    onUnlock: () -> Unit,
    onRemove: () -> Unit,
) {
    val name = audit?.name ?: File(path).name.ifBlank { path }
    val check = audit?.check

    val (badgeText, badgeColor) = when {
        liveItem != null -> when (liveItem.status) {
            BatchStatus.Done -> "Done" to Success
            BatchStatus.Working -> "Extracting" to CronosCyan
            BatchStatus.Waiting -> "Queued" to TextSecondary
            BatchStatus.Skipped -> "Skipped" to Warning
            BatchStatus.Paused -> "Paused" to Warning
            BatchStatus.Failed -> "Failed" to Danger
        }
        audit == null -> "Checking…" to TextSecondary
        audit.locked -> "Locked" to Warning
        audit.error != null -> "Error" to Danger
        check != null && check.inPlaceRefusal != null && !keepArchive -> "Needs Keep" to Warning
        check != null && check.existingCount > 0 -> "Exists" to Warning
        else -> "Ready" to Success
    }

    val subtitle = when {
        liveItem != null && liveItem.message.isNotBlank() -> liveItem.message
        audit?.error != null -> audit.error
        check != null -> "${prettyFormat(check.format)} · ${formatBytes(check.archiveSize)} → ${formatBytes(check.uncompressedSize)}"
        else -> if (fallbackSize > 0L) formatBytes(fallbackSize) else "Checking…"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.045f))
            .border(0.6.dp, glassHairlineColor(0.07f), RoundedCornerShape(14.dp))
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(badgeColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (audit?.locked == true) Icons.Rounded.Lock else Icons.Rounded.Archive,
                contentDescription = null,
                tint = badgeColor,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (canEdit && audit?.locked == true) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Warning.copy(alpha = 0.18f))
                    .border(0.8.dp, Warning.copy(alpha = 0.40f), RoundedCornerShape(50))
                    .bounceClick(pressedScale = 0.93f, onClick = onUnlock)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text("Unlock", style = MaterialTheme.typography.labelSmall, color = Warning, fontWeight = FontWeight.Bold)
            }
        } else {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(badgeColor.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Text(badgeText, style = MaterialTheme.typography.labelSmall, color = badgeColor, fontWeight = FontWeight.SemiBold, fontSize = 10.sp)
            }
        }
        if (canEdit) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(glassTrackColor(0.06f))
                    .bounceClick(pressedScale = 0.88f, onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = TextSecondary, modifier = Modifier.size(14.dp))
            }
        }
    }
}
