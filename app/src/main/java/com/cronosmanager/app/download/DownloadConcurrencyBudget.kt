package com.cronosmanager.app.download

import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Single-use request slot permit issued by [DownloadConcurrencyBudget].
 * Backed by an [AtomicBoolean] so duplicate [release] calls are strictly no-ops.
 */
class SlotPermit internal constructor(
    val downloadId: String,
    private val onRelease: (String) -> Unit,
) {
    private val released = AtomicBoolean(false)

    val isReleased: Boolean
        get() = released.get()

    /** Releases this permit exactly once; returns true only on the first release. */
    fun release(): Boolean {
        if (!released.compareAndSet(false, true)) return false
        onRelease(downloadId)
        return true
    }
}

/**
 * Centrally owned, fair-share HTTP worker request budget shared across all active downloads.
 *
 * Distinguishes active HTTP requests from physical TCP connections:
 *  - Governs up to [maxGlobalSlots] (24) concurrent worker requests across simultaneous downloads
 *    with a [maxPerDownload] (16) ceiling per download, staying below OkHttp's Dispatcher
 *    headroom (96 total / 32 per host) so probes and redirects never queue behind range streams.
 *  - Computes `fairShare = max(1, maxGlobalSlots / activeDownloadCount)`.
 *  - Downloads below `fairShare` receive strict priority and FIFO queueing when full; downloads
 *    holding surplus slots above `fairShare` are flagged via [shouldShedSurplus] so finishing
 *    workers retire cleanly at segment boundaries without mid-write cancellation.
 */
class DownloadConcurrencyBudget(
    val maxGlobalSlots: Int = 24,
    val maxPerDownload: Int = 16,
) {
    private class Waiter(
        val downloadId: String,
        val continuation: CancellableContinuation<SlotPermit>,
    )

    private val lock = ReentrantLock()
    private val activeDownloads = LinkedHashSet<String>()
    private val heldByDownload = HashMap<String, Int>()
    private val waiters = ArrayDeque<Waiter>()
    private var totalUsed: Int = 0

    val totalAcquireCount = AtomicLong(0L)
    val totalReleaseCount = AtomicLong(0L)

    val usedSlots: Int
        get() = lock.withLock { totalUsed }

    val activeDownloadCount: Int
        get() = lock.withLock { activeDownloads.size }

    fun heldCount(downloadId: String): Int = lock.withLock { heldByDownload[downloadId] ?: 0 }

    private fun fairShareLocked(): Int {
        val count = activeDownloads.size.coerceAtLeast(1)
        return (maxGlobalSlots / count).coerceIn(1, maxPerDownload)
    }

    fun fairShare(): Int = lock.withLock { fairShareLocked() }

    fun registerDownload(downloadId: String) {
        lock.withLock {
            activeDownloads.add(downloadId)
            heldByDownload.putIfAbsent(downloadId, 0)
        }
    }

    fun unregisterDownload(downloadId: String) {
        val toWake = mutableListOf<Pair<Waiter, SlotPermit>>()
        val toCancel = mutableListOf<Waiter>()
        lock.withLock {
            activeDownloads.remove(downloadId)
            val it = waiters.iterator()
            while (it.hasNext()) {
                val w = it.next()
                if (w.downloadId == downloadId) {
                    it.remove()
                    toCancel.add(w)
                }
            }
            if ((heldByDownload[downloadId] ?: 0) == 0) {
                heldByDownload.remove(downloadId)
            }
            dispatchWaitersLocked(toWake)
        }
        toCancel.forEach { it.continuation.cancel() }
        toWake.forEach { (w, permit) ->
            if (!w.continuation.isActive) {
                permit.release()
            } else {
                w.continuation.resume(permit)
            }
        }
    }

    /**
     * Returns true if [downloadId] holds more than its current fair share AND another
     * registered download is below fair share or waiting in the FIFO queue.
     */
    fun shouldShedSurplus(downloadId: String): Boolean = lock.withLock {
        val held = heldByDownload[downloadId] ?: return@withLock false
        val fair = fairShareLocked()
        if (held <= fair) return@withLock false
        if (waiters.isNotEmpty()) return@withLock true
        activeDownloads.any { other ->
            other != downloadId && (heldByDownload[other] ?: 0) < fair
        }
    }

    /**
     * Non-blocking acquisition of up to [requested] permits for [downloadId].
     * Grants fair-share slots first; surplus slots above fair-share are granted only if
     * no FIFO waiter or under-share download needs them.
     */
    fun tryAcquire(downloadId: String, requested: Int = 1): List<SlotPermit> {
        if (requested <= 0) return emptyList()
        val granted = mutableListOf<SlotPermit>()
        lock.withLock {
            if (downloadId !in activeDownloads) {
                activeDownloads.add(downloadId)
            }
            val fair = fairShareLocked()
            val otherUnderShare = waiters.isNotEmpty() || activeDownloads.any { other ->
                other != downloadId && (heldByDownload[other] ?: 0) < fair
            }
            repeat(requested) {
                val held = heldByDownload[downloadId] ?: 0
                if (totalUsed >= maxGlobalSlots || held >= maxPerDownload) return@repeat
                if (held >= fair && otherUnderShare) return@repeat
                heldByDownload[downloadId] = held + 1
                totalUsed++
                totalAcquireCount.incrementAndGet()
                granted.add(SlotPermit(downloadId, ::releaseInternal))
            }
        }
        return granted
    }

    /**
     * Suspends in FIFO order until a slot is available for [downloadId].
     */
    suspend fun acquireOne(downloadId: String): SlotPermit {
        val immediate = tryAcquire(downloadId, 1).firstOrNull()
        if (immediate != null) return immediate

        return suspendCancellableCoroutine { cont ->
            var immediatePermit: SlotPermit? = null
            var waiter: Waiter? = null
            lock.withLock {
                if (downloadId !in activeDownloads) {
                    activeDownloads.add(downloadId)
                }
                val held = heldByDownload[downloadId] ?: 0
                if (totalUsed < maxGlobalSlots && held < maxPerDownload && waiters.isEmpty()) {
                    heldByDownload[downloadId] = held + 1
                    totalUsed++
                    totalAcquireCount.incrementAndGet()
                    immediatePermit = SlotPermit(downloadId, ::releaseInternal)
                } else {
                    val w = Waiter(downloadId, cont)
                    waiters.addLast(w)
                    waiter = w
                }
            }
            val grantedNow = immediatePermit
            if (grantedNow != null) {
                cont.resume(grantedNow)
                return@suspendCancellableCoroutine
            }
            cont.invokeOnCancellation {
                val target = waiter ?: return@invokeOnCancellation
                lock.withLock {
                    waiters.remove(target)
                }
            }
        }
    }

    private fun releaseInternal(downloadId: String) {
        val toWake = mutableListOf<Pair<Waiter, SlotPermit>>()
        lock.withLock {
            val prev = heldByDownload[downloadId] ?: 0
            if (prev > 0) {
                val next = prev - 1
                if (next == 0 && downloadId !in activeDownloads) {
                    heldByDownload.remove(downloadId)
                } else {
                    heldByDownload[downloadId] = next
                }
                totalUsed = (totalUsed - 1).coerceAtLeast(0)
                totalReleaseCount.incrementAndGet()
            }
            dispatchWaitersLocked(toWake)
        }
        toWake.forEach { (w, permit) ->
            if (w.continuation.isActive) {
                w.continuation.resume(permit)
            } else {
                permit.release()
            }
        }
    }

    private fun dispatchWaitersLocked(out: MutableList<Pair<Waiter, SlotPermit>>) {
        while (totalUsed < maxGlobalSlots && waiters.isNotEmpty()) {
            val next = waiters.removeFirst()
            if (!next.continuation.isActive) continue
            val held = heldByDownload[next.downloadId] ?: 0
            if (held >= maxPerDownload) continue
            heldByDownload[next.downloadId] = held + 1
            totalUsed++
            totalAcquireCount.incrementAndGet()
            out.add(next to SlotPermit(next.downloadId, ::releaseInternal))
        }
    }
}
