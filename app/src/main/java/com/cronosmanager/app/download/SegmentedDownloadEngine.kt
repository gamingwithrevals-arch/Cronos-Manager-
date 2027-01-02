package com.cronosmanager.app.download

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.cronosmanager.app.data.FileOperations
import com.cronosmanager.app.data.SafTree
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale
import java.util.TreeSet
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.withLock
import kotlin.concurrent.write
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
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
    RESTART_REQUIRED,
    CLOSING,
    CLOSED,
}

internal sealed class RestartTrigger(val reason: String) {
    data class ValidatorMismatch(val detail: String) : RestartTrigger(detail)
    data class UnexpectedHttp200(val detail: String) : RestartTrigger(detail)
    data class TotalLengthMismatch(val detail: String) : RestartTrigger(detail)
}

/** Internal control-flow exception signalling that the current generation is closed or restarting. */
internal class GenerationClosedException(cause: Throwable? = null) : IOException("Transfer generation closed", cause)

/** Thin positional sink abstraction around [FileChannel] enabling deterministic partial-write fault tests. */
internal interface PositionalFileSink {
    @Throws(IOException::class)
    fun write(src: ByteBuffer, position: Long): Int

    @Throws(IOException::class)
    fun force(metaData: Boolean)

    fun close()
}

internal class FileChannelSink(
    private val raf: RandomAccessFile,
) : PositionalFileSink {
    private val channel: FileChannel = raf.channel

    override fun write(src: ByteBuffer, position: Long): Int = channel.write(src, position)

    override fun force(metaData: Boolean) {
        channel.force(metaData)
    }

    override fun close() {
        runCatching { channel.close() }
        runCatching { raf.close() }
    }
}

/**
 * Per-generation HTTP call registration gate coordinating active calls with restart/shutdown.
 *
 * Lock discipline:
 *  - [gateLock] is an isolated pure leaf lock (out-degree 0).
 *  - Never acquires L1–L4, [DownloadConcurrencyBudget], or OkHttp locks while held.
 *  - Never held during `call.execute()`, `call.cancel()`, `response.close()`, or test hooks.
 */
internal class CallRegistrationGate(
    private val lifecycleRef: AtomicReference<CoordinatorLifecycle>,
    internal val onBeforeCallRegister: ((Call, Int) -> Unit)? = null,
    internal val onAfterCallRegister: ((Call, Int) -> Unit)? = null,
    internal val onAfterCallUnregister: ((Call, Boolean) -> Unit)? = null,
) {
    private val gateLock = ReentrantLock()
    @Volatile
    private var accepting: Boolean = true
    private val activeCalls = LinkedHashSet<Call>()
    val totalRegistrations = AtomicInteger(0)
    val totalUnregistrations = AtomicInteger(0)

    fun isAccepting(): Boolean = accepting

    fun isGateLockHeldByCurrentThread(): Boolean = gateLock.isHeldByCurrentThread

    fun activeCallCount(): Int = gateLock.withLock { activeCalls.size }

    fun tryRegister(call: Call): Boolean = gateLock.withLock {
        if (!accepting || lifecycleRef.get() != CoordinatorLifecycle.OPEN) {
            return@withLock false
        }
        activeCalls.add(call)
        totalRegistrations.incrementAndGet()
        true
    }

    fun unregister(call: Call): Boolean {
        val removed = gateLock.withLock {
            val r = activeCalls.remove(call)
            if (r) {
                totalUnregistrations.incrementAndGet()
            }
            r
        }
        onAfterCallUnregister?.invoke(call, removed)
        return removed
    }

    /**
     * Atomically closes registration and returns a definitive snapshot of calls to cancel.
     * Callers MUST cancel the returned calls strictly outside [gateLock].
     */
    fun closeAndSnapshot(): List<Call> = gateLock.withLock {
        accepting = false
        activeCalls.toList()
    }
}

/**
 * Immutable per-generation state bundle isolating workers, calls, permits, and restart signals.
 */
internal class TransferGenerationContext(
    val generationId: Long,
    val coordinator: DownloadCheckpointCoordinator,
    val callGate: CallRegistrationGate,
    val transferScope: CoroutineScope,
    val ownedPermits: MutableSet<SlotPermit> = Collections.newSetFromMap(ConcurrentHashMap()),
    val restartTrigger: AtomicReference<RestartTrigger?> = AtomicReference(null),
    val restartSignal: CompletableDeferred<RestartTrigger> = CompletableDeferred(),
) {
    fun requestRestart(trigger: RestartTrigger): Boolean {
        val won = restartTrigger.compareAndSet(null, trigger)
        coordinator.transitionToRestartRequired()
        val toCancel = callGate.closeAndSnapshot()
        toCancel.forEach { runCatching { it.cancel() } }
        restartSignal.complete(restartTrigger.get() ?: trigger)
        return won
    }

    fun closeGateAndCancelCalls() {
        val toCancel = callGate.closeAndSnapshot()
        toCancel.forEach { runCatching { it.cancel() } }
    }

    fun sweepReleaseAllPermits() {
        ownedPermits.forEach { it.release() }
    }
}

/**
 * Formally verified per-download range allocator, checkpoint coordinator, and shutdown gate.
 *
 * Lock hierarchy (strict ascending order — deadlock-free):
 *  - Level 1: [lifecycleLock] (`ReentrantReadWriteLock`) — guards sink liveness & OPEN->RESTART_REQUIRED->CLOSING->CLOSED
 *  - Level 2: [checkpointPublishLock] (`ReentrantLock`) — serializes durability + metadata publication with shutdown
 *  - Level 3: `segment.lock` (`ReentrantLock`, per-segment; never nest two segment locks)
 *  - Level 4: External leaf persistence inside non-reentrant `publishFn` / `publishFinalFn`
 *  - Leaf (disjoint): `CallRegistrationGate.gateLock` (out-degree 0)
 *
 * Partition invariant under `segment.lock`:
 *  `freeRanges ∪ inFlightReservations ∪ completedRanges == [start, end]` (strictly disjoint).
 */
internal class DownloadCheckpointCoordinator(
    private val sink: PositionalFileSink,
    initialSegments: List<SegmentState>,
    val lifecycleRef: AtomicReference<CoordinatorLifecycle> = AtomicReference(CoordinatorLifecycle.OPEN),
    internal var onAfterForceBeforePublish: (() -> Unit)? = null,
) {
    constructor(
        raf: RandomAccessFile,
        initialSegments: List<SegmentState>,
    ) : this(FileChannelSink(raf), initialSegments)

    private val lifecycleLock = ReentrantReadWriteLock()
    private val checkpointPublishLock = ReentrantLock()

    val lifecycle: CoordinatorLifecycle
        get() = lifecycleRef.get()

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

    /** Lock-free monotonic transition `OPEN -> RESTART_REQUIRED`. */
    fun transitionToRestartRequired(): Boolean =
        lifecycleRef.compareAndSet(CoordinatorLifecycle.OPEN, CoordinatorLifecycle.RESTART_REQUIRED)

    /** Reserves the lowest-offset free range up to [requestedLen] bytes on [segmentId]. */
    fun reserveNextRange(segmentId: Int, requestedLen: Long, unknownLengthOffset: Long = 0L): ByteRange? {
        if (requestedLen <= 0L || lifecycleRef.get() != CoordinatorLifecycle.OPEN) return null
        lifecycleLock.read {
            if (lifecycleRef.get() != CoordinatorLifecycle.OPEN) return null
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
     * Reserves up to [requestedLen] bytes starting at exact stream cursor [offset] on [segmentId],
     * bounded by [maxInclusiveEnd] (for valid shorter HTTP 206 responses).
     * Returns null if closed, restarting, exhausted, or if [offset] != `freeRanges.first().start`.
     */
    fun reserveExactRange(
        segmentId: Int,
        offset: Long,
        requestedLen: Long,
        maxInclusiveEnd: Long = Long.MAX_VALUE,
    ): ByteRange? {
        if (requestedLen <= 0L || lifecycleRef.get() != CoordinatorLifecycle.OPEN) return null
        lifecycleLock.read {
            if (lifecycleRef.get() != CoordinatorLifecycle.OPEN) return null
            val seg = segmentMap[segmentId] ?: return null
            seg.lock.withLock {
                if (seg.end < seg.start) {
                    val res = ByteRange(offset, offset + requestedLen - 1L)
                    seg.inFlightReservations.add(res)
                    return res
                }
                val first = seg.freeRanges.firstOrNull() ?: return null
                if (offset != first.start || offset > maxInclusiveEnd) return null
                val cappedEnd = minOf(first.end, maxInclusiveEnd)
                val avail = cappedEnd - offset + 1L
                val allocLen = minOf(requestedLen, avail)
                if (allocLen <= 0L) return null
                seg.freeRanges.remove(first)
                if (offset + allocLen <= first.end) {
                    seg.freeRanges.add(ByteRange(offset + allocLen, first.end))
                }
                val res = ByteRange(offset, offset + allocLen - 1L)
                seg.inFlightReservations.add(res)
                return res
            }
        }
    }

    /**
     * Writes [validBytes] (0..reservation.length) from [data] for a previously reserved [reservation],
     * handling partial FileChannel writes explicitly and reconciling ownership in `finally`.
     *
     * Key `RESTART_REQUIRED` guarantee: if lifecycle is no longer `OPEN`, skips FileChannel writes,
     * removes [reservation] from `inFlightReservations` without mutating `completedRanges` or
     * `totalWrittenBytes`, and returns `0`.
     */
    fun writeReservedBatch(
        segmentId: Int,
        reservation: ByteRange,
        data: ByteArray,
        validBytes: Int,
        metrics: DownloadMetrics? = null,
        workerId: Int = -1,
        batchWaitNs: Long = 0L,
    ): Int {
        val clampedValid = validBytes.coerceIn(0, reservation.length.toInt())
        lifecycleLock.read {
            val seg = segmentMap[segmentId] ?: return 0
            val curState = lifecycleRef.get()
            if (curState != CoordinatorLifecycle.OPEN) {
                seg.lock.withLock {
                    seg.inFlightReservations.remove(reservation)
                    if (curState != CoordinatorLifecycle.RESTART_REQUIRED && seg.end >= seg.start) {
                        seg.insertCoalesced(seg.freeRanges, reservation)
                    }
                }
                return 0
            }

            var writtenTotal = 0
            val t0 = if (metrics != null) System.nanoTime() else 0L
            try {
                if (clampedValid > 0) {
                    val buf = ByteBuffer.wrap(data, 0, clampedValid)
                    var pos = reservation.start
                    while (buf.hasRemaining()) {
                        val n = sink.write(buf, pos)
                        if (n <= 0) throw IOException("FileChannel wrote 0 bytes at offset $pos")
                        pos += n
                        writtenTotal += n
                    }
                }
                return writtenTotal
            } finally {
                val diskNs = if (metrics != null) (System.nanoTime() - t0).coerceAtLeast(0L) else 0L
                if (clampedValid > 0) {
                    metrics?.recordBatchFlush(batchWaitNs, diskNs)
                }
                seg.lock.withLock {
                    seg.inFlightReservations.remove(reservation)
                    val stillOpenOrClosing = lifecycleRef.get() != CoordinatorLifecycle.RESTART_REQUIRED
                    if (writtenTotal > 0 && stillOpenOrClosing) {
                        seg.insertCoalesced(
                            seg.completedRanges,
                            ByteRange(reservation.start, reservation.start + writtenTotal - 1L),
                        )
                        seg.advanceContiguousCompleted()
                        totalWrittenBytes.addAndGet(writtenTotal.toLong())
                        if (workerId >= 0) {
                            metrics?.onWorkerBytesWritten(workerId, writtenTotal.toLong())
                        }
                    }
                    if (seg.end >= seg.start && writtenTotal.toLong() < reservation.length) {
                        val suffix = ByteRange(reservation.start + writtenTotal.toLong(), reservation.end)
                        seg.insertCoalesced(seg.freeRanges, suffix)
                    }
                }
            }
        }
    }

    /** Completes or reclaims a previously reserved [reservation]. */
    fun finishReservation(segmentId: Int, reservation: ByteRange, bytesWritten: Long) {
        lifecycleLock.read {
            val seg = segmentMap[segmentId] ?: return
            seg.lock.withLock {
                seg.inFlightReservations.remove(reservation)
                val clamped = bytesWritten.coerceIn(0L, reservation.length)
                if (clamped > 0L && lifecycleRef.get() != CoordinatorLifecycle.RESTART_REQUIRED) {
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

    /** Atomic reserve + positional write + complete/reclaim for sequential callers. */
    fun writeChunk(segmentId: Int, offset: Long, data: ByteArray, length: Int): Int {
        if (length <= 0 || lifecycleRef.get() != CoordinatorLifecycle.OPEN) return 0
        val res = reserveExactRange(segmentId, offset, length.toLong()) ?: return 0
        return writeReservedBatch(segmentId, res, data, res.length.toInt())
    }

    fun updateSegmentSpeed(segmentId: Int, speedBps: Double) {
        val seg = segmentMap[segmentId] ?: return
        seg.ewmaSpeedBps = if (seg.ewmaSpeedBps <= 0.0) speedBps else (0.3 * speedBps + 0.7 * seg.ewmaSpeedBps)
    }

    /** Atomically carves [additionalCount] disjoint contiguous ranges from the unreserved tail of segment 0. */
    fun carveFromLiveStream(additionalCount: Int, minChunkBytes: Long): List<SegmentState> {
        if (additionalCount <= 0 || lifecycleRef.get() != CoordinatorLifecycle.OPEN) return emptyList()
        lifecycleLock.read {
            if (lifecycleRef.get() != CoordinatorLifecycle.OPEN) return emptyList()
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

    /** Estimated-Completion-Time (ECT) atomic tail splitter. */
    fun tryStealSegmentEct(minUsefulRangeBytes: Long, startupCostSec: Double = 0.4): SegmentState? {
        if (lifecycleRef.get() != CoordinatorLifecycle.OPEN) return null
        lifecycleLock.read {
            if (lifecycleRef.get() != CoordinatorLifecycle.OPEN) return null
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

    /** Atomically splits the unreserved tail of [segmentId] in half, guaranteeing zero overlap. */
    fun splitSegment(segmentId: Int, minUsefulRangeBytes: Long): SegmentState? {
        if (lifecycleRef.get() != CoordinatorLifecycle.OPEN) return null
        lifecycleLock.read {
            if (lifecycleRef.get() != CoordinatorLifecycle.OPEN) return null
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

    fun completedRangesFor(segmentId: Int): List<ByteRange> {
        val seg = segmentMap[segmentId] ?: return emptyList()
        return seg.lock.withLock { seg.completedRanges.toList() }
    }

    fun freeRangesFor(segmentId: Int): List<ByteRange> {
        val seg = segmentMap[segmentId] ?: return emptyList()
        return seg.lock.withLock { seg.freeRanges.toList() }
    }

    fun committedSnapshot(): List<SegmentState> = segmentMap.values
        .map { seg -> seg.lock.withLock { SegmentState(seg.id, seg.start, seg.end, seg.committedOffset) } }
        .sortedBy { it.start }

    /**
     * Non-blocking durable checkpoint with strict commit-after-publish and generation-guarded abort.
     */
    fun checkpoint(
        isGenerationActive: () -> Boolean = { true },
        metrics: DownloadMetrics? = null,
        publishFn: (List<SegmentState>) -> Result<Unit>,
    ): List<SegmentState>? {
        if (lifecycleRef.get() != CoordinatorLifecycle.OPEN || !isGenerationActive()) return null
        val t0 = if (metrics != null) System.nanoTime() else 0L
        lifecycleLock.read {
            if (lifecycleRef.get() != CoordinatorLifecycle.OPEN || !isGenerationActive()) return null
            checkpointPublishLock.withLock {
                if (lifecycleRef.get() != CoordinatorLifecycle.OPEN || !isGenerationActive()) return null
                val preForce = HashMap<Int, Long>(segmentMap.size)
                val candidate = segmentMap.values.map { seg ->
                    seg.lock.withLock {
                        val completed = seg.contiguousCompletedOffset
                        preForce[seg.id] = completed
                        val nextCommitted = maxOf(seg.committedOffset, completed)
                        SegmentState(seg.id, seg.start, seg.end, nextCommitted)
                    }
                }.sortedBy { it.start }

                val forceOk = runCatching { sink.force(false) }
                if (forceOk.isFailure) return null

                onAfterForceBeforePublish?.invoke()

                if (lifecycleRef.get() != CoordinatorLifecycle.OPEN || !isGenerationActive()) return null

                val pubResult = runCatching { publishFn(candidate) }.getOrElse { Result.failure(it) }
                if (pubResult.isFailure) return null

                segmentMap.values.forEach { seg ->
                    val committed = preForce[seg.id] ?: return@forEach
                    seg.lock.withLock {
                        seg.committedOffset = maxOf(seg.committedOffset, committed)
                    }
                }
                if (metrics != null) {
                    metrics.recordCheckpoint((System.nanoTime() - t0).coerceAtLeast(0L))
                }
                return candidate
            }
        }
    }

    /**
     * Serialized shutdown protocol: L1 (write) -> CLOSING -> L2 -> optional flush/publish -> close -> CLOSED.
     */
    fun closeSafely(
        flushBeforeClose: Boolean,
        publishFinalFn: ((List<SegmentState>) -> Result<Unit>)? = null,
    ): List<SegmentState> {
        lifecycleLock.write {
            if (lifecycleRef.get() == CoordinatorLifecycle.CLOSED) {
                return committedSnapshot()
            }
            lifecycleRef.set(CoordinatorLifecycle.CLOSING)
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

                        val forceOk = runCatching { sink.force(false) }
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
                    sink.close()
                    lifecycleRef.set(CoordinatorLifecycle.CLOSED)
                }
                return committedSnapshot()
            }
        }
    }
}

internal enum class ConcurrencyState {
    WARMUP,
    PROBE_RAMPING,
    STEADY_SATURATED,
    BACKOFF_THROTTLED,
    COOLDOWN_RECOVERY,
}

internal enum class ConcurrencyAction {
    HOLD,
    RAMP_UP_TWO,
    PROBE_UP_ONE,
    SCALE_DOWN_TWO,
}

/**
 * Explicit adaptive concurrency state machine using monotonic 1.0s sampling,
 * equivalent 3-sample pre/post probe windows, strict productivity gating,
 * saturation-vs-throttling separation, and safe scale-down.
 */
internal class AdaptiveConcurrencyController(
    initialTargetWorkers: Int,
    private val maxWorkers: Int = 16,
    private val minWorkers: Int = 1,
    private val nanoClock: () -> Long = { System.nanoTime() },
) {
    companion object {
        const val SAMPLE_INTERVAL_NS = 1_000_000_000L
        const val WINDOW_SAMPLES = 3
        const val PRODUCTIVITY_TIMEOUT_NS = 5_000_000_000L
        const val COOLDOWN_NS = 15_000_000_000L
        const val MIN_GAIN_RATIO = 1.08
        const val CONGESTION_DROP_RATIO = 0.85
    }

    var state: ConcurrencyState = ConcurrencyState.WARMUP
        private set
    var targetWorkers: Int = initialTargetWorkers.coerceIn(minWorkers, maxWorkers)
        private set
    var completedWindows: Int = 0
        private set
    var sawServerThrottle: Boolean = false
        private set
    var probeAbortedCount: Int = 0
        private set

    private val warmupSamples = ArrayDeque<Double>()
    private val postProbeSamples = ArrayDeque<Double>()
    private var baselineMedian: Double = 0.0
    private var flatProbeCount: Int = 0
    private var probeStartedNs: Long = 0L
    private var probeProductiveWorkers: Int = 0
    private var probeWindowOpen: Boolean = false
    private var backoffEnteredNs: Long = 0L
    private var lastSampleNs: Long = nanoClock()
    private var lastSampleBytes: Long = 0L
    private var resetsInWindow: Int = 0

    fun initializeBaselineBytes(bytes: Long) {
        lastSampleBytes = bytes
        lastSampleNs = nanoClock()
    }

    fun onNewProbeWorkerProductive() {
        if (state == ConcurrencyState.PROBE_RAMPING) {
            probeProductiveWorkers++
            if (!probeWindowOpen) {
                probeWindowOpen = true
                postProbeSamples.clear()
                lastSampleNs = nanoClock()
            }
        }
    }

    fun onHttpThrottle(currentActiveWorkers: Int): ConcurrencyAction {
        sawServerThrottle = true
        return enterBackoff(currentActiveWorkers)
    }

    fun onConnectionReset() {
        resetsInWindow++
    }

    fun onSampleTick(
        totalWrittenBytes: Long,
        activeWorkers: Int,
        etaSeconds: Long?,
        onPeakWindowSample: ((Long) -> Unit)? = null,
    ): ConcurrencyAction {
        val nowNs = nanoClock()

        if (state == ConcurrencyState.PROBE_RAMPING && !probeWindowOpen) {
            if ((nowNs - probeStartedNs) >= PRODUCTIVITY_TIMEOUT_NS) {
                probeAbortedCount++
                targetWorkers = activeWorkers.coerceIn(minWorkers, maxWorkers)
                state = ConcurrencyState.STEADY_SATURATED
                return ConcurrencyAction.HOLD
            }
        }

        val elapsedNs = nowNs - lastSampleNs
        if (elapsedNs < SAMPLE_INTERVAL_NS) return ConcurrencyAction.HOLD

        val deltaBytes = (totalWrittenBytes - lastSampleBytes).coerceAtLeast(0L)
        val bps = (deltaBytes.toDouble() * 1_000_000_000.0) / elapsedNs.toDouble()
        lastSampleBytes = totalWrittenBytes
        lastSampleNs = nowNs
        onPeakWindowSample?.invoke(bps.toLong())

        return when (state) {
            ConcurrencyState.WARMUP -> {
                warmupSamples.addLast(bps)
                if (warmupSamples.size > WINDOW_SAMPLES) warmupSamples.removeFirst()
                if (warmupSamples.size == WINDOW_SAMPLES) {
                    completedWindows++
                    baselineMedian = median3(warmupSamples)
                    if (targetWorkers < maxWorkers && (etaSeconds == null || etaSeconds > 8L)) {
                        startProbe(nowNs, increment = 2)
                        ConcurrencyAction.RAMP_UP_TWO
                    } else {
                        ConcurrencyAction.HOLD
                    }
                } else {
                    ConcurrencyAction.HOLD
                }
            }

            ConcurrencyState.PROBE_RAMPING -> {
                if (!probeWindowOpen) return ConcurrencyAction.HOLD
                postProbeSamples.addLast(bps)
                if (postProbeSamples.size < WINDOW_SAMPLES) return ConcurrencyAction.HOLD

                completedWindows++
                val postMedian = median3(postProbeSamples)
                val resets = resetsInWindow
                resetsInWindow = 0

                if (postMedian < baselineMedian * CONGESTION_DROP_RATIO && resets >= 2) {
                    return enterBackoff(activeWorkers)
                }

                if (baselineMedian <= 1.0 || postMedian >= baselineMedian * MIN_GAIN_RATIO) {
                    baselineMedian = postMedian
                    flatProbeCount = 0
                    if (targetWorkers < maxWorkers && (etaSeconds == null || etaSeconds > 8L)) {
                        startProbe(nowNs, increment = 2)
                        ConcurrencyAction.RAMP_UP_TWO
                    } else {
                        state = ConcurrencyState.STEADY_SATURATED
                        ConcurrencyAction.HOLD
                    }
                } else {
                    flatProbeCount++
                    val veryFlat = postMedian < baselineMedian * 1.03 && varianceRatio(postProbeSamples) < 0.12
                    if (flatProbeCount >= 2 || veryFlat) {
                        state = ConcurrencyState.STEADY_SATURATED
                        ConcurrencyAction.HOLD
                    } else {
                        baselineMedian = maxOf(baselineMedian, postMedian)
                        if (targetWorkers < maxWorkers && (etaSeconds == null || etaSeconds > 8L)) {
                            startProbe(nowNs, increment = 2)
                            ConcurrencyAction.RAMP_UP_TWO
                        } else {
                            state = ConcurrencyState.STEADY_SATURATED
                            ConcurrencyAction.HOLD
                        }
                    }
                }
            }

            ConcurrencyState.STEADY_SATURATED -> {
                if (resetsInWindow >= 3) {
                    resetsInWindow = 0
                    return enterBackoff(activeWorkers)
                }
                resetsInWindow = 0
                ConcurrencyAction.HOLD
            }

            ConcurrencyState.BACKOFF_THROTTLED -> {
                if (resetsInWindow > 0) {
                    resetsInWindow = 0
                    backoffEnteredNs = nowNs
                    return ConcurrencyAction.HOLD
                }
                if ((nowNs - backoffEnteredNs) >= COOLDOWN_NS) {
                    state = ConcurrencyState.COOLDOWN_RECOVERY
                }
                ConcurrencyAction.HOLD
            }

            ConcurrencyState.COOLDOWN_RECOVERY -> {
                if (targetWorkers < maxWorkers && (etaSeconds == null || etaSeconds > 10L)) {
                    startProbe(nowNs, increment = 1)
                    ConcurrencyAction.PROBE_UP_ONE
                } else {
                    state = ConcurrencyState.STEADY_SATURATED
                    ConcurrencyAction.HOLD
                }
            }
        }
    }

    fun hasCompleteProbeData(): Boolean = completedWindows >= 1 && state != ConcurrencyState.PROBE_RAMPING

    private fun startProbe(nowNs: Long, increment: Int) {
        state = ConcurrencyState.PROBE_RAMPING
        targetWorkers = (targetWorkers + increment).coerceAtMost(maxWorkers)
        probeStartedNs = nowNs
        probeProductiveWorkers = 0
        probeWindowOpen = false
        postProbeSamples.clear()
        resetsInWindow = 0
    }

    private fun enterBackoff(currentActiveWorkers: Int): ConcurrencyAction {
        state = ConcurrencyState.BACKOFF_THROTTLED
        backoffEnteredNs = nanoClock()
        targetWorkers = (currentActiveWorkers - 2).coerceIn(minWorkers, maxWorkers)
        probeWindowOpen = false
        postProbeSamples.clear()
        resetsInWindow = 0
        return ConcurrencyAction.SCALE_DOWN_TWO
    }

    private fun median3(samples: ArrayDeque<Double>): Double = samples.sorted()[samples.size / 2]

    private fun varianceRatio(samples: ArrayDeque<Double>): Double {
        if (samples.isEmpty()) return 1.0
        val min = samples.minOrNull() ?: return 1.0
        val max = samples.maxOrNull() ?: return 1.0
        if (max <= 0.0) return 0.0
        return (max - min) / max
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
 * Pure-Kotlin self-tuning download engine with reserve-first 256 KB read-batching,
 * coordinated atomic representation-mismatch restarts, call registration gate,
 * fair shared request budget, and low-overhead telemetry.
 */
class SegmentedDownloadEngine(
    private val transport: DownloadTransport = AdaptiveDownloadTransport(),
    private val hostProfiles: HostProfileStore = HostProfileStore(),
    private val concurrencyBudget: DownloadConcurrencyBudget = DownloadConcurrencyBudget(),
    private val networkKindProvider: () -> NetworkKind = { NetworkKind.UNKNOWN },
    private val availableBytesProvider: (File) -> Long = { dir ->
        runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
    },
) {
    internal var sinkFactory: (File) -> PositionalFileSink = { file ->
        FileChannelSink(RandomAccessFile(file, "rw"))
    }
    internal var deleteWorkFileHook: ((File, Long) -> Boolean)? = null
    internal var callGateHookFactory: ((Long) -> Triple<((Call, Int) -> Unit)?, ((Call, Int) -> Unit)?, ((Call, Boolean) -> Unit)?>)? = null
    internal var onGenerationStartedForTest: ((TransferGenerationContext) -> Unit)? = null
    internal var minSegmentedSizeBytesOverride: Long = MIN_SEGMENTED_SIZE_BYTES
    internal var minSplitBytesOverride: Long = MIN_SPLIT_BYTES
    internal var initialWorkersOverride: Int? = null
    internal var retryBaseDelayMs: Long = 1_000L

    companion object {
        const val MIN_SEGMENTED_SIZE_BYTES = 2L * 1024L * 1024L
        const val MIN_SPLIT_BYTES = 512L * 1024L
        const val BUFFER_BYTES = 256 * 1024
        const val BATCH_SOFT_DEADLINE_NS = 100_000_000L
        const val ZERO_READ_MAX_CONSECUTIVE = 32
        const val ZERO_READ_STALL_NS = 2_000_000_000L
        const val PROBE_PRODUCTIVE_MIN_BYTES = 64L * 1024L
        const val MAX_AUTO_RESTARTS = 1
        private const val CHECKPOINT_INTERVAL_MS = 5_000L
        private const val CHECKPOINT_MIN_BYTES = 512L * 1024L
        private const val CHECKPOINT_MAX_BYTES = 32L * 1024L * 1024L
        private const val MAX_RETRIES = 5
        private const val MAX_REDIRECTS = 10
        private const val AUTO_SAFETY_CEILING = 16
        private val generationSequence = AtomicLong(0L)
        private val workerSequence = AtomicInteger(0)
        private val contentRangeRegex = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)
        private val unsatisfiedRangeRegex = Regex("""bytes\s+\*/(\d+)""", RegexOption.IGNORE_CASE)

        fun nextGenerationId(): Long = generationSequence.incrementAndGet()

        fun initialAutoWorkerCount(
            totalBytes: Long,
            supportsRange: Boolean,
            minSegmentedSize: Long = MIN_SEGMENTED_SIZE_BYTES,
        ): Int {
            if (!supportsRange || totalBytes < minSegmentedSize) return 1
            return when {
                totalBytes < 10L * 1024L * 1024L -> 2
                totalBytes < 50L * 1024L * 1024L -> 4
                else -> 6
            }
        }

        /**
         * RFC 9110 §8.8.2.2 + §8.8.3 validator selection:
         *  1. Strong quoted-string ETag (`"..."`, not prefixed with `W/`).
         *  2. If a weak ETag is present, NEVER bypass it with Last-Modified.
         *  3. Last-Modified only when no ETag is present, valid RFC 1123 `Date` header exists,
         *     AND `(Date - Last-Modified) >= 60s`.
         */
        fun extractStrongValidator(etag: String?, lastModified: String?, dateHeader: String?): String? {
            val cleanEtag = etag?.trim()
            if (!cleanEtag.isNullOrEmpty()) {
                if (cleanEtag.startsWith("W/", ignoreCase = true)) return null
                return if (cleanEtag.startsWith("\"") && cleanEtag.endsWith("\"") && cleanEtag.length >= 2) {
                    cleanEtag
                } else {
                    null
                }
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

        fun isStrongEtagValidator(validator: String): Boolean =
            validator.startsWith("\"") && validator.endsWith("\"") && validator.length >= 2

        fun isIdentityEncoding(contentEncodingHeader: String?): Boolean {
            val clean = contentEncodingHeader?.trim() ?: return true
            return clean.isEmpty() || clean.equals("identity", ignoreCase = true)
        }

        /**
         * Strict consistency check for subsequent segmented HTTP 206 responses.
         * Returns a [RestartTrigger.ValidatorMismatch] if consistency cannot be proven.
         */
        fun checkSubsequentValidatorConsistency(
            expectedValidator: String?,
            responseEtag: String?,
            responseLastModified: String?,
        ): RestartTrigger.ValidatorMismatch? {
            if (expectedValidator.isNullOrBlank()) {
                return RestartTrigger.ValidatorMismatch("Missing baseline strong validator")
            }
            val cleanEtag = responseEtag?.trim()?.takeIf { it.isNotEmpty() }
            val cleanLm = responseLastModified?.trim()?.takeIf { it.isNotEmpty() }

            if (isStrongEtagValidator(expectedValidator)) {
                if (cleanEtag == null) {
                    return RestartTrigger.ValidatorMismatch("ETag missing on segmented 206 response")
                }
                if (cleanEtag.startsWith("W/", ignoreCase = true)) {
                    return RestartTrigger.ValidatorMismatch("ETag downgraded to weak validator on 206")
                }
                if (cleanEtag != expectedValidator) {
                    return RestartTrigger.ValidatorMismatch("ETag changed on segmented 206 response")
                }
                return null
            }

            // Expected validator is Last-Modified (tightened consistency rule):
            if (cleanEtag != null) {
                return RestartTrigger.ValidatorMismatch("Unexpected ETag introduced on Last-Modified segmented 206")
            }
            if (cleanLm == null) {
                return RestartTrigger.ValidatorMismatch("Last-Modified missing on segmented 206 response")
            }
            if (cleanLm != expectedValidator) {
                return RestartTrigger.ValidatorMismatch("Last-Modified changed on segmented 206 response")
            }
            return null
        }

        /**
         * Strict Content-Range & Content-Length validation for HTTP 206 range responses.
         * Supports valid shorter responses (`cr.end <= requestedEnd`).
         */
        internal fun validateRangeResponse(
            contentRangeHeader: String?,
            contentLengthHeader: String?,
            bodyContentLength: Long,
            requestedStart: Long,
            requestedEnd: Long,
            expectedTotalBytes: Long,
        ): Result<Pair<Long, Long>> {
            val cr = parseContentRange(contentRangeHeader)
                ?: return Result.failure(DownloadEngineException(DownloadErrorCode.RANGE_UNSATISFIABLE, "Malformed Content-Range header"))
            val (start, end, total) = cr
            if (start != requestedStart || end < start || end > requestedEnd) {
                return Result.failure(DownloadEngineException(DownloadErrorCode.RANGE_UNSATISFIABLE, "Out-of-range Content-Range bounds"))
            }
            if (total <= 0L || end >= total) {
                return Result.failure(DownloadEngineException(DownloadErrorCode.RANGE_UNSATISFIABLE, "Invalid Content-Range total length"))
            }
            if (expectedTotalBytes > 0L && total != expectedTotalBytes) {
                return Result.failure(TotalLengthChangedSignal(expectedTotalBytes, total))
            }
            val expectedSpan = end - start + 1L
            val parsedHeaderLen = contentLengthHeader?.trim()?.toLongOrNull()
            if (parsedHeaderLen != null && parsedHeaderLen != expectedSpan) {
                return Result.failure(DownloadEngineException(DownloadErrorCode.RANGE_UNSATISFIABLE, "Content-Length mismatches Content-Range span"))
            }
            if (bodyContentLength >= 0L && bodyContentLength != expectedSpan) {
                return Result.failure(DownloadEngineException(DownloadErrorCode.RANGE_UNSATISFIABLE, "Response body length mismatches Content-Range span"))
            }
            return Result.success(end to total)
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

    internal class TotalLengthChangedSignal(val expected: Long, val actual: Long) :
        Exception("Total length changed from $expected to $actual")

    /**
     * Redirect-safe HTTP executor using [CallRegistrationGate] per hop with lock-free
     * pre-execute and post-execute cancellation guards.
     */
    internal fun executeWithSafeRedirects(
        initialUrl: String,
        headers: Map<String, String>,
        rangeHeader: String? = null,
        ifRangeHeader: String? = null,
        forceIdentityEncoding: Boolean = false,
        callGate: CallRegistrationGate? = null,
        lifecycleRef: AtomicReference<CoordinatorLifecycle>? = null,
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
            if (forceIdentityEncoding) builder.header("Accept-Encoding", "identity")

            val call = transport.newCall(builder.build(), forSegmented)
            if (callGate != null) {
                callGate.onBeforeCallRegister?.invoke(call, hop)
                if (!callGate.tryRegister(call)) {
                    throw GenerationClosedException()
                }
            }
            val response = try {
                callGate?.onAfterCallRegister?.invoke(call, hop)
                if (call.isCanceled() ||
                    (callGate != null && !callGate.isAccepting()) ||
                    (lifecycleRef != null && lifecycleRef.get() != CoordinatorLifecycle.OPEN)
                ) {
                    throw GenerationClosedException()
                }
                call.execute()
            } catch (io: IOException) {
                if (call.isCanceled() ||
                    (callGate != null && !callGate.isAccepting()) ||
                    (lifecycleRef != null && lifecycleRef.get() != CoordinatorLifecycle.OPEN)
                ) {
                    throw GenerationClosedException(io)
                }
                throw io
            } finally {
                callGate?.unregister(call)
            }

            if ((callGate != null && !callGate.isAccepting()) ||
                (lifecycleRef != null && lifecycleRef.get() != CoordinatorLifecycle.OPEN)
            ) {
                response.close()
                throw GenerationClosedException()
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

    fun probe(url: String, headers: Map<String, String>): ProbeResult {
        val (finalUrl, resp) = executeWithSafeRedirects(
            initialUrl = url,
            headers = headers,
            rangeHeader = "bytes=0-0",
            forceIdentityEncoding = true,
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
                    // '*' produces total == -1L: valid unknown length -> disables parallel segmentation
                    val total = parsed?.third?.takeIf { it > 0L } ?: -1L
                    val canSegment = total > 0L && validator != null && isIdentityEncoding(r.header("Content-Encoding"))
                    ProbeResult(finalUrl, total, canSegment, validator, disp, mime)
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
        metrics: DownloadMetrics = DownloadMetrics(initialItem.id),
        onGenerationChanged: (Long) -> Unit = {},
        onStateChanged: suspend (DownloadItem, Long) -> Unit,
        onPublishCheckpointSync: (DownloadItem, Long) -> Result<Unit>,
        onProgress: (DownloadProgressSnapshot, Long) -> Unit,
    ): DownloadItem = executeDownloadInternal(
        context = context,
        initialItem = initialItem,
        stagingDir = stagingDir,
        metrics = metrics,
        onGenerationChanged = onGenerationChanged,
        onStateChanged = onStateChanged,
        onPublishCheckpointSync = onPublishCheckpointSync,
        onProgress = onProgress,
    )

    internal suspend fun executeDownloadInternal(
        context: Context?,
        initialItem: DownloadItem,
        stagingDir: File,
        metrics: DownloadMetrics = DownloadMetrics(initialItem.id),
        onGenerationChanged: (Long) -> Unit = {},
        onStateChanged: suspend (DownloadItem, Long) -> Unit,
        onPublishCheckpointSync: (DownloadItem, Long) -> Result<Unit>,
        onProgress: (DownloadProgressSnapshot, Long) -> Unit,
    ): DownloadItem {
        val speedLimiter = SpeedLimiter { DownloadSettings.state.value.speedLimitBps }
        val activeGenerationId = AtomicLong(nextGenerationId())
        onGenerationChanged(activeGenerationId.get())
        concurrencyBudget.registerDownload(initialItem.id)

        var item = initialItem
        var restartCount = 0

        try {
            if (item.isSafDestination && item.stagingPath != null && context != null) {
                val existingStage = File(item.stagingPath)
                if (existingStage.isFile && item.totalBytes > 0L && existingStage.length() == item.totalBytes &&
                    verifyContiguousCoverage(item.segments, item.totalBytes)
                ) {
                    return finalizeDownload(context, item, existingStage, activeGenerationId.get(), onStateChanged)
                }
            }

            while (true) {
                val genId = activeGenerationId.get()
                item = item.copy(
                    status = DownloadStatus.PROBING,
                    errorCode = null,
                    errorMessage = null,
                    updatedAtMs = System.currentTimeMillis(),
                )
                onStateChanged(item, genId)

                val isFreshStart = item.segments.isEmpty() && item.downloadedBytes == 0L
                val outcome = if (isFreshStart) {
                    executeLiveStreamStart(
                        context = context,
                        initialItem = item,
                        stagingDir = stagingDir,
                        generationId = genId,
                        activeGenerationId = activeGenerationId,
                        metrics = metrics,
                        speedLimiter = speedLimiter,
                        onStateChanged = onStateChanged,
                        onPublishCheckpointSync = onPublishCheckpointSync,
                        onProgress = onProgress,
                    )
                } else {
                    executeResumedOrFallback(
                        context = context,
                        initialItem = item,
                        stagingDir = stagingDir,
                        generationId = genId,
                        activeGenerationId = activeGenerationId,
                        metrics = metrics,
                        speedLimiter = speedLimiter,
                        onStateChanged = onStateChanged,
                        onPublishCheckpointSync = onPublishCheckpointSync,
                        onProgress = onProgress,
                    )
                }

                when (outcome) {
                    is TransferOutcome.Completed -> return outcome.item
                    is TransferOutcome.RestartRequested -> {
                        val workFile = outcome.workFile
                        val cleared = buildClearedItem(outcome.lastItem)
                        onPublishCheckpointSync(cleared, genId)
                        onProgress(DownloadProgressSnapshot(cleared.id, 0L, -1L, 0L, null, 0), genId)

                        val cleanedFile = safelyDeleteOrRenameStaleFile(workFile, genId)
                        if (!cleanedFile) {
                            throw DownloadEngineException(
                                DownloadErrorCode.FILE_IO_ERROR,
                                "Could not clean previous partial file before restart — tap Retry",
                            )
                        }

                        if (restartCount >= MAX_AUTO_RESTARTS) {
                            throw DownloadEngineException(
                                DownloadErrorCode.RANGE_UNSATISFIABLE,
                                "File changed on server during download — tap Retry to restart cleanly",
                            )
                        }

                        currentCoroutineContext().ensureActive()

                        restartCount++
                        metrics.resetForRestart()
                        val nextGen = nextGenerationId()
                        activeGenerationId.set(nextGen)
                        onGenerationChanged(nextGen)
                        item = cleared
                        continue
                    }
                }
            }
        } catch (ce: CancellationException) {
            metrics.markRunningStop()
            throw ce
        } catch (e: DownloadEngineException) {
            metrics.markRunningStop()
            val failed = item.copy(
                status = DownloadStatus.FAILED,
                errorCode = e.code,
                errorMessage = e.message,
                updatedAtMs = System.currentTimeMillis(),
            )
            onStateChanged(failed, activeGenerationId.get())
            return failed
        } catch (t: Throwable) {
            metrics.markRunningStop()
            val (code, msg) = classifyThrowable(t)
            val failed = item.copy(
                status = DownloadStatus.FAILED,
                errorCode = code,
                errorMessage = msg,
                updatedAtMs = System.currentTimeMillis(),
            )
            onStateChanged(failed, activeGenerationId.get())
            return failed
        } finally {
            concurrencyBudget.unregisterDownload(initialItem.id)
        }
    }

    private fun buildClearedItem(source: DownloadItem): DownloadItem = source.copy(
        finalUrl = source.url,
        totalBytes = -1L,
        downloadedBytes = 0L,
        supportsRange = false,
        strongValidator = null,
        segments = emptyList(),
        status = DownloadStatus.PROBING,
        errorCode = null,
        errorMessage = null,
        updatedAtMs = System.currentTimeMillis(),
    )

    private sealed class TransferOutcome {
        data class Completed(val item: DownloadItem) : TransferOutcome()
        data class RestartRequested(
            val trigger: RestartTrigger,
            val workFile: File,
            val lastItem: DownloadItem,
        ) : TransferOutcome()
    }

    private fun safelyDeleteOrRenameStaleFile(workFile: File, generationId: Long): Boolean {
        deleteWorkFileHook?.let { return it(workFile, generationId) }
        if (!workFile.exists()) return true
        if (runCatching { workFile.delete() }.getOrDefault(false)) return true
        val parent = workFile.parentFile ?: return false
        val stale = File(parent, "${workFile.name}.stale.$generationId")
        val renamed = runCatching { workFile.renameTo(stale) }.getOrDefault(false)
        if (renamed) {
            runCatching { stale.delete() }
            return true
        }
        return false
    }

    private suspend fun executeResumedOrFallback(
        context: Context?,
        initialItem: DownloadItem,
        stagingDir: File,
        generationId: Long,
        activeGenerationId: AtomicLong,
        metrics: DownloadMetrics,
        speedLimiter: SpeedLimiter,
        onStateChanged: suspend (DownloadItem, Long) -> Unit,
        onPublishCheckpointSync: (DownloadItem, Long) -> Result<Unit>,
        onProgress: (DownloadProgressSnapshot, Long) -> Unit,
    ): TransferOutcome {
        val probe = probe(initialItem.url, initialItem.requestHeaders)
        val resolvedName = DownloadFilenameResolver.resolve(
            url = probe.finalUrl,
            contentDisposition = probe.contentDisposition,
            mimeType = probe.mimeType ?: initialItem.mimeType,
            userProvidedName = initialItem.fileName.takeIf { it.isNotBlank() && it != "download.bin" },
        )
        val workFile = resolveWorkFile(initialItem, resolvedName, stagingDir)
        workFile.parentFile?.mkdirs()

        val validatorMatches = initialItem.strongValidator != null &&
            probe.strongValidator != null &&
            initialItem.strongValidator == probe.strongValidator &&
            initialItem.totalBytes > 0L &&
            initialItem.totalBytes == probe.totalBytes &&
            probe.supportsRange

        val canResume = validatorMatches &&
            initialItem.segments.isNotEmpty() &&
            workFile.isFile &&
            workFile.length() >= (initialItem.segments.maxOfOrNull { it.committedOffset } ?: 0L)

        if (!canResume) {
            if (workFile.exists()) runCatching { workFile.delete() }
            val reset = initialItem.copy(
                finalUrl = probe.finalUrl,
                fileName = resolvedName,
                mimeType = probe.mimeType ?: initialItem.mimeType,
                totalBytes = probe.totalBytes,
                supportsRange = probe.supportsRange,
                strongValidator = probe.strongValidator,
                segments = emptyList(),
                downloadedBytes = 0L,
            )
            return executeLiveStreamStart(
                context = context,
                initialItem = reset,
                stagingDir = stagingDir,
                generationId = generationId,
                activeGenerationId = activeGenerationId,
                metrics = metrics,
                speedLimiter = speedLimiter,
                onStateChanged = onStateChanged,
                onPublishCheckpointSync = onPublishCheckpointSync,
                onProgress = onProgress,
            )
        }

        checkFreeSpace(workFile, probe.totalBytes - initialItem.segments.sumOf { it.downloadedBytes })
        val running = initialItem.copy(
            finalUrl = probe.finalUrl,
            fileName = resolvedName,
            mimeType = probe.mimeType ?: initialItem.mimeType,
            totalBytes = probe.totalBytes,
            supportsRange = probe.supportsRange,
            strongValidator = probe.strongValidator,
            stagingPath = if (initialItem.isSafDestination) workFile.absolutePath else null,
            status = DownloadStatus.RUNNING,
            updatedAtMs = System.currentTimeMillis(),
        )
        onStateChanged(running, generationId)

        return runMultiWorkerTransfer(
            context = context,
            initialItem = running,
            workFile = workFile,
            initialSegments = running.segments,
            preAllocated = true,
            liveResponse0 = null,
            liveResponse0MaxEnd = Long.MAX_VALUE,
            observedTtfbMs = 400L,
            generationId = generationId,
            activeGenerationId = activeGenerationId,
            metrics = metrics,
            speedLimiter = speedLimiter,
            onStateChanged = onStateChanged,
            onPublishCheckpointSync = onPublishCheckpointSync,
            onProgress = onProgress,
        )
    }

    private suspend fun executeLiveStreamStart(
        context: Context?,
        initialItem: DownloadItem,
        stagingDir: File,
        generationId: Long,
        activeGenerationId: AtomicLong,
        metrics: DownloadMetrics,
        speedLimiter: SpeedLimiter,
        onStateChanged: suspend (DownloadItem, Long) -> Unit,
        onPublishCheckpointSync: (DownloadItem, Long) -> Result<Unit>,
        onProgress: (DownloadProgressSnapshot, Long) -> Unit,
    ): TransferOutcome {
        val t0 = System.nanoTime()
        val (finalUrl, response) = executeWithSafeRedirects(
            initialUrl = initialItem.url,
            headers = initialItem.requestHeaders,
            rangeHeader = "bytes=0-",
            forceIdentityEncoding = true,
            forSegmented = false,
        )
        val ttfbMs = ((System.nanoTime() - t0) / 1_000_000L).coerceIn(1L, 30_000L)
        metrics.ttfbMs.set(ttfbMs)
        metrics.recordProtocol(response.protocol.toString())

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
        val identityOk = isIdentityEncoding(response.header("Content-Encoding"))
        val rawRange206 = response.code == 206
        val parsedCr = if (rawRange206) parseContentRange(response.header("Content-Range")) else null

        // Unknown '*' total length parses as -1L (valid, not malformed) and cleanly disables segmentation
        val totalBytes = if (rawRange206) {
            parsedCr?.third?.takeIf { it > 0L } ?: -1L
        } else {
            response.header("Content-Length")?.toLongOrNull() ?: response.body?.contentLength() ?: -1L
        }
        val liveMaxEnd = if (rawRange206 && parsedCr != null && parsedCr.first == 0L) {
            parsedCr.second
        } else {
            Long.MAX_VALUE
        }

        // Conservative consistency policy: parallel segmentation requires 206 + positive total + strong validator + identity encoding
        val canSegment = rawRange206 && totalBytes > 0L && validator != null && identityOk

        val resolvedName = DownloadFilenameResolver.resolve(
            url = finalUrl,
            contentDisposition = disp,
            mimeType = mime ?: initialItem.mimeType,
            userProvidedName = initialItem.fileName.takeIf { it.isNotBlank() && it != "download.bin" },
        )
        val workFile = resolveWorkFile(initialItem, resolvedName, stagingDir)
        workFile.parentFile?.mkdirs()
        if (workFile.exists()) runCatching { workFile.delete() }
        checkFreeSpace(workFile, totalBytes)

        val seg0End = if (totalBytes > 0L) totalBytes - 1L else -1L
        val seg0 = SegmentState(id = 0, start = 0L, end = seg0End, committedOffset = 0L)

        val runningItem = initialItem.copy(
            finalUrl = finalUrl,
            fileName = resolvedName,
            mimeType = mime ?: initialItem.mimeType,
            totalBytes = totalBytes,
            supportsRange = canSegment,
            strongValidator = validator,
            stagingPath = if (initialItem.isSafDestination) workFile.absolutePath else null,
            segments = listOf(seg0),
            downloadedBytes = 0L,
            status = DownloadStatus.RUNNING,
            updatedAtMs = System.currentTimeMillis(),
        )
        onStateChanged(runningItem, generationId)

        return runMultiWorkerTransfer(
            context = context,
            initialItem = runningItem,
            workFile = workFile,
            initialSegments = listOf(seg0),
            preAllocated = false,
            liveResponse0 = response,
            liveResponse0MaxEnd = liveMaxEnd,
            observedTtfbMs = ttfbMs,
            generationId = generationId,
            activeGenerationId = activeGenerationId,
            metrics = metrics,
            speedLimiter = speedLimiter,
            onStateChanged = onStateChanged,
            onPublishCheckpointSync = onPublishCheckpointSync,
            onProgress = onProgress,
        )
    }

    private suspend fun runMultiWorkerTransfer(
        context: Context?,
        initialItem: DownloadItem,
        workFile: File,
        initialSegments: List<SegmentState>,
        preAllocated: Boolean,
        liveResponse0: Response?,
        liveResponse0MaxEnd: Long,
        observedTtfbMs: Long,
        generationId: Long,
        activeGenerationId: AtomicLong,
        metrics: DownloadMetrics,
        speedLimiter: SpeedLimiter,
        onStateChanged: suspend (DownloadItem, Long) -> Unit,
        onPublishCheckpointSync: (DownloadItem, Long) -> Result<Unit>,
        onProgress: (DownloadProgressSnapshot, Long) -> Unit,
    ): TransferOutcome {
        var item = initialItem
        // Retain setLength() + force(true) pre-allocation for crash-safe inode/size metadata durability
        if (!preAllocated && item.totalBytes > 0L) {
            val preT0 = System.nanoTime()
            runCatching {
                RandomAccessFile(workFile, "rw").use { preRaf ->
                    preRaf.setLength(item.totalBytes)
                    preRaf.channel.force(true)
                }
            }
            metrics.preAllocDurationMs.set(((System.nanoTime() - preT0) / 1_000_000L).coerceAtLeast(0L))
        }

        val sink = sinkFactory(workFile)
        val lifecycleRef = AtomicReference(CoordinatorLifecycle.OPEN)
        val hooks = callGateHookFactory?.invoke(generationId)
        val callGate = CallRegistrationGate(
            lifecycleRef = lifecycleRef,
            onBeforeCallRegister = hooks?.first,
            onAfterCallRegister = hooks?.second,
            onAfterCallUnregister = hooks?.third,
        )
        val coordinator = DownloadCheckpointCoordinator(sink, initialSegments, lifecycleRef)
        val transferScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val genCtx = TransferGenerationContext(
            generationId = generationId,
            coordinator = coordinator,
            callGate = callGate,
            transferScope = transferScope,
        )
        onGenerationStartedForTest?.invoke(genCtx)

        val isGenActive = { activeGenerationId.get() == generationId }
        val firstError = AtomicReference<Throwable?>(null)
        val activeWorkers = AtomicInteger(0)

        val currentNet = networkKindProvider()
        val learned = hostProfiles.get(item.finalUrl, currentNet)
        val startupCostSec = ((learned?.observedTtfbMs ?: observedTtfbMs).toDouble() / 1000.0).coerceIn(0.05, 5.0)
        val initialWorkers = initialWorkersOverride?.coerceIn(1, AUTO_SAFETY_CEILING)
            ?: learned?.optimalWorkers?.coerceIn(1, AUTO_SAFETY_CEILING)
            ?: initialAutoWorkerCount(item.totalBytes, item.supportsRange, minSegmentedSizeBytesOverride)

        val controller = AdaptiveConcurrencyController(
            initialTargetWorkers = if (item.supportsRange) initialWorkers else 1,
            maxWorkers = AUTO_SAFETY_CEILING,
        )
        controller.initializeBaselineBytes(coordinator.totalWrittenBytes.get())
        metrics.targetWorkerCount.set(controller.targetWorkers)

        val publishSnapshot: (List<SegmentState>) -> Result<Unit> = { snap ->
            if (!isGenActive() || lifecycleRef.get() != CoordinatorLifecycle.OPEN) {
                Result.failure(GenerationClosedException())
            } else {
                val updated = item.copy(
                    segments = snap,
                    downloadedBytes = snap.sumOf { it.downloadedBytes },
                    updatedAtMs = System.currentTimeMillis(),
                )
                onPublishCheckpointSync(updated, generationId).also { res ->
                    if (res.isSuccess) item = updated
                }
            }
        }

        val jobs = mutableListOf<Job>()
        val queueLock = Any()
        val pendingSegments = ArrayDeque<SegmentState>()

        var lastProgressNs = System.nanoTime()
        var lastProgressBytes = coordinator.totalWrittenBytes.get()
        var emaSpeed = 0.0
        var lastCheckpointMs = System.currentTimeMillis()
        var lastCheckpointBytes = coordinator.totalWrittenBytes.get()

        metrics.markRunningStart()
        try {
            val desiredInitial = if (item.supportsRange) controller.targetWorkers else 1
            val initialPermits = mutableListOf<SlotPermit>()
            val firstPermit = concurrencyBudget.acquireOne(item.id)
            genCtx.ownedPermits.add(firstPermit)
            initialPermits.add(firstPermit)
            if (desiredInitial > 1) {
                val extra = concurrencyBudget.tryAcquire(item.id, desiredInitial - 1)
                genCtx.ownedPermits.addAll(extra)
                initialPermits.addAll(extra)
            }

            if (liveResponse0 != null) {
                if (item.supportsRange && initialPermits.size > 1) {
                    val carved = coordinator.carveFromLiveStream(initialPermits.size - 1, minSplitBytesOverride)
                    synchronized(queueLock) { pendingSegments.addAll(carved) }
                }
                val permit0 = initialPermits[0]
                val worker0Id = workerSequence.incrementAndGet()
                val job0 = transferScope.launch {
                    activeWorkers.incrementAndGet()
                    metrics.onWorkerStarted(worker0Id)
                    try {
                        consumeLiveResponse0(liveResponse0, liveResponse0MaxEnd, coordinator, speedLimiter, metrics, worker0Id)
                        if (isActive &&
                            firstError.get() == null &&
                            lifecycleRef.get() == CoordinatorLifecycle.OPEN &&
                            item.supportsRange &&
                            coordinator.nextFreeOffsetFor(0) != null
                        ) {
                            val remSeg0 = SegmentState(0, 0L, coordinator.currentEndFor(0), coordinator.nextFreeOffsetFor(0) ?: 0L)
                            downloadSegmentWithRetry(
                                item = item,
                                initialSegment = remSeg0,
                                genCtx = genCtx,
                                isGenActive = isGenActive,
                                speedLimiter = speedLimiter,
                                metrics = metrics,
                                workerId = worker0Id,
                                controller = controller,
                                activeWorkers = activeWorkers,
                                isProbeWorker = false,
                            )
                        }
                        while (isActive &&
                            firstError.get() == null &&
                            lifecycleRef.get() == CoordinatorLifecycle.OPEN &&
                            item.supportsRange
                        ) {
                            if (activeWorkers.get() > controller.targetWorkers ||
                                concurrencyBudget.shouldShedSurplus(item.id)
                            ) {
                                break
                            }
                            val nextSeg = synchronized(queueLock) {
                                if (pendingSegments.isNotEmpty()) pendingSegments.removeFirst() else null
                            } ?: coordinator.tryStealSegmentEct(minSplitBytesOverride, startupCostSec) ?: break
                            downloadSegmentWithRetry(
                                item = item,
                                initialSegment = nextSeg,
                                genCtx = genCtx,
                                isGenActive = isGenActive,
                                speedLimiter = speedLimiter,
                                metrics = metrics,
                                workerId = worker0Id,
                                controller = controller,
                                activeWorkers = activeWorkers,
                                isProbeWorker = false,
                            )
                        }
                    } catch (_: GenerationClosedException) {
                        // Clean exit on RESTART_REQUIRED / generation close
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        firstError.compareAndSet(null, t)
                    } finally {
                        permit0.release()
                        activeWorkers.decrementAndGet()
                        metrics.onWorkerStopped(worker0Id)
                    }
                }
                jobs.add(job0)

                val extraSlots = minOf(initialPermits.size - 1, synchronized(queueLock) { pendingSegments.size })
                for (idx in 1..extraSlots) {
                    jobs.add(
                        launchSegmentWorker(
                            genCtx = genCtx,
                            isGenActive = isGenActive,
                            item = item,
                            pendingSegments = pendingSegments,
                            queueLock = queueLock,
                            permit = initialPermits[idx],
                            speedLimiter = speedLimiter,
                            metrics = metrics,
                            controller = controller,
                            activeWorkers = activeWorkers,
                            firstError = firstError,
                            startupCostSec = startupCostSec,
                            isProbeWorker = false,
                        ),
                    )
                }
                for (idx in (extraSlots + 1) until initialPermits.size) {
                    initialPermits[idx].release()
                }
            } else {
                synchronized(queueLock) {
                    pendingSegments.addAll(initialSegments.filter { !it.isComplete })
                }
                val workerCount = minOf(initialPermits.size, maxOf(1, synchronized(queueLock) { pendingSegments.size }))
                for (idx in 0 until workerCount) {
                    jobs.add(
                        launchSegmentWorker(
                            genCtx = genCtx,
                            isGenActive = isGenActive,
                            item = item,
                            pendingSegments = pendingSegments,
                            queueLock = queueLock,
                            permit = initialPermits[idx],
                            speedLimiter = speedLimiter,
                            metrics = metrics,
                            controller = controller,
                            activeWorkers = activeWorkers,
                            firstError = firstError,
                            startupCostSec = startupCostSec,
                            isProbeWorker = false,
                        ),
                    )
                }
                for (idx in workerCount until initialPermits.size) {
                    initialPermits[idx].release()
                }
            }

            while (jobs.any { it.isActive } && !genCtx.restartSignal.isCompleted) {
                withTimeoutOrNull(150L) { genCtx.restartSignal.await() }
                if (genCtx.restartSignal.isCompleted) break

                firstError.get()?.let { err ->
                    genCtx.closeGateAndCancelCalls()
                    jobs.forEach { it.cancel() }
                    throw err
                }

                val nowNs = System.nanoTime()
                val written = coordinator.totalWrittenBytes.get()
                val dtNs = (nowNs - lastProgressNs).coerceAtLeast(1L)
                val inst = ((written - lastProgressBytes).toDouble() * 1_000_000_000.0) / dtNs.toDouble()
                emaSpeed = if (emaSpeed == 0.0) inst else (0.3 * inst + 0.7 * emaSpeed)
                lastProgressNs = nowNs
                lastProgressBytes = written

                val eta = if (item.totalBytes > 0L && emaSpeed > 1.0) {
                    ((item.totalBytes - written).coerceAtLeast(0L) / emaSpeed).toLong()
                } else null
                if (isGenActive()) {
                    onProgress(
                        DownloadProgressSnapshot(item.id, written, item.totalBytes, emaSpeed.toLong(), eta, activeWorkers.get()),
                        generationId,
                    )
                }

                if (item.supportsRange && lifecycleRef.get() == CoordinatorLifecycle.OPEN) {
                    val action = controller.onSampleTick(
                        totalWrittenBytes = written,
                        activeWorkers = activeWorkers.get(),
                        etaSeconds = eta,
                        onPeakWindowSample = { metrics.recordPeakWindowBps(it) },
                    )
                    metrics.targetWorkerCount.set(controller.targetWorkers)
                    metrics.probeAbortedCount.set(controller.probeAbortedCount.toLong())

                    val toSpawn = when (action) {
                        ConcurrencyAction.RAMP_UP_TWO -> 2
                        ConcurrencyAction.PROBE_UP_ONE -> 1
                        ConcurrencyAction.HOLD, ConcurrencyAction.SCALE_DOWN_TWO -> 0
                    }
                    if (toSpawn > 0) {
                        val granted = concurrencyBudget.tryAcquire(item.id, toSpawn)
                        genCtx.ownedPermits.addAll(granted)
                        for (p in granted) {
                            val stolen = coordinator.tryStealSegmentEct(minSplitBytesOverride, startupCostSec)
                            if (stolen != null) {
                                synchronized(queueLock) { pendingSegments.addLast(stolen) }
                                jobs.add(
                                    launchSegmentWorker(
                                        genCtx = genCtx,
                                        isGenActive = isGenActive,
                                        item = item,
                                        pendingSegments = pendingSegments,
                                        queueLock = queueLock,
                                        permit = p,
                                        speedLimiter = speedLimiter,
                                        metrics = metrics,
                                        controller = controller,
                                        activeWorkers = activeWorkers,
                                        firstError = firstError,
                                        startupCostSec = startupCostSec,
                                        isProbeWorker = true,
                                    ),
                                )
                            } else {
                                p.release()
                            }
                        }
                    }
                }

                val nowMs = System.currentTimeMillis()
                val deltaBytes = written - lastCheckpointBytes
                val deltaMs = nowMs - lastCheckpointMs
                if (deltaBytes >= CHECKPOINT_MAX_BYTES || (deltaMs >= CHECKPOINT_INTERVAL_MS && deltaBytes >= CHECKPOINT_MIN_BYTES)) {
                    coordinator.checkpoint(isGenerationActive = isGenActive, metrics = metrics, publishFn = publishSnapshot)
                    lastCheckpointMs = nowMs
                    lastCheckpointBytes = written
                }
            }

            val trigger = genCtx.restartTrigger.get()
            if (trigger != null || lifecycleRef.get() == CoordinatorLifecycle.RESTART_REQUIRED) {
                teardownGenerationForRestart(genCtx, liveResponse0, jobs)
                metrics.markRunningStop()
                return TransferOutcome.RestartRequested(
                    trigger = trigger ?: RestartTrigger.ValidatorMismatch("Restart required"),
                    workFile = workFile,
                    lastItem = item,
                )
            }

            jobs.forEach { it.join() }
            genCtx.sweepReleaseAllPermits()

            val lateTrigger = genCtx.restartTrigger.get()
            if (lateTrigger != null || lifecycleRef.get() == CoordinatorLifecycle.RESTART_REQUIRED) {
                teardownGenerationForRestart(genCtx, liveResponse0, jobs)
                metrics.markRunningStop()
                return TransferOutcome.RestartRequested(
                    trigger = lateTrigger ?: RestartTrigger.ValidatorMismatch("Restart required"),
                    workFile = workFile,
                    lastItem = item,
                )
            }

            firstError.get()?.let { throw it }

            val finalSegments = coordinator.closeSafely(flushBeforeClose = true, publishFinalFn = publishSnapshot)
            val finalWritten = coordinator.totalWrittenBytes.get()
            metrics.markRunningStop()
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

            val snap = metrics.snapshot(concurrencyBudget.usedSlots, concurrencyBudget.maxGlobalSlots)
            if (controller.sawServerThrottle) {
                hostProfiles.recordThrottle(item.finalUrl, currentNet, controller.targetWorkers)
            } else if (controller.hasCompleteProbeData()) {
                hostProfiles.recordSuccess(
                    url = item.finalUrl,
                    currentNetwork = currentNet,
                    workersUsed = controller.targetWorkers,
                    ttfbMs = observedTtfbMs,
                    totalBytes = item.totalBytes,
                    activeElapsedMs = snap.activeElapsedMs,
                    completedWindows = controller.completedWindows,
                    sustainedBps = snap.sustainedBps,
                    protocol = snap.negotiatedProtocol,
                )
            }

            val completed = finalizeDownload(context, item, workFile, generationId, onStateChanged)
            return TransferOutcome.Completed(completed)
        } catch (ce: CancellationException) {
            withContext(NonCancellable) {
                genCtx.closeGateAndCancelCalls()
                runCatching { liveResponse0?.close() }
                transferScope.coroutineContext[Job]?.cancelAndJoin()
                jobs.forEach { runCatching { it.join() } }
                genCtx.sweepReleaseAllPermits()
                val isRestarting = lifecycleRef.get() == CoordinatorLifecycle.RESTART_REQUIRED ||
                    genCtx.restartTrigger.get() != null
                coordinator.closeSafely(
                    flushBeforeClose = !isRestarting,
                    publishFinalFn = if (isRestarting) null else publishSnapshot,
                )
                if (isRestarting) {
                    val cleared = buildClearedItem(item)
                    onPublishCheckpointSync(cleared, generationId)
                    safelyDeleteOrRenameStaleFile(workFile, generationId)
                }
            }
            metrics.markRunningStop()
            throw ce
        } catch (t: Throwable) {
            withContext(NonCancellable) {
                genCtx.closeGateAndCancelCalls()
                runCatching { liveResponse0?.close() }
                transferScope.coroutineContext[Job]?.cancelAndJoin()
                jobs.forEach { runCatching { it.join() } }
                genCtx.sweepReleaseAllPermits()
                val isRestarting = lifecycleRef.get() == CoordinatorLifecycle.RESTART_REQUIRED ||
                    genCtx.restartTrigger.get() != null
                val committed = coordinator.closeSafely(
                    flushBeforeClose = !isRestarting,
                    publishFinalFn = if (isRestarting) null else publishSnapshot,
                )
                if (isRestarting) {
                    val cleared = buildClearedItem(item)
                    onPublishCheckpointSync(cleared, generationId)
                    safelyDeleteOrRenameStaleFile(workFile, generationId)
                } else {
                    item = item.copy(
                        segments = committed,
                        downloadedBytes = committed.sumOf { it.downloadedBytes },
                        updatedAtMs = System.currentTimeMillis(),
                    )
                }
            }
            metrics.markRunningStop()
            throw t
        }
    }

    private suspend fun teardownGenerationForRestart(
        genCtx: TransferGenerationContext,
        liveResponse0: Response?,
        jobs: List<Job>,
    ) = withContext(NonCancellable) {
        genCtx.closeGateAndCancelCalls()
        runCatching { liveResponse0?.close() }
        genCtx.transferScope.coroutineContext[Job]?.cancelAndJoin()
        jobs.forEach { runCatching { it.join() } }
        genCtx.sweepReleaseAllPermits()
        genCtx.coordinator.closeSafely(flushBeforeClose = false, publishFinalFn = null)
    }

    private fun launchSegmentWorker(
        genCtx: TransferGenerationContext,
        isGenActive: () -> Boolean,
        item: DownloadItem,
        pendingSegments: ArrayDeque<SegmentState>,
        queueLock: Any,
        permit: SlotPermit,
        speedLimiter: SpeedLimiter,
        metrics: DownloadMetrics,
        controller: AdaptiveConcurrencyController,
        activeWorkers: AtomicInteger,
        firstError: AtomicReference<Throwable?>,
        startupCostSec: Double,
        isProbeWorker: Boolean,
    ): Job {
        val workerId = workerSequence.incrementAndGet()
        return genCtx.transferScope.launch {
            activeWorkers.incrementAndGet()
            metrics.onWorkerStarted(workerId)
            var probeMarked = !isProbeWorker
            try {
                while (isActive &&
                    firstError.get() == null &&
                    genCtx.coordinator.lifecycle == CoordinatorLifecycle.OPEN &&
                    isGenActive()
                ) {
                    val seg = synchronized(queueLock) {
                        if (pendingSegments.isNotEmpty()) pendingSegments.removeFirst() else null
                    } ?: run {
                        if (activeWorkers.get() > controller.targetWorkers ||
                            concurrencyBudget.shouldShedSurplus(item.id)
                        ) {
                            return@launch
                        }
                        genCtx.coordinator.tryStealSegmentEct(minSplitBytesOverride, startupCostSec) ?: return@launch
                    }

                    downloadSegmentWithRetry(
                        item = item,
                        initialSegment = seg,
                        genCtx = genCtx,
                        isGenActive = isGenActive,
                        speedLimiter = speedLimiter,
                        metrics = metrics,
                        workerId = workerId,
                        controller = controller,
                        activeWorkers = activeWorkers,
                        isProbeWorker = !probeMarked,
                        onMarkedProductive = { probeMarked = true },
                    )

                    if (activeWorkers.get() > controller.targetWorkers ||
                        concurrencyBudget.shouldShedSurplus(item.id)
                    ) {
                        break
                    }
                }
            } catch (_: GenerationClosedException) {
                // Clean exit on RESTART_REQUIRED / gate closed
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                firstError.compareAndSet(null, t)
            } finally {
                permit.release()
                activeWorkers.decrementAndGet()
                metrics.onWorkerStopped(workerId)
            }
        }
    }

    /**
     * Reserve-first 256 KB read-batching loop with monotonic 100 ms soft deadline,
     * bounded `n == 0` no-progress cutoff, narrowly scoped `NonCancellable` flush,
     * primary `CancellationException` / read `IOException` preservation (with `addSuppressed`),
     * and immediate stream invalidation on partial write failure.
     */
    internal suspend fun drainStreamBatched(
        input: InputStream,
        segmentId: Int,
        startOffset: Long,
        streamMaxInclusiveEnd: Long,
        coordinator: DownloadCheckpointCoordinator,
        speedLimiter: SpeedLimiter,
        metrics: DownloadMetrics,
        workerId: Int,
        onBatchWritten: ((Long) -> Unit)? = null,
    ) {
        val buf = ByteArray(BUFFER_BYTES)
        var pos = startOffset
        var sampleStartMs = System.currentTimeMillis()
        var sampleBytes = 0L

        while (true) {
            currentCoroutineContext().ensureActive()
            if (coordinator.lifecycle != CoordinatorLifecycle.OPEN) break

            val res = coordinator.reserveExactRange(
                segmentId = segmentId,
                offset = pos,
                requestedLen = buf.size.toLong(),
                maxInclusiveEnd = streamMaxInclusiveEnd,
            ) ?: break

            val targetLen = res.length.toInt()
            var filled = 0
            var batchStartNs = 0L
            var eof = false
            var consecutiveZeroReads = 0
            var zeroReadStartNs = 0L
            var primaryError: Throwable? = null

            try {
                while (filled < targetLen) {
                    currentCoroutineContext().ensureActive()
                    if (coordinator.lifecycle != CoordinatorLifecycle.OPEN) break

                    val n = input.read(buf, filled, targetLen - filled)
                    metrics.recordRead(n)
                    if (n == -1) {
                        eof = true
                        break
                    }
                    if (n == 0) {
                        val nowNs = System.nanoTime()
                        if (consecutiveZeroReads == 0) zeroReadStartNs = nowNs
                        consecutiveZeroReads++
                        if (consecutiveZeroReads >= ZERO_READ_MAX_CONSECUTIVE ||
                            (nowNs - zeroReadStartNs) >= ZERO_READ_STALL_NS
                        ) {
                            throw IOException("Zero-byte read stall after $consecutiveZeroReads empty reads")
                        }
                        if (consecutiveZeroReads <= 2) yield() else delay(10L)
                        if (filled > 0 && (System.nanoTime() - batchStartNs) >= BATCH_SOFT_DEADLINE_NS) {
                            break
                        }
                        continue
                    }

                    consecutiveZeroReads = 0
                    if (filled == 0) batchStartNs = System.nanoTime()
                    filled += n

                    if ((System.nanoTime() - batchStartNs) >= BATCH_SOFT_DEADLINE_NS) {
                        break
                    }
                }
            } catch (t: Throwable) {
                primaryError = t
            }

            // Narrowly scoped NonCancellable final flush & ownership reconciliation
            val waitNs = if (batchStartNs > 0L) (System.nanoTime() - batchStartNs).coerceAtLeast(0L) else 0L
            var written = 0
            var flushError: Throwable? = null
            withContext(NonCancellable) {
                try {
                    written = coordinator.writeReservedBatch(
                        segmentId = segmentId,
                        reservation = res,
                        data = buf,
                        validBytes = filled,
                        metrics = metrics,
                        workerId = workerId,
                        batchWaitNs = waitNs,
                    )
                } catch (fe: Throwable) {
                    metrics.flushFailureCount.incrementAndGet()
                    flushError = fe
                }
            }

            val pe = primaryError
            val fe = flushError
            if (pe != null) {
                if (fe != null) pe.addSuppressed(fe)
                throw pe
            }
            if (fe != null) {
                throw fe
            }

            if (written > 0) {
                pos += written
                sampleBytes += written
                onBatchWritten?.invoke(written.toLong())
                val now = System.currentTimeMillis()
                if (now - sampleStartMs >= 500L) {
                    coordinator.updateSegmentSpeed(
                        segmentId,
                        (sampleBytes * 1000.0) / (now - sampleStartMs).coerceAtLeast(1L),
                    )
                    sampleStartMs = now
                    sampleBytes = 0L
                }
                speedLimiter.acquire(written)
            }

            if (eof || written < filled) break
        }
    }

    private suspend fun consumeLiveResponse0(
        response: Response,
        streamMaxInclusiveEnd: Long,
        coordinator: DownloadCheckpointCoordinator,
        speedLimiter: SpeedLimiter,
        metrics: DownloadMetrics,
        workerId: Int,
    ) {
        response.use { r ->
            val input = r.body?.byteStream()
                ?: throw DownloadEngineException(DownloadErrorCode.NETWORK_ERROR, "Empty response from server")
            drainStreamBatched(
                input = input,
                segmentId = 0,
                startOffset = 0L,
                streamMaxInclusiveEnd = streamMaxInclusiveEnd,
                coordinator = coordinator,
                speedLimiter = speedLimiter,
                metrics = metrics,
                workerId = workerId,
            )
        }
    }

    private suspend fun downloadSegmentWithRetry(
        item: DownloadItem,
        initialSegment: SegmentState,
        genCtx: TransferGenerationContext,
        isGenActive: () -> Boolean,
        speedLimiter: SpeedLimiter,
        metrics: DownloadMetrics,
        workerId: Int,
        controller: AdaptiveConcurrencyController,
        activeWorkers: AtomicInteger,
        isProbeWorker: Boolean,
        onMarkedProductive: (() -> Unit)? = null,
    ) {
        val coordinator = genCtx.coordinator
        var attempt = 0
        var workerWrittenForProbe = 0L
        var markedProductive = !isProbeWorker

        while (true) {
            currentCoroutineContext().ensureActive()
            if (coordinator.lifecycle != CoordinatorLifecycle.OPEN || !isGenActive()) {
                throw GenerationClosedException()
            }
            val currentPos = coordinator.nextFreeOffsetFor(initialSegment.id) ?: return
            val currentEnd = coordinator.currentEndFor(initialSegment.id)
            if (currentPos > currentEnd) return

            try {
                val (_, response) = executeWithSafeRedirects(
                    initialUrl = item.finalUrl,
                    headers = item.requestHeaders,
                    rangeHeader = "bytes=$currentPos-$currentEnd",
                    ifRangeHeader = item.strongValidator,
                    forceIdentityEncoding = true,
                    callGate = genCtx.callGate,
                    lifecycleRef = coordinator.lifecycleRef,
                    forSegmented = true,
                )
                response.use { r ->
                    metrics.recordProtocol(r.protocol.toString())
                    when (r.code) {
                        206 -> {
                            if (!isIdentityEncoding(r.header("Content-Encoding"))) {
                                throw DownloadEngineException(
                                    DownloadErrorCode.RANGE_UNSATISFIABLE,
                                    "Server returned compressed encoding on segmented range",
                                )
                            }

                            val mismatch = checkSubsequentValidatorConsistency(
                                expectedValidator = item.strongValidator,
                                responseEtag = r.header("ETag"),
                                responseLastModified = r.header("Last-Modified"),
                            )
                            if (mismatch != null) {
                                genCtx.requestRestart(mismatch)
                                throw GenerationClosedException()
                            }

                            val rangeCheck = validateRangeResponse(
                                contentRangeHeader = r.header("Content-Range"),
                                contentLengthHeader = r.header("Content-Length"),
                                bodyContentLength = r.body?.contentLength() ?: -1L,
                                requestedStart = currentPos,
                                requestedEnd = currentEnd,
                                expectedTotalBytes = item.totalBytes,
                            )
                            if (rangeCheck.isFailure) {
                                val err = rangeCheck.exceptionOrNull()
                                if (err is TotalLengthChangedSignal) {
                                    genCtx.requestRestart(
                                        RestartTrigger.TotalLengthMismatch("Total length changed from ${err.expected} to ${err.actual}"),
                                    )
                                    throw GenerationClosedException()
                                }
                                throw err ?: DownloadEngineException(DownloadErrorCode.RANGE_UNSATISFIABLE, "Invalid Content-Range")
                            }
                            val (returnedEndInclusive, _) = rangeCheck.getOrThrow()

                            val input = r.body?.byteStream()
                                ?: throw DownloadEngineException(DownloadErrorCode.NETWORK_ERROR, "Empty response body")

                            drainStreamBatched(
                                input = input,
                                segmentId = initialSegment.id,
                                startOffset = currentPos,
                                streamMaxInclusiveEnd = returnedEndInclusive,
                                coordinator = coordinator,
                                speedLimiter = speedLimiter,
                                metrics = metrics,
                                workerId = workerId,
                                onBatchWritten = { bytes ->
                                    attempt = 0
                                    if (!markedProductive) {
                                        workerWrittenForProbe += bytes
                                        if (workerWrittenForProbe >= PROBE_PRODUCTIVE_MIN_BYTES) {
                                            markedProductive = true
                                            controller.onNewProbeWorkerProductive()
                                            onMarkedProductive?.invoke()
                                        }
                                    }
                                },
                            )

                            val nextOffset = coordinator.nextFreeOffsetFor(initialSegment.id) ?: return
                            if (nextOffset > coordinator.currentEndFor(initialSegment.id)) return
                            if (nextOffset == returnedEndInclusive + 1L) continue
                            throw IOException("Connection closed early on segment ${initialSegment.id}")
                        }
                        200 -> {
                            genCtx.requestRestart(
                                RestartTrigger.UnexpectedHttp200("Server returned HTTP 200 to segmented range request"),
                            )
                            throw GenerationClosedException()
                        }
                        416 -> {
                            val remoteTotal = parseUnsatisfiedRangeTotal(r.header("Content-Range"))
                            if (remoteTotal != null && remoteTotal == item.totalBytes && currentPos == remoteTotal) return
                            if (remoteTotal != null && item.totalBytes > 0L && remoteTotal != item.totalBytes) {
                                genCtx.requestRestart(
                                    RestartTrigger.TotalLengthMismatch("HTTP 416 total $remoteTotal mismatches ${item.totalBytes}"),
                                )
                                throw GenerationClosedException()
                            }
                            throw DownloadEngineException(DownloadErrorCode.RANGE_UNSATISFIABLE, "File size changed on server — tap Retry")
                        }
                        429 -> {
                            metrics.http429Count.incrementAndGet()
                            metrics.retryCount.incrementAndGet()
                            controller.onHttpThrottle(activeWorkers.get())
                            if (attempt >= MAX_RETRIES) throw mapHttpError(r.code)
                            attempt++
                            val retrySec = r.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 30L)
                            delay(retrySec?.times(1000L) ?: (retryBaseDelayMs shl (attempt - 1)).coerceAtMost(16_000L))
                        }
                        503 -> {
                            metrics.http503Count.incrementAndGet()
                            metrics.retryCount.incrementAndGet()
                            controller.onHttpThrottle(activeWorkers.get())
                            if (attempt >= MAX_RETRIES) throw mapHttpError(r.code)
                            attempt++
                            val retrySec = r.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, 30L)
                            delay(retrySec?.times(1000L) ?: (retryBaseDelayMs shl (attempt - 1)).coerceAtMost(16_000L))
                        }
                        else -> throw mapHttpError(r.code)
                    }
                }
            } catch (gce: GenerationClosedException) {
                throw gce
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: DownloadEngineException) {
                throw e
            } catch (io: IOException) {
                if (coordinator.lifecycle != CoordinatorLifecycle.OPEN || !isGenActive()) {
                    throw GenerationClosedException(io)
                }
                metrics.retryCount.incrementAndGet()
                metrics.failedRangeCount.incrementAndGet()
                if (io is SocketException || io is SocketTimeoutException) {
                    metrics.connectionResetCount.incrementAndGet()
                    controller.onConnectionReset()
                }
                if (attempt >= MAX_RETRIES) throw io
                attempt++
                delay((retryBaseDelayMs shl (attempt - 1)).coerceAtMost(16_000L))
            }
        }
    }

    private fun checkFreeSpace(workFile: File, neededBytes: Long) {
        if (neededBytes <= 0L) return
        val checkDir = workFile.parentFile ?: return
        val avail = availableBytesProvider(checkDir)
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
        context: Context?,
        currentItem: DownloadItem,
        workFile: File,
        generationId: Long,
        onStateChanged: suspend (DownloadItem, Long) -> Unit,
    ): DownloadItem {
        var item = currentItem.copy(status = DownloadStatus.FINALIZING, updatedAtMs = System.currentTimeMillis())
        onStateChanged(item, generationId)

        if (!item.isSafDestination || context == null) {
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
            onStateChanged(done, generationId)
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
        onStateChanged(item, generationId)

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
        onStateChanged(done, generationId)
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
