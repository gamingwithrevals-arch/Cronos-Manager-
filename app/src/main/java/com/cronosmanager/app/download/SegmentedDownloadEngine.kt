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
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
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
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response

/**
 * Lock-free token-bucket speed limiter (zero overhead when limitBps <= 0).
 */
internal class SpeedLimiter(
    private val limitProvider: () -> Long,
) {
    private val lock = Any()
    private var availableTokens = 0.0
    private var lastRefillNs = System.nanoTime()

    suspend fun acquire(bytes: Int) {
        val limit = limitProvider()
        if (limit <= 0L || bytes <= 0) return
        var sleepMs = 0L
        synchronized(lock) {
            val now = System.nanoTime()
            val elapsedSec = ((now - lastRefillNs).coerceAtLeast(0L)) / 1_000_000_000.0
            lastRefillNs = now
            availableTokens = minOf(limit.toDouble(), availableTokens + elapsedSec * limit.toDouble())
            availableTokens -= bytes.toDouble()
            if (availableTokens < 0.0) {
                sleepMs = ((-availableTokens) * 1000.0 / limit.toDouble()).toLong().coerceAtLeast(1L)
            }
        }
        if (sleepMs > 0L) {
            delay(sleepMs)
        }
    }
}

/**
 * Per-download checkpoint coordinator synchronizing concurrent FileChannel positional writes
 * with O(1) segment lookup, strict non-overlapping range bounds enforcement, and durable
 * fdatasync (`channel.force(false)`) barriers.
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
        val end: AtomicLong,
        val writtenOffset: AtomicLong,
        @Volatile var committedOffset: Long,
    )

    private val segmentMap = ConcurrentHashMap<Int, MutableSegment>().apply {
        initialSegments.forEach { s ->
            put(s.id, MutableSegment(s.id, s.start, AtomicLong(s.end), AtomicLong(s.committedOffset), s.committedOffset))
        }
    }
    private val nextSegmentId = AtomicInteger((initialSegments.maxOfOrNull { it.id } ?: -1) + 1)

    val totalWrittenBytes = AtomicLong(
        initialSegments.sumOf { (it.committedOffset - it.start).coerceAtLeast(0L) },
    )

    /**
     * Writes [length] bytes at [offset] for [segmentId], strictly enforcing segment bounds
     * inside `rwLock.read` so concurrent range carving can NEVER cause overlapping writes.
     * Returns the exact number of bytes written (0 if closed or past current segment end).
     */
    fun writeChunk(segmentId: Int, offset: Long, data: ByteArray, length: Int): Int {
        if (length <= 0) return 0
        rwLock.read {
            if (closed.get()) return 0
            val seg = segmentMap[segmentId] ?: return 0
            val currentEnd = seg.end.get()
            val allowedLength = if (currentEnd >= seg.start) {
                minOf(length.toLong(), (currentEnd + 1L - offset).coerceAtLeast(0L)).toInt()
            } else {
                length
            }
            if (allowedLength <= 0) return 0

            val buf = ByteBuffer.wrap(data, 0, allowedLength)
            var pos = offset
            while (buf.hasRemaining()) {
                val written = channel.write(buf, pos)
                if (written <= 0) throw IOException("FileChannel wrote 0 bytes at offset $pos")
                pos += written
            }
            seg.writtenOffset.set(pos)
            totalWrittenBytes.addAndGet(allowedLength.toLong())
            return allowedLength
        }
    }

    /**
     * Atomically carves [additionalCount] strictly disjoint, contiguous ranges from the
     * remaining tail of segment 0 (used by live-stream parallelization).
     */
    fun carveFromLiveStream(additionalCount: Int, minChunkBytes: Long): List<SegmentState> {
        if (additionalCount <= 0) return emptyList()
        rwLock.write {
            if (closed.get()) return emptyList()
            val seg0 = segmentMap[0] ?: return emptyList()
            val seg0Written = seg0.writtenOffset.get()
            val totalEnd = seg0.end.get()
            val remaining = totalEnd + 1L - seg0Written
            val totalParts = additionalCount + 1
            if (remaining < minChunkBytes * totalParts) return emptyList()

            val chunkSize = remaining / totalParts
            val seg0NewEnd = seg0Written + chunkSize - 1L
            seg0.end.set(seg0NewEnd)

            val created = mutableListOf<SegmentState>()
            var cursor = seg0NewEnd + 1L
            for (i in 0 until additionalCount) {
                val end = if (i == additionalCount - 1) totalEnd else (cursor + chunkSize - 1L)
                val id = nextSegmentId.getAndIncrement()
                val m = MutableSegment(id, cursor, AtomicLong(end), AtomicLong(cursor), cursor)
                segmentMap[id] = m
                created.add(SegmentState(id, cursor, end, cursor))
                cursor = end + 1L
            }
            return created
        }
    }

    /**
     * Dynamically splits the largest remaining active segment in half if its remaining size
     * is >= [minSplitBytes] * 2. Returns the newly created [SegmentState] or null.
     */
    fun tryStealSegment(minSplitBytes: Long): SegmentState? {
        rwLock.write {
            if (closed.get()) return null
            val candidate = segmentMap.values
                .filter { s ->
                    val end = s.end.get()
                    end >= s.start && (end + 1L - s.writtenOffset.get()) >= minSplitBytes * 2L
                }
                .maxByOrNull { s -> s.end.get() + 1L - s.writtenOffset.get() }
                ?: return null

            val written = candidate.writtenOffset.get()
            val oldEnd = candidate.end.get()
            val remaining = oldEnd + 1L - written
            val splitPoint = written + (remaining / 2L)
            val newId = nextSegmentId.getAndIncrement()
            val newSeg = MutableSegment(
                id = newId,
                start = splitPoint,
                end = AtomicLong(oldEnd),
                writtenOffset = AtomicLong(splitPoint),
                committedOffset = splitPoint,
            )
            candidate.end.set(splitPoint - 1L)
            segmentMap[newId] = newSeg
            return SegmentState(newSeg.id, newSeg.start, oldEnd, newSeg.committedOffset)
        }
    }

    fun currentEndFor(segmentId: Int): Long = segmentMap[segmentId]?.end?.get() ?: -1L

    fun forceAndSnapshot(): List<SegmentState> {
        rwLock.write {
            if (!closed.get()) {
                runCatching { channel.force(false) }
                segmentMap.values.forEach { it.committedOffset = it.writtenOffset.get() }
            }
            return segmentMap.values
                .sortedBy { it.start }
                .map { SegmentState(it.id, it.start, it.end.get(), it.committedOffset) }
        }
    }

    fun closeSafely(flushBeforeClose: Boolean): List<SegmentState> {
        rwLock.write {
            if (closed.compareAndSet(false, true)) {
                if (flushBeforeClose) {
                    runCatching { channel.force(false) }
                    segmentMap.values.forEach { it.committedOffset = it.writtenOffset.get() }
                }
                runCatching { channel.close() }
                runCatching { raf.close() }
            }
            return segmentMap.values
                .sortedBy { it.start }
                .map { SegmentState(it.id, it.start, it.end.get(), it.committedOffset) }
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
 * Pure-Kotlin high-throughput self-tuning download engine built on OkHttp 4.12 + NIO FileChannel.
 *
 * Key optimizations:
 *  - Tuned Dispatcher (`maxRequests = 64`, `maxRequestsPerHost = 32`) + `ConnectionPool(16, 2m)`.
 *  - Zero-waste live-stream start (`GET Range: bytes=0-`) for small & non-Range files.
 *  - Hysteresis adaptive concurrency + dynamic tail stealing for large Range-capable files.
 *  - Balanced durable checkpointing (5s if >=512KB written, or 16MB) without stalling 5G speeds.
 *  - Intelligent separation of temporary errors vs expired links (401/403/410).
 */
class SegmentedDownloadEngine(
    private val defaultClient: OkHttpClient = buildTunedClient(preferHttp1 = false),
    private val http1Client: OkHttpClient = buildTunedClient(preferHttp1 = true),
) {
    companion object {
        private const val MIN_SEGMENTED_SIZE_BYTES = 2L * 1024L * 1024L
        private const val MIN_SPLIT_BYTES = 512L * 1024L
        private const val BUFFER_BYTES = 256 * 1024
        private const val CHECKPOINT_INTERVAL_MS = 5_000L
        private const val CHECKPOINT_MIN_BYTES = 512L * 1024L
        private const val CHECKPOINT_MAX_BYTES = 16L * 1024L * 1024L
        private const val MAX_RETRIES = 5
        private const val MAX_REDIRECTS = 10
        private const val AUTO_MAX_WORKERS = 8
        private val contentRangeRegex = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
        private val unsatisfiedRangeRegex = Regex("""bytes\s+\*/(\d+)""", RegexOption.IGNORE_CASE)

        fun buildTunedClient(preferHttp1: Boolean = false): OkHttpClient {
            val dispatcher = Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 32
            }
            val builder = OkHttpClient.Builder()
                .dispatcher(dispatcher)
                .connectionPool(ConnectionPool(16, 2, TimeUnit.MINUTES))
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(true)
            if (preferHttp1) {
                builder.protocols(listOf(Protocol.HTTP_1_1))
            }
            return builder.build()
        }

        fun initialAutoWorkerCount(totalBytes: Long, supportsRange: Boolean): Int {
            if (!supportsRange || totalBytes < MIN_SEGMENTED_SIZE_BYTES) return 1
            return when {
                totalBytes < 10L * 1024L * 1024L -> 2
                totalBytes < 50L * 1024L * 1024L -> 4
                else -> 6
            }
        }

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
            val count = maxConnections.coerceIn(1, AUTO_MAX_WORKERS)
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

        fun mapHttpError(code: Int): DownloadEngineException = when (code) {
            401, 403, 410 -> DownloadEngineException(
                DownloadErrorCode.LINK_EXPIRED,
                "Download link expired — tap Update Link to resume",
            )
            404 -> DownloadEngineException(
                DownloadErrorCode.HTTP_ERROR,
                "File not found on server (HTTP 404)",
            )
            429, 503 -> DownloadEngineException(
                DownloadErrorCode.HTTP_ERROR,
                "Server is busy (HTTP $code) — try again shortly",
            )
            else -> DownloadEngineException(
                DownloadErrorCode.HTTP_ERROR,
                "Server returned HTTP $code",
            )
        }
    }

    private fun activeClient(forSegmented: Boolean): OkHttpClient {
        val preferHttp1 = forSegmented && DownloadSettings.state.value.preferHttp1ForSegments
        return if (preferHttp1) http1Client else defaultClient
    }

    internal fun executeWithSafeRedirects(
        initialUrl: String,
        headers: Map<String, String>,
        rangeHeader: String? = null,
        ifRangeHeader: String? = null,
        activeCalls: MutableSet<Call>? = null,
        forSegmented: Boolean = false,
    ): Pair<String, Response> {
        var currentUrl = initialUrl
        val currentHeaders = headers.toMutableMap()
        val client = activeClient(forSegmented)

        for (hop in 0..MAX_REDIRECTS) {
            if (!DownloadFilenameResolver.isValidHttpUrl(currentUrl)) {
                throw DownloadEngineException(DownloadErrorCode.INVALID_URL, "Unsupported download link")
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
                    throw DownloadEngineException(DownloadErrorCode.HTTP_ERROR, "Invalid redirect from server")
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
        throw DownloadEngineException(DownloadErrorCode.HTTP_ERROR, "Too many redirects from server")
    }

    /**
     * Lightweight preview probe used by DownloadIntentActivity / AddDownloadSheet.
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
                    ProbeResult(finalUrl, total, total > 0L, validator, disp, mime)
                }
                200 -> {
                    val total = r.header("Content-Length")?.toLongOrNull() ?: r.body?.contentLength() ?: -1L
                    ProbeResult(finalUrl, total, false, validator, disp, mime)
                }
                416 -> {
                    val total = parseUnsatisfiedRangeTotal(r.header("Content-Range")) ?: 0L
                    ProbeResult(finalUrl, total, false, validator, disp, mime)
                }
                else -> throw mapHttpError(r.code)
            }
        }
    }

    suspend fun executeDownload(
        context: Context,
        initialItem: DownloadItem,
        stagingDir: File,
        onStateChanged: suspend (DownloadItem) -> Unit,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): DownloadItem {
        val activeCalls = mutableSetOf<Call>()
        val speedLimiter = SpeedLimiter { DownloadSettings.state.value.speedLimitBps }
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

            item = item.copy(status = DownloadStatus.PROBING, errorCode = null, errorMessage = null, updatedAtMs = System.currentTimeMillis())
            onStateChanged(item)

            // Check if this is a fresh download (eligible for zero-waste live-stream start)
            val isFreshStart = item.segments.isEmpty() && item.downloadedBytes == 0L
            if (isFreshStart) {
                return executeLiveStreamStart(context, item, stagingDir, activeCalls, speedLimiter, onStateChanged, onProgress)
            }

            // Resumed download: validate remote identity with probe first
            val probe = probe(item.url, item.requestHeaders, activeCalls)
            val resolvedName = DownloadFilenameResolver.resolve(
                url = probe.finalUrl,
                contentDisposition = probe.contentDisposition,
                mimeType = probe.mimeType ?: item.mimeType,
                userProvidedName = item.fileName.takeIf { it.isNotBlank() && it != "download.bin" },
            )
            val workFile = resolveWorkFile(item, resolvedName, stagingDir)
            workFile.parentFile?.mkdirs()

            val validatorMatches = item.strongValidator != null &&
                probe.strongValidator != null &&
                item.strongValidator == probe.strongValidator &&
                item.totalBytes > 0L &&
                item.totalBytes == probe.totalBytes &&
                probe.supportsRange

            val canResume = validatorMatches &&
                item.segments.isNotEmpty() &&
                workFile.isFile &&
                workFile.length() >= (item.segments.maxOfOrNull { it.committedOffset } ?: 0L)

            if (!canResume) {
                if (workFile.exists()) runCatching { workFile.delete() }
                val reset = item.copy(
                    finalUrl = probe.finalUrl,
                    fileName = resolvedName,
                    mimeType = probe.mimeType ?: item.mimeType,
                    totalBytes = probe.totalBytes,
                    supportsRange = probe.supportsRange,
                    strongValidator = probe.strongValidator,
                    segments = emptyList(),
                    downloadedBytes = 0L,
                )
                return executeLiveStreamStart(context, reset, stagingDir, activeCalls, speedLimiter, onStateChanged, onProgress)
            }

            checkFreeSpace(context, workFile, probe.totalBytes - item.segments.sumOf { it.downloadedBytes })
            item = item.copy(
                finalUrl = probe.finalUrl,
                fileName = resolvedName,
                mimeType = probe.mimeType ?: item.mimeType,
                totalBytes = probe.totalBytes,
                supportsRange = probe.supportsRange,
                strongValidator = probe.strongValidator,
                stagingPath = if (item.isSafDestination) workFile.absolutePath else null,
                status = DownloadStatus.RUNNING,
                updatedAtMs = System.currentTimeMillis(),
            )
            onStateChanged(item)

            return runMultiWorkerTransfer(
                context = context,
                initialItem = item,
                workFile = workFile,
                initialSegments = item.segments,
                preAllocated = true,
                liveResponse0 = null,
                activeCalls = activeCalls,
                speedLimiter = speedLimiter,
                onStateChanged = onStateChanged,
                onProgress = onProgress,
            )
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
            val (code, msg) = classifyThrowable(t)
            val failed = item.copy(
                status = DownloadStatus.FAILED,
                errorCode = code,
                errorMessage = msg,
                updatedAtMs = System.currentTimeMillis(),
            )
            onStateChanged(failed)
            return failed
        }
    }

    /**
     * Opens the real download stream (`GET Range: bytes=0-`) immediately.
     * - Small files (< 2 MB) or 200 OK non-Range servers finish on this single open stream
     *   with ZERO wasted preliminary round-trip.
     * - Large 206 Range-capable files carve disjoint ranges atomically and spawn parallel
     *   workers immediately while Worker 0 keeps streaming.
     */
    private suspend fun executeLiveStreamStart(
        context: Context,
        initialItem: DownloadItem,
        stagingDir: File,
        activeCalls: MutableSet<Call>,
        speedLimiter: SpeedLimiter,
        onStateChanged: suspend (DownloadItem) -> Unit,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): DownloadItem {
        val (finalUrl, response) = executeWithSafeRedirects(
            initialUrl = initialItem.url,
            headers = initialItem.requestHeaders,
            rangeHeader = "bytes=0-",
            activeCalls = activeCalls,
            forSegmented = false,
        )

        if (response.code !in listOf(200, 206)) {
            val code = response.code
            response.close()
            throw mapHttpError(code)
        }

        val disp = response.header("Content-Disposition")
        val mime = response.header("Content-Type")?.substringBefore(';')?.trim()
        val validator = extractStrongValidator(
            etag = response.header("ETag"),
            lastModified = response.header("Last-Modified"),
            dateHeader = response.header("Date"),
        )
        val supportsRange = response.code == 206
        val totalBytes = if (supportsRange) {
            parseContentRange(response.header("Content-Range"))?.third?.takeIf { it > 0L }
                ?: response.body?.contentLength()?.takeIf { it > 0L } ?: -1L
        } else {
            response.header("Content-Length")?.toLongOrNull() ?: response.body?.contentLength() ?: -1L
        }

        val resolvedName = DownloadFilenameResolver.resolve(
            url = finalUrl,
            contentDisposition = disp,
            mimeType = mime ?: initialItem.mimeType,
            userProvidedName = initialItem.fileName.takeIf { it.isNotBlank() && it != "download.bin" },
        )
        val workFile = resolveWorkFile(initialItem, resolvedName, stagingDir)
        workFile.parentFile?.mkdirs()
        if (workFile.exists()) runCatching { workFile.delete() }
        checkFreeSpace(context, workFile, totalBytes)

        val seg0End = if (totalBytes > 0L) totalBytes - 1L else -1L
        val seg0 = SegmentState(id = 0, start = 0L, end = seg0End, committedOffset = 0L)

        val runningItem = initialItem.copy(
            finalUrl = finalUrl,
            fileName = resolvedName,
            mimeType = mime ?: initialItem.mimeType,
            totalBytes = totalBytes,
            supportsRange = supportsRange && totalBytes > 0L,
            strongValidator = validator,
            stagingPath = if (initialItem.isSafDestination) workFile.absolutePath else null,
            segments = listOf(seg0),
            downloadedBytes = 0L,
            status = DownloadStatus.RUNNING,
            updatedAtMs = System.currentTimeMillis(),
        )
        onStateChanged(runningItem)

        return runMultiWorkerTransfer(
            context = context,
            initialItem = runningItem,
            workFile = workFile,
            initialSegments = listOf(seg0),
            preAllocated = false,
            liveResponse0 = response,
            activeCalls = activeCalls,
            speedLimiter = speedLimiter,
            onStateChanged = onStateChanged,
            onProgress = onProgress,
        )
    }

    private suspend fun runMultiWorkerTransfer(
        context: Context,
        initialItem: DownloadItem,
        workFile: File,
        initialSegments: List<SegmentState>,
        preAllocated: Boolean,
        liveResponse0: Response?,
        activeCalls: MutableSet<Call>,
        speedLimiter: SpeedLimiter,
        onStateChanged: suspend (DownloadItem) -> Unit,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): DownloadItem {
        var item = initialItem
        val raf = RandomAccessFile(workFile, "rw")
        if (!preAllocated && item.totalBytes > 0L) {
            runCatching { raf.setLength(item.totalBytes) }
        }
        val coordinator = DownloadCheckpointCoordinator(raf, initialSegments)
        val activeWorkers = AtomicInteger(0)
        val transferScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val firstError = AtomicReference<Throwable?>(null)
        val throttledHost = AtomicBoolean(false)

        var lastProgressMs = System.currentTimeMillis()
        var lastProgressBytes = coordinator.totalWrittenBytes.get()
        var emaSpeed = 0.0
        var lastCheckpointMs = System.currentTimeMillis()
        var lastCheckpointBytes = coordinator.totalWrittenBytes.get()

        try {
            val jobs = mutableListOf<Job>()
            val queueLock = Any()
            val pendingSegments = ArrayDeque<SegmentState>()

            if (liveResponse0 != null) {
                // Worker 0 streams the already-open liveResponse0 directly!
                val initialAuto = initialAutoWorkerCount(item.totalBytes, item.supportsRange)
                if (initialAuto > 1) {
                    val carved = coordinator.carveFromLiveStream(initialAuto - 1, MIN_SPLIT_BYTES)
                    synchronized(queueLock) { pendingSegments.addAll(carved) }
                }
                val job0 = transferScope.launch {
                    activeWorkers.incrementAndGet()
                    try {
                        consumeLiveResponse0(liveResponse0, coordinator, speedLimiter)
                        // After finishing segment 0, steal remaining tail work if available
                        while (isActive && firstError.get() == null && item.supportsRange) {
                            val nextSeg = synchronized(queueLock) {
                                if (pendingSegments.isNotEmpty()) pendingSegments.removeFirst() else null
                            } ?: coordinator.tryStealSegment(MIN_SPLIT_BYTES) ?: break
                            downloadSegmentWithRetry(item, nextSeg, coordinator, activeCalls, speedLimiter, throttledHost)
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        firstError.compareAndSet(null, t)
                    } finally {
                        activeWorkers.decrementAndGet()
                    }
                }
                jobs.add(job0)

                val extraWorkers = synchronized(queueLock) { pendingSegments.size }
                repeat(extraWorkers) {
                    jobs.add(launchSegmentWorker(transferScope, item, pendingSegments, queueLock, coordinator, activeCalls, speedLimiter, activeWorkers, firstError, throttledHost))
                }
            } else {
                // Resumed transfer
                synchronized(queueLock) {
                    pendingSegments.addAll(initialSegments.filter { !it.isComplete })
                }
                val workerCount = minOf(
                    initialAutoWorkerCount(item.totalBytes, item.supportsRange),
                    maxOf(1, synchronized(queueLock) { pendingSegments.size }),
                )
                repeat(workerCount) {
                    jobs.add(launchSegmentWorker(transferScope, item, pendingSegments, queueLock, coordinator, activeCalls, speedLimiter, activeWorkers, firstError, throttledHost))
                }
            }

            // Adaptive concurrency hysteresis state (3-second median window + 6-second cooldown)
            val speedWindow = ArrayDeque<Double>()
            var lastAdaptMs = System.currentTimeMillis()
            var preRampMedian = 0.0
            var evaluatingRamp = false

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

                val eta = if (item.totalBytes > 0L && emaSpeed > 1.0) {
                    ((item.totalBytes - written).coerceAtLeast(0L) / emaSpeed).toLong()
                } else null
                onProgress(DownloadProgressSnapshot(item.id, written, item.totalBytes, emaSpeed.toLong(), eta, activeWorkers.get()))

                // Record ~1s samples for median-window adaptive ramp
                if (item.supportsRange && !throttledHost.get() && (now - lastAdaptMs) >= 1_000L) {
                    speedWindow.addLast(emaSpeed)
                    if (speedWindow.size > 3) speedWindow.removeFirst()
                    val currentWorkers = activeWorkers.get()
                    if (speedWindow.size == 3 && (now - lastAdaptMs) >= 6_000L) {
                        val median = speedWindow.sorted()[1]
                        if (evaluatingRamp) {
                            evaluatingRamp = false
                            if (median < preRampMedian * 1.08) {
                                throttledHost.set(true) // Link saturated — stop ramping
                            }
                        } else if (currentWorkers < AUTO_MAX_WORKERS && (eta == null || eta > 8L)) {
                            val stolen = coordinator.tryStealSegment(MIN_SPLIT_BYTES)
                            if (stolen != null) {
                                preRampMedian = median
                                evaluatingRamp = true
                                synchronized(queueLock) { pendingSegments.addLast(stolen) }
                                jobs.add(launchSegmentWorker(transferScope, item, pendingSegments, queueLock, coordinator, activeCalls, speedLimiter, activeWorkers, firstError, throttledHost))
                            }
                        }
                        lastAdaptMs = now
                    }
                }

                // Balanced durable checkpoint: 5s (if >= 512KB written) OR 16MB
                val deltaBytes = written - lastCheckpointBytes
                val deltaMs = now - lastCheckpointMs
                if (deltaBytes >= CHECKPOINT_MAX_BYTES || (deltaMs >= CHECKPOINT_INTERVAL_MS && deltaBytes >= CHECKPOINT_MIN_BYTES)) {
                    val snap = coordinator.forceAndSnapshot()
                    lastCheckpointMs = now
                    lastCheckpointBytes = written
                    item = item.copy(segments = snap, downloadedBytes = written, updatedAtMs = now)
                    onStateChanged(item)
                }
            }

            jobs.forEach { it.join() }
            firstError.get()?.let { throw it }

            val finalSegments = coordinator.closeSafely(flushBeforeClose = true)
            val finalWritten = coordinator.totalWrittenBytes.get()
            item = item.copy(
                segments = finalSegments,
                downloadedBytes = finalWritten,
                updatedAtMs = System.currentTimeMillis(),
            )

            if (item.totalBytes > 0L) {
                if (item.supportsRange && !verifyContiguousCoverage(finalSegments, item.totalBytes)) {
                    throw DownloadEngineException(DownloadErrorCode.FILE_IO_ERROR, "Download was incomplete — tap Retry")
                }
                if (workFile.length() != item.totalBytes) {
                    throw DownloadEngineException(DownloadErrorCode.FILE_IO_ERROR, "Downloaded file size mismatch — tap Retry")
                }
            }

            val expectedHash = item.expectedSha256?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            if (expectedHash != null && computeSha256Hex(workFile) != expectedHash) {
                throw DownloadEngineException(DownloadErrorCode.CHECKSUM_MISMATCH, "File verification failed (SHA-256 mismatch)")
            }

            return finalizeDownload(context, item, workFile, onStateChanged)
        } catch (ce: CancellationException) {
            runCatching { liveResponse0?.close() }
            synchronized(activeCalls) { activeCalls.forEach { runCatching { it.cancel() } } }
            transferScope.coroutineContext[Job]?.cancelAndJoin()
            val committed = coordinator.closeSafely(flushBeforeClose = true)
            onStateChanged(item.copy(segments = committed, downloadedBytes = committed.sumOf { it.downloadedBytes }, updatedAtMs = System.currentTimeMillis()))
            throw ce
        } catch (t: Throwable) {
            runCatching { liveResponse0?.close() }
            synchronized(activeCalls) { activeCalls.forEach { runCatching { it.cancel() } } }
            transferScope.coroutineContext[Job]?.cancelAndJoin()
            val committed = coordinator.closeSafely(flushBeforeClose = true)
            item = item.copy(segments = committed, downloadedBytes = committed.sumOf { it.downloadedBytes }, updatedAtMs = System.currentTimeMillis())
            throw t
        }
    }

    private fun launchSegmentWorker(
        scope: CoroutineScope,
        item: DownloadItem,
        pendingSegments: ArrayDeque<SegmentState>,
        queueLock: Any,
        coordinator: DownloadCheckpointCoordinator,
        activeCalls: MutableSet<Call>,
        speedLimiter: SpeedLimiter,
        activeWorkers: AtomicInteger,
        firstError: AtomicReference<Throwable?>,
        throttledHost: AtomicBoolean,
    ): Job = scope.launch {
        activeWorkers.incrementAndGet()
        try {
            while (isActive && firstError.get() == null) {
                val seg = synchronized(queueLock) {
                    if (pendingSegments.isNotEmpty()) pendingSegments.removeFirst() else null
                } ?: coordinator.tryStealSegment(MIN_SPLIT_BYTES) ?: break
                downloadSegmentWithRetry(item, seg, coordinator, activeCalls, speedLimiter, throttledHost)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            firstError.compareAndSet(null, t)
        } finally {
            activeWorkers.decrementAndGet()
        }
    }

    private suspend fun consumeLiveResponse0(
        response: Response,
        coordinator: DownloadCheckpointCoordinator,
        speedLimiter: SpeedLimiter,
    ) {
        response.use { r ->
            val input = r.body?.byteStream() ?: throw DownloadEngineException(DownloadErrorCode.NETWORK_ERROR, "Empty response from server")
            val buf = ByteArray(BUFFER_BYTES)
            var pos = 0L
            while (true) {
                val currentEnd = coordinator.currentEndFor(0)
                val toRead = if (currentEnd >= 0L) {
                    val remaining = currentEnd + 1L - pos
                    if (remaining <= 0L) break
                    minOf(buf.size.toLong(), remaining).toInt()
                } else {
                    buf.size
                }
                val n = input.read(buf, 0, toRead)
                if (n <= 0) break
                val written = coordinator.writeChunk(0, pos, buf, n)
                if (written <= 0) break
                pos += written
                speedLimiter.acquire(written)
            }
        }
    }

    private suspend fun downloadSegmentWithRetry(
        item: DownloadItem,
        initialSegment: SegmentState,
        coordinator: DownloadCheckpointCoordinator,
        activeCalls: MutableSet<Call>,
        speedLimiter: SpeedLimiter,
        throttledHost: AtomicBoolean,
    ) {
        var currentPos = initialSegment.committedOffset
        var attempt = 0

        while (true) {
            val currentEnd = coordinator.currentEndFor(initialSegment.id)
            if (currentPos > currentEnd) return

            try {
                val (_, response) = executeWithSafeRedirects(
                    initialUrl = item.finalUrl,
                    headers = item.requestHeaders,
                    rangeHeader = "bytes=$currentPos-$currentEnd",
                    ifRangeHeader = item.strongValidator,
                    activeCalls = activeCalls,
                    forSegmented = true,
                )
                response.use { r ->
                    when (r.code) {
                        206 -> {
                            val cr = parseContentRange(r.header("Content-Range"))
                            if (cr == null || cr.first != currentPos || (item.totalBytes > 0L && cr.third > 0L && cr.third != item.totalBytes)) {
                                throw DownloadEngineException(DownloadErrorCode.RANGE_UNSATISFIABLE, "Server returned an invalid file range — tap Retry")
                            }
                            val input = r.body?.byteStream() ?: throw DownloadEngineException(DownloadErrorCode.NETWORK_ERROR, "Empty response body")
                            val buf = ByteArray(BUFFER_BYTES)
                            while (true) {
                                val dynamicEnd = coordinator.currentEndFor(initialSegment.id)
                                val remaining = dynamicEnd + 1L - currentPos
                                if (remaining <= 0L) break
                                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                val n = input.read(buf, 0, toRead)
                                if (n <= 0) break
                                val written = coordinator.writeChunk(initialSegment.id, currentPos, buf, n)
                                if (written <= 0) return
                                currentPos += written
                                attempt = 0
                                speedLimiter.acquire(written)
                            }
                            if (currentPos > coordinator.currentEndFor(initialSegment.id)) return
                            throw IOException("Connection closed early on segment ${initialSegment.id}")
                        }
                        200 -> throw DownloadEngineException(
                            DownloadErrorCode.RANGE_UNSATISFIABLE,
                            "File changed on server — tap Retry to restart cleanly",
                        )
                        416 -> {
                            val remoteTotal = parseUnsatisfiedRangeTotal(r.header("Content-Range"))
                            if (remoteTotal != null && remoteTotal == item.totalBytes && currentPos == remoteTotal) return
                            throw DownloadEngineException(DownloadErrorCode.RANGE_UNSATISFIABLE, "File size changed on server — tap Retry")
                        }
                        429, 503 -> {
                            throttledHost.set(true)
                            if (attempt >= MAX_RETRIES) throw mapHttpError(r.code)
                            attempt++
                            val retrySec = r.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 30L)
                            delay(retrySec?.times(1000L) ?: (1000L shl (attempt - 1)).coerceAtMost(16_000L))
                        }
                        else -> throw mapHttpError(r.code)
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

    private fun checkFreeSpace(context: Context, workFile: File, neededBytes: Long) {
        if (neededBytes <= 0L) return
        val checkDir = workFile.parentFile ?: context.filesDir
        val avail = runCatching { StatFs(checkDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (avail < neededBytes + (32L * 1024L * 1024L)) {
            throw DownloadEngineException(DownloadErrorCode.INSUFFICIENT_STORAGE, "Not enough free storage space")
        }
    }

    private fun classifyThrowable(t: Throwable): Pair<DownloadErrorCode, String> = when (t) {
        is UnknownHostException -> DownloadErrorCode.OFFLINE to "No internet connection — will resume automatically"
        is SocketTimeoutException -> DownloadErrorCode.TIMEOUT to "Connection timed out — tap Retry"
        is IOException -> DownloadErrorCode.NETWORK_ERROR to "Network interrupted — tap Retry"
        else -> DownloadErrorCode.UNKNOWN to (t.message ?: "Download failed")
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
                    throw DownloadEngineException(DownloadErrorCode.FINALIZATION_FAILED, "Could not save finished file")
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

        // Strict SAF finalization via SafTree (zero unsafe URI-to-path assumptions)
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
            throw DownloadEngineException(DownloadErrorCode.PERMISSION_DENIED, "Folder permission denied — pick folder again", err)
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
            throw DownloadEngineException(DownloadErrorCode.FINALIZATION_FAILED, "Could not copy file to selected folder — tap Retry", copyOk.exceptionOrNull())
        }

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
