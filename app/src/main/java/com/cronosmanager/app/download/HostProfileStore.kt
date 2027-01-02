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
    val optimalWorkers: Int,
    val throttled: Boolean,
    val observedTtfbMs: Long,
    val successStreakAtCap: Int,
    val updatedAtMs: Long,
)

/**
 * In-memory per-host performance profile cache with strict privacy and expiry guarantees:
 *  - Keyed ONLY by `scheme://host:port` (never stores paths, SAS query tokens, cookies, or auth).
 *  - Automatically expires after 24 hours or when the active [NetworkKind] changes.
 *  - Allows periodic cautious re-probing after 3 clean successes so throttled hosts aren't
 *    permanently penalized.
 */
class HostProfileStore(
    private val ttlMs: Long = 24L * 60L * 60L * 1000L,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val entries = ConcurrentHashMap<String, HostProfile>()

    fun keyFor(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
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

    fun recordSuccess(
        url: String,
        currentNetwork: NetworkKind,
        workersUsed: Int,
        ttfbMs: Long,
    ) {
        val key = keyFor(url) ?: return
        val prev = entries[key]?.takeIf { it.networkKind == currentNetwork }
        val streak = if (prev != null && prev.throttled) prev.successStreakAtCap + 1 else 0
        val clearThrottle = prev?.throttled == true && streak >= 3
        entries[key] = HostProfile(
            hostKey = key,
            networkKind = currentNetwork,
            optimalWorkers = workersUsed.coerceIn(1, 16),
            throttled = if (clearThrottle) false else (prev?.throttled == true),
            observedTtfbMs = ttfbMs.coerceIn(20L, 10_000L),
            successStreakAtCap = if (clearThrottle) 0 else streak,
            updatedAtMs = clockMs(),
        )
    }

    fun recordThrottle(url: String, currentNetwork: NetworkKind, safeWorkers: Int) {
        val key = keyFor(url) ?: return
        val prev = entries[key]
        entries[key] = HostProfile(
            hostKey = key,
            networkKind = currentNetwork,
            optimalWorkers = safeWorkers.coerceIn(1, 16),
            throttled = true,
            observedTtfbMs = prev?.observedTtfbMs ?: 400L,
            successStreakAtCap = 0,
            updatedAtMs = clockMs(),
        )
    }

    fun clear() {
        entries.clear()
    }
}
