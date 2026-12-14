package com.cronosmanager.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import java.io.File
import kotlin.math.roundToInt

private data class TreemapNode(
    val name: String,
    val path: String,
    val size: Long,
    val isDir: Boolean,
    val isOther: Boolean = false,
)

private data class TreemapTile(
    val node: TreemapNode,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
)

@Composable
internal fun StorageHeatMapView(
    rootPath: String,
    indexedFiles: List<Pair<File, Long>>?,
    deepScanning: Boolean,
    onOpenFolder: (String) -> Unit,
    onDeleteFile: (String) -> Unit,
) {
    val cleanRoot = remember(rootPath) { rootPath.trimEnd('/') }
    var currentPath by remember(cleanRoot) { mutableStateOf(cleanRoot) }
    var selectedFile by remember(currentPath) { mutableStateOf<TreemapNode?>(null) }

    val nodes = remember(currentPath, indexedFiles) {
        buildTreemapNodes(currentPath, indexedFiles.orEmpty())
    }
    val totalInView = remember(nodes) { nodes.sumOf { it.size }.coerceAtLeast(1L) }

    // GPU-only spring zoom when drilling into or out of a folder
    val zoomProgress = remember { Animatable(1f) }
    LaunchedEffect(currentPath) {
        if (MotionPrefs.enabled) {
            zoomProgress.snapTo(0.92f)
            zoomProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 440f),
            )
        } else {
            zoomProgress.snapTo(1f)
        }
    }

    val atRoot = currentPath == cleanRoot
    val displayLabel = remember(currentPath, cleanRoot) {
        if (currentPath == cleanRoot) "Internal Storage"
        else currentPath.removePrefix(cleanRoot).trimStart('/').ifEmpty { "Internal Storage" }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header bar: Back pill + current folder + total size + Open in Files
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!atRoot) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(CronosBlue.copy(alpha = 0.20f))
                        .border(0.8.dp, CronosCyan.copy(alpha = 0.35f), RoundedCornerShape(9.dp))
                        .bounceClick(pressedScale = 0.90f) {
                            val parent = File(currentPath).parent?.trimEnd('/') ?: cleanRoot
                            currentPath = if (parent.length < cleanRoot.length) cleanRoot else parent
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Up", tint = CronosCyan, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${formatBytes(totalInView)} • Tap block to zoom or inspect",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(GlassWhite.copy(alpha = 0.08f))
                    .bounceClick(pressedScale = 0.93f) { onOpenFolder(currentPath) }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Open", style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        if (deepScanning && nodes.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Mapping storage blocks…", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
            }
        } else if (nodes.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Text("No files indexed in this folder.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        } else {
            // Interactive GPU-rendered 120Hz Treemap Canvas
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF0A0D14))
                    .border(0.8.dp, GlassWhite.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                    .padding(4.dp)
                    .graphicsLayer {
                        val s = zoomProgress.value
                        scaleX = s
                        scaleY = s
                        alpha = ((s - 0.85f) / 0.15f).coerceIn(0f, 1f)
                    },
            ) {
                val density = LocalDensity.current
                val widthPx = with(density) { maxWidth.toPx() }
                val heightPx = with(density) { maxHeight.toPx() }
                val gapPx = with(density) { 3.dp.toPx() }

                val tiles = remember(nodes, widthPx, heightPx) {
                    layoutTreemap(nodes, 0f, 0f, widthPx, heightPx)
                }

                tiles.forEach { tile ->
                    val wPx = (tile.w - gapPx).coerceAtLeast(2f)
                    val hPx = (tile.h - gapPx).coerceAtLeast(2f)
                    val wDp = with(density) { wPx.toDp() }
                    val hDp = with(density) { hPx.toDp() }
                    val share = tile.node.size.toFloat() / totalInView.toFloat()
                    val accent = treemapAccent(tile.node, share)
                    val isSelected = selectedFile?.path == tile.node.path && !tile.node.isDir

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(tile.x.roundToInt(), tile.y.roundToInt()) }
                            .size(width = wDp, height = hDp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        accent.copy(alpha = if (isSelected) 0.48f else 0.30f),
                                        accent.copy(alpha = if (isSelected) 0.28f else 0.14f),
                                    ),
                                ),
                            )
                            .border(
                                width = if (isSelected) 1.4.dp else 0.8.dp,
                                color = accent.copy(alpha = if (isSelected) 0.95f else 0.45f),
                                shape = RoundedCornerShape(8.dp),
                            )
                            .bounceClick(enabled = !tile.node.isOther, pressedScale = 0.95f) {
                                if (tile.node.isDir) {
                                    selectedFile = null
                                    currentPath = tile.node.path
                                } else {
                                    selectedFile = if (isSelected) null else tile.node
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        if (wDp >= 44.dp && hDp >= 26.dp) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (tile.node.isDir && wDp >= 58.dp) {
                                        Icon(
                                            Icons.Rounded.Folder,
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(12.dp),
                                        )
                                        Spacer(Modifier.width(3.dp))
                                    }
                                    Text(
                                        text = tile.node.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (hDp >= 38.dp) {
                                    Text(
                                        text = formatBytes(tile.node.size),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = accent,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Animated action strip when a file block is tapped
        AnimatedVisibility(
            visible = selectedFile != null,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically(),
        ) {
            val picked = selectedFile ?: return@AnimatedVisibility
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GlassWhite.copy(alpha = 0.06f))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.28f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = picked.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatBytes(picked.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = CronosCyan,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Danger.copy(alpha = 0.16f))
                        .border(0.8.dp, Danger.copy(alpha = 0.40f), RoundedCornerShape(9.dp))
                        .bounceClick(pressedScale = 0.92f) {
                            onDeleteFile(picked.path)
                            selectedFile = null
                        }
                        .padding(horizontal = 9.dp, vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = Danger, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Delete", style = MaterialTheme.typography.labelSmall, color = Danger, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

private fun buildTreemapNodes(
    dirPath: String,
    indexedFiles: List<Pair<File, Long>>,
): List<TreemapNode> {
    val prefix = if (dirPath.endsWith("/")) dirPath else "$dirPath/"
    val dirSizes = HashMap<String, Long>()
    val directFiles = ArrayList<TreemapNode>()

    for ((file, size) in indexedFiles) {
        if (size <= 0L) continue
        val path = file.absolutePath
        if (!path.startsWith(prefix)) continue
        val rel = path.substring(prefix.length)
        val slash = rel.indexOf('/')
        if (slash < 0) {
            directFiles.add(TreemapNode(name = rel, path = path, size = size, isDir = false))
        } else {
            val childDir = rel.substring(0, slash)
            dirSizes[childDir] = (dirSizes[childDir] ?: 0L) + size
        }
    }

    val all = ArrayList<TreemapNode>(dirSizes.size + directFiles.size)
    dirSizes.forEach { (name, size) ->
        all.add(TreemapNode(name = name, path = "$prefix$name", size = size, isDir = true))
    }
    all.addAll(directFiles)
    all.sortByDescending { it.size }

    val total = all.sumOf { it.size }
    if (total <= 0L) return emptyList()

    val maxTiles = 14
    val minShare = 0.015
    val kept = ArrayList<TreemapNode>()
    var otherBytes = 0L
    var otherCount = 0

    for (node in all) {
        if (kept.size < maxTiles && node.size.toDouble() / total.toDouble() >= minShare) {
            kept.add(node)
        } else {
            otherBytes += node.size
            otherCount++
        }
    }
    if (otherBytes > 0L) {
        kept.add(
            TreemapNode(
                name = if (otherCount == 1) "1 small item" else "$otherCount small items",
                path = "$prefix.other",
                size = otherBytes,
                isDir = false,
                isOther = true,
            ),
        )
    }
    return kept
}

private fun layoutTreemap(
    nodes: List<TreemapNode>,
    x: Float,
    y: Float,
    w: Float,
    h: Float,
): List<TreemapTile> {
    if (nodes.isEmpty() || w <= 1f || h <= 1f) return emptyList()
    if (nodes.size == 1) return listOf(TreemapTile(nodes[0], x, y, w, h))

    val total = nodes.sumOf { it.size }.toDouble()
    if (total <= 0.0) return emptyList()

    // Find balanced split index closest to half the total weight
    val half = total / 2.0
    var acc = 0.0
    var split = 1
    for (i in nodes.indices) {
        acc += nodes[i].size.toDouble()
        if (acc >= half) {
            split = (i + 1).coerceIn(1, nodes.size - 1)
            break
        }
    }

    val first = nodes.subList(0, split)
    val second = nodes.subList(split, nodes.size)
    val firstRatio = (first.sumOf { it.size }.toDouble() / total).toFloat().coerceIn(0.05f, 0.95f)

    return if (w >= h) {
        val w1 = w * firstRatio
        layoutTreemap(first, x, y, w1, h) + layoutTreemap(second, x + w1, y, w - w1, h)
    } else {
        val h1 = h * firstRatio
        layoutTreemap(first, x, y, w, h1) + layoutTreemap(second, x, y + h1, w, h - h1)
    }
}

private fun treemapAccent(node: TreemapNode, share: Float): Color {
    if (node.isOther) return Color(0xFF64748B)
    if (node.isDir) return if (share >= 0.35f) Color(0xFFF97316) else CronosBlue
    val ext = node.name.substringAfterLast('.', "").lowercase()
    return when {
        share >= 0.30f -> Warning
        ext in setOf("zip", "7z", "rar", "pkg", "tar", "gz", "tgz", "xz", "zst", "bz2") -> CronosCyan
        ext in setOf("apk", "xapk", "apks") -> Success
        ext in setOf("mp4", "mkv", "mov", "webm", "avi", "mp3", "flac", "wav") -> Color(0xFFA855F7)
        else -> Color(0xFF38BDF8)
    }
}
