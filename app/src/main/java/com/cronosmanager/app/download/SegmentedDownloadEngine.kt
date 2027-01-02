package com.cronosmanager.app.download

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.cronosmanager.app.data.FileOperations
import com.cronosmanager.app.data.SafTree
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Per-download checkpoint coordinator synchronizing concurrent FileChannel positional writes
 * with durable fdatasync (`channel.force(false)`) barriers and cancellation/close safety.
 */
internal class DownloadCheckpointCoordinator(
    private val raf: RandomAccessFile,
    initialSegments: List<SegmentState>,
) {
    private val channel: FileChannel = raf.channel
    private val rwLock = ReentrantReadWriteLock()
    private val closed = AtomicBoolean(false)

    private class MutableSegment(
        val id: Int,
        val start: Long,
        @Volatile var end: Long,
        @Volatile var writtenOffset: Long,
        @Volatile var committedOffset: Long,
    )

    private val segments = mutableListOf<MutableSegment>().apply {
        initialSegments.forEach { s ->
            add(MutableSegment(s.id, s.start, s.end, s.committedOffset, s.committedOffset))
        }
    }

    val totalWrittenBytes = AtomicLong(
        initialSegments.sumOf { (it.committedOffset - it.start).coerceAtLeast(0L) },
    )

    fun writeChunk(segmentId: Int, offset: Long, data: ByteArray, length: Int): Boolean {
        if (length <= 0) return true
        rwLock.read {
            if (closed.get()) return false
            val buf = ByteBuffer.wrap(data, 0, length)
            var pos = offset
            while (buf.hasRemaining()) {
                val written = channel.write(buf, pos)
                if (written <= 0) throw IOException("FileChannel wrote 0 bytes at offset $pos")
                pos += written
            }
            val seg = segments.firstOrNull { it.id == segmentId }
            if (seg != null) {
                seg.writtenOffset = pos
            }
            totalWrittenBytes.addAndGet(length.toLong())
            return true
        }
    }

    /**
     * Dynamically splits the largest remaining active segment in half if its remaining size
     * is >= [minSplitBytes]. Returns the newly created [SegmentState] or null.
     */
    fun tryStealSegment(minSplitBytes: Long): SegmentState? {
        rwLock.write {
            if (closed.get()) return null
            val candidate = segments
                .filter { it.end >= it.start && (it.end + 1L - it.writtenOffset) >= minSplitBytes * 2L }
                .maxByOrNull { it.end + 1L - it.writtenOffset }
                ?: return null

            val remaining = candidate.end + 1L - candidate.writtenOffset
            val splitPoint = candidate.writtenOffset + (remaining / 2L)
            val newId = (segments.maxOfOrNull { it.id } ?: -1) + 1
            val newSeg = MutableSegment(
                id = newId,
                start = splitPoint,
                end = candidate.end,
                writtenOffset = splitPoint,
                committedOffset = splitPoint,
            )
            candidate.end = splitPoint - 1L
            segments.add(newSeg)
            return SegmentState(newSeg.id, newSeg.start, newSeg.end, newSeg.committedOffset)
        }
    }

    fun currentEndFor(segmentId: Int): Long {
        rwLock.read {
            return segments.firstOrNull { it.id == segmentId }?.end ?: -1L
        }
    }

    /**
     * Acquires exclusive write lock, flushes dirty page-cache bytes to flash via `force(false)`,
     * advances every segment's `committedOffset = writtenOffset`, and returns an immutable snapshot.
     */
    fun forceAndSnapshot(): List<SegmentState> {
        rwLock.write {
            if (!closed.get()) {
                runCatching { channel.force(false) }
                segments.forEach { it.committedOffset = it.writtenOffset }
            }
            return segments.map { SegmentState(it.id, it.start, it.end, it.committedOffset) }
        }
    }

    fun closeSafely(flushBeforeClose: Boolean): List<SegmentState> {
        rwLock.write {
            if (closed.compareAndSet(false, true)) {
                if (flushBeforeClose) {
                    runCatching { channel.force(false) }
                    segments.forEach { it.committedOffset = it.writtenOffset }
                }
                runCatching { channel.close() }
                runCatching { raf.close() }
            }
            return segments.map { SegmentState(it.id, it.start, it.end, it.committedOffset) }
        }
    }
}

data class ProbeResult(
    val finalUrl: String,
    val totalBytes: Long,
    val supportsRange: Boolean,
    val strongValidator: String?,
    val contentDisposition: String?,
    val mimeType: String?,
)

class DownloadEngineException(
    val code: DownloadErrorCode,
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Pure-Kotlin high-throughput segmented HTTP download engine built on OkHttp 4.12 + NIO FileChannel.
 */
class SegmentedDownloadEngine(
    private val client: OkHttpClient = buildDefaultClient(),
) {
    companion object {
        private const val MIN_SEGMENTED_SIZE_BYTES = 2L * 1024L * 1024L
        private const val MIN_SPLIT_BYTES = 512L * 1024L
        private const val BUFFER_BYTES = 128 * 1024
        private const val CHECKPOINT_INTERVAL_MS = 5_000L
        private const val CHECKPOINT_INTERVAL_BYTES = 4L * 1024L * 1024L
        private const val MAX_RETRIES = 5
        private const val MAX_REDIRECTS = 10
        private val contentRangeRegex = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
        private val unsatisfiedRangeRegex = Regex("""bytes\s+\*/(\d+)""", RegexOption.IGNORE_CASE)

        fun buildDefaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(true)
            .build()

        /**
         * RFC 9110 §8.8.2.2 validator selection:
         *  1. Strong ETag (non-empty and not prefixed with `W/`).
         *  2. Strong Last-Modified only when server `Date` is present and `(Date - Last-Modified) >= 60s`.
         */
        fun extractStrongValidator(etag: String?, lastModified: String?, dateHeader: String?): String? {
            val cleanEtag = etag?.trim()
            if (!cleanEtag.isNullOrEmpty() && !cleanEtag.startsWith("W/", ignoreCase = true)) {
                return cleanEtag
            }
            val lm = lastModified?.trim()
            val dt = dateHeader?.trim()
            if (!lm.isNullOrEmpty() && !dt.isNullOrEmpty()) {
                val lmSec = parseHttpDateEpochSeconds(lm)
                val dtSec = parseHttpDateEpochSeconds(dt)
                if (lmSec != null && dtSec != null && (dtSec - lmSec) >= 60L) {
                    return lm
                }
            }
            return null
        }

        private fun parseHttpDateEpochSeconds(value: String): Long? = runCatching {
            ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toEpochSecond()
        }.getOrNull()

        fun parseContentRange(header: String?): Triple<Long, Long, Long>? {
            if (header.isNullOrBlank()) return null
            val m = contentRangeRegex.find(header.trim()) ?: return null
            val start = m.groupValues[1].toLongOrNull() ?: return null
            val end = m.groupValues[2].toLongOrNull() ?: return null
            val total = m.groupValues[3].toLongOrNull() ?: -1L
            if (start < 0L || end < start) return null
            return Triple(start, end, total)
        }

        fun parseUnsatisfiedRangeTotal(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val m = unsatisfiedRangeRegex.find(header.trim()) ?: return null
            return m.groupValues[1].toLongOrNull()
        }

        fun computeInitialSegments(totalBytes: Long, maxConnections: Int, supportsRange: Boolean): List<SegmentState> {
            if (!supportsRange || totalBytes <= 0L || totalBytes < MIN_SEGMENTED_SIZE_BYTES || maxConnections <= 1) {
                val end = if (totalBytes > 0L) totalBytes - 1L else -1L
                return listOf(SegmentState(id = 0, start = 0L, end = end, committedOffset = 0L))
            }
            val count = maxConnections.coerceIn(1, 16)
            val chunkSize = totalBytes / count
            return (0 until count).map { idx ->
                val start = idx * chunkSize
                val end = if (idx == count - 1) totalBytes - 1L else ((idx + 1) * chunkSize - 1L)
                SegmentState(id = idx, start = start, end = end, committedOffset = start)
            }
        }

        fun verifyContiguousCoverage(segments: List<SegmentState>, totalBytes: Long): Boolean {
            if (totalBytes <= 0L || segments.isEmpty()) return false
            val sorted = segments.sortedBy { it.start }
            var expected = 0L
            for (seg in sorted) {
                if (seg.start != expected) return false
                if (!seg.isComplete) return false
                expected = seg.end + 1L
            }
            return expected == totalBytes
        }

        fun computeSha256Hex(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(128 * 1024)
            FileInputStream(file).use { fis ->
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        }
    }

    /**
     * Executes an HTTP request following up to [MAX_REDIRECTS] hops while enforcing:
     *  - Only `http` / `https` redirect targets allowed.
     *  - `Cookie` and `Authorization` headers stripped automatically on cross-origin redirects.
     */
    internal fun executeWithSafeRedirects(
        initialUrl: String,
        headers: Map<String, String>,
        rangeHeader: String? = null,
        ifRangeHeader: String? = null,
        activeCalls: MutableSet<Call>? = null,
    ): Pair<String, Response> {
        var currentUrl = initialUrl
        var currentHeaders = headers.toMutableMap()

        for (hop in 0..MAX_REDIRECTS) {
            if (!DownloadFilenameResolver.isValidHttpUrl(currentUrl)) {
                throw DownloadEngineException(DownloadErrorCode.INVALID_URL, "Blocked unsupported URL scheme")
            }
            val builder = Request.Builder().url(currentUrl).get()
            currentHeaders.forEach { (k, v) -> builder.header(k, v) }
            if (rangeHeader != null) builder.header("Range", rangeHeader)
            if (ifRangeHeader != null) builder.header("If-Range", ifRangeHeader)

            val call = client.newCall(builder.build())
            activeCalls?.let { synchronized(it) { it.add(call) } }
            val response = try {
                call.execute()
            } finally {
                activeCalls?.let { synchronized(it) { it.remove(call) } }
            }

            if (response.code in listOf(301, 302, 303, 307, 308)) {
                val location = response.header("Location")
                val resolved = location?.let { response.request.url.resolve(it) }
                val prevHost = response.request.url.host
                val prevScheme = response.request.url.scheme
                val prevPort = response.request.url.port
                response.close()
                if (resolved == null) {
                    throw DownloadEngineException(DownloadErrorCode.HTTP_ERROR, "Invalid redirect Location header")
                }
                val crossOrigin = !resolved.host.equals(prevHost, ignoreCase = true) ||
                    !resolved.scheme.equals(prevScheme, ignoreCase = true) ||
                    resolved.port != prevPort
                if (crossOrigin) {
                    currentHeaders.keys.removeAll {
                        it.equals("Cookie", ignoreCase = true) || it.equals("Authorization", ignoreCase = true)
                    }
                }
                currentUrl = resolved.toString()
                continue
            }
            return currentUrl to response
        }
        throw DownloadEngineException(DownloadErrorCode.HTTP_ERROR, "Too many redirects (>$MAX_REDIRECTS)")
    }

    /**
     * Validates Range support with an actual `GET` (`Range: bytes=0-0`) request rather than
     * relying solely on `Accept-Ranges`.
     */
    fun probe(url: String, headers: Map<String, String>, activeCalls: MutableSet<Call>? = null): ProbeResult {
        val (finalUrl, resp) = executeWithSafeRedirects(
            initialUrl = url,
            headers = headers,
            rangeHeader = "bytes=0-0",
            activeCalls = activeCalls,
        )
        resp.use { r ->
            val disp = r.header("Content-Disposition")
            val mime = r.header("Content-Type")?.substringBefore(';')?.trim()
            val validator = extractStrongValidator(
                etag = r.header("ETag"),
                lastModified = r.header("Last-Modified"),
                dateHeader = r.header("Date"),
            )
            return when (r.code) {
                206 -> {
                    val parsed = parseContentRange(r.header("Content-Range"))
                    val total = parsed?.third?.takeIf { it > 0L } ?: r.body?.contentLength()?.takeIf { it > 0L } ?: -1L
                    ProbeResult(
                        finalUrl = finalUrl,
                        totalBytes = total,
                        supportsRange = total > 0L,
                        strongValidator = validator,
                        contentDisposition = disp,
                        mimeType = mime,
                    )
                }
                200 -> {
                    val total = r.header("Content-Length")?.toLongOrNull() ?: r.body?.contentLength() ?: -1L
                    ProbeResult(
                        finalUrl = finalUrl,
                        totalBytes = total,
                        supportsRange = false,
                        strongValidator = validator,
                        contentDisposition = disp,
                        mimeType = mime,
                    )
                }
                416 -> {
                    val total = parseUnsatisfiedRangeTotal(r.header("Content-Range")) ?: 0L
                    ProbeResult(
                        finalUrl = finalUrl,
                        totalBytes = total,
                        supportsRange = false,
                        strongValidator = validator,
                        contentDisposition = disp,
                        mimeType = mime,
                    )
                }
                else -> throw DownloadEngineException(
                    DownloadErrorCode.HTTP_ERROR,
                    "Server returned HTTP ${r.code}",
                )
            }
        }
    }

    /**
     * Executes a full download (probe -> segmented or single-stream transfer -> durable checkpoints
     * -> checksum verification -> atomic local or SAF finalization).
     */
    suspend fun executeDownload(
        context: Context,
        initialItem: DownloadItem,
        stagingDir: File,
        onStateChanged: suspend (DownloadItem) -> Unit,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): DownloadItem {
        val activeCalls = mutableSetOf<Call>()
        var item = initialItem

        try {
            // Fast path: interrupted-copy recovery during SAF FINALIZING
            if (item.isSafDestination && item.stagingPath != null) {
                val existingStage = File(item.stagingPath)
                if (existingStage.isFile && item.totalBytes > 0L && existingStage.length() == item.totalBytes &&
                    verifyContiguousCoverage(item.segments, item.totalBytes)
                ) {
                    return finalizeDownload(context, item, existingStage, onStateChanged)
                }
            }

            // 1. PROBING
            item = item.copy(status = DownloadStatus.PROBING, errorCode = null, errorMessage = null, updatedAtMs = System.currentTimeMillis())
            onStateChanged(item)

            val probe = probe(item.url, item.requestHeaders, activeCalls)
            val resolvedName = DownloadFilenameResolver.resolve(
                url = probe.finalUrl,
                contentDisposition = probe.contentDisposition,
                mimeType = probe.mimeType ?: item.mimeType,
                userProvidedName = item.fileName.takeIf { it.isNotBlank() && it != "download.bin" },
            )

            // Determine whether existing partial state can be safely resumed
            val validatorMatches = item.strongValidator != null &&
                probe.strongValidator != null &&
                item.strongValidator == probe.strongValidator &&
                item.totalBytes > 0L &&
                item.totalBytes == probe.totalBytes &&
                probe.supportsRange

            val workFile = resolveWorkFile(item, resolvedName, stagingDir)
            workFile.parentFile?.mkdirs()

            val canResume = validatorMatches &&
                item.segments.isNotEmpty() &&
                workFile.isFile &&
                workFile.length() >= (item.segments.maxOfOrNull { it.committedOffset } ?: 0L)

            val segments = if (canResume) {
                item.segments
            } else {
                if (workFile.exists()) runCatching { workFile.delete() }
                computeInitialSegments(probe.totalBytes, item.maxConnections, probe.supportsRange)
            }

            // Pre-flight storage space check
            if (probe.totalBytes > 0L) {
                val checkDir = workFile.parentFile ?: context.filesDir
                val avail = runCatching { StatFs(checkDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
                val needed = (probe.totalBytes - segments.sumOf { it.downloadedBytes }).coerceAtLeast(0L) + (32L * 1024L * 1024L)
                if (avail < needed) {
                    throw DownloadEngineException(
                        DownloadErrorCode.INSUFFICIENT_STORAGE,
                        "Not enough free space to download this file",
                    )
                }
            }

            item = item.copy(
                finalUrl = probe.finalUrl,
                fileName = resolvedName,
                mimeType = probe.mimeType ?: item.mimeType,
                totalBytes = probe.totalBytes,
                supportsRange = probe.supportsRange,
                strongValidator = probe.strongValidator,
                stagingPath = if (item.isSafDestination) workFile.absolutePath else null,
                segments = segments,
                downloadedBytes = segments.sumOf { it.downloadedBytes },
                status = DownloadStatus.RUNNING,
                updatedAtMs = System.currentTimeMillis(),
            )
            onStateChanged(item)

            // 2. TRANSFER
            val raf = RandomAccessFile(workFile, "rw")
            if (!canResume && probe.totalBytes > 0L) {
                runCatching { raf.setLength(probe.totalBytes) }
            }
            val coordinator = DownloadCheckpointCoordinator(raf, segments)
            val activeWorkers = AtomicInteger(0)

            var lastProgressMs = System.currentTimeMillis()
            var lastProgressBytes = coordinator.totalWrittenBytes.get()
            var emaSpeed = 0.0
            var lastCheckpointMs = System.currentTimeMillis()
            var lastCheckpointBytes = coordinator.totalWrittenBytes.get()

            val transferScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val firstError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)

            try {
                if (!probe.supportsRange || probe.totalBytes <= 0L) {
                    // Single-connection streaming download
                    activeWorkers.set(1)
                    streamSingleConnection(
                        url = probe.finalUrl,
                        headers = item.requestHeaders,
                        coordinator = coordinator,
                        activeCalls = activeCalls,
                        onBytesWritten = {
                            val now = System.currentTimeMillis()
                            val written = coordinator.totalWrittenBytes.get()
                            if (now - lastProgressMs >= 250L) {
                                val dt = (now - lastProgressMs).coerceAtLeast(1L)
                                val inst = ((written - lastProgressBytes) * 1000.0) / dt.toDouble()
                                emaSpeed = if (emaSpeed == 0.0) inst else (0.3 * inst + 0.7 * emaSpeed)
                                lastProgressMs = now
                                lastProgressBytes = written
                                val eta = if (probe.totalBytes > 0L && emaSpeed > 1.0) {
                                    ((probe.totalBytes - written).coerceAtLeast(0L) / emaSpeed).toLong()
                                } else null
                                onProgress(DownloadProgressSnapshot(item.id, written, probe.totalBytes, emaSpeed.toLong(), eta, 1))
                            }
                            if (now - lastCheckpointMs >= CHECKPOINT_INTERVAL_MS || written - lastCheckpointBytes >= CHECKPOINT_INTERVAL_BYTES) {
                                val snap = coordinator.forceAndSnapshot()
                                lastCheckpointMs = now
                                lastCheckpointBytes = written
                                item = item.copy(segments = snap, downloadedBytes = written, updatedAtMs = now)
                                onStateChanged(item)
                            }
                        },
                    )
                } else {
                    // Multi-connection segmented download with dynamic segment stealing
                    val jobs = mutableListOf<Job>()
                    val pendingSegments = ArrayDeque(segments.filter { !it.isComplete })
                    val queueLock = Any()

                    val workerCount = minOf(item.maxConnections.coerceIn(1, 16), maxOf(1, pendingSegments.size))
                    repeat(workerCount) {
                        val job = transferScope.launch {
                            activeWorkers.incrementAndGet()
                            try {
                                while (isActive && firstError.get() == null) {
                                    val seg = synchronized(queueLock) {
                                        if (pendingSegments.isNotEmpty()) pendingSegments.removeFirst() else null
                                    } ?: coordinator.tryStealSegment(MIN_SPLIT_BYTES) ?: break

                                    downloadSegmentWithRetry(
                                        item = item,
                                        initialSegment = seg,
                                        coordinator = coordinator,
                                        activeCalls = activeCalls,
                                    )
                                }
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                firstError.compareAndSet(null, t)
                            } finally {
                                activeWorkers.decrementAndGet()
                            }
                        }
                        jobs.add(job)
                    }

                    // Progress & durable checkpoint ticker loop
                    while (jobs.any { it.isActive }) {
                        delay(250L)
                        firstError.get()?.let { err ->
                            jobs.forEach { it.cancel() }
                            throw err
                        }
                        val now = System.currentTimeMillis()
                        val written = coordinator.totalWrittenBytes.get()
                        val dt = (now - lastProgressMs).coerceAtLeast(1L)
                        val inst = ((written - lastProgressBytes) * 1000.0) / dt.toDouble()
                        emaSpeed = if (emaSpeed == 0.0) inst else (0.3 * inst + 0.7 * emaSpeed)
                        lastProgressMs = now
                        lastProgressBytes = written
                        val eta = if (probe.totalBytes > 0L && emaSpeed > 1.0) {
                            ((probe.totalBytes - written).coerceAtLeast(0L) / emaSpeed).toLong()
                        } else null
                        onProgress(DownloadProgressSnapshot(item.id, written, probe.totalBytes, emaSpeed.toLong(), eta, activeWorkers.get()))

                        if (now - lastCheckpointMs >= CHECKPOINT_INTERVAL_MS || written - lastCheckpointBytes >= CHECKPOINT_INTERVAL_BYTES) {
                            val snap = coordinator.forceAndSnapshot()
                            lastCheckpointMs = now
                            lastCheckpointBytes = written
                            item = item.copy(segments = snap, downloadedBytes = written, updatedAtMs = now)
                            onStateChanged(item)
                        }
                    }

                    jobs.forEach { it.join() }
                    firstError.get()?.let { throw it }
                }

                // Final durable flush before close
                val finalSegments = coordinator.closeSafely(flushBeforeClose = true)
                val finalWritten = coordinator.totalWrittenBytes.get()
                item = item.copy(
                    segments = finalSegments,
                    downloadedBytes = finalWritten,
                    updatedAtMs = System.currentTimeMillis(),
                )

                // Verify integrity (contiguous coverage + file length + optional SHA-256)
                if (probe.totalBytes > 0L) {
                    if (probe.supportsRange && !verifyContiguousCoverage(finalSegments, probe.totalBytes)) {
                        throw DownloadEngineException(DownloadErrorCode.FILE_IO_ERROR, "Incomplete segment coverage")
                    }
                    if (workFile.length() != probe.totalBytes) {
                        throw DownloadEngineException(
                            DownloadErrorCode.FILE_IO_ERROR,
                            "Downloaded size mismatch (${workFile.length()} != ${probe.totalBytes})",
                        )
                    }
                }

                val expectedHash = item.expectedSha256?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
                if (expectedHash != null) {
                    val actualHash = computeSha256Hex(workFile)
                    if (actualHash != expectedHash) {
                        throw DownloadEngineException(
                            DownloadErrorCode.CHECKSUM_MISMATCH,
                            "SHA-256 checksum mismatch",
                        )
                    }
                }

                // 3. ATOMIC FINALIZATION
                return finalizeDownload(context, item, workFile, onStateChanged)
            } catch (ce: CancellationException) {
                synchronized(activeCalls) { activeCalls.forEach { runCatching { it.cancel() } } }
                transferScope.coroutineContext[Job]?.cancelAndJoin()
                val committed = coordinator.closeSafely(flushBeforeClose = true)
                val pausedItem = item.copy(
                    segments = committed,
                    downloadedBytes = committed.sumOf { it.downloadedBytes },
                    updatedAtMs = System.currentTimeMillis(),
                )
                onStateChanged(pausedItem)
                throw ce
            } catch (t: Throwable) {
                synchronized(activeCalls) { activeCalls.forEach { runCatching { it.cancel() } } }
                transferScope.coroutineContext[Job]?.cancelAndJoin()
                val committed = coordinator.closeSafely(flushBeforeClose = true)
                item = item.copy(
                    segments = committed,
                    downloadedBytes = committed.sumOf { it.downloadedBytes },
                    updatedAtMs = System.currentTimeMillis(),
                )
                throw t
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: DownloadEngineException) {
            val failed = item.copy(
                status = DownloadStatus.FAILED,
                errorCode = e.code,
                errorMessage = e.message,
                updatedAtMs = System.currentTimeMillis(),
            )
            onStateChanged(failed)
            return failed
        } catch (t: Throwable) {
            val code = when (t) {
                is java.net.SocketTimeoutException -> DownloadErrorCode.TIMEOUT
                is IOException -> DownloadErrorCode.NETWORK_ERROR
                else -> DownloadErrorCode.UNKNOWN
            }
            val failed = item.copy(
                status = DownloadStatus.FAILED,
                errorCode = code,
                errorMessage = t.message ?: "Download failed",
                updatedAtMs = System.currentTimeMillis(),
            )
            onStateChanged(failed)
            return failed
        }
    }

    private suspend fun streamSingleConnection(
        url: String,
        headers: Map<String, String>,
        coordinator: DownloadCheckpointCoordinator,
        activeCalls: MutableSet<Call>,
        onBytesWritten: suspend () -> Unit,
    ) {
        val (_, response) = executeWithSafeRedirects(url, headers, activeCalls = activeCalls)
        response.use { r ->
            if (!r.isSuccessful) {
                throw DownloadEngineException(DownloadErrorCode.HTTP_ERROR, "Server returned HTTP ${r.code}")
            }
            val body = r.body ?: throw DownloadEngineException(DownloadErrorCode.NETWORK_ERROR, "Empty response body")
            val input = body.byteStream()
            val buf = ByteArray(BUFFER_BYTES)
            var offset = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                if (!coordinator.writeChunk(0, offset, buf, n)) break
                offset += n
                onBytesWritten()
            }
        }
    }

    private suspend fun downloadSegmentWithRetry(
        item: DownloadItem,
        initialSegment: SegmentState,
        coordinator: DownloadCheckpointCoordinator,
        activeCalls: MutableSet<Call>,
    ) {
        var currentPos = initialSegment.committedOffset
        var attempt = 0

        while (true) {
            val currentEnd = coordinator.currentEndFor(initialSegment.id)
            if (currentPos > currentEnd) return

            try {
                val rangeHdr = "bytes=$currentPos-$currentEnd"
                val (_, response) = executeWithSafeRedirects(
                    initialUrl = item.finalUrl,
                    headers = item.requestHeaders,
                    rangeHeader = rangeHdr,
                    ifRangeHeader = item.strongValidator,
                    activeCalls = activeCalls,
                )
                response.use { r ->
                    when (r.code) {
                        206 -> {
                            val cr = parseContentRange(r.header("Content-Range"))
                            if (cr == null || cr.first != currentPos || (item.totalBytes > 0L && cr.third > 0L && cr.third != item.totalBytes)) {
                                throw DownloadEngineException(
                                    DownloadErrorCode.RANGE_UNSATISFIABLE,
                                    "Server returned mismatched Content-Range",
                                )
                            }
                            val input = r.body?.byteStream()
                                ?: throw DownloadEngineException(DownloadErrorCode.NETWORK_ERROR, "Empty segment body")
                            val buf = ByteArray(BUFFER_BYTES)
                            while (true) {
                                val dynamicEnd = coordinator.currentEndFor(initialSegment.id)
                                val remaining = dynamicEnd + 1L - currentPos
                                if (remaining <= 0L) break
                                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                val n = input.read(buf, 0, toRead)
                                if (n <= 0) break
                                if (!coordinator.writeChunk(initialSegment.id, currentPos, buf, n)) return
                                currentPos += n
                                attempt = 0
                            }
                            val finalEnd = coordinator.currentEndFor(initialSegment.id)
                            if (currentPos > finalEnd) return
                            throw IOException("Premature EOF on segment ${initialSegment.id}")
                        }
                        200 -> {
                            // Server ignored Range or If-Range validator changed
                            throw DownloadEngineException(
                                DownloadErrorCode.RANGE_UNSATISFIABLE,
                                "Remote file changed or server ignored Range request — restart required",
                            )
                        }
                        416 -> {
                            val remoteTotal = parseUnsatisfiedRangeTotal(r.header("Content-Range"))
                            if (remoteTotal != null && remoteTotal == item.totalBytes && currentPos == remoteTotal) {
                                return
                            }
                            throw DownloadEngineException(
                                DownloadErrorCode.RANGE_UNSATISFIABLE,
                                "Range not satisfiable (HTTP 416)",
                            )
                        }
                        429, 503 -> {
                            val retryAfterSec = r.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 30L)
                            if (attempt >= MAX_RETRIES) {
                                throw DownloadEngineException(DownloadErrorCode.HTTP_ERROR, "Server throttled (HTTP ${r.code})")
                            }
                            attempt++
                            val backoffMs = (retryAfterSec?.times(1000L)) ?: (1000L shl (attempt - 1)).coerceAtMost(16_000L)
                            delay(backoffMs)
                        }
                        else -> throw DownloadEngineException(DownloadErrorCode.HTTP_ERROR, "Server returned HTTP ${r.code}")
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: DownloadEngineException) {
                throw e
            } catch (io: IOException) {
                if (attempt >= MAX_RETRIES) throw io
                attempt++
                delay((1000L shl (attempt - 1)).coerceAtMost(16_000L))
            }
        }
    }

    private suspend fun finalizeDownload(
        context: Context,
        currentItem: DownloadItem,
        workFile: File,
        onStateChanged: suspend (DownloadItem) -> Unit,
    ): DownloadItem {
        var item = currentItem.copy(status = DownloadStatus.FINALIZING, updatedAtMs = System.currentTimeMillis())
        onStateChanged(item)

        if (!item.isSafDestination) {
            val destDir = File(item.destinationDir).apply { mkdirs() }
            val safeName = FileOperations.resolveLocalDestinationName(destDir, item.fileName, isDirectory = false)
            val target = FileOperations.uniqueTargetIn(destDir, safeName, isDirectory = false)
            if (!workFile.renameTo(target)) {
                workFile.copyTo(target, overwrite = false)
                if (target.length() != workFile.length()) {
                    runCatching { target.delete() }
                    throw DownloadEngineException(DownloadErrorCode.FINALIZATION_FAILED, "Failed to finalize local file")
                }
                runCatching { workFile.delete() }
            }
            val done = item.copy(
                fileName = target.name,
                outputPath = target.absolutePath,
                stagingPath = null,
                status = DownloadStatus.COMPLETED,
                completedAtMs = System.currentTimeMillis(),
                updatedAtMs = System.currentTimeMillis(),
            )
            onStateChanged(done)
            return done
        }

        // SAF finalization: delete any stale pendingSafUri from a previously interrupted copy
        item.pendingSafUri?.let { stale ->
            runCatching { SafTree.delete(context, Uri.parse(stale)) }
        }
        val treeUri = Uri.parse(item.destinationDir)
        val existing = SafTree.conflicts(context, listOf(item.fileName), treeUri).map { it.lowercase(Locale.ROOT) }.toSet()
        val finalName = if (item.fileName.lowercase(Locale.ROOT) in existing) {
            val (base, ext) = FileOperations.splitNameForUnique(item.fileName, isDirectory = false)
            var idx = 1
            var candidate = "$base ($idx)$ext"
            while (candidate.lowercase(Locale.ROOT) in existing && idx < 999) {
                idx++
                candidate = "$base ($idx)$ext"
            }
            candidate
        } else {
            item.fileName
        }

        val targetUri = SafTree.createFile(context, treeUri, finalName).getOrElse { err ->
            throw DownloadEngineException(
                DownloadErrorCode.PERMISSION_DENIED,
                err.message ?: "Cannot create SAF destination file",
                err,
            )
        }
        item = item.copy(pendingSafUri = targetUri.toString(), updatedAtMs = System.currentTimeMillis())
        onStateChanged(item)

        var copied = 0L
        val expected = workFile.length()
        val copyOk = runCatching {
            SafTree.openOutput(context, targetUri).getOrThrow().use { out ->
                FileInputStream(workFile).use { input ->
                    val buf = ByteArray(BUFFER_BYTES)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        copied += n
                    }
                }
                out.flush()
            }
        }
        if (copyOk.isFailure || copied != expected) {
            runCatching { SafTree.delete(context, targetUri) }
            throw DownloadEngineException(
                DownloadErrorCode.FINALIZATION_FAILED,
                "SAF copy failed ($copied/$expected bytes) — staging preserved for retry",
                copyOk.exceptionOrNull(),
            )
        }

        // Persist COMPLETED state first, then delete durable staging file only after verified copy
        val done = item.copy(
            fileName = finalName,
            outputPath = targetUri.toString(),
            pendingSafUri = null,
            stagingPath = null,
            status = DownloadStatus.COMPLETED,
            completedAtMs = System.currentTimeMillis(),
            updatedAtMs = System.currentTimeMillis(),
        )
        onStateChanged(done)
        runCatching { workFile.delete() }
        return done
    }

    private fun resolveWorkFile(item: DownloadItem, resolvedName: String, stagingDir: File): File {
        if (item.isSafDestination) {
            stagingDir.mkdirs()
            return File(stagingDir, "${item.id}.cronospart")
        }
        val destDir = File(item.destinationDir).apply { mkdirs() }
        val safeName = FileOperations.resolveLocalDestinationName(destDir, resolvedName, isDirectory = false)
        return File(destDir, "$safeName.cronospart")
    }
}
