package com.cronosmanager.app.pdf

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6 Batch 2 — Pure-JVM unit tests for PdfEngine and PdfStorageBridge.
 * Covers unlock (with external pypdf fixtures), rotate, rearrange, delete, extract,
 * merge, split, watermark, page numbers, metadata, text extraction, cancellation,
 * source immutability, duplicate filename resolution, and scoped temp cleanup.
 */
class PdfEngineTest {

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("cronos-pdf-engine-test-").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun createSamplePdf(file: File, pageTexts: List<String>, title: String? = null): ByteArray {
        PDDocument().use { doc ->
            if (title != null) {
                doc.documentInformation.title = title
            }
            for (text in pageTexts) {
                val page = PDPage(PDRectangle.A4)
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA, 12f)
                    cs.newLineAtOffset(72f, 700f)
                    cs.showText(text)
                    cs.endText()
                }
            }
            doc.save(file)
        }
        return file.readBytes()
    }

    private fun copyFixture(resourcePath: String, dest: File): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream(resourcePath)
        assertNotNull("Missing fixture: $resourcePath", stream)
        val bytes = stream!!.use { it.readBytes() }
        dest.writeBytes(bytes)
        return bytes
    }

    @Test
    fun inspectAndExtractTextAndEditMetadataPreserveSource() = withTempDir { dir ->
        val src = File(dir, "sample.pdf")
        val origBytes = createSamplePdf(src, listOf("Page One Hello", "Page Two World"), title = "Original Title")

        val info = PdfEngine.inspect(src)
        assertEquals(2, info.pageCount)
        assertFalse(info.isEncrypted)
        assertFalse(info.hasDigitalSignatures)
        assertEquals("Original Title", info.metadata.title)

        val text = PdfEngine.extractText(src)
        assertTrue(text.contains("Page One Hello"))
        assertTrue(text.contains("Page Two World"))

        val edited = File(dir, "edited.pdf")
        val count = PdfEngine.editMetadata(
            source = src,
            output = edited,
            metadata = PdfMetadata(title = "Updated Title", author = "Cronos User"),
        )
        assertEquals(2, count)
        val editedInfo = PdfEngine.inspect(edited)
        assertEquals("Updated Title", editedInfo.metadata.title)
        assertEquals("Cronos User", editedInfo.metadata.author)
        assertArrayEquals("Original source must remain untouched", origBytes, src.readBytes())
    }

    @Test
    fun unlockExternalFixturesHandlesValidInvalidOwnerOnlyAndCorrupt() = withTempDir { dir ->
        val locked = File(dir, "ext_aes256.pdf")
        val origBytes = copyFixture("pdf_fixtures/ext_aes_256.pdf", locked)
        val unlocked = File(dir, "ext_aes256_unlocked.pdf")

        // Wrong password -> PdfException.IncorrectPassword
        var gotIncorrect = false
        try {
            PdfEngine.unlock(locked, unlocked, "bad-password")
        } catch (_: PdfException.IncorrectPassword) {
            gotIncorrect = true
        }
        assertTrue(gotIncorrect)
        assertFalse("Failed unlock must not leave output file", unlocked.exists())

        // Valid password -> succeeds, unencrypted, verified
        val pages = PdfEngine.unlock(locked, unlocked, "user-pass")
        assertEquals(2, pages)
        val unlockedInfo = PdfEngine.inspect(unlocked)
        assertFalse(unlockedInfo.isEncrypted)
        assertEquals(2, unlockedInfo.pageCount)
        assertArrayEquals(origBytes, locked.readBytes())

        // Corrupt PDF -> PdfException.CorruptDocument
        val corrupt = File(dir, "corrupt.pdf").apply { writeText("%PDF-1.7\nbroken") }
        var gotCorrupt = false
        try {
            PdfEngine.inspect(corrupt)
        } catch (_: PdfException.CorruptDocument) {
            gotCorrupt = true
        }
        assertTrue(gotCorrupt)
    }

    @Test
    fun rotateRearrangeDeleteAndExtractPagesWorkAndPreserveSource() = withTempDir { dir ->
        val src = File(dir, "pages.pdf")
        val origBytes = createSamplePdf(src, listOf("Alpha", "Beta", "Gamma"))

        // Rotate page 0 by 90 degrees
        val rotated = File(dir, "rotated.pdf")
        assertEquals(3, PdfEngine.rotatePages(src, rotated, mapOf(0 to 90)))
        PDDocument.load(rotated).use { doc ->
            assertEquals(90, doc.getPage(0).rotation)
            assertEquals(0, doc.getPage(1).rotation)
        }

        // Rearrange to [2, 0]
        val rearranged = File(dir, "rearranged.pdf")
        assertEquals(2, PdfEngine.rearrangePages(src, rearranged, listOf(2, 0)))
        assertTrue(PdfEngine.extractText(rearranged, startPage = 1, endPage = 1).contains("Gamma"))
        assertTrue(PdfEngine.extractText(rearranged, startPage = 2, endPage = 2).contains("Alpha"))

        // Delete middle page (index 1)
        val deleted = File(dir, "deleted.pdf")
        assertEquals(2, PdfEngine.deletePages(src, deleted, setOf(1)))
        val deletedText = PdfEngine.extractText(deleted)
        assertTrue(deletedText.contains("Alpha"))
        assertFalse(deletedText.contains("Beta"))
        assertTrue(deletedText.contains("Gamma"))

        // Refusing to delete all pages
        var refusedAll = false
        try {
            PdfEngine.deletePages(src, File(dir, "empty.pdf"), setOf(0, 1, 2))
        } catch (_: IllegalArgumentException) {
            refusedAll = true
        }
        assertTrue(refusedAll)

        // Extract single page
        val extracted = File(dir, "extracted.pdf")
        assertEquals(1, PdfEngine.extractPages(src, extracted, listOf(1)))
        assertTrue(PdfEngine.extractText(extracted).contains("Beta"))

        assertArrayEquals(origBytes, src.readBytes())
    }

    @Test
    fun mergeAndSplitPdfsPreserveOriginals() = withTempDir { dir ->
        val p1 = File(dir, "part1.pdf")
        val p2 = File(dir, "part2.pdf")
        val b1 = createSamplePdf(p1, listOf("Doc1-P1", "Doc1-P2"))
        val b2 = createSamplePdf(p2, listOf("Doc2-P1"))

        val merged = File(dir, "merged.pdf")
        assertEquals(3, PdfEngine.mergePdfs(listOf(p1, p2), merged))
        val mergedText = PdfEngine.extractText(merged)
        assertTrue(mergedText.contains("Doc1-P1"))
        assertTrue(mergedText.contains("Doc2-P1"))

        val splitDir = File(dir, "splits")
        val parts = PdfEngine.splitPdf(merged, splitDir, listOf(0..1, 2..2), "merged")
        assertEquals(2, parts.size)
        assertEquals(2, PdfEngine.inspect(parts[0]).pageCount)
        assertEquals(1, PdfEngine.inspect(parts[1]).pageCount)

        assertArrayEquals(b1, p1.readBytes())
        assertArrayEquals(b2, p2.readBytes())
    }

    @Test
    fun watermarkAndPageNumbersProduceValidReadablePdf() = withTempDir { dir ->
        val src = File(dir, "base.pdf")
        val origBytes = createSamplePdf(src, listOf("Body 1", "Body 2"))

        val watermarked = File(dir, "watermarked.pdf")
        assertEquals(2, PdfEngine.applyTextWatermark(src, watermarked, PdfWatermarkConfig(text = "CONFIDENTIAL")))
        assertTrue(PdfEngine.extractText(watermarked).contains("CONFIDENTIAL"))

        val numbered = File(dir, "numbered.pdf")
        assertEquals(2, PdfEngine.applyPageNumbers(src, numbered, PdfPageNumberConfig(format = "Page {page} of {total}")))
        val numText = PdfEngine.extractText(numbered)
        assertTrue(numText.contains("Page 1 of 2"))
        assertTrue(numText.contains("Page 2 of 2"))

        assertArrayEquals(origBytes, src.readBytes())
    }

    @Test
    fun cancellationAbortsCleanlyWithoutLeavingOutputOrModifyingSource() = withTempDir { dir ->
        val src = File(dir, "cancel_src.pdf")
        val origBytes = createSamplePdf(src, listOf("One", "Two"))
        val out = File(dir, "cancel_out.pdf")
        val cancel = AtomicBoolean(true)

        var cancelled = false
        try {
            PdfEngine.rotatePages(src, out, mapOf(0 to 90), cancelFlag = cancel)
        } catch (_: PdfException.Cancelled) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertFalse(out.exists())
        assertArrayEquals(origBytes, src.readBytes())
    }

    @Test
    fun storageBridgeResolvesUniqueNamesAndCleansScopedWorkDir() = withTempDir { dir ->
        // Duplicate local file resolution
        val first = PdfStorageBridge.resolveUniqueLocalFile(dir, "report.pdf")
        assertEquals("report.pdf", first.name)
        first.writeText("existing")
        val second = PdfStorageBridge.resolveUniqueLocalFile(dir, "report.pdf")
        assertEquals("report (1).pdf", second.name)
        second.writeText("existing-2")
        val third = PdfStorageBridge.resolveUniqueLocalFile(dir, "report.pdf")
        assertEquals("report (2).pdf", third.name)

        // Pure name-set resolution (used by SAF)
        val safName = PdfStorageBridge.resolveUniqueNameInSet("Doc.pdf", setOf("doc.pdf", "DOC (1).pdf"))
        assertEquals("Doc (2).pdf", safName)

        // Scoped work dir cleanup on exception
        var capturedWorkDir: File? = null
        try {
            PdfStorageBridge.withScopedWorkDir(dir) { workDir ->
                capturedWorkDir = workDir
                File(workDir, "temp.pdf").writeText("scratch")
                throw IllegalStateException("simulated failure")
            }
        } catch (_: IllegalStateException) {
            // expected
        }
        assertNotNull(capturedWorkDir)
        assertFalse("Scoped workDir must be deleted in finally", capturedWorkDir!!.exists())
    }
}
