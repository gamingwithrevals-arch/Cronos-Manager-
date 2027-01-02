package com.cronosmanager.app.download

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Environment
import com.cronosmanager.app.data.FileOperations
import com.cronosmanager.app.data.SafStorage
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Authoritative Kotlin singleton owning Cronos Download Manager state, queue scheduling,
 * Wi-Fi-only connectivity monitoring, and DownloadService lifecycle coordination.
 */
object DownloadManager {
    private const val DEFAULT_MAX_CONCURRENT = 3

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val stateMutex = Mutex()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val transport = AdaptiveDownloadTransport()
    private val hostProfiles = HostProfileStore()
    private val concurrencyBudget = DownloadConcurrencyBudget(maxGlobalSlots = 24, maxPerDownload = 16)
    private val activeGenerationByDownload = ConcurrentHashMap<String, Long>()
    private val metricsByDownload = ConcurrentHashMap<String, DownloadMetrics>()
    @Volatile
    private var currentNetworkKind: NetworkKind = NetworkKind.UNKNOWN
    private val engine = SegmentedDownloadEngine(
        transport = transport,
        hostProfiles = hostProfiles,
        concurrencyBudget = concurrencyBudget,
        networkKindProvider = { currentNetworkKind },
    )

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var store: DownloadStore? = null
    @Volatile
    private var stagingDir: File? = null
    @Volatile
    private var initialized = false
    @Volatile
    private var maxConcurrentDownloads = DEFAULT_MAX_CONCURRENT
    @Volatile
    private var isUnmeteredNetwork = true

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    private val _progressMap = MutableStateFlow<Map<String, DownloadProgressSnapshot>>(emptyMap())
    val progressMap: StateFlow<Map<String, DownloadProgressSnapshot>> = _progressMap.asStateFlow()

    private val _summary = MutableStateFlow(DownloadSummaryState())
    val summary: StateFlow<DownloadSummaryState> = _summary.asStateFlow()

    val hasActiveDownloads: Boolean
        get() = _summary.value.hasActiveWork

    fun metricsSnapshotFor(id: String): DownloadMetricsSnapshot? =
        metricsByDownload[id]?.snapshot(concurrencyBudget.usedSlots, concurrencyBudget.maxGlobalSlots)

    fun init(context: Context) {
        if (initialized) return
        val ctx = context.applicationContext
        appContext = ctx
        DownloadSettings.load(ctx)
        val stateDir = File(ctx.filesDir, "downloads").apply { mkdirs() }
        val stageDir = File(ctx.filesDir, "download-staging").apply { mkdirs() }
        stagingDir = stageDir
        val ds = DownloadStore(stateDir, stageDir)
        store = ds
        initialized = true

        registerNetworkMonitor(ctx)
        scope.launch {
            val loaded = ds.loadAndReconcile()
            stateMutex.withLock {
                _items.value = loaded
                recomputeSummaryLocked()
            }
        }
    }

    fun defaultDownloadDir(): String {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return dir?.absolutePath ?: File(Environment.getExternalStorageDirectory(), "Download").absolutePath
    }

    fun findDuplicate(url: String, destinationDir: String): DownloadItem? {
        val normalized = url.trim()
        return _items.value.firstOrNull {
            it.url.trim() == normalized &&
                it.destinationDir == destinationDir &&
                it.status != DownloadStatus.CANCELLED
        }
    }

    fun findExistingConflict(url: String, fileName: String, destinationDir: String): DownloadItem? {
        val normalizedUrl = url.trim()
        val normalizedName = fileName.trim().lowercase()
        return _items.value.firstOrNull { item ->
            item.status != DownloadStatus.CANCELLED && (
                (item.url.trim() == normalizedUrl && item.destinationDir == destinationDir) ||
                    (normalizedName.isNotEmpty() && item.destinationDir == destinationDir && item.fileName.lowercase() == normalizedName)
                )
        }
    }

    fun nextNumberedFileName(fileName: String, destinationDir: String): String {
        val existingNames = _items.value
            .filter { it.destinationDir == destinationDir && it.status != DownloadStatus.CANCELLED }
            .map { it.fileName.lowercase() }
            .toMutableSet()
        if (!SafStorage.isSaf(destinationDir)) {
            val dir = File(destinationDir)
            if (dir.isDirectory) {
                dir.list()?.forEach { existingNames.add(it.lowercase()) }
            }
        }
        val (base, ext) = FileOperations.splitNameForUnique(fileName, isDirectory = false)
        var idx = 1
        var candidate = "$base ($idx)$ext"
        while (candidate.lowercase() in existingNames && idx < 999) {
            idx++
            candidate = "$base ($idx)$ext"
        }
        return candidate
    }

    suspend fun probePreview(url: String, headers: Map<String, String> = emptyMap()): ProbeResult? =
        withContext(Dispatchers.IO) {
            if (!DownloadFilenameResolver.isValidHttpUrl(url)) return@withContext null
            runCatching { engine.probe(url.trim(), headers) }.getOrNull()
        }

    fun enqueueOverwrite(existingId: String, spec: DownloadRequestSpec): DownloadItem? {
        val existing = _items.value.firstOrNull { it.id == existingId }
        if (existing != null) {
            if (!existing.isSafDestination && existing.outputPath != null) {
                runCatching { File(existing.outputPath).delete() }
            }
            cancel(existingId, deletePartial = true)
        }
        return enqueue(spec)
    }

    /**
     * Replaces an expired/broken download URL (e.g. HTTP 403/410 CDN link) while preserving
     * existing partial file & committed segment offsets so the download can resume cleanly.
     */
    fun updateDownloadUrl(id: String, newUrl: String, newHeaders: Map<String, String> = emptyMap()): Boolean {
        val ctx = appContext ?: return false
        val trimmed = newUrl.trim()
        if (!DownloadFilenameResolver.isValidHttpUrl(trimmed)) return false
        scope.launch {
            activeJobs.remove(id)?.cancel()
            stateMutex.withLock {
                updateItemLocked(id) { item ->
                    item.copy(
                        url = trimmed,
                        finalUrl = trimmed,
                        requestHeaders = if (newHeaders.isNotEmpty()) newHeaders else item.requestHeaders,
                        status = DownloadStatus.QUEUED,
                        errorCode = null,
                        errorMessage = null,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                }
                recomputeSummaryLocked()
                persistLocked()
            }
            scheduleNext(ctx)
        }
        return true
    }

    fun enqueue(spec: DownloadRequestSpec): DownloadItem? {
        val ctx = appContext ?: return null
        if (!DownloadFilenameResolver.isValidHttpUrl(spec.url)) return null

        val dest = spec.destinationDir?.takeIf { it.isNotBlank() } ?: defaultDownloadDir()
        val isSaf = SafStorage.isSaf(dest)
        val initialName = DownloadFilenameResolver.resolve(
            url = spec.url,
            mimeType = spec.mimeType,
            userProvidedName = spec.suggestedFileName,
        )
        val item = DownloadItem(
            id = UUID.randomUUID().toString(),
            url = spec.url.trim(),
            finalUrl = spec.url.trim(),
            fileName = initialName,
            destinationDir = dest,
            isSafDestination = isSaf,
            mimeType = spec.mimeType,
            maxConnections = spec.maxConnections.coerceIn(1, 16),
            wifiOnly = spec.wifiOnly,
            expectedSha256 = spec.expectedSha256?.trim()?.takeIf { it.isNotEmpty() },
            requestHeaders = spec.headers,
            status = if (spec.startImmediately) DownloadStatus.QUEUED else DownloadStatus.PAUSED,
        )

        scope.launch {
            stateMutex.withLock {
                _items.value = listOf(item) + _items.value
                recomputeSummaryLocked()
                persistLocked()
            }
            if (spec.startImmediately) {
                scheduleNext(ctx)
            }
        }
        return item
    }

    fun pause(id: String) {
        scope.launch {
            activeJobs.remove(id)?.cancel()
            stateMutex.withLock {
                updateItemLocked(id) {
                    if (it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.PROBING || it.status == DownloadStatus.QUEUED) {
                        it.copy(status = DownloadStatus.PAUSED, updatedAtMs = System.currentTimeMillis())
                    } else it
                }
                _progressMap.update { it - id }
                recomputeSummaryLocked()
                persistLocked()
            }
            syncServiceState()
        }
    }

    fun resume(id: String) {
        val ctx = appContext ?: return
        scope.launch {
            stateMutex.withLock {
                updateItemLocked(id) {
                    if (it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED) {
                        it.copy(
                            status = DownloadStatus.QUEUED,
                            errorCode = null,
                            errorMessage = null,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    } else it
                }
                recomputeSummaryLocked()
                persistLocked()
            }
            scheduleNext(ctx)
        }
    }

    fun retry(id: String) = resume(id)

    fun pauseAll() {
        scope.launch {
            val jobs = activeJobs.values.toList()
            activeJobs.clear()
            jobs.forEach { it.cancel() }
            stateMutex.withLock {
                _items.value = _items.value.map {
                    if (it.isActive || it.status == DownloadStatus.QUEUED) {
                        it.copy(status = DownloadStatus.PAUSED, updatedAtMs = System.currentTimeMillis())
                    } else it
                }
                _progressMap.value = emptyMap()
                recomputeSummaryLocked()
                persistLocked()
            }
            syncServiceState()
        }
    }

    /**
     * Non-blocking pause invoked from DownloadService.onTimeout() so the FGS stops promptly
     * within Android 15's deadline without blocking the main thread on disk I/O.
     */
    fun pauseAllNonBlocking() {
        val jobs = activeJobs.values.toList()
        activeJobs.clear()
        jobs.forEach { it.cancel() }
        scope.launch {
            stateMutex.withLock {
                _items.value = _items.value.map {
                    if (it.isActive || it.status == DownloadStatus.QUEUED) {
                        it.copy(status = DownloadStatus.PAUSED, updatedAtMs = System.currentTimeMillis())
                    } else it
                }
                _progressMap.value = emptyMap()
                recomputeSummaryLocked()
                persistLocked()
            }
        }
    }

    fun resumeAll() {
        val ctx = appContext ?: return
        scope.launch {
            stateMutex.withLock {
                _items.value = _items.value.map {
                    if (it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED) {
                        it.copy(
                            status = DownloadStatus.QUEUED,
                            errorCode = null,
                            errorMessage = null,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    } else it
                }
                recomputeSummaryLocked()
                persistLocked()
            }
            scheduleNext(ctx)
        }
    }

    fun cancel(id: String, deletePartial: Boolean = true) {
        scope.launch {
            activeJobs.remove(id)?.cancel()
            var removed: DownloadItem? = null
            stateMutex.withLock {
                removed = _items.value.firstOrNull { it.id == id }
                _items.value = _items.value.filterNot { it.id == id }
                _progressMap.update { it - id }
                activeGenerationByDownload.remove(id)
                metricsByDownload.remove(id)
                recomputeSummaryLocked()
                persistLocked()
            }
            if (deletePartial) {
                removed?.let { item ->
                    item.stagingPath?.let { runCatching { File(it).delete() } }
                    if (!item.isSafDestination) {
                        runCatching { File(item.destinationDir, "${item.fileName}.cronospart").delete() }
                    }
                }
            }
            syncServiceState()
        }
    }

    fun clearCompleted() {
        scope.launch {
            stateMutex.withLock {
                _items.value = _items.value.filterNot { it.status == DownloadStatus.COMPLETED }
                recomputeSummaryLocked()
                persistLocked()
            }
        }
    }

    private fun scheduleNext(context: Context) {
        scope.launch {
            val toLaunch = mutableListOf<DownloadItem>()
            stateMutex.withLock {
                val runningCount = activeJobs.size
                val limit = DownloadSettings.state.value.maxSimultaneousDownloads.coerceIn(1, 5)
                val slots = (limit - runningCount).coerceAtLeast(0)
                if (slots > 0) {
                    val queued = _items.value
                        .filter { it.status == DownloadStatus.QUEUED }
                        .filter { !it.wifiOnly || isUnmeteredNetwork }
                        .sortedByDescending { it.priority }
                        .take(slots)
                    toLaunch.addAll(queued)
                }
            }

            if (toLaunch.isNotEmpty()) {
                DownloadService.startSafely(context)
                toLaunch.forEach { startWorker(context, it) }
            }
            syncServiceState()
        }
    }

    private fun startWorker(context: Context, item: DownloadItem) {
        if (activeJobs.containsKey(item.id)) return
        val stageDir = stagingDir ?: File(context.filesDir, "download-staging").apply { mkdirs() }
        val metrics = metricsByDownload.computeIfAbsent(item.id) { DownloadMetrics(item.id) }
        val job = scope.launch {
            try {
                val result = engine.executeDownload(
                    context = context,
                    initialItem = item,
                    stagingDir = stageDir,
                    metrics = metrics,
                    onGenerationChanged = { genId ->
                        activeGenerationByDownload[item.id] = genId
                    },
                    onStateChanged = { updated, genId ->
                        if (activeGenerationByDownload[updated.id] != genId) return@executeDownload
                        stateMutex.withLock {
                            if (activeGenerationByDownload[updated.id] != genId) return@withLock
                            updateItemLocked(updated.id) { updated }
                            recomputeSummaryLocked()
                            persistLocked()
                        }
                    },
                    onPublishCheckpointSync = { updated, genId ->
                        // Strictly non-reentrant leaf persistence (Level 4 only; never acquires stateMutex)
                        if (activeGenerationByDownload[updated.id] != genId) {
                            return@executeDownload Result.failure(GenerationClosedException())
                        }
                        val ds = store ?: return@executeDownload Result.success(Unit)
                        val snapshotList = _items.value.map { if (it.id == updated.id) updated else it }
                        runCatching {
                            ds.writePayloadSync(DownloadStorePayload(items = snapshotList))
                            _items.update { cur -> cur.map { if (it.id == updated.id) updated else it } }
                        }
                    },
                    onProgress = { snap, genId ->
                        if (activeGenerationByDownload[snap.id] != genId) return@executeDownload
                        _progressMap.update { it + (snap.id to snap) }
                        val sumSpeed = _progressMap.value.values.sumOf { it.speedBps }
                        _summary.update { it.copy(totalSpeedBps = sumSpeed) }
                    },
                )
                if (result.status == DownloadStatus.COMPLETED && DownloadSettings.state.value.notificationsEnabled) {
                    DownloadService.postCompletedNotification(context, result.fileName)
                }
            } finally {
                activeJobs.remove(item.id)
                activeGenerationByDownload.remove(item.id)
                _progressMap.update { it - item.id }
                scheduleNext(context)
            }
        }
        activeJobs[item.id] = job
    }

    private fun updateItemLocked(id: String, transform: (DownloadItem) -> DownloadItem) {
        _items.value = _items.value.map { if (it.id == id) transform(it) else it }
    }

    private fun recomputeSummaryLocked() {
        val list = _items.value
        val active = list.count { it.isActive }
        val queued = list.count { it.status == DownloadStatus.QUEUED }
        val paused = list.count { it.status == DownloadStatus.PAUSED }
        val failed = list.count { it.status == DownloadStatus.FAILED }
        val completed = list.count { it.status == DownloadStatus.COMPLETED }
        val speed = if (active > 0) _progressMap.value.values.sumOf { it.speedBps } else 0L
        _summary.value = DownloadSummaryState(
            activeCount = active,
            queuedCount = queued,
            pausedCount = paused,
            failedCount = failed,
            completedCount = completed,
            totalSpeedBps = speed,
        )
    }

    private suspend fun persistLocked() {
        val ds = store ?: return
        runCatching { ds.save(_items.value) }
    }

    private fun resumeTransientFailures(context: Context) {
        scope.launch {
            var changed = false
            stateMutex.withLock {
                _items.value = _items.value.map { item ->
                    val transient = item.status == DownloadStatus.FAILED &&
                        item.errorCode in listOf(
                            DownloadErrorCode.OFFLINE,
                            DownloadErrorCode.NETWORK_ERROR,
                            DownloadErrorCode.TIMEOUT,
                        )
                    if (transient) {
                        changed = true
                        item.copy(
                            status = DownloadStatus.QUEUED,
                            errorCode = null,
                            errorMessage = null,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    } else item
                }
                if (changed) {
                    recomputeSummaryLocked()
                    persistLocked()
                }
            }
            if (changed) scheduleNext(context)
        }
    }

    private fun syncServiceState() {
        val ctx = appContext ?: return
        if (activeJobs.isEmpty() && !_summary.value.hasActiveWork) {
            DownloadService.stop(ctx)
        }
    }

    private fun registerNetworkMonitor(context: Context) {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        isUnmeteredNetwork = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        currentNetworkKind = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> NetworkKind.WIFI
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> NetworkKind.CELLULAR
            else -> NetworkKind.UNKNOWN
        }

        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (DownloadSettings.state.value.autoRetryAndResume) {
                        resumeTransientFailures(context)
                    }
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val unmetered = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    val changed = unmetered != isUnmeteredNetwork
                    isUnmeteredNetwork = unmetered
                    currentNetworkKind = when {
                        networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.WIFI
                        networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkKind.CELLULAR
                        else -> NetworkKind.UNKNOWN
                    }
                    if (changed && unmetered) {
                        scheduleNext(context)
                    }
                }
            })
        }
    }
}
