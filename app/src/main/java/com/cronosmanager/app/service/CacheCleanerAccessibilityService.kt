package com.cronosmanager.app.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.cronosmanager.app.MainActivity
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * SD Maid SE-style Accessibility automation for clearing leftover private app caches on unrooted devices.
 * Strictly idle unless actively invoked by [com.cronosmanager.app.data.CacheCleaner], and strictly
 * refuses to click anything related to "Clear data", "Clear storage", "Uninstall", or "Force stop".
 */
class CacheCleanerAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {
        // Nothing to interrupt when idle
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!active.get()) return
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == packageName) return
        if (!isSettingsPackage(pkg)) return
        processCurrentWindow()
    }

    private fun processCurrentWindow() {
        val root = rootInActiveWindow ?: return
        try {
            // Step 2: Check if "Clear cache" button is already visible on the Storage screen
            val clearCacheNode = findClearCacheNode(root)
            if (clearCacheNode != null) {
                if (!clearCacheNode.isEnabled) {
                    // Already 0 B cache — mark done immediately
                    currentStepDone?.complete(true)
                    return
                }
                if (clickNodeOrParent(clearCacheNode)) {
                    currentStepDone?.complete(true)
                }
                return
            }

            // Step 1: On App Info screen, find and click "Storage" / "Storage & cache" / "Storage usage"
            val storageNode = findStorageRowNode(root)
            if (storageNode != null) {
                clickNodeOrParent(storageNode)
                return
            }

            // If Storage row is below the fold, scroll the list once
            if (scrolledForCurrent.compareAndSet(false, true)) {
                findScrollableNode(root)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            }
        } finally {
            runCatching { root.recycle() }
        }
    }

    private fun findClearCacheNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val label = text.ifBlank { desc }
            if (isSafeClearCacheLabel(label)) {
                return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun findStorageRowNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val label = text.ifBlank { desc }
            if (isStorageRowLabel(label)) {
                return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun findScrollableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 5) {
            if (cur.isClickable && cur.isEnabled) {
                return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            cur = cur.parent
            hops++
        }
        return false
    }

    companion object {
        @Volatile
        private var instance: CacheCleanerAccessibilityService? = null

        private val active = AtomicBoolean(false)
        private val cancelled = AtomicBoolean(false)
        private val scrolledForCurrent = AtomicBoolean(false)

        @Volatile
        private var currentStepDone: CompletableDeferred<Boolean>? = null

        private val SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.samsung.android.settings",
            "com.miui.securitycenter",
            "com.coloros.settings",
            "com.oplus.settings",
        )

        private val CLEAR_CACHE_LABELS = setOf(
            "clear cache",
            "delete cache",
            "clean cache",
        )

        private val STORAGE_ROW_LABELS = setOf(
            "storage",
            "storage & cache",
            "storage and cache",
            "storage usage",
        )

        private fun isSettingsPackage(pkg: String): Boolean =
            pkg in SETTINGS_PACKAGES || pkg.contains("settings", ignoreCase = true)

        private fun isSafeClearCacheLabel(raw: String): Boolean {
            if (raw.isBlank()) return false
            val lower = raw.lowercase().replace("\\s+".toRegex(), " ").trim()
            // Hard safety guard: never match Clear data / Clear storage / Uninstall
            if (lower.contains("data") || lower.contains("storage") || lower.contains("uninstall") || lower.contains("force")) {
                return false
            }
            return lower in CLEAR_CACHE_LABELS
        }

        private fun isStorageRowLabel(raw: String): Boolean {
            if (raw.isBlank()) return false
            val lower = raw.lowercase().replace("\\s+".toRegex(), " ").trim()
            if (lower.contains("clear") || lower.contains("delete") || lower.contains("manage")) {
                return false
            }
            return lower in STORAGE_ROW_LABELS
        }

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val expected = ComponentName(context, CacheCleanerAccessibilityService::class.java).flattenToString()
            val expectedShort = ComponentName(context, CacheCleanerAccessibilityService::class.java).flattenToShortString()
            val enabled = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            }.getOrNull().orEmpty()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) || it.equals(expectedShort, ignoreCase = true) }
        }

        fun openAccessibilitySettings(context: Context) {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }

        fun cancel() {
            cancelled.set(true)
            currentStepDone?.complete(false)
        }

        /**
         * Automates opening each package's App Info -> Storage -> Clear cache.
         * Returns the number of apps whose Clear cache button was triggered or already 0 B.
         */
        suspend fun cleanPackages(
            context: Context,
            packages: List<Pair<String, String>>,
            onStep: (index: Int, total: Int, label: String) -> Unit,
        ): Int = withContext(Dispatchers.IO) {
            val service = instance ?: return@withContext 0
            if (packages.isEmpty()) return@withContext 0

            cancelled.set(false)
            active.set(true)
            var cleared = 0
            try {
                packages.forEachIndexed { index, (pkg, label) ->
                    if (cancelled.get()) return@withContext cleared
                    onStep(index, packages.size, label)
                    scrolledForCurrent.set(false)
                    val done = CompletableDeferred<Boolean>()
                    currentStepDone = done

                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$pkg")
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_NO_HISTORY or
                                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
                        )
                    }
                    runCatching { context.startActivity(intent) }

                    // Poll & wait up to 4.5s for the Accessibility service to tap Storage -> Clear cache
                    val ok = withTimeoutOrNull(4_500L) {
                        var ticks = 0
                        while (!done.isCompleted && !cancelled.get() && ticks < 15) {
                            delay(280L)
                            if (!done.isCompleted) {
                                runCatching { service.processCurrentWindow() }
                            }
                            ticks++
                        }
                        done.isCompleted && runCatching { done.getCompleted() }.getOrDefault(false)
                    } ?: false

                    if (ok) {
                        cleared++
                        // Brief settle so Android commits the cache wipe before jumping to the next app
                        delay(220L)
                    }
                }
            } finally {
                currentStepDone = null
                active.set(false)
                // Bring Cronos Manager back to the foreground cleanly
                runCatching {
                    val backIntent = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    }
                    context.startActivity(backIntent)
                }
            }
            cleared
        }
    }
}
