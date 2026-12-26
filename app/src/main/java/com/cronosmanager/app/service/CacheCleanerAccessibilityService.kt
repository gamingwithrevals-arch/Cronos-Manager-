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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * SD Maid SE-style Accessibility automation for clearing leftover private app caches on unrooted devices
 * (tuned for Samsung One UI 6/7/8/8.5, Pixel/AOSP, Xiaomi/HyperOS, and ColorOS/OxygenOS).
 *
 * Strictly idle unless actively invoked by [com.cronosmanager.app.data.CacheCleaner], and strictly
 * refuses to click anything related to "Clear data", "Clear storage", "Uninstall", or "Force stop".
 */
class CacheCleanerAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
            _connected.value = false
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            _connected.value = false
        }
        super.onDestroy()
    }

    override fun onInterrupt() {
        // Idle unless cleaning
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!active.get()) return
        val pkg = event?.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == packageName) return
        if (!isSettingsPackage(pkg)) return
        processCurrentWindows()
    }

    private fun collectRootNodes(): List<AccessibilityNodeInfo> {
        val roots = ArrayList<AccessibilityNodeInfo>(4)
        rootInActiveWindow?.let { roots.add(it) }
        runCatching {
            windows?.forEach { win ->
                val r = win.root
                if (r != null && roots.none { it == r }) {
                    roots.add(r)
                }
            }
        }
        return roots
    }

    private fun processCurrentWindows() {
        if (!active.get() || cancelled.get()) return
        val done = currentStepDone ?: return
        if (done.isCompleted) return

        // Guard against acting on the previous app's stale Storage screen right after launching a new Intent
        if (System.currentTimeMillis() < acceptEventsAfterMs) return

        val roots = collectRootNodes()
        if (roots.isEmpty()) return

        // Step 2: Check if "Clear cache" is visible in ANY active Settings window (including One UI bottom toolbar)
        for (root in roots) {
            val clearNode = findClearCacheNode(root)
            if (clearNode != null) {
                val clickable = findClickableTarget(clearNode)
                val enabled = clearNode.isEnabled && (clickable?.isEnabled != false)
                if (!enabled) {
                    // Cache is already 0 B (button disabled)
                    done.complete(true)
                    return
                }
                if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    done.complete(true)
                    return
                }
                if (clearNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    done.complete(true)
                    return
                }
            }
        }

        // Step 1: On App Info screen, find and click "Storage" / "Storage & cache" / "Storage usage"
        if (!clickedStorageForCurrent.get()) {
            for (root in roots) {
                val storageNode = findStorageRowNode(root)
                if (storageNode != null) {
                    val target = findClickableTarget(storageNode) ?: storageNode
                    if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        clickedStorageForCurrent.set(true)
                        return
                    }
                }
            }

            // On One UI App Info, "Storage" can be 1-3 scrolls below the fold
            if (scrollAttemptsForCurrent.get() < 3) {
                for (root in roots) {
                    val scrollable = findScrollableNode(root)
                    if (scrollable != null) {
                        scrollAttemptsForCurrent.incrementAndGet()
                        scrollable.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                        return
                    }
                }
            }
        }
    }

    private fun findClearCacheNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName.orEmpty().lowercase()

            if (isSafeClearCacheLabel(text) || isSafeClearCacheLabel(desc)) {
                return node
            }
            // Fallback for AOSP/One UI resource ID when text is nested in a child or localized
            if ((viewId.endsWith(":id/button2") || viewId.endsWith(":id/clear_cache_button")) &&
                !containsForbiddenWord(text) && !containsForbiddenWord(desc)
            ) {
                val subtreeText = collectSubtreeText(node)
                if (isSafeClearCacheLabel(subtreeText)) {
                    return node
                }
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
            if (isStorageRowLabel(text) || isStorageRowLabel(desc)) {
                return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun collectSubtreeText(node: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        val q = ArrayDeque<AccessibilityNodeInfo>()
        q.add(node)
        var visited = 0
        while (q.isNotEmpty() && visited < 12) {
            visited++
            val cur = q.removeFirst()
            cur.text?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(it)
            }
            for (i in 0 until cur.childCount) {
                cur.getChild(i)?.let { q.addLast(it) }
            }
        }
        return sb.toString()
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

    private fun findClickableTarget(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var hops = 0
        while (cur != null && hops < 6) {
            val hasClickAction = cur.actionList?.any { it.id == AccessibilityNodeInfo.ACTION_CLICK } == true
            if (cur.isClickable || hasClickAction) {
                return cur
            }
            cur = cur.parent
            hops++
        }
        return null
    }

    companion object {
        @Volatile
        private var instance: CacheCleanerAccessibilityService? = null

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()

        private val active = AtomicBoolean(false)
        private val cancelled = AtomicBoolean(false)
        private val clickedStorageForCurrent = AtomicBoolean(false)
        private val scrollAttemptsForCurrent = AtomicInteger(0)

        @Volatile
        private var acceptEventsAfterMs: Long = 0L

        @Volatile
        private var currentStepDone: CompletableDeferred<Boolean>? = null

        private val SETTINGS_PACKAGES = setOf(
            "com.android.settings",
            "com.samsung.android.settings",
            "com.miui.securitycenter",
            "com.coloros.settings",
            "com.oplus.settings",
            "com.vivo.settings",
        )

        private val CLEAR_CACHE_LABELS = setOf(
            "clear cache",
            "delete cache",
            "clean cache",
            "erase cache",
            "कैश साफ़ करें",
            "कैश साफ करें",
        )

        private val STORAGE_ROW_LABELS = setOf(
            "storage",
            "storage & cache",
            "storage and cache",
            "storage usage",
            "स्टोरेज",
            "स्टोरेज और कैश",
        )

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val FORBIDDEN_WORDS = listOf(
            "data", "storage", "uninstall", "force", "manage", "all", "डेटा", "हटाएं",
        )

        private fun isSettingsPackage(pkg: String): Boolean =
            pkg in SETTINGS_PACKAGES || pkg.contains("settings", ignoreCase = true)

        private fun containsForbiddenWord(raw: String): Boolean {
            if (raw.isBlank()) return false
            val lower = raw.lowercase()
            return FORBIDDEN_WORDS.any { lower.contains(it) }
        }

        private fun isSafeClearCacheLabel(raw: String): Boolean {
            if (raw.isBlank()) return false
            val lower = raw.lowercase().replace(WHITESPACE_REGEX, " ").trim()
            if (containsForbiddenWord(lower)) return false
            return lower in CLEAR_CACHE_LABELS || (lower.contains("clear") && lower.contains("cache"))
        }

        private fun isStorageRowLabel(raw: String): Boolean {
            if (raw.isBlank()) return false
            val lower = raw.lowercase().replace(WHITESPACE_REGEX, " ").trim()
            if (lower.contains("clear") || lower.contains("delete") || lower.contains("manage") || lower.contains("permission")) {
                return false
            }
            return lower in STORAGE_ROW_LABELS
        }

        fun isConnected(): Boolean = instance != null

        fun isEnabledInSettings(context: Context): Boolean {
            val expected = ComponentName(context, CacheCleanerAccessibilityService::class.java).flattenToString()
            val expectedShort = ComponentName(context, CacheCleanerAccessibilityService::class.java).flattenToShortString()
            val enabled = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            }.getOrNull().orEmpty()
            return enabled.split(':').any { it.equals(expected, ignoreCase = true) || it.equals(expectedShort, ignoreCase = true) }
        }

        fun isEnabled(context: Context): Boolean = isConnected()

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
         * Automates opening each package's App Info -> Storage -> Clear cache using the
         * AccessibilityService context (exempt from Android 14/15/16 Background Activity Launch blocks).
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

                    clickedStorageForCurrent.set(false)
                    scrollAttemptsForCurrent.set(0)
                    val done = CompletableDeferred<Boolean>()
                    currentStepDone = done
                    // Ignore events from the previous app's Storage screen while Android switches activities
                    acceptEventsAfterMs = System.currentTimeMillis() + 450L

                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$pkg")
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_NO_HISTORY or
                                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
                        )
                    }
                    // CRITICAL: launch via AccessibilityService instance so Android 14/15/16 BAL never blocks it
                    runCatching { service.startActivity(intent) }

                    val ok = withTimeoutOrNull(6_000L) {
                        delay(500L)
                        var ticks = 0
                        while (!done.isCompleted && !cancelled.get() && ticks < 18) {
                            runCatching { service.processCurrentWindows() }
                            if (done.isCompleted) break
                            delay(280L)
                            ticks++
                        }
                        if (done.isCompleted) runCatching { done.await() }.getOrDefault(false) else false
                    } ?: false

                    if (ok) {
                        cleared++
                        delay(260L)
                    }
                    // Step back out of Storage page so next App Info launch starts fresh
                    if (clickedStorageForCurrent.get() && !cancelled.get()) {
                        runCatching { service.performGlobalAction(GLOBAL_ACTION_BACK) }
                        delay(180L)
                    }
                }
            } finally {
                currentStepDone = null
                active.set(false)
                // Return to Cronos Manager using the AccessibilityService context (BAL-exempt)
                runCatching {
                    val backIntent = Intent(service, MainActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP,
                        )
                    }
                    service.startActivity(backIntent)
                }
            }
            cleared
        }
    }
}
