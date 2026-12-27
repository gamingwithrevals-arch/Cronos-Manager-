package com.cronosmanager.app.ui.screens

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.FileItem
import com.cronosmanager.app.data.InstalledApp
import com.cronosmanager.app.data.InstalledApps
import com.cronosmanager.app.lan.RemoteEntry
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.isArchive
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class ShareItemKind { Image, Video, App, File, Folder }

@Immutable
internal data class StagedShareItem(
    val key: String,
    val displayName: String,
    val kind: ShareItemKind,
    val sizeBytes: Long,
    val localPath: String? = null,
    val installedApp: InstalledApp? = null,
)

internal data class ShareTypeStyle(val icon: ImageVector, val tint: Color, val bg: Color)

private val shareAudioExts = setOf("mp3", "m4a", "flac", "ogg", "wav", "aac", "opus")
private val shareImageExts = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic")
private val shareVideoExts = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v")
private val shareWordExts = setOf("doc", "docx", "docm", "odt", "fodt", "rtf")
private val shareSheetExts = setOf("xls", "xlsx", "xlsm", "ods", "csv", "tsv")
private val shareSlideExts = setOf("ppt", "pptx", "pptm", "odp")
private val shareFontExts = setOf("ttf", "otf", "ttc", "woff", "woff2")
private val shareCodeExts = setOf("ini", "cfg", "conf", "config", "json", "xml", "yaml", "yml", "toml", "kt", "java", "rs", "py", "js", "ts", "c", "cpp", "sh", "lua", "sql", "svg", "svgz")
private val shareApkExts = setOf("apk", "xapk", "apks", "apkm")

internal fun shareStyleOf(name: String, isDir: Boolean): ShareTypeStyle {
    if (isDir) return ShareTypeStyle(Icons.Rounded.Folder, CronosCyan, CronosCyan.copy(alpha = 0.14f))
    val ext = name.substringAfterLast('.', "").lowercase()
    return when {
        ext == "pdf" -> ShareTypeStyle(Icons.Rounded.PictureAsPdf, Color(0xFFFF6B6B), Color(0xFFFF6B6B).copy(alpha = 0.16f))
        ext == "epub" -> ShareTypeStyle(Icons.Rounded.MenuBook, Color(0xFF34D399), Color(0xFF34D399).copy(alpha = 0.16f))
        ext in shareApkExts -> ShareTypeStyle(Icons.Rounded.Android, Color(0xFF4ADE80), Color(0xFF4ADE80).copy(alpha = 0.16f))
        ext in shareImageExts -> ShareTypeStyle(Icons.Rounded.Photo, Color(0xFF60A5FA), Color(0xFF60A5FA).copy(alpha = 0.16f))
        ext in shareVideoExts -> ShareTypeStyle(Icons.Rounded.Movie, Color(0xFFA78BFA), Color(0xFFA78BFA).copy(alpha = 0.16f))
        isArchive(name) -> ShareTypeStyle(Icons.Rounded.Archive, Color(0xFFFBBF24), Color(0xFFFBBF24).copy(alpha = 0.16f))
        ext in shareWordExts -> ShareTypeStyle(Icons.Rounded.Description, Color(0xFF60A5FA), Color(0xFF60A5FA).copy(alpha = 0.16f))
        ext in shareSheetExts -> ShareTypeStyle(Icons.Rounded.TableChart, Color(0xFF4ADE80), Color(0xFF4ADE80).copy(alpha = 0.16f))
        ext in shareSlideExts -> ShareTypeStyle(Icons.Rounded.Slideshow, Color(0xFFFB923C), Color(0xFFFB923C).copy(alpha = 0.16f))
        ext in shareFontExts -> ShareTypeStyle(Icons.Rounded.FontDownload, CronosCyan, CronosCyan.copy(alpha = 0.16f))
        ext in shareAudioExts -> ShareTypeStyle(Icons.Rounded.Audiotrack, Color(0xFFF472B6), Color(0xFFF472B6).copy(alpha = 0.16f))
        ext in shareCodeExts -> ShareTypeStyle(Icons.Rounded.Code, Color(0xFF93C5FD), Color(0xFF93C5FD).copy(alpha = 0.15f))
        else -> ShareTypeStyle(Icons.Rounded.Description, Color(0xFF9CC7FF), CronosBlue.copy(alpha = 0.16f))
    }
}

private val PickerRowShape = RoundedCornerShape(13.dp)
private val PickerThumbShape = RoundedCornerShape(10.dp)
private val PickerQuickDirs = listOf("Download", "Games", "DCIM", "Documents", "Movies", "Music")

@Suppress("DEPRECATION")
private fun queryMediaItems(context: Context, videos: Boolean): List<FileItem> {
    val uri = if (videos) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    val projection = arrayOf(
        MediaStore.MediaColumns.DATA,
        MediaStore.MediaColumns.DISPLAY_NAME,
        MediaStore.MediaColumns.SIZE,
        MediaStore.MediaColumns.DATE_MODIFIED,
    )
    val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
    val results = ArrayList<FileItem>(128)
    runCatching {
        context.contentResolver.query(uri, projection, null, null, sortOrder)?.use { c ->
            val dataIdx = c.getColumnIndex(MediaStore.MediaColumns.DATA)
            val nameIdx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val sizeIdx = c.getColumnIndex(MediaStore.MediaColumns.SIZE)
            val modIdx = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            if (dataIdx < 0) return@use
            while (c.moveToNext() && results.size < 300) {
                val path = c.getString(dataIdx) ?: continue
                val f = File(path)
                if (!f.isFile) continue
                val size = if (sizeIdx >= 0) c.getLong(sizeIdx).takeIf { it > 0L } ?: f.length() else f.length()
                val mod = if (modIdx >= 0) c.getLong(modIdx) * 1000L else f.lastModified()
                val name = if (nameIdx >= 0) c.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: f.name else f.name
                results.add(
                    FileItem(
                        name = name,
                        path = path,
                        directory = false,
                        size = size,
                        modified = mod,
                        archive = false,
                    ),
                )
            }
        }
    }
    return results
}

@Composable
internal fun ShareMediaPickerSheet(
    videos: Boolean,
    alreadyStagedKeys: Set<String>,
    onAdd: (List<StagedShareItem>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    var items by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(videos) {
        loading = true
        items = withContext(Dispatchers.IO) { queryMediaItems(context, videos) }
        loading = false
    }

    val cols = if (videos) 2 else 3
    val rows = remember(items, cols) { items.chunked(cols) }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = if (videos) Color(0xFFA78BFA) else Color(0xFF60A5FA)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (videos) "Select Videos" else "Select Images",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = if (loading) "Loading gallery…" else "${items.size} recent ${if (videos) "videos" else "photos"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
            if (picked.isNotEmpty()) {
                GlassChip(text = "Clear", onClick = { picked = emptySet() })
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 420.dp)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
                items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (videos) "No videos found on this phone." else "No images found on this phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(rows, key = { row -> row.first().path }) { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (media in row) {
                                val isSelected = media.path in picked
                                val isAlready = media.path in alreadyStagedKeys
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(if (videos) 1.35f else 1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .border(
                                            width = if (isSelected) 2.dp else 0.7.dp,
                                            color = if (isSelected) CronosCyan else GlassWhite.copy(alpha = 0.10f),
                                            shape = RoundedCornerShape(14.dp),
                                        )
                                        .clickable {
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            picked = if (isSelected) picked - media.path else picked + media.path
                                        },
                                ) {
                                    FileThumb(item = media, size = if (videos) 128.dp else 104.dp, fillContainer = true)
                                    if (videos) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .fillMaxWidth()
                                                .background(Color.Black.copy(alpha = 0.62f))
                                                .padding(horizontal = 7.dp, vertical = 4.dp),
                                        ) {
                                            Text(
                                                text = "${media.name} · ${formatBytes(media.size)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (isSelected || isAlready) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp)
                                                .size(22.dp)
                                                .clip(CircleShape)
                                                .background(if (isSelected) CronosCyan else Color.Black.copy(alpha = 0.65f))
                                                .border(1.dp, Color.White, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = if (isSelected) Color(0xFF061018) else Color.White,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(cols - row.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Cancel", Modifier.weight(0.4f), onClick = onDismiss)
            PrimaryButton(
                text = if (picked.isEmpty()) "Select items" else "Add (${picked.size})",
                modifier = Modifier.weight(0.6f),
                enabled = picked.isNotEmpty(),
                onClick = {
                    val byPath = items.associateBy { it.path }
                    val staged = picked.mapNotNull { path ->
                        val item = byPath[path] ?: return@mapNotNull null
                        StagedShareItem(
                            key = item.path,
                            displayName = item.name,
                            kind = if (videos) ShareItemKind.Video else ShareItemKind.Image,
                            sizeBytes = item.size,
                            localPath = item.path,
                        )
                    }
                    onAdd(staged)
                },
            )
        }
    }
}

@Composable
internal fun ShareAppsPickerSheet(
    alreadyStagedKeys: Set<String>,
    onAdd: (List<StagedShareItem>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val iconPx = remember(density) { with(density) { 40.dp.roundToPx() }.coerceIn(48, 128) }
    var apps by remember { mutableStateOf<List<InstalledApp>>(InstalledApps.cachedOrNull().orEmpty()) }
    var loading by remember { mutableStateOf(apps.isEmpty()) }
    var query by remember { mutableStateOf("") }
    var includeSystem by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(Unit) {
        if (apps.isEmpty()) loading = true
        apps = InstalledApps.listAsync(context)
        loading = false
    }

    val filtered = remember(apps, query, includeSystem) {
        val q = query.trim()
        apps.filter { app ->
            (includeSystem || !app.isSystem) &&
                (q.isEmpty() || app.label.contains(q, ignoreCase = true) || app.packageName.contains(q, ignoreCase = true))
        }
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = Color(0xFF4ADE80)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Select Apps", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                Text("Send installed APKs straight to the other phone", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            GlassChip(
                text = if (includeSystem) "All" else "User",
                selected = includeSystem,
                onClick = { includeSystem = !includeSystem },
            )
        }
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search installed apps…", color = TextSecondary) },
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = CronosCyan, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Rounded.Close, "Clear", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            },
            shape = RoundedCornerShape(14.dp),
        )
        Spacer(Modifier.height(8.dp))
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 380.dp)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
                filtered.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No matching apps found.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filtered, key = { it.packageName }) { app ->
                        val key = "app:${app.packageName}"
                        val isSelected = key in picked
                        val isAlready = key in alreadyStagedKeys
                        val iconBmp by produceState<ImageBitmap?>(initialValue = null, app.packageName) {
                            value = withContext(Dispatchers.IO) {
                                InstalledApps.icon(context, app.packageName, iconPx)?.asImageBitmap()
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(PickerRowShape)
                                .background(if (isSelected) CronosBlue.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    picked = if (isSelected) picked - key else picked + key
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(PickerThumbShape)
                                    .background(Color(0xFF4ADE80).copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                val bmp = iconBmp
                                if (bmp != null) {
                                    Image(bitmap = bmp, contentDescription = null, modifier = Modifier.fillMaxSize().padding(3.dp))
                                } else {
                                    Icon(Icons.Rounded.Android, null, tint = Color(0xFF4ADE80), modifier = Modifier.size(22.dp))
                                }
                                if (isSelected || isAlready) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(CronosBlue.copy(alpha = 0.84f))
                                            .border(1.3.dp, CronosCyan, PickerThumbShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        append(formatBytes(app.totalBytes))
                                        if (app.versionName.isNotBlank()) append(" · v${app.versionName}")
                                        if (app.isSplit) append(" · APKS")
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Cancel", Modifier.weight(0.4f), onClick = onDismiss)
            PrimaryButton(
                text = if (picked.isEmpty()) "Select apps" else "Add (${picked.size})",
                modifier = Modifier.weight(0.6f),
                enabled = picked.isNotEmpty(),
                onClick = {
                    val byKey = apps.associateBy { "app:${it.packageName}" }
                    val staged = picked.mapNotNull { k ->
                        val app = byKey[k] ?: return@mapNotNull null
                        StagedShareItem(
                            key = k,
                            displayName = InstalledApps.shareFileName(app),
                            kind = ShareItemKind.App,
                            sizeBytes = app.totalBytes,
                            localPath = app.sourcePaths.firstOrNull(),
                            installedApp = app,
                        )
                    }
                    onAdd(staged)
                },
            )
        }
    }
}

@Composable
internal fun ShareFilesPickerSheet(
    alreadyStagedKeys: Set<String>,
    onAdd: (List<StagedShareItem>) -> Unit,
    onDismiss: () -> Unit,
) {
    val root = remember { Environment.getExternalStorageDirectory() }
    val haptics = LocalHapticFeedback.current
    var currentDir by remember { mutableStateOf(root) }
    var entries by remember { mutableStateOf<List<Pair<File, Long>>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var picked by remember { mutableStateOf<Map<String, Pair<File, Long>>>(emptyMap()) }

    val quickDirs = remember(root) {
        PickerQuickDirs.mapNotNull { name -> File(root, name).takeIf { it.isDirectory } }
    }

    LaunchedEffect(currentDir) {
        loading = true
        val showHidden = AppPrefs.showHidden
        entries = withContext(Dispatchers.IO) {
            currentDir.listFiles()
                ?.filter { f -> showHidden || !f.name.startsWith(".") }
                ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                ?.map { f -> f to (if (f.isFile) f.length().coerceAtLeast(0L) else 0L) }
                .orEmpty()
        }
        loading = false
    }

    val canUp = currentDir.absolutePath != root.absolutePath && currentDir.parentFile != null
    val relPath = remember(currentDir) {
        val p = currentDir.absolutePath
        if (p == root.absolutePath) "Internal" else p.removePrefix("${root.absolutePath}/").replace("/", " › ")
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Files & Folders",
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Tap a folder to open · Tap any icon to select",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
            if (picked.isNotEmpty()) {
                GlassChip(text = "Clear") { picked = emptyMap() }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(GlassWhite.copy(alpha = 0.06f))
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canUp) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(CronosBlue.copy(alpha = 0.22f))
                        .bounceClick(pressedScale = 0.88f) { currentDir.parentFile?.let { currentDir = it } },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Up", tint = CronosCyan, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(8.dp))
            }
            Text(relPath, style = MaterialTheme.typography.labelMedium, color = CronosCyan, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (currentDir.absolutePath == root.absolutePath && quickDirs.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(quickDirs, key = { it.absolutePath }) { d ->
                    GlassChip(text = d.name) { currentDir = d }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 340.dp)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
                entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("This folder is empty.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(entries, key = { it.first.absolutePath }) { (f, size) ->
                        val isDir = f.isDirectory
                        val st = shareStyleOf(f.name, isDir)
                        val isSelected = f.absolutePath in picked
                        val isAlready = f.absolutePath in alreadyStagedKeys
                        val togglePick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            picked = if (isSelected) picked - f.absolutePath else picked + (f.absolutePath to (f to size))
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(PickerRowShape)
                                .background(if (isSelected) CronosBlue.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable {
                                    if (isDir) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        currentDir = f
                                    } else {
                                        togglePick()
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(PickerThumbShape)
                                    .background(st.bg)
                                    .clickable(onClick = togglePick),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(st.icon, null, tint = st.tint, modifier = Modifier.size(19.dp))
                                if (isSelected || isAlready) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(CronosBlue.copy(alpha = 0.86f))
                                            .border(1.2.dp, CronosCyan, PickerThumbShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (isDir) "Folder" else formatBytes(size), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            }
                            if (isDir && !isSelected) {
                                Icon(Icons.Rounded.ChevronRight, null, tint = TextSecondary.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        val canAddCurrentFolder = picked.isEmpty() && currentDir.absolutePath != root.absolutePath
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Cancel", Modifier.weight(0.4f), onClick = onDismiss)
            PrimaryButton(
                text = when {
                    picked.isNotEmpty() -> "Add (${picked.size})"
                    canAddCurrentFolder -> "Add this folder"
                    else -> "Select items"
                },
                modifier = Modifier.weight(0.6f),
                enabled = picked.isNotEmpty() || canAddCurrentFolder,
                onClick = {
                    if (picked.isNotEmpty()) {
                        val staged = picked.values.map { (f, size) ->
                            val dir = f.isDirectory
                            StagedShareItem(
                                key = f.absolutePath,
                                displayName = f.name,
                                kind = if (dir) ShareItemKind.Folder else ShareItemKind.File,
                                sizeBytes = if (dir) 0L else size,
                                localPath = f.absolutePath,
                            )
                        }
                        onAdd(staged)
                    } else if (canAddCurrentFolder) {
                        onAdd(
                            listOf(
                                StagedShareItem(
                                    key = currentDir.absolutePath,
                                    displayName = currentDir.name,
                                    kind = ShareItemKind.Folder,
                                    sizeBytes = 0L,
                                    localPath = currentDir.absolutePath,
                                ),
                            ),
                        )
                    }
                },
            )
        }
    }
}

@Composable
internal fun ShareTextComposerSheet(
    pairedDeviceLabel: String?,
    onSendText: (String) -> Unit,
    onPasteClipboard: () -> String?,
    onDismiss: () -> Unit,
) {
    var message by remember { mutableStateOf("") }
    CronosBottomSheet(onDismissRequest = onDismiss, glow = Color(0xFFF472B6)) {
        Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Send Text or Link", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
                    Text(
                        text = if (pairedDeviceLabel != null) "Delivered straight to $pairedDeviceLabel" else "Connect to a device to send instantly",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
                GlassChip(text = "Paste") {
                    onPasteClipboard()?.let { pasted -> message = pasted }
                }
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = message,
                onValueChange = { message = it.take(16_000) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 200.dp),
                placeholder = { Text("Type a link, note, or message…", color = TextSecondary) },
                shape = RoundedCornerShape(14.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Cancel", Modifier.weight(0.4f), onClick = onDismiss)
            PrimaryButton(
                text = if (pairedDeviceLabel != null) "Send text" else "Connect first",
                icon = Icons.Rounded.Send,
                modifier = Modifier.weight(0.6f),
                enabled = pairedDeviceLabel != null && message.isNotBlank(),
                onClick = { onSendText(message.trim()) },
            )
        }
    }
}

@Composable
internal fun RemoteGetFilesSheet(
    deviceLabel: String,
    remotePath: String,
    entries: List<RemoteEntry>,
    busy: Boolean,
    transferBusy: Boolean,
    saveFolderName: String,
    onNavigate: (String) -> Unit,
    onUp: () -> Unit,
    onRefresh: () -> Unit,
    onChangeSaveFolder: () -> Unit,
    onReceive: (List<RemoteEntry>, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var selected by remember(remotePath) { mutableStateOf<Set<String>>(emptySet()) }
    var search by remember(remotePath) { mutableStateOf("") }

    val visible = remember(entries, search) {
        val q = search.trim()
        entries
            .filter { !it.name.startsWith(".") && (q.isEmpty() || it.name.contains(q, ignoreCase = true)) }
            .sortedWith(compareBy<RemoteEntry>({ !it.directory }, { it.name.lowercase() }))
    }
    val quickFolders = remember(visible, remotePath) {
        if (remotePath != "/") emptyList()
        else PickerQuickDirs.mapNotNull { want -> visible.firstOrNull { it.directory && it.name.equals(want, ignoreCase = true) } }
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Get files from $deviceLabel", style = MaterialTheme.typography.titleMedium, color = TextPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = if (remotePath == "/") "Tap a folder or select items to pull at full Wi-Fi speed" else remotePath.trimStart('/').replace("/", " › "),
                    style = MaterialTheme.typography.labelSmall,
                    color = CronosCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (remotePath != "/") {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(CronosBlue.copy(alpha = 0.22f))
                        .bounceClick(enabled = !busy, pressedScale = 0.88f, onClick = onUp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ArrowUpward, "Up", tint = CronosCyan, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(6.dp))
            }
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(GlassWhite.copy(alpha = 0.08f))
                    .bounceClick(enabled = !busy, pressedScale = 0.88f, onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Refresh, "Refresh", tint = TextSecondary, modifier = Modifier.size(16.dp))
            }
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = search,
            onValueChange = { search = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Filter this folder…", color = TextSecondary) },
            singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null, tint = CronosCyan, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (search.isNotEmpty()) {
                    IconButton(onClick = { search = "" }) {
                        Icon(Icons.Rounded.Close, "Clear", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            },
            shape = RoundedCornerShape(14.dp),
        )

        if (quickFolders.isNotEmpty() && search.isBlank()) {
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(quickFolders, key = { it.path }) { folder ->
                    GlassChip(text = folder.name) { if (!busy) onNavigate(folder.path) }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 340.dp)) {
            when {
                busy && entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
                visible.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(if (search.isNotBlank()) "No matching files." else "This folder is empty.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 2.dp)) {
                    itemsIndexed(visible, key = { _, e -> e.path }) { _, entry ->
                        val isPicked = entry.path in selected
                        val st = shareStyleOf(entry.name, entry.directory)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(PickerRowShape)
                                .background(if (isPicked) CronosBlue.copy(alpha = 0.16f) else Color.Transparent)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (entry.directory && selected.isEmpty()) {
                                        if (!busy) onNavigate(entry.path)
                                    } else {
                                        selected = if (isPicked) selected - entry.path else selected + entry.path
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(PickerThumbShape)
                                    .background(st.bg)
                                    .clickable {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selected = if (isPicked) selected - entry.path else selected + entry.path
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(st.icon, null, tint = st.tint, modifier = Modifier.size(19.dp))
                                if (isPicked) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(CronosBlue.copy(alpha = 0.88f))
                                            .border(1.2.dp, CronosCyan, PickerThumbShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(entry.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(if (entry.directory) "Folder" else formatBytes(entry.size), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                            }
                            if (entry.directory && !isPicked) {
                                Icon(Icons.Rounded.ChevronRight, null, tint = TextSecondary.copy(alpha = 0.5f), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        if (selected.isNotEmpty()) {
            val chosen = remember(entries, selected) { entries.filter { it.path in selected } }
            val chosenBytes = remember(chosen) { chosen.sumOf { if (it.directory) 0L else it.size.coerceAtLeast(0L) } }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = buildString {
                        append("${chosen.size} selected")
                        if (chosenBytes > 0L) append(" · ${formatBytes(chosenBytes)}")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = CronosCyan,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                GlassChip(text = "Save to: $saveFolderName", onClick = onChangeSaveFolder)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(
                    text = "Receive",
                    icon = Icons.Rounded.Download,
                    modifier = Modifier.weight(1.2f),
                    enabled = !transferBusy,
                    onClick = { onReceive(chosen, false) },
                )
                SecondaryButton(
                    text = "Move",
                    icon = Icons.Rounded.DriveFileMove,
                    modifier = Modifier.weight(0.8f),
                    enabled = !transferBusy,
                    onClick = { onReceive(chosen, true) },
                )
            }
        } else {
            SecondaryButton("Close", Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}
