package com.cronosmanager.app.pdf

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6 Batch 1 (Hardened) — Dependency Security Gate.
 * Verifies binary & runtime compatibility between pdfbox-android 2.0.27.0 and
 * Gradle-pinned Bouncy Castle 1.87 using independently generated (pypdf) encrypted
 * PDF fixtures across RC4-128, AES-128, AES-256, and owner-password-only PDFs,
 * plus unsupported encryption and corrupt/truncated PDF handling.
 */
class PdfDependencyGateTest {

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("cronos-pdf-gate-").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun copyFixture(resourcePath: String, dest: File): ByteArray {
        val stream = javaClass.classLoader?.getResourceAsStream(resourcePath)
        assertNotNull("Missing test fixture resource: $resourcePath", stream)
        val bytes = stream!!.use { it.readBytes() }
        dest.writeBytes(bytes)
        return bytes
    }

    @Test
    fun bouncyCastleVersionIsPatchedAndNotVulnerable172() {
        val versionStr = BouncyCastleProvider().versionStr
        val numeric = versionStr.toDoubleOrNull()
        assertNotNull("Unexpected Bouncy Castle version string: $versionStr", numeric)
        assertTrue(
            "Expected Bouncy Castle >= 1.87 to remediate 1.72 CVEs, got $versionStr",
            numeric!! >= 1.87,
        )
    }

    @Test
    fun pdfBoxUnlocksExternallyGeneratedRc4_128_Aes128_AndAes256Fixtures() = withTempDir { dir ->
        val fixtures = listOf(
            "pdf_fixtures/ext_rc4_128.pdf" to "rc4-128",
            "pdf_fixtures/ext_aes_128.pdf" to "aes-128",
            "pdf_fixtures/ext_aes_256.pdf" to "aes-256",
        )

        for ((resourcePath, label) in fixtures) {
            val lockedFile = File(dir, "$label-locked.pdf")
            val unlockedFile = File(dir, "$label-unlocked.pdf")
            val originalBytes = copyFixture(resourcePath, lockedFile)

            // Incorrect password MUST fail with InvalidPasswordException
            var wrongRejected = false
            try {
                PDDocument.load(lockedFile, "wrong-pass", MemoryUsageSetting.setupTempFileOnly()).use { }
            } catch (_: InvalidPasswordException) {
                wrongRejected = true
            }
            assertTrue("$label: wrong password must be rejected", wrongRejected)

            // Valid user password MUST unlock, strip security, and save an unencrypted copy
            PDDocument.load(lockedFile, "user-pass", MemoryUsageSetting.setupTempFileOnly()).use { doc ->
                assertTrue("$label: fixture must be encrypted", doc.isEncrypted)
                doc.isAllSecurityToBeRemoved = true
                doc.save(unlockedFile)
            }

            // Reopen unlocked output with empty password and verify page integrity
            PDDocument.load(unlockedFile, "", MemoryUsageSetting.setupTempFileOnly()).use { unlocked ->
                assertFalse("$label: unlocked output must not be encrypted", unlocked.isEncrypted)
                assertEquals("$label: page count must be preserved", 2, unlocked.numberOfPages)
            }

            // Original encrypted source MUST remain byte-for-byte untouched
            assertArrayEquals("$label: original fixture must remain untouched", originalBytes, lockedFile.readBytes())
        }
    }

    @Test
    fun ownerPasswordOnlyFixtureOpensWithEmptyPasswordAndUnlocksCleanly() = withTempDir { dir ->
        val lockedFile = File(dir, "owner-only.pdf")
        val unlockedFile = File(dir, "owner-only-unlocked.pdf")
        val originalBytes = copyFixture("pdf_fixtures/ext_owner_only_aes128.pdf", lockedFile)

        // Owner-restriction-only PDF opens with empty user password
        PDDocument.load(lockedFile, "", MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            assertTrue("Owner-only fixture should be marked encrypted", doc.isEncrypted)
            doc.isAllSecurityToBeRemoved = true
            doc.save(unlockedFile)
        }

        PDDocument.load(unlockedFile, "", MemoryUsageSetting.setupTempFileOnly()).use { unlocked ->
            assertFalse("Unlocked output must not be encrypted", unlocked.isEncrypted)
            assertEquals(2, unlocked.numberOfPages)
        }

        assertArrayEquals("Original owner-only source must remain untouched", originalBytes, lockedFile.readBytes())
    }

    @Test
    fun unsupportedEncryptionHandlerIsRejectedCleanlyWithoutModifyingSource() = withTempDir { dir ->
        val unsupportedPdf = File(dir, "unsupported-encrypt.pdf")
        // Minimal PDF skeleton declaring an unsupported custom security filter
        val raw = (
            "%PDF-1.7\n" +
                "1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n" +
                "2 0 obj << /Type /Pages /Kids [] /Count 0 >> endobj\n" +
                "3 0 obj << /Filter /Cronos.UnsupportedDRM /V 4 /R 4 >> endobj\n" +
                "xref\n0 4\n" +
                "0000000000 65535 f \n" +
                "0000000009 00000 n \n" +
                "0000000058 00000 n \n" +
                "0000000110 00000 n \n" +
                "trailer << /Size 4 /Root 1 0 R /Encrypt 3 0 R >>\n" +
                "startxref\n173\n%%EOF\n"
            ).toByteArray(Charsets.US_ASCII)
        unsupportedPdf.writeBytes(raw)

        var failedCleanly = false
        try {
            PDDocument.load(unsupportedPdf, "any-pass", MemoryUsageSetting.setupTempFileOnly()).use { }
        } catch (e: IOException) {
            failedCleanly = e !is InvalidPasswordException
        }
        assertTrue("Unsupported encryption filter must fail with non-password IOException", failedCleanly)
        assertArrayEquals("Source file must remain untouched", raw, unsupportedPdf.readBytes())
    }

    @Test
    fun corruptedAndTruncatedPdfIsRejectedCleanly() = withTempDir { dir ->
        val corruptPdf = File(dir, "corrupt.pdf")
        val garbage = "%PDF-1.7\n%truncated-corrupt-payload\n".toByteArray(Charsets.US_ASCII)
        corruptPdf.writeBytes(garbage)

        var threwIo = false
        try {
            PDDocument.load(corruptPdf, "", MemoryUsageSetting.setupTempFileOnly()).use { }
        } catch (_: IOException) {
            threwIo = true
        }
        assertTrue("Corrupt/truncated PDF must fail with IOException", threwIo)
        assertArrayEquals("Corrupt source file must remain untouched", garbage, corruptPdf.readBytes())
    }
}
