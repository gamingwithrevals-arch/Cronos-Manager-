package com.cronosmanager.app.download

import com.cronosmanager.app.util.formatBytes
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class WorkerThroughputSnapshot(
    val workerId: Int,
    val bytesWritten: Long,
    val throughputBps: Long,
)

data class DownloadMetricsSnapshot(
    val downloadId: String,
    val readCalls: Long,
    val readBytes: Long,
    val batchFlushCount: Long,
    val averageBatchSize: Long,
    val batchWaitNs: Long,
    val writeChunkCalls: Long,
    val diskWriteNs: Long,
    val checkpointCalls: Long,
    val checkpointNs: Long,
    val preAllocDurationMs: Long,
    val flushFailureCount: Long,
    val ttfbMs: Long,
    val negotiatedProtocol: String,
    val retryCount: Long,
    val failedRangeCount: Long,
    val connectionResetCount: Long,
    val http429Count: Long,
    val http503Count: Long,
    val probeAbortedCount: Long,
    val restartCount: Int,
    val activeWorkerCount: Int,
    val targetWorkerCount: Int,
    val peakWorkers: Int,
    val globalBudgetUsed: Int,
    val globalBudgetMax: Int,
    val activeElapsedMs: Long,
    val sustainedBps: Long,
    val peakBps: Long,
    val perWorker: List<WorkerThroughputSnapshot>,
) {
    fun compactSummary(): String = buildString {
        append(negotiatedProtocol.ifBlank { "http" })
        if (sustainedBps > 0L) append(" · avg ${formatBytes(sustainedBps)}/s")
        if (peakBps > 0L) append(" · peak ${formatBytes(peakBps)}/s")
        append(" · ${peakWorkers}w")
        if (ttfbMs > 0L) append(" · TTFB ${ttfbMs}ms")
        if (averageBatchSize > 0L) append(" · batch ${formatBytes(averageBatchSize)}")
        if (retryCount > 0L) append(" · ${retryCount} retries")
    }
}

/**
 * Low-overhead per-download telemetry tracker.
 * Hot-path counters use lock-free atomics (zero per-read object allocations).
 * Per-worker throughput tracks worker identity across multiple processed ranges.
 * Active elapsed time strictly excludes PAUSED, QUEUED, and FINALIZING intervals.
 */
class DownloadMetrics(
    val downloadId: String,
    private val nanoClock: () -> Long = { System.nanoTime() },
) {
    private class WorkerCounter {
        val bytesWritten = AtomicLong(0L)
        val startedNs = AtomicLong(0L)
        val accumulatedNs = AtomicLong(0L)
    }

    val readCalls = AtomicLong(0L)
    val readBytes = AtomicLong(0L)
    val batchFlushCount = AtomicLong(0L)
    val batchWaitNs = AtomicLong(0L)
    val writeChunkCalls = AtomicLong(0L)
    val diskWriteNs = AtomicLong(0L)
    val checkpointCalls = AtomicLong(0L)
    val checkpointNs = AtomicLong(0L)
    val preAllocDurationMs = AtomicLong(0L)
    val flushFailureCount = AtomicLong(0L)
    val ttfbMs = AtomicLong(0L)
    val negotiatedProtocol = AtomicReference("")
    val retryCount = AtomicLong(0L)
    val failedRangeCount = AtomicLong(0L)
    val connectionResetCount = AtomicLong(0L)
    val http429Count = AtomicLong(0L)
    val http503Count = AtomicLong(0L)
    val probeAbortedCount = AtomicLong(0L)
    val restartCount = AtomicInteger(0)
    val activeWorkerCount = AtomicInteger(0)
    val targetWorkerCount = AtomicInteger(1)
    val peakWorkers = AtomicInteger(0)
    val totalWrittenBytes = AtomicLong(0L)
    val peakBps = AtomicLong(0L)

    private val runningStartNs = AtomicLong(0L)
    private val accumulatedActiveNs = AtomicLong(0L)
    private val workerCounters = ConcurrentHashMap<Int, WorkerCounter>()

    fun markRunningStart() {
        runningStartNs.compareAndSet(0L, nanoClock())
    }

    fun markRunningStop() {
        val started = runningStartNs.getAndSet(0L)
        if (started > 0L) {
            val delta = (nanoClock() - started).coerceAtLeast(0L)
            accumulatedActiveNs.addAndGet(delta)
        }
    }

    fun activeElapsedNs(): Long {
        val base = accumulatedActiveNs.get()
        val liveStart = runningStartNs.get()
        return if (liveStart > 0L) base + (nanoClock() - liveStart).coerceAtLeast(0L) else base
    }

    fun onWorkerStarted(workerId: Int) {
        val cur = activeWorkerCount.incrementAndGet()
        peakWorkers.accumulateAndGet(cur, ::maxOf)
        val c = workerCounters.computeIfAbsent(workerId) { WorkerCounter() }
        c.startedNs.compareAndSet(0L, nanoClock())
    }

    fun onWorkerBytesWritten(workerId: Int, bytes: Long) {
        if (bytes <= 0L) return
        totalWrittenBytes.addAndGet(bytes)
        workerCounters[workerId]?.bytesWritten?.addAndGet(bytes)
    }

    fun onWorkerStopped(workerId: Int) {
        activeWorkerCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        val c = workerCounters[workerId] ?: return
        val started = c.startedNs.getAndSet(0L)
        if (started > 0L) {
            c.accumulatedNs.addAndGet((nanoClock() - started).coerceAtLeast(0L))
        }
    }

    fun recordRead(bytes: Int) {
        readCalls.incrementAndGet()
        if (bytes > 0) readBytes.addAndGet(bytes.toLong())
    }

    fun recordBatchFlush(waitNs: Long, diskNs: Long) {
        batchFlushCount.incrementAndGet()
        writeChunkCalls.incrementAndGet()
        if (waitNs > 0L) batchWaitNs.addAndGet(waitNs)
        if (diskNs > 0L) diskWriteNs.addAndGet(diskNs)
    }

    fun recordCheckpoint(elapsedNs: Long) {
        checkpointCalls.incrementAndGet()
        if (elapsedNs > 0L) checkpointNs.addAndGet(elapsedNs)
    }

    fun recordPeakWindowBps(bps: Long) {
        if (bps > 0L) peakBps.accumulateAndGet(bps, ::maxOf)
    }

    fun recordProtocol(protocol: String) {
        if (protocol.isNotBlank()) {
            negotiatedProtocol.set(protocol.lowercase(Locale.ROOT))
        }
    }

    fun resetForRestart() {
        totalWrittenBytes.set(0L)
        restartCount.incrementAndGet()
    }

    fun snapshot(globalBudgetUsed: Int = 0, globalBudgetMax: Int = 24): DownloadMetricsSnapshot {
        val elapsedNs = activeElapsedNs()
        val elapsedMs = elapsedNs / 1_000_000L
        val flushes = batchFlushCount.get()
        val rb = readBytes.get()
        val avgBatch = if (flushes > 0L) rb / flushes else 0L
        val written = totalWrittenBytes.get()
        val sustained = if (elapsedNs > 0L) {
            ((written.toDouble() * 1_000_000_000.0) / elapsedNs.toDouble()).toLong()
        } else 0L
        val nowNs = nanoClock()
        val perWorker = workerCounters.entries.map { (id, wc) ->
            val wBytes = wc.bytesWritten.get()
            val wStart = wc.startedNs.get()
            val wNs = wc.accumulatedNs.get() + if (wStart > 0L) (nowNs - wStart).coerceAtLeast(0L) else 0L
            val wBps = if (wNs > 0L) ((wBytes.toDouble() * 1_000_000_000.0) / wNs.toDouble()).toLong() else 0L
            WorkerThroughputSnapshot(id, wBytes, wBps)
        }.sortedBy { it.workerId }

        return DownloadMetricsSnapshot(
            downloadId = downloadId,
            readCalls = readCalls.get(),
            readBytes = rb,
            batchFlushCount = flushes,
            averageBatchSize = avgBatch,
            batchWaitNs = batchWaitNs.get(),
            writeChunkCalls = writeChunkCalls.get(),
            diskWriteNs = diskWriteNs.get(),
            checkpointCalls = checkpointCalls.get(),
            checkpointNs = checkpointNs.get(),
            preAllocDurationMs = preAllocDurationMs.get(),
            flushFailureCount = flushFailureCount.get(),
            ttfbMs = ttfbMs.get(),
            negotiatedProtocol = negotiatedProtocol.get(),
            retryCount = retryCount.get(),
            failedRangeCount = failedRangeCount.get(),
            connectionResetCount = connectionResetCount.get(),
            http429Count = http429Count.get(),
            http503Count = http503Count.get(),
            probeAbortedCount = probeAbortedCount.get(),
            restartCount = restartCount.get(),
            activeWorkerCount = activeWorkerCount.get(),
            targetWorkerCount = targetWorkerCount.get(),
            peakWorkers = peakWorkers.get(),
            globalBudgetUsed = globalBudgetUsed,
            globalBudgetMax = globalBudgetMax,
            activeElapsedMs = elapsedMs,
            sustainedBps = sustained,
            peakBps = peakBps.get(),
            perWorker = perWorker,
        )
    }
}
