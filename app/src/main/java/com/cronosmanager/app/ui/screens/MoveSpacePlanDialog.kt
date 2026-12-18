package com.cronosmanager.app.ui.screens

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.ConflictPolicy
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.data.SafTree
import com.cronosmanager.app.data.SettingsStore
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

data class MoveSpacePlanRequest(
    val paths: List<String>,
    val dest: String,
    val destLabel: String,
    val policy: ConflictPolicy,
)

private data class MoveSpaceStats(
    val totalBytes: Long,
    val largestFileBytes: Long,
    val fileCount: Int,
    val freeBytes: Long,
    val reserveBytes: Long,
) {
    val peakWithReserve: Long get() = largestFileBytes + reserveBytes
    val fitsWithReserve: Boolean get() = peakWithReserve <= freeBytes
    val fitsTight: Boolean get() = largestFileBytes <= freeBytes && !fitsWithReserve
    val cannotFit: Boolean get() = largestFileBytes > freeBytes
}

@Composable
fun MoveSpacePlanDialog(
    request: MoveSpacePlanRequest,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    var stats by remember(request) { mutableStateOf<MoveSpaceStats?>(null) }

    LaunchedEffect(request) {
        stats = withContext(Dispatchers.IO) {
            calculateMoveSpaceStats(context, request.paths)
        }
    }

    val current = stats
    val glow = when {
        current == null -> CronosCyan
        current.cannotFit -> Danger
        current.fitsTight -> Warning
        else -> Success
    }

    CronosBottomSheet(onDismissRequest = onCancel, glow = glow) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Space Plan",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            when {
                current == null -> StatusPill("Checking", CronosCyan)
                current.cannotFit -> StatusPill("Not enough space", Danger)
                current.fitsTight -> StatusPill("Tight", Warning)
                else -> StatusPill("Fits", Success)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Move to ${request.destLabel}",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(14.dp))

        if (current == null) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50)),
                color = CronosCyan,
                trackColor = Color.White.copy(alpha = 0.08f),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Calculating peak space needed…",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(14.dp))
            SecondaryButton(
                text = "Cancel",
                modifier = Modifier.fillMaxWidth(),
                onClick = onCancel,
            )
            return@CronosBottomSheet
        }

        // Segmented visual space bar matching Archive Space Plan
        val totalBar = maxOf(current.freeBytes, current.peakWithReserve, 1L).toFloat()
        val peakFrac = (current.largestFileBytes.toFloat() / totalBar).coerceIn(0f, 1f)
        val reserveFrac = (current.reserveBytes.toFloat() / totalBar).coerceIn(0f, (1f - peakFrac).coerceAtLeast(0f))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.09f)),
        ) {
            Row(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                if (peakFrac > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(peakFrac.coerceAtLeast(0.02f))
                            .background(if (current.cannotFit) Danger else CronosCyan),
                    )
                }
                if (reserveFrac > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(reserveFrac.coerceAtLeast(0.02f))
                            .background(Warning),
                    )
                }
                val rem = (1f - peakFrac - reserveFrac).coerceAtLeast(0f)
                if (rem > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(rem),
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpaceLegendDot(if (current.cannotFit) Danger else CronosCyan, "Peak ${formatBytes(current.largestFileBytes)}")
            SpaceLegendDot(Warning, "Reserve ${formatBytes(current.reserveBytes)}")
            SpaceLegendDot(GlassWhite.copy(alpha = 0.65f), "Free ${formatBytes(current.freeBytes)}")
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SpaceStatTile(
                label = "PEAK NEEDED",
                value = formatBytes(current.largestFileBytes),
                sub = "With reserve: ${formatBytes(current.peakWithReserve)}",
                valueColor = if (current.cannotFit) Danger else TextPrimary,
                modifier = Modifier.weight(1f),
            )
            SpaceStatTile(
                label = "FREE AFTER",
                value = formatBytes(current.freeBytes),
                sub = "Moving: ${formatBytes(current.totalBytes)} · ${current.fileCount} ${if (current.fileCount == 1) "file" else "files"}",
                valueColor = if (current.cannotFit) Danger else if (current.fitsTight) Warning else Success,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = when {
                current.cannotFit ->
                    "Largest single file (${formatBytes(current.largestFileBytes)}) exceeds available space (${formatBytes(current.freeBytes)}). Free up space before moving."
                current.fitsTight ->
                    "Fits, but temporarily dips into your safety reserve while moving the largest file."
                else ->
                    "Safe to move. Transfers file-by-file and frees space after each file."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (current.cannotFit) Danger else TextSecondary,
        )

        Spacer(Modifier.height(14.dp))
        PrimaryButton(
            text = when {
                current.cannotFit -> "Not enough space"
                current.fitsTight -> "Move anyway"
                else -> "Start move"
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = !current.cannotFit,
            onClick = onConfirm,
        )
        Spacer(Modifier.height(8.dp))
        SecondaryButton(
            text = "Cancel",
            modifier = Modifier.fillMaxWidth(),
            onClick = onCancel,
        )
    }
}

@Composable
private fun SpaceLegendDot(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SpaceStatTile(
    label: String,
    value: String,
    sub: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .border(0.8.dp, GlassWhite.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = valueColor,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = sub,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private suspend fun calculateMoveSpaceStats(
    context: Context,
    paths: List<String>,
): MoveSpaceStats {
    var totalBytes = 0L
    var largestFile = 0L
    var fileCount = 0

    for (src in paths) {
        if (!kotlinx.coroutines.currentCoroutineContext().isActive) break
        if (SafStorage.isSaf(src)) {
            val (t, m, c) = scanSafStats(context, Uri.parse(src), depth = 0)
            totalBytes += t
            if (m > largestFile) largestFile = m
            fileCount += c
        } else {
            val f = File(src)
            if (f.isFile && !Files.isSymbolicLink(f.toPath())) {
                val len = f.length().coerceAtLeast(0L)
                totalBytes += len
                if (len > largestFile) largestFile = len
                fileCount++
            } else if (f.isDirectory) {
                f.walkTopDown()
                    .onEnter { dir -> !Files.isSymbolicLink(dir.toPath()) }
                    .forEach { child ->
                        if (child.isFile && !Files.isSymbolicLink(child.toPath())) {
                            val len = child.length().coerceAtLeast(0L)
                            totalBytes += len
                            if (len > largestFile) largestFile = len
                            fileCount++
                        }
                    }
            }
        }
    }

    val freeBytes = runCatching {
        StatFs(Environment.getExternalStorageDirectory().absolutePath).availableBytes
    }.getOrDefault(0L)
    val reserveBytes = runCatching { SettingsStore(context).load().keepFreeBytes }
        .getOrDefault(2L * 1024L * 1024L * 1024L)

    return MoveSpaceStats(
        totalBytes = totalBytes,
        largestFileBytes = largestFile,
        fileCount = fileCount,
        freeBytes = freeBytes,
        reserveBytes = reserveBytes,
    )
}

private fun scanSafStats(context: Context, docUri: Uri, depth: Int): Triple<Long, Long, Int> {
    if (depth > 32) return Triple(0L, 0L, 0)
    val cursor = runCatching {
        context.contentResolver.query(
            docUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            ),
            null,
            null,
            null,
        )
    }.getOrNull() ?: return Triple(0L, 0L, 0)

    val (isDir, size) = cursor.use { c ->
        if (!c.moveToFirst()) return Triple(0L, 0L, 0)
        val dir = c.getString(0) == DocumentsContract.Document.MIME_TYPE_DIR
        val bytes = if (c.isNull(1)) 0L else c.getLong(1).coerceAtLeast(0L)
        dir to bytes
    }
    if (!isDir) return Triple(size, size, 1)

    val treeUri = SafTree.treeUriOf(docUri) ?: return Triple(0L, 0L, 0)
    val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull()
        ?: runCatching { DocumentsContract.getTreeDocumentId(docUri) }.getOrNull()
        ?: return Triple(0L, 0L, 0)

    val children = SafTree.list(context, treeUri, docId).getOrNull().orEmpty()
    var total = 0L
    var maxFile = 0L
    var count = 0
    for (child in children) {
        if (child.directory) {
            val (t, m, c) = scanSafStats(context, Uri.parse(child.path), depth + 1)
            total += t
            if (m > maxFile) maxFile = m
            count += c
        } else {
            val len = child.size.coerceAtLeast(0L)
            total += len
            if (len > maxFile) maxFile = len
            count++
        }
    }
    return Triple(total, maxFile, count)
}
