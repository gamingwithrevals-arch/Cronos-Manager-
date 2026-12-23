package com.cronosmanager.app.ui.viewer

import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.CronosBottomSheet
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.clickable
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.ui.components.BackCircle
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.screens.liquidGlass
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.CronosManagerTheme
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.cronosmanager.app.ui.theme.Ink
import com.cronosmanager.app.ui.theme.IsLightTheme

class PdfViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        setContent {
            CronosManagerTheme {
                PdfViewerScreen(path = path, onBack = { finish() })
            }
        }
    }

    companion object {
        const val EXTRA_PATH = "path"
    }
}

private data class RenderedPage(val image: ImageBitmap, val aspect: Float)

private class PdfSession(
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer,
    val pageCount: Int,
) {
    val closed = AtomicBoolean(false)
    val cache = LruCache<Int, RenderedPage>(if (Runtime.getRuntime().maxMemory() < 256L * 1024L * 1024L) 4 else 6)

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        cache.evictAll()
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

@Composable
private fun PdfViewerScreen(path: String, onBack: () -> Unit) {
    val file = remember(path) { File(path) }
    val renderExecutor = remember(path) { Executors.newSingleThreadExecutor() }
    val renderDispatcher = remember(renderExecutor) { renderExecutor.asCoroutineDispatcher() }
    var session by remember(path) { mutableStateOf<PdfSession?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var nightInvert by remember { mutableStateOf(false) }
    var showJumpDialog by remember { mutableStateOf(false) }
    var jumpInput by remember { mutableStateOf("") }
    val invertFilter = remember {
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
        withContext(renderDispatcher) {
            runCatching {
                if (!file.isFile) throw IllegalStateException("PDF file not found.")
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                PdfSession(pfd, renderer, renderer.pageCount)
            }.onSuccess {
                session = it
            }.onFailure {
                error = it.message ?: "Could not open this PDF."
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(when { IsLightTheme -> Ink; AppPrefs.amoled -> Color.Black; else -> Color(0xFF070B12) })
            .safeDrawingPadding()
            .padding(horizontal = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackCircle(onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("PDF VIEWER", style = MaterialTheme.typography.labelSmall, color = CronosCyan, letterSpacing = 1.3.sp)
                Text(
                    text = file.name.ifBlank { "Document.pdf" },
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val total = session?.pageCount ?: 0
            IconButton(onClick = { nightInvert = !nightInvert }) {
                Icon(
                    imageVector = if (nightInvert) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                    contentDescription = if (nightInvert) "Standard PDF colors" else "Night invert mode",
                    tint = if (nightInvert) CronosCyan else TextPrimary,
                )
            }
            if (total > 0) {
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier.clickable {
                        jumpInput = currentPage.toString()
                        showJumpDialog = true
                    },
                ) {
                    StatusPill(text = "$currentPage / $total", color = CronosCyan)
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .liquidGlass(20.dp)
                .clip(RoundedCornerShape(20.dp))
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4f)
                        scale = nextScale
                        offset = if (nextScale > 1.02f) {
                            Offset(offset.x + pan.x, offset.y + pan.y)
                        } else {
                            Offset.Zero
                        }
                    }
                },
        ) {
            val activeSession = session
            when {
                error != null -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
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
                            translationX = offset.x
                            translationY = offset.y
                        },
                    contentPadding = PaddingValues(10.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(activeSession.pageCount, key = { it }) { pageIndex ->
                        PdfPageView(
                            session = activeSession,
                            pageIndex = pageIndex,
                            renderDispatcher = renderDispatcher,
                            colorFilter = if (nightInvert) invertFilter else null,
                        )
                    }
                }
            }
        }

        val totalPages = session?.pageCount ?: 0
        if (totalPages > 1) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SecondaryButton(
                    text = "Prev",
                    modifier = Modifier.weight(1f),
                    enabled = currentPage > 1,
                ) {
                    scope.launch { listState.animateScrollToItem((currentPage - 2).coerceAtLeast(0)) }
                }
                if (scale > 1.05f) {
                    SecondaryButton(text = "Reset zoom", modifier = Modifier.weight(1f)) {
                        scale = 1f
                        offset = Offset.Zero
                    }
                }
                SecondaryButton(
                    text = "Next",
                    modifier = Modifier.weight(1f),
                    enabled = currentPage < totalPages,
                ) {
                    scope.launch { listState.animateScrollToItem(currentPage.coerceAtMost(totalPages - 1)) }
                }
            }
        } else {
            Spacer(Modifier.height(10.dp))
        }
    }

    val totalJumpPages = session?.pageCount ?: 0
    if (showJumpDialog && totalJumpPages > 1) {
        CronosBottomSheet(onDismissRequest = { showJumpDialog = false }, glow = CronosCyan) {
            Text("Jump to page", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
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
private fun PdfPageView(
    session: PdfSession,
    pageIndex: Int,
    renderDispatcher: kotlinx.coroutines.CoroutineDispatcher,
    colorFilter: ColorFilter? = null,
) {
    val cached = session.cache.get(pageIndex)
    var rendered by remember(session, pageIndex) { mutableStateOf(cached) }

    LaunchedEffect(session, pageIndex) {
        if (rendered != null) return@LaunchedEffect
        val loaded = withContext(renderDispatcher) {
            if (session.closed.get()) return@withContext null
            session.cache.get(pageIndex) ?: try {
                session.renderer.openPage(pageIndex).use { page ->
                    val baseWidth = if (Runtime.getRuntime().maxMemory() < 256L * 1024L * 1024L) 960 else 1200
                    val ratio = (page.width.toFloat() / page.height.toFloat().coerceAtLeast(1f)).coerceIn(0.2f, 5f)
                    var targetWidth = baseWidth
                    var targetHeight = (targetWidth / ratio).toInt().coerceAtLeast(1)
                    if (targetHeight > 2600) {
                        targetHeight = 2600
                        targetWidth = (targetHeight * ratio).toInt().coerceAtLeast(1)
                    }
                    val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    RenderedPage(bmp.asImageBitmap(), ratio).also { session.cache.put(pageIndex, it) }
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
