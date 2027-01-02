package com.cronosmanager.app.download

import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadEngineTest {

    @Test
    fun filenameResolver_parsesRfc5987AndSanitizesTraversal() {
        val rfc = DownloadFilenameResolver.resolve(
            url = "https://cdn.example.com/dl?id=123",
            contentDisposition = """attachment; filename="fallback.zip"; filename*=UTF-8''My%20Game%20v1.2.zip""",
        )
        assertEquals("My Game v1.2.zip", rfc)

        val traversal = DownloadFilenameResolver.sanitize("../../etc/passwd")
        assertEquals("passwd", traversal)

        val shared = DownloadFilenameResolver.extractValidUrlFromText("Check this out: https://example.com/file.mkv!")
        assertEquals("https://example.com/file.mkv", shared)
        assertNull(DownloadFilenameResolver.extractValidUrlFromText("Just ordinary text without links"))
        assertFalse(DownloadFilenameResolver.isValidHttpUrl("file:///etc/passwd"))
        assertFalse(DownloadFilenameResolver.isValidHttpUrl("javascript:alert(1)"))
    }

    @Test
    fun validatorRules_enforcesStrongEtagAndRfc9110LastModified() {
        assertEquals("\"abc123\"", SegmentedDownloadEngine.extractStrongValidator("\"abc123\"", null, null))
        assertNull(SegmentedDownloadEngine.extractStrongValidator("W/\"weak\"", null, null))
        assertEquals(
            "Wed, 21 Oct 2026 07:28:00 GMT",
            SegmentedDownloadEngine.extractStrongValidator(
                etag = null,
                lastModified = "Wed, 21 Oct 2026 07:28:00 GMT",
                dateHeader = "Wed, 21 Oct 2026 07:30:00 GMT",
            ),
        )
        // Less than 60s apart -> not a strong validator
        assertNull(
            SegmentedDownloadEngine.extractStrongValidator(
                etag = null,
                lastModified = "Wed, 21 Oct 2026 07:29:30 GMT",
                dateHeader = "Wed, 21 Oct 2026 07:30:00 GMT",
            ),
        )
    }

    @Test
    fun probe_detectsRangeSupportAnd416() {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/range" -> MockResponse()
                        .setResponseCode(206)
                        .addHeader("Content-Range", "bytes 0-0/10485760")
                        .addHeader("ETag", "\"strong-v1\"")
                        .setBody("A")
                    "/norange" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Length", "512")
                        .setBody("X".repeat(512))
                    "/empty416" -> MockResponse()
                        .setResponseCode(416)
                        .addHeader("Content-Range", "bytes */0")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val engine = SegmentedDownloadEngine()
            val p1 = engine.probe(server.url("/range").toString(), emptyMap())
            assertTrue(p1.supportsRange)
            assertEquals(10_485_760L, p1.totalBytes)
            assertEquals("\"strong-v1\"", p1.strongValidator)

            val p2 = engine.probe(server.url("/norange").toString(), emptyMap())
            assertFalse(p2.supportsRange)
            assertEquals(512L, p2.totalBytes)

            val p3 = engine.probe(server.url("/empty416").toString(), emptyMap())
            assertFalse(p3.supportsRange)
            assertEquals(0L, p3.totalBytes)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun checkpointCoordinator_splitsSegmentsAndFlushesAtomically() {
        val tmp = File.createTempFile("cronos_coord_", ".cronospart")
        try {
            val raf = RandomAccessFile(tmp, "rw")
            raf.setLength(4L * 1024L * 1024L)
            val initSegs = SegmentedDownloadEngine.computeInitialSegments(4L * 1024L * 1024L, 2, true)
            val coord = DownloadCheckpointCoordinator(raf, initSegs)
            val stolen = coord.tryStealSegment(512L * 1024L)
            assertNotNull(stolen)
            val chunk = ByteArray(1024) { 0x42 }
            assertEquals(chunk.size, coord.writeChunk(0, 0L, chunk, chunk.size))
            val snap = coord.closeSafely(flushBeforeClose = true)
            assertEquals(1024L, snap.first { it.id == 0 }.committedOffset)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun liveStreamCarve_producesDisjointContiguousRangesAndClampsWrites() {
        val tmp = File.createTempFile("cronos_carve_", ".cronospart")
        try {
            val total = 8L * 1024L * 1024L
            val raf = RandomAccessFile(tmp, "rw")
            raf.setLength(total)
            val seg0 = SegmentState(id = 0, start = 0L, end = total - 1L, committedOffset = 0L)
            val coord = DownloadCheckpointCoordinator(raf, listOf(seg0))

            // Simulate worker 0 writing 256 KB before parallel carving
            val initialBuf = ByteArray(256 * 1024) { 0x11 }
            assertEquals(initialBuf.size, coord.writeChunk(0, 0L, initialBuf, initialBuf.size))

            val carved = coord.carveFromLiveStream(additionalCount = 3, minChunkBytes = 512L * 1024L)
            assertEquals(3, carved.size)

            val snap = coord.forceAndSnapshot()
            assertEquals(4, snap.size)
            // Verify zero overlap and contiguous coverage
            var expectedStart = 0L
            for (s in snap) {
                assertEquals(expectedStart, s.start)
                assertTrue(s.end >= s.start)
                expectedStart = s.end + 1L
            }
            assertEquals(total, expectedStart)

            // Verify writeChunk clamps at segment 0's carved end (cannot overwrite segment 1)
            val seg0End = coord.currentEndFor(0)
            val overflow = ByteArray(1024) { 0x22 }
            val written = coord.writeChunk(0, seg0End - 9L, overflow, overflow.size)
            assertEquals(10, written)

            coord.closeSafely(flushBeforeClose = true)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun httpErrorMapping_distinguishesExpiredLinksFromServerErrors() {
        assertEquals(DownloadErrorCode.LINK_EXPIRED, SegmentedDownloadEngine.mapHttpError(403).code)
        assertEquals(DownloadErrorCode.LINK_EXPIRED, SegmentedDownloadEngine.mapHttpError(410).code)
        assertEquals(DownloadErrorCode.HTTP_ERROR, SegmentedDownloadEngine.mapHttpError(503).code)
        assertEquals(1, SegmentedDownloadEngine.initialAutoWorkerCount(1024L * 1024L, true))
        assertEquals(4, SegmentedDownloadEngine.initialAutoWorkerCount(25L * 1024L * 1024L, true))
    }

    @Test
    fun store_recoversFromBackupWhenPrimaryCorrupt() = runBlocking {
        val dir = File.createTempFile("cronos_store_", "").apply { delete(); mkdirs() }
        val stage = File(dir, "staging").apply { mkdirs() }
        try {
            val store = DownloadStore(dir, stage)
            val item = DownloadItem(
                id = "dl-1",
                url = "https://example.com/a.zip",
                fileName = "a.zip",
                destinationDir = dir.absolutePath,
                status = DownloadStatus.COMPLETED,
                totalBytes = 100L,
                downloadedBytes = 100L,
            )
            store.save(listOf(item))
            store.save(listOf(item.copy(fileName = "a2.zip")))
            // Corrupt primary state.json; backup should recover cleanly
            File(dir, "state.json").writeText("{corrupt json")
            val loaded = store.loadAndReconcile()
            assertEquals(1, loaded.size)
            assertEquals("dl-1", loaded[0].id)
        } finally {
            dir.deleteRecursively()
        }
    }
}
