package com.cronosmanager.app.download

import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class NetworkKind {
    WIFI,
    CELLULAR,
    UNKNOWN,
}

data class HostProfile(
    val hostKey: String,
    val networkKind: NetworkKind,
    /** Soft starting hint from prior saturated downloads (never a permanent cap). */
    val saturatedCeiling: Int?,
    /** Protective ceiling created only on observed HTTP 429/503 throttling. */
    val throttledCeiling: Int?,
    val preferredProtocol: String?,
    val observedThroughputBps: Long,
    val observedTtfbMs: Long,
    val successStreakAtThrottle: Int,
    val updatedAtMs: Long,
) {
    /** Effective starting worker hint for a new download on this host & network. */
    val optimalWorkers: Int?
        get() = throttledCeiling ?: saturatedCeiling

    val throttled: Boolean
        get() = throttledCeiling != null
}

/**
 * In-memory per-host performance profile cache with strict privacy, confidence, and expiry rules:
 *  - Keyed ONLY by `scheme://host:port` (never stores paths, SAS tokens, query params, cookies, auth).
 *  - Automatically expires after 24 hours or immediately when [NetworkKind] changes.
 *  - Confidence-gated: ignores tiny (< 10 MB), TTFB-dominated (< 5s), failed, or windowless runs.
 *  - Keeps `saturatedCeiling` (soft starting hint) separate from `throttledCeiling` (429/503 only).
 *  - Clears `throttledCeiling` after 3 consecutive clean qualifying downloads.
 */
class HostProfileStore(
    private val ttlMs: Long = 24L * 60L * 60L * 1000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        const val MIN_CONFIDENCE_BYTES = 10L * 1024L * 1024L
        const val MIN_CONFIDENCE_ELAPSED_MS = 5_000L
        const val THROTTLE_RECOVERY_STREAK = 3
    }

    private val entries = ConcurrentHashMap<String, HostProfile>()

    fun keyFor(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
        val port = when {
            uri.port > 0 -> uri.port
            scheme == "https" -> 443
            else -> 80
        }
        return "$scheme://$host:$port"
    }

    fun get(url: String, currentNetwork: NetworkKind): HostProfile? {
        val key = keyFor(url) ?: return null
        val existing = entries[key] ?: return null
        val expired = (clockMs() - existing.updatedAtMs) > ttlMs
        if (expired || existing.networkKind != currentNetwork) {
            entries.remove(key)
            return null
        }
        return existing
    }

    /**
     * Records a completed, error-free download if it meets minimum confidence criteria
     * (totalBytes >= 10 MB, activeElapsedMs >= 5s, and at least one full measurement window).
     */
    fun recordSuccess(
        url: String,
        currentNetwork: NetworkKind,
        workersUsed: Int,
        ttfbMs: Long,
        totalBytes: Long,
        activeElapsedMs: Long,
        completedWindows: Int,
        sustainedBps: Long = 0L,
        protocol: String? = null,
    ): Boolean {
        if (totalBytes < MIN_CONFIDENCE_BYTES || activeElapsedMs < MIN_CONFIDENCE_ELAPSED_MS || completedWindows < 1) {
            return false
        }
        val key = keyFor(url) ?: return false
        val prev = entries[key]?.takeIf {
            it.networkKind == currentNetwork && (clockMs() - it.updatedAtMs) <= ttlMs
        }
        val prevThrottled = prev?.throttledCeiling
        val nextStreak = if (prevThrottled != null) (prev.successStreakAtThrottle + 1) else 0
        val clearThrottle = prevThrottled != null && nextStreak >= THROTTLE_RECOVERY_STREAK
        val nextThrottled = if (clearThrottle) null else prevThrottled

        entries[key] = HostProfile(
            hostKey = key,
            networkKind = currentNetwork,
            saturatedCeiling = workersUsed.coerceIn(1, 16),
            throttledCeiling = nextThrottled,
            preferredProtocol = protocol?.takeIf { it.isNotBlank() } ?: prev?.preferredProtocol,
            observedThroughputBps = sustainedBps.coerceAtLeast(0L),
            observedTtfbMs = ttfbMs.coerceIn(20L, 10_000L),
            successStreakAtThrottle = if (clearThrottle) 0 else nextStreak,
            updatedAtMs = clockMs(),
        )
        return true
    }

    /**
     * Records server-side throttling (strictly HTTP 429 or 503).
     * Creates `throttledCeiling` or lowers it if throttling occurred at an even smaller worker count.
     */
    fun recordThrottle(url: String, currentNetwork: NetworkKind, safeWorkers: Int) {
        val key = keyFor(url) ?: return
        val clamped = safeWorkers.coerceIn(1, 16)
        val prev = entries[key]?.takeIf {
            it.networkKind == currentNetwork && (clockMs() - it.updatedAtMs) <= ttlMs
        }
        val nextThrottle = prev?.throttledCeiling?.let { minOf(it, clamped) } ?: clamped
        entries[key] = HostProfile(
            hostKey = key,
            networkKind = currentNetwork,
            saturatedCeiling = prev?.saturatedCeiling,
            throttledCeiling = nextThrottle,
            preferredProtocol = prev?.preferredProtocol,
            observedThroughputBps = prev?.observedThroughputBps ?: 0L,
            observedTtfbMs = prev?.observedTtfbMs ?: 400L,
            successStreakAtThrottle = 0,
            updatedAtMs = clockMs(),
        )
    }

    fun clear() {
        entries.clear()
    }
}
