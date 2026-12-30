package com.cronosmanager.app.viewmodel

import java.nio.file.Files
import java.io.IOException
import kotlinx.coroutines.CancellationException
import com.cronosmanager.app.util.isPotentialMisnamedArchive
import com.cronosmanager.app.util.isDedicatedZipContainer
import com.cronosmanager.app.util.hasArchiveSignature
import java.util.concurrent.atomic.AtomicBoolean
import com.cronosmanager.app.data.Compressor
import com.cronosmanager.app.data.CompressionLevel
import com.cronosmanager.app.data.ArchivePickClip
import com.cronosmanager.app.data.ArchiveFormat
import com.cronosmanager.app.data.ArchiveClipboard
import com.cronosmanager.app.util.RollingEta
import com.cronosmanager.app.data.ExtractEntryConfig
import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.os.storage.StorageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cronosmanager.app.data.ArchiveConfig
import com.cronosmanager.app.data.ArchiveRepository
import com.cronosmanager.app.data.BrowserMode
import com.cronosmanager.app.data.BrowserState
import com.cronosmanager.app.data.CheckConfig
import com.cronosmanager.app.data.CheckData
import com.cronosmanager.app.data.CronosSettings
import com.cronosmanager.app.data.DEFAULT_KEEP_FREE
import com.cronosmanager.app.data.DetailsState
import com.cronosmanager.app.data.EngineException
import com.cronosmanager.app.data.ExtractConfig
import com.cronosmanager.app.data.ExtractSummary
import com.cronosmanager.app.data.ExtractionState
import com.cronosmanager.app.data.FileItem
import com.cronosmanager.app.data.FileListing
import com.cronosmanager.app.data.HistoryEntry
import com.cronosmanager.app.data.HistoryStore
import com.cronosmanager.app.data.NativeEvent
import com.cronosmanager.app.data.PasswordRequest
import com.cronosmanager.app.data.PinnedLocation
import com.cronosmanager.app.data.PinnedStorage
import com.cronosmanager.app.data.RestoreConfig
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.data.SalvageConfig
import com.cronosmanager.app.data.SalvageResult
import com.cronosmanager.app.data.SettingsStore
import com.cronosmanager.app.data.SetupOptions
import com.cronosmanager.app.data.StorageRoot
import com.cronosmanager.app.data.TestState
import com.cronosmanager.app.data.UiEffect
import com.cronosmanager.app.util.hasStorageAccess
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CronosViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ArchiveRepository()
    private val convertPacking = AtomicBoolean(false)
    private val settingsStore = SettingsStore(application)
    private val historyStore = HistoryStore(application)

    var settings by mutableStateOf(settingsStore.load())
        private set

    var history by mutableStateOf(historyStore.load())
        private set

    var pinned by mutableStateOf(PinnedStorage.list(application))
        private set

    var isChecking by mutableStateOf(false)
        private set

    var lastCheckFailure by mutableStateOf<Pair<String, String>?>(null)
        private set

    fun clearCheckFailure() {
        lastCheckFailure = null
    }

    var isRefreshingPlan by mutableStateOf(false)
        private set

    var currentCheck by mutableStateOf<CheckData?>(null)
        private set

    var options by mutableStateOf(SetupOptions())
        private set

    val engineAvailable: Boolean
        get() = repository.isEngineAvailable()

    private var lastPassword: String? = null
    private var pendingCheck: CheckConfig? = null
    private var pendingExtract: ExtractConfig? = null
    private var activeExtractConfig: ExtractConfig? = null
    private val rollingEta = RollingEta()

    private val _effects = MutableSharedFlow<UiEffect>(extraBufferCapacity = 16)
    val effects = _effects.asSharedFlow()

    private val _browser = MutableStateFlow(BrowserState())
    val browser = _browser.asStateFlow()

    private val _extraction = MutableStateFlow(ExtractionState())
    val extraction = _extraction.asStateFlow()

    private val _test = MutableStateFlow(TestState())
    val test = _test.asStateFlow()

    private val _details = MutableStateFlow(DetailsState())
    val details = _details.asStateFlow()

    fun addPinnedTree(label: String, treeUri: Uri, packageName: String?): String? {
        val items = SafStorage.list(getApplication(), treeUri)
            ?: return "Cronos Manager could not open that folder. Try another storage app."
        val name = label.trim().ifBlank {
            SafStorage.displayName(getApplication(), treeUri)?.takeIf { it.isNotBlank() }
                ?: items.firstOrNull()?.name
                ?: "Storage"
        }
        PinnedStorage.add(getApplication(), name, treeUri, packageName)
        refreshPinned()
        return null
    }

    fun addPinnedPath(label: String, path: String, packageName: String? = null) {
        val clean = path.trim().trimEnd('/')
        if (clean.isBlank()) return
        val name = label.trim().ifBlank { File(clean).name.ifBlank { clean } }
        PinnedStorage.addRoot(getApplication(), name, clean, packageName)
        refreshPinned()
    }

    fun removePinned(item: PinnedLocation) {
        PinnedStorage.remove(getApplication(), item)
        refreshPinned()
    }

    private fun refreshPinned() {
        pinned = PinnedStorage.list(getApplication())
    }

    fun checkArchive(path: String, password: String? = null) {
        lastPassword = password
        pendingCheck = null
        val defaultOutput = defaultOutputForArchive(path)
        val config = CheckConfig(
            archive = path,
            output = defaultOutput,
            keepArchive = settings.keepArchiveByDefault,
            keepFree = settings.keepFreeBytes,
            password = password,
        )
        performCheck(config, navigate = true, full = true, remember = true)
    }

    private fun defaultOutputForArchive(path: String): String? {
        val cacheRoot = getApplication<Application>().cacheDir.absolutePath
        val isPrivateCache = path.startsWith(cacheRoot) ||
            path.startsWith("/data/user/") ||
            path.startsWith("/data/data/")
        if (!isPrivateCache) return null
        val rawName = File(path).name.replace(Regex("^\\d{10,}_"), "")
        val baseName = rawName.substringBeforeLast('.').ifBlank { "Extracted" }
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        return File(downloads, baseName).absolutePath
    }

    fun retryPassword(password: String) {
        val extract = pendingExtract
        if (extract != null) {
            pendingExtract = null
            lastPassword = password
            val retry = extract.copy(password = password)
            activeExtractConfig = retry
            beginExtraction(retry)
            _effects.tryEmit(UiEffect.ExtractionStarted)
            return
        }
        val config = pendingCheck ?: return
        pendingCheck = null
        performCheck(config.copy(password = password), navigate = true, full = true, remember = true)
    }

    fun cancelPassword() {
        pendingCheck = null
        pendingExtract = null
    }

    fun recheckCurrent() {
        val check = currentCheck ?: return
        val config = CheckConfig(
            archive = check.archive,
            output = check.output,
            keepArchive = options.keepArchive,
            keepFree = options.keepFree,
            password = lastPassword,
        )
        performCheck(config, navigate = true, full = true)
    }

    private fun performCheck(
        config: CheckConfig,
        navigate: Boolean,
        full: Boolean,
        remember: Boolean = false,
    ) {
        viewModelScope.launch {
            if (full) { isChecking = true; lastCheckFailure = null } else isRefreshingPlan = true
            try {
                val data = withContext(Dispatchers.IO) { repository.check(config) }
                currentCheck = data
                lastPassword = config.password
                pendingCheck = null
                options = SetupOptions(
                    keepArchive = if (data.resuming) data.resumeKeepsArchive else config.keepArchive,
                    replaceMode = if (remember) "none" else options.replaceMode,
                    verifyFirst = if (remember) settings.verifyFirstByDefault else options.verifyFirst,
                    keepFree = config.keepFree,
                    skipDamaged = if (remember) false else options.skipDamaged,
                    nameEncoding = config.nameEncoding ?: data.detectedEncoding,
                )
                if (remember) recordHistory(data, "Checked")
                if (navigate) {
                    if (!data.plan.fits && !data.orphan) {
                        _effects.tryEmit(UiEffect.NoSpace(data))
                    } else {
                        _effects.tryEmit(UiEffect.OpenSetup(data))
                    }
                }
            } catch (error: EngineException) {
                when (error.code) {
                    "PASSWORD_NEEDED" -> {
                        pendingCheck = config.copy(password = null)
                        _effects.tryEmit(UiEffect.PasswordNeeded(wrong = false))
                    }
                    "WRONG_PASSWORD" -> {
                        pendingCheck = config
                        _effects.tryEmit(UiEffect.PasswordNeeded(wrong = true))
                    }
                    else -> {
                        val msg = error.message.ifBlank { "This file can't be viewed as an archive." }
                        lastCheckFailure = config.archive to msg
                        _effects.tryEmit(UiEffect.Message(msg))
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val msg = error.message?.takeIf { it.isNotBlank() } ?: "This file can't be viewed as an archive."
                lastCheckFailure = config.archive to msg
                _effects.tryEmit(UiEffect.Message(msg))
            } finally {
                if (full) isChecking = false else isRefreshingPlan = false
            }
        }
    }

    fun updateOptions(newOptions: SetupOptions) {
        options = newOptions
        val check = currentCheck ?: return
        if (check.orphan) return
        val config = CheckConfig(
            archive = check.archive,
            output = check.output,
            keepArchive = newOptions.keepArchive,
            keepFree = newOptions.keepFree,
            password = lastPassword,
            nameEncoding = newOptions.nameEncoding,
        )
        performCheck(config, navigate = false, full = false)
    }

    fun updateReplaceMode(mode: String) {
        options = options.copy(replaceMode = mode)
    }

    fun updateSkipDamaged(skip: Boolean) {
        options = options.copy(skipDamaged = skip)
    }

    fun updateNameEncoding(encoding: String?) {
        val clean = encoding?.takeIf { it.isNotBlank() && !it.equals("auto", ignoreCase = true) }
        options = options.copy(nameEncoding = clean)
        val check = currentCheck ?: return
        if (check.orphan || check.resuming) return
        val config = CheckConfig(
            archive = check.archive,
            output = check.output,
            keepArchive = options.keepArchive,
            keepFree = options.keepFree,
            password = lastPassword,
            nameEncoding = clean,
        )
        performCheck(config, navigate = false, full = false)
        refreshDetails()
    }

    fun extractSelectedEntries(entries: List<String>) {
        val check = currentCheck ?: return
        if (_extraction.value.running || entries.isEmpty()) return
        val config = ExtractConfig(
            archive = check.archive,
            output = check.output,
            keepArchive = true,
            replace = if (options.replaceMode == "none") "both" else options.replaceMode,
            verifyFirst = false,
            keepFree = options.keepFree,
            password = lastPassword,
            nameEncoding = options.nameEncoding,
            skipDamaged = options.skipDamaged,
            only = entries,
        )
        activeExtractConfig = config
        beginExtraction(config)
        _effects.tryEmit(UiEffect.ExtractionStarted)
    }

    fun copyEntriesToClipboard(entries: List<String>) {
        val check = currentCheck ?: return
        if (entries.isEmpty()) return
        ArchiveClipboard.set(
            archivePath = check.archive,
            archiveName = check.displayName.ifBlank { File(check.archive).name },
            password = lastPassword,
            nameEncoding = options.nameEncoding,
            entries = entries,
        )
    }

    /** Extracts entries previously copied from an archive into [destDir] without modifying the source archive. */
    fun pasteArchiveClip(
        clip: ArchivePickClip,
        destDir: String,
        onResult: (Result<Int>) -> Unit,
    ) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    if (_extraction.value.running) {
                        throw IllegalStateException("Wait for the active extraction to finish before pasting.")
                    }
                    val config = ExtractConfig(
                        archive = clip.archivePath,
                        output = destDir,
                        keepArchive = true,
                        replace = "both",
                        verifyFirst = false,
                        keepFree = 64L * 1024L * 1024L,
                        password = clip.password,
                        nameEncoding = clip.nameEncoding,
                        only = clip.entries,
                    )
                    repository.extract(config) {}
                    clip.entries.size
                }
            }
            onResult(res)
        }
    }

    /**
     * Low-storage in-place archive converter: extracts the current archive in-place into a hidden
     * work folder (freeing the original archive as it goes), then shrink-in-place packs the folder
     * into a new ZIP or RAR5 archive and removes the empty work folder.
     */
    fun convertArchiveInPlace(targetFormat: ArchiveFormat) {
        val check = currentCheck ?: return
        if (_extraction.value.running || check.orphan || check.resuming) return
        if (targetFormat != ArchiveFormat.Zip && targetFormat != ArchiveFormat.Rar) return
        val srcFile = File(check.archive)
        val parentDir = srcFile.parentFile ?: return
        val stem = srcFile.name
            .removeSuffix(".tar.gz")
            .removeSuffix(".tar.bz2")
            .removeSuffix(".tar.xz")
            .removeSuffix(".tar.zst")
            .substringBeforeLast('.')
            .ifBlank { "Converted" }
        val outFile = ArchiveConvertPlanner.uniqueConvertOutput(parentDir, stem, targetFormat.extension)
        val workDir = File(parentDir, ".cronos-convert-${System.currentTimeMillis()}")
        rollingEta.reset(SystemClock.elapsedRealtime())
        _extraction.value = ExtractionState(
            running = true,
            archive = check.archive,
            phase = "extracting",
            message = "Step 1/2: Extracting to convert to ${targetFormat.label}…",
            total = check.totalSize,
            archiveSize = check.archiveSize,
            startedAt = SystemClock.elapsedRealtime(),
            output = parentDir.absolutePath,
            keepArchive = true,
            logs = listOf("Converting ${srcFile.name} → ${outFile.name}."),
        )
        _effects.tryEmit(UiEffect.ExtractionStarted)

        viewModelScope.launch(Dispatchers.IO) {
            var keepOriginalDuringExtract = true
            var step1Finished = false
            try {
                if (!workDir.isDirectory && !workDir.mkdirs()) {
                    throw IOException("Could not create temporary conversion folder in ${parentDir.name}.")
                }
                val zipInPlaceSupported = targetFormat == ArchiveFormat.Zip &&
                    Compressor.supportsZipInPlace(workDir.absolutePath, parentDir.absolutePath)
                val availableBytes = runCatching { parentDir.usableSpace }.getOrDefault(0L)
                val convertPlan = ArchiveConvertPlanner.planConversion(
                    format = targetFormat,
                    totalUnpackedBytes = check.totalSize,
                    archiveBytes = check.archiveSize,
                    availableBytes = availableBytes,
                    keepFree = options.keepFree,
                    zipInPlaceSupported = zipInPlaceSupported,
                )
                if (!convertPlan.canProceed) {
                    workDir.delete()
                    throw IllegalStateException(
                        convertPlan.refusalReason ?: "Not enough free space to safely convert ${srcFile.name}.",
                    )
                }
                keepOriginalDuringExtract = convertPlan.keepOriginalDuringExtract
                withContext(Dispatchers.Main) {
                    _extraction.update { it.copy(keepArchive = keepOriginalDuringExtract) }
                    if (keepOriginalDuringExtract) {
                        appendLog("Preserving ${srcFile.name} until ${outFile.name} is verified.")
                    }
                }

                val extractCfg = ExtractConfig(
                    archive = check.archive,
                    output = workDir.absolutePath,
                    keepArchive = keepOriginalDuringExtract,
                    replace = "replace",
                    verifyFirst = false,
                    keepFree = options.keepFree,
                    password = lastPassword,
                    nameEncoding = options.nameEncoding,
                    skipDamaged = options.skipDamaged,
                )
                val extSummary = repository.extract(extractCfg) { event ->
                    handleExtractionEvent(event)
                }
                if (extSummary.paused) {
                    if (keepOriginalDuringExtract) {
                        workDir.deleteRecursively()
                    }
                    withContext(Dispatchers.Main) {
                        _extraction.update {
                            it.copy(
                                running = false,
                                paused = true,
                                cancelling = false,
                                phase = "paused",
                                message = if (keepOriginalDuringExtract) {
                                    "Conversion paused. Original archive is untouched."
                                } else {
                                    "Conversion paused during extraction. Progress is saved."
                                },
                            )
                        }
                    }
                    return@launch
                }
                step1Finished = true

                val packMessage = if (targetFormat == ArchiveFormat.Rar || zipInPlaceSupported) {
                    "Step 2/2: Packing into ${outFile.name}…"
                } else {
                    "Step 2/2: Packing & verifying ${outFile.name}…"
                }
                withContext(Dispatchers.Main) {
                    rollingEta.reset(SystemClock.elapsedRealtime())
                    _extraction.update {
                        it.copy(
                            phase = "extracting",
                            message = packMessage,
                            done = 0L,
                            speed = 0.0,
                        )
                    }
                    appendLog("Step 1 finished. Packing into ${outFile.name}…")
                }

                // Only pass workDir itself when HatchZip's true in-place ZIP packer will strip its root;
                // otherwise pass workDir's direct children so the output archive has clean root entries.
                val useZipInPlaceRoot = targetFormat == ArchiveFormat.Zip &&
                    !keepOriginalDuringExtract &&
                    zipInPlaceSupported
                val packInputs = if (useZipInPlaceRoot) {
                    listOf(workDir.absolutePath)
                } else {
                    workDir.listFiles()?.map { it.absolutePath }.orEmpty().ifEmpty { listOf(workDir.absolutePath) }
                }
                convertPacking.set(true)
                val packResult = try {
                    Compressor.compressAdvanced(
                        output = outFile.absolutePath,
                        inputs = packInputs,
                        format = targetFormat,
                        level = CompressionLevel.Normal,
                        keepSources = keepOriginalDuringExtract,
                        keepFree = options.keepFree,
                        onProgress = { p ->
                            val now = SystemClock.elapsedRealtime()
                            val spd = rollingEta.update(p.done, now)
                            _extraction.update { st ->
                                st.copy(
                                    done = p.done,
                                    total = p.total.coerceAtLeast(1L),
                                    speed = spd,
                                    currentFile = p.current ?: st.currentFile,
                                )
                            }
                        },
                    )
                } finally {
                    convertPacking.set(false)
                }
                packResult.getOrThrow()
                if (!outFile.isFile) {
                    throw IOException("Converted archive ${outFile.name} was not created.")
                }
                if (workDir.exists()) {
                    workDir.deleteRecursively()
                }
                if (keepOriginalDuringExtract && srcFile.exists()) {
                    val srcCanon = runCatching { srcFile.canonicalPath }.getOrNull()
                    val outCanon = runCatching { outFile.canonicalPath }.getOrNull()
                    if (srcCanon != null && srcCanon != outCanon) {
                        srcFile.delete()
                    }
                }
                withContext(Dispatchers.Main) {
                    _extraction.update {
                        it.copy(
                            running = false,
                            success = true,
                            paused = false,
                            cancelling = false,
                            phase = "complete",
                            message = "Converted cleanly to ${outFile.name}.",
                            done = it.total,
                            output = parentDir.absolutePath,
                        )
                    }
                    appendLog("Conversion complete: ${outFile.absolutePath}")
                }
            } catch (error: CancellationException) {
                ArchiveConvertPlanner.cleanupAfterConvertFailure(
                    workDir = workDir,
                    parentDir = parentDir,
                    stem = stem,
                    originalPreserved = keepOriginalDuringExtract,
                    extractionCompleted = step1Finished,
                )
                throw error
            } catch (error: Exception) {
                val preservedFolder = ArchiveConvertPlanner.cleanupAfterConvertFailure(
                    workDir = workDir,
                    parentDir = parentDir,
                    stem = stem,
                    originalPreserved = keepOriginalDuringExtract,
                    extractionCompleted = step1Finished,
                )
                val baseMsg = error.message ?: "Conversion stopped before finishing."
                val fullMsg = if (preservedFolder != null) {
                    "$baseMsg Extracted files were preserved in $preservedFolder."
                } else {
                    baseMsg
                }
                withContext(Dispatchers.Main) {
                    _extraction.update {
                        it.copy(
                            running = false,
                            cancelling = false,
                            phase = "error",
                            errorCode = "CONVERT_FAILED",
                            errorMessage = fullMsg,
                        )
                    }
                    appendLog(fullMsg)
                }
            }
        }
    }

    fun extractEntryToCache(
        archivePath: String,
        entryPath: String,
        onResult: (Result<File>) -> Unit,
    ) {
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val previewDir = File(getApplication<Application>().cacheDir, "archive_preview").apply { mkdirs() }
                    val extracted = repository.extractEntry(
                        ExtractEntryConfig(
                            archive = archivePath,
                            entry = entryPath,
                            destDir = previewDir.absolutePath,
                            password = lastPassword,
                            nameEncoding = options.nameEncoding,
                        ),
                    )
                    File(extracted.path)
                }
            }
            onResult(res)
        }
    }

    fun applyOutputFolder(path: String) {
        val check = currentCheck ?: return
        val config = CheckConfig(
            archive = check.archive,
            output = path,
            keepArchive = options.keepArchive,
            keepFree = options.keepFree,
            password = lastPassword,
        )
        performCheck(config, navigate = false, full = false)
    }

    fun startExtraction() {
        val check = currentCheck ?: return
        if (_extraction.value.running) return
        val config = ExtractConfig(
            archive = check.archive,
            output = check.output,
            keepArchive = options.keepArchive,
            replace = options.replaceMode,
            verifyFirst = options.verifyFirst,
            keepFree = options.keepFree,
            password = lastPassword,
            nameEncoding = options.nameEncoding,
            skipDamaged = options.skipDamaged,
        )
        activeExtractConfig = config
        beginExtraction(config)
        _effects.tryEmit(UiEffect.ExtractionStarted)
    }

    fun resumeExtraction() {
        val config = activeExtractConfig ?: return
        if (_extraction.value.running) return
        beginExtraction(config)
        _effects.tryEmit(UiEffect.ExtractionStarted)
    }

    private fun beginExtraction(config: ExtractConfig) {
        val check = currentCheck
        rollingEta.reset(SystemClock.elapsedRealtime())
        _extraction.value = ExtractionState(
            running = true,
            archive = config.archive,
            extractedCount = 0,
            phase = "preparing",
            message = "Opening the archive and checking the space plan",
            total = check?.totalSize ?: 0L,
            committed = check?.committedLen ?: 0L,
            archiveSize = check?.archiveSize ?: 0L,
            startedAt = SystemClock.elapsedRealtime(),
            output = config.output ?: check?.output ?: "",
            keepArchive = config.keepArchive,
            logs = listOf("Preparing extraction. Nothing has been changed yet."),
        )
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val summary = repository.extract(config) { event ->
                    handleExtractionEvent(event)
                }
                withContext(Dispatchers.Main) {
                    if (summary.paused) {
                        _extraction.update {
                            it.copy(
                                running = false,
                                paused = true,
                                cancelling = false,
                                phase = "paused",
                                message = "Paused. Progress is saved.",
                            )
                        }
                    } else {
                        _extraction.update {
                            it.copy(
                                running = false,
                                success = true,
                                paused = false,
                                cancelling = false,
                                phase = "complete",
                                message = if (summary.kept) {
                                    "Extraction complete. The archive was kept."
                                } else {
                                    "Extraction complete. The archive was removed."
                                },
                                done = it.total,
                                summary = summary,
                                output = summary.output,
                            )
                        }
                        recordExtraction(summary, config)
                    }
                }
            } catch (error: EngineException) {
                if (error.code == "PASSWORD_NEEDED" || error.code == "WRONG_PASSWORD") {
                    withContext(Dispatchers.Main) {
                        pendingExtract = config
                        _extraction.value = ExtractionState()
                        _effects.tryEmit(
                            UiEffect.PasswordNeeded(wrong = error.code == "WRONG_PASSWORD"),
                        )
                    }
                    return@launch
                }
                withContext(Dispatchers.Main) {
                    _extraction.update {
                        it.copy(
                            running = false,
                            cancelling = false,
                            phase = if (error.code == "NO_SPACE") "space" else "error",
                            errorCode = error.code,
                            errorMessage = error.message,
                        )
                    }
                    appendLog(error.message)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                withContext(Dispatchers.Main) {
                    _extraction.update {
                        it.copy(
                            running = false,
                            cancelling = false,
                            phase = "error",
                            errorCode = "FAILED",
                            errorMessage = error.message ?: "The extraction failed.",
                        )
                    }
                }
            }
        }
    }

    private fun handleExtractionEvent(event: NativeEvent) {
        when (event.type) {
            "phase" -> {
                _extraction.update {
                    it.copy(
                        phase = event.phase ?: it.phase,
                        message = event.message ?: it.message,
                    )
                }
                event.message?.let { message ->
                    if (event.phase != "extracting") appendLog(message)
                }
            }
            "log" -> event.message?.let { appendLog(it) }
            "file" -> event.current?.let { file ->
                _extraction.update { state ->
                    val nextCount = if (file != state.currentFile) state.extractedCount + 1 else state.extractedCount
                    state.copy(currentFile = file, extractedCount = nextCount)
                }
            }
            "commit" -> {
                _extraction.update {
                    it.copy(
                        committed = event.committed ?: it.committed,
                        archiveSize = event.archiveSize ?: it.archiveSize,
                    )
                }
            }
            "progress" -> {
                val now = SystemClock.elapsedRealtime()
                _extraction.update { state ->
                    val done = event.done ?: state.done
                    val total = event.total ?: state.total
                    val speed = rollingEta.update(done, now)
                    state.copy(
                        done = done,
                        total = total,
                        speed = speed,
                        phase = event.phase ?: state.phase,
                    )
                }
            }
        }
    }

    private fun appendLog(message: String) {
        _extraction.update { state ->
            state.copy(logs = (state.logs + message).takeLast(140))
        }
    }

    fun cancelExtraction() {
        val state = _extraction.value
        if (!state.running || state.cancelling) return
        _extraction.update {
            it.copy(
                cancelling = true,
                phase = "pausing",
                message = "Finishing the current batch before pausing",
            )
        }
        appendLog("Pause requested. The current batch is finished safely, then progress is saved.")
        repository.cancel()
        if (convertPacking.get()) Compressor.cancel()
    }

    fun adoptUntrackedAndResume(archivePath: String) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { repository.adoptJournal(archivePath) }
                appendLog("Adopted existing extraction progress. Resuming safely…")
                if (currentCheck != null) startExtraction() else checkArchive(archivePath)
            } catch (error: EngineException) {
                _effects.tryEmit(UiEffect.Message(error.message))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _effects.tryEmit(UiEffect.Message(error.message ?: "Could not adopt existing extraction."))
            }
        }
    }

    fun restoreArchive() {
        val check = currentCheck ?: return
        val config = RestoreConfig(
            archive = check.archive,
            output = check.output.takeIf { value -> value.isNotBlank() },
        )
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { repository.restore(config) }
                currentCheck = null
                _effects.tryEmit(
                    UiEffect.RestoreCompleted(
                        "Archive restored. ${result.entries} entries remain in a standard archive.",
                    ),
                )
            } catch (error: EngineException) {
                _effects.tryEmit(UiEffect.Message(error.message))
            }
        }
    }

    fun openDetails() {
        val check = currentCheck ?: return
        _details.value = DetailsState(loading = true)
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    repository.list(ArchiveConfig(check.archive, lastPassword, options.nameEncoding))
                }
                _details.value = DetailsState(list = list)
            } catch (error: EngineException) {
                _details.value = DetailsState(error = error.message)
            }
        }
    }

    fun refreshDetails() {
        openDetails()
    }

    fun testArchive() {
        val check = currentCheck ?: return
        if (_test.value.running) return
        _test.value = TestState(running = true, total = check.archiveSize)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val summary = repository.test(
                    ArchiveConfig(check.archive, lastPassword, options.nameEncoding),
                ) { event ->
                    when (event.type) {
                        "progress" -> _test.update {
                            it.copy(
                                done = event.done ?: it.done,
                                total = event.total ?: it.total,
                            )
                        }
                        "phase" -> event.message?.let { message ->
                            _test.update { it.copy(message = message) }
                        }
                        "log" -> event.message?.let { message ->
                            _test.update { it.copy(message = message) }
                        }
                    }
                }
                _test.value = TestState(
                    running = false,
                    done = summary.bytes,
                    total = summary.bytes,
                    passed = true,
                    message = "Every entry passed its checksum.",
                )
            } catch (error: EngineException) {
                _test.value = TestState(
                    running = false,
                    passed = false,
                    error = error.message,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _test.value = TestState(
                    running = false,
                    passed = false,
                    error = error.message ?: "The test failed.",
                )
            }
        }
    }

    fun clearTest() {
        _test.value = TestState()
    }

    fun enterBrowser(mode: BrowserMode, start: String? = null) {
        val roots = storageRoots()
        val initial = start
            ?: when (mode) {
                BrowserMode.Archive -> currentCheck?.archive
                    ?.let { File(it).parent }
                    ?: roots.firstOrNull()?.path
                BrowserMode.Folder -> currentCheck?.output
                    ?: roots.firstOrNull()?.path
            }
            ?: ""
        _browser.value = _browser.value.copy(mode = mode, roots = roots)
        val directory = if (File(initial).isDirectory) initial else roots.firstOrNull()?.path ?: ""
        loadDirectory(directory)
    }

    fun navigateBrowser(path: String) {
        loadDirectory(path)
    }

    fun browserUp() {
        _browser.value.parent?.let { loadDirectory(it) }
    }

    private fun loadDirectory(path: String) {
        if (path.isBlank()) return
        val mode = _browser.value.mode
        viewModelScope.launch {
            _browser.update { it.copy(current = path, loading = true, error = null) }
            val items = withContext(Dispatchers.IO) { listFiles(path, mode) }
            _browser.update {
                it.copy(
                    loading = false,
                    items = items ?: emptyList(),
                    error = if (items == null) {
                        "This folder cannot be read. Grant storage access or choose another folder."
                    } else {
                        null
                    },
                )
            }
        }
    }

    private fun listFiles(path: String, mode: BrowserMode): List<FileItem>? {
        return FileListing.listLocal(path)?.filter { child ->
            if (mode == BrowserMode.Folder) {
                child.directory
            } else {
                child.directory ||
                    child.archive ||
                    (!isDedicatedZipContainer(child.name) &&
                        isPotentialMisnamedArchive(child.name) &&
                        hasArchiveSignature(File(child.path)))
            }
        }
    }

    private fun storageRoots(): List<StorageRoot> {
        val context = getApplication<Application>()
        val roots = mutableListOf<StorageRoot>()
        val external = Environment.getExternalStorageDirectory()
        external?.let { roots.add(StorageRoot("Internal", it.absolutePath)) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.getSystemService(StorageManager::class.java)?.storageVolumes
                ?.filter { it.state == Environment.MEDIA_MOUNTED }
                ?.forEach { volume ->
                    val path = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        volume.directory?.absolutePath
                    } else {
                        null
                    }
                    if (!path.isNullOrBlank()) {
                        val label = volume.getDescription(context).ifBlank {
                            if (volume.isRemovable) "External Storage" else "Storage"
                        }
                        roots.add(StorageRoot(label, path))
                    }
                }
        }
        val downloads = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS,
        )
        if (downloads != null && downloads.absolutePath != external?.absolutePath) {
            roots.add(StorageRoot("Downloads", downloads.absolutePath))
        }
        context.getExternalFilesDir(null)?.let {
            roots.add(StorageRoot("App", it.absolutePath))
        }
        return roots.distinctBy { it.path }
    }

    fun refreshBrowserAfterPermission() {
        if (!hasStorageAccess(getApplication())) return
        val state = _browser.value
        if (state.items.isEmpty() || state.error != null) {
            val path = state.current.ifBlank {
                state.roots.firstOrNull()?.path ?: ""
            }
            if (path.isNotBlank()) loadDirectory(path)
        }
    }

    fun updateSettings(newSettings: CronosSettings) {
        settings = newSettings
        settingsStore.save(newSettings)
    }

    fun clearHistory() {
        historyStore.clear()
        history = emptyList()
    }

    private fun recordHistory(data: CheckData, status: String) {
        val entry = HistoryEntry(
            path = data.archive,
            name = data.displayName,
            format = data.format,
            timestamp = System.currentTimeMillis(),
            status = status,
        )
        history = historyStore.add(entry)
    }

    private fun recordExtraction(summary: ExtractSummary, config: ExtractConfig) {
        val check = currentCheck
        val entry = HistoryEntry(
            path = summary.archive.ifBlank { check?.archive ?: config.archive },
            name = check?.displayName ?: File(summary.archive.ifBlank { config.archive }).name,
            format = check?.format ?: "",
            timestamp = System.currentTimeMillis(),
            status = if (summary.kept) "Extracted (kept)" else "Extracted",
        )
        history = historyStore.add(entry)
    }

    fun resetExtraction() {
        activeExtractConfig = null
        _extraction.value = ExtractionState()
    }

    fun dismissNoSpace() = Unit

    fun defaultKeepFree(): Long = settings.keepFreeBytes.takeIf { it > 0 } ?: DEFAULT_KEEP_FREE

    companion object {
        fun passwordRequest(wrong: Boolean) = PasswordRequest(wrong)
    }

    fun salvageZip(
        path: String,
        onDone: (SalvageResult) -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    repository.salvage(
                        SalvageConfig(
                            archive = path,
                            output = defaultOutputForArchive(path),
                            keepFree = settings.keepFreeBytes,
                        ),
                    )
                }
                onDone(res)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onError(error.message ?: "Could not salvage this ZIP archive.")
            }
        }
    }
}

internal data class ArchiveConvertPlan(
    val canProceed: Boolean,
    val keepOriginalDuringExtract: Boolean,
    val refusalReason: String? = null,
)

internal object ArchiveConvertPlanner {
    private fun existsOrSymlink(file: File): Boolean =
        file.exists() || Files.isSymbolicLink(file.toPath())

    private fun saturatingAdd(a: Long, b: Long): Long {
        if (a <= 0L) return b.coerceAtLeast(0L)
        if (b <= 0L) return a
        return if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b
    }

    /** Picks a unique non-conflicting archive destination without ever colliding with an existing file or symlink. */
    fun uniqueConvertOutput(parentDir: File, stem: String, extension: String): File {
        val base = File(parentDir, stem + extension)
        if (!existsOrSymlink(base)) return base
        val converted = File(parentDir, "${stem}_converted$extension")
        if (!existsOrSymlink(converted)) return converted
        var n = 2
        while (n < 10_000) {
            val candidate = File(parentDir, "${stem}_converted_$n$extension")
            if (!existsOrSymlink(candidate)) return candidate
            n++
        }
        return File(parentDir, "${stem}_converted_${System.currentTimeMillis()}$extension")
    }

    /**
     * Plans archive conversion safety-first:
     * - Preserves the original archive until Step 2 verifies & commits the output whenever space allows.
     * - Refuses ZIP conversion up front if storage cannot fit Step 2 on filesystems without ZIP shrink-in-place,
     *   so Step 1 never consumes the original archive before a guaranteed Step 2 out-of-space failure.
     */
    fun planConversion(
        format: ArchiveFormat,
        totalUnpackedBytes: Long,
        archiveBytes: Long,
        availableBytes: Long,
        keepFree: Long,
        zipInPlaceSupported: Boolean,
    ): ArchiveConvertPlan {
        val unpacked = totalUnpackedBytes.coerceAtLeast(0L)
        val packed = archiveBytes.coerceAtLeast(0L)
        val avail = availableBytes.coerceAtLeast(0L)
        val reserve = keepFree.coerceAtLeast(0L)

        // Enough room to keep original archive untouched throughout extraction + packing
        val preserveNeed = saturatingAdd(saturatingAdd(unpacked, unpacked), reserve)
        if (avail >= preserveNeed) {
            return ArchiveConvertPlan(canProceed = true, keepOriginalDuringExtract = true)
        }

        // Low-storage mode: Step 1 frees `packed` while writing `unpacked`
        if (format == ArchiveFormat.Zip && !zipInPlaceSupported) {
            val postExtractAvail = (avail - unpacked + packed).coerceAtLeast(0L)
            val fullZipNeed = saturatingAdd(unpacked, reserve)
            if (postExtractAvail < fullZipNeed) {
                return ArchiveConvertPlan(
                    canProceed = false,
                    keepOriginalDuringExtract = true,
                    refusalReason = "Not enough free space to safely convert to ZIP on this storage without risking the original archive. Free more space or convert to RAR5 instead.",
                )
            }
        }
        return ArchiveConvertPlan(canProceed = true, keepOriginalDuringExtract = false)
    }

    /**
     * Cleans up temporary conversion state safely after failure or cancellation:
     * - When the original archive was kept untouched, removes `workDir` completely.
     * - When the original archive was being shrunk in Step 1 (`!originalPreserved && !extractionCompleted`),
     *   only removes `workDir` if empty; leaves non-empty `workDir` in place so HatchZip's resume/restore journal remains valid.
     * - When Step 1 finished consuming the original archive (`!originalPreserved && extractionCompleted`),
     *   NEVER deletes non-empty extracted files; renames hidden `.cronos-convert-*` to a visible recovery folder.
     */
    fun cleanupAfterConvertFailure(
        workDir: File,
        parentDir: File,
        stem: String,
        originalPreserved: Boolean,
        extractionCompleted: Boolean,
    ): String? {
        if (!workDir.exists()) return null
        if (originalPreserved) {
            workDir.deleteRecursively()
            return null
        }
        val children = workDir.listFiles()
        if (workDir.isDirectory && (children == null || children.isEmpty())) {
            workDir.delete()
            return null
        }
        if (!extractionCompleted) {
            return workDir.name
        }
        var target = File(parentDir, "${stem}_recovered")
        var n = 2
        while (existsOrSymlink(target) && n < 10_000) {
            target = File(parentDir, "${stem}_recovered_$n")
            n++
        }
        return if (!existsOrSymlink(target) && workDir.renameTo(target)) {
            target.name
        } else {
            workDir.name
        }
    }
}

