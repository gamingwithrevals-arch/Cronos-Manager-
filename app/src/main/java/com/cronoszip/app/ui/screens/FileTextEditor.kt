package com.cronoszip.app.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronoszip.app.data.AppPrefs
import com.cronoszip.app.data.FileItem
import com.cronoszip.app.data.PrivilegedFileAccess
import com.cronoszip.app.data.SafStorage
import com.cronoszip.app.ui.components.PrimaryButton
import com.cronoszip.app.ui.components.SecondaryButton
import com.cronoszip.app.ui.components.StatusPill
import com.cronoszip.app.ui.theme.CronosCyan
import com.cronoszip.app.ui.theme.TextPrimary
import com.cronoszip.app.ui.theme.TextSecondary
import com.cronoszip.app.util.formatBytes
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Files up to 512 KB open in full Edit + Save mode; larger files stream in 256 KB read-only chunks. */
private const val EDITOR_MAX_BYTES = 512L * 1024L
private const val LARGE_CHUNK_BYTES = 256 * 1024

private data class TextLoadResult(
    val text: String,
    val totalBytes: Long,
    val largeMode: Boolean,
    val totalChunks: Int,
)

private fun fileSizeOf(context: Context, item: FileItem): Long {
    if (!SafStorage.isSaf(item.path)) {
        val f = File(item.path)
        return if (f.isFile) f.length() else item.size
    }
    if (item.size > 0L) return item.size
    return runCatching {
        context.contentResolver.openAssetFileDescriptor(Uri.parse(item.path), "r")?.use { it.length } ?: 0L
    }.getOrDefault(0L)
}

private fun readTextSlice(context: Context, item: FileItem, chunkIndex: Int): Result<TextLoadResult> = runCatching {
    val totalSize = fileSizeOf(context, item)
    val isLarge = totalSize > EDITOR_MAX_BYTES
    val totalChunks = if (isLarge) {
        ((totalSize + LARGE_CHUNK_BYTES - 1L) / LARGE_CHUNK_BYTES).toInt().coerceAtLeast(1)
    } else {
        1
    }
    val safeIndex = chunkIndex.coerceIn(0, totalChunks - 1)
    val offset = safeIndex.toLong() * LARGE_CHUNK_BYTES.toLong()

    val bytes: ByteArray = if (!SafStorage.isSaf(item.path)) {
        if (PrivilegedFileAccess.supports(item.path)) {
            if (!isLarge) {
                PrivilegedFileAccess.read(item.path).getOrThrow()
            } else {
                val length = (totalSize - offset).coerceAtLeast(0L).coerceAtMost(LARGE_CHUNK_BYTES.toLong()).toInt()
                PrivilegedFileAccess.readRange(item.path, offset, length).getOrThrow()
            }
        } else {
            val file = File(item.path)
            if (!isLarge) {
                file.readBytes()
            } else {
                RandomAccessFile(file, "r").use { raf ->
                    val remaining = (raf.length() - offset).coerceAtLeast(0L)
                    val toRead = remaining.coerceAtMost(LARGE_CHUNK_BYTES.toLong()).toInt()
                    val buf = ByteArray(toRead)
                    raf.seek(offset)
                    raf.readFully(buf)
                    buf
                }
            }
        }
    } else {
        val uri = Uri.parse(item.path)
        context.contentResolver.openInputStream(uri)?.use { input ->
            if (!isLarge) {
                input.readBytes()
            } else {
                var skipped = 0L
                while (skipped < offset) {
                    val s = input.skip(offset - skipped)
                    if (s <= 0L) {
                        if (input.read() == -1) break
                        skipped += 1L
                    } else {
                        skipped += s
                    }
                }
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var totalRead = 0
                while (totalRead < LARGE_CHUNK_BYTES) {
                    val n = input.read(buf, 0, minOf(buf.size, LARGE_CHUNK_BYTES - totalRead))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    totalRead += n
                }
                out.toByteArray()
            }
        } ?: throw IllegalStateException("Could not open this file.")
    }

    TextLoadResult(
        text = String(bytes, Charsets.UTF_8),
        totalBytes = totalSize,
        largeMode = isLarge,
        totalChunks = totalChunks,
    )
}

private fun writeEditableText(context: Context, item: FileItem, content: String): Result<Unit> = runCatching {
    val bytes = content.toByteArray(Charsets.UTF_8)
    if (SafStorage.isSaf(item.path)) {
        val uri = Uri.parse(item.path)
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IllegalStateException("This storage does not allow writing to this file.")
        output.use {
            it.write(bytes)
            it.flush()
        }
    } else if (PrivilegedFileAccess.supports(item.path)) {
        PrivilegedFileAccess.write(item.path, bytes).getOrThrow()
    } else {
        File(item.path).writeBytes(bytes)
    }
}

/**
 * Full-screen Text & Config Editor + Large Text Viewer (>512 KB chunked streaming).
 */
@Composable
fun FileTextEditor(
    item: FileItem,
    onSaved: () -> Unit,
    onError: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember(item.path) { mutableStateOf("") }
    var loading by remember(item.path) { mutableStateOf(true) }
    var saving by remember(item.path) { mutableStateOf(false) }
    var loadError by remember(item.path) { mutableStateOf<String?>(null) }
    var largeMode by remember(item.path) { mutableStateOf(false) }
    var totalBytes by remember(item.path) { mutableLongStateOf(0L) }
    var chunkIndex by remember(item.path) { mutableIntStateOf(0) }
    var totalChunks by remember(item.path) { mutableIntStateOf(1) }
    val scrollState = rememberScrollState()

    BackHandler(enabled = true) {
        if (!saving) onDismiss()
    }

    LaunchedEffect(item.path, chunkIndex) {
        loading = true
        loadError = null
        val result = withContext(Dispatchers.IO) { readTextSlice(context, item, chunkIndex) }
        result
            .onSuccess { res ->
                text = res.text
                totalBytes = res.totalBytes
                largeMode = res.largeMode
                totalChunks = res.totalChunks
                scrollState.scrollTo(0)
            }
            .onFailure { loadError = it.message ?: "Could not read this file as text." }
        loading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (AppPrefs.amoled) Color.Black else Color(0xFF070B12))
            .pointerInput(Unit) { detectTapGestures(onTap = { }) }
            .safeDrawingPadding()
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (largeMode) "LARGE TEXT VIEWER · ${formatBytes(totalBytes)}" else "TEXT & CONFIG EDITOR",
                    style = MaterialTheme.typography.labelSmall,
                    color = CronosCyan,
                    letterSpacing = 1.2.sp,
                )
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (largeMode && totalChunks > 1) {
                Spacer(Modifier.width(8.dp))
                StatusPill(text = "Part ${chunkIndex + 1}/$totalChunks", color = CronosCyan)
            }
            IconButton(onClick = { if (!saving) onDismiss() }) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = TextPrimary)
            }
        }
        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .liquidGlass(20.dp)
                .padding(12.dp),
        ) {
            when {
                loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
                loadError != null -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = loadError.orEmpty(),
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                largeMode -> SelectionContainer {
                    Text(
                        text = text,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState),
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = TextPrimary,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                        ),
                    )
                }
                else -> BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(scrollState),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    ),
                    cursorBrush = SolidColor(CronosCyan),
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        if (largeMode) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (totalChunks > 1) {
                    SecondaryButton(
                        text = "Prev 256 KB",
                        modifier = Modifier.weight(1f),
                        enabled = !loading && chunkIndex > 0,
                        onClick = { chunkIndex = (chunkIndex - 1).coerceAtLeast(0) },
                    )
                    SecondaryButton(
                        text = "Next 256 KB",
                        modifier = Modifier.weight(1f),
                        enabled = !loading && chunkIndex < totalChunks - 1,
                        onClick = { chunkIndex = (chunkIndex + 1).coerceAtMost(totalChunks - 1) },
                    )
                }
                PrimaryButton(
                    text = "Close",
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SecondaryButton(
                    text = "Cancel",
                    modifier = Modifier.weight(1f),
                    onClick = { if (!saving) onDismiss() },
                )
                PrimaryButton(
                    text = if (saving) "Saving…" else "Save changes",
                    modifier = Modifier.weight(1f),
                    enabled = !loading && !saving && loadError == null,
                    onClick = {
                        saving = true
                        val updated = text
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                writeEditableText(context, item, updated)
                            }
                            saving = false
                            result
                                .onSuccess {
                                    onSaved()
                                    onDismiss()
                                }
                                .onFailure { onError(it.message ?: "Could not save changes.") }
                        }
                    },
                )
            }
        }
    }
}
