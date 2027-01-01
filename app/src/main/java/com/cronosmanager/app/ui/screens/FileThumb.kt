package com.cronosmanager.app.ui.screens

import java.io.ByteArrayOutputStream
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Slideshow
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.FileItem
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.util.PeIconExtractor
import com.cronosmanager.app.util.isArchive
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private enum class ThumbKind { Apk, Exe, Pdf, Epub, Image, Video, Other }

// Adaptive byte-bounded thumbnail cache (8 MB on low-RAM devices up to 24 MB on high-RAM devices)
private val thumbCacheLimitKb: Int =
    (Runtime.getRuntime().maxMemory() / 1024L / 12L).toInt().coerceIn(8 * 1024, 24 * 1024)

private val thumbCache = object : LruCache<String, ImageBitmap>(thumbCacheLimitKb) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        ((value.width.toLong() * value.height.toLong() * 4L) / 1024L).toInt().coerceAtLeast(1)
}

// Bounded negative cache so corrupt, DRM, or oversized files are not re-decoded on every scroll pass
private val failedThumbCache = LruCache<String, Boolean>(512)

fun trimFileThumbCache(evictAll: Boolean) {
    if (evictAll) {
        thumbCache.evictAll()
        failedThumbCache.evictAll()
    } else {
        thumbCache.trimToSize(thumbCacheLimitKb / 2)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private val imageThumbDispatcher = Dispatchers.IO.limitedParallelism(3)

@OptIn(ExperimentalCoroutinesApi::class)
private val heavyThumbDispatcher = Dispatchers.IO.limitedParallelism(2)

private val audioExtensions = setOf("mp3", "m4a", "flac", "ogg", "wav", "aac", "opus")
private val wordExtensions = setOf("doc", "docx", "docm", "odt", "fodt", "rtf")
private val sheetExtensions = setOf("xls", "xlsx", "xlsm", "ods", "csv", "tsv")
private val slideExtensions = setOf("ppt", "pptx", "pptm", "odp")
private val fontExtensions = setOf("ttf", "otf", "ttc", "woff", "woff2")
private val codeExtensions = setOf(
    "ini", "cfg", "conf", "config", "json", "xml", "yaml", "yml", "toml",
    "kt", "kts", "java", "rs", "py", "js", "ts", "c", "cpp", "h", "sh", "lua", "sql", "svg", "svgz",
)
private val exifExtensions = setOf("jpg", "jpeg", "heic", "webp")
private val opaqueJpegExtensions = setOf("jpg", "jpeg")
private val epubImageExtensions = setOf("jpg", "jpeg", "png", "webp")

private fun thumbKindOf(item: FileItem): ThumbKind {
    if (item.directory || item.path.startsWith("content://")) return ThumbKind.Other
    return when (item.name.substringAfterLast('.', "").lowercase()) {
        "apk" -> ThumbKind.Apk
        "exe" -> ThumbKind.Exe
        "pdf" -> ThumbKind.Pdf
        "epub" -> ThumbKind.Epub
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic" -> ThumbKind.Image
        "mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v" -> ThumbKind.Video
        else -> ThumbKind.Other
    }
}

fun hasVisualThumbPreview(item: FileItem): Boolean {
    if (item.directory || item.path.startsWith("content://")) return false
    return when (thumbKindOf(item)) {
        ThumbKind.Image, ThumbKind.Video, ThumbKind.Pdf, ThumbKind.Epub -> true
        else -> false
    }
}

fun hasIconThumbPreview(item: FileItem): Boolean {
    if (item.directory || item.path.startsWith("content://")) return false
    return when (thumbKindOf(item)) {
        ThumbKind.Apk, ThumbKind.Exe -> true
        else -> false
    }
}

private data class TypeBadgeVisual(val icon: ImageVector, val tint: Color, val bg: Color)

private fun visualFor(item: FileItem, kind: ThumbKind): TypeBadgeVisual {
    if (item.directory) {
        return TypeBadgeVisual(Icons.Rounded.Folder, CronosCyan, CronosCyan.copy(alpha = 0.14f))
    }
    val ext = item.name.substringAfterLast('.', "").lowercase()
    return when {
        kind == ThumbKind.Pdf -> TypeBadgeVisual(Icons.Rounded.PictureAsPdf, Color(0xFFFF6B6B), Color(0xFFFF6B6B).copy(alpha = 0.16f))
        kind == ThumbKind.Epub -> TypeBadgeVisual(Icons.Rounded.MenuBook, Color(0xFF34D399), Color(0xFF34D399).copy(alpha = 0.16f))
        kind == ThumbKind.Image -> TypeBadgeVisual(Icons.Rounded.Photo, Color(0xFF60A5FA), Color(0xFF60A5FA).copy(alpha = 0.16f))
        kind == ThumbKind.Video -> TypeBadgeVisual(Icons.Rounded.Movie, Color(0xFFA78BFA), Color(0xFFA78BFA).copy(alpha = 0.16f))
        isArchive(item.name) -> TypeBadgeVisual(Icons.Rounded.Archive, Color(0xFFFBBF24), Color(0xFFFBBF24).copy(alpha = 0.16f))
        ext in wordExtensions -> TypeBadgeVisual(Icons.Rounded.Description, Color(0xFF60A5FA), Color(0xFF60A5FA).copy(alpha = 0.16f))
        ext in sheetExtensions -> TypeBadgeVisual(Icons.Rounded.TableChart, Color(0xFF4ADE80), Color(0xFF4ADE80).copy(alpha = 0.16f))
        ext in slideExtensions -> TypeBadgeVisual(Icons.Rounded.Slideshow, Color(0xFFFB923C), Color(0xFFFB923C).copy(alpha = 0.16f))
        ext in fontExtensions -> TypeBadgeVisual(Icons.Rounded.FontDownload, CronosCyan, CronosCyan.copy(alpha = 0.16f))
        ext in audioExtensions -> TypeBadgeVisual(Icons.Rounded.Audiotrack, Color(0xFFF472B6), Color(0xFFF472B6).copy(alpha = 0.16f))
        ext in codeExtensions -> TypeBadgeVisual(Icons.Rounded.Code, Color(0xFF93C5FD), Color(0xFF93C5FD).copy(alpha = 0.15f))
        else -> TypeBadgeVisual(Icons.Rounded.Description, Color(0xFF9CC7FF), CronosBlue.copy(alpha = 0.16f))
    }
}

private val ThumbShape = RoundedCornerShape(10.dp)

/**
 * Shows real previews for PDFs (page 1), EPUBs (cover), Windows EXEs (PE icon), APKs (app icon),
 * images, and videos — with color-coded crisp type icons for all other files and folders.
 */
@Composable
fun FileThumb(
    item: FileItem,
    size: Dp,
    modifier: Modifier = Modifier,
    fillContainer: Boolean = false,
) {
    val kind = remember(item.path, item.directory) { thumbKindOf(item) }
    val visual = remember(item.path, item.directory, kind, CronosBlue, CronosCyan) { visualFor(item, kind) }
    val boxMod = if (fillContainer) modifier.fillMaxSize().clip(ThumbShape).background(visual.bg)
    else modifier.size(size).clip(ThumbShape).background(visual.bg)

    // Fast path for folders & plain files: zero coroutines, zero context/density reads during scroll
    if (kind == ThumbKind.Other) {
        Box(modifier = boxMod, contentAlignment = Alignment.Center) {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                tint = visual.tint,
                modifier = Modifier.size(if (fillContainer) 34.dp else size * 0.52f),
            )
        }
        return
    }

    val context = LocalContext.current
    val density = LocalDensity.current
    val px = with(density) { size.roundToPx() }.coerceIn(48, 280)
    val cacheKey = remember(item.path, item.modified, item.size, px, kind) { "${item.path}|${item.modified}|${item.size}|$px" }
    val cached = remember(cacheKey) { thumbCache.get(cacheKey) }

    val thumb by produceState<ImageBitmap?>(initialValue = cached, cacheKey, kind) {
        if (value != null || failedThumbCache.get(cacheKey) == true) return@produceState
        val dispatcher = if (kind == ThumbKind.Image) imageThumbDispatcher else heavyThumbDispatcher
        // Short settle delay for heavy native decoders (Video/PDF/EPUB/APK/EXE) so fast flings
        // cancel cleanly before touching MediaMetadataRetriever, PdfRenderer, or ZipFile.
        if (kind != ThumbKind.Image) {
            delay(35L)
        }
        value = withContext(dispatcher) {
            ensureActive()
            loadThumb(context, item, kind, px, cacheKey)
        }
    }

    val bitmap = thumb
    val containerBg = if (bitmap != null && kind == ThumbKind.Pdf) Color.White else visual.bg
    val activeMod = if (fillContainer) modifier.fillMaxSize().clip(ThumbShape).background(containerBg)
    else modifier.size(size).clip(ThumbShape).background(containerBg)

    Box(modifier = activeMod, contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            val isIcon = kind == ThumbKind.Apk || kind == ThumbKind.Exe
            Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = if (isIcon) ContentScale.Fit else ContentScale.Crop,
                modifier = if (isIcon) Modifier.fillMaxSize().padding(3.dp) else Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                imageVector = visual.icon,
                contentDescription = null,
                tint = visual.tint,
                modifier = Modifier.size(if (fillContainer) 34.dp else size * 0.52f),
            )
        }
    }
}

private fun loadThumb(context: Context, item: FileItem, kind: ThumbKind, px: Int, key: String): ImageBitmap? {
    thumbCache.get(key)?.let { return it }
    var transientFailure = false
    val bitmap: Bitmap? = try {
        when (kind) {
            ThumbKind.Image -> decodeImage(item.path, item.name, px)
            ThumbKind.Video -> videoFrame(item.path, px)
            ThumbKind.Apk -> apkIcon(context, item.path, px)
            ThumbKind.Exe -> PeIconExtractor.extract(File(item.path))
            ThumbKind.Pdf -> pdfFirstPage(item.path, px)
            ThumbKind.Epub -> epubCover(item.path, px)
            ThumbKind.Other -> null
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: OutOfMemoryError) {
        transientFailure = true
        null
    } catch (_: java.io.IOException) {
        transientFailure = true
        null
    } catch (_: Throwable) {
        null
    }
    val image = bitmap?.asImageBitmap()
    if (image == null) {
        if (!transientFailure) {
            failedThumbCache.put(key, true)
        }
        return null
    }
    thumbCache.put(key, image)
    return image
}

private fun pdfFirstPage(path: String, px: Int): Bitmap? {
    val file = File(path)
    if (!file.isFile || !file.canRead() || file.length() > 128L * 1024L * 1024L) return null
    var pfd: ParcelFileDescriptor? = null
    var renderer: PdfRenderer? = null
    return try {
        pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        renderer = PdfRenderer(pfd)
        if (renderer.pageCount <= 0) return null
        renderer.openPage(0).use { page ->
            val targetW = px.coerceIn(96, 240)
            val ratio = (page.width.toFloat() / page.height.toFloat().coerceAtLeast(1f)).coerceIn(0.4f, 2.2f)
            val targetH = (targetW / ratio).toInt().coerceIn(96, 320)
            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            Canvas(bmp).drawColor(android.graphics.Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bmp
        }
    } catch (_: Throwable) {
        null
    } finally {
        runCatching { renderer?.close() }
        runCatching { pfd?.close() }
    }
}

private fun epubCover(path: String, px: Int): Bitmap? {
    val file = File(path)
    if (!file.isFile || !file.canRead() || file.length() > 64L * 1024L * 1024L) return null
    return try {
        ZipFile(file).use { zip ->
            val imageEntries = zip.entries().asSequence()
                .filter { e ->
                    !e.isDirectory && e.size in 1L..(3L * 1024L * 1024L) &&
                        e.name.substringAfterLast('.', "").lowercase() in epubImageExtensions
                }
                .toList()
            val picked = imageEntries.firstOrNull { it.name.contains("cover", ignoreCase = true) }
                ?: imageEntries.firstOrNull()
                ?: return null
            val maxCoverBytes = 3 * 1024 * 1024
            val bytes = zip.getInputStream(picked).use { input ->
                val out = ByteArrayOutputStream(minOf(picked.size.coerceAtLeast(4096L).toInt(), 128 * 1024))
                val buf = ByteArray(16 * 1024)
                var totalRead = 0
                while (totalRead <= maxCoverBytes) {
                    val n = input.read(buf, 0, minOf(buf.size, maxCoverBytes + 1 - totalRead))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    totalRead += n
                }
                if (totalRead > maxCoverBytes) return null
                out.toByteArray()
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, px)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }
    } catch (_: Throwable) {
        null
    }
}

private fun decodeImage(path: String, name: String, px: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val ext = name.substringAfterLast('.', "").lowercase()
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, px)
        inPreferredConfig = if (ext in opaqueJpegExtensions) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
    }
    val bitmap = BitmapFactory.decodeFile(path, opts) ?: return null
    return if (ext in exifExtensions) applyExifRotation(bitmap, path) else bitmap
}

private fun applyExifRotation(bitmap: Bitmap, path: String): Bitmap {
    val orientation = runCatching {
        ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.preScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.preScale(-1f, 1f) }
        else -> return bitmap
    }
    val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (rotated !== bitmap) bitmap.recycle()
    return rotated
}

private fun videoFrame(path: String, px: Int): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(path)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px * 2, px * 2)
                ?: retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px * 2, px * 2)
        } else {
            val raw = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
            if (raw != null) {
                val maxSide = (px * 2).coerceAtLeast(96)
                if (raw.width > maxSide || raw.height > maxSide) {
                    val scale = maxSide.toFloat() / maxOf(raw.width, raw.height).toFloat()
                    val w = (raw.width * scale).toInt().coerceAtLeast(1)
                    val h = (raw.height * scale).toInt().coerceAtLeast(1)
                    val scaled = Bitmap.createScaledBitmap(raw, w, h, true)
                    if (scaled !== raw) raw.recycle()
                    scaled
                } else {
                    raw
                }
            } else {
                null
            }
        }
    } finally {
        runCatching { retriever.release() }
    }
}

private fun apkIcon(context: Context, path: String, px: Int): Bitmap? {
    val pm = context.packageManager
    val info = pm.getPackageArchiveInfo(path, 0) ?: return null
    val appInfo = info.applicationInfo ?: return null
    appInfo.sourceDir = path
    appInfo.publicSourceDir = path
    val drawable = appInfo.loadIcon(pm) ?: return null
    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, px, px)
    drawable.draw(canvas)
    return bitmap
}

private fun sampleSize(width: Int, height: Int, target: Int): Int {
    var sample = 1
    val want = target * 2
    while (width / (sample * 2) >= want && height / (sample * 2) >= want) sample *= 2
    return sample
}
