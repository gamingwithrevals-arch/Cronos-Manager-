package com.cronoszip.app.ui.screens

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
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
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import kotlin.math.roundToInt

private data class ExternalDrive(
    val label: String,
    val path: String?,
    val space: VolumeSpace?,
    val isSdCard: Boolean,
)

private data class DashTileSpec(
    val title: String,
    val icon: ImageVector,
    val color: Color,
    val onClick: () -> Unit,
)

@Composable
fun DashboardScreen(
    onOpenBrowse: (category: String?, folder: String?) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenExtract: () -> Unit,
    onOpenBackupApps: () -> Unit,
    onOpenLan: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val compact = configuration.screenWidthDp < 360
    val rootPath = dashStorageRoot().absolutePath
    var granted by remember { mutableStateOf(dashHasAllFilesAccess()) }
    var externalDrives by remember { mutableStateOf(detectExternalDrives(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = dashHasAllFilesAccess()
                externalDrives = detectExternalDrives(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val space = remember(rootPath) { volumeSpace(rootPath) }

    val categories = listOf(
        DashTileSpec("Images", Icons.Rounded.Image, CronosBlue) { onOpenBrowse("Images", null) },
        DashTileSpec("Videos", Icons.Rounded.PlayArrow, Color(0xFFFF4D8D)) { onOpenBrowse("Movies", null) },
        DashTileSpec("Audio", Icons.Rounded.MusicNote, Color(0xFFFF9F43)) { onOpenBrowse("Music", null) },
        DashTileSpec("APKs", Icons.Rounded.Apps, Color(0xFF4ADE80)) { onOpenBrowse("Apk", null) },
        DashTileSpec("Documents", Icons.Rounded.Description, Color(0xFFFFC857)) { onOpenBrowse("Documents", null) },
        DashTileSpec("Downloads", Icons.Rounded.Download, CronosCyan) { onOpenBrowse(null, File(rootPath, "Download").absolutePath) },
    )

    val quickTools = listOf(
        DashTileSpec("Extract", Icons.Rounded.Archive, CronosBlue, onOpenExtract),
        DashTileSpec("Backup App", Icons.Rounded.Apps, Color(0xFF4ADE80), onOpenBackupApps),
        DashTileSpec("LAN Transfer", Icons.Rounded.Wifi, CronosCyan, onOpenLan),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (compact) 12.dp else 16.dp)
            .padding(top = 8.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DashHeader(onSearch = onOpenSearch)
        if (!granted) DashPermissionCard(onAllow = { requestAllFilesAccess(context) })

        // Internal Storage Card
        GlassCard(
            modifier = Modifier.fillMaxWidth().clickable { onOpenBrowse(null, rootPath) },
            contentPadding = PaddingValues(if (compact) 14.dp else 18.dp),
        ) {
            DashStorageSummary(space = space, compact = compact)
        }

        // Categories — 3-column glass tiles
        SectionLabel("Categories")
        categories.chunked(3).forEach { rowTiles ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowTiles.forEach { tile ->
                    DashActionTile(spec = tile, modifier = Modifier.weight(1f))
                }
                repeat(3 - rowTiles.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        // Quick Tools
        SectionLabel("Quick tools")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            quickTools.forEach { tool ->
                DashActionTile(spec = tool, modifier = Modifier.weight(1f))
            }
        }

        // Auto-detected SD Card / External USB Storage (shown directly under Quick tools when connected)
        if (externalDrives.isNotEmpty()) {
            SectionLabel("External storage", trailing = externalDrives.size.toString())
            externalDrives.forEach { drive ->
                ExternalDriveCard(drive = drive) {
                    onOpenBrowse(null, drive.path)
                }
            }
        }
    }
}

@Composable
private fun DashActionTile(
    spec: DashTileSpec,
    modifier: Modifier,
) {
    GlassCard(
        modifier = modifier.clickable(onClick = spec.onClick),
        shape = RoundedCornerShape(20.dp),
        glow = spec.color,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 14.dp),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(spec.color.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(spec.icon, contentDescription = spec.title, tint = spec.color, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.height(9.dp))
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
private fun ExternalDriveCard(drive: ExternalDrive, onClick: () -> Unit) {
    GlassCard(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        glow = CronosCyan,
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(CronosCyan.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (drive.isSdCard) Icons.Rounded.SdStorage else Icons.Rounded.Usb,
                    contentDescription = null,
                    tint = CronosCyan,
                    modifier = Modifier.size(22.dp),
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
private fun DashHeader(onSearch: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(CronosBlue, CronosCyan))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.FolderOpen, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Cronos Manager", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Manage • Extract • Organize", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
        }
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                .clickable(onClick = onSearch),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Search, "Search files", tint = TextPrimary, modifier = Modifier.size(21.dp))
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
            Text(if (space == null) "Storage info unavailable" else "${formatBytes(space.used)} / ${formatBytes(space.total)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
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
    Box(Modifier.size(104.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val strokePx = 11.dp.toPx()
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

/** Auto-detects mounted SD cards and external USB drives (returns empty when none are connected). */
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

    // Fallback scan for mounted /storage/<UUID> SD cards on devices where StorageVolume.directory is null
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
