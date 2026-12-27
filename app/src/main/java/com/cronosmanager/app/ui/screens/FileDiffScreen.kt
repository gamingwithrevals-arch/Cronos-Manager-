package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.glassHairlineColor
import java.io.InputStream
import java.io.FileInputStream
import java.io.ByteArrayOutputStream
import com.cronosmanager.app.ui.components.LocalChromeVisibilityHost
import androidx.compose.runtime.DisposableEffect
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.FileItem
import com.cronosmanager.app.data.PrivilegedFileAccess
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.ScreenHeader
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.onAccentColor
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import java.io.File
import java.nio.charset.Charset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.cronosmanager.app.ui.theme.Ink
import com.cronosmanager.app.ui.theme.IsLightTheme

private const val DIFF_MAX_BYTES = 1024 * 1024
private const val DIFF_MAX_DP_LINES = 2500

private enum class DiffKind { Same, Added, Removed, Changed }

private data class DiffRow(
    val leftLine: Int?,
    val rightLine: Int?,
    val leftText: String,
    val rightText: String,
    val kind: DiffKind,
)

private data class DiffComputation(
    val rows: List<DiffRow>,
    val added: Int,
    val removed: Int,
    val changed: Int,
    val truncated: Boolean,
)

private fun readBoundedBytes(input: InputStream, limit: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(limit, 64 * 1024))
    val buf = ByteArray(32 * 1024)
    var total = 0
    while (total < limit) {
        val toRead = minOf(buf.size, limit - total)
        val n = input.read(buf, 0, toRead)
        if (n <= 0) break
        out.write(buf, 0, n)
        total += n
    }
    return out.toByteArray()
}

private fun readDiffLines(context: Context, item: FileItem): Pair<List<String>, Boolean> {
    val probeLimit = DIFF_MAX_BYTES + 1
    val raw: ByteArray = if (SafStorage.isSaf(item.path)) {
        context.contentResolver.openInputStream(Uri.parse(item.path))?.use { readBoundedBytes(it, probeLimit) }
            ?: throw IllegalStateException("Could not open ${item.name}.")
    } else {
        val file = File(item.path)
        if (PrivilegedFileAccess.supports(item.path) && !file.canRead()) {
            PrivilegedFileAccess.read(item.path).getOrThrow()
        } else {
            FileInputStream(file).use { readBoundedBytes(it, probeLimit) }
        }
    }
    val truncated = raw.size > DIFF_MAX_BYTES
    val slice = if (truncated) raw.copyOf(DIFF_MAX_BYTES) else raw
    val text = decodeTextSmart(slice).first
    val lines = text.replace("\r\n", "\n").replace("\r", "\n").split('\n')
    return lines to truncated
}

internal fun decodeTextSmart(bytes: ByteArray): Pair<String, Charset> {
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8) to Charsets.UTF_8
    }
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE) to Charsets.UTF_16LE
    }
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE) to Charsets.UTF_16BE
    }
    if (bytes.size >= 8) {
        val sample = minOf(bytes.size, 256)
        var oddZero = 0
        var evenPrintable = 0
        var pairs = 0
        var idx = 0
        while (idx + 1 < sample) {
            val lo = bytes[idx].toInt() and 0xFF
            val hi = bytes[idx + 1].toInt() and 0xFF
            if (hi == 0) oddZero++
            if (lo in 9..13 || lo in 32..126) evenPrintable++
            pairs++
            idx += 2
        }
        if (pairs > 0 && oddZero * 100 / pairs >= 80 && evenPrintable * 100 / pairs >= 80) {
            return String(bytes, Charsets.UTF_16LE) to Charsets.UTF_16LE
        }
    }
    return String(bytes, Charsets.UTF_8) to Charsets.UTF_8
}

private fun computeLineDiff(left: List<String>, right: List<String>, truncated: Boolean): DiffComputation {
    var prefix = 0
    val minLen = minOf(left.size, right.size)
    while (prefix < minLen && left[prefix] == right[prefix]) prefix++

    var suffix = 0
    while (suffix < (minLen - prefix) && left[left.size - 1 - suffix] == right[right.size - 1 - suffix]) {
        suffix++
    }

    val midA = left.subList(prefix, left.size - suffix)
    val midB = right.subList(prefix, right.size - suffix)

    val rawOps = ArrayList<DiffRow>(maxOf(left.size, right.size))
    for (i in 0 until prefix) {
        rawOps.add(DiffRow(i + 1, i + 1, left[i], right[i], DiffKind.Same))
    }

    if (midA.size.toLong() * midB.size.toLong() <= DIFF_MAX_DP_LINES.toLong() * DIFF_MAX_DP_LINES.toLong()) {
        val n = midA.size
        val m = midB.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            val aLine = midA[i]
            val rowCur = dp[i]
            val rowNext = dp[i + 1]
            for (j in m - 1 downTo 0) {
                rowCur[j] = if (aLine == midB[j]) {
                    rowNext[j + 1] + 1
                } else {
                    maxOf(rowNext[j], rowCur[j + 1])
                }
            }
        }
        var i = 0
        var j = 0
        while (i < n || j < m) {
            if (i < n && j < m && midA[i] == midB[j]) {
                rawOps.add(DiffRow(prefix + i + 1, prefix + j + 1, midA[i], midB[j], DiffKind.Same))
                i++
                j++
            } else {
                val remStart = i
                val addStart = j
                while (i < n && (j >= m || dp[i + 1][j] >= dp[i][j + 1])) {
                    if (j < m && midA[i] == midB[j]) break
                    i++
                }
                while (j < m && (i >= n || dp[i][j + 1] > dp[i + 1][j])) {
                    if (i < n && midA[i] == midB[j]) break
                    j++
                }
                val remCount = i - remStart
                val addCount = j - addStart
                val paired = minOf(remCount, addCount)
                for (k in 0 until paired) {
                    rawOps.add(
                        DiffRow(
                            leftLine = prefix + remStart + k + 1,
                            rightLine = prefix + addStart + k + 1,
                            leftText = midA[remStart + k],
                            rightText = midB[addStart + k],
                            kind = DiffKind.Changed,
                        ),
                    )
                }
                for (k in paired until remCount) {
                    rawOps.add(DiffRow(prefix + remStart + k + 1, null, midA[remStart + k], "", DiffKind.Removed))
                }
                for (k in paired until addCount) {
                    rawOps.add(DiffRow(null, prefix + addStart + k + 1, "", midB[addStart + k], DiffKind.Added))
                }
            }
        }
    } else {
        val maxMid = maxOf(midA.size, midB.size)
        for (k in 0 until maxMid) {
            val a = midA.getOrNull(k)
            val b = midB.getOrNull(k)
            when {
                a != null && b != null && a == b ->
                    rawOps.add(DiffRow(prefix + k + 1, prefix + k + 1, a, b, DiffKind.Same))
                a != null && b != null ->
                    rawOps.add(DiffRow(prefix + k + 1, prefix + k + 1, a, b, DiffKind.Changed))
                a != null ->
                    rawOps.add(DiffRow(prefix + k + 1, null, a, "", DiffKind.Removed))
                b != null ->
                    rawOps.add(DiffRow(null, prefix + k + 1, "", b, DiffKind.Added))
            }
        }
    }

    val leftTailStart = left.size - suffix
    val rightTailStart = right.size - suffix
    for (k in 0 until suffix) {
        rawOps.add(
            DiffRow(
                leftLine = leftTailStart + k + 1,
                rightLine = rightTailStart + k + 1,
                leftText = left[leftTailStart + k],
                rightText = right[rightTailStart + k],
                kind = DiffKind.Same,
            ),
        )
    }

    val added = rawOps.count { it.kind == DiffKind.Added }
    val removed = rawOps.count { it.kind == DiffKind.Removed }
    val changed = rawOps.count { it.kind == DiffKind.Changed }
    return DiffComputation(rawOps, added, removed, changed, truncated)
}

@Composable
fun FileDiffScreen(
    leftItem: FileItem,
    rightItem: FileItem,
    onDismiss: () -> Unit,
) {
    val chromeHost = LocalChromeVisibilityHost.current
    DisposableEffect(chromeHost, leftItem.path, rightItem.path) {
        val token = Any()
        chromeHost?.acquire(token)
        onDispose { chromeHost?.release(token) }
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val horizScroll = rememberScrollState()

    var loading by remember(leftItem.path, rightItem.path) { mutableStateOf(true) }
    var error by remember(leftItem.path, rightItem.path) { mutableStateOf<String?>(null) }
    var diff by remember(leftItem.path, rightItem.path) { mutableStateOf<DiffComputation?>(null) }
    var sideBySide by remember { mutableStateOf(true) }
    var changesOnly by remember { mutableStateOf(false) }
    var currentChangeCursor by remember { mutableIntStateOf(0) }

    BackHandler(enabled = true) { onDismiss() }

    LaunchedEffect(leftItem.path, rightItem.path) {
        loading = true
        error = null
        val res = withContext(Dispatchers.Default) {
            runCatching {
                val (lLines, lTrunc) = readDiffLines(context, leftItem)
                val (rLines, rTrunc) = readDiffLines(context, rightItem)
                computeLineDiff(lLines, rLines, lTrunc || rTrunc)
            }
        }
        res.onSuccess { diff = it }.onFailure { error = it.message ?: "Could not compare files." }
        loading = false
    }

    val visibleRows = remember(diff, changesOnly) {
        val all = diff?.rows.orEmpty()
        if (!changesOnly) all else all.filter { it.kind != DiffKind.Same }
    }
    val changeIndices = remember(visibleRows) {
        visibleRows.mapIndexedNotNull { idx, row -> if (row.kind != DiffKind.Same) idx else null }
    }

    fun jumpChange(delta: Int) {
        if (changeIndices.isEmpty()) return
        currentChangeCursor = (currentChangeCursor + delta + changeIndices.size) % changeIndices.size
        scope.launch { listState.animateScrollToItem(changeIndices[currentChangeCursor]) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(when { IsLightTheme -> Ink; AppPrefs.amoled -> Color.Black; else -> Color(0xFF070B12) })
            .safeDrawingPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        ScreenHeader(
            title = "Config & Text Diff",
            subtitle = "${leftItem.name}  ↔  ${rightItem.name}",
            onBack = onDismiss,
        )

        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DiffModeToggle(
                sideBySide = sideBySide,
                onSelect = { sideBySide = it },
                modifier = Modifier.weight(1f),
            )
            GlassChip(
                text = if (changesOnly) "Changes only" else "All lines",
                selected = changesOnly,
                onClick = { changesOnly = !changesOnly },
            )
        }

        diff?.let { d ->
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(14.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (d.added == 0 && d.removed == 0 && d.changed == 0) {
                    Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Success, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("Files are identical", style = MaterialTheme.typography.labelMedium, color = Success, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                } else {
                    Text("+${d.added}", style = MaterialTheme.typography.labelMedium, color = Success, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(10.dp))
                    Text("-${d.removed}", style = MaterialTheme.typography.labelMedium, color = Danger, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(10.dp))
                    Text("~${d.changed}", style = MaterialTheme.typography.labelMedium, color = Warning, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    DiffJumpBtn(Icons.Rounded.KeyboardArrowUp, "Previous change") { jumpChange(-1) }
                    Spacer(Modifier.width(6.dp))
                    DiffJumpBtn(Icons.Rounded.KeyboardArrowDown, "Next change") { jumpChange(1) }
                }
            }
            if (d.truncated) {
                Spacer(Modifier.height(4.dp))
                Text("Large file: comparing first 1 MB of each file.", style = MaterialTheme.typography.labelSmall, color = Warning)
            }
        }

        Spacer(Modifier.height(8.dp))

        if (sideBySide) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(leftItem.name, style = MaterialTheme.typography.labelSmall, color = CronosCyan, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(rightItem.name, style = MaterialTheme.typography.labelSmall, color = Success, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .liquidGlass(18.dp)
                .padding(6.dp),
        ) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.5.dp)
                }
                error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(error.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Danger)
                }
                visibleRows.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No differences found.", style = MaterialTheme.typography.bodyMedium, color = Success)
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(visibleRows, key = { idx, row -> "${row.leftLine}:${row.rightLine}:$idx" }) { _, row ->
                        if (sideBySide) {
                            SideBySideDiffRow(row = row, horizScroll = horizScroll)
                        } else {
                            UnifiedDiffRow(row = row)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SideBySideDiffRow(
    row: DiffRow,
    horizScroll: ScrollState,
) {
    val leftBg = when (row.kind) {
        DiffKind.Removed -> Danger.copy(alpha = 0.17f)
        DiffKind.Changed -> Warning.copy(alpha = 0.14f)
        else -> Color.Transparent
    }
    val rightBg = when (row.kind) {
        DiffKind.Added -> Success.copy(alpha = 0.17f)
        DiffKind.Changed -> Warning.copy(alpha = 0.14f)
        else -> Color.Transparent
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 0.5.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .background(leftBg)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            Text(
                text = row.leftLine?.toString().orEmpty(),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                color = TextSecondary.copy(alpha = 0.65f),
                modifier = Modifier.width(28.dp),
            )
            Text(
                text = row.leftText,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
                color = if (row.kind == DiffKind.Removed) Danger else TextPrimary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f).horizontalScroll(horizScroll),
            )
        }
        Box(Modifier.width(1.dp).height(18.dp).background(glassHairlineColor(0.09f)))
        Row(
            modifier = Modifier
                .weight(1f)
                .background(rightBg)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            Text(
                text = row.rightLine?.toString().orEmpty(),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                color = TextSecondary.copy(alpha = 0.65f),
                modifier = Modifier.width(28.dp),
            )
            Text(
                text = row.rightText,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp),
                color = if (row.kind == DiffKind.Added) Success else TextPrimary,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f).horizontalScroll(horizScroll),
            )
        }
    }
}

@Composable
private fun UnifiedDiffRow(row: DiffRow) {
    when (row.kind) {
        DiffKind.Same -> UnifiedLine(" ", row.leftLine, row.rightText, Color.Transparent, TextPrimary.copy(alpha = 0.82f))
        DiffKind.Removed -> UnifiedLine("-", row.leftLine, row.leftText, Danger.copy(alpha = 0.16f), Danger)
        DiffKind.Added -> UnifiedLine("+", row.rightLine, row.rightText, Success.copy(alpha = 0.16f), Success)
        DiffKind.Changed -> {
            UnifiedLine("-", row.leftLine, row.leftText, Danger.copy(alpha = 0.14f), Danger)
            UnifiedLine("+", row.rightLine, row.rightText, Success.copy(alpha = 0.14f), Success)
        }
    }
}

@Composable
private fun UnifiedLine(prefix: String, lineNo: Int?, text: String, bg: Color, fg: Color) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = lineNo?.toString().orEmpty(),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
            color = TextSecondary.copy(alpha = 0.6f),
            modifier = Modifier.width(34.dp),
        )
        Text(
            text = prefix,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
            color = fg,
            modifier = Modifier.width(14.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp),
            color = fg,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DiffJumpBtn(icon: ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(CronosBlue.copy(alpha = 0.20f))
            .bounceClick(pressedScale = 0.90f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = CronosCyan, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun DiffModeToggle(
    sideBySide: Boolean,
    onSelect: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fgSelected = onAccentColor()
    val slide by animateFloatAsState(
        targetValue = if (sideBySide) 0f else 1f,
        animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.76f, stiffness = 440f) else tween(0),
        label = "diffMode",
    )
    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(GlassWhite.copy(alpha = 0.06f))
            .border(0.8.dp, glassHairlineColor(0.10f), RoundedCornerShape(50))
            .padding(3.dp),
    ) {
        val half = maxWidth / 2
        val halfPx = with(LocalDensity.current) { half.toPx() }
        val pillBrush = remember(CronosBlue, CronosCyan) { Brush.horizontalGradient(listOf(CronosBlue, CronosCyan)) }
        Box(
            modifier = Modifier
                .width(half)
                .height(36.dp)
                .graphicsLayer { translationX = slide * halfPx }
                .clip(RoundedCornerShape(50))
                .background(pillBrush),
        )
        Row(Modifier.fillMaxWidth()) {
            listOf(true to "Side-by-Side", false to "Unified").forEach { (mode, label) ->
                val active = sideBySide == mode
                val color by animateColorAsState(
                    targetValue = if (active) fgSelected else TextSecondary,
                    animationSpec = tween(150),
                    label = "diffLabel",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(50))
                        .bounceClick(pressedScale = 0.95f) { onSelect(mode) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
