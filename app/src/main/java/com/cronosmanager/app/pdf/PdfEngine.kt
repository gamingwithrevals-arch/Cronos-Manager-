package com.cronosmanager.app.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Typed PDF error hierarchy so callers can distinguish wrong passwords,
 * unsupported encryption, corrupt files, cancellation, and validation failures.
 */
sealed class PdfException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    class IncorrectPassword(message: String = "Incorrect PDF password.", cause: Throwable? = null) :
        PdfException(message, cause)

    class UnsupportedEncryption(
        message: String = "This PDF uses an unsupported encryption or DRM handler.",
        cause: Throwable? = null,
    ) : PdfException(message, cause)

    class CorruptDocument(message: String = "The PDF file appears to be corrupted or unreadable.", cause: Throwable? = null) :
        PdfException(message, cause)

    class ValidationFailed(message: String, cause: Throwable? = null) :
        PdfException(message, cause)

    class Cancelled(message: String = "PDF operation was cancelled.") :
        PdfException(message)
}

data class PdfMetadata(
    val title: String? = null,
    val author: String? = null,
    val subject: String? = null,
    val keywords: String? = null,
    val creator: String? = null,
    val producer: String? = null,
)

data class PdfInspectInfo(
    val pageCount: Int,
    val isEncrypted: Boolean,
    val hasDigitalSignatures: Boolean,
    val metadata: PdfMetadata,
    val ownerRestrictedOnly: Boolean = false,
)

enum class PdfPageNumberPosition {
    TOP_LEFT,
    TOP_CENTER,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_CENTER,
    BOTTOM_RIGHT,
}

data class PdfWatermarkConfig(
    val text: String,
    val fontSize: Float = 42f,
    val opacity: Float = 0.25f,
    val rotationDegrees: Float = 45f,
    val red: Int = 128,
    val green: Int = 128,
    val blue: Int = 128,
)

data class PdfPageNumberConfig(
    val format: String = "{page} / {total}",
    val position: PdfPageNumberPosition = PdfPageNumberPosition.BOTTOM_CENTER,
    val fontSize: Float = 11f,
    val marginPoints: Float = 24f,
    val startNumber: Int = 1,
)

enum class PdfCompressionTier(val maxDimensionPx: Int, val jpegQuality: Int) {
    LOW(1280, 55),
    MEDIUM(1600, 72),
    HIGH(2048, 86),
}

enum class PdfImageExportFormat(val extension: String, val compressFormat: Bitmap.CompressFormat) {
    PNG("png", Bitmap.CompressFormat.PNG),
    JPEG("jpg", Bitmap.CompressFormat.JPEG),
}

/**
 * Clean-room native Kotlin PDF processing engine backed by Apache-2.0 pdfbox-android
 * (with Gradle-pinned Bouncy Castle 1.87) and AOSP PdfRenderer.
 *
 * Safety invariants:
 * - Never modifies or deletes original source PDFs.
 * - Uses MemoryUsageSetting.setupTempFileOnly() to spill scratch buffers to disk.
 * - Validates every produced PDF by re-opening it before reporting success.
 * - Detects existing cryptographic digital signatures so callers can warn users.
 */
object PdfEngine {
    private val initialized = AtomicBoolean(false)

    /** Safe to call repeatedly; loads PDFBox glyph/font resources once per process on Android. */
    fun ensureInitialized(context: Context) {
        if (initialized.compareAndSet(false, true)) {
            runCatching { PDFBoxResourceLoader.init(context.applicationContext) }
        }
    }

    private fun checkCancelled(cancelFlag: AtomicBoolean) {
        if (cancelFlag.get()) {
            throw PdfException.Cancelled()
        }
    }

    private fun loadDocument(
        file: File,
        password: String?,
        allowEmptyFallback: Boolean = false,
    ): PDDocument {
        if (!file.isFile) {
            throw PdfException.CorruptDocument("PDF file not found: ${file.name}")
        }
        val pw = password.orEmpty()
        return try {
            PDDocument.load(file, pw, MemoryUsageSetting.setupTempFileOnly())
        } catch (e: InvalidPasswordException) {
            if (allowEmptyFallback && pw.isNotEmpty()) {
                try {
                    return PDDocument.load(file, "", MemoryUsageSetting.setupTempFileOnly())
                } catch (_: InvalidPasswordException) {
                    // Genuine user-password-protected PDF: do not treat as owner-restriction lock.
                }
            }
            throw PdfException.IncorrectPassword("Incorrect password for ${file.name}.", e)
        } catch (e: IOException) {
            val msg = e.message.orEmpty().lowercase()
            when {
                msg.contains("security handler") ||
                    msg.contains("unsupported") ||
                    msg.contains("decrypt") ||
                    msg.contains("encrypt") ||
                    msg.contains("filter") ->
                    throw PdfException.UnsupportedEncryption(
                        "Unsupported encryption in ${file.name}: ${e.message ?: "unknown handler"}",
                        e,
                    )
                else ->
                    throw PdfException.CorruptDocument(
                        "Could not open ${file.name}: ${e.message ?: "unreadable PDF"}",
                        e,
                    )
            }
        }
    }

    /**
     * Re-opens a saved PDF from disk to verify structural readability, encryption state,
     * and exact page count before committing or reporting success.
     */
    internal fun validateOutputPdf(
        file: File,
        expectedPageCount: Int,
        expectUnencrypted: Boolean = false,
    ) {
        if (!file.isFile || file.length() <= 0L) {
            throw PdfException.ValidationFailed("Output PDF was not written or is empty.")
        }
        try {
            PDDocument.load(file, "", MemoryUsageSetting.setupTempFileOnly()).use { checkDoc ->
                if (expectUnencrypted && checkDoc.isEncrypted) {
                    throw PdfException.ValidationFailed("Output PDF is still encrypted after unlock.")
                }
                if (checkDoc.numberOfPages != expectedPageCount) {
                    throw PdfException.ValidationFailed(
                        "Output PDF page count mismatch (expected $expectedPageCount, got ${checkDoc.numberOfPages}).",
                    )
                }
            }
        } catch (e: PdfException) {
            throw e
        } catch (e: Exception) {
            throw PdfException.ValidationFailed(
                "Output PDF failed integrity check: ${e.message ?: "unreadable"}",
                e,
            )
        }
    }

    private fun extractMetadata(doc: PDDocument): PdfMetadata {
        val info = doc.documentInformation
        return PdfMetadata(
            title = info?.title,
            author = info?.author,
            subject = info?.subject,
            keywords = info?.keywords,
            creator = info?.creator,
            producer = info?.producer,
        )
    }

    /** Inspects page count, encryption, existing cryptographic digital signatures, and metadata. */
    fun inspect(
        source: File,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): PdfInspectInfo {
        checkCancelled(cancelFlag)
        return loadDocument(source, password).use { doc ->
            checkCancelled(cancelFlag)
            val hasSigs = runCatching { doc.signatureDictionaries.isNotEmpty() }.getOrDefault(false)
            PdfInspectInfo(
                pageCount = doc.numberOfPages,
                isEncrypted = doc.isEncrypted,
                hasDigitalSignatures = hasSigs,
                metadata = extractMetadata(doc),
                ownerRestrictedOnly = doc.isEncrypted && password.isNullOrEmpty(),
            )
        }
    }

    /**
     * Unlocks a password-protected PDF using user-supplied credentials, writes a separate
     * unencrypted copy to [output], and verifies the output reopens cleanly without a password.
     */
    fun unlock(
        source: File,
        output: File,
        password: String?,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        onProgress(0, 2)
        val pageCount: Int
        try {
            loadDocument(source, password, allowEmptyFallback = true).use { doc ->
                checkCancelled(cancelFlag)
                pageCount = doc.numberOfPages
                doc.isAllSecurityToBeRemoved = true
                onProgress(1, 2)
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = pageCount, expectUnencrypted = true)
            onProgress(2, 2)
            return pageCount
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /**
     * Rotates selected 0-based pages by the specified degree deltas (multiples of 90).
     * Preserves all untouched pages and validates the output copy.
     */
    fun rotatePages(
        source: File,
        output: File,
        pageRotations: Map<Int, Int>,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        try {
            val totalPages: Int
            loadDocument(source, password).use { doc ->
                totalPages = doc.numberOfPages
                if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
                for (i in 0 until totalPages) {
                    checkCancelled(cancelFlag)
                    val delta = pageRotations[i] ?: 0
                    if (delta != 0) {
                        val page = doc.getPage(i)
                        val normalized = ((page.rotation + delta) % 360 + 360) % 360
                        page.rotation = normalized
                    }
                    onProgress(i + 1, totalPages)
                }
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = totalPages)
            return totalPages
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /**
     * Rearranges pages into [newOrder] (0-based indices). Keeps source open until save completes
     * as required by PDFBox 2.0 `importPage()`.
     */
    fun rearrangePages(
        source: File,
        output: File,
        newOrder: List<Int>,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        require(newOrder.isNotEmpty()) { "New page order cannot be empty." }
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        try {
            loadDocument(source, password).use { srcDoc ->
                val srcCount = srcDoc.numberOfPages
                for (idx in newOrder) {
                    require(idx in 0 until srcCount) { "Page index $idx out of bounds (0..${srcCount - 1})." }
                }
                PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { outDoc ->
                    newOrder.forEachIndexed { step, pageIndex ->
                        checkCancelled(cancelFlag)
                        outDoc.importPage(srcDoc.getPage(pageIndex))
                        onProgress(step + 1, newOrder.size)
                    }
                    outDoc.save(output)
                }
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = newOrder.size)
            return newOrder.size
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /** Deletes the specified 0-based [pagesToDelete] from a copy of [source]. Refuses deleting all pages. */
    fun deletePages(
        source: File,
        output: File,
        pagesToDelete: Set<Int>,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        require(pagesToDelete.isNotEmpty()) { "Select at least one page to delete." }
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        try {
            val remainingCount: Int
            loadDocument(source, password).use { doc ->
                val srcCount = doc.numberOfPages
                val validTargets = pagesToDelete.filter { it in 0 until srcCount }.sortedDescending()
                require(validTargets.isNotEmpty()) { "No valid page indices selected for deletion." }
                require(validTargets.size < srcCount) { "Cannot delete all pages from a PDF." }
                if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
                validTargets.forEachIndexed { idx, pageIndex ->
                    checkCancelled(cancelFlag)
                    doc.removePage(pageIndex)
                    onProgress(idx + 1, validTargets.size)
                }
                remainingCount = doc.numberOfPages
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = remainingCount)
            return remainingCount
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /** Extracts the specified 0-based [pageIndices] into a new validated PDF. */
    fun extractPages(
        source: File,
        output: File,
        pageIndices: List<Int>,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int = rearrangePages(source, output, pageIndices, password, cancelFlag, onProgress)

    /**
     * Merges 2 or more PDF files in order into [output].
     * Uses temp-file-backed PDFMergerUtility when all sources are unencrypted,
     * and falls back to authenticated page-copy merge when passwords are supplied.
     */
    fun mergePdfs(
        sources: List<File>,
        output: File,
        passwords: Map<File, String> = emptyMap(),
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        require(sources.size >= 2) { "Select at least two PDF files to merge." }
        val outCanon = output.canonicalPath
        require(sources.none { it.canonicalPath == outCanon }) { "Output path must differ from all source PDFs." }

        try {
            var expectedTotalPages = 0
            var anyEncrypted = false
            for (src in sources) {
                checkCancelled(cancelFlag)
                loadDocument(src, passwords[src]).use { doc ->
                    expectedTotalPages += doc.numberOfPages
                    if (doc.isEncrypted) anyEncrypted = true
                }
            }

            if (!anyEncrypted) {
                val merger = PDFMergerUtility()
                merger.destinationFileName = output.absolutePath
                sources.forEachIndexed { idx, src ->
                    checkCancelled(cancelFlag)
                    merger.addSource(src)
                    onProgress(idx + 1, sources.size + 1)
                }
                merger.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
                onProgress(sources.size + 1, sources.size + 1)
            } else {
                val openDocs = ArrayList<PDDocument>(sources.size)
                try {
                    PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { outDoc ->
                        sources.forEachIndexed { idx, src ->
                            checkCancelled(cancelFlag)
                            val srcDoc = loadDocument(src, passwords[src])
                            openDocs.add(srcDoc)
                            for (p in 0 until srcDoc.numberOfPages) {
                                checkCancelled(cancelFlag)
                                outDoc.importPage(srcDoc.getPage(p))
                            }
                            onProgress(idx + 1, sources.size)
                        }
                        outDoc.save(output)
                    }
                } finally {
                    openDocs.forEach { doc -> runCatching { doc.close() } }
                }
            }

            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = expectedTotalPages)
            return expectedTotalPages
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /**
     * Splits [source] into separate validated PDFs for each 0-based inclusive [IntRange] in [ranges].
     * Uses unique non-colliding filenames inside [outputDir].
     */
    fun splitPdf(
        source: File,
        outputDir: File,
        ranges: List<IntRange>,
        baseName: String,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<File> {
        checkCancelled(cancelFlag)
        require(ranges.isNotEmpty()) { "Provide at least one page range to split." }
        if (!outputDir.isDirectory && !outputDir.mkdirs()) {
            throw IOException("Could not create split output folder: ${outputDir.absolutePath}")
        }
        val created = ArrayList<File>(ranges.size)
        try {
            loadDocument(source, password).use { srcDoc ->
                val total = srcDoc.numberOfPages
                ranges.forEachIndexed { idx, range ->
                    checkCancelled(cancelFlag)
                    require(!range.isEmpty() && range.first >= 0 && range.last < total) {
                        "Split range ${range.first + 1}-${range.last + 1} out of bounds (1..$total)."
                    }
                    val desired = "${baseName}_part${idx + 1}.pdf"
                    val outFile = PdfStorageBridge.resolveUniqueLocalFile(outputDir, desired)
                    PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { partDoc ->
                        for (p in range) {
                            checkCancelled(cancelFlag)
                            partDoc.importPage(srcDoc.getPage(p))
                        }
                        partDoc.save(outFile)
                    }
                    validateOutputPdf(outFile, expectedPageCount = range.last - range.first + 1)
                    created.add(outFile)
                    onProgress(idx + 1, ranges.size)
                }
            }
            return created
        } catch (e: Throwable) {
            created.forEach { it.delete() }
            throw e
        }
    }

    /**
     * Renders selected 0-based PDF pages to PNG/JPEG images using AOSP PdfRenderer.
     * Caps bitmap dimensions to [maxDimensionPx] and recycles each Bitmap immediately to bound RAM.
     */
    fun pdfToImages(
        source: File,
        outputDir: File,
        baseName: String,
        format: PdfImageExportFormat = PdfImageExportFormat.PNG,
        quality: Int = 92,
        maxDimensionPx: Int = 2048,
        pages: List<Int>? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<File> {
        checkCancelled(cancelFlag)
        require(maxDimensionPx in 64..4096) { "maxDimensionPx must be between 64 and 4096." }
        if (!outputDir.isDirectory && !outputDir.mkdirs()) {
            throw IOException("Could not create image output folder: ${outputDir.absolutePath}")
        }
        val created = ArrayList<File>()
        try {
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val totalPages = renderer.pageCount
                    val targets = pages ?: (0 until totalPages).toList()
                    targets.forEachIndexed { step, pageIndex ->
                        checkCancelled(cancelFlag)
                        require(pageIndex in 0 until totalPages) {
                            "Page index $pageIndex out of bounds (0..${totalPages - 1})."
                        }
                        renderer.openPage(pageIndex).use { page ->
                            val scale = min(
                                2.0f,
                                maxDimensionPx.toFloat() / max(page.width, page.height).coerceAtLeast(1).toFloat(),
                            ).coerceAtLeast(0.1f)
                            val w = (page.width * scale).roundToInt().coerceIn(1, maxDimensionPx)
                            val h = (page.height * scale).roundToInt().coerceIn(1, maxDimensionPx)
                            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(bitmap).drawColor(Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val outFile = PdfStorageBridge.resolveUniqueLocalFile(
                                    outputDir,
                                    "${baseName}_page_${pageIndex + 1}.${format.extension}",
                                )
                                FileOutputStream(outFile).use { fos ->
                                    if (!bitmap.compress(format.compressFormat, quality.coerceIn(10, 100), fos)) {
                                        throw IOException("Failed to encode page ${pageIndex + 1} image.")
                                    }
                                    fos.flush()
                                }
                                created.add(outFile)
                            } finally {
                                bitmap.recycle()
                            }
                        }
                        onProgress(step + 1, targets.size)
                    }
                }
            }
            return created
        } catch (e: Throwable) {
            created.forEach { it.delete() }
            throw e
        }
    }

    /** Converts one or more PNG/JPEG image files into a multi-page PDF and validates the output. */
    fun imagesToPdf(
        imageFiles: List<File>,
        output: File,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        require(imageFiles.isNotEmpty()) { "Select at least one image to convert to PDF." }
        try {
            PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                imageFiles.forEachIndexed { idx, imgFile ->
                    checkCancelled(cancelFlag)
                    val pdImage = PDImageXObject.createFromFile(imgFile.absolutePath, doc)
                    val w = pdImage.width.toFloat().coerceAtLeast(1f)
                    val h = pdImage.height.toFloat().coerceAtLeast(1f)
                    val page = PDPage(PDRectangle(w, h))
                    doc.addPage(page)
                    PDPageContentStream(doc, page).use { cs ->
                        cs.drawImage(pdImage, 0f, 0f, w, h)
                    }
                    onProgress(idx + 1, imageFiles.size)
                }
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = imageFiles.size)
            return imageFiles.size
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /**
     * Stamps a visual signature image (PNG/JPEG) onto [pageIndex] using normalized coordinates
     * (0f..1f from bottom-left). Visual stamp only — NOT a cryptographic digital signature.
     */
    fun applyVisualSignature(
        source: File,
        output: File,
        signatureImage: File,
        pageIndex: Int,
        xNorm: Float,
        yNorm: Float,
        widthNorm: Float,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): Int {
        checkCancelled(cancelFlag)
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        require(widthNorm in 0.02f..1.0f) { "Signature width ratio must be between 0.02 and 1.0." }
        try {
            val totalPages: Int
            loadDocument(source, password).use { doc ->
                totalPages = doc.numberOfPages
                require(pageIndex in 0 until totalPages) { "Page index $pageIndex out of bounds." }
                if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
                val page = doc.getPage(pageIndex)
                val box = page.mediaBox
                val pdImage = PDImageXObject.createFromFile(signatureImage.absolutePath, doc)
                val drawW = box.width * widthNorm
                val aspect = pdImage.height.toFloat().coerceAtLeast(1f) / pdImage.width.toFloat().coerceAtLeast(1f)
                val drawH = drawW * aspect
                val drawX = (box.width * xNorm.coerceIn(0f, 1f)).coerceAtMost((box.width - drawW).coerceAtLeast(0f))
                val drawY = (box.height * yNorm.coerceIn(0f, 1f)).coerceAtMost((box.height - drawH).coerceAtLeast(0f))

                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.drawImage(pdImage, drawX, drawY, drawW, drawH)
                }
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = totalPages)
            return totalPages
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /** Applies a centered diagonal text watermark (ASCII/WinAnsi) to every page of a copy of [source]. */
    fun applyTextWatermark(
        source: File,
        output: File,
        config: PdfWatermarkConfig,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        val cleanText = config.text.trim()
        require(cleanText.isNotEmpty()) { "Watermark text cannot be blank." }
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        try {
            val totalPages: Int
            loadDocument(source, password).use { doc ->
                totalPages = doc.numberOfPages
                if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
                val font = PDType1Font.HELVETICA_BOLD
                val gs = PDExtendedGraphicsState().apply {
                    nonStrokingAlphaConstant = config.opacity.coerceIn(0.05f, 1.0f)
                }
                val radians = Math.toRadians(config.rotationDegrees.toDouble())
                for (i in 0 until totalPages) {
                    checkCancelled(cancelFlag)
                    val page = doc.getPage(i)
                    val box = page.mediaBox
                    val cx = box.width / 2f
                    val cy = box.height / 2f
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.saveGraphicsState()
                        cs.setGraphicsStateParameters(gs)
                        cs.setNonStrokingColor(
                            config.red.coerceIn(0, 255),
                            config.green.coerceIn(0, 255),
                            config.blue.coerceIn(0, 255),
                        )
                        cs.beginText()
                        cs.setFont(font, config.fontSize.coerceIn(8f, 144f))
                        cs.setTextMatrix(Matrix.getRotateInstance(radians, cx, cy))
                        cs.showText(cleanText)
                        cs.endText()
                        cs.restoreGraphicsState()
                    }
                    onProgress(i + 1, totalPages)
                }
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = totalPages)
            return totalPages
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /** Applies formatted page numbers to every page of a copy of [source]. */
    fun applyPageNumbers(
        source: File,
        output: File,
        config: PdfPageNumberConfig = PdfPageNumberConfig(),
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        try {
            val totalPages: Int
            loadDocument(source, password).use { doc ->
                totalPages = doc.numberOfPages
                if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
                val font = PDType1Font.HELVETICA
                val fontSize = config.fontSize.coerceIn(6f, 48f)
                val margin = config.marginPoints.coerceIn(8f, 144f)
                for (i in 0 until totalPages) {
                    checkCancelled(cancelFlag)
                    val page = doc.getPage(i)
                    val box = page.mediaBox
                    val label = config.format
                        .replace("{page}", (config.startNumber + i).toString())
                        .replace("{total}", totalPages.toString())
                    val approxWidth = label.length * fontSize * 0.52f
                    val x = when (config.position) {
                        PdfPageNumberPosition.TOP_LEFT, PdfPageNumberPosition.BOTTOM_LEFT -> margin
                        PdfPageNumberPosition.TOP_CENTER, PdfPageNumberPosition.BOTTOM_CENTER ->
                            ((box.width - approxWidth) / 2f).coerceAtLeast(margin)
                        PdfPageNumberPosition.TOP_RIGHT, PdfPageNumberPosition.BOTTOM_RIGHT ->
                            (box.width - approxWidth - margin).coerceAtLeast(margin)
                    }
                    val y = when (config.position) {
                        PdfPageNumberPosition.TOP_LEFT,
                        PdfPageNumberPosition.TOP_CENTER,
                        PdfPageNumberPosition.TOP_RIGHT,
                        -> (box.height - margin - fontSize).coerceAtLeast(margin)
                        PdfPageNumberPosition.BOTTOM_LEFT,
                        PdfPageNumberPosition.BOTTOM_CENTER,
                        PdfPageNumberPosition.BOTTOM_RIGHT,
                        -> margin
                    }
                    PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                        cs.beginText()
                        cs.setFont(font, fontSize)
                        cs.setNonStrokingColor(40, 40, 40)
                        cs.newLineAtOffset(x, y)
                        cs.showText(label)
                        cs.endText()
                    }
                    onProgress(i + 1, totalPages)
                }
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = totalPages)
            return totalPages
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /** Updates PDF document metadata fields in a separate output copy and validates it. */
    fun editMetadata(
        source: File,
        output: File,
        metadata: PdfMetadata,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): Int {
        checkCancelled(cancelFlag)
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        try {
            val totalPages: Int
            loadDocument(source, password).use { doc ->
                checkCancelled(cancelFlag)
                totalPages = doc.numberOfPages
                if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
                val info = doc.documentInformation
                info.title = metadata.title
                info.author = metadata.author
                info.subject = metadata.subject
                info.keywords = metadata.keywords
                info.creator = metadata.creator
                info.producer = metadata.producer
                doc.documentInformation = info
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = totalPages)
            return totalPages
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /** Extracts embedded text layer (no OCR) from [startPage]..[endPage] (1-based inclusive). */
    fun extractText(
        source: File,
        password: String? = null,
        startPage: Int? = null,
        endPage: Int? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): String {
        checkCancelled(cancelFlag)
        return loadDocument(source, password).use { doc ->
            checkCancelled(cancelFlag)
            val total = doc.numberOfPages
            if (total == 0) return ""
            val stripper = PDFTextStripper().apply {
                this.startPage = (startPage ?: 1).coerceIn(1, total)
                this.endPage = (endPage ?: total).coerceIn(this.startPage, total)
            }
            stripper.getText(doc)
        }
    }

    /** Extracts text from a single 1-based [pageNumber] (no OCR). */
    fun extractPageText(
        source: File,
        pageNumber: Int,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): String {
        checkCancelled(cancelFlag)
        return loadDocument(source, password).use { doc ->
            val total = doc.numberOfPages
            if (total == 0) return ""
            val p = pageNumber.coerceIn(1, total)
            val stripper = PDFTextStripper().apply {
                startPage = p
                endPage = p
            }
            stripper.getText(doc)
        }
    }

    /** Encrypts [source] with a password using PDFBox StandardProtectionPolicy (AES-256). */
    fun protectPdf(
        source: File,
        output: File,
        userPassword: String,
        ownerPassword: String = userPassword,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): Int {
        checkCancelled(cancelFlag)
        require(userPassword.isNotBlank()) { "Password cannot be blank." }
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        try {
            val pageCount: Int
            loadDocument(source, password).use { doc ->
                checkCancelled(cancelFlag)
                pageCount = doc.numberOfPages
                if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
                val perms = AccessPermission()
                val policy = StandardProtectionPolicy(ownerPassword, userPassword, perms).apply {
                    encryptionKeyLength = 256
                }
                doc.protect(policy)
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            if (!output.isFile || output.length() <= 0L) {
                throw PdfException.ValidationFailed("Protected PDF was not written or is empty.")
            }
            return pageCount
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }

    /** Compresses [source] into a smaller PDF by rendering pages at [tier] scale/JPEG quality. */
    fun compressPdf(
        source: File,
        output: File,
        tier: PdfCompressionTier = PdfCompressionTier.MEDIUM,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        val imgDir = File(output.parentFile ?: source.parentFile, "compress_tmp_${System.nanoTime()}")
        try {
            val rendered = pdfToImages(
                source = source,
                outputDir = imgDir,
                baseName = "c",
                format = PdfImageExportFormat.JPEG,
                quality = tier.jpegQuality,
                maxDimensionPx = tier.maxDimensionPx,
                cancelFlag = cancelFlag,
                onProgress = { done, total -> onProgress(done, total + 1) },
            )
            val count = imagesToPdf(rendered, output, cancelFlag) { _, _ -> }
            onProgress(rendered.size + 1, rendered.size + 1)
            return count
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally {
            imgDir.deleteRecursively()
        }
    }

    /** Converts pages of [source] to grayscale PDF pages using AOSP PdfRenderer + PDFBox. */
    fun grayscalePdf(
        source: File,
        output: File,
        maxDimensionPx: Int = 1800,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): Int {
        checkCancelled(cancelFlag)
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        val grayDir = File(output.parentFile ?: source.parentFile, "gray_tmp_${System.nanoTime()}")
        grayDir.mkdirs()
        try {
            val grayFiles = ArrayList<File>()
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val total = renderer.pageCount
                    for (i in 0 until total) {
                        checkCancelled(cancelFlag)
                        renderer.openPage(i).use { page ->
                            val scale = min(
                                2.0f,
                                maxDimensionPx.toFloat() / max(page.width, page.height).coerceAtLeast(1).toFloat(),
                            ).coerceAtLeast(0.1f)
                            val w = (page.width * scale).roundToInt().coerceIn(1, maxDimensionPx)
                            val h = (page.height * scale).roundToInt().coerceIn(1, maxDimensionPx)
                            val colorBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            val grayBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(colorBmp).drawColor(Color.WHITE)
                                page.render(colorBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val paint = Paint().apply {
                                    colorFilter = android.graphics.ColorMatrixColorFilter(
                                        android.graphics.ColorMatrix().apply { setSaturation(0f) },
                                    )
                                }
                                Canvas(grayBmp).drawBitmap(colorBmp, 0f, 0f, paint)
                                val outImg = File(grayDir, "gray_${i + 1}.jpg")
                                FileOutputStream(outImg).use { fos ->
                                    grayBmp.compress(Bitmap.CompressFormat.JPEG, 88, fos)
                                    fos.flush()
                                }
                                grayFiles.add(outImg)
                            } finally {
                                colorBmp.recycle()
                                grayBmp.recycle()
                            }
                        }
                        onProgress(i + 1, total + 1)
                    }
                }
            }
            val count = imagesToPdf(grayFiles, output, cancelFlag)
            onProgress(grayFiles.size + 1, grayFiles.size + 1)
            return count
        } catch (e: Throwable) {
            output.delete()
            throw e
        } finally {
            grayDir.deleteRecursively()
        }
    }

    /** Extracts embedded XObject images from [source] into [outputDir]. */
    fun extractEmbeddedImages(
        source: File,
        outputDir: File,
        baseName: String,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): List<File> {
        checkCancelled(cancelFlag)
        if (!outputDir.isDirectory && !outputDir.mkdirs()) {
            throw IOException("Could not create image output folder: ${outputDir.absolutePath}")
        }
        val extracted = ArrayList<File>()
        try {
            loadDocument(source, password).use { doc ->
                var counter = 1
                for (page in doc.pages) {
                    checkCancelled(cancelFlag)
                    val resources = page.resources ?: continue
                    for (name in resources.xObjectNames) {
                        checkCancelled(cancelFlag)
                        val xObj = resources.getXObject(name)
                        if (xObj is PDImageXObject) {
                            val ext = xObj.suffix?.lowercase() ?: "png"
                            val outFile = PdfStorageBridge.resolveUniqueLocalFile(
                                outputDir,
                                "${baseName}_img_${counter++}.$ext",
                            )
                            val stream = xObj.createInputStream()
                            stream.use { ins ->
                                FileOutputStream(outFile).use { fos -> ins.copyTo(fos, 64 * 1024) }
                            }
                            extracted.add(outFile)
                        }
                    }
                }
            }
            return extracted
        } catch (e: Throwable) {
            extracted.forEach { it.delete() }
            throw e
        }
    }

    /** Repairs/rebuilds PDF structure into a validated copy (strips stale encryption if present). */
    fun repairPdf(
        source: File,
        output: File,
        password: String? = null,
        cancelFlag: AtomicBoolean = AtomicBoolean(false),
    ): Int {
        checkCancelled(cancelFlag)
        require(source.canonicalPath != output.canonicalPath) { "Output path must differ from source." }
        try {
            val count: Int
            loadDocument(source, password).use { doc ->
                checkCancelled(cancelFlag)
                count = doc.numberOfPages
                if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
                doc.save(output)
            }
            checkCancelled(cancelFlag)
            validateOutputPdf(output, expectedPageCount = count)
            return count
        } catch (e: Throwable) {
            output.delete()
            throw e
        }
    }
}

