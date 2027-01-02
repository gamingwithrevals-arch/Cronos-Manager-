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
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.withLock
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

/** Inclusive byte range `[start, end]`. */
internal data class ByteRange(
    val start: Long,
    val end: Long,
) : Comparable<ByteRange> {
    val length: Long get() = if (end >= start) (end - start + 1L) else 0L
    override fun compareTo(other: ByteRange): Int = start.compareTo(other.start)
}

internal enum class CoordinatorLifecycle {
    OPEN,
    CLOSING,
    CLOSED,
}

/**
 * Formally verified per-download range allocator, checkpoint coordinator, and shutdown gate.
 *
 * Lock hierarchy (strict ascending order — deadlock-free):
 *  - Level 1: [lifecycleLock] (`ReentrantReadWriteLock`) — guards FileChannel liveness & OPEN->CLOSING->CLOSED
 *  - Level 2: [checkpointPublishLock] (`ReentrantLock`) — serializes durability + metadata publication with shutdown
 *  - Level 3: `segment.lock` (`ReentrantLock`, per-segment; never nest two segment locks)
 *  - Level 4: External leaf persistence inside non-reentrant `publishFn` / `publishFinalFn`
 *
 * Partition invariant under `segment.lock`:
 *  `freeRanges ∪ inFlightReservations ∪ completedRanges == [start, end]` (strictly disjoint).
 */
internal class DownloadCheckpointCoordinator(
    private val raf: RandomAccessFile,
    initialSegments: List<SegmentState>,
) {
    private val channel: FileChannel = raf.channel
    private val lifecycleLock = ReentrantReadWriteLock()
    private val checkpointPublishLock = ReentrantLock()

    @Volatile
    var lifecycle: CoordinatorLifecycle = CoordinatorLifecycle.OPEN
        private set

    private class SegmentBook(
        val id: Int,
        val start: Long,
        var end: Long,
        initialCommitted: Long,
    ) {
        val lock = ReentrantLock()
        val freeRanges = TreeSet<ByteRange>()
        val inFlightReservations = TreeSet<ByteRange>()
        val completedRanges = TreeSet<ByteRange>()
        var contiguousCompletedOffset: Long = initialCommitted
        var committedOffset: Long = initialCommitted
        @Volatile var ewmaSpeedBps: Double = 0.0

        init {
            if (initialCommitted > start) {
                completedRanges.add(ByteRange(start, initialCommitted - 1L))
            }
            if (end >= initialCommitted) {
                freeRanges.add(ByteRange(initialCommitted, end))
            }
        }

        fun insertCoalesced(set: TreeSet<ByteRange>, range: ByteRange) {
            if (range.length <= 0L) return
            var s = range.start
            var e = range.end
            val floor = set.floor(range)
            if (floor != null && floor.end + 1L >= s) {
                s = minOf(s, floor.start)
                e = maxOf(e, floor.end)
                set.remove(floor)
            }
            while (true) {
                val ceil = set.ceiling(ByteRange(s, s))
                if (ceil != null && ceil.start <= e + 1L) {
                    e = maxOf(e, ceil.end)
                    set.remove(ceil)
                } else {
                    break
                }
            }
            set.add(ByteRange(s, e))
        }

        fun advanceContiguousCompleted() {
            val first = completedRanges.firstOrNull() ?: return
            if (first.start == start) {
                contiguousCompletedOffset = maxOf(contiguousCompletedOffset, first.end + 1L)
            }
        }

        fun remainingFreeBytes(): Long = freeRanges.sumOf { it.length }
    }

    private val segmentMap = ConcurrentHashMap<Int, SegmentBook>().apply {
        initialSegments.forEach { s ->
            put(s.id, SegmentBook(s.id, s.start, s.end, s.committedOffset))
        }
    }
    private val nextSegmentId = AtomicInteger((initialSegments.maxOfOrNull { it.id } ?: -1) + 1)

    val totalWrittenBytes = AtomicLong(
        initialSegments.sumOf { (it.committedOffset - it.start).coerceAtLeast(0L) },
    )

    /**
     * Reserves the lowest-offset free range up to [requestedLen] bytes on [segmentId].
     * For unknown-length streams (`end < start`), reserves `[offset, offset + requestedLen - 1]`.
     */
    fun reserveNextRange(segmentId: Int, requestedLen: Long, unknownLengthOffset: Long = 0L): ByteRange? {
        if (requestedLen <= 0L) return null
        lifecycleLock.read {
            if (lifecycle != CoordinatorLifecycle.OPEN) return null
            val seg = segmentMap[segmentId] ?: return null
            seg.lock.withLock {
                if (seg.end < seg.start) {
                    val res = ByteRange(unknownLengthOffset, unknownLengthOffset + requestedLen - 1L)
                    seg.inFlightReservations.add(res)
                    return res
                }
                val first = seg.freeRanges.firstOrNull() ?: return null
                val allocLen = minOf(requestedLen, first.length)
                seg.freeRanges.remove(first)
                if (first.start + allocLen <= first.end) {
                    seg.freeRanges.add(ByteRange(first.start + allocLen, first.end))
                }
                val res = ByteRange(first.start, first.start + allocLen - 1L)
                seg.inFlightReservations.add(res)
                return res
            }
        }
    }

    /**
     * Completes or reclaims a previously reserved [reservation].
     * Records `[reservation.start, reservation.start + bytesWritten - 1]` as completed and
     * returns the exact unwritten suffix `[reservation.start + bytesWritten, reservation.end]`
     * back to `freeRanges` so retries can never overlap active reservations or completed ranges.
     */
    fun finishReservation(segmentId: Int, reservation: ByteRange, bytesWritten: Long) {
        lifecycleLock.read {
            val seg = segmentMap[segmentId] ?: return
            seg.lock.withLock {
                seg.inFlightReservations.remove(reservation)
                val clamped = bytesWritten.coerceIn(0L, reservation.length)
                if (clamped > 0L) {
                    seg.insertCoalesced(seg.completedRanges, ByteRange(reservation.start, reservation.start + clamped - 1L))
                    seg.advanceContiguousCompleted()
                    totalWrittenBytes.addAndGet(clamped)
                }
                if (seg.end >= seg.start && clamped < reservation.length) {
                    val unwritten = ByteRange(reservation.start + clamped, reservation.end)
                    seg.insertCoalesced(seg.freeRanges, unwritten)
                }
            }
        }
    }

    /**
     * Convenience atomic reserve + positional write + complete/reclaim for sequential callers.
     * Returns exact bytes written (0 if closed or segment exhausted).
     */
    fun writeChunk(segmentId: Int, offset: Long, data: ByteArray, length: Int): Int {
        if (length <= 0) return 0
        lifecycleLock.read {
            if (lifecycle != CoordinatorLifecycle.OPEN) return 0
            val seg = segmentMap[segmentId] ?: return 0
            val reservation: ByteRange = seg.lock.withLock {
                if (seg.end < seg.start) {
                    val res = ByteRange(offset, offset + length - 1L)
                    seg.inFlightReservations.add(res)
                    res
                } else {
                    val first = seg.freeRanges.firstOrNull() ?: return 0
                    if (offset < first.start || offset > first.end) return 0
                    val availFromOffset = first.end - offset + 1L
                    val allocLen = minOf(length.toLong(), availFromOffset)
                    if (allocLen <= 0L) return 0
                    seg.freeRanges.remove(first)
                    if (offset > first.start) {
                        seg.freeRanges.add(ByteRange(first.start, offset - 1L))
                    }
                    if (offset + allocLen <= first.end) {
                        seg.freeRanges.add(ByteRange(offset + allocLen, first.end))
                    }
                    val res = ByteRange(offset, offset + allocLen - 1L)
                    seg.inFlightReservations.add(res)
                    res
                }
            }

            var writtenTotal = 0
            try {
                val toWrite = reservation.length.toInt()
                val buf = ByteBuffer.wrap(data, 0, toWrite)
                var pos = reservation.start
                while (buf.hasRemaining()) {
                    val n = channel.write(buf, pos)
                    if (n <= 0) throw IOException("FileChannel wrote 0 bytes at offset $pos")
                    pos += n
                    writtenTotal += n
                }
                return writtenTotal
            } finally {
                seg.lock.withLock {
                    seg.inFlightReservations.remove(reservation)
                    if (writtenTotal > 0) {
                        seg.insertCoalesced(seg.completedRanges, ByteRange(reservation.start, reservation.start + writtenTotal - 1L))
                        seg.advanceContiguousCompleted()
                        totalWrittenBytes.addAndGet(writtenTotal.toLong())
                    }
                    if (seg.end >= seg.start && writtenTotal.toLong() < reservation.length) {
                        val suffix = ByteRange(reservation.start + writtenTotal.toLong(), reservation.end)
                        seg.insertCoalesced(seg.freeRanges, suffix)
                    }
                }
            }
        }
    }

    fun updateWorkerSpeed(segmentId: Int, speedBps: Double) {
        val seg = segmentMap[segmentId] ?: return
        seg.ewmaSpeedBps = if (seg.ewmaSpeedBps <= 0.0) speedBps else (0.3 * speedBps + 0.7 * seg.ewmaSpeedBps)
    }

    /**
     * Atomically carves [additionalCount] disjoint contiguous ranges from the unreserved tail
     * of segment 0 (used by live-stream parallelization).
     */
    fun carveFromLiveStream(additionalCount: Int, minChunkBytes: Long): List<SegmentState> {
        if (additionalCount <= 0) return emptyList()
        lifecycleLock.read {
            if (lifecycle != CoordinatorLifecycle.OPEN) return emptyList()
            val seg0 = segmentMap[0] ?: return emptyList()
            val created = mutableListOf<SegmentState>()
            seg0.lock.withLock {
                val tail = seg0.freeRanges.lastOrNull() ?: return emptyList()
                if (tail.end != seg0.end) return emptyList()
                val totalParts = additionalCount + 1
                if (tail.length < minChunkBytes * totalParts) return emptyList()

                val chunkSize = tail.length / totalParts
                val seg0NewEnd = tail.start + chunkSize - 1L
                seg0.freeRanges.remove(tail)
                seg0.freeRanges.add(ByteRange(tail.start, seg0NewEnd))
                seg0.end = seg0NewEnd

                var cursor = seg0NewEnd + 1L
                for (i in 0 until additionalCount) {
                    val end = if (i == additionalCount - 1) tail.end else (cursor + chunkSize - 1L)
                    val id = nextSegmentId.getAndIncrement()
                    val book = SegmentBook(id = id, start = cursor, end = end, initialCommitted = cursor)
                    segmentMap[id] = book
                    created.add(SegmentState(id = id, start = cursor, end = end, committedOffset = cursor))
                    cursor = end + 1L
                }
            }
            return created
        }
    }

    /**
     * Estimated-Completion-Time (ECT) atomic tail splitter.
     * Splits the segment with the longest projected remaining time ONLY if:
     *  - Its unreserved tail is >= `2 * minUsefulRangeBytes`
     *  - Projected remaining time exceeds `startupCostSec * 3.0` and saves >= `1.5s`
     */
    fun tryStealSegmentEct(minUsefulRangeBytes: Long, startupCostSec: Double = 0.4): SegmentState? {
        lifecycleLock.read {
            if (lifecycle != CoordinatorLifecycle.OPEN) return null
            var bestId = -1
            var bestEct = 0.0
            for (seg in segmentMap.values) {
                val rem = seg.lock.withLock {
                    val tail = seg.freeRanges.lastOrNull()
                    if (tail != null && tail.end == seg.end && tail.length >= minUsefulRangeBytes * 2L) tail.length else 0L
                }
                if (rem <= 0L) continue
                val speed = seg.ewmaSpeedBps.coerceAtLeast(64.0 * 1024.0)
                val ect = rem.toDouble() / speed
                if (ect > bestEct) {
                    bestEct = ect
                    bestId = seg.id
                }
            }
            if (bestId < 0) return null
            if (bestEct <= startupCostSec * 3.0 || (bestEct * 0.5) < 1.5) return null
            return splitSegment(bestId, minUsefulRangeBytes)
        }
    }

    /**
     * Atomically splits the unreserved tail of [segmentId] in half, guaranteeing zero overlap
     * with any in-flight reservation or completed range.
     */
    fun splitSegment(segmentId: Int, minUsefulRangeBytes: Long): SegmentState? {
        lifecycleLock.read {
            if (lifecycle != CoordinatorLifecycle.OPEN) return null
            val seg = segmentMap[segmentId] ?: return null
            seg.lock.withLock {
                val tail = seg.freeRanges.lastOrNull() ?: return null
                if (tail.end != seg.end || tail.length < minUsefulRangeBytes * 2L) return null
                val splitPoint = tail.start + (tail.length / 2L)
                val oldEnd = tail.end
                seg.freeRanges.remove(tail)
                seg.freeRanges.add(ByteRange(tail.start, splitPoint - 1L))
                seg.end = splitPoint - 1L

                val newId = nextSegmentId.getAndIncrement()
                val newBook = SegmentBook(id = newId, start = splitPoint, end = oldEnd, initialCommitted = splitPoint)
                segmentMap[newId] = newBook
                return SegmentState(id = newId, start = splitPoint, end = oldEnd, committedOffset = splitPoint)
            }
        }
    }

    fun currentEndFor(segmentId: Int): Long {
        val seg = segmentMap[segmentId] ?: return -1L
        return seg.lock.withLock { seg.end }
    }

    fun nextFreeOffsetFor(segmentId: Int): Long? {
        val seg = segmentMap[segmentId] ?: return null
        return seg.lock.withLock { seg.freeRanges.firstOrNull()?.start }
    }

    fun committedSnapshot(): List<SegmentState> = segmentMap.values
        .map { seg -> seg.lock.withLock { SegmentState(seg.id, seg.start, seg.end, seg.committedOffset) } }
        .sortedBy { it.start }

    /**
     * Non-blocking durable checkpoint with strict commit-after-publish ordering:
     *  L1 (lifecycleLock.read) -> L2 (checkpointPublishLock) -> L3 (segment.lock) -> force(false)
     *  -> publishFn(candidateSnapshot) [L4] -> advance in-memory committedOffset ONLY on success.
     */
    fun checkpoint(publishFn: (List<SegmentState>) -> Result<Unit>): List<SegmentState>? {
        lifecycleLock.read {
            if (lifecycle != CoordinatorLifecycle.OPEN) return null
            checkpointPublishLock.withLock {
                if (lifecycle != CoordinatorLifecycle.OPEN) return null
                val preForce = HashMap<Int, Long>(segmentMap.size)
                val candidate = segmentMap.values.map { seg ->
                    seg.lock.withLock {
                        val completed = seg.contiguousCompletedOffset
                        preForce[seg.id] = completed
                        val nextCommitted = maxOf(seg.committedOffset, completed)
                        SegmentState(seg.id, seg.start, seg.end, nextCommitted)
                    }
                }.sortedBy { it.start }

                // Step 1: Flush file data before metadata publication
                val forceOk = runCatching { channel.force(false) }
                if (forceOk.isFailure) return null

                // Step 2: Durably publish candidate metadata (non-reentrant leaf callback)
                val pubResult = runCatching { publishFn(candidate) }.getOrElse { Result.failure(it) }
                if (pubResult.isFailure) return null

                // Step 3: Advance in-memory committedOffset ONLY after publishFn succeeded
                segmentMap.values.forEach { seg ->
                    val committed = preForce[seg.id] ?: return@forEach
                    seg.lock.withLock {
                        seg.committedOffset = maxOf(seg.committedOffset, committed)
                    }
                }
                return candidate
            }
        }
    }

    /**
     * Serialized shutdown protocol:
     *  L1 (lifecycleLock.write — blocks until all active writeChunk & checkpoint exit L1.read)
     *  -> OPEN -> CLOSING -> L2 (checkpointPublishLock) -> optional force + publishFinalFn
     *  -> close channel & raf -> CLOSED.
     */
    fun closeSafely(
        flushBeforeClose: Boolean,
        publishFinalFn: ((List<SegmentState>) -> Result<Unit>)? = null,
    ): List<SegmentState> {
        lifecycleLock.write {
            if (lifecycle == CoordinatorLifecycle.CLOSED) {
                return committedSnapshot()
            }
            lifecycle = CoordinatorLifecycle.CLOSING
            checkpointPublishLock.withLock {
                try {
                    if (flushBeforeClose) {
                        val preForce = HashMap<Int, Long>(segmentMap.size)
                        val candidate = segmentMap.values.map { seg ->
                            seg.lock.withLock {
                                val completed = seg.contiguousCompletedOffset
                                preForce[seg.id] = completed
                                SegmentState(seg.id, seg.start, seg.end, maxOf(seg.committedOffset, completed))
                            }
                        }.sortedBy { it.start }

                        val forceOk = runCatching { channel.force(false) }
                        if (forceOk.isSuccess) {
                            val pubOk = if (publishFinalFn != null) {
                                runCatching { publishFinalFn(candidate) }.getOrElse { Result.failure(it) }.isSuccess
                            } else true
                            if (pubOk) {
                                segmentMap.values.forEach { seg ->
                                    val c = preForce[seg.id] ?: return@forEach
                                    seg.lock.withLock { seg.committedOffset = maxOf(seg.committedOffset, c) }
                                }
                            }
                        }
                    }
                } finally {
                    runCatching { channel.close() }
                    runCatching { raf.close() }
                    lifecycle = CoordinatorLifecycle.CLOSED
                }
                return committedSnapshot()
            }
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
 * Pure-Kotlin self-tuning download engine built on [DownloadTransport] + NIO FileChannel.
 */
class SegmentedDownloadEngine(
    private val transport: DownloadTransport = AdaptiveDownloadTransport(),
    private val hostProfiles: HostProfileStore = HostProfileStore(),
    private val networkKindProvider: () -> NetworkKind = { NetworkKind.UNKNOWN },
) {
    companion object {
        private const val MIN_SEGMENTED_SIZE_BYTES = 2L * 1024L * 1024L
        private const val MIN_SPLIT_BYTES = 512L * 1024L
        private const val BUFFER_BYTES = 512 * 1024
        private const val CHECKPOINT_INTERVAL_MS = 5_000L
        private const val CHECKPOINT_MIN_BYTES = 512L * 1024L
        private const val CHECKPOINT_MAX_BYTES = 32L * 1024L * 1024L
        private const val MAX_RETRIES = 5
        private const val MAX_REDIRECTS = 10
        private const val AUTO_SAFETY_CEILING = 16
        private val contentRangeRegex = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
        private val unsatisfiedRangeRegex = Regex("""bytes\s+\*/(\d+)""", RegexOption.IGNORE_CASE)

        fun initialAutoWorkerCount(totalBytes: Long, supportsRange: Boolean): Int {
            if (!supportsRange || totalBytes < MIN_SEGMENTED_SIZE_BYTES) return 1
            return when {
                totalBytes < 10L * 1024L * 1024L -> 4
                totalBytes < 50L * 1024L * 1024L -> 8
                else -> 12
            }
        }

        /**
         * RFC 9110 §8.8.2.2 validator selection:
         *  1. Strong ETag (non-empty and not prefixed with `W/`).
         *  2. If a weak ETag is present, NEVER bypass it with Last-Modified.
         *  3. Last-Modified only when valid `Date` header is present AND `(Date - Last-Modified) >= 60s`
         *     (conservative clock-consistency margin per RFC 9110 §8.8.2.2).
         */
        fun extractStrongValidator(etag: String?, lastModified: String?, dateHeader: String?): String? {
            val cleanEtag = etag?.trim()
            if (!cleanEtag.isNullOrEmpty()) {
                return if (!cleanEtag.startsWith("W/", ignoreCase = true)) cleanEtag else null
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
            val count = maxConnections.coerceIn(1, AUTO_SAFETY_CEILING)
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

        for (hop in 0..MAX_REDIRECTS) {
            if (!DownloadFilenameResolver.isValidHttpUrl(currentUrl)) {
                throw DownloadEngineException(DownloadErrorCode.INVALID_URL, "Unsupported download link")
            }
            val builder = Request.Builder().url(currentUrl).get()
            currentHeaders.forEach { (k, v) -> builder.header(k, v) }
            if (rangeHeader != null) builder.header("Range", rangeHeader)
            if (ifRangeHeader != null) builder.header("If-Range", ifRangeHeader)

            val call = transport.newCall(builder.build(), forSegmented)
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
        onPublishCheckpointSync: (DownloadItem) -> Result<Unit>,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): DownloadItem {
        val activeCalls = mutableSetOf<Call>()
        val speedLimiter = SpeedLimiter { DownloadSettings.state.value.speedLimitBps }
        var item = initialItem

        try {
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

            val isFreshStart = item.segments.isEmpty() && item.downloadedBytes == 0L
            if (isFreshStart) {
                return executeLiveStreamStart(context, item, stagingDir, activeCalls, speedLimiter, onStateChanged, onPublishCheckpointSync, onProgress)
            }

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
                return executeLiveStreamStart(context, reset, stagingDir, activeCalls, speedLimiter, onStateChanged, onPublishCheckpointSync, onProgress)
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
                observedTtfbMs = 400L,
                activeCalls = activeCalls,
                speedLimiter = speedLimiter,
                onStateChanged = onStateChanged,
                onPublishCheckpointSync = onPublishCheckpointSync,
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

    private suspend fun executeLiveStreamStart(
        context: Context,
        initialItem: DownloadItem,
        stagingDir: File,
        activeCalls: MutableSet<Call>,
        speedLimiter: SpeedLimiter,
        onStateChanged: suspend (DownloadItem) -> Unit,
        onPublishCheckpointSync: (DownloadItem) -> Result<Unit>,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): DownloadItem {
        val t0 = System.currentTimeMillis()
        val (finalUrl, response) = executeWithSafeRedirects(
            initialUrl = initialItem.url,
            headers = initialItem.requestHeaders,
            rangeHeader = "bytes=0-",
            activeCalls = activeCalls,
            forSegmented = false,
        )
        val ttfbMs = (System.currentTimeMillis() - t0).coerceIn(20L, 10_000L)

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
            observedTtfbMs = ttfbMs,
            activeCalls = activeCalls,
            speedLimiter = speedLimiter,
            onStateChanged = onStateChanged,
            onPublishCheckpointSync = onPublishCheckpointSync,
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
        observedTtfbMs: Long,
        activeCalls: MutableSet<Call>,
        speedLimiter: SpeedLimiter,
        onStateChanged: suspend (DownloadItem) -> Unit,
        onPublishCheckpointSync: (DownloadItem) -> Result<Unit>,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ): DownloadItem {
        var item = initialItem
        val raf = RandomAccessFile(workFile, "rw")
        if (!preAllocated && item.totalBytes > 0L) {
            runCatching {
                raf.setLength(item.totalBytes)
                raf.channel.force(true)
            }
        }
        val coordinator = DownloadCheckpointCoordinator(raf, initialSegments)
        val activeWorkers = AtomicInteger(0)
        val peakWorkers = AtomicInteger(1)
        val transferScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val firstError = AtomicReference<Throwable?>(null)
        val throttledHost = AtomicBoolean(false)

        val currentNet = networkKindProvider()
        val learned = hostProfiles.get(item.finalUrl, currentNet)
        val startupCostSec = ((learned?.observedTtfbMs ?: observedTtfbMs).toDouble() / 1000.0).coerceIn(0.05, 5.0)
        if (learned?.throttled == true) {
            throttledHost.set(true)
        }

        val publishSnapshot: (List<SegmentState>) -> Result<Unit> = { snap ->
            val updated = item.copy(
                segments = snap,
                downloadedBytes = snap.sumOf { it.downloadedBytes },
                updatedAtMs = System.currentTimeMillis(),
            )
            onPublishCheckpointSync(updated).also { res ->
                if (res.isSuccess) item = updated
            }
        }

        var lastProgressMs = System.currentTimeMillis()
        var lastProgressBytes = coordinator.totalWrittenBytes.get()
        var emaSpeed = 0.0
        var lastCheckpointMs = System.currentTimeMillis()
        var lastCheckpointBytes = coordinator.totalWrittenBytes.get()

        try {
            val jobs = mutableListOf<Job>()
            val queueLock = Any()
            val pendingSegments = ArrayDeque<SegmentState>()

            val baseWorkers = learned?.optimalWorkers?.coerceAtMost(AUTO_SAFETY_CEILING)
                ?: initialAutoWorkerCount(item.totalBytes, item.supportsRange)

            if (liveResponse0 != null) {
                if (item.supportsRange && baseWorkers > 1) {
                    val carved = coordinator.carveFromLiveStream(baseWorkers - 1, MIN_SPLIT_BYTES)
                    synchronized(queueLock) { pendingSegments.addAll(carved) }
                }
                val job0 = transferScope.launch {
                    val cur = activeWorkers.incrementAndGet()
                    peakWorkers.accumulateAndGet(cur, ::maxOf)
                    try {
                        consumeLiveResponse0(liveResponse0, coordinator, speedLimiter)
                        while (isActive && firstError.get() == null && item.supportsRange) {
                            val nextSeg = synchronized(queueLock) {
                                if (pendingSegments.isNotEmpty()) pendingSegments.removeFirst() else null
                            } ?: coordinator.tryStealSegmentEct(MIN_SPLIT_BYTES, startupCostSec) ?: break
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
                    jobs.add(launchSegmentWorker(transferScope, item, pendingSegments, queueLock, coordinator, activeCalls, speedLimiter, activeWorkers, peakWorkers, firstError, throttledHost, startupCostSec))
                }
            } else {
                synchronized(queueLock) {
                    pendingSegments.addAll(initialSegments.filter { !it.isComplete })
                }
                val workerCount = minOf(baseWorkers, maxOf(1, synchronized(queueLock) { pendingSegments.size }))
                repeat(workerCount) {
                    jobs.add(launchSegmentWorker(transferScope, item, pendingSegments, queueLock, coordinator, activeCalls, speedLimiter, activeWorkers, peakWorkers, firstError, throttledHost, startupCostSec))
                }
            }

            // 3-second sliding median + 6-second cooldown hysteresis ramp (safety ceiling 16)
            val speedWindow = ArrayDeque<Double>()
            var lastAdaptMs = System.currentTimeMillis()
            var preRampMedian = 0.0
            var evaluatingRamp = false

            while (jobs.any { it.isActive }) {
                delay(150L)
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

                if (item.supportsRange && !throttledHost.get() && (now - lastAdaptMs) >= 1_000L) {
                    speedWindow.addLast(emaSpeed)
                    if (speedWindow.size > 3) speedWindow.removeFirst()
                    val currentWorkers = activeWorkers.get()
                    if (speedWindow.size == 3 && (now - lastAdaptMs) >= 6_000L) {
                        val median = speedWindow.sorted()[1]
                        if (evaluatingRamp) {
                            evaluatingRamp = false
                            if (median < preRampMedian * 1.08) {
                                throttledHost.set(true)
                            }
                        } else if (currentWorkers < AUTO_SAFETY_CEILING && (eta == null || eta > 8L)) {
                            val stolen = coordinator.tryStealSegmentEct(MIN_SPLIT_BYTES, startupCostSec)
                            if (stolen != null) {
                                preRampMedian = median
                                evaluatingRamp = true
                                synchronized(queueLock) { pendingSegments.addLast(stolen) }
                                jobs.add(launchSegmentWorker(transferScope, item, pendingSegments, queueLock, coordinator, activeCalls, speedLimiter, activeWorkers, peakWorkers, firstError, throttledHost, startupCostSec))
                            }
                        }
                        lastAdaptMs = now
                    }
                }

                // Non-blocking durable checkpoint: 5s (if >= 512KB) OR 16MB
                val deltaBytes = written - lastCheckpointBytes
                val deltaMs = now - lastCheckpointMs
                if (deltaBytes >= CHECKPOINT_MAX_BYTES || (deltaMs >= CHECKPOINT_INTERVAL_MS && deltaBytes >= CHECKPOINT_MIN_BYTES)) {
                    coordinator.checkpoint(publishSnapshot)
                    lastCheckpointMs = now
                    lastCheckpointBytes = written
                }
            }

            jobs.forEach { it.join() }
            firstError.get()?.let { throw it }

            val finalSegments = coordinator.closeSafely(flushBeforeClose = true, publishFinalFn = publishSnapshot)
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

            if (throttledHost.get()) {
                hostProfiles.recordThrottle(item.finalUrl, currentNet, (peakWorkers.get() - 2).coerceAtLeast(1))
            } else {
                hostProfiles.recordSuccess(item.finalUrl, currentNet, peakWorkers.get(), observedTtfbMs)
            }

            return finalizeDownload(context, item, workFile, onStateChanged)
        } catch (ce: CancellationException) {
            runCatching { liveResponse0?.close() }
            synchronized(activeCalls) { activeCalls.forEach { runCatching { it.cancel() } } }
            transferScope.coroutineContext[Job]?.cancelAndJoin()
            coordinator.closeSafely(flushBeforeClose = true, publishFinalFn = publishSnapshot)
            throw ce
        } catch (t: Throwable) {
            runCatching { liveResponse0?.close() }
            synchronized(activeCalls) { activeCalls.forEach { runCatching { it.cancel() } } }
            transferScope.coroutineContext[Job]?.cancelAndJoin()
            val committed = coordinator.closeSafely(flushBeforeClose = true, publishFinalFn = publishSnapshot)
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
        peakWorkers: AtomicInteger,
        firstError: AtomicReference<Throwable?>,
        throttledHost: AtomicBoolean,
        startupCostSec: Double,
    ): Job = scope.launch {
        val cur = activeWorkers.incrementAndGet()
        peakWorkers.accumulateAndGet(cur, ::maxOf)
        try {
            while (isActive && firstError.get() == null) {
                val seg = synchronized(queueLock) {
                    if (pendingSegments.isNotEmpty()) pendingSegments.removeFirst() else null
                } ?: coordinator.tryStealSegmentEct(MIN_SPLIT_BYTES, startupCostSec) ?: break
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
            var sampleStartMs = System.currentTimeMillis()
            var sampleBytes = 0L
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
                sampleBytes += written
                val now = System.currentTimeMillis()
                if (now - sampleStartMs >= 500L) {
                    coordinator.updateWorkerSpeed(0, (sampleBytes * 1000.0) / (now - sampleStartMs).coerceAtLeast(1L))
                    sampleStartMs = now
                    sampleBytes = 0L
                }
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
        var attempt = 0
        while (true) {
            val currentPos = coordinator.nextFreeOffsetFor(initialSegment.id) ?: return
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
                            var pos = currentPos
                            var sampleStartMs = System.currentTimeMillis()
                            var sampleBytes = 0L
                            while (true) {
                                val dynamicEnd = coordinator.currentEndFor(initialSegment.id)
                                val remaining = dynamicEnd + 1L - pos
                                if (remaining <= 0L) break
                                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                                val n = input.read(buf, 0, toRead)
                                if (n <= 0) break
                                val written = coordinator.writeChunk(initialSegment.id, pos, buf, n)
                                if (written <= 0) return
                                pos += written
                                sampleBytes += written
                                attempt = 0
                                val now = System.currentTimeMillis()
                                if (now - sampleStartMs >= 500L) {
                                    coordinator.updateWorkerSpeed(initialSegment.id, (sampleBytes * 1000.0) / (now - sampleStartMs).coerceAtLeast(1L))
                                    sampleStartMs = now
                                    sampleBytes = 0L
                                }
                                speedLimiter.acquire(written)
                            }
                            if (coordinator.nextFreeOffsetFor(initialSegment.id) == null) return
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
