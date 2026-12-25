package com.cronosmanager.app.ui.viewer

import java.io.ByteArrayOutputStream
import android.annotation.SuppressLint
import android.graphics.Typeface
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.GridOn
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.cronosmanager.app.ui.components.BackCircle
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class FontMeta(
    val format: String,
    val family: String?,
    val style: String?,
    val fullName: String?,
    val glyphs: Int?,
    val faces: Int,
    val sizeBytes: Long,
    val typeface: Typeface?,
)

private object FontInfoReader {
    private const val TRUE = 0x74727565
    private const val OTTO = 0x4F54544F
    private const val TTCF = 0x74746366
    private const val WOFF = 0x774F4646
    private const val WOF2 = 0x774F4632
    private const val MAXP = 0x6D617870
    private const val NAME = 0x6E616D65

    fun read(file: File): FontMeta? = runCatching {
        if (!file.isFile || file.length() < 12L) return null
        val size = file.length()
        val tf = runCatching { Typeface.createFromFile(file) }.getOrNull()
        RandomAccessFile(file, "r").use { raf ->
            when (raf.readInt()) {
                0x00010000, TRUE -> parseSfnt(raf, 0L, "TrueType", 1, size, tf)
                OTTO -> parseSfnt(raf, 0L, "OpenType (CFF)", 1, size, tf)
                TTCF -> {
                    raf.seek(8)
                    val count = raf.readInt().coerceAtLeast(1)
                    val first = raf.readInt().toLong() and 0xFFFFFFFFL
                    parseSfnt(raf, first, "TrueType Collection", count, size, tf)
                }
                WOFF -> FontMeta("WOFF Web Font", null, null, null, null, 1, size, tf)
                WOF2 -> FontMeta("WOFF2 Web Font", null, null, null, null, 1, size, tf)
                else -> if (tf != null) FontMeta("Font", null, null, null, null, 1, size, tf) else null
            }
        }
    }.getOrNull()

    private fun parseSfnt(
        raf: RandomAccessFile,
        base: Long,
        format: String,
        faces: Int,
        size: Long,
        tf: Typeface?,
    ): FontMeta {
        var glyphs: Int? = null
        var family: String? = null
        var style: String? = null
        var fullName: String? = null
        runCatching {
            raf.seek(base + 4)
            val numTables = raf.readUnsignedShort().coerceAtMost(512)
            var maxpOff = -1L
            var nameOff = -1L
            for (i in 0 until numTables) {
                raf.seek(base + 12 + i * 16L)
                val tag = raf.readInt()
                raf.readInt()
                val off = raf.readInt().toLong() and 0xFFFFFFFFL
                when (tag) {
                    MAXP -> maxpOff = off
                    NAME -> nameOff = off
                }
            }
            if (maxpOff >= 0 && maxpOff + 6 <= raf.length()) {
                raf.seek(maxpOff + 4)
                glyphs = raf.readUnsignedShort()
            }
            if (nameOff >= 0 && nameOff + 6 <= raf.length()) {
                raf.seek(nameOff + 2)
                val count = raf.readUnsignedShort().coerceAtMost(512)
                val stringOffset = raf.readUnsignedShort()
                val names = HashMap<Int, String>()
                for (i in 0 until count) {
                    val recOff = nameOff + 6 + i * 12L
                    if (recOff + 12 > raf.length()) break
                    raf.seek(recOff)
                    val platformId = raf.readUnsignedShort()
                    raf.readUnsignedShort()
                    raf.readUnsignedShort()
                    val nameId = raf.readUnsignedShort()
                    val len = raf.readUnsignedShort()
                    val off = raf.readUnsignedShort()
                    if (nameId !in setOf(1, 2, 4, 16, 17) || len == 0 || len > 512) continue
                    val strPos = nameOff + stringOffset + off
                    if (strPos + len > raf.length()) continue
                    val bytes = ByteArray(len)
                    raf.seek(strPos)
                    raf.readFully(bytes)
                    val decoded = when (platformId) {
                        0, 3 -> String(bytes, Charsets.UTF_16BE)
                        1 -> String(bytes, Charsets.ISO_8859_1)
                        else -> continue
                    }.trim()
                    if (decoded.isNotEmpty() && (platformId == 3 || nameId !in names)) {
                        names[nameId] = decoded
                    }
                }
                family = names[16] ?: names[1]
                style = names[17] ?: names[2]
                fullName = names[4]
            }
        }
        return FontMeta(format, family, style, fullName, glyphs, faces, size, tf)
    }
}

@Composable
fun FontViewerScreen(path: String, onClose: () -> Unit) {
    val file = remember(path) { File(path) }
    var meta by remember(path) { mutableStateOf<FontMeta?>(null) }
    var loading by remember(path) { mutableStateOf(true) }
    var sampleText by remember { mutableStateOf("The quick brown fox jumps over the lazy dog.\n0123456789 · !@#\$%&*()") }
    var previewSp by remember { mutableFloatStateOf(24f) }

    LaunchedEffect(path) {
        loading = true
        meta = withContext(Dispatchers.IO) { FontInfoReader.read(file) }
        loading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackCircle(onClick = onClose)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = meta?.fullName ?: meta?.family ?: file.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = meta?.let { m ->
                        buildList {
                            add(m.format)
                            m.style?.let { add(it) }
                            m.glyphs?.let { add("$it glyphs") }
                            add(formatBytes(m.sizeBytes))
                        }.joinToString(" · ")
                    } ?: "Font preview",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        when {
            loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
            }
            else -> {
                val activeMeta = meta
                if (activeMeta == null) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text("This file doesn't appear to be a supported font.", style = MaterialTheme.typography.bodyMedium, color = Warning)
                    }
                } else {
                val fontFamily = remember(activeMeta.typeface) {
                    activeMeta.typeface?.let { FontFamily(it) } ?: FontFamily.Default
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(GlassWhite.copy(alpha = 0.05f))
                            .border(0.8.dp, if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.09f) else Color.White.copy(alpha = 0.09f), RoundedCornerShape(18.dp))
                            .padding(16.dp),
                    ) {
                        Text(
                            text = sampleText.ifBlank { "Type sample text below…" },
                            fontFamily = fontFamily,
                            fontSize = previewSp.sp,
                            lineHeight = (previewSp * 1.35f).sp,
                            color = TextPrimary,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Size ${previewSp.toInt()}sp", style = MaterialTheme.typography.labelMedium, color = CronosCyan, modifier = Modifier.width(74.dp))
                        Slider(
                            value = previewSp,
                            onValueChange = { previewSp = it },
                            valueRange = 12f..56f,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(thumbColor = CronosCyan, activeTrackColor = CronosBlue),
                        )
                    }

                    OutlinedTextField(
                        value = sampleText,
                        onValueChange = { sampleText = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Custom preview text") },
                        maxLines = 4,
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(GlassWhite.copy(alpha = 0.04f))
                            .border(0.8.dp, if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.07f), RoundedCornerShape(18.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("SPECIMEN", style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontWeight = FontWeight.Bold)
                        Text("ABCDEFGHIJKLMNOPQRSTUVWXYZ", fontFamily = fontFamily, fontSize = 18.sp, color = TextPrimary)
                        Text("abcdefghijklmnopqrstuvwxyz", fontFamily = fontFamily, fontSize = 18.sp, color = TextPrimary)
                        Text("0123456789  ·  +-×÷=<>[]{}()", fontFamily = fontFamily, fontSize = 18.sp, color = TextSecondary)
                    }
                }
                }
            }
        }
    }
}

private enum class SvgBackdrop { Dark, Light, Checker }

private sealed interface SvgLoadState {
    data object Loading : SvgLoadState
    data class Ready(val base64: String, val sizeBytes: Long) : SvgLoadState
    data class Failed(val message: String) : SvgLoadState
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SvgViewerScreen(path: String, onClose: () -> Unit) {
    val file = remember(path) { File(path) }
    val haptics = LocalHapticFeedback.current
    var state by remember(path) { mutableStateOf<SvgLoadState>(SvgLoadState.Loading) }
    var backdrop by remember { mutableStateOf(if (IsLightTheme) SvgBackdrop.Light else SvgBackdrop.Dark) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { webViewRef?.destroy() }
            webViewRef = null
        }
    }

    LaunchedEffect(path) {
        state = withContext(Dispatchers.IO) {
            runCatching<SvgLoadState> {
                if (!file.isFile) return@runCatching SvgLoadState.Failed("SVG file not found.")
                if (file.length() > 32L * 1024L * 1024L) return@runCatching SvgLoadState.Failed("SVG files up to 32 MB are supported.")
                val raw = file.readBytes()
                val maxSvgBytes = 24 * 1024 * 1024
                val bytes = if (raw.size >= 2 && raw[0] == 0x1F.toByte() && raw[1] == 0x8B.toByte()) {
                    GZIPInputStream(raw.inputStream()).use { gz ->
                        val out = ByteArrayOutputStream(minOf(raw.size * 4, 256 * 1024))
                        val chunk = ByteArray(32 * 1024)
                        var total = 0
                        while (true) {
                            val n = gz.read(chunk)
                            if (n <= 0) break
                            total += n
                            if (total > maxSvgBytes) {
                                return@runCatching SvgLoadState.Failed("Decompressed SVG exceeds the 24 MB safety limit.")
                            }
                            out.write(chunk, 0, n)
                        }
                        out.toByteArray()
                    }
                } else {
                    if (raw.size > maxSvgBytes) {
                        return@runCatching SvgLoadState.Failed("SVG files up to 24 MB are supported.")
                    }
                    raw
                }
                val head = String(bytes, 0, minOf(bytes.size, 65536), Charsets.UTF_8)
                if (!head.contains("<svg", ignoreCase = true)) {
                    SvgLoadState.Failed("This file does not contain valid <svg> markup.")
                } else {
                    SvgLoadState.Ready(Base64.encodeToString(bytes, Base64.NO_WRAP), file.length())
                }
            }.getOrElse { SvgLoadState.Failed(it.message ?: "Could not open SVG.") }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BackCircle(onClick = onClose)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val ready = state as? SvgLoadState.Ready
                Text(
                    text = if (ready != null) "SVG Vector · ${formatBytes(ready.sizeBytes)}" else "SVG Viewer",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            if (state is SvgLoadState.Ready) {
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val vals = SvgBackdrop.entries
                        backdrop = vals[(backdrop.ordinal + 1) % vals.size]
                    },
                ) {
                    Icon(
                        imageVector = when (backdrop) {
                            SvgBackdrop.Dark -> Icons.Rounded.DarkMode
                            SvgBackdrop.Light -> Icons.Rounded.LightMode
                            SvgBackdrop.Checker -> Icons.Rounded.GridOn
                        },
                        contentDescription = "Cycle backdrop",
                        tint = CronosCyan,
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            when (val cur = state) {
                SvgLoadState.Loading -> CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                is SvgLoadState.Failed -> Text(cur.message, style = MaterialTheme.typography.bodyMedium, color = Warning, modifier = Modifier.padding(16.dp))
                is SvgLoadState.Ready -> {
                    val html = remember(cur.base64, backdrop) {
                        val bgCss = when (backdrop) {
                            SvgBackdrop.Dark -> "background:#0a0d14;"
                            SvgBackdrop.Light -> "background:#f6f8fc;"
                            SvgBackdrop.Checker -> "background-color:#d8dde6;background-image:linear-gradient(45deg,#b8c0ce 25%,transparent 25%,transparent 75%,#b8c0ce 75%,#b8c0ce),linear-gradient(45deg,#b8c0ce 25%,transparent 25%,transparent 75%,#b8c0ce 75%,#b8c0ce);background-size:24px 24px;background-position:0 0,12px 12px;"
                        }
                        """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=8,user-scalable=yes"><style>html,body{margin:0;padding:0;width:100%;height:100%;display:flex;align-items:center;justify-content:center;$bgCss}img{max-width:94vw;max-height:94vh;object-fit:contain;}</style></head><body><img src="data:image/svg+xml;base64,${cur.base64}"/></body></html>"""
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = false
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.blockNetworkLoads = true
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                settings.setSupportZoom(true)
                                webViewClient = WebViewClient()
                                webViewRef = this
                            }
                        },
                        update = { wv ->
                            if (wv.tag != html) {
                                wv.tag = html
                                wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                            }
                        },
                    )
                }
            }
        }
    }
}
