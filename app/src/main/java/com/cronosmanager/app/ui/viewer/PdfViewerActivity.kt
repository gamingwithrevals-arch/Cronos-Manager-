package com.cronosmanager.app.ui.viewer

import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.components.BackCircle
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.CronosSmokedActivityHost
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.cronosSpecularBorder
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.CronosManagerTheme
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Ink
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.pdf.PdfToolsSheet
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import com.cronosmanager.app.pdf.PdfEngine
import com.cronosmanager.app.pdf.PdfStorageBridge
import com.cronosmanager.app.util.formatBytes
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PdfViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val explicitDestDir = intent.getStringExtra(EXTRA_DEST_DIR)?.takeIf { it.isNotBlank() }
        val explicitDisplayName = intent.getStringExtra(EXTRA_DISPLAY_NAME)?.takeIf { it.isNotBlank() }
        if (path.isBlank()) {
            finish()
            return
        }
        setContent {
            CronosManagerTheme {
                CronosSmokedActivityHost {
                    PdfViewerScreen(
                        path = path,
                        explicitDestDir = explicitDestDir,
                        explicitDisplayName = explicitDisplayName,
                        onBack = { finish() },
                    )
                }
            }
        }
    }

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_DEST_DIR = "dest_dir"
        const val EXTRA_DISPLAY_NAME = "display_name"
    }
}

private enum class PdfReadingMode(val label: String) {
    Day("Original"),
    Dark("Night"),
    Sepia("Warm Sepia"),
}

private data class RenderedPage(val image: ImageBitmap, val aspect: Float)

private class PdfSession(
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer,
    val pageCount: Int,
) {
    val closed = AtomicBoolean(false)
    val cache = LruCache<String, RenderedPage>(if (Runtime.getRuntime().maxMemory() < 256L * 1024L * 1024L) 4 else 6)

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        cache.evictAll()
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

@Composable
private fun PdfViewerScreen(
    path: String,
    explicitDestDir: String? = null,
    explicitDisplayName: String? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val file = remember(path) { File(path) }
    val renderExecutor = remember(path) { Executors.newSingleThreadExecutor() }
    val renderDispatcher = remember(renderExecutor) { renderExecutor.asCoroutineDispatcher() }
    val haptics = LocalHapticFeedback.current
    var session by remember(path) { mutableStateOf<PdfSession?>(null) }
    var fileSizeBytes by remember(path) { mutableLongStateOf(0L) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var scale by remember { mutableFloatStateOf(1f) }
    var renderTier by remember { mutableIntStateOf(1) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var rotationDeg by remember { mutableFloatStateOf(0f) }
    val animatedRotation by animateFloatAsState(
        targetValue = rotationDeg,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 420f),
        label = "pdfRotate",
    )
    var readingMode by remember { mutableStateOf(PdfReadingMode.Day) }
    var chromeVisible by remember { mutableStateOf(true) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showToolkitSheet by remember { mutableStateOf(false) }
    var showCopyTextSheet by remember { mutableStateOf(false) }
    var pageCopyText by remember { mutableStateOf<String?>(null) }
    var jumpInput by remember { mutableStateOf("") }

    val darkFilter = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    -0.92f, 0f, 0f, 0f, 242f,
                    0f, -0.92f, 0f, 0f, 242f,
                    0f, 0f, -0.92f, 0f, 244f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            ),
        )
    }
    val sepiaFilter = remember {
        ColorFilter.colorMatrix(
            ColorMatrix(
                floatArrayOf(
                    0.96f, 0f, 0f, 0f, 6f,
                    0f, 0.91f, 0f, 0f, 2f,
                    0f, 0f, 0.80f, 0f, -4f,
                    0f, 0f, 0f, 1f, 0f,
                ),
            ),
        )
    }
    val activeFilter = when (readingMode) {
        PdfReadingMode.Day -> null
        PdfReadingMode.Dark -> darkFilter
        PdfReadingMode.Sepia -> sepiaFilter
    }

    // Debounced sharp zoom tier: re-renders PDF pages crisp up to 5x after pinch/zoom settles
    LaunchedEffect(scale) {
        val targetTier = when {
            scale >= 2.8f -> 3
            scale >= 1.6f -> 2
            else -> 1
        }
        if (targetTier != renderTier) {
            delay(220L)
            renderTier = targetTier
        }
    }

    val currentPage by remember {
        derivedStateOf { (listState.firstVisibleItemIndex + 1).coerceAtLeast(1) }
    }

    DisposableEffect(path) {
        onDispose {
            val active = session
            active?.closed?.set(true)
            runCatching {
                renderExecutor.execute {
                    active?.cache?.evictAll()
                    runCatching { active?.renderer?.close() }
                    runCatching { active?.pfd?.close() }
                }
            }
            renderExecutor.shutdown()
        }
    }

    LaunchedEffect(path) {
        val loaded = withContext(renderDispatcher) {
            runCatching {
                if (!file.isFile) throw IllegalStateException("PDF file not found.")
                val len = file.length().coerceAtLeast(0L)
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = try {
                    PdfRenderer(pfd)
                } catch (sec: SecurityException) {
                    runCatching { pfd.close() }
                    throw IllegalStateException("This PDF is password-protected.")
                } catch (err: Throwable) {
                    runCatching { pfd.close() }
                    throw err
                }
                len to PdfSession(pfd, renderer, renderer.pageCount)
            }
        }
        loaded.onSuccess { (len, s) ->
            fileSizeBytes = len
            session = s
        }.onFailure {
            error = it.message ?: "Could not open this PDF."
        }
    }

    val pageBg = when {
        IsLightTheme -> Ink
        AppPrefs.amoled -> Color.Black
        else -> Ink
    }

    Box(modifier = Modifier.fillMaxSize().background(pageBg)) {
        val activeSession = session
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val activePointers = event.changes.count { it.pressed }
                            if (activePointers >= 2 || scale > 1.02f) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                if (zoomChange != 1f || (scale > 1.02f && panChange != Offset.Zero)) {
                                    val nextScale = (scale * zoomChange).coerceIn(1f, 5f)
                                    scale = nextScale
                                    offset = if (nextScale > 1.02f) {
                                        Offset(offset.x + panChange.x, offset.y + panChange.y)
                                    } else {
                                        Offset.Zero
                                    }
                                    if (activePointers >= 2) {
                                        event.changes.forEach { if (it.pressed) it.consume() }
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { chromeVisible = !chromeVisible },
                        onDoubleTap = {
                            if (scale > 1.05f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.3f
                            }
                        },
                    )
                },
        ) {
            when {
                error != null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(error.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
                activeSession == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.5.dp)
                }
                activeSession.pageCount == 0 -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("This PDF has no pages.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            rotationZ = animatedRotation
                            translationX = offset.x
                            translationY = offset.y
                        },
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 86.dp,
                        bottom = 104.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(activeSession.pageCount, key = { it }) { pageIndex ->
                        PdfPageView(
                            session = activeSession,
                            pageIndex = pageIndex,
                            renderTier = renderTier,
                            renderDispatcher = renderDispatcher,
                            colorFilter = activeFilter,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(pageBg.copy(alpha = 0.82f))
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BackCircle(onClick = onBack)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = file.name.ifBlank { "Document.pdf" },
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val total = session?.pageCount ?: 0
                    Text(
                        text = if (total > 0) {
                            "${formatBytes(fileSizeBytes)} · ${readingMode.label}"
                        } else {
                            "PDF Reader"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 1,
                    )
                }
                val total = session?.pageCount ?: 0
                if (total > 0) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = total > 1) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                jumpInput = currentPage.toString()
                                showJumpDialog = true
                            },
                    ) {
                        StatusPill(text = "$currentPage / $total", color = CronosCyan)
                    }
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(onClick = { showToolsSheet = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "PDF tools",
                        tint = TextPrimary,
                    )
                }
            }
        }

        val totalPages = session?.pageCount ?: 0
        AnimatedVisibility(
            visible = chromeVisible && totalPages > 0,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            val pillShape = RoundedCornerShape(24.dp)
            val pillBg = when {
                AppPrefs.themeMode == ThemeMode.PureMaterial -> SolidSurface
                IsLightTheme -> Color(0xEAF4F7FC)
                else -> Color(0xE60B0B0B)
            }
            val pillMod = if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
                Modifier
                    .clip(pillShape)
                    .background(pillBg)
                    .border(0.8.dp, SolidSurfaceRim, pillShape)
            } else {
                Modifier
                    .clip(pillShape)
                    .background(pillBg)
                    .border(0.9.dp, cronosSpecularBorder(IsLightTheme), pillShape)
            }
            Row(
                modifier = pillMod.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (totalPages > 1) {
                    PdfToolBtn(
                        icon = Icons.Rounded.ChevronLeft,
                        desc = "Previous page",
                        enabled = currentPage > 1,
                    ) {
                        scope.launch { listState.animateScrollToItem((currentPage - 2).coerceAtLeast(0)) }
                    }
                }
                PdfToolBtn(
                    icon = Icons.Rounded.ZoomOut,
                    desc = "Zoom out",
                    enabled = scale > 1.02f,
                ) {
                    val next = (scale - 0.35f).coerceAtLeast(1f)
                    scale = next
                    if (next <= 1.02f) offset = Offset.Zero
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scale = 1f
                            offset = Offset.Zero
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${(scale * 100f).toInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (scale > 1.02f) CronosCyan else TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                PdfToolBtn(
                    icon = Icons.Rounded.ZoomIn,
                    desc = "Zoom in",
                    enabled = scale < 4.95f,
                ) {
                    scale = (scale + 0.5f).coerceAtMost(5f)
                }
                PdfToolBtn(
                    icon = when (readingMode) {
                        PdfReadingMode.Day -> Icons.Rounded.LightMode
                        PdfReadingMode.Dark -> Icons.Rounded.DarkMode
                        PdfReadingMode.Sepia -> Icons.Rounded.AutoStories
                    },
                    desc = "Reading mode",
                    tint = if (readingMode == PdfReadingMode.Day) TextPrimary else CronosCyan,
                ) {
                    val modes = PdfReadingMode.entries
                    readingMode = modes[(modes.indexOf(readingMode) + 1) % modes.size]
                }
                PdfToolBtn(
                    icon = Icons.Rounded.RotateRight,
                    desc = "Rotate page",
                ) {
                    rotationDeg += 90f
                }
                if (totalPages > 1) {
                    PdfToolBtn(
                        icon = Icons.Rounded.ChevronRight,
                        desc = "Next page",
                        enabled = currentPage < totalPages,
                    ) {
                        scope.launch { listState.animateScrollToItem(currentPage.coerceAtMost(totalPages - 1)) }
                    }
                }
            }
        }
    }

    if (showToolsSheet) {
        val total = session?.pageCount ?: 0
        CronosBottomSheet(onDismissRequest = { showToolsSheet = false }, glow = CronosCyan) {
            Text("PDF options", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(
                text = "${file.name} · ${if (total == 1) "1 page" else "$total pages"} · ${formatBytes(fileSizeBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            if (total > 1) {
                PdfSheetActionRow(Icons.Rounded.Description, "Jump to page", "Currently on page $currentPage of $total") {
                    showToolsSheet = false
                    jumpInput = currentPage.toString()
                    showJumpDialog = true
                }
            }
            PdfSheetActionRow(Icons.Rounded.Share, "Share PDF", "Send to another app or contact") {
                showToolsSheet = false
                sharePdfFile(context, file)
            }
            PdfSheetActionRow(Icons.Rounded.Print, "Print or Save as PDF", "Send to printer or export via Android Print") {
                showToolsSheet = false
                printPdfFile(context, file)
            }
            PdfSheetActionRow(Icons.Rounded.AutoStories, "PDF Toolkit", "Unlock, rotate, split, watermark, sign & more") {
                showToolsSheet = false
                showToolkitSheet = true
            }
            PdfSheetActionRow(Icons.Rounded.Description, "Copy page text", "Select and copy text from page $currentPage") {
                showToolsSheet = false
                pageCopyText = "Extracting text…"
                showCopyTextSheet = true
                scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val txt = runCatching {
                        PdfEngine.ensureInitialized(context)
                        PdfStorageBridge.withScopedWorkDir(context.cacheDir) { workDir ->
                            val staged = PdfStorageBridge.stageInputForReading(context, path, workDir)
                            PdfEngine.extractPageText(staged, currentPage)
                        }
                    }.getOrElse { "(Could not extract text: ${it.message})" }
                    pageCopyText = txt.ifBlank { "(No embedded text on this page.)" }
                }
            }
            Spacer(Modifier.height(10.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { showToolsSheet = false }
        }
    }

    if (showToolkitSheet) {
        PdfToolsSheet(
            sourceLocation = path,
            destDirLocation = explicitDestDir ?: file.parent.orEmpty(),
            displayName = explicitDisplayName ?: file.name,
            onDismiss = { showToolkitSheet = false },
        )
    }

    if (showCopyTextSheet) {
        CronosBottomSheet(onDismissRequest = { showCopyTextSheet = false }, glow = CronosCyan) {
            Text("Page $currentPage text", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            SelectionContainer {
                Text(
                    text = pageCopyText.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                )
            }
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { showCopyTextSheet = false }
        }
    }

    val totalJumpPages = session?.pageCount ?: 0
    if (showJumpDialog && totalJumpPages > 1) {
        CronosBottomSheet(onDismissRequest = { showJumpDialog = false }, glow = CronosCyan) {
            Text("Jump to page", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("Enter a page number from 1 to $totalJumpPages.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = jumpInput,
                onValueChange = { s -> jumpInput = s.filter { it.isDigit() }.take(6) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Page (1–$totalJumpPages)", color = TextSecondary) },
                singleLine = true,
            )
            Spacer(Modifier.height(14.dp))
            val parsed = jumpInput.toIntOrNull()
            val valid = parsed != null && parsed in 1..totalJumpPages
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { showJumpDialog = false }
                PrimaryButton("Go", Modifier.weight(1f), enabled = valid) {
                    val targetIdx = ((parsed ?: 1) - 1).coerceIn(0, totalJumpPages - 1)
                    showJumpDialog = false
                    scope.launch { listState.scrollToItem(targetIdx) }
                }
            }
        }
    }
}

@Composable
private fun PdfToolBtn(
    icon: ImageVector,
    desc: String,
    tint: Color = TextPrimary,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    IconButton(
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        modifier = Modifier.size(38.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = if (enabled) tint else TextSecondary.copy(alpha = 0.35f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun PdfSheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .bounceClick(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
    }
}

private fun sharePdfFile(context: Context, file: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
    }
}

private fun printPdfFile(context: Context, file: File) {
    runCatching {
        val pm = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?,
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(file.name)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .build()
                callback.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback,
            ) {
                try {
                    FileInputStream(file).use { input ->
                        FileOutputStream(destination.fileDescriptor).use { output ->
                            input.copyTo(output, 64 * 1024)
                        }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (err: Exception) {
                    callback.onWriteFailed(err.message)
                }
            }
        }
        pm.print(file.name, adapter, null)
    }
}

@Composable
private fun PdfPageView(
    session: PdfSession,
    pageIndex: Int,
    renderTier: Int,
    renderDispatcher: kotlinx.coroutines.CoroutineDispatcher,
    colorFilter: ColorFilter? = null,
) {
    val cacheKey = "$pageIndex@$renderTier"
    val initial = session.cache.get(cacheKey) ?: session.cache.get("$pageIndex@1")
    var rendered by remember(session, pageIndex) { mutableStateOf(initial) }

    LaunchedEffect(session, pageIndex, renderTier) {
        val hit = session.cache.get(cacheKey)
        if (hit != null) {
            rendered = hit
            return@LaunchedEffect
        }
        val loaded = withContext(renderDispatcher) {
            if (session.closed.get()) return@withContext null
            session.cache.get(cacheKey) ?: try {
                session.renderer.openPage(pageIndex).use { page ->
                    val lowRam = Runtime.getRuntime().maxMemory() < 256L * 1024L * 1024L
                    val baseWidth = if (lowRam) 960 else 1280
                    val zoomMul = when (renderTier) {
                        3 -> if (lowRam) 1.75f else 2.25f
                        2 -> if (lowRam) 1.4f else 1.65f
                        else -> 1f
                    }
                    val maxDim = if (lowRam) 2400 else 3600
                    val ratio = (page.width.toFloat() / page.height.toFloat().coerceAtLeast(1f)).coerceIn(0.2f, 5f)
                    var targetWidth = (baseWidth * zoomMul).toInt().coerceAtMost(maxDim)
                    var targetHeight = (targetWidth / ratio).toInt().coerceAtLeast(1)
                    if (targetHeight > maxDim) {
                        targetHeight = maxDim
                        targetWidth = (targetHeight * ratio).toInt().coerceAtLeast(1)
                    }
                    val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    RenderedPage(bmp.asImageBitmap(), ratio).also { session.cache.put(cacheKey, it) }
                }
            } catch (_: Throwable) {
                null
            }
        }
        if (loaded != null) rendered = loaded
    }

    val page = rendered
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(page?.aspect ?: 0.707f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        if (page != null) {
            Image(
                bitmap = page.image,
                contentDescription = "Page ${pageIndex + 1}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillWidth,
                colorFilter = colorFilter,
            )
        } else {
            CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
        }
    }
}
