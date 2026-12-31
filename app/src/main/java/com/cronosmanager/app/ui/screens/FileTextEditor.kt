package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.CronosSquishSwitch
import java.io.FileInputStream
import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.ui.components.LocalChromeVisibilityHost
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.FileItem
import com.cronosmanager.app.data.PrivilegedFileAccess
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.cronosDockEnter
import com.cronosmanager.app.ui.components.cronosDockExit
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.Charset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.cronosmanager.app.ui.theme.Ink
import com.cronosmanager.app.ui.theme.IsLightTheme

private const val EDITOR_MAX_BYTES = 512L * 1024L
private const val LARGE_CHUNK_BYTES = 256 * 1024
private const val HIGHLIGHT_MAX_CHARS = 120_000
private const val MAX_UNDO_STEPS = 80
private const val UNDO_CHAR_BUDGET = 4_000_000
private const val UNDO_GROUP_WINDOW_MS = 850L

private enum class TextEncoding(val label: String, val charset: Charset, val bom: ByteArray = ByteArray(0)) {
    Utf8("UTF-8", Charsets.UTF_8),
    Utf8Bom("UTF-8 BOM", Charsets.UTF_8, byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())),
    Utf16Le("UTF-16 LE", Charsets.UTF_16LE, byteArrayOf(0xFF.toByte(), 0xFE.toByte())),
    Utf16Be("UTF-16 BE", Charsets.UTF_16BE, byteArrayOf(0xFE.toByte(), 0xFF.toByte())),
    Latin1("ISO-8859-1", Charsets.ISO_8859_1),
}

private data class TextLoadResult(
    val text: String,
    val totalBytes: Long,
    val largeMode: Boolean,
    val totalChunks: Int,
    val encoding: TextEncoding,
    val looksBinary: Boolean,
)

/**
 * Inspects the first 4 KB of a local file to decide whether an extensionless or unknown
 * game config file is actually plain text (UTF-8 or UTF-16).
 */
internal fun sniffFileIsText(file: File): Boolean {
    if (!file.isFile || !file.canRead()) return false
    val len = file.length()
    if (len == 0L) return true
    if (len > 32L * 1024L * 1024L) return false
    val sampleSize = minOf(len, 4096L).toInt()
    val buf = ByteArray(sampleSize)
    val read = runCatching {
        file.inputStream().use { it.read(buf) }
    }.getOrDefault(-1)
    if (read <= 0) return false
    val sample = if (read == sampleSize) buf else buf.copyOf(read)
    return sniffBytesIsText(sample)
}

internal fun sniffUriIsText(context: Context, uri: Uri, sizeHint: Long = 0L): Boolean {
    if (sizeHint > 32L * 1024L * 1024L) return false
    val buf = ByteArray(4096)
    val read = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            var offset = 0
            while (offset < buf.size) {
                val n = input.read(buf, offset, buf.size - offset)
                if (n <= 0) break
                offset += n
            }
            offset
        } ?: -1
    }.getOrDefault(-1)
    if (read < 0) return false
    if (read == 0) return true
    return sniffBytesIsText(if (read == buf.size) buf else buf.copyOf(read))
}

internal fun sniffBytesIsText(sample: ByteArray): Boolean {
    if (sample.isEmpty()) return true
    if (sample.size >= 4) {
        val b0 = sample[0].toInt() and 0xFF
        val b1 = sample[1].toInt() and 0xFF
        val b2 = sample[2].toInt() and 0xFF
        val b3 = sample[3].toInt() and 0xFF
        if ((b0 == 0x50 && b1 == 0x4B) ||
            (b0 == 0x7F && b1 == 0x45 && b2 == 0x4C && b3 == 0x46) ||
            (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) ||
            (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) ||
            (b0 == 0x25 && b1 == 0x50 && b2 == 0x44 && b3 == 0x46) ||
            (b0 == 0x52 && b1 == 0x61 && b2 == 0x72 && b3 == 0x21) ||
            (b0 == 0x37 && b1 == 0x7A && b2 == 0xBC && b3 == 0xAF) ||
            (b0 == 0x1F && b1 == 0x8B) ||
            (b0 == 0x64 && b1 == 0x65 && b2 == 0x78 && b3 == 0x0A)
        ) {
            return false
        }
    }

    if (sample.size >= 2 &&
        ((sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte()) ||
            (sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte()))
    ) {
        return true
    }

    if (sample.size >= 8) {
        var oddZero = 0
        var evenText = 0
        var pairs = 0
        var idx = 0
        while (idx + 1 < minOf(sample.size, 256)) {
            val lo = sample[idx].toInt() and 0xFF
            val hi = sample[idx + 1].toInt() and 0xFF
            if (hi == 0) oddZero++
            if (lo == 9 || lo == 10 || lo == 13 || lo in 32..126) evenText++
            pairs++
            idx += 2
        }
        if (pairs > 0 && oddZero * 100 / pairs >= 80 && evenText * 100 / pairs >= 80) {
            return true
        }
    }

    return !looksBinaryBytes(sample)
}

private fun looksBinaryBytes(bytes: ByteArray): Boolean {
    if (bytes.isEmpty()) return false
    val checkLen = minOf(bytes.size, 4096)
    var controlCount = 0
    for (i in 0 until checkLen) {
        val b = bytes[i].toInt() and 0xFF
        if (b == 0) return true
        if (b < 0x09 || (b in 0x0E..0x1F && b != 0x1B)) {
            controlCount++
        }
    }
    return controlCount * 100 / checkLen > 12
}

private fun detectEncoding(bytes: ByteArray): TextEncoding {
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return TextEncoding.Utf8Bom
    }
    if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
        return TextEncoding.Utf16Le
    }
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return TextEncoding.Utf16Be
    }
    if (bytes.size >= 8) {
        val sample = minOf(bytes.size, 256)
        var oddZero = 0
        var evenPrintable = 0
        var pairs = 0
        var i = 0
        while (i + 1 < sample) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt() and 0xFF
            if (hi == 0) oddZero++
            if (lo == 9 || lo == 10 || lo == 13 || lo in 32..126) evenPrintable++
            pairs++
            i += 2
        }
        if (pairs > 0 && oddZero * 100 / pairs >= 80 && evenPrintable * 100 / pairs >= 80) {
            return TextEncoding.Utf16Le
        }
    }
    return TextEncoding.Utf8
}

private fun decodeWithEncoding(bytes: ByteArray, encoding: TextEncoding): String {
    val start = when {
        encoding == TextEncoding.Utf8Bom && bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> 3
        encoding == TextEncoding.Utf16Le && bytes.size >= 2 &&
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> 2
        encoding == TextEncoding.Utf16Be && bytes.size >= 2 &&
            bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> 2
        else -> 0
    }
    return String(bytes, start, (bytes.size - start).coerceAtLeast(0), encoding.charset)
}

private fun fileSizeOf(context: Context, item: FileItem): Long {
    if (!SafStorage.isSaf(item.path)) {
        val f = File(item.path)
        return if (f.isFile && f.canRead()) f.length() else item.size
    }
    if (item.size > 0L) return item.size
    return runCatching {
        context.contentResolver.openAssetFileDescriptor(Uri.parse(item.path), "r")?.use { it.length } ?: 0L
    }.getOrDefault(0L)
}

private fun readTextSlice(
    context: Context,
    item: FileItem,
    chunkIndex: Int,
    forcedEncoding: TextEncoding?,
): Result<TextLoadResult> = runCatching {
    val totalSize = fileSizeOf(context, item)
    var isLarge = totalSize > EDITOR_MAX_BYTES
    var totalChunks = if (isLarge) {
        ((totalSize + LARGE_CHUNK_BYTES - 1L) / LARGE_CHUNK_BYTES).toInt().coerceAtLeast(1)
    } else {
        1
    }
    val safeIndex = chunkIndex.coerceIn(0, totalChunks - 1)
    val offset = safeIndex.toLong() * LARGE_CHUNK_BYTES.toLong()

    val bytes: ByteArray = if (!SafStorage.isSaf(item.path)) {
        val file = File(item.path)
        if (PrivilegedFileAccess.supports(item.path) && !file.canRead()) {
            if (!isLarge) {
                PrivilegedFileAccess.read(item.path).getOrThrow()
            } else {
                val length = (totalSize - offset).coerceAtLeast(0L).coerceAtMost(LARGE_CHUNK_BYTES.toLong()).toInt()
                PrivilegedFileAccess.readRange(item.path, offset, length).getOrThrow()
            }
        } else {
            if (!isLarge) {
                val maxEditable = EDITOR_MAX_BYTES.toInt()
                val cap = maxEditable + 1
                val raw = FileInputStream(file).use { input ->
                    val out = ByteArrayOutputStream(minOf(cap, 64 * 1024))
                    val buf = ByteArray(16 * 1024)
                    var totalRead = 0
                    while (totalRead < cap) {
                        val n = input.read(buf, 0, minOf(buf.size, cap - totalRead))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        totalRead += n
                    }
                    out.toByteArray()
                }
                if (raw.size > maxEditable) {
                    isLarge = true
                    totalChunks = 1
                    raw.copyOf(minOf(raw.size, LARGE_CHUNK_BYTES))
                } else {
                    raw
                }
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
                val maxEditable = EDITOR_MAX_BYTES.toInt()
                val cap = maxEditable + 1
                val out = ByteArrayOutputStream(minOf(cap, 64 * 1024))
                val buf = ByteArray(16 * 1024)
                var totalRead = 0
                while (totalRead < cap) {
                    val n = input.read(buf, 0, minOf(buf.size, cap - totalRead))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    totalRead += n
                }
                val raw = out.toByteArray()
                if (raw.size > maxEditable) {
                    isLarge = true
                    totalChunks = 1
                    raw.copyOf(minOf(raw.size, LARGE_CHUNK_BYTES))
                } else {
                    raw
                }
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

    val encoding = forcedEncoding ?: detectEncoding(bytes)
    val binary = encoding != TextEncoding.Utf16Le && encoding != TextEncoding.Utf16Be && looksBinaryBytes(bytes)
    val decoded = decodeWithEncoding(bytes, encoding)
    val actualTotal = if (totalSize <= 0L) bytes.size.toLong() else totalSize
    TextLoadResult(
        text = decoded,
        totalBytes = actualTotal,
        largeMode = isLarge,
        totalChunks = totalChunks,
        encoding = encoding,
        looksBinary = binary,
    )
}

private fun writeEditableText(
    context: Context,
    item: FileItem,
    content: String,
    encoding: TextEncoding,
): Result<Unit> = runCatching {
    val body = content.toByteArray(encoding.charset)
    val bytes = if (encoding.bom.isNotEmpty()) encoding.bom + body else body
    if (SafStorage.isSaf(item.path)) {
        val uri = Uri.parse(item.path)
        val resolver = context.contentResolver
        val output = runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
            ?: runCatching { resolver.openOutputStream(uri, "rwt") }.getOrNull()
            ?: runCatching { resolver.openOutputStream(uri, "w") }.getOrNull()
            ?: throw IllegalStateException("This storage does not allow writing to this file.")
        output.use {
            it.write(bytes)
            it.flush()
        }
    } else if (PrivilegedFileAccess.supports(item.path) && !File(item.path).canWrite()) {
        PrivilegedFileAccess.write(item.path, bytes).getOrThrow()
    } else {
        File(item.path).writeBytes(bytes)
    }
}

private val CODE_EXTENSIONS = setOf(
    "kt", "kts", "java", "rs", "py", "js", "jsx", "ts", "tsx",
    "c", "cc", "cpp", "h", "hpp", "go", "sh", "bash", "zsh",
    "gradle", "groovy", "css", "scss", "sql", "dart", "swift",
)

private val CODE_KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "enum", "sealed", "data",
    "return", "if", "else", "when", "for", "while", "do", "try", "catch", "finally",
    "import", "package", "private", "public", "internal", "protected", "override",
    "suspend", "inline", "const", "companion", "true", "false", "null", "this", "super",
    "fn", "let", "mut", "pub", "struct", "impl", "trait", "match", "use", "mod", "async", "await",
    "def", "from", "as", "with", "yield", "lambda", "None", "True", "False", "pass", "break", "continue",
    "function", "export", "default", "new", "switch", "case", "throw", "typeof", "void", "static", "final",
    "select", "where", "insert", "update", "delete", "create", "table", "drop", "join",
)

private val XML_HIGHLIGHT_EXTS = setOf("xml", "html", "htm", "svg", "plist")
private val JSON_KEY_REGEX = Regex("\"([^\"\\\\]|\\\\.)*\"\\s*:")
private val JSON_STRING_REGEX = Regex(":\\s*\"([^\"\\\\]|\\\\.)*\"")
private val JSON_LITERAL_REGEX = Regex("""\b(true|false|null)\b""")
private val JSON_NUMBER_REGEX = Regex("""(?<=[:\[,\s])-?\d+(\.\d+)?([eE][+-]?\d+)?""")
private val XML_COMMENT_REGEX = Regex("""<!--[\s\S]*?-->""")
private val XML_TAG_REGEX = Regex("""</?[A-Za-z0-9_:\-]+""")
private val XML_STRING_REGEX = Regex("\"[^\"]*\"")

private val EDITOR_COMMENT_STYLE = SpanStyle(color = Color(0xFF6B7B93))
private val EDITOR_SECTION_STYLE = SpanStyle(color = Color(0xFF35D6FF), fontWeight = FontWeight.Bold)
private val EDITOR_KEY_STYLE = SpanStyle(color = Color(0xFF93C5FD))
private val EDITOR_STRING_STYLE = SpanStyle(color = Color(0xFF86EFAC))
private val EDITOR_NUMBER_STYLE = SpanStyle(color = Color(0xFFFBBF24))
private val EDITOR_TAG_STYLE = SpanStyle(color = Color(0xFFC084FC), fontWeight = FontWeight.Medium)
private val EDITOR_ADDED_STYLE = SpanStyle(color = Color(0xFF4ADE80), background = Color(0x204ADE80))
private val EDITOR_REMOVED_STYLE = SpanStyle(color = Color(0xFFF87171), background = Color(0x20F87171))
private val EDITOR_WARN_STYLE = SpanStyle(color = Color(0xFFFBBF24), fontWeight = FontWeight.Bold)
private val EDITOR_ERR_STYLE = SpanStyle(color = Color(0xFFF87171), fontWeight = FontWeight.Bold)

private class ConfigSyntaxTransformation(
    private val fileName: String,
    private val findQuery: String,
    private val useRegex: Boolean,
    private val activeMatchRange: IntRange?,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.length > HIGHLIGHT_MAX_CHARS) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val highlighted = buildAnnotatedString {
            append(raw)

            val commentStyle = EDITOR_COMMENT_STYLE
            val sectionStyle = EDITOR_SECTION_STYLE
            val keyStyle = EDITOR_KEY_STYLE
            val stringStyle = EDITOR_STRING_STYLE
            val numberStyle = EDITOR_NUMBER_STYLE
            val tagStyle = EDITOR_TAG_STYLE
            val addedStyle = EDITOR_ADDED_STYLE
            val removedStyle = EDITOR_REMOVED_STYLE
            val warnStyle = EDITOR_WARN_STYLE
            val errStyle = EDITOR_ERR_STYLE

            when {
                ext == "json" -> {
                    JSON_KEY_REGEX.findAll(raw).forEach { m ->
                        addStyle(keyStyle, m.range.first, m.range.last)
                    }
                    JSON_STRING_REGEX.findAll(raw).forEach { m ->
                        val q = raw.indexOf('"', m.range.first)
                        if (q >= 0) addStyle(stringStyle, q, m.range.last + 1)
                    }
                    JSON_LITERAL_REGEX.findAll(raw).forEach { m ->
                        addStyle(tagStyle, m.range.first, m.range.last + 1)
                    }
                    JSON_NUMBER_REGEX.findAll(raw).forEach { m ->
                        addStyle(numberStyle, m.range.first, m.range.last + 1)
                    }
                }
                ext in XML_HIGHLIGHT_EXTS -> {
                    XML_COMMENT_REGEX.findAll(raw).forEach { m ->
                        addStyle(commentStyle, m.range.first, m.range.last + 1)
                    }
                    XML_TAG_REGEX.findAll(raw).forEach { m ->
                        addStyle(tagStyle, m.range.first, m.range.last + 1)
                    }
                    XML_STRING_REGEX.findAll(raw).forEach { m ->
                        addStyle(stringStyle, m.range.first, m.range.last + 1)
                    }
                }
                ext == "diff" || ext == "patch" -> {
                    var pos = 0
                    while (pos < raw.length) {
                        val nl = raw.indexOf('\n', pos)
                        val end = if (nl < 0) raw.length else nl
                        when {
                            raw.startsWith("@@", pos) -> addStyle(sectionStyle, pos, end)
                            raw.startsWith("+++", pos) || raw.startsWith("---", pos) -> addStyle(keyStyle, pos, end)
                            raw.startsWith("+", pos) -> addStyle(addedStyle, pos, end)
                            raw.startsWith("-", pos) -> addStyle(removedStyle, pos, end)
                        }
                        if (nl < 0) break
                        pos = nl + 1
                    }
                }
                ext == "md" || ext == "markdown" -> {
                    var pos = 0
                    var inFence = false
                    while (pos < raw.length) {
                        val nl = raw.indexOf('\n', pos)
                        val end = if (nl < 0) raw.length else nl
                        val line = raw.substring(pos, end)
                        val trimmed = line.trimStart()
                        when {
                            trimmed.startsWith("```") -> {
                                inFence = !inFence
                                addStyle(tagStyle, pos, end)
                            }
                            inFence -> addStyle(stringStyle, pos, end)
                            trimmed.startsWith("#") -> addStyle(sectionStyle, pos, end)
                            trimmed.startsWith(">") -> addStyle(commentStyle, pos, end)
                            else -> {
                                var i = pos
                                while (i < end) {
                                    if (raw[i] == '`') {
                                        val close = raw.indexOf('`', i + 1)
                                        if (close in (i + 1) until end) {
                                            addStyle(stringStyle, i, close + 1)
                                            i = close + 1
                                            continue
                                        }
                                    }
                                    i++
                                }
                            }
                        }
                        if (nl < 0) break
                        pos = nl + 1
                    }
                }
                ext == "log" -> {
                    var pos = 0
                    while (pos < raw.length) {
                        val nl = raw.indexOf('\n', pos)
                        val end = if (nl < 0) raw.length else nl
                        val line = raw.substring(pos, end)
                        when {
                            line.contains("FATAL", true) || line.contains("ERROR", true) || line.contains("Exception") || line.contains(" E/") ->
                                addStyle(errStyle, pos, end)
                            line.contains("WARN", true) || line.contains(" W/") ->
                                addStyle(warnStyle, pos, end)
                            line.contains("INFO", true) || line.contains(" I/") ->
                                addStyle(keyStyle, pos, end)
                            line.contains("DEBUG", true) || line.contains("TRACE", true) || line.contains(" D/") ->
                                addStyle(commentStyle, pos, end)
                        }
                        if (nl < 0) break
                        pos = nl + 1
                    }
                }
                ext in CODE_EXTENSIONS -> {
                    val hashComment = ext in setOf("py", "sh", "bash", "zsh")
                    val n = raw.length
                    var i = 0
                    while (i < n) {
                        val c = raw[i]
                        when {
                            c == '/' && i + 1 < n && raw[i + 1] == '/' -> {
                                val start = i
                                val nl = raw.indexOf('\n', i + 2)
                                i = if (nl < 0) n else nl
                                addStyle(commentStyle, start, i)
                            }
                            c == '/' && i + 1 < n && raw[i + 1] == '*' -> {
                                val start = i
                                val close = raw.indexOf("*/", i + 2)
                                i = if (close < 0) n else close + 2
                                addStyle(commentStyle, start, i)
                            }
                            hashComment && c == '#' -> {
                                val start = i
                                val nl = raw.indexOf('\n', i + 1)
                                i = if (nl < 0) n else nl
                                addStyle(commentStyle, start, i)
                            }
                            c == '"' && i + 2 < n && raw[i + 1] == '"' && raw[i + 2] == '"' -> {
                                val start = i
                                val close = raw.indexOf("\"\"\"", i + 3)
                                i = if (close < 0) n else close + 3
                                addStyle(stringStyle, start, i)
                            }
                            c == '\'' && ext == "rs" -> {
                                val start = i
                                when {
                                    i + 2 < n && raw[i + 1] != '\\' && raw[i + 2] == '\'' -> {
                                        i += 3
                                        addStyle(stringStyle, start, i)
                                    }
                                    i + 3 < n && raw[i + 1] == '\\' && raw[i + 3] == '\'' -> {
                                        i += 4
                                        addStyle(stringStyle, start, i)
                                    }
                                    else -> {
                                        i++
                                        while (i < n && (raw[i].isLetterOrDigit() || raw[i] == '_')) i++
                                        addStyle(keyStyle, start, i)
                                    }
                                }
                            }
                            c == '"' || c == '\'' -> {
                                val quote = c
                                val start = i
                                i++
                                while (i < n && raw[i] != '\n') {
                                    if (raw[i] == '\\' && i + 1 < n) {
                                        i += 2
                                        continue
                                    }
                                    if (raw[i] == quote) {
                                        i++
                                        break
                                    }
                                    i++
                                }
                                addStyle(stringStyle, start, i)
                            }
                            c.isDigit() && (i == 0 || (!raw[i - 1].isLetterOrDigit() && raw[i - 1] != '_')) -> {
                                val start = i
                                i++
                                while (i < n && (raw[i].isLetterOrDigit() || raw[i] == '.' || raw[i] == '_')) i++
                                addStyle(numberStyle, start, i)
                            }
                            c.isLetter() || c == '_' -> {
                                val start = i
                                i++
                                while (i < n && (raw[i].isLetterOrDigit() || raw[i] == '_')) i++
                                val word = raw.substring(start, i)
                                if (word in CODE_KEYWORDS) {
                                    addStyle(tagStyle, start, i)
                                } else if (word.length >= 2 && word[0].isUpperCase() && word.any { it.isLowerCase() }) {
                                    addStyle(sectionStyle, start, i)
                                }
                            }
                            else -> i++
                        }
                    }
                }
                else -> {
                    var lineStart = 0
                    while (lineStart < raw.length) {
                        val nl = raw.indexOf('\n', lineStart)
                        val lineEnd = if (nl < 0) raw.length else nl
                        val line = raw.substring(lineStart, lineEnd)
                        val trimmed = line.trimStart()
                        when {
                            trimmed.startsWith("#") || trimmed.startsWith(";") || trimmed.startsWith("//") -> {
                                addStyle(commentStyle, lineStart, lineEnd)
                            }
                            trimmed.startsWith("[") && trimmed.trimEnd().endsWith("]") -> {
                                addStyle(sectionStyle, lineStart, lineEnd)
                            }
                            else -> {
                                val eq = line.indexOf('=')
                                if (eq > 0) {
                                    addStyle(keyStyle, lineStart, lineStart + eq)
                                    val valPart = line.substring(eq + 1).trim()
                                    if (valPart.equals("true", true) || valPart.equals("false", true)) {
                                        addStyle(tagStyle, lineStart + eq + 1, lineEnd)
                                    } else if (valPart.toDoubleOrNull() != null) {
                                        addStyle(numberStyle, lineStart + eq + 1, lineEnd)
                                    } else if (valPart.startsWith("\"") || valPart.startsWith("'")) {
                                        addStyle(stringStyle, lineStart + eq + 1, lineEnd)
                                    }
                                }
                            }
                        }
                        if (nl < 0) break
                        lineStart = nl + 1
                    }
                }
            }

            if (findQuery.isNotEmpty()) {
                val matchBg = SpanStyle(background = Color(0x55FBBF24), color = TextPrimary)
                val activeBg = SpanStyle(background = Color(0xCC35D6FF), color = Color(0xFF090909), fontWeight = FontWeight.Bold)
                findAllRanges(raw, findQuery, useRegex).take(400).forEach { r ->
                    val style = if (activeMatchRange == r) activeBg else matchBg
                    addStyle(style, r.first, (r.last + 1).coerceAtMost(raw.length))
                }
            }
        }
        return TransformedText(highlighted, OffsetMapping.Identity)
    }
}

private fun findAllRanges(text: String, query: String, useRegex: Boolean): List<IntRange> {
    if (query.isEmpty()) return emptyList()
    return if (useRegex) {
        runCatching {
            Regex(query, RegexOption.IGNORE_CASE).findAll(text).map { it.range }.filter { !it.isEmpty() }.toList()
        }.getOrDefault(emptyList())
    } else {
        val out = ArrayList<IntRange>()
        var start = 0
        while (start <= text.length - query.length) {
            val found = text.indexOf(query, start, ignoreCase = true)
            if (found < 0) break
            out.add(found until (found + query.length))
            start = found + query.length.coerceAtLeast(1)
        }
        out
    }
}

@Composable
fun FileTextEditor(
    item: FileItem,
    onSaved: () -> Unit,
    onError: (String) -> Unit,
    onCompare: ((FileItem) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var originalText by remember(item.path) { mutableStateOf("") }
    var editorValue by remember(item.path) { mutableStateOf(TextFieldValue("")) }
    var loading by remember(item.path) { mutableStateOf(true) }
    var saving by remember(item.path) { mutableStateOf(false) }
    var loadError by remember(item.path) { mutableStateOf<String?>(null) }
    var largeMode by remember(item.path) { mutableStateOf(false) }
    var looksBinary by remember(item.path) { mutableStateOf(false) }
    var totalBytes by remember(item.path) { mutableLongStateOf(0L) }
    var chunkIndex by remember(item.path) { mutableIntStateOf(0) }
    var totalChunks by remember(item.path) { mutableIntStateOf(1) }
    var encoding by remember(item.path) { mutableStateOf(TextEncoding.Utf8) }
    var forcedEncoding by remember(item.path) { mutableStateOf<TextEncoding?>(null) }

    val chromeHost = LocalChromeVisibilityHost.current
    DisposableEffect(chromeHost, item.path) {
        val token = Any()
        chromeHost?.acquire(token)
        onDispose { chromeHost?.release(token) }
    }

    var wordWrap by remember { mutableStateOf(true) }
    var showLineNumbers by remember { mutableStateOf(true) }
    var fontSizeSp by remember { mutableFloatStateOf(13.5f) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var useRegex by remember { mutableStateOf(false) }
    var matchIndex by remember { mutableIntStateOf(0) }
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showGotoSheet by remember { mutableStateOf(false) }
    var gotoLineInput by remember { mutableStateOf("") }
    var showEncodingSheet by remember { mutableStateOf(false) }
    var showUnsavedSheet by remember { mutableStateOf(false) }

    val undoStack = remember(item.path) { mutableStateListOf<String>() }
    val redoStack = remember(item.path) { mutableStateListOf<String>() }
    var lastUndoPushAt by remember(item.path) { mutableLongStateOf(0L) }
    var undoTotalChars by remember(item.path) { mutableIntStateOf(0) }

    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()

    val isDirty = !largeMode && editorValue.text != originalText
    val lineCount = remember(editorValue.text) {
        if (editorValue.text.isEmpty()) 1 else editorValue.text.count { it == '\n' } + 1
    }
    val matches = remember(editorValue.text, findQuery, useRegex) {
        findAllRanges(editorValue.text, findQuery, useRegex)
    }
    val safeMatchIdx = if (matches.isEmpty()) 0 else matchIndex.coerceIn(0, matches.lastIndex)
    val activeMatch = matches.getOrNull(safeMatchIdx)

    fun pushTextEdit(next: TextFieldValue) {
        val oldText = editorValue.text
        val newText = next.text
        if (newText != oldText) {
            val now = System.currentTimeMillis()
            val deltaLen = kotlin.math.abs(newText.length - oldText.length)
            val addedNewline = deltaLen == 1 && newText.length > oldText.length &&
                (next.selection.start > 0 && newText.getOrNull(next.selection.start - 1) == '\n')
            val isWordBreak = deltaLen == 1 && newText.length > oldText.length &&
                (next.selection.start > 0 && newText.getOrNull(next.selection.start - 1) == ' ')
            val shouldStartNewGroup = undoStack.isEmpty() ||
                deltaLen > 1 ||
                addedNewline ||
                isWordBreak ||
                (now - lastUndoPushAt) > UNDO_GROUP_WINDOW_MS
            if (shouldStartNewGroup) {
                while (undoStack.size >= MAX_UNDO_STEPS || (undoStack.isNotEmpty() && undoTotalChars + oldText.length > UNDO_CHAR_BUDGET)) {
                    val dropped = undoStack.removeAt(0)
                    undoTotalChars = (undoTotalChars - dropped.length).coerceAtLeast(0)
                }
                undoStack.add(oldText)
                undoTotalChars += oldText.length
            }
            lastUndoPushAt = now
            redoStack.clear()
        }
        editorValue = next
    }

    fun performUndo() {
        if (undoStack.isEmpty()) return
        redoStack.add(editorValue.text)
        val prev = undoStack.removeAt(undoStack.lastIndex)
        undoTotalChars = (undoTotalChars - prev.length).coerceAtLeast(0)
        lastUndoPushAt = 0L
        editorValue = TextFieldValue(prev, TextRange(prev.length))
    }

    fun performRedo() {
        if (redoStack.isEmpty()) return
        undoStack.add(editorValue.text)
        undoTotalChars += editorValue.text.length
        val next = redoStack.removeAt(redoStack.lastIndex)
        lastUndoPushAt = 0L
        editorValue = TextFieldValue(next, TextRange(next.length))
    }

    fun requestClose() {
        if (saving) return
        if (isDirty) showUnsavedSheet = true else onDismiss()
    }

    fun saveNow(closeAfter: Boolean = false) {
        if (loading || saving || loadError != null || largeMode) return
        saving = true
        val updated = editorValue.text
        val enc = encoding
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                writeEditableText(context, item, updated, enc)
            }
            saving = false
            result
                .onSuccess {
                    originalText = updated
                    onSaved()
                    if (closeAfter) onDismiss()
                }
                .onFailure { onError(it.message ?: "Could not save changes.") }
        }
    }

    fun jumpToLine(lineNumber: Int) {
        val target = lineNumber.coerceIn(1, lineCount)
        val text = editorValue.text
        var offset = 0
        var cur = 1
        while (cur < target && offset < text.length) {
            val nl = text.indexOf('\n', offset)
            if (nl < 0) break
            offset = nl + 1
            cur++
        }
        editorValue = editorValue.copy(selection = TextRange(offset))
        val approxFraction = (target - 1).toFloat() / lineCount.coerceAtLeast(1).toFloat()
        scope.launch {
            vScroll.animateScrollTo((vScroll.maxValue * approxFraction).toInt())
        }
    }

    fun jumpToMatch(delta: Int) {
        if (matches.isEmpty()) return
        val nextIdx = (safeMatchIdx + delta + matches.size) % matches.size
        matchIndex = nextIdx
        val range = matches[nextIdx]
        editorValue = editorValue.copy(selection = TextRange(range.first, range.last + 1))
        val lineOfMatch = editorValue.text.substring(0, range.first).count { it == '\n' } + 1
        val approxFraction = (lineOfMatch - 1).toFloat() / lineCount.coerceAtLeast(1).toFloat()
        scope.launch {
            vScroll.animateScrollTo((vScroll.maxValue * approxFraction).toInt())
        }
    }

    BackHandler(enabled = true) { requestClose() }

    LaunchedEffect(item.path, chunkIndex, forcedEncoding) {
        loading = true
        loadError = null
        val result = withContext(Dispatchers.IO) { readTextSlice(context, item, chunkIndex, forcedEncoding) }
        result
            .onSuccess { res ->
                originalText = res.text
                editorValue = TextFieldValue(res.text)
                totalBytes = res.totalBytes
                largeMode = res.largeMode
                totalChunks = res.totalChunks
                encoding = res.encoding
                looksBinary = res.looksBinary
                undoStack.clear()
                redoStack.clear()
                undoTotalChars = 0
                lastUndoPushAt = 0L
                vScroll.scrollTo(0)
            }
            .onFailure { loadError = it.message ?: "Could not read this file as text." }
        loading = false
    }

    val syntaxVisual = remember(item.name, findQuery, useRegex, activeMatch) {
        ConfigSyntaxTransformation(
            fileName = item.name,
            findQuery = findQuery,
            useRegex = useRegex,
            activeMatchRange = activeMatch,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(if (AppPrefs.amoled && !IsLightTheme) Color.Black else Ink)
            .pointerInput(Unit) { detectTapGestures(onTap = { }) }
            .safeDrawingPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditorIconBtn(
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                desc = "Back",
                onClick = { requestClose() },
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildString {
                        append(formatBytes(totalBytes))
                        if (largeMode) append(" · Read-only")
                        else if (saving) append(" · Saving…")
                        else if (isDirty) append(" · Unsaved")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isDirty) Warning else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (largeMode && totalChunks > 1) {
                StatusPill(text = "${chunkIndex + 1}/$totalChunks", color = CronosCyan)
                Spacer(Modifier.width(4.dp))
            }
            if (!largeMode && (undoStack.isNotEmpty() || redoStack.isNotEmpty())) {
                EditorIconBtn(
                    icon = Icons.Rounded.Undo,
                    desc = "Undo",
                    enabled = undoStack.isNotEmpty(),
                    onClick = { performUndo() },
                )
                Spacer(Modifier.width(4.dp))
                EditorIconBtn(
                    icon = Icons.Rounded.Redo,
                    desc = "Redo",
                    enabled = redoStack.isNotEmpty(),
                    onClick = { performRedo() },
                )
                Spacer(Modifier.width(4.dp))
            }
            EditorIconBtn(
                icon = Icons.Rounded.Search,
                desc = "Find",
                tint = if (showFindBar) CronosCyan else TextPrimary,
                onClick = { showFindBar = !showFindBar },
            )
            if (!largeMode) {
                Spacer(Modifier.width(4.dp))
                EditorIconBtn(
                    icon = Icons.Rounded.Save,
                    desc = "Save",
                    tint = if (isDirty) Success else TextSecondary,
                    enabled = !loading && !saving && loadError == null && isDirty,
                    onClick = { saveNow(closeAfter = false) },
                )
            }
            Spacer(Modifier.width(2.dp))
            IconButton(onClick = { showOptionsSheet = true }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "Editor options", tint = TextPrimary, modifier = Modifier.size(20.dp))
            }
        }

        AnimatedVisibility(
            visible = showFindBar,
            enter = cronosDockEnter(),
            exit = cronosDockExit(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .liquidGlass(16.dp)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it; matchIndex = 0 },
                        placeholder = { Text("Search text…", color = TextSecondary, fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    GlassChip(text = ".*", selected = useRegex) { useRegex = !useRegex; matchIndex = 0 }
                    EditorIconBtn(Icons.Rounded.KeyboardArrowUp, "Previous", enabled = matches.isNotEmpty()) { jumpToMatch(-1) }
                    EditorIconBtn(Icons.Rounded.KeyboardArrowDown, "Next", enabled = matches.isNotEmpty()) { jumpToMatch(1) }
                }
                if (!largeMode) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = replaceQuery,
                            onValueChange = { replaceQuery = it },
                            placeholder = { Text("Replace with…", color = TextSecondary, fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        GlassChip(text = "Replace", selected = activeMatch != null) {
                            val r = activeMatch ?: return@GlassChip
                            val replaced = editorValue.text.replaceRange(r.first, r.last + 1, replaceQuery)
                            pushTextEdit(TextFieldValue(replaced, TextRange(r.first + replaceQuery.length)))
                        }
                        GlassChip(text = "All", selected = matches.isNotEmpty()) {
                            if (findQuery.isEmpty() || matches.isEmpty()) return@GlassChip
                            val replaced = if (useRegex) {
                                runCatching {
                                    Regex(findQuery, RegexOption.IGNORE_CASE).replace(editorValue.text, replaceQuery)
                                }.getOrDefault(editorValue.text)
                            } else {
                                editorValue.text.replace(findQuery, replaceQuery, ignoreCase = true)
                            }
                            pushTextEdit(TextFieldValue(replaced))
                        }
                    }
                }
                Text(
                    text = if (findQuery.isEmpty()) "Type to search" else if (matches.isEmpty()) "0 matches" else "${safeMatchIdx + 1} of ${matches.size} matches",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (matches.isNotEmpty()) CronosCyan else TextSecondary,
                )
            }
        }

        if (looksBinary) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Warning.copy(alpha = 0.12f))
                    .border(0.8.dp, Warning.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = Warning, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "This looks like a binary file — saving edits may corrupt it.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Warning,
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (IsLightTheme) Color.White.copy(alpha = 0.85f) else Color(0xFF0C0C0C))
                .border(
                    0.7.dp,
                    glassHairlineColor(0.07f),
                    RoundedCornerShape(16.dp),
                )
                .padding(horizontal = 10.dp, vertical = 10.dp),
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
                    val textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Normal,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.52f).sp,
                    )
                    val baseMod = Modifier.fillMaxSize().verticalScroll(vScroll)
                    Text(
                        text = editorValue.text,
                        modifier = if (wordWrap) baseMod else baseMod.horizontalScroll(hScroll),
                        softWrap = wordWrap,
                        style = textStyle,
                    )
                }
                else -> {
                    val codeStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = TextPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Normal,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.52f).sp,
                    )
                    val gutterText = remember(lineCount, showLineNumbers) {
                        if (!showLineNumbers) ""
                        else (1..lineCount).joinToString("\n")
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(vScroll),
                    ) {
                        if (showLineNumbers && !wordWrap) {
                            Text(
                                text = gutterText,
                                style = codeStyle.copy(
                                    color = TextSecondary.copy(alpha = 0.42f),
                                    textAlign = TextAlign.End,
                                ),
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        val fieldMod = Modifier.weight(1f).let { m ->
                            if (wordWrap) m else m.horizontalScroll(hScroll)
                        }
                        BasicTextField(
                            value = editorValue,
                            onValueChange = { pushTextEdit(it) },
                            modifier = fieldMod,
                            textStyle = codeStyle,
                            cursorBrush = SolidColor(CronosCyan),
                            visualTransformation = syntaxVisual,
                        )
                    }
                }
            }
        }

        if (largeMode && totalChunks > 1) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SecondaryButton(
                    text = "Previous part",
                    modifier = Modifier.weight(1f),
                    enabled = !loading && chunkIndex > 0,
                    onClick = { chunkIndex = (chunkIndex - 1).coerceAtLeast(0) },
                )
                SecondaryButton(
                    text = "Next part",
                    modifier = Modifier.weight(1f),
                    enabled = !loading && chunkIndex < totalChunks - 1,
                    onClick = { chunkIndex = (chunkIndex + 1).coerceAtMost(totalChunks - 1) },
                )
            }
        }
    }

    if (showOptionsSheet) {
        CronosBottomSheet(onDismissRequest = { showOptionsSheet = false }, glow = CronosCyan) {
            Text("Editor options", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text("$lineCount lines · ${encoding.label}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassWhite.copy(alpha = 0.05f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Wrap long lines", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text("Fits text neatly inside the screen", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                }
                CronosSquishSwitch(checked = wordWrap, onCheckedChange = { wordWrap = it })
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassWhite.copy(alpha = 0.05f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Line numbers", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text(
                        text = if (wordWrap) "Shown when line wrapping is off" else "Shows line numbers beside code",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                    )
                }
                CronosSquishSwitch(checked = showLineNumbers, onCheckedChange = { showLineNumbers = it })
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassWhite.copy(alpha = 0.05f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Text size", style = MaterialTheme.typography.titleSmall, color = TextPrimary, modifier = Modifier.weight(1f))
                GlassChip(text = "A−") { fontSizeSp = (fontSizeSp - 1.5f).coerceAtLeast(10f) }
                Spacer(Modifier.width(8.dp))
                Text("${fontSizeSp.toInt()}sp", style = MaterialTheme.typography.labelMedium, color = CronosCyan, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                GlassChip(text = "A+") { fontSizeSp = (fontSizeSp + 1.5f).coerceAtMost(22f) }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Go to line", Modifier.weight(1f)) {
                    showOptionsSheet = false
                    gotoLineInput = ""
                    showGotoSheet = true
                }
                SecondaryButton("Encoding", Modifier.weight(1f)) {
                    showOptionsSheet = false
                    showEncodingSheet = true
                }
            }
            if (onCompare != null) {
                Spacer(Modifier.height(8.dp))
                SecondaryButton("Compare with another file", Modifier.fillMaxWidth()) {
                    showOptionsSheet = false
                    onCompare(item)
                }
            }
            Spacer(Modifier.height(10.dp))
            PrimaryButton("Done", Modifier.fillMaxWidth()) { showOptionsSheet = false }
        }
    }

    if (showGotoSheet) {
        CronosBottomSheet(onDismissRequest = { showGotoSheet = false }, glow = CronosCyan) {
            Text("Go to line", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("Enter a line number between 1 and $lineCount.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = gotoLineInput,
                onValueChange = { v -> gotoLineInput = v.filter { it.isDigit() } },
                placeholder = { Text("Line number", color = TextSecondary) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { showGotoSheet = false }
                PrimaryButton("Jump", Modifier.weight(1f), enabled = gotoLineInput.isNotEmpty()) {
                    gotoLineInput.toIntOrNull()?.let { jumpToLine(it) }
                    showGotoSheet = false
                }
            }
        }
    }

    if (showEncodingSheet) {
        CronosBottomSheet(onDismissRequest = { showEncodingSheet = false }, glow = CronosCyan) {
            Text("Text encoding", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("Re-open file with a different charset (useful for Windows UTF-16LE game configs).", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(10.dp))
            TextEncoding.entries.forEach { enc ->
                val active = enc == encoding
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(if (active) CronosBlue.copy(alpha = 0.22f) else GlassWhite.copy(alpha = 0.05f))
                        .bounceClick(pressedScale = 0.97f) {
                            forcedEncoding = enc
                            showEncodingSheet = false
                        }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = enc.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (active) TextPrimary else TextSecondary,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (active) Text("Active", style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showUnsavedSheet) {
        CronosBottomSheet(onDismissRequest = { showUnsavedSheet = false }, glow = Warning) {
            Text("Unsaved changes", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("Save your edits to ${item.name} before closing?", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Discard", Modifier.weight(1f)) {
                    showUnsavedSheet = false
                    onDismiss()
                }
                PrimaryButton("Save & Close", Modifier.weight(1.2f)) {
                    showUnsavedSheet = false
                    saveNow(closeAfter = true)
                }
            }
        }
    }
}

@Composable
private fun EditorIconBtn(
    icon: ImageVector,
    desc: String,
    tint: Color = TextPrimary,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (enabled) GlassWhite.copy(alpha = 0.07f) else Color.Transparent)
            .bounceClick(enabled = enabled, pressedScale = 0.90f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = if (enabled) tint else TextSecondary.copy(alpha = 0.35f),
            modifier = Modifier.size(18.dp),
        )
    }
}
