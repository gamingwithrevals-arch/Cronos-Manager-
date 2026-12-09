package com.cronoszip.app.ui.screens

import android.os.Build
import android.os.Environment
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronoszip.app.ui.components.GlassCard
import com.cronoszip.app.ui.components.PrimaryButton
import com.cronoszip.app.ui.components.SectionLabel
import com.cronoszip.app.ui.components.VolumeSpace
import com.cronoszip.app.ui.components.volumeSpace
import com.cronoszip.app.ui.theme.CronosBlue
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary
import com.cronoszip.app.util.formatBytes
import com.cronoszip.app.util.requestAllFilesAccess
import java.io.File
import java.nio.file.Files
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val DASH_MAX_VISITED = 300_000

private enum class DashKind(
    val title: String,
    val extensions: Set<String>,
    val color: Color,
    val icon: ImageVector,
    val browseCategory: String,
) {
    Images("Images", setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic"), CronosBlue, Icons.Rounded.Image, "Images"),
    Videos("Videos", setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v"), Color(0xFFFF4D8D), Icons.Rounded.PlayArrow, "Movies"),
    Audio("Audio", setOf("mp3", "m4a", "flac", "ogg", "wav", "aac", "opus"), Color(0xFFFF9F43), Icons.Rounded.MusicNote, "Music"),
    Apks("APKs", setOf("apk"), Color(0xFF4ADE80), Icons.Rounded.Apps, "Apk"),
}

private class DashKindStat {
    var count = 0
    var bytes = 0L
}

private class DashFolder(val name: String, val path: String, val items: Int, val modified: Long)

private class DashScan(val kinds: Map<DashKind, DashKindStat>, val folders: List<DashFolder>) {
    fun folder(name: String): DashFolder? = folders.firstOrNull { it.name == name }
}

private class DashTile(
    val title: String,
    val color: Color,
    val icon: ImageVector,
    val count: Int?,
    val bytes: Long,
    val onClick: () -> Unit,
)

@Composable
fun DashboardScreen(onOpenBrowse: (category: String?, folder: String?) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val compact = configuration.screenWidthDp < 360
    val rootFile = dashStorageRoot()
    val rootPath = rootFile.absolutePath
    var granted by remember { mutableStateOf(dashHasAllFilesAccess()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = dashHasAllFilesAccess()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val scan by produceState<DashScan?>(initialValue = null, key1 = granted) {
        value = if (granted) dashScanStorage(rootFile) else null
    }
    val scanning = granted && scan == null
    val space = remember(rootPath) { volumeSpace(rootPath) }

    val kindTiles = DashKind.entries.map { kind ->
        val stat = scan?.kinds?.get(kind)
        DashTile(kind.title, kind.color, kind.icon, stat?.count, stat?.bytes ?: 0L) {
            onOpenBrowse(kind.browseCategory, null)
        }
    }
    val folderTiles = listOf(
        DashTile("Documents", Color(0xFFFFC857), Icons.Rounded.Description, scan?.folder("Documents")?.items, 0L) {
            onOpenBrowse(null, File(rootPath, "Documents").absolutePath)
        },
        DashTile("Downloads", CronosCyan, Icons.Rounded.Download, scan?.folder("Download")?.items, 0L) {
            onOpenBrowse(null, File(rootPath, "Download").absolutePath)
        },
    )
    val tiles = kindTiles + folderTiles

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (compact) 12.dp else 16.dp)
            .padding(top = 8.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DashHeader(onSearch = { onOpenBrowse(null, null) })
        if (!granted) DashPermissionCard(onAllow = { requestAllFilesAccess(context) })

        GlassCard(
            modifier = Modifier.fillMaxWidth().clickable { onOpenBrowse(null, rootPath) },
            contentPadding = PaddingValues(if (compact) 14.dp else 18.dp),
        ) {
            DashStorageSummary(space = space, compact = compact)
        }

        SectionLabel("Categories")
        // 2-column grid guarantees category names ("Documents", "Downloads") and counts never truncate
        tiles.chunked(2).forEach { rowTiles ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowTiles.forEach { tile ->
                    DashTileCard(tile, dashTileSubtitle(tile, scanning), Modifier.weight(1f))
                }
                if (rowTiles.size < 2) Spacer(Modifier.weight(1f))
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
            SectionLabel("Storage locations")
            Spacer(Modifier.height(10.dp))
            if (compact) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DashLocationChip(
                        icon = Icons.Rounded.Storage,
                        title = "Internal",
                        subtitle = space?.let { "${formatBytes(it.used)} / ${formatBytes(it.total)}" } ?: "Unavailable",
                        color = CronosCyan,
                        modifier = Modifier.fillMaxWidth(),
                    ) { onOpenBrowse(null, rootPath) }
                    DashLocationChip(
                        icon = Icons.Rounded.FolderOpen,
                        title = "External",
                        subtitle = "SD card & USB",
                        color = CronosBlue,
                        modifier = Modifier.fillMaxWidth(),
                    ) { onOpenBrowse(null, null) }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DashLocationChip(
                        icon = Icons.Rounded.Storage,
                        title = "Internal",
                        subtitle = space?.let { "${formatBytes(it.used)} / ${formatBytes(it.total)}" } ?: "Unavailable",
                        color = CronosCyan,
                        modifier = Modifier.weight(1f),
                    ) { onOpenBrowse(null, rootPath) }
                    DashLocationChip(
                        icon = Icons.Rounded.FolderOpen,
                        title = "External",
                        subtitle = "SD card & USB",
                        color = CronosBlue,
                        modifier = Modifier.weight(1f),
                    ) { onOpenBrowse(null, null) }
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
            SectionLabel("Recent folders")
            Spacer(Modifier.height(6.dp))
            val folders = scan?.folders.orEmpty()
            if (folders.isEmpty()) {
                Text(
                    text = if (scanning) "Looking through your folders…" else "No common folders found yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                )
            }
            folders.sortedByDescending { it.modified }.forEachIndexed { index, folder ->
                if (index > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenBrowse(null, folder.path) }
                        .padding(horizontal = 4.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Folder, null, tint = CronosBlue, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = folder.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${dashTimeAgo(folder.modified)} · ${pluralCount(folder.items, "item")}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@Composable
private fun DashHeader(onSearch: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(CronosBlue, CronosCyan))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.FolderOpen, null, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.width(14.dp))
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
                text = "Manage • Extract • Organize",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
            )
        }
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.06f))
                .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
                .clickable(onClick = onSearch),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Search, "Search files", tint = TextPrimary, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun DashStorageSummary(space: VolumeSpace?, compact: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!compact) {
            DashUsageRing(space?.usedFraction ?: 0f)
            Spacer(Modifier.width(18.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text("Internal Storage", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (space == null) "Storage info unavailable" else "${formatBytes(space.used)} / ${formatBytes(space.total)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(12.dp))
            DashUsageBar(space?.usedFraction ?: 0f)
            Spacer(Modifier.height(10.dp))
            DashLegendRow(CronosBlue, "Used", space?.let { formatBytes(it.used) } ?: "—")
            DashLegendRow(Color.White.copy(alpha = 0.35f), "Free", space?.let { formatBytes(it.free) } ?: "—")
        }
    }
}

@Composable
private fun DashUsageRing(fraction: Float) {
    val percent = (fraction * 100).roundToInt()
    Box(Modifier.size(112.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val strokePx = 12.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            drawArc(Color.White.copy(alpha = 0.10f), -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(strokePx, cap = StrokeCap.Round))
            if (fraction > 0f) {
                drawArc(
                    Brush.sweepGradient(listOf(CronosBlue, CronosCyan, CronosBlue)),
                    -90f,
                    360f * fraction,
                    false,
                    Offset(inset, inset),
                    arcSize,
                    style = Stroke(strokePx, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$percent%", style = MaterialTheme.typography.headlineSmall, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text("Used", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        }
    }
}

@Composable
private fun DashUsageBar(fraction: Float) {
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.08f))) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .height(8.dp)
                .clip(RoundedCornerShape(50))
                .background(Brush.horizontalGradient(listOf(CronosBlue, CronosCyan))),
        )
    }
}

@Composable
private fun DashLegendRow(color: Color, label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = TextSecondary, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelMedium, color = TextPrimary)
    }
}

@Composable
private fun DashTileCard(tile: DashTile, subtitle: String, modifier: Modifier) {
    GlassCard(
        modifier = modifier.clickable(onClick = tile.onClick),
        shape = RoundedCornerShape(22.dp),
        glow = tile.color,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(tile.color.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(tile.icon, null, tint = tile.color, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tile.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DashLocationChip(
    icon: ImageVector,
    title: String,
    subtitle: String,
    color: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(color.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = color, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DashPermissionCard(onAllow: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), glow = CronosCyan, contentPadding = PaddingValues(16.dp)) {
        Text("Allow file access", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text("Cronos Manager needs all-files access to count and open your storage.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))
        PrimaryButton("Allow access", Modifier.fillMaxWidth(), onClick = onAllow)
    }
}

private fun pluralCount(count: Int, singular: String): String =
    if (count == 1) "1 $singular" else "$count ${singular}s"

private fun dashTileSubtitle(tile: DashTile, scanning: Boolean): String = when {
    tile.count == null -> if (scanning) "Counting…" else "No access yet"
    tile.bytes > 0L -> "${pluralCount(tile.count, "file")} · ${formatBytes(tile.bytes)}"
    else -> pluralCount(tile.count, "item")
}

private fun dashTimeAgo(modified: Long): String {
    if (modified <= 0L) return "unknown"
    val minutes = (System.currentTimeMillis() - modified) / 60_000L
    return when {
        minutes < 1L -> "just now"
        minutes < 60L -> "$minutes min ago"
        minutes < 60L * 24L -> "${minutes / 60L} h ago"
        else -> "${minutes / (60L * 24L)} d ago"
    }
}

private fun dashStorageRoot(): File = Environment.getExternalStorageDirectory()

private fun dashHasAllFilesAccess(): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager() else true

private suspend fun dashScanStorage(root: File): DashScan = withContext(Dispatchers.IO) {
    val kinds = DashKind.entries.associateWith { DashKindStat() }
    var visited = 0
    val queue = ArrayDeque<File>()
    queue.addLast(root)
    while (queue.isNotEmpty() && visited < DASH_MAX_VISITED) {
        currentCoroutineContext().ensureActive()
        val dir = queue.removeFirst()
        val children = dir.listFiles() ?: continue
        for (child in children) {
            if (child.name.startsWith(".")) continue
            if (Files.isSymbolicLink(child.toPath())) continue
            if (child.isDirectory) {
                val skip = dir.name == "Android" && child.name in setOf("data", "obb")
                if (!skip) queue.addLast(child)
            } else {
                visited++
                val kind = dashKindOf(child.name) ?: continue
                val stat = kinds.getValue(kind)
                stat.count++
                stat.bytes += child.length()
            }
        }
    }
    val folders = listOf("Download", "DCIM", "Documents", "Pictures").mapNotNull { name ->
        val dir = File(root, name)
        if (!dir.isDirectory) null
        else DashFolder(name, dir.absolutePath, dir.listFiles()?.count { !it.name.startsWith(".") } ?: 0, dir.lastModified())
    }
    DashScan(kinds, folders)
}

private fun dashKindOf(name: String): DashKind? {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return DashKind.entries.firstOrNull { ext in it.extensions }
}
