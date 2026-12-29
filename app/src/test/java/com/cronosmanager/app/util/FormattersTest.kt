package com.cronosmanager.app.util

import java.nio.file.Files
import java.io.InputStream
import java.io.IOException
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FormattersTest {

    @Test
    fun computesExactChecksumsForFile() {
        val tmp = File.createTempFile("cronos-checksum-test-", ".bin")
        try {
            tmp.writeBytes("hello cronos".toByteArray(Charsets.UTF_8))
            val sums = computeFileChecksums(tmp)
            assertNotNull(sums)
            assertEquals("8dbc4492ea92f4403cb178f740f5f52c", sums!!.md5)
            assertEquals("aaba9d1bca66141a3f17d11aaa5de6503637b9db", sums.sha1)
            assertEquals("070216af3fb187e36dfcbd0466a1907f4e65acbb796c9b02b05f21726137682a", sums.sha256)
            assertEquals("c4e563ec", sums.crc32)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun returnsNullForMissingFileChecksum() {
        assertNull(computeFileChecksums(File("/nonexistent/cronos-missing-file.bin")))
    }

    @Test
    fun identifiesSupportedArchiveExtensions() {
        assertTrue(isArchive("game.zip"))
        assertTrue(isArchive("backup.7z"))
        assertTrue(isArchive("release.RAR"))
        assertTrue(isArchive("archive.tar.zst"))
        assertTrue(isArchive("disc.iso"))
        assertTrue(isArchive("mac.dmg"))
        assertTrue(isArchive("ps4.pkg"))
        assertTrue(isArchive("split.z01"))
        assertTrue(isArchive("part.001"))
        assertFalse(isArchive("readme.md"))
        assertFalse(isArchive("photo.png"))
        assertFalse(isArchive("video.mp4"))
        assertFalse(isArchive("Explorer++.exe"))
        assertFalse(isArchive("Lossless.dll"))
        assertFalse(isArchive("Exam.pdf"))
    }

    @Test
    fun formatsBytesDurationsAndNamesCleanly() {
        assertEquals("0 B", formatBytes(-42L))
        assertEquals("512 B", formatBytes(512L))
        assertEquals("1.0 MB", formatBytes(1024L * 1024L - 100L))
        assertEquals("1.0 KB", formatBytes(1024L))
        assertEquals("2.5 MB", formatBytes((2.5 * 1024 * 1024).toLong()))
        assertEquals("--", formatDuration(0L))
        assertEquals("45s", formatDuration(45L))
        assertEquals("2m 5s", formatDuration(125L))
        assertEquals("1h 1m", formatDuration(3660L))
        assertEquals("game.7z", fileName("/storage/emulated/0/Download/game.7z"))
        assertEquals("TAR.ZST", prettyFormat("tzst"))
        assertEquals("ISO", prettyFormat("iso"))
    }

    @Test
    fun detectsAllSpecCompliantArchiveSignaturesAndRejectsFalsePositives() {
        val dir = Files.createTempDirectory("cronos-magic-audit").toFile()
        try {
            clearArchiveSignatureCache()
            fun make(name: String, bytes: ByteArray): File = File(dir, name).apply { writeBytes(bytes) }

            // 1. Valid ZIP (min 30B local header) & Empty ZIP EOCD (22B)
            val validZip = ByteArray(32).apply {
                this[0] = 0x50; this[1] = 0x4B; this[2] = 0x03; this[3] = 0x04
            }
            assertEquals("ZIP", detectArchiveSignature(make("Skyrim-SE-Steamrip.com", validZip)))
            val emptyZip = ByteArray(22).apply {
                this[0] = 0x50; this[1] = 0x4B; this[2] = 0x05; this[3] = 0x06
            }
            assertEquals("ZIP", detectArchiveSignature(make("empty.com", emptyZip)))
            // Malformed 4-byte ZIP magic or wrong 4th byte must be rejected
            assertNull(detectArchiveSignature(make("trunc.com", byteArrayOf(0x50, 0x4B, 0x03, 0x04))))
            assertNull(detectArchiveSignature(make("badzip.com", ByteArray(40).apply { this[0] = 0x50; this[1] = 0x4B; this[2] = 0x03; this[3] = 0x7F })))

            // 2. RAR4 (7B magic, >= 20B) & RAR5 (8B magic, >= 20B)
            val rar4 = ByteArray(24).apply {
                byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x00).copyInto(this)
            }
            assertEquals("RAR", detectArchiveSignature(make("oldgame.com", rar4)))
            val rar5 = ByteArray(24).apply {
                byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00).copyInto(this)
            }
            assertEquals("RAR", detectArchiveSignature(make("newgame.com", rar5)))
            assertNull(detectArchiveSignature(make("bad_rar.com", ByteArray(24).apply {
                byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x09, 0x00).copyInto(this)
            })))

            // 3. 7z (min 32B header)
            val sevenZ = ByteArray(32).apply {
                byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C).copyInto(this)
            }
            assertEquals("7Z", detectArchiveSignature(make("pack.com", sevenZ)))
            assertNull(detectArchiveSignature(make("trunc7z.com", sevenZ.copyOf(10))))

            // 4. GZIP (RFC 1952: CM=0x08, reserved FLG bits 0, >= 18B)
            val validGz = ByteArray(20).apply {
                this[0] = 0x1F; this[1] = 0x8B.toByte(); this[2] = 0x08; this[3] = 0x00
            }
            assertEquals("GZIP", detectArchiveSignature(make("backup.com", validGz)))
            // Random binary starting with 1F 8B but invalid CM or reserved FLG bits -> REJECTED!
            val falseGz = ByteArray(20).apply {
                this[0] = 0x1F; this[1] = 0x8B.toByte(); this[2] = 0xFF.toByte(); this[3] = 0xE0.toByte()
            }
            assertNull(detectArchiveSignature(make("rand_gz.com", falseGz)))

            // 5. BZIP2 (BZh1..9 + pi block magic, >= 14B)
            val validBz2 = ByteArray(20).apply {
                byteArrayOf(0x42, 0x5A, 0x68, 0x39, 0x31, 0x41, 0x59, 0x26, 0x53, 0x59).copyInto(this)
            }
            assertEquals("BZIP2", detectArchiveSignature(make("data.com", validBz2)))
            val falseBz2 = ByteArray(20).apply {
                byteArrayOf(0x42, 0x5A, 0x68, 0x39, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00).copyInto(this)
            }
            assertNull(detectArchiveSignature(make("fake_bz2.com", falseBz2)))

            // 6. XZ (>= 24B) & ZSTD & ZSTD skippable frame
            val xz = ByteArray(24).apply {
                byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00).copyInto(this)
            }
            assertEquals("XZ", detectArchiveSignature(make("stream.com", xz)))
            val zstd = ByteArray(16).apply {
                byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte()).copyInto(this)
            }
            assertEquals("ZSTD", detectArchiveSignature(make("zst.com", zstd)))
            val zstdSkip = ByteArray(16).apply {
                byteArrayOf(0x50, 0x2A, 0x4D, 0x18).copyInto(this)
            }
            assertEquals("ZSTD", detectArchiveSignature(make("zst_skip.com", zstdSkip)))

            // 7. XAR (xar!, headerSize >= 28, version == 1) vs bare "xar!" text
            val validXar = ByteArray(32).apply {
                "xar!".toByteArray(Charsets.US_ASCII).copyInto(this)
                this[4] = 0x00; this[5] = 0x1C // header size = 28
                this[6] = 0x00; this[7] = 0x01 // version = 1
            }
            assertEquals("XAR", detectArchiveSignature(make("pkg.com", validXar)))
            assertTrue(isXarArchiveFile(make("pkg2.com", validXar)))
            assertNull(detectArchiveSignature(make("fake_xar.com", "xar! plain text string here 12345".toByteArray())))

            // 8. PS4 PKG & POSIX TAR
            val ps4 = ByteArray(64).apply {
                byteArrayOf(0x7F, 0x43, 0x4E, 0x54).copyInto(this)
            }
            assertEquals("PKG", detectArchiveSignature(make("ps4.com", ps4)))
            val tar = ByteArray(512).apply {
                "ustar".toByteArray(Charsets.US_ASCII).copyInto(this, destinationOffset = 257)
            }
            assertEquals("TAR", detectArchiveSignature(make("tarball.com", tar)))

            // 9. ISO 9660 (sector 17 = 0x8801) & Apple DMG UDIF (koly + v4 + 512)
            val iso = ByteArray(0x8808).apply {
                "CD001".toByteArray(Charsets.US_ASCII).copyInto(this, destinationOffset = 0x8801)
                this[0x8806] = 0x01
            }
            val isoFile = make("disc.com", iso)
            assertEquals("ISO", detectArchiveSignature(isoFile))
            assertTrue(isIso9660File(isoFile))

            val dmg = ByteArray(1024).apply {
                val base = 512
                "koly".toByteArray(Charsets.US_ASCII).copyInto(this, destinationOffset = base)
                this[base + 7] = 4 // BE version 4
                this[base + 10] = 2; this[base + 11] = 0 // BE size 512
            }
            val dmgFile = make("macapp.com", dmg)
            assertEquals("DMG", detectArchiveSignature(dmgFile))
            assertTrue(isUdifDmgFile(dmgFile))
            val fakeDmg = ByteArray(1024).apply {
                "koly".toByteArray(Charsets.US_ASCII).copyInto(this, destinationOffset = 512)
            }
            assertNull(detectArchiveSignature(make("fake_dmg.com", fakeDmg)))

            // 10. Valid SFX ZIP (MZ stub + Central Directory PK\x01\x02 + EOCD PK\x05\x06)
            val stubLen = 64
            val cdLen = 46
            val validSfx = ByteArray(stubLen + cdLen + 22).apply {
                this[0] = 'M'.code.toByte(); this[1] = 'Z'.code.toByte()
                // Central Directory header at stubLen
                this[stubLen] = 0x50; this[stubLen + 1] = 0x4B; this[stubLen + 2] = 0x01; this[stubLen + 3] = 0x02
                // EOCD at stubLen + cdLen
                val eocd = stubLen + cdLen
                this[eocd] = 0x50; this[eocd + 1] = 0x4B; this[eocd + 2] = 0x05; this[eocd + 3] = 0x06
                this[eocd + 8] = 1; this[eocd + 10] = 1 // 1 entry
                this[eocd + 12] = cdLen.toByte() // cdSize = 46
                this[eocd + 16] = stubLen.toByte() // cdOffset
            }
            assertEquals("SFX ZIP", detectArchiveSignature(make("installer.com", validSfx)))
            // Fake SFX with EOCD claiming 1 entry but NO valid PK\x01\x02 Central Directory -> REJECTED!
            val fakeSfx = validSfx.copyOf().apply { this[stubLen] = 0x00 }
            assertNull(detectArchiveSignature(make("fake_sfx.com", fakeSfx)))

            // 11. Empty file, ordinary DOS .com binary, and random bytes -> ALL REJECTED
            assertNull(detectArchiveSignature(make("empty0.com", ByteArray(0))))
            assertNull(detectArchiveSignature(make("dosprog.com", byteArrayOf(0xB4.toByte(), 0x09, 0xBA.toByte(), 0x08, 0x01, 0xCD.toByte(), 0x21, 0xC3.toByte()))))
            assertNull(detectArchiveSignature(make("noise.bin", ByteArray(1024) { (it * 37 + 13).toByte() })))

            // 12. Dedicated ZIP-based formats stay protected from archive hijacking
            for (dedicated in listOf("app.apk", "bundle.xapk", "splits.apks", "mod.aab", "doc.docx", "sheet.xlsx", "deck.pptx", "book.epub", "text.odt")) {
                assertTrue("Expected dedicated container: $dedicated", isDedicatedZipContainer(dedicated))
            }
            assertFalse(isDedicatedZipContainer("The-Elder-Scrolls-V-Skyrim-SE-Steamrip.com"))
        } finally {
            clearArchiveSignatureCache()
            dir.deleteRecursively()
        }
    }

    @Test
    fun detectsArchivesFromChunkedNonSeekableAndFailingStreams() {
        // Simulates a non-seekable SAF stream returning only 3 bytes per read() call
        class TinyChunkStream(private val data: ByteArray, private val chunkSize: Int) : InputStream() {
            private var pos = 0
            override fun read(): Int = if (pos < data.size) data[pos++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= data.size) return -1
                val take = minOf(len, chunkSize, data.size - pos)
                data.copyInto(b, off, pos, pos + take)
                pos += take
                return take
            }
        }

        val tarBytes = ByteArray(512).apply {
            "ustar".toByteArray(Charsets.US_ASCII).copyInto(this, destinationOffset = 257)
        }
        assertEquals("TAR", detectArchiveFromStream(TinyChunkStream(tarBytes, 3)))

        val zipBytes = ByteArray(40).apply {
            this[0] = 0x50; this[1] = 0x4B; this[2] = 0x03; this[3] = 0x04
        }
        assertEquals("ZIP", detectArchiveFromStream(TinyChunkStream(zipBytes, 1)))

        // Failing / revoked-permission stream must fail cleanly (return null, never throw)
        val brokenStream = object : InputStream() {
            override fun read(): Int = throw IOException("URI permission revoked")
        }
        assertNull(detectArchiveFromStream(brokenStream))
        assertNull(detectArchiveFromStream(ByteArrayInputStream(ByteArray(0))))
    }
}
