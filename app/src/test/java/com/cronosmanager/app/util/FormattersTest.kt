package com.cronosmanager.app.util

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
}
