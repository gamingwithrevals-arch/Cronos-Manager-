package com.cronosmanager.app.ui.viewer

import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Pause
import android.widget.ImageView
import android.os.Build
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.ImageDecoder
import com.cronosmanager.app.ui.components.CronosBottomSheet
import androidx.compose.material.icons.rounded.Info
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cronosmanager.app.ui.components.BackCircle
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.SolidDialogCard
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.formatBytes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.cronosmanager.app.ui.components.bounceClick

/** Which file types the built-in viewers open. Everything else goes to other apps. */
object ViewerTypes {
    private val textExtensions = setOf(
        "txt", "md", "log", "json", "xml", "html", "htm", "csv", "kt", "java", "gradle",
        "properties", "sh", "yml", "yaml", "ini", "cfg", "conf", "toml", "smali", "js", "css",
        "py", "c", "h", "cpp",
    )
    private val imageExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")

    fun isText(path: String): Boolean = extensionOf(path) in textExtensions

    fun isImage(path: String): Boolean = extensionOf(path) in imageExtensions

    private fun extensionOf(path: String): String =
        File(path).name.substringAfterLast('.', "").lowercase()
}

/** Largest file the editor will open. Bigger files are too slow to edit on a phone. */
private const val MAX_EDIT_BYTES = 2L * 1024 * 1024

private fun countLines(text: String): Int {
    if (text.isEmpty()) return 0
    var count = 1
    for (ch in text) {
        if (ch == '\n') count++
    }
    return count
}

@Composable
fun TextEditorScreen(path: String, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    val file = remember(path) { File(path) }
    var loading by remember(path) { mutableStateOf(true) }
    var loadError by remember(path) { mutableStateOf<String?>(null) }
    var text by remember(path) { mutableStateOf("") }
    var savedText by remember(path) { mutableStateOf("") }
    var saving by remember(path) { mutableStateOf(false) }
    var status by remember(path) { mutableStateOf<String?>(null) }
    var confirmClose by remember(path) { mutableStateOf(false) }
    val dirty = text != savedText
    val lineCount = remember(text) { countLines(text) }

    LaunchedEffect(path) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                when {
                    !file.canRead() -> throw IllegalStateException("This file can't be read.")
                    file.length() > MAX_EDIT_BYTES ->
                        throw IllegalStateException("This file is larger than 2 MB, so it can't be edited here.")
                    else -> file.readText()
                }
            }
        }
        result
            .onSuccess {
                text = it
                savedText = it
            }
            .onFailure { loadError = it.message ?: "The file could not be opened." }
        loading = false
    }

    // The phone back button asks before throwing away unsaved edits.
    BackHandler(enabled = dirty) { confirmClose = true }

    fun save() {
        saving = true
        status = null
        val toWrite = text
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { file.writeText(toWrite) } }
            saving = false
            result
                .onSuccess {
                    savedText = toWrite
                    status = "Saved."
                }
                .onFailure { status = it.message ?: "Could not save this file." }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackCircle(onClick = { if (dirty) confirmClose = true else onClose() })
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        loading -> "Opening…"
                        dirty -> "Unsaved changes"
                        else -> "Saved"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (dirty) Warning else TextSecondary,
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = CronosCyan,
                )
                loadError != null -> Text(
                    text = loadError ?: "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Warning,
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
                else -> OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxSize(),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 14.sp,
                        color = TextPrimary,
                    ),
                )
            }
        }

        if (!loading && loadError == null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "$lineCount lines · ${formatBytes(text.length.toLong())}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
        }
        status?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = CronosCyan,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(
                text = "Revert",
                modifier = Modifier.weight(1f),
                enabled = dirty && !saving,
                onClick = {
                    text = savedText
                    status = null
                },
            )
            PrimaryButton(
                text = if (saving) "Saving…" else "Save",
                modifier = Modifier.weight(1f),
                enabled = dirty && !saving && !loading && loadError == null,
                onClick = { save() },
            )
        }
        Spacer(Modifier.height(12.dp))
    }

    if (confirmClose) {
        Dialog(onDismissRequest = { confirmClose = false }) {
            SolidDialogCard(glow = Warning) {
                Text("Discard changes?", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Your edits have not been saved.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton(
                        text = "Keep editing",
                        modifier = Modifier.weight(1f),
                        onClick = { confirmClose = false },
                    )
                    PrimaryButton(
                        text = "Discard",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            confirmClose = false
                            onClose()
                        },
                    )
                }
            }
        }
    }
}

private sealed interface PhotoMedia {
    data object Loading : PhotoMedia
    data class Animated(val drawable: AnimatedImageDrawable) : PhotoMedia
    data class Static(val bitmap: ImageBitmap) : PhotoMedia
    data class Failed(val message: String) : PhotoMedia
}

@Composable
fun PhotoViewerScreen(path: String, onClose: () -> Unit) {
    var siblings by remember(path) { mutableStateOf(listOf(path)) }
    var index by remember(path) { mutableIntStateOf(0) }

    LaunchedEffect(path) {
        val loaded = withContext(Dispatchers.IO) { imageSiblings(path) }
        siblings = loaded
        index = loaded.indexOf(path).coerceAtLeast(0)
    }

    val haptics = LocalHapticFeedback.current
    val current = siblings.getOrElse(index) { path }
    var scale by remember(current) { mutableStateOf(1f) }
    var offset by remember(current) { mutableStateOf(Offset.Zero) }
    var rotationDeg by remember(current) { mutableStateOf(0f) }
    var showExif by remember(current) { mutableStateOf(false) }
    val animatedRotation by animateFloatAsState(
        targetValue = rotationDeg,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "imgRotate",
    )

    var animPlaying by remember(current) { mutableStateOf(true) }
    val mediaState by produceState<PhotoMedia>(initialValue = PhotoMedia.Loading, current) {
        val maxSide = if (Runtime.getRuntime().maxMemory() < 256L * 1024L * 1024L) 1600 else 2048
        value = withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val ext = current.substringAfterLast('.', "").lowercase()
                if (ext == "gif" || ext == "webp") {
                    val anim = runCatching {
                        val src = ImageDecoder.createSource(File(current))
                        ImageDecoder.decodeDrawable(src) as? AnimatedImageDrawable
                    }.getOrNull()
                    if (anim != null) {
                        return@withContext PhotoMedia.Animated(anim)
                    }
                }
            }
            runCatching { decodeForScreen(current, maxSide) }.fold(
                onSuccess = { PhotoMedia.Static(it) },
                onFailure = { PhotoMedia.Failed(it.message ?: "This image can't be shown.") },
            )
        }
    }
    val animatedDrawable = (mediaState as? PhotoMedia.Animated)?.drawable
    DisposableEffect(animatedDrawable) {
        val anim = animatedDrawable
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && anim != null) {
            if (animPlaying) anim.start() else anim.stop()
        }
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && anim != null) {
                anim.stop()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackCircle(onClick = onClose)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = File(current).name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Swipe · Pinch or double-tap to zoom",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            val activeAnim = animatedDrawable
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && activeAnim != null) {
                IconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        animPlaying = !animPlaying
                        if (animPlaying) activeAnim.start() else activeAnim.stop()
                    },
                ) {
                    Icon(
                        imageVector = if (animPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (animPlaying) "Pause animation" else "Play animation",
                        tint = CronosCyan,
                    )
                }
            }
            IconButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); showExif = true }) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = "Photo details",
                    tint = CronosCyan,
                )
            }
            IconButton(onClick = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); rotationDeg += 90f }) {
                Icon(
                    imageVector = Icons.Rounded.RotateRight,
                    contentDescription = "Rotate image",
                    tint = TextPrimary,
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        val mediaGestureMod = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                rotationZ = animatedRotation
                translationX = offset.x
                translationY = offset.y
            }
            .pointerInput(current) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val next = (scale * zoom).coerceIn(1f, 5f)
                    scale = next
                    offset = if (next <= 1f) Offset.Zero else offset + pan
                }
            }
            .pointerInput(current, siblings.size, index) {
                var dragTotal = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragTotal = 0f },
                    onHorizontalDrag = { _, dragAmount ->
                        if (scale <= 1.02f) dragTotal += dragAmount
                    },
                    onDragEnd = {
                        if (scale <= 1.02f) {
                            if (dragTotal < -90f && index < siblings.lastIndex) index++
                            else if (dragTotal > 90f && index > 0) index--
                        }
                        dragTotal = 0f
                    },
                )
            }
            .pointerInput(current) {
                detectTapGestures(onDoubleTap = {
                    if (scale > 1f) {
                        scale = 1f
                        offset = Offset.Zero
                    } else {
                        scale = 2.5f
                    }
                })
            }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val m = mediaState) {
                PhotoMedia.Loading -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = CronosCyan,
                )
                is PhotoMedia.Failed -> Text(
                    text = m.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Warning,
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
                is PhotoMedia.Animated -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    AndroidView(
                        modifier = mediaGestureMod,
                        factory = { ctx ->
                            ImageView(ctx).apply {
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                setImageDrawable(m.drawable)
                            }
                        },
                        update = { iv ->
                            if (iv.drawable !== m.drawable) {
                                iv.setImageDrawable(m.drawable)
                            }
                        },
                        onRelease = { iv -> iv.setImageDrawable(null) },
                    )
                }
                is PhotoMedia.Static -> Image(
                    bitmap = m.bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = mediaGestureMod,
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            NavButton(
                icon = Icons.Rounded.ChevronLeft,
                enabled = index > 0,
                onClick = { index-- },
            )
            Text(
                text = "${index + 1} / ${siblings.size}",
                style = MaterialTheme.typography.labelLarge,
                color = TextSecondary,
            )
            NavButton(
                icon = Icons.Rounded.ChevronRight,
                enabled = index < siblings.lastIndex,
                onClick = { index++ },
            )
        }
    }

    if (showExif) {
        val meta by produceState<List<Pair<String, String>>?>(initialValue = null, current) {
            value = withContext(Dispatchers.IO) { readPhotoMeta(current) }
        }
        CronosBottomSheet(onDismissRequest = { showExif = false }, glow = CronosCyan) {
            Text("Photo details", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Spacer(Modifier.height(12.dp))
            val rows = meta
            if (rows == null) {
                Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                }
            } else Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rows.forEach { (k, v) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = k,
                            style = MaterialTheme.typography.labelMedium,
                            color = TextSecondary,
                            modifier = Modifier.width(88.dp),
                        )
                        Text(
                            text = v,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary,
                            textAlign = TextAlign.End,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { showExif = false }
        }
    }
}

private fun readPhotoMeta(path: String): List<Pair<String, String>> {
    val file = File(path)
    val rows = ArrayList<Pair<String, String>>()
    rows.add("File" to file.name)
    rows.add("Size" to formatBytes(file.length().coerceAtLeast(0L)))
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            rows.add("Resolution" to "${bounds.outWidth} × ${bounds.outHeight}")
        }
    }
    runCatching {
        val exif = ExifInterface(path)
        exif.getAttribute(ExifInterface.TAG_MODEL)?.takeIf { it.isNotBlank() }?.let { model ->
            val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.takeIf { it.isNotBlank() && !model.startsWith(it, true) }
            rows.add("Camera" to if (make != null) "$make $model" else model)
        }
        val taken = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.takeIf { it.isNotBlank() }
            ?: exif.getAttribute(ExifInterface.TAG_DATETIME)?.takeIf { it.isNotBlank() }
        if (taken != null) rows.add("Taken" to taken)
        val fNum = exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.takeIf { it.isNotBlank() }?.let { "f/$it" }
        val isoRaw = exif.getAttribute("ISOSpeedRatings")?.takeIf { it.isNotBlank() } ?: exif.getAttribute("PhotographicSensitivity")?.takeIf { it.isNotBlank() }
        val iso = isoRaw?.let { "ISO $it" }
        val exp = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let { sec ->
            if (sec > 0.0 && sec < 1.0) "1/${(1.0 / sec).toInt()}s" else "${sec}s"
        }
        val shot = listOfNotNull(fNum, exp, iso).joinToString(" · ")
        if (shot.isNotBlank()) rows.add("Exposure" to shot)
    }
    rows.add("Path" to (file.parent ?: path))
    return rows
}

@Composable
private fun NavButton(
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(GlassWhite.copy(alpha = 0.06f))
            .bounceClick(enabled = enabled, pressedScale = 0.90f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.3f),
            modifier = Modifier.size(26.dp),
        )
    }
}

/** The images in the same folder as [path], sorted by name, so the arrows can move between them. */
private fun imageSiblings(path: String): List<String> {
    val parent = File(path).parentFile ?: return listOf(path)
    val files = parent.listFiles()
        ?.filter { it.isFile && ViewerTypes.isImage(it.name) }
        ?.sortedBy { it.name.lowercase() }
        ?.map { it.absolutePath }
    return if (files.isNullOrEmpty()) listOf(path) else files
}

/** Decodes an image no larger than [maxSide] pixels on its longest edge, so big photos don't run out of memory. */
private fun decodeForScreen(path: String, maxSide: Int): ImageBitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "This image can't be shown." }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val raw = try {
        BitmapFactory.decodeFile(path, options)
    } catch (_: OutOfMemoryError) {
        options.inSampleSize = sample * 2
        options.inPreferredConfig = Bitmap.Config.RGB_565
        BitmapFactory.decodeFile(path, options)
    } ?: throw IllegalStateException("This image can't be shown.")
    val ext = path.substringAfterLast('.', "").lowercase()
    val oriented = if (ext == "jpg" || ext == "jpeg" || ext == "heic" || ext == "webp") {
        applyViewerExifOrientation(path, raw)
    } else {
        raw
    }
    return oriented.asImageBitmap()
}

private fun applyViewerExifOrientation(path: String, bitmap: Bitmap): Bitmap {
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
    return runCatching {
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated != bitmap) bitmap.recycle()
        rotated
    }.getOrDefault(bitmap)
}
