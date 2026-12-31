package com.cronosmanager.app.pdf

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.RotateRight
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.data.SafTree
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PdfToolMode(val title: String, val subtitle: String, val icon: ImageVector) {
    MENU("PDF Toolkit", "Choose a native PDF action", Icons.Rounded.PictureAsPdf),
    UNLOCK("Unlock PDF", "Remove password into a verified unencrypted copy", Icons.Rounded.LockOpen),
    PROTECT("Protect PDF", "Encrypt with AES-256 password into a new copy", Icons.Rounded.LockOpen),
    COMPRESS("Compress PDF", "Shrink file size (Low / Medium / High)", Icons.Rounded.AutoFixHigh),
    GRAYSCALE("Grayscale PDF", "Convert pages to black & white for printing", Icons.Rounded.Image),
    EXTRACT_IMAGES("Extract Images", "Save embedded photos & graphics from PDF", Icons.Rounded.Image),
    REPAIR("Repair PDF", "Rebuild PDF structure into a verified copy", Icons.Rounded.EditNote),
    ROTATE("Rotate Pages", "Rotate selected or all pages by 90°, 180°, or 270°", Icons.Rounded.RotateRight),
    REARRANGE("Rearrange Pages", "Reorder pages into a new PDF copy", Icons.Rounded.SwapVert),
    DELETE("Delete Pages", "Remove selected pages from a new copy", Icons.Rounded.DeleteOutline),
    EXTRACT("Extract Pages", "Save selected pages as a separate PDF", Icons.Rounded.AutoFixHigh),
    SPLIT("Split PDF", "Split into multiple PDFs by page ranges", Icons.Rounded.CallSplit),
    PDF_TO_IMAGES("PDF to Images", "Export pages as PNG or JPEG images", Icons.Rounded.Image),
    SIGNATURE("Visual Signature", "Draw a visual ink stamp (not cryptographic)", Icons.Rounded.Draw),
    WATERMARK("Text Watermark", "Stamp diagonal text across every page", Icons.Rounded.WaterDrop),
    PAGE_NUMBERS("Page Numbers", "Add page numbers to every page", Icons.Rounded.FormatListNumbered),
    METADATA("Edit Metadata", "Update Title, Author, Subject, and Keywords", Icons.Rounded.EditNote),
    EXTRACT_TEXT("Extract Text", "Extract embedded text layer (no OCR)", Icons.Rounded.TextFields),
}

/**
 * Native Cronos Compose PDF Toolkit bottom sheet.
 * Isolated under com.cronosmanager.app.pdf.* and backed by PdfEngine + PdfStorageBridge.
 */
@Composable
fun PdfToolsSheet(
    sourceLocation: String,
    destDirLocation: String,
    displayName: String,
    onDismiss: () -> Unit,
    onOutputCreated: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf(PdfToolMode.MENU) }
    var inspectInfo by remember { mutableStateOf<PdfInspectInfo?>(null) }
    var requiresUserPassword by remember { mutableStateOf(false) }
    var inspectError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var activeCancel by remember { mutableStateOf<AtomicBoolean?>(null) }

    var passwordInput by remember { mutableStateOf("") }
    var pagesInput by remember { mutableStateOf("") }
    var rotateDeg by remember { mutableIntStateOf(90) }
    var exportAsJpeg by remember { mutableStateOf(false) }
    var compressTier by remember { mutableStateOf(PdfCompressionTier.MEDIUM) }
    var protectPassword by remember { mutableStateOf("") }
    var watermarkText by remember { mutableStateOf("CONFIDENTIAL") }
    var pageNumFormat by remember { mutableStateOf("{page} / {total}") }
    var metaTitle by remember { mutableStateOf("") }
    var metaAuthor by remember { mutableStateOf("") }
    var metaSubject by remember { mutableStateOf("") }
    var metaKeywords by remember { mutableStateOf("") }
    var extractedText by remember { mutableStateOf<String?>(null) }
    var sigPageInput by remember { mutableStateOf("1") }
    val inkStrokes = remember { mutableStateListOf<List<Offset>>() }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var signaturePadSize by remember { mutableStateOf(IntSize.Zero) }

    val baseName = remember(displayName) {
        PdfStorageBridge.splitStemAndExt(displayName).first.ifBlank { "document" }
    }

    LaunchedEffect(sourceLocation) {
        requiresUserPassword = false
        inspectError = null
        PdfEngine.ensureInitialized(context)
        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                PdfStorageBridge.withScopedWorkDir(context.cacheDir) { workDir ->
                    val staged = PdfStorageBridge.stageInputForReading(context, sourceLocation, workDir)
                    PdfEngine.inspect(staged)
                }
            }
        }
        outcome.onSuccess { info ->
            inspectInfo = info
            requiresUserPassword = false
            inspectError = null
            metaTitle = info.metadata.title.orEmpty()
            metaAuthor = info.metadata.author.orEmpty()
            metaSubject = info.metadata.subject.orEmpty()
            metaKeywords = info.metadata.keywords.orEmpty()
        }.onFailure { err ->
            inspectInfo = null
            if (err is PdfException.IncorrectPassword) {
                requiresUserPassword = true
                inspectError = null
            } else {
                requiresUserPassword = false
                inspectError = err.message ?: "Could not inspect PDF."
            }
        }
    }

    fun runPdfTask(
        desiredName: String,
        work: (stagedInput: File, stagedOutput: File, cancel: AtomicBoolean, onProg: (Int, Int) -> Unit) -> Unit,
    ) {
        if (destDirLocation.isBlank()) {
            errorMessage = "Destination folder is unavailable. Re-open the file from storage and try again."
            return
        }
        if (SafStorage.isSaf(destDirLocation)) {
            val destUri = Uri.parse(destDirLocation)
            val treeUri = SafTree.treeUriOf(destUri) ?: destUri
            if (!SafTree.canWrite(context, treeUri)) {
                errorMessage = "Write permission for this storage folder is missing or expired. Re-select the folder in Files."
                return
            }
        }
        val cancel = AtomicBoolean(false)
        activeCancel = cancel
        busy = true
        errorMessage = null
        statusMessage = null
        progress = 0 to 1
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    PdfStorageBridge.withScopedWorkDir(context.cacheDir) { workDir ->
                        val stagedIn = PdfStorageBridge.stageInputForReading(context, sourceLocation, workDir, cancel)
                        val stagedOut = File(workDir, "out.pdf")
                        work(stagedIn, stagedOut, cancel) { done, total ->
                            progress = done to total.coerceAtLeast(1)
                        }
                        PdfStorageBridge.commitOutput(
                            context = context,
                            stagedOutput = stagedOut,
                            destDirLocation = destDirLocation,
                            desiredFileName = desiredName,
                            cancelFlag = cancel,
                        )
                    }
                }
            }
            busy = false
            activeCancel = null
            progress = null
            result.onSuccess { commit ->
                statusMessage = "Saved ${commit.displayName} cleanly. Original file was not modified."
                onOutputCreated(commit.outputLocation)
            }.onFailure { err ->
                errorMessage = err.message ?: "PDF operation failed."
            }
        }
    }

    CronosBottomSheet(
        onDismissRequest = {
            if (!busy) onDismiss()
        },
        glow = CronosCyan,
    ) {
        Text(
            text = mode.title,
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = displayName + (inspectInfo?.let { " · ${it.pageCount} pages" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        if (inspectInfo?.hasDigitalSignatures == true && mode != PdfToolMode.EXTRACT_TEXT) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x33F59E0B))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(18.dp))
                Text(
                    text = "This PDF contains cryptographic digital signatures. Saving a modified copy will invalidate them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                )
            }
        }

        if (busy && progress != null) {
            Spacer(Modifier.height(10.dp))
            val (done, total) = progress ?: (0 to 1)
            LinearProgressIndicator(
                progress = { (done.toFloat() / total.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = CronosCyan,
            )
            Spacer(Modifier.height(6.dp))
            SecondaryButton("Cancel", Modifier.fillMaxWidth()) {
                activeCancel?.set(true)
            }
        }

        statusMessage?.let { msg ->
            Spacer(Modifier.height(8.dp))
            Text(msg, style = MaterialTheme.typography.bodySmall, color = Color(0xFF4ADE80))
        }
        (errorMessage ?: inspectError)?.let { err ->
            Spacer(Modifier.height(8.dp))
            Text(err, style = MaterialTheme.typography.bodySmall, color = Color(0xFFF87171))
        }

        Spacer(Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (mode) {
                PdfToolMode.MENU -> {
                    val showUnlock = requiresUserPassword || inspectInfo?.isEncrypted == true
                    PdfToolMode.entries.filter { tool ->
                        tool != PdfToolMode.MENU && (tool != PdfToolMode.UNLOCK || showUnlock)
                    }.forEach { tool ->
                        PdfToolkitRow(tool.icon, tool.title, tool.subtitle) {
                            errorMessage = null
                            statusMessage = null
                            extractedText = null
                            mode = tool
                        }
                    }
                }

                PdfToolMode.UNLOCK -> {
                    val isOwnerOnly = inspectInfo?.ownerRestrictedOnly == true
                    if (isOwnerOnly) {
                        Text(
                            text = "Owner restrictions detected. Tap below to create an unrestricted copy without a password.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                        )
                        PrimaryButton("Unlock in One Tap", Modifier.fillMaxWidth(), enabled = !busy) {
                            runPdfTask("${baseName}_unlocked.pdf") { stagedIn, stagedOut, cancel, onProg ->
                                PdfEngine.unlock(stagedIn, stagedOut, "", cancel, onProg)
                            }
                        }
                    } else {
                        OutlinedTextField(
                            value = passwordInput,
                            onValueChange = { passwordInput = it },
                            label = { Text("Enter PDF password") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PrimaryButton(
                            "Unlock to New Copy",
                            Modifier.fillMaxWidth(),
                            enabled = !busy && (!requiresUserPassword || passwordInput.isNotEmpty()),
                        ) {
                            runPdfTask("${baseName}_unlocked.pdf") { stagedIn, stagedOut, cancel, onProg ->
                                PdfEngine.unlock(stagedIn, stagedOut, passwordInput, cancel, onProg)
                            }
                        }
                    }
                }

                PdfToolMode.ROTATE -> {
                    OutlinedTextField(
                        value = pagesInput,
                        onValueChange = { pagesInput = it },
                        label = { Text("Pages (e.g. 1,3-5 or blank for all)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(90, 180, 270).forEach { deg ->
                            val selected = rotateDeg == deg
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) CronosCyan.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f))
                                    .clickable { rotateDeg = deg }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("${deg}°", color = TextPrimary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    PrimaryButton("Rotate to New Copy", Modifier.fillMaxWidth(), enabled = !busy) {
                        runPdfTask("${baseName}_rotated.pdf") { stagedIn, stagedOut, cancel, onProg ->
                            val total = PdfEngine.inspect(stagedIn, passwordInput.ifEmpty { null }, cancel).pageCount
                            val indices = if (pagesInput.isBlank()) (0 until total).toList() else parsePageList(pagesInput, total)
                            val rotMap = indices.associateWith { rotateDeg }
                            PdfEngine.rotatePages(stagedIn, stagedOut, rotMap, passwordInput.ifEmpty { null }, cancel, onProg)
                        }
                    }
                }

                PdfToolMode.REARRANGE -> {
                    OutlinedTextField(
                        value = pagesInput,
                        onValueChange = { pagesInput = it },
                        label = { Text("New page order (1-based, e.g. 3,1,2)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PrimaryButton("Save Reordered Copy", Modifier.fillMaxWidth(), enabled = !busy && pagesInput.isNotBlank()) {
                        runPdfTask("${baseName}_reordered.pdf") { stagedIn, stagedOut, cancel, onProg ->
                            val total = PdfEngine.inspect(stagedIn, passwordInput.ifEmpty { null }, cancel).pageCount
                            val order = parsePageList(pagesInput, total)
                            PdfEngine.rearrangePages(stagedIn, stagedOut, order, passwordInput.ifEmpty { null }, cancel, onProg)
                        }
                    }
                }

                PdfToolMode.DELETE -> {
                    OutlinedTextField(
                        value = pagesInput,
                        onValueChange = { pagesInput = it },
                        label = { Text("Pages to delete (e.g. 2,4-6)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PrimaryButton("Delete Pages in New Copy", Modifier.fillMaxWidth(), enabled = !busy && pagesInput.isNotBlank()) {
                        runPdfTask("${baseName}_trimmed.pdf") { stagedIn, stagedOut, cancel, onProg ->
                            val total = PdfEngine.inspect(stagedIn, passwordInput.ifEmpty { null }, cancel).pageCount
                            val targets = parsePageList(pagesInput, total).toSet()
                            PdfEngine.deletePages(stagedIn, stagedOut, targets, passwordInput.ifEmpty { null }, cancel, onProg)
                        }
                    }
                }

                PdfToolMode.EXTRACT -> {
                    OutlinedTextField(
                        value = pagesInput,
                        onValueChange = { pagesInput = it },
                        label = { Text("Pages to extract (e.g. 1-3,5)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PrimaryButton("Extract to New PDF", Modifier.fillMaxWidth(), enabled = !busy && pagesInput.isNotBlank()) {
                        runPdfTask("${baseName}_extracted.pdf") { stagedIn, stagedOut, cancel, onProg ->
                            val total = PdfEngine.inspect(stagedIn, passwordInput.ifEmpty { null }, cancel).pageCount
                            val indices = parsePageList(pagesInput, total)
                            PdfEngine.extractPages(stagedIn, stagedOut, indices, passwordInput.ifEmpty { null }, cancel, onProg)
                        }
                    }
                }

                PdfToolMode.SPLIT -> {
                    OutlinedTextField(
                        value = pagesInput,
                        onValueChange = { pagesInput = it },
                        label = { Text("Ranges (comma-separated, e.g. 1-2,3-5)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PrimaryButton("Split into Parts", Modifier.fillMaxWidth(), enabled = !busy && pagesInput.isNotBlank()) {
                        val cancel = AtomicBoolean(false)
                        activeCancel = cancel
                        busy = true
                        errorMessage = null
                        statusMessage = null
                        progress = 0 to 1
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    PdfStorageBridge.withScopedWorkDir(context.cacheDir) { workDir ->
                                        val stagedIn = PdfStorageBridge.stageInputForReading(context, sourceLocation, workDir, cancel)
                                        val total = PdfEngine.inspect(stagedIn, passwordInput.ifEmpty { null }, cancel).pageCount
                                        val ranges = parsePageRanges(pagesInput, total)
                                        val splitWork = File(workDir, "splits")
                                        val parts = PdfEngine.splitPdf(stagedIn, splitWork, ranges, baseName, passwordInput.ifEmpty { null }, cancel) { d, t ->
                                            progress = d to t.coerceAtLeast(1)
                                        }
                                        parts.map { part ->
                                            PdfStorageBridge.commitOutput(context, part, destDirLocation, part.name, cancel)
                                        }
                                    }
                                }
                            }
                            busy = false
                            activeCancel = null
                            progress = null
                            res.onSuccess { commits ->
                                statusMessage = "Created ${commits.size} split PDF(s). Original file was not modified."
                            }.onFailure { err ->
                                errorMessage = err.message ?: "Split failed."
                            }
                        }
                    }
                }

                PdfToolMode.PDF_TO_IMAGES -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        listOf(false to "PNG", true to "JPEG").forEach { (isJpg, lbl) ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (exportAsJpeg == isJpg) CronosCyan.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f))
                                    .clickable { exportAsJpeg = isJpg }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(lbl, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    PrimaryButton("Export Pages as Images", Modifier.fillMaxWidth(), enabled = !busy) {
                        val cancel = AtomicBoolean(false)
                        activeCancel = cancel
                        busy = true
                        errorMessage = null
                        statusMessage = null
                        progress = 0 to 1
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    PdfStorageBridge.withScopedWorkDir(context.cacheDir) { workDir ->
                                        val stagedIn = PdfStorageBridge.stageInputForReading(context, sourceLocation, workDir, cancel)
                                        val fmt = if (exportAsJpeg) PdfImageExportFormat.JPEG else PdfImageExportFormat.PNG
                                        val imgDir = File(workDir, "images")
                                        val imgs = PdfEngine.pdfToImages(stagedIn, imgDir, baseName, fmt, cancelFlag = cancel) { d, t ->
                                            progress = d to t.coerceAtLeast(1)
                                        }
                                        imgs.map { img ->
                                            PdfStorageBridge.commitOutput(context, img, destDirLocation, img.name, cancel)
                                        }
                                    }
                                }
                            }
                            busy = false
                            activeCancel = null
                            progress = null
                            res.onSuccess { commits ->
                                statusMessage = "Exported ${commits.size} page image(s)."
                            }.onFailure { err ->
                                errorMessage = err.message ?: "Image export failed."
                            }
                        }
                    }
                }

                PdfToolMode.SIGNATURE -> {
                    Text(
                        "Visual ink stamp only (not a cryptographic digital signature).",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                    OutlinedTextField(
                        value = sigPageInput,
                        onValueChange = { sigPageInput = it.filter(Char::isDigit).take(5) },
                        label = { Text("Target page (1-based)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White)
                            .border(1.dp, CronosCyan.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                            .onSizeChanged { signaturePadSize = it }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { pt -> currentStroke = listOf(pt) },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        currentStroke = currentStroke + change.position
                                    },
                                    onDragEnd = {
                                        if (currentStroke.size > 1) inkStrokes.add(currentStroke)
                                        currentStroke = emptyList()
                                    },
                                )
                            },
                    ) {
                        Canvas(modifier = Modifier.matchParentSize()) {
                            val all = inkStrokes + listOf(currentStroke)
                            for (stroke in all) {
                                if (stroke.size < 2) continue
                                val path = Path().apply {
                                    moveTo(stroke.first().x, stroke.first().y)
                                    stroke.drop(1).forEach { lineTo(it.x, it.y) }
                                }
                                drawPath(
                                    path = path,
                                    color = Color(0xFF0F172A),
                                    style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        SecondaryButton("Clear", Modifier.weight(1f), enabled = !busy) {
                            inkStrokes.clear()
                            currentStroke = emptyList()
                        }
                        PrimaryButton(
                            "Stamp Signature",
                            Modifier.weight(1f),
                            enabled = !busy && inkStrokes.isNotEmpty(),
                        ) {
                            val targetPage = ((sigPageInput.toIntOrNull() ?: 1) - 1).coerceAtLeast(0)
                            val strokesSnapshot = inkStrokes.toList()
                            val padSizeSnapshot = signaturePadSize
                            runPdfTask("${baseName}_signed.pdf") { stagedIn, stagedOut, cancel, _ ->
                                val sigPng = File(stagedOut.parentFile, "sig_stamp.png")
                                renderStrokesToPng(strokesSnapshot, padSizeSnapshot, sigPng)
                                PdfEngine.applyVisualSignature(
                                    source = stagedIn,
                                    output = stagedOut,
                                    signatureImage = sigPng,
                                    pageIndex = targetPage,
                                    xNorm = 0.62f,
                                    yNorm = 0.08f,
                                    widthNorm = 0.30f,
                                    password = passwordInput.ifEmpty { null },
                                    cancelFlag = cancel,
                                )
                            }
                        }
                    }
                }

                PdfToolMode.WATERMARK -> {
                    OutlinedTextField(
                        value = watermarkText,
                        onValueChange = { watermarkText = it },
                        label = { Text("Watermark text (Latin/ASCII)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PrimaryButton("Apply Watermark", Modifier.fillMaxWidth(), enabled = !busy && watermarkText.isNotBlank()) {
                        runPdfTask("${baseName}_watermarked.pdf") { stagedIn, stagedOut, cancel, onProg ->
                            PdfEngine.applyTextWatermark(
                                source = stagedIn,
                                output = stagedOut,
                                config = PdfWatermarkConfig(text = watermarkText),
                                password = passwordInput.ifEmpty { null },
                                cancelFlag = cancel,
                                onProgress = onProg,
                            )
                        }
                    }
                }

                PdfToolMode.PAGE_NUMBERS -> {
                    OutlinedTextField(
                        value = pageNumFormat,
                        onValueChange = { pageNumFormat = it },
                        label = { Text("Format (use {page} and {total})") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PrimaryButton("Add Page Numbers", Modifier.fillMaxWidth(), enabled = !busy && pageNumFormat.isNotBlank()) {
                        runPdfTask("${baseName}_numbered.pdf") { stagedIn, stagedOut, cancel, onProg ->
                            PdfEngine.applyPageNumbers(
                                source = stagedIn,
                                output = stagedOut,
                                config = PdfPageNumberConfig(format = pageNumFormat),
                                password = passwordInput.ifEmpty { null },
                                cancelFlag = cancel,
                                onProgress = onProg,
                            )
                        }
                    }
                }

                PdfToolMode.METADATA -> {
                    OutlinedTextField(value = metaTitle, onValueChange = { metaTitle = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = metaAuthor, onValueChange = { metaAuthor = it }, label = { Text("Author") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = metaSubject, onValueChange = { metaSubject = it }, label = { Text("Subject") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = metaKeywords, onValueChange = { metaKeywords = it }, label = { Text("Keywords") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    PrimaryButton("Save Metadata Copy", Modifier.fillMaxWidth(), enabled = !busy) {
                        runPdfTask("${baseName}_metadata.pdf") { stagedIn, stagedOut, cancel, _ ->
                            PdfEngine.editMetadata(
                                source = stagedIn,
                                output = stagedOut,
                                metadata = PdfMetadata(
                                    title = metaTitle.ifBlank { null },
                                    author = metaAuthor.ifBlank { null },
                                    subject = metaSubject.ifBlank { null },
                                    keywords = metaKeywords.ifBlank { null },
                                ),
                                password = passwordInput.ifEmpty { null },
                                cancelFlag = cancel,
                            )
                        }
                    }
                }

                PdfToolMode.PROTECT -> {
                    OutlinedTextField(
                        value = protectPassword,
                        onValueChange = { protectPassword = it },
                        label = { Text("Set password (AES-256)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    PrimaryButton("Save Protected Copy", Modifier.fillMaxWidth(), enabled = !busy && protectPassword.isNotBlank()) {
                        runPdfTask("${baseName}_protected.pdf") { stagedIn, stagedOut, cancel, _ ->
                            PdfEngine.protectPdf(
                                source = stagedIn,
                                output = stagedOut,
                                userPassword = protectPassword,
                                password = passwordInput.ifEmpty { null },
                                cancelFlag = cancel,
                            )
                        }
                    }
                }

                PdfToolMode.COMPRESS -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        PdfCompressionTier.entries.forEach { tier ->
                            val selected = compressTier == tier
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) CronosCyan.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.06f))
                                    .clickable { compressTier = tier }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(tier.name, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    PrimaryButton("Compress to New Copy", Modifier.fillMaxWidth(), enabled = !busy) {
                        runPdfTask("${baseName}_compressed.pdf") { stagedIn, stagedOut, cancel, onProg ->
                            PdfEngine.compressPdf(stagedIn, stagedOut, compressTier, cancel, onProg)
                        }
                    }
                }

                PdfToolMode.GRAYSCALE -> {
                    PrimaryButton("Convert to Grayscale Copy", Modifier.fillMaxWidth(), enabled = !busy) {
                        runPdfTask("${baseName}_grayscale.pdf") { stagedIn, stagedOut, cancel, onProg ->
                            PdfEngine.grayscalePdf(stagedIn, stagedOut, cancelFlag = cancel, onProgress = onProg)
                        }
                    }
                }

                PdfToolMode.EXTRACT_IMAGES -> {
                    PrimaryButton("Extract Embedded Images", Modifier.fillMaxWidth(), enabled = !busy) {
                        val cancel = AtomicBoolean(false)
                        activeCancel = cancel
                        busy = true
                        errorMessage = null
                        statusMessage = null
                        progress = 0 to 1
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    PdfStorageBridge.withScopedWorkDir(context.cacheDir) { workDir ->
                                        val stagedIn = PdfStorageBridge.stageInputForReading(context, sourceLocation, workDir, cancel)
                                        val imgDir = File(workDir, "extracted_imgs")
                                        val imgs = PdfEngine.extractEmbeddedImages(stagedIn, imgDir, baseName, passwordInput.ifEmpty { null }, cancel)
                                        imgs.map { img ->
                                            PdfStorageBridge.commitOutput(context, img, destDirLocation, img.name, cancel)
                                        }
                                    }
                                }
                            }
                            busy = false
                            activeCancel = null
                            progress = null
                            res.onSuccess { commits ->
                                statusMessage = if (commits.isEmpty()) {
                                    "No embedded images found in this PDF."
                                } else {
                                    "Extracted ${commits.size} embedded image(s)."
                                }
                            }.onFailure { err ->
                                errorMessage = err.message ?: "Image extraction failed."
                            }
                        }
                    }
                }

                PdfToolMode.REPAIR -> {
                    PrimaryButton("Repair into Clean Copy", Modifier.fillMaxWidth(), enabled = !busy) {
                        runPdfTask("${baseName}_repaired.pdf") { stagedIn, stagedOut, cancel, _ ->
                            PdfEngine.repairPdf(stagedIn, stagedOut, passwordInput.ifEmpty { null }, cancel)
                        }
                    }
                }

                PdfToolMode.EXTRACT_TEXT -> {
                    PrimaryButton("Extract Text Layer", Modifier.fillMaxWidth(), enabled = !busy) {
                        val cancel = AtomicBoolean(false)
                        activeCancel = cancel
                        busy = true
                        errorMessage = null
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    PdfStorageBridge.withScopedWorkDir(context.cacheDir) { workDir ->
                                        val stagedIn = PdfStorageBridge.stageInputForReading(context, sourceLocation, workDir, cancel)
                                        PdfEngine.extractText(stagedIn, passwordInput.ifEmpty { null }, cancelFlag = cancel)
                                    }
                                }
                            }
                            busy = false
                            activeCancel = null
                            res.onSuccess { txt ->
                                extractedText = txt.ifBlank { "(No embedded text layer found — OCR is not enabled.)" }
                            }.onFailure { err ->
                                errorMessage = err.message ?: "Text extraction failed."
                            }
                        }
                    }
                    extractedText?.let { txt ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Extracted Text", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("PDF Text", txt))
                                        statusMessage = "Copied extracted text to clipboard."
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Copy", style = MaterialTheme.typography.labelMedium, color = CronosCyan)
                            }
                        }
                        Text(
                            text = txt.take(4000),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .padding(10.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        if (mode != PdfToolMode.MENU) {
            SecondaryButton("Back to Tools", Modifier.fillMaxWidth(), enabled = !busy) {
                mode = PdfToolMode.MENU
                errorMessage = null
                statusMessage = null
            }
        } else {
            SecondaryButton("Close", Modifier.fillMaxWidth(), enabled = !busy) { onDismiss() }
        }
    }
}

@Composable
private fun PdfToolkitRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(22.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun parsePageList(spec: String, totalPages: Int): List<Int> {
    val result = ArrayList<Int>()
    for (token in spec.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
        if ('-' in token) {
            val parts = token.split('-', limit = 2)
            val a = parts[0].trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid page range: $token")
            val b = parts[1].trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid page range: $token")
            require(a in 1..totalPages && b in 1..totalPages && a <= b) { "Page range $token out of bounds (1..$totalPages)." }
            for (p in a..b) result.add(p - 1)
        } else {
            val p = token.toIntOrNull() ?: throw IllegalArgumentException("Invalid page number: $token")
            require(p in 1..totalPages) { "Page $p out of bounds (1..$totalPages)." }
            result.add(p - 1)
        }
    }
    require(result.isNotEmpty()) { "Specify at least one valid page." }
    return result
}

private fun parsePageRanges(spec: String, totalPages: Int): List<IntRange> {
    val ranges = ArrayList<IntRange>()
    for (token in spec.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
        val parts = token.split('-', limit = 2)
        val a = parts[0].trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid split range: $token")
        val b = (if (parts.size == 2) parts[1].trim().toIntOrNull() else a)
            ?: throw IllegalArgumentException("Invalid split range: $token")
        require(a in 1..totalPages && b in 1..totalPages && a <= b) { "Split range $token out of bounds (1..$totalPages)." }
        ranges.add((a - 1)..(b - 1))
    }
    require(ranges.isNotEmpty()) { "Specify at least one valid split range." }
    return ranges
}

private fun renderStrokesToPng(strokes: List<List<Offset>>, padSize: IntSize, outFile: File) {
    val fallbackMaxX = strokes.flatten().maxOfOrNull { it.x }?.coerceAtLeast(1f) ?: 600f
    val fallbackMaxY = strokes.flatten().maxOfOrNull { it.y }?.coerceAtLeast(1f) ?: 240f
    val srcW = if (padSize.width > 0) padSize.width.toFloat() else fallbackMaxX
    val srcH = if (padSize.height > 0) padSize.height.toFloat() else fallbackMaxY

    val bmpW = 900
    val bmpH = ((bmpW * (srcH / srcW)).toInt()).coerceIn(180, 540)
    val scaleX = bmpW.toFloat() / srcW
    val scaleY = bmpH.toFloat() / srcH
    val strokeScale = minOf(scaleX, scaleY).coerceIn(0.5f, 3.0f)

    val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
    try {
        val canvas = AndroidCanvas(bmp)
        canvas.drawColor(AndroidColor.TRANSPARENT)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = AndroidColor.rgb(15, 23, 42)
            style = Paint.Style.STROKE
            strokeWidth = (6f * strokeScale).coerceIn(3f, 14f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val maxX = (bmpW - 1).toFloat()
        val maxY = (bmpH - 1).toFloat()
        for (stroke in strokes) {
            if (stroke.size < 2) continue
            val p = AndroidPath().apply {
                moveTo((stroke.first().x * scaleX).coerceIn(0f, maxX), (stroke.first().y * scaleY).coerceIn(0f, maxY))
                stroke.drop(1).forEach { pt ->
                    lineTo((pt.x * scaleX).coerceIn(0f, maxX), (pt.y * scaleY).coerceIn(0f, maxY))
                }
            }
            canvas.drawPath(p, paint)
        }
        FileOutputStream(outFile).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            fos.flush()
        }
    } finally {
        bmp.recycle()
    }
}
