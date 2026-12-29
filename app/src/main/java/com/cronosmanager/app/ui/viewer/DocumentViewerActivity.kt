package com.cronosmanager.app.ui.viewer

import kotlinx.coroutines.CancellationException
import android.net.Uri
import java.io.ByteArrayInputStream
import com.cronosmanager.app.docs.DocSandbox
import androidx.compose.runtime.rememberUpdatedState
import android.webkit.WebResourceResponse
import com.cronosmanager.app.docs.EpubConverter
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.docs.DirAssets
import com.cronosmanager.app.docs.DocConverter
import com.cronosmanager.app.docs.DocFormats
import com.cronosmanager.app.docs.DocKind
import com.cronosmanager.app.docs.DocResult
import com.cronosmanager.app.docs.ReadingStyle
import com.cronosmanager.app.docs.ReadingTheme
import com.cronosmanager.app.ui.components.BackCircle
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.CronosSmokedActivityHost
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.CronosManagerTheme
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Ink
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.CrashLog
import com.cronosmanager.app.util.formatBytes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pure-Kotlin Office (DOCX, XLSX, PPTX, ODT, ODS, ODP, RTF), EPUB & Markdown document viewer.
 * Zero network access, JavaScript disabled, wrapped in CronosSmokedActivityHost for frosted sheets.
 */
class DocumentViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppPrefs.load(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        if (path.isBlank()) {
            finish()
            return
        }
        setContent {
            CronosManagerTheme {
                CronosSmokedActivityHost {
                    DocumentViewerScreen(path = path, onBack = { finish() })
                }
            }
        }
    }

    companion object {
        const val EXTRA_PATH = "path"
    }
}

private data class ConvertedDocBundle(
    val result: DocResult,
    val cacheDir: File,
    val pageFiles: List<File>,
    val fileSize: Long,
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DocumentViewerScreen(path: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val file = remember(path) { File(path) }
    val light = IsLightTheme
    val pageBg = when {
        light -> Ink
        AppPrefs.amoled -> Color.Black
        else -> Ink
    }
    val readingTheme = remember(light, AppPrefs.amoled) {
        if (light) {
            ReadingTheme.Light.copy(page = "#f6f8fc")
        } else {
            ReadingTheme.Dark.copy(page = if (AppPrefs.amoled) "#000000" else "#070b12")
        }
    }

    var bundle by remember(path) { mutableStateOf<ConvertedDocBundle?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    var activePage by remember(path) { mutableIntStateOf(0) }
    var activeAnchor by remember(path) { mutableStateOf<String?>(null) }
    var textZoom by remember { mutableIntStateOf(100) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showTocSheet by remember { mutableStateOf(false) }
    var showOptionsSheet by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(path) {
        onDispose {
            runCatching { webViewRef?.destroy() }
            webViewRef = null
            bundle?.cacheDir?.let { dir -> runCatching { dir.deleteRecursively() } }
        }
    }

    LaunchedEffect(path, readingTheme.key) {
        loading = true
        error = null
        val prevDir = bundle?.cacheDir
        val loaded = withContext(Dispatchers.IO) {
            var workDir: File? = null
            try {
                if (!file.isFile) throw IllegalStateException("Document file not found.")
                val kind = DocFormats.kindOf(file.name, null)
                    ?: throw IllegalStateException("Unsupported document format.")
                if (kind == DocKind.LEGACY_OFFICE) {
                    throw IllegalStateException("Legacy binary Office format (.doc/.xls/.ppt) — open with an Office app.")
                }
                val dir = File(context.cacheDir, "doc_view_${System.nanoTime()}").apply { mkdirs() }
                workDir = dir
                val assets = DirAssets(dir)
                val converted = DocConverter.convert(file, kind, file.name, assets)
                val wide = kind == DocKind.XLSX || kind == DocKind.ODS || kind == DocKind.CSV || kind == DocKind.TSV
                val pageFiles = converted.pages.mapIndexed { idx, page ->
                    val html = ReadingStyle.wrap(
                        page = page,
                        theme = readingTheme,
                        notes = if (idx == 0) converted.notes else emptyList(),
                        wide = wide,
                    )
                    File(dir, EpubConverter.pageFile(idx)).also { it.writeText(html, Charsets.UTF_8) }
                }
                Result.success(ConvertedDocBundle(converted, dir, pageFiles, file.length()))
            } catch (e: CancellationException) {
                workDir?.let { runCatching { it.deleteRecursively() } }
                throw e
            } catch (e: Exception) {
                workDir?.let { runCatching { it.deleteRecursively() } }
                Result.failure(e)
            }
        }
        loaded.onSuccess {
            bundle = it
            activePage = activePage.coerceIn(0, (it.pageFiles.size - 1).coerceAtLeast(0))
            if (prevDir != null && prevDir != it.cacheDir) {
                withContext(Dispatchers.IO) { runCatching { prevDir.deleteRecursively() } }
            }
        }.onFailure { err ->
            CrashLog.record("DocumentViewer", err)
            error = err.message ?: "Could not open this document."
        }
        loading = false
    }

    val pages = bundle?.result?.pages.orEmpty()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBg)
            .safeDrawingPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackCircle(onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = bundle?.result?.title?.takeIf { it.isNotBlank() } ?: file.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = bundle?.let { b ->
                        "${b.result.kind.label} · ${formatBytes(b.fileSize)}"
                    } ?: "Document Viewer",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                )
            }
            if (bundle?.result?.toc?.isNotEmpty() == true) {
                IconButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); showTocSheet = true }) {
                    Icon(Icons.Rounded.List, contentDescription = "Table of contents", tint = CronosCyan)
                }
            }
            if (bundle != null) {
                IconButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); showSearch = !showSearch }) {
                    Icon(Icons.Rounded.Search, contentDescription = "Search", tint = if (showSearch) CronosCyan else TextPrimary)
                }
                IconButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); showOptionsSheet = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "Options", tint = TextPrimary)
                }
            }
        }

        AnimatedVisibility(visible = showSearch && bundle != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { q ->
                        searchQuery = q
                        webViewRef?.findAllAsync(q)
                    },
                    placeholder = { Text("Find in document…", fontSize = 12.sp, color = TextSecondary) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { webViewRef?.findNext(false) }) {
                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous", tint = TextPrimary)
                }
                IconButton(onClick = { webViewRef?.findNext(true) }) {
                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next", tint = TextPrimary)
                }
            }
        }

        if (pages.size > 1) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(pages, key = { idx, _ -> idx }) { idx, page ->
                    val picked = idx == activePage
                    GlassChip(
                        text = page.title.ifBlank { "Page ${idx + 1}" },
                        selected = picked,
                    ) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        activePage = idx
                        activeAnchor = null
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.5.dp)
                }
                error != null -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(error.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = Warning)
                }
                else -> {
                    val curBundle = bundle
                    val curFile = curBundle?.pageFiles?.getOrNull(activePage)
                    if (curBundle != null && curFile != null) {
                        val anchorSuffix = activeAnchor?.takeIf { it.isNotBlank() }?.let { "#$it" }.orEmpty()
                        val targetUrl = "${Uri.fromFile(curFile)}$anchorSuffix"
                        val bgArgb = pageBg.toArgb()
                        val latestBundle by rememberUpdatedState(curBundle)
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    setBackgroundColor(bgArgb)
                                    settings.javaScriptEnabled = false
                                    settings.allowFileAccess = true
                                    settings.allowContentAccess = false
                                    @Suppress("DEPRECATION")
                                    settings.allowFileAccessFromFileURLs = false
                                    @Suppress("DEPRECATION")
                                    settings.allowUniversalAccessFromFileURLs = false
                                    settings.blockNetworkLoads = true
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    settings.setSupportZoom(true)
                                    settings.useWideViewPort = true
                                    settings.defaultTextEncodingName = "utf-8"
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldInterceptRequest(
                                            view: WebView,
                                            req: WebResourceRequest,
                                        ): WebResourceResponse? {
                                            val u = req.url ?: return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                                            val scheme = u.scheme?.lowercase()
                                            if (scheme == "file") {
                                                val allowed = DocSandbox.resolveAllowedFile(u.toString(), latestBundle.cacheDir)
                                                if (allowed == null) {
                                                    return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                                                }
                                            } else if (scheme == "content") {
                                                return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                                            }
                                            return null
                                        }

                                        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                                            val u = req.url ?: return true
                                            return when (u.scheme?.lowercase()) {
                                                "file" -> {
                                                    val activeB = latestBundle
                                                    val allowed = DocSandbox.resolveAllowedFile(u.toString(), activeB.cacheDir) ?: return true
                                                    val matchedIdx = activeB.pageFiles.indexOfFirst {
                                                        runCatching { it.canonicalPath }.getOrNull() == allowed.path
                                                    }
                                                    if (matchedIdx >= 0) {
                                                        activePage = matchedIdx
                                                        activeAnchor = u.fragment
                                                    }
                                                    false
                                                }
                                                "about" -> !u.toString().equals("about:blank", ignoreCase = true)
                                                "http", "https", "mailto", "tel" -> {
                                                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                                    true
                                                }
                                                else -> true
                                            }
                                        }
                                    }
                                    webViewRef = this
                                }
                            },
                            update = { wv ->
                                wv.setBackgroundColor(bgArgb)
                                if (wv.settings.textZoom != textZoom) {
                                    wv.settings.textZoom = textZoom
                                }
                                if (wv.tag != targetUrl) {
                                    wv.tag = targetUrl
                                    wv.loadUrl(targetUrl)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (showTocSheet) {
        val toc = bundle?.result?.toc.orEmpty()
        CronosBottomSheet(onDismissRequest = { showTocSheet = false }, glow = CronosCyan) {
            Text("Contents", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                toc.forEach { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (entry.page == activePage) CronosBlue.copy(alpha = 0.22f) else GlassWhite.copy(alpha = 0.04f))
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activePage = entry.page.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                                activeAnchor = entry.anchor
                                showTocSheet = false
                            }
                            .padding(start = (12 + entry.depth.coerceAtMost(3) * 14).dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                    ) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (entry.page == activePage) CronosCyan else TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { showTocSheet = false }
        }
    }

    if (showOptionsSheet) {
        CronosBottomSheet(onDismissRequest = { showOptionsSheet = false }, glow = CronosCyan) {
            Text("Document options", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassWhite.copy(alpha = 0.05f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Text size", style = MaterialTheme.typography.titleSmall, color = TextPrimary, modifier = Modifier.weight(1f))
                GlassChip(text = "A−") { textZoom = (textZoom - 10).coerceAtLeast(70) }
                Spacer(Modifier.width(8.dp))
                Text("$textZoom%", style = MaterialTheme.typography.labelMedium, color = CronosCyan, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                GlassChip(text = "A+") { textZoom = (textZoom + 10).coerceAtMost(200) }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassWhite.copy(alpha = 0.05f))
                    .bounceClick(pressedScale = 0.97f) {
                        showOptionsSheet = false
                        runCatching {
                            val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "*/*"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Share, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text("Share document", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            }
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { showOptionsSheet = false }
        }
    }
}
