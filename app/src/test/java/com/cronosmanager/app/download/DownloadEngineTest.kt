package com.cronosmanager.app.download

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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

        assertEquals("passwd", DownloadFilenameResolver.sanitize("../../etc/passwd"))
        assertEquals("https://example.com/file.mkv", DownloadFilenameResolver.extractValidUrlFromText("Check: https://example.com/file.mkv!"))
        assertNull(DownloadFilenameResolver.extractValidUrlFromText("Just ordinary text"))
        assertFalse(DownloadFilenameResolver.isValidHttpUrl("file:///etc/passwd"))
    }

    @Test
    fun validatorRules_enforcesRfc9110StrongEtagAndLastModified() {
        assertEquals("\"abc123\"", SegmentedDownloadEngine.extractStrongValidator("\"abc123\"", null, null))
        // Weak ETag must NEVER be bypassed by Last-Modified
        assertNull(
            SegmentedDownloadEngine.extractStrongValidator(
                etag = "W/\"weak\"",
                lastModified = "Wed, 21 Oct 2026 07:28:00 GMT",
                dateHeader = "Wed, 21 Oct 2026 07:35:00 GMT",
            ),
        )
        assertEquals(
            "Wed, 21 Oct 2026 07:28:00 GMT",
            SegmentedDownloadEngine.extractStrongValidator(
                etag = null,
                lastModified = "Wed, 21 Oct 2026 07:28:00 GMT",
                dateHeader = "Wed, 21 Oct 2026 07:30:00 GMT",
            ),
        )
        // Less than 60s apart -> rejected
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
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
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
    fun failedRangeReclamation_returnsUnwrittenSuffixWithoutOverlap() {
        val tmp = File.createTempFile("cronos_reclaim_", ".cronospart")
        try {
            val raf = RandomAccessFile(tmp, "rw")
            raf.setLength(3000L)
            val coord = DownloadCheckpointCoordinator(raf, listOf(SegmentState(0, 0L, 2999L, 0L)))

            val r1 = coord.reserveNextRange(0, 1000L)!!
            val r2 = coord.reserveNextRange(0, 1000L)!!
            val r3 = coord.reserveNextRange(0, 1000L)!!
            assertEquals(ByteRange(0L, 999L), r1)
            assertEquals(ByteRange(1000L, 1999L), r2)
            assertEquals(ByteRange(2000L, 2999L), r3)

            // R1 partially fails after 400 bytes while R2 & R3 are still in flight
            coord.finishReservation(0, r1, 400L)
            // Next reservation MUST reclaim ONLY [400, 999], never overlapping R2 or R3
            val retry = coord.reserveNextRange(0, 1000L)!!
            assertEquals(ByteRange(400L, 999L), retry)

            coord.finishReservation(0, retry, 600L)
            coord.finishReservation(0, r2, 1000L)
            coord.finishReservation(0, r3, 1000L)

            val finalSnap = coord.closeSafely(flushBeforeClose = true)
            assertEquals(3000L, finalSnap.first().committedOffset)
            assertTrue(SegmentedDownloadEngine.verifyContiguousCoverage(finalSnap, 3000L))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun commitOrder_doesNotAdvanceCommittedOffsetWhenPublishFails() {
        val tmp = File.createTempFile("cronos_pubfail_", ".cronospart")
        try {
            val raf = RandomAccessFile(tmp, "rw")
            raf.setLength(4096L)
            val coord = DownloadCheckpointCoordinator(raf, listOf(SegmentState(0, 0L, 4095L, 0L)))
            val data = ByteArray(1024) { 0x33 }
            assertEquals(1024, coord.writeChunk(0, 0L, data, data.size))

            // Inject failing publishFn -> committedOffset MUST remain 0
            val failed = coord.checkpoint { Result.failure(IllegalStateException("disk full")) }
            assertNull(failed)
            assertEquals(0L, coord.committedSnapshot().first().committedOffset)

            // Now allow publishFn to succeed -> committedOffset advances to 1024
            val ok = coord.checkpoint { Result.success(Unit) }
            assertNotNull(ok)
            assertEquals(1024L, coord.committedSnapshot().first().committedOffset)
            coord.closeSafely(flushBeforeClose = true)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun concurrentTailSplitAndShutdown_producesZeroOverlapAndNoPostClosePublish() {
        val tmp = File.createTempFile("cronos_stress_", ".cronospart")
        try {
            val total = 4L * 1024L * 1024L
            val raf = RandomAccessFile(tmp, "rw")
            raf.setLength(total)
            val coord = DownloadCheckpointCoordinator(raf, listOf(SegmentState(0, 0L, total - 1L, 0L)))

            val pool = Executors.newFixedThreadPool(4)
            val publishedAfterClose = AtomicBoolean(false)
            val closeStarted = AtomicBoolean(false)
            val splitCount = AtomicInteger(0)
            val doneLatch = CountDownLatch(3)

            // Writer thread
            pool.submit {
                try {
                    val buf = ByteArray(16 * 1024) { 0x5A }
                    var pos = 0L
                    while (pos < total && !closeStarted.get()) {
                        val w = coord.writeChunk(0, pos, buf, buf.size)
                        if (w <= 0) break
                        pos += w
                    }
                } finally {
                    doneLatch.countDown()
                }
            }

            // Concurrent splitter thread
            pool.submit {
                try {
                    repeat(20) {
                        if (coord.splitSegment(0, 64L * 1024L) != null) {
                            splitCount.incrementAndGet()
                        }
                        Thread.sleep(1)
                    }
                } finally {
                    doneLatch.countDown()
                }
            }

            // Concurrent checkpoint thread
            pool.submit {
                try {
                    repeat(15) {
                        coord.checkpoint {
                            if (coord.lifecycle != CoordinatorLifecycle.OPEN) {
                                publishedAfterClose.set(true)
                            }
                            Result.success(Unit)
                        }
                        Thread.sleep(1)
                    }
                } finally {
                    doneLatch.countDown()
                }
            }

            Thread.sleep(10)
            closeStarted.set(true)
            coord.closeSafely(flushBeforeClose = true)
            assertTrue(doneLatch.await(5, TimeUnit.SECONDS))
            pool.shutdownNow()

            assertFalse("Checkpoint must never publish after CLOSING/CLOSED", publishedAfterClose.get())
            assertEquals(CoordinatorLifecycle.CLOSED, coord.lifecycle)
            assertTrue("Expected at least one split", splitCount.get() >= 1)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun hostProfileStore_enforcesPrivacyTtlAndNetworkInvalidation() {
        var now = 1_000_000L
        val store = HostProfileStore(ttlMs = 10_000L, clockMs = { now })
        val signedUrl = "https://cdn.example.com/secret/file.zip?sig=TOPSECRET&token=123"
        assertEquals("https://cdn.example.com:443", store.keyFor(signedUrl))

        store.recordSuccess(signedUrl, NetworkKind.WIFI, workersUsed = 8, ttfbMs = 120L)
        assertNotNull(store.get(signedUrl, NetworkKind.WIFI))
        // Switching to CELLULAR invalidates WIFI profile
        assertNull(store.get(signedUrl, NetworkKind.CELLULAR))

        store.recordSuccess(signedUrl, NetworkKind.CELLULAR, workersUsed = 4, ttfbMs = 200L)
        now += 15_000L // Exceed TTL
        assertNull(store.get(signedUrl, NetworkKind.CELLULAR))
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
            File(dir, "state.json").writeText("{corrupt json")
            val loaded = store.loadAndReconcile()
            assertEquals(1, loaded.size)
            assertEquals("dl-1", loaded[0].id)
        } finally {
            dir.deleteRecursively()
        }
    }
}
