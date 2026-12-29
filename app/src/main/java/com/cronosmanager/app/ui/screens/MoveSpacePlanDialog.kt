package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.data.FileTransfer
import com.cronosmanager.app.data.PrivilegedFileAccess
import com.cronosmanager.app.ui.components.glassHairlineColor
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.cronosmanager.app.data.DEFAULT_KEEP_FREE
import com.cronosmanager.app.ui.components.glassTrackColor
import android.content.Context
import android.net.Uri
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
import com.cronosmanager.app.data.PinnedStorage
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.data.SafTree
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import android.os.Environment

data class MoveSpacePlanRequest(
    val paths: List<String>,
    val dest: String,
    val destLabel: String,
    val policy: ConflictPolicy,
)

internal data class MoveSpaceStats(
    val totalBytes: Long,
    val largestFileBytes: Long,
    val fileCount: Int,
    val freeBytes: Long?,
    val reserveBytes: Long,
    val sameVolume: Boolean,
    val stagesFullCopy: Boolean = false,
) {
    /**
     * Estimated peak additional free space required to match actual execution:
     * - Same-volume Privileged <-> SAF staging: `cacheDir` holds staged copy while destination copy is written -> `2 * totalBytes`.
     * - Cross-volume Privileged <-> SAF staging: `totalBytes` in `cacheDir` AND `totalBytes` on destination (`freeBytes` = min of both).
     * - Same-volume shrink-in-place (Internal <-> app-hosted SAF): 1 file at a time -> `largestFileBytes`.
     * - Cross-volume (Internal <-> SD/USB/Cloud SAF): destination must hold `totalBytes`.
     */
    val peakNeededBytes: Long
        get() = when {
            stagesFullCopy && sameVolume -> FileTransfer.saturatingAdd(totalBytes, totalBytes)
            stagesFullCopy -> totalBytes
            sameVolume -> largestFileBytes
            else -> totalBytes
        }

    val freeAfterBytes: Long?
        get() = freeBytes?.let { free ->
            if (sameVolume) free else (free - totalBytes).coerceAtLeast(0L)
        }

    val peakWithReserve: Long
        get() = if (Long.MAX_VALUE - peakNeededBytes < reserveBytes) {
            Long.MAX_VALUE
        } else {
            peakNeededBytes + reserveBytes
        }

    val fitsWithReserve: Boolean get() = freeBytes?.let { peakWithReserve <= it } == true
    val fitsTight: Boolean get() = freeBytes?.let { peakNeededBytes <= it && !fitsWithReserve } == true
    val cannotFit: Boolean get() = freeBytes?.let { peakNeededBytes > it } == true
    val capacityUnknown: Boolean get() = freeBytes == null
}

internal object MoveSpacePlanMath {
    private val REMOTE_AUTHORITY_TOKENS = listOf(
        "mtp", "usb", "smb", "cifs", "ftp", "sftp", "ssh", "webdav", "dav", "cloud",
        "docs.storage", "gdrive", "skydrive", "onedrive", "dropbox", "nextcloud", "owncloud",
        "box.android", "mega", "proton", "pcloud", "terabox", "yandex", "rclone", "s3", "remote", "network",
    )

    fun classifyLocalVolume(canonicalPath: String): String {
        val root = FileTransfer.storageMountRootOf(canonicalPath) ?: return "unknown:$canonicalPath"
        return when {
            root.startsWith("/storage/emulated/") || root == "/data" -> "internal"
            root.startsWith("/storage/") -> "vol:${root.removePrefix("/storage/")}"
            else -> "unknown:$root"
        }
    }

    fun classifySafAuthorityVolume(authority: String, docId: String?): String {
        val authLower = authority.lowercase()
        if (authority == "com.android.externalstorage.documents") {
            val rootVol = docId?.substringBefore(':')?.takeIf { it.isNotBlank() }
            return when {
                rootVol.equals("primary", ignoreCase = true) -> "internal"
                rootVol != null -> "vol:$rootVol"
                else -> "saf:external"
            }
        }
        if (authLower.isBlank() || REMOTE_AUTHORITY_TOKENS.any { it in authLower }) {
            return "saf:${authLower.ifBlank { "unknown" }}"
        }
        // Local app-hosted DocumentsProviders (Winlator, Machlator, Bannerlator, Termux, etc.) reside on internal storage.
        return "internal"
    }
}

@Composable
fun MoveSpacePlanDialog(
    request: MoveSpacePlanRequest,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    var stats by remember(request) { mutableStateOf<MoveSpaceStats?>(null) }
    var calculationError by remember(request) { mutableStateOf<String?>(null) }

    LaunchedEffect(request) {
        try {
            stats = withContext(Dispatchers.IO) { calculateMoveSpaceStats(context, request) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            calculationError = failure.message ?: "Could not estimate the required space."
        }
    }

    val current = stats
    val glow = when {
        calculationError != null -> Danger
        current == null -> CronosCyan
        current.cannotFit -> Danger
        current.fitsTight || current.capacityUnknown -> Warning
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
                calculationError != null -> StatusPill("Can't estimate", Danger)
                current == null -> StatusPill("Checking", CronosCyan)
                current.cannotFit -> StatusPill("Not enough space", Danger)
                current.capacityUnknown -> StatusPill("Space unknown", Warning)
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

        if (calculationError != null) {
            Text(
                text = "Could not estimate the required space: ${calculationError}. Continuing may fail if the destination has insufficient space. Each source file is removed only after its copy succeeds.",
                style = MaterialTheme.typography.bodySmall,
                color = Danger,
            )
            Spacer(Modifier.height(14.dp))
            PrimaryButton(
                text = "Move anyway",
                modifier = Modifier.fillMaxWidth(),
                onClick = onConfirm,
            )
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = "Close",
                modifier = Modifier.fillMaxWidth(),
                onClick = onCancel,
            )
            return@CronosBottomSheet
        }

        if (current == null) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50)),
                color = CronosCyan,
                trackColor = glassTrackColor(0.08f),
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

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
        ) {
            // Segmented visual space bar matching Archive Space Plan
            val totalBar = maxOf(current.freeBytes ?: 0L, current.peakWithReserve, 1L).toFloat()
            val peakFrac = (current.peakNeededBytes.toFloat() / totalBar).coerceIn(0f, 1f)
            val reserveFrac = (current.reserveBytes.toFloat() / totalBar).coerceIn(0f, (1f - peakFrac).coerceAtLeast(0f))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(glassTrackColor(0.09f)),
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpaceLegendDot(if (current.cannotFit) Danger else CronosCyan, "${if (current.sameVolume) "Peak" else "Needs"} ${formatBytes(current.peakNeededBytes)}", Modifier.weight(1f))
                SpaceLegendDot(Warning, "Reserve ${formatBytes(current.reserveBytes)}", Modifier.weight(1f))
                SpaceLegendDot(glassHairlineColor(0.45f), "Free ${current.freeBytes?.let(::formatBytes) ?: "Unknown"}", Modifier.weight(1f))
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SpaceStatTile(
                    label = if (current.sameVolume) "PEAK NEEDED" else "SPACE NEEDED",
                    value = formatBytes(current.peakNeededBytes),
                    sub = "With reserve: ${formatBytes(current.peakWithReserve)}",
                    valueColor = if (current.cannotFit) Danger else TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                SpaceStatTile(
                    label = "FREE AFTER",
                    value = current.freeAfterBytes?.let(::formatBytes) ?: "Unknown",
                    sub = "Moving: ${formatBytes(current.totalBytes)} · ${current.fileCount} ${if (current.fileCount == 1) "file" else "files"}",
                    valueColor = if (current.cannotFit) Danger else if (current.fitsTight) Warning else Success,
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = when {
                    current.cannotFit && current.stagesFullCopy ->
                        "Estimated peak staging space (${formatBytes(current.peakNeededBytes)}) exceeds available space (${current.freeBytes?.let(::formatBytes) ?: "Unknown"}). Free up space before moving."
                    current.cannotFit && current.sameVolume ->
                        "Largest single file (${formatBytes(current.largestFileBytes)}) exceeds available space (${current.freeBytes?.let(::formatBytes) ?: "Unknown"}). Free up space before moving."
                    current.cannotFit ->
                        "Estimated size (${formatBytes(current.totalBytes)}) exceeds free space on the destination drive (${current.freeBytes?.let(::formatBytes) ?: "Unknown"}). Free up space on the destination first."
                    current.capacityUnknown ->
                        "This storage provider does not report free space. Moving may fail if the destination is full. Each source file is removed only after its copy succeeds."
                    current.fitsTight && current.stagesFullCopy ->
                        "Protected storage staging is estimated to dip into your safety reserve."
                    current.fitsTight && current.sameVolume ->
                        "Estimated to fit, but temporarily dips into your safety reserve while moving the largest file."
                    current.fitsTight ->
                        "Estimated to fit on the destination drive, but leaves less than ${formatBytes(current.reserveBytes)} free afterward."
                    current.stagesFullCopy ->
                        "Protected storage requires staging before moving (estimated peak ${formatBytes(current.peakNeededBytes)}). Originals are removed only after transfer finishes."
                    current.sameVolume ->
                        "Estimated to fit. Transfers file-by-file on the same storage and frees space after each verified file."
                    else ->
                        "Estimated to fit on this storage drive. Source files are removed only after each verified copy finishes."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (current.cannotFit) Danger else TextSecondary,
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SecondaryButton(
                text = "Cancel",
                modifier = Modifier.weight(0.40f),
                onClick = onCancel,
            )
            PrimaryButton(
                text = when {
                    current.cannotFit -> "Not enough space"
                    current.fitsTight || current.capacityUnknown -> "Move anyway"
                    else -> "Start move"
                },
                modifier = Modifier.weight(0.60f),
                enabled = !current.cannotFit,
                onClick = onConfirm,
            )
        }
    }
}

@Composable
private fun SpaceLegendDot(color: Color, text: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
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
            .border(0.8.dp, glassHairlineColor(0.10f), RoundedCornerShape(14.dp))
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
    request: MoveSpacePlanRequest,
): MoveSpaceStats {
    val coroutineContext = currentCoroutineContext()
    var totalBytes = 0L
    var largestFile = 0L
    var fileCount = 0

    for (src in request.paths) {
        coroutineContext.ensureActive()
        if (SafStorage.isSaf(src)) {
            val (t, m, c) = scanSafStats(context, Uri.parse(src), depth = 0)
            totalBytes = FileTransfer.saturatingAdd(totalBytes, t)
            if (m > largestFile) largestFile = m
            fileCount += c
        } else {
            val f = File(src)
            if (PrivilegedFileAccess.supports(src) && !f.canRead()) {
                val quick = PrivilegedFileAccess.quickDetails(src)
                    ?: throw IllegalStateException("Could not inspect protected item ${f.name} to estimate space.")
                if (quick.isDirectory) {
                    val m = PrivilegedFileAccess.measureFolder(src)
                        ?: throw IllegalStateException("Could not measure protected folder ${f.name} to estimate space.")
                    totalBytes = FileTransfer.saturatingAdd(totalBytes, m.bytes.coerceAtLeast(0L))
                    if (m.bytes > largestFile) largestFile = m.bytes.coerceAtLeast(0L)
                    fileCount += m.files.coerceAtLeast(1)
                } else {
                    val len = quick.size.coerceAtLeast(0L)
                    totalBytes = FileTransfer.saturatingAdd(totalBytes, len)
                    if (len > largestFile) largestFile = len
                    fileCount++
                }
                continue
            }
            if (Files.isSymbolicLink(f.toPath())) {
                throw IllegalStateException("Symbolic links are not supported for file transfers.")
            }
            if (f.isFile && !Files.isSymbolicLink(f.toPath())) {
                val len = f.length().coerceAtLeast(0L)
                totalBytes = FileTransfer.saturatingAdd(totalBytes, len)
                if (len > largestFile) largestFile = len
                fileCount++
            } else if (f.isDirectory) {
                val directories = ArrayDeque<File>()
                directories.addLast(f)
                while (directories.isNotEmpty()) {
                    coroutineContext.ensureActive()
                    val directory = directories.removeFirst()
                    val children = directory.listFiles()
                        ?: throw IllegalStateException("Could not read folder ${directory.name} to estimate space.")
                    for (child in children) {
                        coroutineContext.ensureActive()
                        if (Files.isSymbolicLink(child.toPath())) {
                            throw IllegalStateException("Symbolic links are not supported for file transfers.")
                        }
                        when {
                            child.isDirectory -> directories.addLast(child)
                            child.isFile -> {
                                val len = child.length().coerceAtLeast(0L)
                                totalBytes = FileTransfer.saturatingAdd(totalBytes, len)
                                if (len > largestFile) largestFile = len
                                fileCount++
                            }
                            else -> throw IllegalStateException("Could not read ${child.name} to estimate space.")
                        }
                    }
                }
            } else {
                throw IllegalStateException("The selected item no longer exists.")
            }
        }
    }

    val destVol = storageVolumeKey(request.dest)
    val sameVolume = !destVol.startsWith("unknown:") &&
        !destVol.startsWith("saf:") &&
        request.paths.all { src -> storageVolumeKey(src) == destVol }
    val destIsSaf = SafStorage.isSaf(request.dest)
    val destPrivStage = !destIsSaf && PrivilegedFileAccess.supports(request.dest) && !File(request.dest).canWrite()
    val srcPrivStage = destIsSaf && request.paths.any { src ->
        !SafStorage.isSaf(src) && PrivilegedFileAccess.supports(src) && !File(src).canRead()
    }
    val stagesFullCopy = destPrivStage || srcPrivStage
    val destFree = resolveDestinationFreeBytes(context, request.dest, destVol)
    val freeBytes = if (stagesFullCopy) {
        val cacheFree = runCatching { StatFs(context.cacheDir.absolutePath).availableBytes }.getOrNull()
        when {
            cacheFree != null && destFree != null -> minOf(cacheFree, destFree)
            cacheFree != null -> cacheFree
            else -> destFree
        }
    } else {
        destFree
    }
    val reserveBytes = DEFAULT_KEEP_FREE

    return MoveSpaceStats(
        totalBytes = totalBytes,
        largestFileBytes = largestFile,
        fileCount = fileCount,
        freeBytes = freeBytes,
        reserveBytes = reserveBytes,
        sameVolume = sameVolume,
        stagesFullCopy = stagesFullCopy,
    )
}

private fun storageVolumeKey(location: String): String {
    fun classifyPath(path: String): String {
        val canonical = runCatching { File(path).canonicalPath }.getOrDefault(path)
        return MoveSpacePlanMath.classifyLocalVolume(canonical)
    }
    if (!SafStorage.isSaf(location)) return classifyPath(location)
    val uri = Uri.parse(location)
    val resolved = PinnedStorage.resolveDocumentPath(uri)
        ?: SafTree.treeUriOf(uri)?.let { PinnedStorage.resolveTreePath(it) }
    if (resolved != null) return classifyPath(resolved)
    val authority = uri.authority.orEmpty()
    val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        ?: runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
    return MoveSpacePlanMath.classifySafAuthorityVolume(authority, docId)
}

private suspend fun scanSafStats(context: Context, docUri: Uri, depth: Int): Triple<Long, Long, Int> {
    currentCoroutineContext().ensureActive()
    if (depth > 32) throw IllegalStateException("Folder nesting is too deep to estimate space safely.")
    val cursor = context.contentResolver.query(
            docUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            ),
            null,
            null,
            null,
        ) ?: throw IllegalStateException("The storage provider could not report item sizes.")

    val (isDir, size) = cursor.use { c ->
        if (!c.moveToFirst()) throw IllegalStateException("The selected item no longer exists.")
        val dir = c.getString(0) == DocumentsContract.Document.MIME_TYPE_DIR
        if (!dir && c.isNull(1)) {
            throw IllegalStateException("The storage provider does not report the size of this file.")
        }
        val bytes = if (c.isNull(1)) 0L else c.getLong(1).coerceAtLeast(0L)
        dir to bytes
    }
    if (!isDir) return Triple(size, size, 1)

    val treeUri = SafTree.treeUriOf(docUri) ?: return Triple(0L, 0L, 0)
    val docId = runCatching { DocumentsContract.getDocumentId(docUri) }.getOrNull()
        ?: runCatching { DocumentsContract.getTreeDocumentId(docUri) }.getOrNull()
        ?: return Triple(0L, 0L, 0)

    val children = SafTree.list(context, treeUri, docId).getOrThrow()
    var total = 0L
    var maxFile = 0L
    var count = 0
    for (child in children) {
        currentCoroutineContext().ensureActive()
        if (child.directory) {
            val (t, m, c) = scanSafStats(context, Uri.parse(child.path), depth + 1)
            total = FileTransfer.saturatingAdd(total, t)
            if (m > maxFile) maxFile = m
            count += c
        } else {
            val len = child.size.coerceAtLeast(0L)
            total = FileTransfer.saturatingAdd(total, len)
            if (len > maxFile) maxFile = len
            count++
        }
    }
    return Triple(total, maxFile, count)
}

private fun resolveDestinationFreeBytes(context: Context, dest: String, destVol: String): Long? {
    if (!SafStorage.isSaf(dest)) {
        return runCatching { StatFs(dest).availableBytes }.getOrNull()
    }
    val uri = Uri.parse(dest)
    val resolvedPath = PinnedStorage.resolveDocumentPath(uri)
        ?: SafTree.treeUriOf(uri)?.let { treeUri -> PinnedStorage.resolveTreePath(treeUri) }
    if (resolvedPath != null) {
        return runCatching { StatFs(resolvedPath).availableBytes }.getOrNull()
    }
    // Try querying the SAF provider's reported available bytes first
    val authority = uri.authority
    if (!authority.isNullOrBlank()) {
        val providerAvailable = runCatching {
            val rootsUri = DocumentsContract.buildRootsUri(authority)
            context.contentResolver.query(
                rootsUri,
                arrayOf(DocumentsContract.Root.COLUMN_AVAILABLE_BYTES),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(DocumentsContract.Root.COLUMN_AVAILABLE_BYTES)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx).takeIf { it >= 0L } else null
                } else {
                    null
                }
            }
        }.getOrNull()
        if (providerAvailable != null) return providerAvailable
    }
    // Only fall back to local StatFs when volume identity is verified local (never lie with internal space for cloud/remote!)
    if (destVol.startsWith("vol:")) {
        val uuid = destVol.removePrefix("vol:")
        val volDir = File("/storage/$uuid")
        if (volDir.isDirectory) {
            return runCatching { StatFs(volDir.absolutePath).availableBytes }.getOrNull()
        }
        return null
    }
    if (destVol == "internal") {
        return runCatching { StatFs(Environment.getExternalStorageDirectory().absolutePath).availableBytes }.getOrNull()
    }
    return null
}
