package com.cronosmanager.app.ui.screens

import com.cronosmanager.app.ui.components.CronosSpringCheck
import com.cronosmanager.app.ui.components.CronosSquishSwitch
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicInteger
import com.cronosmanager.app.util.isPotentialMisnamedArchive
import com.cronosmanager.app.util.isDedicatedZipContainer
import com.cronosmanager.app.util.detectArchiveSignature
import com.cronosmanager.app.util.detectArchiveHeaderBytes
import androidx.compose.foundation.horizontalScroll
import com.cronosmanager.app.data.TransferSummary
import com.cronosmanager.app.data.TransferFailure
import com.cronosmanager.app.data.ConflictScan
import com.cronosmanager.app.ui.components.cronosIconMorphTransform
import com.cronosmanager.app.ui.components.cronosHorizontalRevealExit
import com.cronosmanager.app.ui.components.cronosHorizontalRevealEnter
import androidx.compose.runtime.mutableFloatStateOf
import com.cronosmanager.app.ui.components.tactileCombinedClick
import com.cronosmanager.app.ui.components.cronosLayoutSwitchTransform
import com.cronosmanager.app.ui.components.cronosFabExit
import com.cronosmanager.app.ui.components.cronosFabEnter
import com.cronosmanager.app.ui.components.cronosExpandExit
import com.cronosmanager.app.ui.components.cronosExpandEnter
import com.cronosmanager.app.ui.components.cronosCounterTransform
import com.cronosmanager.app.ui.components.LocalSheetOverlayHost
import com.cronosmanager.app.ui.components.LocalChromeVisibilityHost
import com.cronosmanager.app.ui.components.CronosMotion
import androidx.compose.foundation.layout.heightIn
import com.cronosmanager.app.ui.components.glassTrackColor
import com.cronosmanager.app.ui.components.glassHairlineColor
import com.cronosmanager.app.service.BackgroundCompression
import com.cronosmanager.app.util.RarPackingRepair
import com.cronosmanager.app.data.FileClipboard
import androidx.compose.animation.core.animateDpAsState
import com.cronosmanager.app.util.hasArchiveSignature
import com.cronosmanager.app.ui.viewer.ViewerTypes
import com.cronosmanager.app.ui.viewer.MediaKinds
import com.cronosmanager.app.docs.DocKind
import com.cronosmanager.app.docs.DocFormats
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Description
import dev.chrisbanes.haze.hazeChild
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.HazeStyle
import com.cronosmanager.app.ui.viewer.ViewerActivity
import com.cronosmanager.app.data.ReadOnlyResult
import com.cronosmanager.app.data.FileViewMode
import com.cronosmanager.app.data.FileAttributes
import com.cronosmanager.app.data.FileAttrSnapshot
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.FontDownload
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Code
import com.cronosmanager.app.data.ExternalVolumeInfo
import androidx.compose.runtime.Stable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import com.cronosmanager.app.data.ArchivePickClip
import com.cronosmanager.app.data.ArchiveClipboard
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Bookmark
import com.cronosmanager.app.util.XapkBundlePreview
import com.cronosmanager.app.ui.components.StatusPill
import com.cronosmanager.app.data.VolumeMonitor
import com.cronosmanager.app.data.DiscoveredAppStorage
import com.cronosmanager.app.data.BookmarkStore
import com.cronosmanager.app.data.BookmarkEntry
import com.cronosmanager.app.data.AppStorageDiscovery
import com.cronosmanager.app.ui.theme.IsLightTheme
import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.ViewColumn
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cronosmanager.app.data.AppPrefs
import dev.chrisbanes.haze.HazeState
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.data.ArchiveProtection
import com.cronosmanager.app.data.BatchExtractor
import com.cronosmanager.app.data.BatchItem
import com.cronosmanager.app.data.BatchState
import com.cronosmanager.app.data.BatchStatus
import com.cronosmanager.app.data.ConflictPolicy
import com.cronosmanager.app.data.FileDetails
import com.cronosmanager.app.data.FolderMeasure
import com.cronosmanager.app.data.FileItem
import com.cronosmanager.app.data.FileListing
import com.cronosmanager.app.data.FileOperations
import com.cronosmanager.app.data.FileScan
import com.cronosmanager.app.data.FileSort
import com.cronosmanager.app.data.FileTools
import com.cronosmanager.app.data.FileTransfer
import com.cronosmanager.app.data.ListOptions
import com.cronosmanager.app.data.LiveTaskStore
import com.cronosmanager.app.data.PinnedStorage
import com.cronosmanager.app.data.PrivilegedAccessStatus
import com.cronosmanager.app.data.PrivilegedFileAccess
import com.cronosmanager.app.data.SafStorage
import com.cronosmanager.app.data.SafTree
import com.cronosmanager.app.data.ShizukuHelper
import com.cronosmanager.app.data.SortMode
import com.cronosmanager.app.data.TransferKind
import com.cronosmanager.app.data.TransferProgress
import com.cronosmanager.app.service.BackgroundFileOps
import com.cronosmanager.app.ui.components.ArchivePasswordDialog
import com.cronosmanager.app.ui.components.CronosBottomSheet
import com.cronosmanager.app.ui.components.FastScrollbar
import com.cronosmanager.app.ui.components.GlassCard
import com.cronosmanager.app.ui.components.GlassChip
import com.cronosmanager.app.ui.components.PrimaryButton
import com.cronosmanager.app.ui.components.SecondaryButton
import com.cronosmanager.app.ui.components.bounceClick
import com.cronosmanager.app.ui.components.staggeredEntrance
import com.cronosmanager.app.ui.components.cronosDockEnter
import com.cronosmanager.app.ui.components.cronosDockExit
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosBlueDeep
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import com.cronosmanager.app.ui.theme.Warning
import com.cronosmanager.app.util.FileChecksums
import com.cronosmanager.app.util.FileOpener
import com.cronosmanager.app.util.XapkInstaller
import com.cronosmanager.app.util.computeFileChecksums
import com.cronosmanager.app.util.formatBytes
import com.cronosmanager.app.util.formatTime
import com.cronosmanager.app.util.hasStorageAccess
import com.cronosmanager.app.util.isArchive
import com.cronosmanager.app.util.requestAllFilesAccess
import com.cronosmanager.app.viewmodel.CronosViewModel
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import androidx.compose.animation.core.Animatable
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import com.cronosmanager.app.ui.components.MotionPrefs
import com.cronosmanager.app.ui.components.LocalFloatingFabHost
import com.cronosmanager.app.ui.components.LocalContentHazeState
import com.cronosmanager.app.ui.components.FloatingFabSlot
import com.cronosmanager.app.ui.components.onAccentColor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.BoxWithConstraints
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.displayCutoutPadding

private object ExtractionHint {
    var applied: String? = null
}

internal fun clearFolderSizeCache() {
    FolderSizeCache.clear()
}

internal object FolderSizeCache {
    private data class Entry(val modified: Long, val measuredAt: Long, val bytes: Long)
    private const val TTL_MS = 45_000L
    private const val MAX_ENTRIES = 256
    private val lock = Any()
    private val generation = AtomicLong(0L)
    private val cache = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean =
            size > MAX_ENTRIES
    }

    private fun normalizeLocalKey(raw: String): String {
        val trimmed = raw.trimEnd('/')
        if (trimmed.isEmpty()) return "/"
        return when {
            trimmed == "/sdcard" -> "/storage/emulated/0"
            trimmed.startsWith("/sdcard/") -> "/storage/emulated/0${trimmed.removePrefix("/sdcard")}"
            trimmed == "/storage/self/primary" -> "/storage/emulated/0"
            trimmed.startsWith("/storage/self/primary/") -> "/storage/emulated/0${trimmed.removePrefix("/storage/self/primary")}"
            else -> trimmed
        }
    }

    private fun safAuthorityOf(raw: String): String? {
        if (!raw.startsWith("content://", ignoreCase = true)) return null
        val rest = raw.substring("content://".length)
        return rest.substringBefore('/').takeIf { it.isNotBlank() }?.lowercase()
    }

    fun cached(path: String, modified: Long): Long? = synchronized(lock) {
        val hit = cache[path] ?: return@synchronized null
        val fresh = hit.modified == modified && (System.currentTimeMillis() - hit.measuredAt) < TTL_MS
        if (fresh) {
            hit.bytes
        } else {
            cache.remove(path)
            null
        }
    }

    fun currentGeneration(): Long = generation.get()

    fun measure(path: String, modified: Long, isCancelled: () -> Boolean = { false }): Long? {
        cached(path, modified)?.let { return it }
        if (isCancelled()) return null
        val startGen = generation.get()
        val computed = FileTools.measureFolderStreaming(File(path), isCancelled = isCancelled).bytes
        if (isCancelled()) return null
        put(path, modified, computed, expectedGeneration = startGen)
        return computed
    }

    fun put(path: String, modified: Long, bytes: Long, expectedGeneration: Long? = null) {
        synchronized(lock) {
            if (expectedGeneration != null && generation.get() != expectedGeneration) return
            cache[path] = Entry(modified, System.currentTimeMillis(), bytes)
        }
    }

    /**
     * Targeted cache invalidation distinguishing mutated subtrees from container directories:
     * - Always increments [generation] so in-flight async scans started before this mutation cannot repopulate stale sizes.
     * - [subtreePaths]: evicts each local path itself, every cached descendant, AND every cached ancestor up to `/`.
     * - [parentDirs]: evicts each local container directory itself AND its ancestors up to `/`,
     *   WITHOUT evicting unrelated sibling subfolders inside it (e.g. untouched `CP2077` / `Pragmata` inside `Games`).
     * - Any SAF URI (`content://`) in either collection evicts all cached SAF entries sharing that provider authority
     *   (or all SAF entries if the URI is malformed).
     */
    fun invalidateAffected(
        subtreePaths: Collection<String>,
        parentDirs: Collection<String> = emptyList(),
    ) {
        if (subtreePaths.isEmpty() && parentDirs.isEmpty()) return
        val localSubtrees = ArrayList<String>(subtreePaths.size)
        val localExactEvictions = HashSet<String>()
        val safAuthorities = HashSet<String>()
        var invalidateAllSaf = false

        fun addAncestors(normPath: String, includeSelf: Boolean) {
            if (includeSelf) {
                localExactEvictions.add(normPath.lowercase())
            }
            var cur = normPath
            while (true) {
                val slash = cur.lastIndexOf('/')
                if (slash <= 0) {
                    localExactEvictions.add("/")
                    break
                }
                cur = cur.substring(0, slash)
                if (!localExactEvictions.add(cur.lowercase())) break
            }
        }

        for (raw in subtreePaths) {
            if (raw.isBlank()) continue
            if (raw.startsWith("content://", ignoreCase = true)) {
                val auth = safAuthorityOf(raw)
                if (auth != null) safAuthorities.add(auth) else invalidateAllSaf = true
            } else {
                val norm = normalizeLocalKey(raw)
                localSubtrees.add(norm.lowercase())
                addAncestors(norm, includeSelf = true)
            }
        }

        for (raw in parentDirs) {
            if (raw.isBlank()) continue
            if (raw.startsWith("content://", ignoreCase = true)) {
                val auth = safAuthorityOf(raw)
                if (auth != null) safAuthorities.add(auth) else invalidateAllSaf = true
            } else {
                val norm = normalizeLocalKey(raw)
                addAncestors(norm, includeSelf = true)
            }
        }

        synchronized(lock) {
            generation.incrementAndGet()
            if (cache.isEmpty()) return
            val it = cache.entries.iterator()
            while (it.hasNext()) {
                val key = it.next().key
                val remove = if (key.startsWith("content://", ignoreCase = true)) {
                    invalidateAllSaf || (safAuthorities.isNotEmpty() && safAuthorityOf(key) in safAuthorities)
                } else if (localSubtrees.isEmpty() && localExactEvictions.isEmpty()) {
                    false
                } else {
                    val lowerKey = normalizeLocalKey(key).lowercase()
                    lowerKey in localExactEvictions || localSubtrees.any { target ->
                        if (target == "/") true else lowerKey == target || lowerKey.startsWith("$target/")
                    }
                }
                if (remove) it.remove()
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            generation.incrementAndGet()
            cache.clear()
        }
    }
}

private val TEXT_EDITOR_EXTENSIONS = setOf(
    "ini", "cfg", "conf", "config", "txt", "log", "json", "xml", "settings", "dxvk",
    "properties", "prop", "sh", "bat", "cmd", "md", "yaml", "yml", "toml", "env",
    "csv", "tsv", "reg", "desktop", "vdf", "acf", "sii", "ltx", "lua", "fx", "hlsl",
    "glsl", "vert", "frag", "plist", "gradle", "kts", "kt", "java", "rs", "c", "h",
    "cpp", "hpp", "py", "js", "ts", "jsx", "tsx", "html", "htm", "css", "scss",
    "sql", "smali", "pro", "mk", "cmake", "gitignore", "editorconfig", "rc", "inf",
    "manifest", "nfo", "readme", "license", "lst", "dat", "opt", "prefs",
)

private val KNOWN_BINARY_EXTENSIONS = setOf(
    "apk", "xapk", "apks", "apkm", "zip", "7z", "rar", "tar", "gz", "tgz", "xz", "txz",
    "bz2", "zst", "pkg", "dmg", "iso", "img", "bin", "exe", "dll", "so", "o", "a", "dex",
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "ico", "mp4", "mkv", "avi",
    "mov", "webm", "3gp", "mp3", "m4a", "flac", "ogg", "wav", "aac", "opus", "pdf",
    "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "odp", "fodt", "rtf", "epub", "svgz", "ttf", "otf", "ttc", "woff", "woff2", "db", "sqlite",
)

private fun isTextEditable(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in TEXT_EDITOR_EXTENSIONS || (name.startsWith(".") && !name.substring(1).contains('.'))
}

private fun isApkFile(name: String): Boolean =
    name.endsWith(".apk", ignoreCase = true)

private fun isKnownBinary(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return name.contains('.') && ext.isNotEmpty() && ext in KNOWN_BINARY_EXTENSIONS
}

private enum class Category(val label: String, val extensions: Set<String>, val emptyText: String) {
    Images("Images", setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic"), "No image files found in internal storage."),
    Movies("Movies", setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v"), "No video files found in internal storage."),
    Music("Music", setOf("mp3", "m4a", "flac", "ogg", "wav", "aac", "opus"), "No music files found in internal storage."),
    Apk("APKs", setOf("apk", "xapk", "apks", "apkm"), "No APK or XAPK files found in internal storage."),
    Documents(
        "Documents",
        setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "odt", "ods", "odp", "csv", "md", "epub"),
        "No document files found in internal storage.",
    ),
    Downloads("Downloads", emptySet(), "No recent files found in Downloads."),
    Compress(
        "Archives",
        setOf("zip", "7z", "tar", "gz", "tgz", "rar", "xz", "txz", "bz2", "tbz2", "tbz", "zst", "tzst", "z01", "pkg", "dmg", "iso"),
        "No supported archives found in internal storage.",
    ),
}

internal enum class FileManagerBackAction {
    CollapsePasteBar,
    ExitSelection,
    CloseSearch,
    ExitCategoryToHome,
    ClearCategory,
    NavigateUp,
    JumpToRoot,
    BackToHome,
}

/**
 * Pure Back-navigation priority resolver for FileManagerScreen.
 * Pending Move/Copy clipboards are intentionally preserved across every Back press;
 * only the explicit PasteBar cancel (X) button clears a queued operation.
 */
internal fun resolveFileManagerBackAction(
    pasteBarExpanded: Boolean,
    selecting: Boolean,
    searchActive: Boolean,
    hasCategory: Boolean,
    openedFromCategory: Boolean,
    canGoUp: Boolean,
    notAtInternalRoot: Boolean,
): FileManagerBackAction = when {
    pasteBarExpanded -> FileManagerBackAction.CollapsePasteBar
    selecting -> FileManagerBackAction.ExitSelection
    searchActive -> FileManagerBackAction.CloseSearch
    hasCategory && openedFromCategory -> FileManagerBackAction.ExitCategoryToHome
    hasCategory -> FileManagerBackAction.ClearCategory
    canGoUp -> FileManagerBackAction.NavigateUp
    notAtInternalRoot -> FileManagerBackAction.JumpToRoot
    else -> FileManagerBackAction.BackToHome
}

@Stable
private class PaneState(initialPath: String) {
    var path by mutableStateOf(initialPath)
    var category by mutableStateOf<Category?>(null)
    val history = mutableStateListOf<String>()
    val scrollPositions = HashMap<String, Pair<Int, Int>>()
    var lastExitedPath by mutableStateOf<String?>(null)
    var lastExitedSeq by mutableIntStateOf(0)
}

@Stable
private class PaneData {
    var entries by mutableStateOf<List<FileItem>>(emptyList())
    var loadedKey by mutableStateOf("")
    var loading by mutableStateOf(false)
    var measuringSizes by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}

private object FileClipboardStore {
    var clip by mutableStateOf<Clip?>(null)
}

private object RecentHighlightStore {
    val paths = mutableStateListOf<String>()

    fun mark(path: String) {
        if (path.isNotBlank() && path !in paths) {
            if (paths.size >= 40) paths.removeAt(0)
            paths.add(path)
        }
    }

    fun markAll(newPaths: Collection<String>) {
        newPaths.forEach(::mark)
    }

    fun clear(path: String) {
        paths.remove(path)
    }
}

@Stable
private class SelectionState {
    var selecting by mutableStateOf(false)
    val selected = mutableStateListOf<String>()
    var sourcePaneIndex by mutableStateOf<Int?>(null)
    var clipboard: Clip?
        get() = FileClipboardStore.clip
        set(value) {
            FileClipboardStore.clip = value
            val singleLocal = value?.paths?.singleOrNull()?.takeIf { !SafStorage.isSaf(it) }
            FileClipboard.path = singleLocal
            FileClipboard.cut = singleLocal != null && value.cut
        }
}

private data class Clip(val paths: List<String>, val cut: Boolean)
private data class PendingTransfer(val paths: List<String>, val cut: Boolean, val dest: String, val scan: ConflictScan)
private data class FilesChipSpec(
    val text: String,
    val selected: Boolean,
    val icon: ImageVector,
    val accent: Color = CronosCyan,
    val onLongClick: (() -> Unit)? = null,
    val onClick: () -> Unit,
)

private object MountStore {
    private const val PREFS = "cronoszip.mounts"
    private const val KEY = "trees"
    private const val GRANT_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(context: Context): List<Uri> =
        prefs(context).getStringSet(KEY, emptySet()).orEmpty().sorted().map { Uri.parse(it) }

    fun add(context: Context, uri: Uri) {
        val updated = prefs(context).getStringSet(KEY, emptySet()).orEmpty().toMutableSet()
        updated.add(uri.toString())
        prefs(context).edit().putStringSet(KEY, updated).apply()
    }

    fun remove(context: Context, uri: Uri) {
        val updated = prefs(context).getStringSet(KEY, emptySet()).orEmpty().toMutableSet()
        updated.remove(uri.toString())
        prefs(context).edit().putStringSet(KEY, updated).apply()
        runCatching { context.contentResolver.releasePersistableUriPermission(uri, GRANT_FLAGS) }
    }
}

private fun pluralItems(count: Int): String = if (count == 1) "1 item" else "$count items"
private fun pluralFiles(count: Int): String = if (count == 1) "1 file" else "$count files"
private fun pluralMatches(count: Int): String = if (count == 1) "1 match" else "$count matches"

private fun internalRoot(): String = Environment.getExternalStorageDirectory().absolutePath

private fun insideRoot(path: String): Boolean {
    val root = internalRoot()
    return path == root || path.startsWith("$root/") || path.startsWith("/storage/")
}

private fun needsPrivilegedStage(path: String): Boolean =
    !SafStorage.isSaf(path) && PrivilegedFileAccess.supports(path) && !File(path).canRead()

private fun treeIdOf(uri: Uri): String? {
    if (uri.scheme != "content") return null
    val segments = uri.pathSegments
    val index = segments.indexOf("tree")
    return if (index >= 0 && index + 1 < segments.size) segments[index + 1] else null
}

private fun treeUriOf(uri: Uri): Uri? = SafTree.treeUriOf(uri)

private fun upTargetOf(pane: PaneState): String? {
    val path = pane.path
    if (SafStorage.isSaf(path)) {
        val uri = Uri.parse(path)
        SafTree.parentDocumentUri(uri)?.toString()?.let { return it }
        val previous = pane.history.lastOrNull()
        if (previous != null &&
            previous != path &&
            SafStorage.isSaf(previous) &&
            treeIdOf(Uri.parse(previous)) == treeIdOf(uri) &&
            !SafTree.isSameOrDescendant(uri, Uri.parse(previous))
        ) {
            return previous
        }
        return null
    }
    if (path == internalRoot()) return null
    if (!insideRoot(path) && !PrivilegedFileAccess.canUseElevatedAccess()) return null
    return File(path).parent?.takeIf { insideRoot(it) || PrivilegedFileAccess.canUseElevatedAccess() }
}

private fun PaneState.openFolder(target: String) {
    val prev = path
    val normTarget = target.trimEnd('/')
    var jumpedUp = false
    if (!SafStorage.isSaf(prev) && !SafStorage.isSaf(target) && prev.startsWith("$normTarget/")) {
        jumpedUp = true
        val childName = prev.removePrefix("$normTarget/").substringBefore('/')
        if (childName.isNotEmpty()) {
            lastExitedPath = "$normTarget/$childName"
            lastExitedSeq++
        } else {
            lastExitedPath = null
        }
    } else if (SafStorage.isSaf(prev) && SafStorage.isSaf(target) && prev != target) {
        val prevUri = Uri.parse(prev)
        val targetUri = Uri.parse(target)
        if (SafTree.isSameOrDescendant(targetUri, prevUri)) {
            jumpedUp = true
            val existingIdx = history.lastIndexOf(target)
            if (existingIdx >= 0) {
                while (history.size > existingIdx) {
                    history.removeAt(history.lastIndex)
                }
            }
            var cursor: Uri? = prevUri
            var childUnderTarget: String? = null
            var hops = 0
            while (hops < 32) {
                val curUri = cursor ?: break
                val parent = SafTree.parentDocumentUri(curUri)
                if (parent?.toString() == target) {
                    childUnderTarget = curUri.toString()
                    break
                }
                cursor = parent
                hops++
            }
            val foundChild = childUnderTarget
            if (foundChild != null) {
                lastExitedPath = foundChild
                lastExitedSeq++
            } else {
                lastExitedPath = null
            }
        } else {
            lastExitedPath = null
        }
    } else {
        lastExitedPath = null
    }
    if (!jumpedUp && prev.isNotBlank() && prev != target) history.add(prev)
    category = null
    path = target
}

private fun PaneState.goUp(): Boolean {
    val target = upTargetOf(this) ?: return false
    val exited = path
    if (SafStorage.isSaf(path) && history.lastOrNull() == target) {
        history.removeAt(history.lastIndex)
    }
    category = null
    path = target
    if (exited.isNotBlank() && exited != target) {
        lastExitedPath = exited
        lastExitedSeq++
    }
    return true
}

private fun isLocalArchive(path: String): Boolean = !SafStorage.isSaf(path) && isArchive(File(path).name)

private fun batchDone(b: BatchState): Int =
    b.items.count { it.status != BatchStatus.Waiting && it.status != BatchStatus.Working }

private fun toggleSelect(sel: SelectionState, path: String) {
    if (path in sel.selected) sel.selected.remove(path) else sel.selected.add(path)
}

private fun unreadableMessage(path: String): String =
    if (ShizukuHelper.isProtectedAndroidSubdir(path)) {
        "Android restricts direct access to Android/data and Android/obb."
    } else {
        "This folder cannot be read."
    }

private fun mountLabelOf(context: Context, treeUri: Uri): String = FileScan.mountLabel(context, treeUri)

private fun pathTitle(context: Context, path: String): String {
    if (!SafStorage.isSaf(path)) {
        val root = internalRoot()
        return when {
            path == root -> "Internal"
            path.startsWith("$root/") -> path.substringAfterLast('/').ifBlank { "Internal" }
            path == "/" -> "Root /"
            else -> path.substringAfterLast('/').ifBlank { path }
        }
    }
    val uri = Uri.parse(path)
    val tree = treeUriOf(uri) ?: return "Storage"
    val label = mountLabelOf(context, tree)
    val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull().orEmpty()
    val treeId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull().orEmpty()
    if (docId.isBlank() || docId == treeId) return label
    val tail = docId.removePrefix(treeId).trimStart('/', ':')
    return if (tail.isNotBlank()) "$label / $tail" else label
}

private fun localResult(path: String, opts: ListOptions): Result<List<FileItem>> {
    val items = FileListing.listLocal(path, opts)
    return if (items != null) {
        Result.success(FileSort.sort(items, opts.sort, opts.descending))
    } else {
        Result.failure(IllegalStateException(FileListing.lastError ?: unreadableMessage(path)))
    }
}

private fun mountResult(context: Context, docPath: String, opts: ListOptions): Result<List<FileItem>> = runCatching {
    val uri = Uri.parse(docPath)
    val tree = treeUriOf(uri) ?: throw IllegalStateException("This storage link is invalid. Remove it and add it again.")
    val docId = DocumentsContract.getDocumentId(uri)
    val items = SafTree.list(context, tree, docId).getOrThrow()
    FileSort.sort(items.filter { opts.showHidden || !it.name.startsWith(".") }, opts.sort, opts.descending)
}

private suspend fun loadPane(
    context: Context,
    pane: PaneState,
    data: PaneData,
    opts: ListOptions,
    measureFolders: Boolean = false,
) {
    val targetKey = "${pane.path}|${pane.category?.name.orEmpty()}"
    data.loading = true
    data.measuringSizes = false
    data.error = null
    try {
        val category = pane.category
        if (category != null) {
            data.entries = emptyList()
            data.loadedKey = targetKey
            val scanRoot = if (category == Category.Downloads) File(internalRoot(), "Download") else File(internalRoot())
            val filterJunk = category == Category.Images ||
                category == Category.Movies ||
                category == Category.Music ||
                category == Category.Documents
            FileScan.findCategory(scanRoot, filterJunk = filterJunk) { f ->
                if (!f.isFile) return@findCategory false
                if (category == Category.Downloads) return@findCategory true
                val ext = f.extension.lowercase()
                if (ext !in category.extensions) {
                    if (category == Category.Compress &&
                        !isDedicatedZipContainer(f.name) &&
                        isPotentialMisnamedArchive(f.name) &&
                        hasArchiveSignature(f)
                    ) {
                        return@findCategory true
                    }
                    return@findCategory false
                }
                when (category) {
                    Category.Images -> {
                        // Skip tiny app sticker/icon .webp or .png assets under 2 KB
                        if ((ext == "webp" || ext == "png") && f.length() < 2048L) return@findCategory false
                        true
                    }
                    Category.Documents -> {
                        if (ext == "txt") {
                            // Skip tiny telemetry/crash-log stubs and logs dumped inside media folders
                            if (f.length() < 64L) return@findCategory false
                            val lowerPath = f.absolutePath.lowercase()
                            if (lowerPath.contains("/movies/") || lowerPath.contains("/dcim/") || lowerPath.contains("/pictures/")) {
                                return@findCategory false
                            }
                        }
                        true
                    }
                    else -> true
                }
            }.collect { found ->
                data.entries = withContext(Dispatchers.Default) {
                    FileSort.sort(found, opts.sort, opts.descending)
                }
            }
            return
        }

        val path = pane.path
        val result: Result<List<FileItem>> = withContext(Dispatchers.IO) {
            if (SafStorage.isSaf(path)) mountResult(context, path, opts) else localResult(path, opts)
        }
        val loaded = result.getOrElse { failure ->
            data.entries = emptyList()
            data.loadedKey = targetKey
            data.error = failure.message ?: "This folder cannot be read."
            return
        }
        val hydrated = if (SafStorage.isSaf(path) || loaded.none { it.directory }) {
            loaded
        } else {
            loaded.map { item ->
                if (!item.directory) item
                else FolderSizeCache.cached(item.path, item.modified)?.let { item.copy(size = it) } ?: item
            }
        }
        val initial = if (opts.sort == SortMode.Size) {
            FileSort.sort(hydrated, opts.sort, opts.descending)
        } else {
            hydrated
        }
        data.entries = initial
        data.loadedKey = targetKey
        data.loading = false

        val canMeasureLocal = !SafStorage.isSaf(path) && !needsPrivilegedStage(path)
        val dirCount = initial.count { it.directory }
        val wantMeasure = canMeasureLocal &&
            dirCount > 0 &&
            (opts.sort == SortMode.Size || (measureFolders && dirCount <= 40))
        if (!wantMeasure) return

        val unmeasuredDirs = initial.filter { it.directory && FolderSizeCache.cached(it.path, it.modified) == null }
        if (unmeasuredDirs.isNotEmpty()) {
            data.measuringSizes = true
            val sized = withContext(Dispatchers.IO) {
                val results = ConcurrentHashMap<String, Long>(unmeasuredDirs.size)
                val nextIdx = AtomicInteger(0)
                val workerCount = minOf(3, unmeasuredDirs.size)
                coroutineScope {
                    (0 until workerCount).map {
                        async(Dispatchers.IO) {
                            while (isActive) {
                                val idx = nextIdx.getAndIncrement()
                                if (idx >= unmeasuredDirs.size) break
                                val dirItem = unmeasuredDirs[idx]
                                try {
                                    val measuredBytes = FolderSizeCache.measure(dirItem.path, dirItem.modified) { !isActive }
                                    if (measuredBytes != null) {
                                        results[dirItem.path] = measuredBytes
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Keep partial results if one subfolder is unreadable
                                }
                            }
                        }
                    }.awaitAll()
                }
                if (!isActive) {
                    null
                } else {
                    val measured = initial.map { item ->
                        if (!item.directory) item
                        else results[item.path]?.let { item.copy(size = it) } ?: item
                    }
                    if (opts.sort == SortMode.Size) {
                        FileSort.sort(measured, opts.sort, opts.descending)
                    } else {
                        measured
                    }
                }
            }
            if (sized != null && data.loadedKey == targetKey) {
                data.entries = sized
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        data.entries = emptyList()
        data.loadedKey = targetKey
        data.error = failure.message ?: "This folder cannot be read."
    } finally {
        if (currentCoroutineContext().isActive) {
            data.loading = false
            data.measuringSizes = false
        }
    }
}

private fun pathSuggestionsFor(typed: String): List<String> {
    val asFile = File(typed)
    val parent: File
    val prefix: String
    if (typed.endsWith("/")) {
        parent = asFile
        prefix = ""
    } else {
        parent = asFile.parentFile ?: return emptyList()
        prefix = asFile.name
    }
    if (!parent.isDirectory || (!insideRoot(parent.absolutePath) && !PrivilegedFileAccess.canUseElevatedAccess())) {
        return emptyList()
    }
    return parent.listFiles()
        .orEmpty()
        .filter { it.isDirectory && (AppPrefs.showHidden || !it.name.startsWith(".")) && it.name.startsWith(prefix, ignoreCase = true) }
        .filter { insideRoot(it.absolutePath) || PrivilegedFileAccess.canUseElevatedAccess() }
        .sortedBy { it.name.lowercase() }
        .take(8)
        .map { it.absolutePath }
}

private fun docInfo(context: Context, uri: Uri): Pair<String, Boolean>? {
    val cursor = context.contentResolver.query(
        uri,
        arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
        null,
        null,
        null,
    ) ?: return null
    return cursor.use { c ->
        if (!c.moveToFirst()) null
        else {
            val name = c.getString(0)
            if (name == null) null else name to (c.getString(1) == DocumentsContract.Document.MIME_TYPE_DIR)
        }
    }
}

private fun displayNameOf(context: Context, path: String): String =
    if (SafStorage.isSaf(path)) (docInfo(context, Uri.parse(path))?.first ?: path) else File(path).name

private fun copyOne(
    context: Context,
    src: String,
    dest: String,
    policy: ConflictPolicy,
    move: Boolean,
    cancelToken: AtomicBoolean? = null,
    onBytes: (Long) -> Unit = {},
    onFile: (String) -> Unit = {},
): Result<Unit> = runCatching {
    if (FileTransfer.isCancelled(cancelToken)) throw InterruptedException("Cancelled")
    val destMounted = SafStorage.isSaf(dest)
    if (!SafStorage.isSaf(src)) {
        if (destMounted) {
            val localSrc = File(src)
            if (PrivilegedFileAccess.supports(src) && !localSrc.canRead()) {
                val staging = File(context.cacheDir, "priv-transfer-${System.nanoTime()}").apply { mkdirs() }
                try {
                    onFile(localSrc.name)
                    PrivilegedFileAccess.transfer(TransferKind.Copy, src, staging.absolutePath, ConflictPolicy.Replace, cancelToken = cancelToken).getOrThrow()
                    val staged = File(staging, localSrc.name)
                    SafTree.copyToTree(context, staged, Uri.parse(dest), policy, move = false, onBytes = onBytes, onFile = onFile).getOrThrow()
                    if (move && policy != ConflictPolicy.Skip) PrivilegedFileAccess.delete(src, cancelToken = cancelToken).getOrThrow()
                } finally {
                    staging.deleteRecursively()
                }
            } else {
                SafTree.copyToTree(context, localSrc, Uri.parse(dest), policy, move = move, onBytes = onBytes, onFile = onFile).getOrThrow()
            }
        } else {
            val kind = if (move) TransferKind.Move else TransferKind.Copy
            FileTransfer.run(kind, listOf(src), File(dest), policy, cancelToken = cancelToken) { _ -> }.getOrThrow()
        }
    } else {
        val srcUri = Uri.parse(src)
        val info = docInfo(context, srcUri) ?: throw IllegalStateException("The item no longer exists.")
        val tree = treeUriOf(srcUri) ?: throw IllegalStateException("Could not reach the mounted storage.")
        val docId = DocumentsContract.getDocumentId(srcUri)
        if (destMounted) {
            val destUri = Uri.parse(dest)
            if (info.second && SafTree.isSameOrDescendant(srcUri, destUri)) {
                throw IllegalArgumentException("A folder cannot be copied or moved into itself.")
            }
            val effectivePolicy = if (SafTree.isSameParent(srcUri, destUri)) {
                if (move) return@runCatching
                ConflictPolicy.KeepBoth
            } else {
                policy
            }
            val directResult = SafTree.copyTreeToTree(
                context = context,
                srcTreeUri = tree,
                srcDocId = docId,
                name = info.first,
                isDirectory = info.second,
                destParentDocUri = destUri,
                policy = effectivePolicy,
                move = move,
                onBytes = onBytes,
                onFile = onFile,
            )
            if (directResult.isFailure) {
                val err = directResult.exceptionOrNull() ?: IllegalStateException("SAF transfer failed.")
                val errMsg = err.message?.lowercase().orEmpty()
                val nonRetryable = err is InterruptedException ||
                    err is CancellationException ||
                    err is SecurityException ||
                    err is IllegalArgumentException ||
                    err is IllegalStateException ||
                    "no space" in errMsg ||
                    "enospc" in errMsg ||
                    FileTransfer.isCancelled(cancelToken)
                // Never fall back to whole-folder cache staging on MOVE, folders, or real errors;
                // only retry single-file COPY through app cache if provider rejects concurrent dual-open.
                if (nonRetryable || move || info.second) throw err
                val fileBytes = SafTree.sizeOf(context, srcUri)
                val cacheFree = runCatching { context.cacheDir.usableSpace }.getOrDefault(-1L)
                if (cacheFree >= 0L && fileBytes > 0L && fileBytes > cacheFree) throw err
                val staging = File(context.cacheDir, "mount-transfer-${System.nanoTime()}").apply { mkdirs() }
                try {
                    val staged = SafTree.copyFromTree(
                        context, tree, docId, info.first, false, staging, ConflictPolicy.Replace, move = false, onBytes = onBytes, onFile = onFile,
                    ).getOrThrow()
                    SafTree.copyToTree(context, staged, destUri, effectivePolicy, move = false, onBytes = onBytes, onFile = onFile).getOrThrow()
                } finally {
                    staging.deleteRecursively()
                }
            }
        } else {
            val destDir = File(dest)
            if (PrivilegedFileAccess.supports(dest) && !destDir.canWrite()) {
                val staging = File(context.cacheDir, "saf-to-priv-${System.nanoTime()}").apply { mkdirs() }
                try {
                    val staged = SafTree.copyFromTree(
                        context, tree, docId, info.first, info.second, staging, ConflictPolicy.Replace, move = false, onBytes = onBytes, onFile = onFile,
                    ).getOrThrow()
                    PrivilegedFileAccess.transfer(TransferKind.Copy, staged.absolutePath, dest, policy, cancelToken = cancelToken).getOrThrow()
                    if (move && policy != ConflictPolicy.Skip) {
                        SafTree.removeMovedSource(context, srcUri, SafTree.parentDocumentUri(srcUri)).getOrThrow()
                    }
                } finally {
                    staging.deleteRecursively()
                }
            } else {
                SafTree.copyFromTree(
                    context, tree, docId, info.first, info.second, destDir, policy, move = move, onBytes = onBytes, onFile = onFile,
                ).getOrThrow()
            }
        }
    }
    Unit
}

private fun deleteAll(
    context: Context,
    paths: List<String>,
    cancelToken: AtomicBoolean,
    onDeletedPath: (String) -> Unit,
    onProgress: (TransferProgress) -> Unit,
): Result<Int> =
    runCatching {
        val mounted = paths.filter { SafStorage.isSaf(it) }
        val local = paths.filter { !SafStorage.isSaf(it) }
        var deletedCount = 0
        if (local.isNotEmpty()) {
            deletedCount += FileTransfer.run(
                kind = TransferKind.Delete,
                paths = local,
                destDir = null,
                policy = ConflictPolicy.KeepBoth,
                cancelToken = cancelToken,
                onCompletedPath = onDeletedPath,
            ) { p -> onProgress(p) }.getOrThrow()
        }
        mounted.forEachIndexed { index, path ->
            if (FileTransfer.isCancelled(cancelToken)) throw InterruptedException("Cancelled")
            val uri = Uri.parse(path)
            val label = displayNameOf(context, path)
            onProgress(TransferProgress("Deleting", label, 0L, 0L, index, mounted.size))
            SafTree.delete(context, uri, SafTree.parentDocumentUri(uri)).getOrThrow()
            deletedCount++
            onDeletedPath(path)
            onProgress(TransferProgress("Deleting", label, 0L, 0L, index + 1, mounted.size))
        }
        deletedCount
    }

private fun performTransferDetailed(
    context: Context,
    paths: List<String>,
    cut: Boolean,
    dest: String,
    policy: ConflictPolicy,
    cancelToken: AtomicBoolean,
    onCompletedPath: (String) -> Unit,
    onProgress: (TransferProgress) -> Unit,
): TransferSummary {
    val touchesMount = paths.any { SafStorage.isSaf(it) } || SafStorage.isSaf(dest)
    if (!touchesMount) {
        val kind = if (cut) TransferKind.Move else TransferKind.Copy
        return FileTransfer.runDetailed(
            kind = kind,
            paths = paths,
            destDir = File(dest),
            policy = policy,
            cancelToken = cancelToken,
            onCompletedPath = onCompletedPath,
        ) { p -> onProgress(p) }
    }
    val title = if (cut) "Moving" else "Copying"
    val destMounted = SafStorage.isSaf(dest)
    var added = 0
    var replaced = 0
    var skipped = 0
    var completedCount = 0
    val failures = ArrayList<TransferFailure>()
    try {
        onProgress(TransferProgress(title, "Calculating size…", 0L, 0L, 0, paths.size))
        val existingNames = if (policy == ConflictPolicy.Skip || policy == ConflictPolicy.Replace) {
            val destDirFile = if (!destMounted) File(dest) else null
            val names = paths.map { displayNameOf(context, it) }
            if (destMounted) {
                SafTree.conflicts(context, names, Uri.parse(dest)).map { it.lowercase() }.toSet()
            } else {
                val destFile = destDirFile ?: File(dest)
                paths.mapNotNull { srcPath ->
                    val rawName = displayNameOf(context, srcPath)
                    val isDir = if (SafStorage.isSaf(srcPath)) docInfo(context, Uri.parse(srcPath))?.second == true else File(srcPath).isDirectory
                    val localName = FileOperations.resolveLocalDestinationName(destFile, rawName, isDir)
                    if (File(destFile, localName).exists()) rawName.lowercase() else null
                }.toSet()
            }
        } else {
            emptySet()
        }
        fun isTopLevelSkippedFile(src: String, name: String): Boolean {
            if (policy != ConflictPolicy.Skip || name.lowercase() !in existingNames) return false
            val isDir = if (SafStorage.isSaf(src)) docInfo(context, Uri.parse(src))?.second == true else File(src).isDirectory
            return !isDir
        }

        val destUriForNative = if (cut && destMounted) Uri.parse(dest) else null
        var totalBytes = 0L
        for (src in paths) {
            if (FileTransfer.isCancelled(cancelToken)) throw InterruptedException("Cancelled")
            val name = displayNameOf(context, src)
            if (isTopLevelSkippedFile(src, name)) continue
            if (destUriForNative != null &&
                SafStorage.isSaf(src) &&
                name.lowercase() !in existingNames &&
                SafTree.canNativeMove(context, Uri.parse(src), destUriForNative)
            ) {
                continue
            }
            val itemBytes = if (SafStorage.isSaf(src)) {
                SafTree.sizeOf(context, Uri.parse(src))
            } else {
                FileTransfer.sizeOf(File(src))
            }
            totalBytes += itemBytes
        }

        var transferredBytes = 0L
        var lastReportAt = 0L
        paths.forEachIndexed { index, src ->
            if (FileTransfer.isCancelled(cancelToken)) throw InterruptedException("Cancelled")
            val name = displayNameOf(context, src)
            var currentLabel = name
            onProgress(TransferProgress(title, currentLabel, transferredBytes, totalBytes, index, paths.size))
            if (isTopLevelSkippedFile(src, name)) {
                skipped++
                return@forEachIndexed
            }
            val existed = name.lowercase() in existingNames
            val res = copyOne(
                context = context,
                src = src,
                dest = dest,
                policy = policy,
                move = cut,
                cancelToken = cancelToken,
                onBytes = { delta ->
                    transferredBytes += delta
                    val now = System.currentTimeMillis()
                    if (now - lastReportAt > 100L) {
                        lastReportAt = now
                        val clamped = if (totalBytes > 0L) transferredBytes.coerceAtMost(totalBytes) else transferredBytes
                        onProgress(TransferProgress(title, currentLabel, clamped, totalBytes, index, paths.size))
                    }
                },
                onFile = { subFile ->
                    currentLabel = subFile
                    val now = System.currentTimeMillis()
                    if (now - lastReportAt > 100L) {
                        lastReportAt = now
                        val clamped = if (totalBytes > 0L) transferredBytes.coerceAtMost(totalBytes) else transferredBytes
                        onProgress(TransferProgress(title, currentLabel, clamped, totalBytes, index, paths.size))
                    }
                },
            )
            res.onSuccess {
                completedCount++
                if (existed && policy == ConflictPolicy.Replace) replaced++ else added++
                onCompletedPath(src)
            }.onFailure { err ->
                if (err is InterruptedException || FileTransfer.isCancelled(cancelToken)) {
                    throw InterruptedException("Cancelled")
                }
                failures.add(TransferFailure(src, name, err.message ?: "Could not transfer $name."))
            }
            val clampedDone = if (totalBytes > 0L) transferredBytes.coerceAtMost(totalBytes) else transferredBytes
            onProgress(TransferProgress(title, name, clampedDone, totalBytes, index + 1, paths.size))
        }
        return TransferSummary(
            addedFiles = added,
            replacedFiles = replaced,
            skippedFiles = skipped,
            completedTopLevel = completedCount,
            failedItems = failures,
            cancelled = false,
        )
    } catch (_: InterruptedException) {
        return TransferSummary(
            addedFiles = added,
            replacedFiles = replaced,
            skippedFiles = skipped,
            completedTopLevel = completedCount,
            failedItems = failures,
            cancelled = true,
        )
    }
}

private fun Modifier.glassSurface(radius: Dp = 20.dp): Modifier = liquidGlass(radius)
@Composable
fun FileManagerScreen(
    viewModel: CronosViewModel,
    onOpenArchive: (String) -> Unit,
    onOpenBatchExtract: () -> Unit = {},
    onBackToHome: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val root = internalRoot()
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    remember(context) { AppPrefs.load(context) }

    var granted by remember { mutableStateOf(hasStorageAccess(context)) }
    var accessStatus by remember { mutableStateOf(PrivilegedAccessStatus()) }
    var mounts by remember { mutableStateOf(MountStore.list(context)) }
    var mountLabels by remember { mutableStateOf<Map<Uri, String>>(emptyMap()) }
    LaunchedEffect(mounts) {
        mountLabels = withContext(Dispatchers.IO) {
            mounts.associateWith { uri ->
                runCatching { mountLabelOf(context, uri) }.getOrDefault("Storage")
            }
        }
    }
    var split by remember { mutableStateOf(false) }
    var activeIndex by remember { mutableStateOf(0) }
    val paneA = remember { PaneState(root) }
    val paneB = remember { PaneState(root) }
    val dataA = remember { PaneData() }
    val dataB = remember { PaneData() }
    val sel = remember { SelectionState() }
    val batch by BatchExtractor.state.collectAsState()
    val extraction by viewModel.extraction.collectAsState()
    val activeTransfer by LiveTaskStore.transfer.collectAsState()
    val bgCompletedTick by BackgroundFileOps.completedTick.collectAsState()
    val bgLastMessage by BackgroundFileOps.lastMessage.collectAsState()
    val bgCompress by BackgroundCompression.state.collectAsState()

    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<PendingTransfer?>(null) }
    var pendingMovePlan by remember { mutableStateOf<MoveSpacePlanRequest?>(null) }
    var openedFromCategory by remember { mutableStateOf(false) }
    var showBrowserMenu by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showAppStorageSheet by remember { mutableStateOf(false) }
    var bookmarks by remember { mutableStateOf<List<BookmarkEntry>>(emptyList()) }
    var removableVolumes by remember { mutableStateOf<List<ExternalVolumeInfo>>(emptyList()) }
    var pendingXapkPreview by remember { mutableStateOf<XapkBundlePreview?>(null) }
    val archiveClip by ArchiveClipboard.clip.collectAsState()
    var pastingArchiveClip by remember { mutableStateOf(false) }
    var pasteBarExpanded by remember { mutableStateOf(false) }
    var preparingTransfer by remember { mutableStateOf(false) }
    var openFileJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(context) {
        val (loadedBm, loadedVols) = withContext(Dispatchers.IO) {
            BookmarkStore.list(context) to VolumeMonitor.listRemovableVolumes(context)
        }
        bookmarks = loadedBm
        removableVolumes = loadedVols
    }

    DisposableEffect(context) {
        val unregister = VolumeMonitor.registerMediaReceiver(context) {
            scope.launch {
                removableVolumes = withContext(Dispatchers.IO) { VolumeMonitor.listRemovableVolumes(context) }
            }
        }
        onDispose { unregister() }
    }
    var showBatch by remember { mutableStateOf(false) }
    var showBatchRename by remember { mutableStateOf(false) }
    var selectionSingleInfo by remember { mutableStateOf<FileItem?>(null) }
    var multiInfoItems by remember { mutableStateOf<List<FileItem>>(emptyList()) }
    var batchArchives by remember { mutableStateOf<List<String>>(emptyList()) }
    var batchPasswords by remember { mutableStateOf(emptyPasswords()) }
    var passwordQueue by remember { mutableStateOf<List<String>>(emptyList()) }
    var batchPasswordWrong by remember { mutableStateOf(false) }
    var batchPasswordBusy by remember { mutableStateOf(false) }
    val passwordScope = rememberCoroutineScope()

    fun openBatchPlanner(paths: List<String>, passwords: Map<String, String>) {
        if (!batch.running && batch.items.isNotEmpty()) {
            BatchExtractor.clear()
        }
        BatchExtractRequest.paths = paths
        BatchExtractRequest.passwords = passwords
        onOpenBatchExtract()
    }

    var showCompress by remember { mutableStateOf(false) }
    var zipInputs by remember { mutableStateOf<List<String>>(emptyList()) }
    var zipDestDir by remember { mutableStateOf(root) }
    var zipName by remember { mutableStateOf("Archive.zip") }
    var confirmDelete by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf(SortMode.Name) }
    var descending by remember { mutableStateOf(false) }
    var editingTextItem by remember { mutableStateOf<FileItem?>(null) }
    var hexEditItem by remember { mutableStateOf<FileItem?>(null) }
    var openAsItem by remember { mutableStateOf<FileItem?>(null) }
    var repairRarItem by remember { mutableStateOf<FileItem?>(null) }
    var repairingRar by remember { mutableStateOf(false) }
    var inspectApkPath by remember { mutableStateOf<String?>(null) }
    var stagedCompareApk by remember { mutableStateOf<String?>(null) }
    var activeApkCompare by remember { mutableStateOf<Pair<String, String>?>(null) }
    var stagedDiffItem by remember { mutableStateOf<FileItem?>(null) }
    var activeDiffPair by remember { mutableStateOf<Pair<FileItem, FileItem>?>(null) }
    var showQuickCreateSheet by remember { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showQuickNewFolder by remember { mutableStateOf(false) }
    var quickFolderName by remember { mutableStateOf("") }
    var showQuickNewFile by remember { mutableStateOf(false) }

    fun refreshAccess(force: Boolean = false) {
        scope.launch { accessStatus = PrivilegedFileAccess.detect(force) }
    }

    LaunchedEffect(Unit) { refreshAccess() }

    val activePane = if (activeIndex == 1) paneB else paneA
    val activeData = if (activeIndex == 1) dataB else dataA
    fun currentActivePane(): PaneState = if (activeIndex == 1) paneB else paneA
    val destPane = if (activeIndex == 0) paneB else paneA
    val currentTreeId = treeIdOf(Uri.parse(activePane.path))
    val activeMount: Uri? = if (activePane.category == null && currentTreeId != null) {
        mounts.firstOrNull { treeIdOf(it) == currentTreeId }
    } else {
        null
    }
    val upTarget: String? = if (activePane.category == null) upTargetOf(activePane) else null

    val showHiddenGlobal = AppPrefs.showHidden
    val optsA = ListOptions(showHiddenGlobal || SafStorage.isSaf(paneA.path), sortMode, descending)
    val optsB = ListOptions(showHiddenGlobal || SafStorage.isSaf(paneB.path), sortMode, descending)

    fun navigate(pane: PaneState, target: String) {
        openedFromCategory = false
        pane.openFolder(target)
    }

    fun jumpToPath(target: String) {
        openedFromCategory = false
        val targetPane = currentActivePane()
        targetPane.history.clear()
        targetPane.category = null
        targetPane.path = target
        query = ""
        searchOpen = false
        message = null
    }

    fun up(pane: PaneState) {
        pane.goUp()
    }

    fun jump(category: Category?, fromShortcut: Boolean = false, targetPane: PaneState = currentActivePane()) {
        openedFromCategory = fromShortcut && category != null
        targetPane.history.clear()
        targetPane.category = category
        targetPane.path = root
        if (category == Category.Downloads) {
            sortMode = SortMode.Date
            descending = true
        }
        query = ""
        searchOpen = false
        message = null
    }

    fun handleOpenArchive(item: FileItem) {
        if (SafStorage.isSaf(item.path)) {
            val uri = Uri.parse(item.path)
            val resolved = PinnedStorage.resolveDocumentPath(uri)
            if (resolved != null) {
                onOpenArchive(resolved)
                return
            }
            message = "Preparing ${item.name}…"
            scope.launch {
                val local = withContext(Dispatchers.IO) {
                    SafStorage.copyToCache(context, uri, item.name)?.absolutePath
                }
                if (local != null) {
                    message = null
                    onOpenArchive(local)
                } else {
                    message = "Could not read this archive from mounted storage."
                }
            }
            return
        }
        if (needsPrivilegedStage(item.path)) {
            message = "Preparing ${item.name}…"
            scope.launch {
                FileOpener.stageForAccess(context, item.path, item.size)
                    .onSuccess { staged ->
                        message = null
                        onOpenArchive(staged.absolutePath)
                    }
                    .onFailure { err ->
                        message = err.message ?: "Could not open archive from protected storage."
                    }
            }
            return
        }
        onOpenArchive(item.path)
    }

    fun handleOpenFile(item: FileItem) {
        if (item.directory) return
        openFileJob?.cancel()
        if (!SafStorage.isSaf(item.path) && RarPackingRepair.isInterruptedRarPacking(item.name)) {
            repairRarItem = item
            return
        }
        if (isTextEditable(item.name)) {
            editingTextItem = item
            return
        }
        val dedicatedContainer = isDedicatedZipContainer(item.name)
        if (!dedicatedContainer && !XapkInstaller.isSplitBundle(item.name) && isArchive(item.name)) {
            handleOpenArchive(item)
            return
        }
        val binary = isKnownBinary(item.name)
        val canSniffArchive = !dedicatedContainer && (!binary || isPotentialMisnamedArchive(item.name))
        if (SafStorage.isSaf(item.path)) {
            val uri = Uri.parse(item.path)
            if (canSniffArchive || !binary) {
                openFileJob = scope.launch {
                    val detectedArch = if (canSniffArchive) {
                        withContext(Dispatchers.IO) { detectArchiveSignature(context, uri) }
                    } else {
                        null
                    }
                    if (detectedArch != null) {
                        handleOpenArchive(item)
                        return@launch
                    }
                    if (!binary) {
                        val isText = withContext(Dispatchers.IO) { sniffUriIsText(context, uri, item.size) }
                        if (isText) {
                            editingTextItem = item
                            return@launch
                        }
                    }
                    runCatching { context.startActivity(SafStorage.viewIntent(context, uri, null)) }
                        .onFailure { message = "No app found to open ${item.name}." }
                }
                return
            }
            runCatching { context.startActivity(SafStorage.viewIntent(context, uri, null)) }
                .onFailure { message = "No app found to open ${item.name}." }
            return
        }
        if (needsPrivilegedStage(item.path)) {
            message = "Opening ${item.name}…"
            openFileJob = scope.launch {
                if (canSniffArchive) {
                    val head = withContext(Dispatchers.IO) { PrivilegedFileAccess.read(item.path, 512).getOrNull() }
                    val detectedPriv = head?.let { detectArchiveHeaderBytes(it, it.size, item.size) }
                    if (detectedPriv != null) {
                        handleOpenArchive(item)
                        return@launch
                    }
                }
                FileOpener.stageForAccess(context, item.path, item.size)
                    .onSuccess { staged ->
                        message = null
                        if (canSniffArchive) {
                            val detectedArch = withContext(Dispatchers.IO) { detectArchiveSignature(staged) }
                            if (detectedArch != null) {
                                onOpenArchive(staged.absolutePath)
                                return@onSuccess
                            }
                        }
                        if (!binary) {
                            val isText = withContext(Dispatchers.IO) { sniffFileIsText(staged) }
                            if (isText) {
                                editingTextItem = item
                                return@onSuccess
                            }
                        }
                        FileOpener.open(context, staged.absolutePath).onFailure { err ->
                            message = err.message ?: "Could not open ${item.name}."
                        }
                    }
                    .onFailure { err ->
                        message = err.message ?: "Could not open ${item.name}."
                    }
            }
            return
        }
        if (canSniffArchive || !binary) {
            openFileJob = scope.launch {
                val localFile = File(item.path)
                val detectedArch = if (canSniffArchive) {
                    withContext(Dispatchers.IO) { detectArchiveSignature(localFile) }
                } else {
                    null
                }
                if (detectedArch != null) {
                    handleOpenArchive(item)
                    return@launch
                }
                if (!binary) {
                    val isText = withContext(Dispatchers.IO) { sniffFileIsText(localFile) }
                    if (isText) {
                        editingTextItem = item
                        return@launch
                    }
                }
                FileOpener.open(context, item.path).onFailure { err ->
                    message = err.message ?: "Could not open ${item.name}."
                }
            }
            return
        }
        FileOpener.open(context, item.path).onFailure { err ->
            message = err.message ?: "Could not open ${item.name}."
        }
    }

    fun handleInstallBundle(item: FileItem) {
        scope.launch {
            val pathToInstall = if (needsPrivilegedStage(item.path)) {
                message = "Preparing ${item.name}…"
                FileOpener.stageForAccess(context, item.path, item.size).getOrElse { err ->
                    message = err.message ?: "Could not prepare bundle."
                    return@launch
                }.absolutePath
            } else {
                item.path
            }
            message = "Inspecting bundle splits…"
            val preview = XapkInstaller.inspectBundle(pathToInstall)
            message = null
            preview.onSuccess { info ->
                if (info.splits.size <= 1 && info.obbs.isEmpty()) {
                    XapkInstaller.install(context.applicationContext, pathToInstall)
                } else {
                    pendingXapkPreview = info
                }
            }.onFailure { err ->
                message = err.message ?: "Could not inspect split APK bundle."
            }
        }
    }

    fun promptCompressSingle(item: FileItem) {
        if (SafStorage.isSaf(item.path)) {
            message = "Compression is supported for files on internal storage."
            return
        }
        if (needsPrivilegedStage(item.path)) {
            message = "Copy protected files to internal storage first to compress."
            return
        }
        val base = if (item.directory) item.name else item.name.substringBeforeLast('.').ifBlank { item.name }
        zipInputs = listOf(item.path)
        zipDestDir = File(item.path).parent ?: root
        zipName = "$base.zip"
        showCompress = true
    }

    fun sharePaths(paths: List<String>) {
        if (paths.isEmpty()) {
            message = "Tap items to select them first."
            return
        }
        if (paths.any { needsPrivilegedStage(it) }) {
            message = "Preparing files to share…"
            scope.launch {
                val resolved = mutableListOf<String>()
                for (p in paths) {
                    if (needsPrivilegedStage(p)) {
                        val staged = FileOpener.stageForAccess(context, p).getOrNull()
                        if (staged != null) resolved.add(staged.absolutePath)
                    } else {
                        resolved.add(p)
                    }
                }
                message = null
                FileOpener.share(context, resolved).onFailure { err ->
                    message = err.message ?: "Could not share selected items."
                }
            }
            return
        }
        FileOpener.share(context, paths).onFailure { err ->
            message = err.message ?: "Could not share selected items."
        }
    }

    val browseRequest = BrowseRequests.pending
    LaunchedEffect(browseRequest) {
        val request = browseRequest ?: return@LaunchedEffect
        BrowseRequests.pending = null
        activeIndex = 0
        openedFromCategory = false
        paneA.history.clear()
        paneA.lastExitedPath = null
        paneA.category = null
        paneA.path = request.folder ?: root
        request.category?.let { name ->
            Category.entries.firstOrNull { it.name == name }?.let { jump(it, fromShortcut = true, targetPane = paneA) }
        }
        if (request.focusSearch) {
            searchOpen = true
        }
    }

    LaunchedEffect(searchOpen) {
        if (searchOpen) {
            delay(120)
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }

    LaunchedEffect(bgCompletedTick) {
        if (bgCompletedTick > 0) refresh++
    }

    LaunchedEffect(bgLastMessage) {
        val msg = bgLastMessage ?: return@LaunchedEffect
        message = msg
        BackgroundFileOps.clearMessage()
    }

    LaunchedEffect(bgCompress.completedTick) {
        if (bgCompress.completedTick > 0) {
            showCompress = false
            sel.selecting = false
            sel.selected.clear()
            bgCompress.lastMessage?.let { msg ->
                message = msg
                BackgroundCompression.clearMessage()
            }
            FolderSizeCache.clear()
            refresh++
        }
    }

    fun openMount(uri: Uri) {
        openedFromCategory = false
        val targetPane = currentActivePane()
        targetPane.history.clear()
        targetPane.category = null
        targetPane.path = SafTree.rootDocumentUri(uri).toString()
        query = ""
        searchOpen = false
        message = null
    }

    fun removeMount(uri: Uri) {
        MountStore.remove(context, uri)
        mounts = MountStore.list(context)
        val removedId = treeIdOf(uri)
        listOf(paneA, paneB).forEach { pane ->
            if (removedId != null && treeIdOf(Uri.parse(pane.path)) == removedId) {
                pane.history.clear()
                pane.category = null
                pane.path = root
            }
        }
        message = "Storage removed."
    }

    fun setClipboard(paths: List<String>, cut: Boolean) {
        val existing = sel.clipboard
        val merged = if (existing != null && existing.cut == cut) {
            (existing.paths + paths).distinct()
        } else {
            paths.distinct()
        }
        sel.clipboard = Clip(merged, cut)
        sel.selecting = false
        sel.selected.clear()
        val verb = if (cut) "Queued to move" else "Queued to copy"
        message = "$verb (${pluralItems(merged.size)} ready). Open any folder and tap Paste."
    }

    fun removeFromClipboard(path: String) {
        val existing = sel.clipboard ?: return
        val remaining = existing.paths.filterNot { it == path }
        sel.clipboard = if (remaining.isEmpty()) null else existing.copy(paths = remaining)
    }

    fun takeSelection(cut: Boolean) {
        val paths = sel.selected.toList()
        if (paths.isEmpty()) {
            message = "Tap items to select them first."
            return
        }
        setClipboard(paths, cut)
    }

    fun runTransfer(paths: List<String>, cut: Boolean, dest: String, policy: ConflictPolicy) {
        if (BackgroundFileOps.isBusy) {
            message = "Wait for the current file operation to finish."
            return
        }
        val cancelToken = FileTransfer.beginOperation()
        val initial = TransferProgress(if (cut) "Moving" else "Copying", "", 0L, 0L, 0, paths.size)
        val completedPaths = mutableSetOf<String>()
        val createdLocalPaths = mutableListOf<String>()
        val affectedDestPaths = java.util.Collections.synchronizedList(ArrayList<String>())
        val transferKind = if (cut) TransferKind.Move else TransferKind.Copy
        BackgroundFileOps.launchSummary(
            context = context,
            initial = initial,
            work = { onProgress ->
                val destNames = if (!SafStorage.isSaf(dest)) {
                    val destFile = File(dest)
                    paths.associateWith { srcPath ->
                        val rawName = displayNameOf(context, srcPath)
                        val isDir = if (SafStorage.isSaf(srcPath)) docInfo(context, Uri.parse(srcPath))?.second == true else File(srcPath).isDirectory
                        val safeName = FileOperations.resolveLocalDestinationName(destFile, rawName, isDir)
                        File(destFile, safeName).absolutePath
                    }
                } else {
                    emptyMap()
                }
                affectedDestPaths.addAll(destNames.values)
                performTransferDetailed(
                    context = context,
                    paths = paths,
                    cut = cut,
                    dest = dest,
                    policy = policy,
                    cancelToken = cancelToken,
                    onCompletedPath = { src ->
                        completedPaths.add(src)
                        destNames[src]?.let { createdLocalPaths.add(it) }
                    },
                    onProgress = onProgress,
                )
            },
            formatSummary = { summary -> summary.formatMessage(transferKind) },
            onFinished = { summary ->
                val subtrees = ArrayList<String>(paths.size + affectedDestPaths.size)
                subtrees.addAll(paths)
                subtrees.addAll(affectedDestPaths)
                FolderSizeCache.invalidateAffected(subtreePaths = subtrees, parentDirs = listOf(dest))
                sel.clipboard?.let { clip ->
                    val toClear = if (summary.isFullSuccess) paths.toSet() else completedPaths
                    if (toClear.isNotEmpty()) {
                        val remaining = clip.paths.filterNot { it in toClear }
                        sel.clipboard = if (remaining.isEmpty()) null else clip.copy(paths = remaining)
                    }
                }
                if (createdLocalPaths.isNotEmpty()) {
                    RecentHighlightStore.markAll(createdLocalPaths)
                }
            },
        )
    }

    fun startTransfer(rawPaths: List<String>, cut: Boolean, dest: String) {
        if (rawPaths.isEmpty() || preparingTransfer) return
        if (BackgroundFileOps.isBusy) {
            message = "Wait for the current file operation to finish."
            return
        }
        if (!SafStorage.isSaf(dest) && !insideRoot(dest) && !PrivilegedFileAccess.supports(dest)) {
            message = "Choose a folder inside internal storage, mounted storage, or an elevated folder."
            return
        }
        // Deduplicate overlapping ancestor/descendant paths so a subfolder isn't ripped out before its parent moves
        val localRaw = rawPaths.filter { !SafStorage.isSaf(it) }
        val safRaw = rawPaths.filter { SafStorage.isSaf(it) }
        val dedupLocal = FileTransfer.deduplicateNestedLocalPaths(localRaw)
        val dedupSaf = if (safRaw.size <= 1) {
            safRaw
        } else {
            val safUris = safRaw.map { it to Uri.parse(it) }
            safUris.filter { (raw, uri) ->
                safUris.none { (otherRaw, otherUri) ->
                    otherRaw != raw && SafTree.isSameOrDescendant(otherUri, uri)
                }
            }.map { it.first }
        }
        val paths = dedupLocal + dedupSaf
        if (paths.isEmpty()) return

        // Prevent copying/moving any folder into itself or its own subfolder (resolving /sdcard symlinks too)
        if (SafStorage.isSaf(dest)) {
            val destUri = Uri.parse(dest)
            val selfCopy = paths.any { SafStorage.isSaf(it) && SafTree.isSameOrDescendant(Uri.parse(it), destUri) }
            if (selfCopy) {
                message = "A folder cannot be copied or moved into itself."
                return
            }
        } else {
            val destNorm = runCatching { File(dest).canonicalFile.toPath() }
                .getOrElse { File(dest).absoluteFile.toPath().normalize() }
            val selfCopy = paths.any { p ->
                if (SafStorage.isSaf(p)) false
                else {
                    val srcFile = File(p)
                    val srcNorm = runCatching { srcFile.canonicalFile.toPath() }
                        .getOrElse { srcFile.absoluteFile.toPath().normalize() }
                    (srcFile.isDirectory || PrivilegedFileAccess.supports(p)) && (destNorm == srcNorm || destNorm.startsWith(srcNorm))
                }
            }
            if (selfCopy) {
                message = "A folder cannot be copied or moved into itself."
                return
            }
        }

        val phoneOnly = paths.none { SafStorage.isSaf(it) } && !SafStorage.isSaf(dest)
        val samePhoneDir = phoneOnly && paths.all { File(it).parent == dest }
        val sameSafDir = SafStorage.isSaf(dest) &&
            paths.all { SafStorage.isSaf(it) && SafTree.isSameParent(Uri.parse(it), Uri.parse(dest)) }
        if (samePhoneDir || sameSafDir) {
            if (cut) {
                message = "Those items are already in this folder."
                return
            }
            runTransfer(paths, false, dest, ConflictPolicy.KeepBoth)
            return
        }
        preparingTransfer = true
        scope.launch {
            try {
            val scan = withContext(Dispatchers.IO) {
                val isLocalOnly = !SafStorage.isSaf(dest) &&
                    paths.none { SafStorage.isSaf(it) } &&
                    !(PrivilegedFileAccess.supports(dest) && File(dest).listFiles() == null) &&
                    paths.none { PrivilegedFileAccess.supports(it) && !File(it).canRead() }
                if (isLocalOnly) {
                    FileTransfer.inspectConflicts(paths, File(dest), move = cut)
                } else {
                    val srcNamed = paths.map { it to displayNameOf(context, it) }
                    val srcNames = srcNamed.map { it.second }
                    val conflicted = when {
                        SafStorage.isSaf(dest) -> SafTree.conflicts(context, srcNames, Uri.parse(dest))
                        else -> {
                            val destFile = File(dest)
                            val existing = if (PrivilegedFileAccess.supports(dest) && destFile.listFiles() == null) {
                                runCatching {
                                    PrivilegedFileAccess.list(dest, ListOptions(showHidden = true))
                                }.getOrNull()?.map { it.name.lowercase() }?.toSet().orEmpty()
                            } else {
                                destFile.list()?.map { it.lowercase() }?.toSet().orEmpty()
                            }
                            srcNamed.mapNotNull { (p, n) ->
                                val isDir = if (SafStorage.isSaf(p)) docInfo(context, Uri.parse(p))?.second == true else File(p).isDirectory
                                val resolved = FileOperations.resolveLocalDestinationName(destFile, n, isDir)
                                if (resolved.lowercase() in existing) n else null
                            }
                        }
                    }
                    val conflictLower = conflicted.map { it.lowercase() }.toSet()
                    val anyDir = srcNamed.any { (p, n) ->
                        n.lowercase() in conflictLower && (
                            if (SafStorage.isSaf(p)) docInfo(context, Uri.parse(p))?.second == true
                            else File(p).isDirectory
                        )
                    }
                    ConflictScan(names = conflicted, hasFolders = anyDir)
                }
            }
            if (scan.canAutoMergeSafely) {
                // Mega-smart: only folder names match and ZERO files collide -> add new files right in with zero popup!
                val folderLabel = scan.names.firstOrNull().orEmpty()
                message = if (scan.newFiles > 0) {
                    "Adding ${scan.newFiles} new file${if (scan.newFiles == 1) "" else "s"} into $folderLabel (nothing overwritten)…"
                } else {
                    "Adding into $folderLabel (nothing overwritten)…"
                }
                runTransfer(paths, cut, dest, ConflictPolicy.Replace)
            } else if (scan.names.isNotEmpty()) {
                pending = PendingTransfer(paths, cut, dest, scan)
            } else if (!scan.destinationWritable) {
                message = "No write permission for this folder."
            } else if (scan.insufficientSpace) {
                message = "Not enough free space here (need ${formatBytes(scan.requiredBytes)}, have ${formatBytes(scan.availableBytes)})."
            } else if (cut && (paths.any { SafStorage.isSaf(it) } || SafStorage.isSaf(dest))) {
                val allNativeSafMove = SafStorage.isSaf(dest) &&
                    paths.all { SafStorage.isSaf(it) } &&
                    withContext(Dispatchers.IO) {
                        val destUri = Uri.parse(dest)
                        paths.all { SafTree.canNativeMove(context, Uri.parse(it), destUri) }
                    }
                if (allNativeSafMove) {
                    runTransfer(paths, cut, dest, ConflictPolicy.KeepBoth)
                } else {
                    pendingMovePlan = MoveSpacePlanRequest(paths, dest, pathTitle(context, dest), ConflictPolicy.KeepBoth)
                }
            } else {
                runTransfer(paths, cut, dest, ConflictPolicy.KeepBoth)
            }
            } finally {
                preparingTransfer = false
            }
        }
    }

    fun resolveSplitDestPane(paths: List<String>, fallback: PaneState): PaneState {
        if (!split || paths.isEmpty()) return fallback
        val inA = paths.any { p ->
            dataA.entries.any { it.path == p } ||
                (!SafStorage.isSaf(p) && !SafStorage.isSaf(paneA.path) && File(p).parent == paneA.path) ||
                (SafStorage.isSaf(p) && SafStorage.isSaf(paneA.path) && SafTree.isSameParent(Uri.parse(p), Uri.parse(paneA.path)))
        }
        val inB = paths.any { p ->
            dataB.entries.any { it.path == p } ||
                (!SafStorage.isSaf(p) && !SafStorage.isSaf(paneB.path) && File(p).parent == paneB.path) ||
                (SafStorage.isSaf(p) && SafStorage.isSaf(paneB.path) && SafTree.isSameParent(Uri.parse(p), Uri.parse(paneB.path)))
        }
        return when {
            inA && !inB -> paneB
            inB && !inA -> paneA
            sel.sourcePaneIndex == 0 -> paneB
            sel.sourcePaneIndex == 1 -> paneA
            else -> fallback
        }
    }

    fun pasteClipboard() {
        val clip = sel.clipboard ?: return
        val livePane = currentActivePane()
        val targetPane = if (split) resolveSplitDestPane(clip.paths, livePane) else livePane
        if (targetPane.category != null) {
            message = "Open a folder to paste into."
            return
        }
        startTransfer(clip.paths, clip.cut, targetPane.path)
    }

    fun transferSelected(cut: Boolean, dest: PaneState) {
        val paths = sel.selected.toList()
        if (paths.isEmpty()) {
            message = "Tap items to select them first."
            return
        }
        val targetPane = resolveSplitDestPane(paths, dest)
        if (targetPane.category != null) {
            message = "Open a folder in the other pane first."
            return
        }
        sel.selecting = false
        sel.selected.clear()
        sel.sourcePaneIndex = null
        startTransfer(paths, cut, targetPane.path)
    }

    fun deletePaths(paths: List<String>) {
        if (paths.isEmpty()) return
        if (BackgroundFileOps.isBusy) {
            message = "Wait for the current file operation to finish."
            return
        }
        val cancelToken = FileTransfer.beginOperation()
        val actuallyDeleted = java.util.Collections.synchronizedSet(HashSet<String>())
        val initial = TransferProgress("Deleting", "", 0L, 0L, 0, paths.size)
        BackgroundFileOps.launch(
            context = context,
            initial = initial,
            work = { onProgress ->
                deleteAll(
                    context = context,
                    paths = paths,
                    cancelToken = cancelToken,
                    onDeletedPath = { actuallyDeleted.add(it) },
                    onProgress = onProgress,
                )
            },
            successMessage = { count -> "Deleted ${pluralItems(count)}." },
            cancelledMessage = "Delete cancelled.",
            onFinished = {
                FolderSizeCache.invalidateAffected(subtreePaths = paths)
                val removed = actuallyDeleted.toSet()
                if (removed.isNotEmpty()) {
                    sel.selected.removeAll(removed)
                    if (sel.selected.isEmpty()) sel.sourcePaneIndex = null
                    sel.clipboard?.let { clip ->
                        val remaining = clip.paths.filterNot { it in removed }
                        sel.clipboard = if (remaining.isEmpty()) null else clip.copy(paths = remaining)
                    }
                }
            },
        )
    }

    val mountLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                if (SafTree.persist(context, uri)) {
                    MountStore.add(context, uri)
                    mounts = MountStore.list(context)
                    openMount(uri)
                } else {
                    message = "Could not obtain permission for this storage."
                }
            }.onFailure { err ->
                message = err.message ?: "Could not mount this storage."
            }
        }
    }

    val legacyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasStorageAccess(context)
    }

    DisposableEffect(lifecycleOwner) {
        val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
            if (requestCode == ShizukuHelper.REQUEST_CODE) refreshAccess()
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) granted = hasStorageAccess(context)
            if (event == Lifecycle.Event.ON_RESUME) refreshAccess()
        }
        Shizuku.addRequestPermissionResultListener(permissionListener)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            Shizuku.removeRequestPermissionResultListener(permissionListener)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(paneA.path, paneA.category, refresh, optsA) {
        loadPane(context, paneA, dataA, optsA, measureFolders = true)
    }
    LaunchedEffect(paneB.path, paneB.category, refresh, optsB) {
        loadPane(context, paneB, dataB, optsB, measureFolders = true)
    }
    LaunchedEffect(accessStatus, AppPrefs.rootAccessEnabled) {
        FolderSizeCache.clear()
        refresh++
    }
    LaunchedEffect(batch.finished) {
        if (batch.finished) {
            FolderSizeCache.clear()
            refresh++
        }
    }

    LaunchedEffect(extraction.success, extraction.output) {
        val out = extraction.output
        if (extraction.success && out.isNotBlank() && out != ExtractionHint.applied) {
            FolderSizeCache.clear()
            ExtractionHint.applied = out
            navigate(paneA, out)
            activeIndex = 0
            message = "Showing extracted files."
        }
    }

    LaunchedEffect(query, mounts, activeMount) {
        val typed = query.trim()
        searchResults = emptyList()
        suggestions = emptyList()
        if (typed.isBlank()) {
            searching = false
            return@LaunchedEffect
        }
        delay(200)
        if (typed.startsWith("/")) {
            suggestions = withContext(Dispatchers.IO) { pathSuggestionsFor(typed) }
        } else {
            searching = true
            FileScan.findEverywhere(
                context = context,
                localRoots = listOf(File(root)),
                mountUris = mounts,
                priorityMountUri = activeMount,
            ) { name -> name.contains(typed, ignoreCase = true) }
                .collect { batchFound -> searchResults = withContext(Dispatchers.Default) { FileSort.sort(batchFound, sortMode, descending) } }
            searching = false
        }
    }

    BackHandler(enabled = true) {
        when (
            resolveFileManagerBackAction(
                pasteBarExpanded = pasteBarExpanded,
                selecting = sel.selecting,
                searchActive = searchOpen || query.isNotBlank(),
                hasCategory = activePane.category != null,
                openedFromCategory = openedFromCategory,
                canGoUp = upTarget != null,
                notAtInternalRoot = activeMount != null || activePane.path != root,
            )
        ) {
            FileManagerBackAction.CollapsePasteBar -> pasteBarExpanded = false
            FileManagerBackAction.ExitSelection -> {
                sel.selecting = false
                sel.selected.clear()
                sel.sourcePaneIndex = null
            }
            FileManagerBackAction.CloseSearch -> {
                query = ""
                searchOpen = false
            }
            FileManagerBackAction.ExitCategoryToHome -> {
                openedFromCategory = false
                activePane.category = null
                onBackToHome()
            }
            FileManagerBackAction.ClearCategory -> {
                activePane.category = null
            }
            FileManagerBackAction.NavigateUp -> up(activePane)
            FileManagerBackAction.JumpToRoot -> jump(null)
            FileManagerBackAction.BackToHome -> onBackToHome()
        }
    }

    val activeBookmarkPath = if (activePane.category == null) bookmarks.firstOrNull { it.path == activePane.path }?.path else null
    val isSystemRootPath = activeBookmarkPath == null && activePane.category == null && activeMount == null &&
        !SafStorage.isSaf(activePane.path) && !insideRoot(activePane.path)
    val internalSelected = activeBookmarkPath == null && activePane.category == null && activeMount == null &&
        !SafStorage.isSaf(activePane.path) && insideRoot(activePane.path)
    val showRootChip = accessStatus.rootActive || accessStatus.shizukuPermission
    val unifiedLocationChips = buildList {
        add(
            FilesChipSpec(
                text = "Internal",
                selected = internalSelected,
                icon = Icons.Rounded.Storage,
                accent = CronosCyan,
            ) { jump(null) },
        )
        if (showRootChip) {
            add(
                FilesChipSpec(
                    text = "Root",
                    selected = isSystemRootPath,
                    icon = Icons.Rounded.Shield,
                    accent = CronosBlue,
                ) { jumpToPath("/") },
            )
        }
        activePane.category?.let { activeCat ->
            add(
                FilesChipSpec(
                    text = activeCat.label,
                    selected = true,
                    icon = Icons.Rounded.Close,
                    accent = Warning,
                ) { jump(null) },
            )
        }
        removableVolumes.forEach { vol ->
            val volSelected = activeBookmarkPath == null && activePane.category == null && activeMount == null &&
                !SafStorage.isSaf(activePane.path) &&
                (activePane.path == vol.path || activePane.path.startsWith("${vol.path}/"))
            add(
                FilesChipSpec(
                    text = vol.label,
                    selected = volSelected,
                    icon = if (vol.isUsb) Icons.Rounded.Usb else Icons.Rounded.SdStorage,
                    accent = Success,
                ) { jumpToPath(vol.path) },
            )
        }
        mounts.forEach { uri ->
            add(
                FilesChipSpec(
                    text = mountLabels[uri] ?: "Storage",
                    selected = activeBookmarkPath == null && activeMount == uri,
                    icon = Icons.Rounded.FolderOpen,
                    accent = CronosCyan,
                ) { openMount(uri) },
            )
        }
        bookmarks.forEach { bm ->
            val bmSelected = activeBookmarkPath == bm.path
            add(
                FilesChipSpec(
                    text = bm.label,
                    selected = bmSelected,
                    icon = Icons.Rounded.Bookmark,
                    accent = Warning,
                    onLongClick = {
                        BookmarkStore.remove(context, bm.path)
                        bookmarks = BookmarkStore.list(context)
                        message = "Removed bookmark: ${bm.label}"
                    },
                ) {
                    if (bm.isSaf) {
                        val targetPane = currentActivePane()
                        targetPane.history.clear()
                        targetPane.category = null
                        targetPane.path = bm.path
                    } else if (bm.isDirectory) {
                        jumpToPath(bm.path)
                    } else {
                        val parent = File(bm.path).parent
                        if (!parent.isNullOrBlank()) jumpToPath(parent)
                    }
                },
            )
        }
    }

    val isCurrentBookmarked = activePane.category == null && bookmarks.any { it.path == activePane.path }
    val toggleCurrentBookmark: () -> Unit = {
        val added = BookmarkStore.toggle(
            context,
            BookmarkEntry(
                path = activePane.path,
                label = pathTitle(context, activePane.path),
                isSaf = SafStorage.isSaf(activePane.path),
                isDirectory = true,
            ),
        )
        bookmarks = BookmarkStore.list(context)
        message = if (added) "Pinned bookmark: ${pathTitle(context, activePane.path)}" else "Removed bookmark."
    }

    val upA = if (paneA.category == null) upTargetOf(paneA) else null
    val upB = if (paneB.category == null) upTargetOf(paneB) else null
    val cycleSort = {
        val modes = SortMode.entries
        sortMode = modes[(modes.indexOf(sortMode) + 1) % modes.size]
    }
    val configuration = LocalConfiguration.current
    val isWideLayout = configuration.screenWidthDp >= 600
    val isCompactHeight = configuration.screenHeightDp < 480

    val header: @Composable ColumnScope.() -> Unit = {
        val showTopBreadcrumb = granted && !searchOpen && activeTransfer == null
        val singleStorageWide = isWideLayout && unifiedLocationChips.size <= 1
        TopBar(
            title = activePane.category?.label ?: "Files",
            itemCount = if (granted) activeData.entries.size else null,
            split = split,
            selecting = sel.selecting,
            searchOpen = searchOpen,
            compact = isWideLayout,
            onToggleSelect = {
                if (sel.selecting) {
                    sel.selecting = false
                    sel.selected.clear()
                    sel.sourcePaneIndex = null
                } else {
                    sel.selecting = true
                }
            },
            onToggleSearch = {
                if (searchOpen) {
                    query = ""
                    searchOpen = false
                } else {
                    searchOpen = true
                }
            },
            onToggleSplit = {
                split = !split
                activeIndex = 0
            },
            onSort = { showSortSheet = true },
            onMore = { showBrowserMenu = true },
            inlineCenter = if (singleStorageWide && showTopBreadcrumb) {
                {
                    BreadcrumbBar(
                        path = activePane.path,
                        root = root,
                        categoryLabel = activePane.category?.let { "All ${it.label.lowercase()}" },
                        fallbackTitle = pathTitle(context, activePane.path),
                        removableVolumes = removableVolumes,
                        mountLabels = mountLabels,
                        canGoUp = upTarget != null,
                        onUp = { up(activePane) },
                        onNavigate = { target -> navigate(activePane, target) },
                        showBookmark = activePane.category == null,
                        bookmarked = isCurrentBookmarked,
                        onToggleBookmark = toggleCurrentBookmark,
                    )
                }
            } else {
                null
            },
            modifier = Modifier.cronosReveal(delayMillis = 0),
        )
        if (isWideLayout) {
            if (unifiedLocationChips.size > 1) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().cronosReveal(delayMillis = 35),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.weight(0.46f)) {
                        FilesChipStrip(unifiedLocationChips)
                    }
                    if (showTopBreadcrumb) {
                        Box(modifier = Modifier.weight(0.54f)) {
                            BreadcrumbBar(
                                path = activePane.path,
                                root = root,
                                categoryLabel = activePane.category?.let { "All ${it.label.lowercase()}" },
                                fallbackTitle = pathTitle(context, activePane.path),
                                removableVolumes = removableVolumes,
                                mountLabels = mountLabels,
                                canGoUp = upTarget != null,
                                onUp = { up(activePane) },
                                onNavigate = { target -> navigate(activePane, target) },
                                showBookmark = activePane.category == null,
                                bookmarked = isCurrentBookmarked,
                                onToggleBookmark = toggleCurrentBookmark,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        } else {
            AnimatedVisibility(
                visible = unifiedLocationChips.size > 1,
                enter = cronosExpandEnter(),
                exit = cronosExpandExit(),
            ) {
                Column(modifier = Modifier.cronosReveal(delayMillis = 35)) {
                    Spacer(Modifier.height(6.dp))
                    FilesChipStrip(unifiedLocationChips)
                }
            }
            Spacer(Modifier.height(6.dp))
            AnimatedVisibility(
                visible = showTopBreadcrumb,
                enter = cronosExpandEnter(),
                exit = cronosExpandExit(),
            ) {
                Column {
                    BreadcrumbBar(
                        path = activePane.path,
                        root = root,
                        categoryLabel = activePane.category?.let { "All ${it.label.lowercase()}" },
                        fallbackTitle = pathTitle(context, activePane.path),
                        removableVolumes = removableVolumes,
                        mountLabels = mountLabels,
                        canGoUp = upTarget != null,
                        onUp = { up(activePane) },
                        onNavigate = { target -> navigate(activePane, target) },
                        showBookmark = activePane.category == null,
                        bookmarked = isCurrentBookmarked,
                        onToggleBookmark = toggleCurrentBookmark,
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
        AnimatedVisibility(
            visible = searchOpen,
            enter = cronosExpandEnter(),
            exit = cronosExpandExit(),
        ) {
            Column {
                SearchBar(
                    query = query,
                    onQuery = { query = it },
                    onClear = {
                        if (query.isNotEmpty()) query = "" else searchOpen = false
                    },
                    focusRequester = searchFocusRequester,
                )
                Spacer(Modifier.height(6.dp))
            }
        }
        if (batch.items.isNotEmpty()) {
            BatchPill(batch = batch, onClick = {
                BatchExtractRequest.paths = emptyList()
                onOpenBatchExtract()
            })
            Spacer(Modifier.height(6.dp))
        }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = CronosCyan, modifier = Modifier.padding(bottom = 4.dp))
        }
    }

    val panes: @Composable ColumnScope.() -> Unit = {
        Box(modifier = Modifier.weight(1f).fillMaxWidth().cronosReveal(delayMillis = 60)) {
            val paneShell = when {
                !granted -> 0
                query.isNotBlank() -> 1
                split -> 2
                else -> 3
            }
            AnimatedContent(
                targetState = paneShell,
                transitionSpec = { cronosLayoutSwitchTransform() },
                label = "paneModeSwitch",
                modifier = Modifier.fillMaxSize(),
            ) { shell ->
            when (shell) {
                0 -> PermissionCard {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) requestAllFilesAccess(context)
                    else legacyPermission.launch(
                        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        } else {
                            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                        },
                    )
                }
                1 -> SearchPanel(
                    query = query,
                    results = searchResults,
                    searching = searching,
                    suggestions = suggestions,
                    onPickPath = {
                        navigate(activePane, it)
                        query = ""
                        searchOpen = false
                    },
                    onPickItem = { item ->
                        if (item.directory) {
                            navigate(activePane, item.path)
                        } else if (SafStorage.isSaf(item.path)) {
                            val uri = Uri.parse(item.path)
                            val parent = SafTree.parentDocumentUri(uri)?.toString()
                                ?: treeUriOf(uri)?.let { SafTree.rootDocumentUri(it).toString() }
                            if (parent != null) {
                                navigate(activePane, parent)
                                message = "Found ${item.name}."
                            } else {
                                handleOpenFile(item)
                            }
                        } else {
                            navigate(activePane, File(item.path).parent.orEmpty())
                            message = "Found ${item.name}."
                        }
                        query = ""
                        searchOpen = false
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                2 -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                    PaneView(
                        paneA, dataA, sel, sortMode, descending, cycleSort, { descending = !descending },
                        compact = true, highlighted = activeIndex == 0, paneIndex = 0, hasUp = upA != null,
                        onActivate = { activeIndex = 0 }, onNavigate = { navigate(paneA, it) }, onUp = { up(paneA) },
                        onOpenFile = ::handleOpenFile, onExtractArchive = ::handleOpenArchive, onCompress = ::promptCompressSingle,
                        onShare = { sharePaths(listOf(it.path)) },
                        onInstallBundle = ::handleInstallBundle,
                        onEditText = { editingTextItem = it }, onOpenAs = { openAsItem = it }, onInspectApk = { item -> inspectApkPath = item.path }, stagedDiffName = stagedDiffItem?.name, onCompareItem = { item -> val base = stagedDiffItem; if (base == null || base.path == item.path) { stagedDiffItem = item; message = "Selected ${item.name} for Diff — tap Compare on a second file." } else { activeDiffPair = base to item; stagedDiffItem = null } }, onMessage = { message = it }, onChanged = { refresh++ },
                        onClipboard = ::setClipboard, onDelete = ::deletePaths,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    PaneView(
                        paneB, dataB, sel, sortMode, descending, cycleSort, { descending = !descending },
                        compact = true, highlighted = activeIndex == 1, paneIndex = 1, hasUp = upB != null,
                        onActivate = { activeIndex = 1 }, onNavigate = { navigate(paneB, it) }, onUp = { up(paneB) },
                        onOpenFile = ::handleOpenFile, onExtractArchive = ::handleOpenArchive, onCompress = ::promptCompressSingle,
                        onShare = { sharePaths(listOf(it.path)) },
                        onInstallBundle = ::handleInstallBundle,
                        onEditText = { editingTextItem = it }, onOpenAs = { openAsItem = it }, onInspectApk = { item -> inspectApkPath = item.path }, stagedDiffName = stagedDiffItem?.name, onCompareItem = { item -> val base = stagedDiffItem; if (base == null || base.path == item.path) { stagedDiffItem = item; message = "Selected ${item.name} for Diff — tap Compare on a second file." } else { activeDiffPair = base to item; stagedDiffItem = null } }, onMessage = { message = it }, onChanged = { refresh++ },
                        onClipboard = ::setClipboard, onDelete = ::deletePaths,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                else -> {
                    val pagerState = rememberPagerState(initialPage = activeIndex.coerceIn(0, 1), pageCount = { 2 })
                    LaunchedEffect(pagerState.currentPage) {
                        if (activeIndex != pagerState.currentPage) {
                            activeIndex = pagerState.currentPage
                        }
                    }
                    LaunchedEffect(activeIndex) {
                        val target = activeIndex.coerceIn(0, 1)
                        if (pagerState.currentPage != target) {
                            pagerState.animateScrollToPage(target)
                        }
                    }
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        val isSecond = page == 1
                        val p = if (isSecond) paneB else paneA
                        val d = if (isSecond) dataB else dataA
                        val upTarget = if (isSecond) upB else upA
                        PaneView(
                            p, d, sel, sortMode, descending, cycleSort, { descending = !descending },
                            compact = false, highlighted = false, paneIndex = page, hasUp = upTarget != null,
                            onActivate = { activeIndex = page }, onNavigate = { navigate(p, it) }, onUp = { up(p) },
                            onOpenFile = ::handleOpenFile, onExtractArchive = ::handleOpenArchive, onCompress = ::promptCompressSingle,
                            onShare = { sharePaths(listOf(it.path)) },
                            onInstallBundle = ::handleInstallBundle,
                            onEditText = { editingTextItem = it }, onOpenAs = { openAsItem = it }, onInspectApk = { item -> inspectApkPath = item.path }, stagedDiffName = stagedDiffItem?.name, onCompareItem = { item -> val base = stagedDiffItem; if (base == null || base.path == item.path) { stagedDiffItem = item; message = "Selected ${item.name} for Diff — tap Compare on a second file." } else { activeDiffPair = base to item; stagedDiffItem = null } }, onMessage = { message = it }, onChanged = { refresh++ },
                            onClipboard = ::setClipboard, onDelete = ::deletePaths,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            }
        }

        var lastTransfer by remember { mutableStateOf<TransferProgress?>(null) }
        if (activeTransfer != null) lastTransfer = activeTransfer
        AnimatedVisibility(
            visible = activeTransfer != null,
            enter = cronosDockEnter(),
            exit = cronosDockExit(),
        ) {
            lastTransfer?.let { p ->
                Column {
                    Spacer(Modifier.height(8.dp))
                    TransferBar(p = p, onCancel = { FileTransfer.cancel() })
                }
            }
        }

        var lastClip by remember { mutableStateOf<Clip?>(null) }
        if (sel.clipboard != null) lastClip = sel.clipboard
        AnimatedVisibility(
            visible = sel.clipboard != null && !sel.selecting,
            enter = cronosDockEnter(),
            exit = cronosDockExit(),
        ) {
            lastClip?.let { clip ->
                Column {
                    Spacer(Modifier.height(8.dp))
                    PasteBar(
                        paths = clip.paths,
                        cut = clip.cut,
                        destination = if (activePane.category == null) pathTitle(context, activePane.path) else "Open a folder to paste into",
                        canPaste = activePane.category == null && !preparingTransfer,
                        expanded = pasteBarExpanded,
                        onPaste = {
                            pasteBarExpanded = false
                            pasteClipboard()
                        },
                        onRemovePath = ::removeFromClipboard,
                        onCancel = {
                            pasteBarExpanded = false
                            sel.clipboard = null
                            message = "Queue cleared."
                        },
                        onExpandedChange = { pasteBarExpanded = it },
                    )
                }
            }
        }

        var lastArchiveClip by remember { mutableStateOf<ArchivePickClip?>(null) }
        if (archiveClip != null) lastArchiveClip = archiveClip
        AnimatedVisibility(
            visible = archiveClip != null && sel.clipboard == null && !sel.selecting,
            enter = cronosDockEnter(),
            exit = cronosDockExit(),
        ) {
            lastArchiveClip?.let { aClip ->
                Column {
                    Spacer(Modifier.height(8.dp))
                    PasteBar(
                        paths = aClip.entries,
                        cut = false,
                        destination = if (activePane.category == null) {
                            if (pastingArchiveClip) "Extracting from ${aClip.archiveName}…" else "${aClip.archiveName} → ${pathTitle(context, activePane.path)}"
                        } else {
                            "Open a folder to paste into"
                        },
                        canPaste = activePane.category == null && !pastingArchiveClip,
                        expanded = pasteBarExpanded,
                        onPaste = {
                            pasteBarExpanded = false
                            val destPath = activePane.path
                            pastingArchiveClip = true
                            message = "Extracting ${aClip.entries.size} item(s) from ${aClip.archiveName}…"
                            val isSafDest = SafStorage.isSaf(destPath)
                            val isPrivDest = !isSafDest && PrivilegedFileAccess.supports(destPath)
                            if (isSafDest || isPrivDest) {
                                val stageDir = File(context.cacheDir, "archive_paste_${System.currentTimeMillis()}").apply { mkdirs() }
                                viewModel.pasteArchiveClip(aClip, stageDir.absolutePath) { res ->
                                    scope.launch {
                                        val finalRes = res.mapCatching { count ->
                                            withContext(Dispatchers.IO) {
                                                val stagedItems = stageDir.listFiles().orEmpty()
                                                if (isSafDest) {
                                                    val destUri = Uri.parse(destPath)
                                                    stagedItems.forEach { child ->
                                                        SafTree.copyToTree(context, child, destUri).getOrThrow()
                                                    }
                                                } else {
                                                    stagedItems.forEach { child ->
                                                        PrivilegedFileAccess.transfer(
                                                            kind = TransferKind.Copy,
                                                            source = child.absolutePath,
                                                            destinationDirectory = destPath,
                                                            policy = ConflictPolicy.KeepBoth,
                                                        ).getOrThrow()
                                                    }
                                                }
                                                stageDir.deleteRecursively()
                                            }
                                            count
                                        }
                                        pastingArchiveClip = false
                                        if (isSafDest) {
                                            FolderSizeCache.invalidateAffected(subtreePaths = emptyList(), parentDirs = listOf(destPath))
                                        } else {
                                            val destDirFile = File(destPath)
                                            val pastedTargets = aClip.entries.mapNotNull { entry ->
                                                val top = entry.trimStart('/').substringBefore('/')
                                                if (top.isBlank()) null else File(destDirFile, top).absolutePath
                                            }
                                            FolderSizeCache.invalidateAffected(subtreePaths = pastedTargets, parentDirs = listOf(destPath))
                                        }
                                        finalRes.onSuccess { count ->
                                            ArchiveClipboard.clear()
                                            refresh++
                                            message = "Pasted $count item(s) from ${aClip.archiveName}."
                                        }.onFailure { err ->
                                            stageDir.deleteRecursively()
                                            message = err.message ?: "Could not paste archive items."
                                        }
                                    }
                                }
                            } else {
                                viewModel.pasteArchiveClip(aClip, destPath) { res ->
                                    pastingArchiveClip = false
                                    val destDirFile = File(destPath)
                                    val pastedTargets = aClip.entries.mapNotNull { entry ->
                                        val top = entry.trimStart('/').substringBefore('/')
                                        if (top.isBlank()) null else File(destDirFile, top).absolutePath
                                    }
                                    FolderSizeCache.invalidateAffected(subtreePaths = pastedTargets, parentDirs = listOf(destPath))
                                    res.onSuccess { count ->
                                        ArchiveClipboard.clear()
                                        refresh++
                                        message = "Pasted $count item(s) from ${aClip.archiveName}."
                                    }.onFailure { err ->
                                        message = err.message ?: "Could not paste archive items."
                                    }
                                }
                            }
                        },
                        onRemovePath = { ArchiveClipboard.removeEntry(it) },
                        onCancel = {
                            pasteBarExpanded = false
                            ArchiveClipboard.clear()
                            message = "Archive clipboard cleared."
                        },
                        onExpandedChange = { pasteBarExpanded = it },
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = sel.selecting,
            enter = cronosDockEnter(),
            exit = cronosDockExit(),
        ) {
            Column {
                Spacer(Modifier.height(8.dp))
                val selectedBytes = remember(sel.selected.toList(), activeData.entries) {
                    val byPath = activeData.entries.associateBy { it.path }
                    sel.selected.sumOf { path ->
                        val entry = byPath[path]
                        if (entry != null && !entry.directory) entry.size else 0L
                    }
                }
                val knownSelectionMap = remember(dataA.entries, dataB.entries, searchResults) {
                    val map = HashMap<String, FileItem>(dataA.entries.size + dataB.entries.size + searchResults.size)
                    for (e in dataA.entries) map[e.path] = e
                    for (e in dataB.entries) map[e.path] = e
                    for (e in searchResults) map[e.path] = e
                    map
                }
                val selectedSnapshot = sel.selected.toList()
                val canCompareSelection by produceState(initialValue = false, selectedSnapshot, knownSelectionMap) {
                    if (selectedSnapshot.size != 2) {
                        value = false
                    } else {
                        val names = selectedSnapshot.map { path ->
                            knownSelectionMap[path]?.name ?: File(path).name
                        }
                        val bothApks = names.all { isApkFile(it) } &&
                            selectedSnapshot.none { SafStorage.isSaf(it) || needsPrivilegedStage(it) }
                        val bothTextSafe = names.none { isKnownBinary(it) }
                        if (!bothApks && !bothTextSafe) {
                            value = false
                        } else {
                            value = withContext(Dispatchers.IO) {
                                selectedSnapshot.all { path ->
                                    val entry = knownSelectionMap[path]
                                    if (entry != null) {
                                        !entry.directory
                                    } else if (SafStorage.isSaf(path)) {
                                        SafTree.inspectDocument(context, Uri.parse(path))?.isDirectory != true
                                    } else {
                                        File(path).isFile
                                    }
                                }
                            }
                        }
                    }
                }
                SelectionDock(
                    count = sel.selected.size,
                    totalBytes = selectedBytes,
                    archiveCount = sel.selected.count { isLocalArchive(it) },
                    split = split,
                    sideLabel = if (resolveSplitDestPane(sel.selected.toList(), destPane) === paneB) "right" else "left",
                    onSelectAll = {
                        val currentPaths = activeData.entries.map { it.path }
                        val allAlreadySelected = currentPaths.isNotEmpty() && currentPaths.all { it in sel.selected }
                        if (allAlreadySelected) {
                            sel.selected.removeAll(currentPaths.toSet())
                            if (sel.selected.isEmpty()) sel.sourcePaneIndex = null
                            message = "Cleared folder selection."
                        } else {
                            currentPaths.forEach { if (it !in sel.selected) sel.selected.add(it) }
                            if (split) sel.sourcePaneIndex = activeIndex
                            message = "Selected ${pluralItems(sel.selected.size)}."
                        }
                    },
                    onDetails = {
                        val paths = sel.selected.toList()
                        if (paths.isEmpty()) {
                            message = "Tap items to select them first."
                        } else {
                            scope.launch {
                                val resolved = withContext(Dispatchers.IO) {
                                    paths.map { path ->
                                        knownSelectionMap[path] ?: run {
                                            if (SafStorage.isSaf(path)) {
                                                val info = SafTree.inspectDocument(context, Uri.parse(path))
                                                FileItem(
                                                    name = info?.name?.ifBlank { path.substringAfterLast('/') } ?: path.substringAfterLast('/'),
                                                    path = path,
                                                    directory = info?.isDirectory == true,
                                                    size = if (info?.isDirectory == true) 0L else (info?.size ?: 0L),
                                                    modified = info?.modified ?: 0L,
                                                    archive = false,
                                                )
                                            } else {
                                                val f = File(path)
                                                val isDir = f.isDirectory
                                                FileItem(
                                                    name = f.name.ifBlank { path },
                                                    path = path,
                                                    directory = isDir,
                                                    size = if (isDir) 0L else f.length().coerceAtLeast(0L),
                                                    modified = f.lastModified(),
                                                    archive = false,
                                                )
                                            }
                                        }
                                    }
                                }
                                if (resolved.size == 1) {
                                    selectionSingleInfo = resolved[0]
                                } else if (resolved.size > 1) {
                                    multiInfoItems = resolved
                                }
                            }
                        }
                    },
                    onCopy = { if (split) transferSelected(false, destPane) else takeSelection(false) },
                    onMove = { if (split) transferSelected(true, destPane) else takeSelection(true) },
                    canCompare = canCompareSelection,
                    onCompare = {
                        val targetPaths = sel.selected.take(2)
                        scope.launch {
                            val pair = withContext(Dispatchers.IO) {
                                targetPaths.map { path ->
                                    knownSelectionMap[path] ?: FileItem(
                                        name = File(path).name,
                                        path = path,
                                        directory = false,
                                        size = File(path).length(),
                                        modified = File(path).lastModified(),
                                        archive = false,
                                    )
                                }
                            }
                            if (pair.size == 2) {
                                sel.selecting = false
                                sel.selected.clear()
                                if (isApkFile(pair[0].name) && isApkFile(pair[1].name)) {
                                    activeApkCompare = pair[0].path to pair[1].path
                                } else {
                                    activeDiffPair = pair[0] to pair[1]
                                }
                            }
                        }
                    },
                    onBatchRename = {
                        when {
                            sel.selected.isEmpty() -> message = "Tap items to select them first."
                            sel.selected.any { SafStorage.isSaf(it) } -> message = "Batch rename is supported on internal storage."
                            else -> showBatchRename = true
                        }
                    },
                    onShare = { sharePaths(sel.selected.toList()) },
                    onZip = {
                        when {
                            sel.selected.isEmpty() -> message = "Tap items to select them first."
                            activePane.category != null -> message = "Open a folder first to save the archive."
                            sel.selected.any { needsPrivilegedStage(it) } || needsPrivilegedStage(activePane.path) ->
                                message = "Copy protected files to internal storage first to compress."
                            else -> {
                                val localInputs = sel.selected.filter { !SafStorage.isSaf(it) }
                                zipInputs = localInputs
                                zipDestDir = activePane.path
                                val suggestedBase = when {
                                    localInputs.size == 1 -> {
                                        val entry = knownSelectionMap[localInputs[0]]
                                        val rawName = entry?.name ?: File(localInputs[0]).name
                                        if (entry?.directory == true) rawName else rawName.substringBeforeLast('.').ifBlank { rawName }
                                    }
                                    activePane.path != root && !SafStorage.isSaf(activePane.path) ->
                                        File(activePane.path).name
                                    else -> "Archive"
                                }.trim().ifBlank { "Archive" }
                                zipName = "$suggestedBase.zip"
                                showCompress = true
                            }
                        }
                    },
                    onExtract = {
                        val picked = sel.selected.toList()
                        when {
                            picked.isEmpty() -> message = "Tap items to select them first."
                            batch.running || viewModel.extraction.value.running -> message = "Another extraction is running. Wait for it to finish."
                            else -> {
                                passwordScope.launch {
                                    val archives = withContext(Dispatchers.IO) {
                                        picked.filter { p ->
                                            if (SafStorage.isSaf(p)) {
                                                false
                                            } else {
                                                val f = File(p)
                                                if (!f.isFile) false
                                                else if (isArchive(f.name)) true
                                                else !isDedicatedZipContainer(f.name) && hasArchiveSignature(f)
                                            }
                                        }
                                    }
                                    when {
                                        archives.isEmpty() -> message = "Select archive files (zip, 7z, tar, rar, pkg, or misnamed archives) on phone storage to extract."
                                        archives.any { needsPrivilegedStage(it) } -> message = "Tap a protected archive directly or copy it to internal storage first."
                                        archives.size == 1 -> {
                                            val single = archives.first()
                                            sel.selecting = false
                                            sel.selected.clear()
                                            onOpenArchive(single)
                                        }
                                        else -> {
                                            sel.selecting = false
                                            sel.selected.clear()
                                            val locked = withContext(Dispatchers.IO) { ArchiveProtection.protectedArchives(archives) }
                                            if (locked.isEmpty()) openBatchPlanner(archives, emptyMap())
                                            else {
                                                batchArchives = archives
                                                batchPasswords = emptyPasswords()
                                                batchPasswordWrong = false
                                                passwordQueue = locked
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                    onDelete = {
                        if (sel.selected.isEmpty()) message = "Tap items to select them first."
                        else confirmDelete = true
                    },
                    onDone = {
                        sel.selecting = false
                        sel.selected.clear()
                        sel.sourcePaneIndex = null
                    },
                )
            }
        }

        Spacer(Modifier.height(4.dp))
    }

    val rootPadMod = if (isWideLayout) {
        Modifier.fillMaxSize().displayCutoutPadding().statusBarsPadding().padding(horizontal = 16.dp)
    } else {
        Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 12.dp)
    }
    val hasPasteBar = (sel.clipboard != null || archiveClip != null) && !sel.selecting
    LaunchedEffect(hasPasteBar) {
        if (!hasPasteBar) pasteBarExpanded = false
    }
    val sheetHost = LocalSheetOverlayHost.current
    val chromeHost = LocalChromeVisibilityHost.current
    val showFab = granted &&
        activePane.category == null &&
        !sel.selecting &&
        !(hasPasteBar && pasteBarExpanded) &&
        activeTransfer == null &&
        !searchOpen &&
        editingTextItem == null &&
        hexEditItem == null &&
        activeDiffPair == null &&
        (sheetHost?.entries?.isEmpty() != false) &&
        (chromeHost?.hideBottomChrome != true)
    val fabHost = LocalFloatingFabHost.current
    val showFabState = rememberUpdatedState(showFab)
    val hasPasteBarState = rememberUpdatedState(hasPasteBar)
    val isWideState = rememberUpdatedState(isWideLayout)
    val isCompactState = rememberUpdatedState(isCompactHeight)
    val fabDraw: @Composable BoxScope.(HazeState?) -> Unit = { sharedHaze ->
        val fabVisible = showFabState.value
        val fabHasPasteBar = hasPasteBarState.value
        val fabWide = isWideState.value
        val fabCompact = isCompactState.value
        val targetFabBottom = when {
            fabHasPasteBar && fabWide && fabCompact -> 146.dp
            fabHasPasteBar -> 160.dp
            fabWide && fabCompact -> 10.dp
            fabWide -> 14.dp
            else -> 92.dp
        }
        val fabBottomPad by animateDpAsState(
            targetValue = targetFabBottom,
            animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f),
            label = "fabBottomPad",
        )
        val fabSize = if (fabWide && fabCompact) 50.dp else 56.dp
        val fabHazeStyle = remember(AppPrefs.themeMode, IsLightTheme, CronosBlue, CronosBlueDeep) {
            when {
                AppPrefs.themeMode == ThemeMode.PureMaterial -> HazeStyle(
                    backgroundColor = CronosBlue,
                    tints = listOf(HazeTint(CronosBlue.copy(alpha = 0.86f))),
                    blurRadius = 20.dp,
                )
                IsLightTheme -> HazeStyle(
                    backgroundColor = Color(0xFFF2F5FA),
                    tints = listOf(
                        HazeTint(Color.White.copy(alpha = 0.36f)),
                        HazeTint(CronosBlue.copy(alpha = 0.30f)),
                    ),
                    blurRadius = 20.dp,
                )
                else -> HazeStyle(
                    backgroundColor = CronosBlueDeep,
                    tints = listOf(
                        HazeTint(CronosBlue.copy(alpha = 0.42f)),
                        HazeTint(Color.Black.copy(alpha = 0.22f)),
                    ),
                    blurRadius = 20.dp,
                )
            }
        }
        val fabBorderBrush = remember(AppPrefs.themeMode, IsLightTheme, CronosBlue, CronosCyan) {
            when {
                AppPrefs.themeMode == ThemeMode.PureMaterial -> Brush.verticalGradient(
                    listOf(CronosCyan.copy(alpha = 0.48f), CronosBlue.copy(alpha = 0.22f), CronosCyan.copy(alpha = 0.34f)),
                )
                IsLightTheme -> Brush.verticalGradient(
                    listOf(CronosBlue.copy(alpha = 0.52f), CronosBlue.copy(alpha = 0.20f), CronosBlue.copy(alpha = 0.44f)),
                )
                else -> Brush.verticalGradient(
                    listOf(CronosCyan.copy(alpha = 0.62f), CronosBlue.copy(alpha = 0.18f), CronosCyan.copy(alpha = 0.40f)),
                )
            }
        }
        val fabIconTint = when {
            AppPrefs.themeMode == ThemeMode.PureMaterial -> onAccentColor()
            IsLightTheme -> TextPrimary
            else -> Color.White
        }
        val surfaceMod = if (sharedHaze != null && AppPrefs.themeMode != ThemeMode.PureMaterial) {
            Modifier
                .size(fabSize)
                .shadow(elevation = if (IsLightTheme) 12.dp else 18.dp, shape = CircleShape, clip = false)
                .clip(CircleShape)
                .hazeChild(state = sharedHaze, style = fabHazeStyle)
                .border(1.dp, fabBorderBrush, CircleShape)
        } else {
            Modifier
                .size(fabSize)
                .shadow(elevation = if (IsLightTheme) 12.dp else 18.dp, shape = CircleShape, clip = false)
                .clip(CircleShape)
                .background(CronosBlue.copy(alpha = 0.88f))
                .border(1.dp, fabBorderBrush, CircleShape)
        }
        val fabRotation by animateFloatAsState(
            targetValue = if (showQuickCreateSheet) 45f else 0f,
            animationSpec = if (MotionPrefs.enabled) CronosMotion.snappySpring() else tween(0),
            label = "fabRotate",
        )
        AnimatedVisibility(
            visible = fabVisible,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .displayCutoutPadding()
                .navigationBarsPadding()
                .padding(
                    end = if (fabWide) 22.dp else 18.dp,
                    bottom = fabBottomPad,
                ),
            enter = cronosFabEnter(),
            exit = cronosFabExit(),
        ) {
            Box(
                modifier = surfaceMod.bounceClick(pressedScale = 0.90f) { showQuickCreateSheet = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "New folder or file",
                    tint = fabIconTint,
                    modifier = Modifier
                        .size(if (fabWide && fabCompact) 24.dp else 26.dp)
                        .graphicsLayer { rotationZ = fabRotation },
                )
            }
        }
    }
    val fabDrawState = rememberUpdatedState(fabDraw)
    if (fabHost != null) {
        val fabSlot = remember {
            FloatingFabSlot { sharedHaze ->
                val drawFab = fabDrawState.value
                drawFab(this, sharedHaze)
            }
        }
        DisposableEffect(fabHost, fabSlot) {
            fabHost.slot = fabSlot
            onDispose {
                if (fabHost.slot === fabSlot) fabHost.slot = null
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(rootPadMod) {
            header()
            panes()
            val hasBottomBar = sel.selecting || sel.clipboard != null || archiveClip != null || activeTransfer != null
            if (hasBottomBar) {
                Spacer(Modifier.navigationBarsPadding().height(if (isCompactHeight) 66.dp else 82.dp))
            }
        }
        if (fabHost == null) {
            fabDraw(this, LocalContentHazeState.current)
        }
    }

    editingTextItem?.let { target ->
        FileTextEditor(
            item = target,
            onSaved = {
                FolderSizeCache.invalidateAffected(subtreePaths = listOf(target.path))
                message = "Saved ${target.name}."
                refresh++
            },
            onError = { message = it },
            onCompare = { current ->
                editingTextItem = null
                val base = stagedDiffItem
                if (base != null && base.path != current.path) {
                    activeDiffPair = base to current
                    stagedDiffItem = null
                } else {
                    stagedDiffItem = current
                    message = "Staged ${current.name} for Diff — open ⋮ on another file and tap Compare."
                }
            },
            onDismiss = { editingTextItem = null },
        )
    }

    hexEditItem?.let { target ->
        HexEditorScreen(
            item = target,
            onSaved = { FolderSizeCache.invalidateAffected(subtreePaths = listOf(target.path)); refresh++ },
            onMessage = { message = it },
            onDismiss = { hexEditItem = null },
        )
    }

    openAsItem?.let { target ->
        fun openStagedOrDirect(action: (String) -> Unit) {
            openAsItem = null
            if (SafStorage.isSaf(target.path)) {
                message = "Copy from mounted storage first to use this viewer."
                return
            }
            if (needsPrivilegedStage(target.path)) {
                message = "Preparing ${target.name}…"
                scope.launch {
                    FileOpener.stageForAccess(context, target.path, target.size)
                        .onSuccess { staged ->
                            message = null
                            action(staged.absolutePath)
                        }
                        .onFailure { err -> message = err.message ?: "Could not stage file." }
                }
            } else {
                action(target.path)
            }
        }
        val ext = target.name.substringAfterLast('.', "").lowercase()
        val isLocal = !SafStorage.isSaf(target.path) && !needsPrivilegedStage(target.path)
        val detectedArchiveFormat by produceState<String?>(initialValue = null, target.path) {
            value = when {
                isLocal -> withContext(Dispatchers.IO) { detectArchiveSignature(File(target.path), allowSfx = true, allowDeep = true) }
                SafStorage.isSaf(target.path) -> withContext(Dispatchers.IO) { detectArchiveSignature(context, Uri.parse(target.path)) }
                needsPrivilegedStage(target.path) -> withContext(Dispatchers.IO) {
                    PrivilegedFileAccess.read(target.path, 512).getOrNull()?.let { detectArchiveHeaderBytes(it, it.size, target.size) }
                }
                else -> null
            }
        }
        val canOpenAsArchive = isArchive(target.name) || detectedArchiveFormat != null || isPotentialMisnamedArchive(target.name)
        val detectedText by produceState(initialValue = isTextEditable(target.name), target.path) {
            value = when {
                isTextEditable(target.name) -> true
                isKnownBinary(target.name) -> false
                !isLocal -> true
                else -> withContext(Dispatchers.IO) { sniffFileIsText(File(target.path)) }
            }
        }
        val docKind = remember(target.name) { DocFormats.kindOf(target.name, null) }
        val isPdf = ext == "pdf"
        val isSvg = ext == "svg" || ext == "svgz"
        val isFont = ext in setOf("ttf", "otf", "ttc", "woff", "woff2")
        val isImg = ViewerTypes.isImage(target.name)
        val isMedia = MediaKinds.isMedia(target.name)
        val isOfficeDoc = docKind != null && docKind != DocKind.PDF && docKind != DocKind.TEXT && docKind != DocKind.LEGACY_OFFICE

        CronosBottomSheet(onDismissRequest = { openAsItem = null }, glow = CronosCyan) {
            Text("Open as…", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Text(target.name, style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (isPdf) {
                    ActionSheetRow(Icons.Rounded.PictureAsPdf, "PDF reader", CronosCyan) {
                        if (SafStorage.isSaf(target.path)) {
                            openAsItem = null
                            message = "Preparing ${target.name}…"
                            scope.launch {
                                val safUri = Uri.parse(target.path)
                                val safParentUri = SafTree.parentDocumentUri(safUri)?.toString()
                                withContext(Dispatchers.IO) {
                                    runCatching {
                                        val stageDir = File(context.cacheDir, "pdf_saf_view").apply { mkdirs() }
                                        val staged = File(stageDir, "${System.currentTimeMillis()}_${target.name}")
                                        SafTree.openInput(context, safUri).getOrThrow().use { ins ->
                                            staged.outputStream().use { out -> ins.copyTo(out, 64 * 1024) }
                                        }
                                        staged
                                    }
                                }.onSuccess { staged ->
                                    message = null
                                    FileOpener.openAsPdf(
                                        context = context,
                                        path = staged.absolutePath,
                                        destDirLocation = safParentUri,
                                        displayName = target.name,
                                    ).onFailure { message = it.message }
                                }.onFailure { err ->
                                    message = err.message ?: "Could not open ${target.name} from storage."
                                }
                            }
                        } else {
                            openStagedOrDirect { p -> FileOpener.openAsPdf(context, p).onFailure { message = it.message } }
                        }
                    }
                }
                if (isOfficeDoc) {
                    ActionSheetRow(Icons.Rounded.Description, "Document viewer (${docKind?.label ?: "Document"})", CronosCyan) {
                        openStagedOrDirect { p -> FileOpener.openAsDocument(context, p).onFailure { message = it.message } }
                    }
                }
                if (isImg) {
                    ActionSheetRow(Icons.Rounded.Photo, "Image viewer", CronosCyan) {
                        openStagedOrDirect { p -> FileOpener.openAsViewer(context, p, ViewerActivity.MODE_IMAGE).onFailure { message = it.message } }
                    }
                }
                if (isImg) {
                    ActionSheetRow(Icons.Rounded.PictureAsPdf, "Convert to PDF", CronosCyan) {
                        openAsItem = null
                        message = "Converting ${target.name} to PDF…"
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                runCatching {
                                    com.cronosmanager.app.pdf.PdfEngine.ensureInitialized(context)
                                    com.cronosmanager.app.pdf.PdfStorageBridge.withScopedWorkDir(context.cacheDir) { workDir ->
                                        val stagedIn = com.cronosmanager.app.pdf.PdfStorageBridge.stageInputForReading(context, target.path, workDir)
                                        val stagedOut = File(workDir, "image_to_pdf.pdf")
                                        com.cronosmanager.app.pdf.PdfEngine.imagesToPdf(listOf(stagedIn), stagedOut)
                                        val destDir = if (SafStorage.isSaf(target.path)) {
                                            com.cronosmanager.app.data.SafTree.parentDocumentUri(Uri.parse(target.path))?.toString().orEmpty()
                                        } else {
                                            File(target.path).parent.orEmpty()
                                        }
                                        val stem = com.cronosmanager.app.pdf.PdfStorageBridge.splitStemAndExt(target.name).first
                                        com.cronosmanager.app.pdf.PdfStorageBridge.commitOutput(context, stagedOut, destDir, "${stem}.pdf")
                                    }
                                }
                            }
                            res.onSuccess { commit ->
                                message = "Saved ${commit.displayName}"
                            }.onFailure { err ->
                                message = err.message ?: "Image to PDF failed."
                            }
                        }
                    }
                }
                if (isSvg) {
                    ActionSheetRow(Icons.Rounded.Code, "SVG vector viewer", CronosCyan) {
                        openStagedOrDirect { p -> FileOpener.openAsViewer(context, p, ViewerActivity.MODE_SVG).onFailure { message = it.message } }
                    }
                }
                if (isMedia) {
                    ActionSheetRow(Icons.Rounded.Movie, "Video / Audio player", CronosCyan) {
                        openStagedOrDirect { p -> FileOpener.openAsMedia(context, p).onFailure { message = it.message } }
                    }
                }
                if (isFont) {
                    ActionSheetRow(Icons.Rounded.FontDownload, "Font preview", CronosCyan) {
                        openStagedOrDirect { p -> FileOpener.openAsViewer(context, p, ViewerActivity.MODE_FONT).onFailure { message = it.message } }
                    }
                }
                if (canOpenAsArchive) {
                    val archLabel = detectedArchiveFormat?.let { "Open as archive ($it)" } ?: "Open as archive"
                    ActionSheetRow(Icons.Rounded.Archive, archLabel, CronosBlue) {
                        openAsItem = null
                        handleOpenArchive(target)
                    }
                }
                if (detectedText || ext == "svg" || ext == "rtf") {
                    ActionSheetRow(Icons.Rounded.Edit, "Text / Config editor", CronosCyan) {
                        openAsItem = null
                        editingTextItem = target
                    }
                }
                ActionSheetRow(Icons.Rounded.DataObject, "Hex editor (raw bytes)", CronosBlue) {
                    openAsItem = null
                    hexEditItem = target
                }
                ActionSheetRow(Icons.Rounded.OpenInNew, "Other app", TextSecondary) {
                    openStagedOrDirect { p -> FileOpener.openExternal(context, p).onFailure { message = it.message ?: "No app available." } }
                }
            }
            Spacer(Modifier.height(10.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { openAsItem = null }
        }
    }

    repairRarItem?.let { target ->
        CronosBottomSheet(onDismissRequest = { if (!repairingRar) repairRarItem = null }, glow = Warning) {
            Text("Interrupted RAR5 archive", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${target.name} · ${formatBytes(target.size)}",
                style = MaterialTheme.typography.bodySmall,
                color = CronosCyan,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Every verified batch already packed is safely inside this file, and any remaining files are still in your source folder. Repairing trims only the unfinished tail and turns this into a valid .rar you can shrink-extract right back into your folder.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Prefer to finish compressing instead? Cancel here, tap Compress on your source folder, choose RAR + Shrink in place with the same archive name, and Cronos will auto-resume.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary.copy(alpha = 0.85f),
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(0.42f), enabled = !repairingRar) {
                    repairRarItem = null
                }
                PrimaryButton(
                    text = if (repairingRar) "Repairing…" else "Repair & Open RAR",
                    modifier = Modifier.weight(0.58f),
                    enabled = !repairingRar,
                    onClick = {
                        repairingRar = true
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                RarPackingRepair.repairInPlace(File(target.path))
                            }
                            repairingRar = false
                            res.onSuccess { info ->
                                FolderSizeCache.invalidateAffected(subtreePaths = listOf(target.path, info.repairedFile.absolutePath))
                                repairRarItem = null
                                refresh++
                                val trimTxt = if (info.trimmedBytes > 0L) " (trimmed ${formatBytes(info.trimmedBytes)} tail)" else ""
                                message = "Repaired ${info.repairedFile.name} · ${info.validEntries} entries recovered$trimTxt."
                                onOpenArchive(info.repairedFile.absolutePath)
                            }.onFailure { err ->
                                message = err.message ?: "Could not repair interrupted RAR5 archive."
                            }
                        }
                    },
                )
            }
        }
    }

    inspectApkPath?.let { apkPath ->
        ApkInspectorSheet(
            apkPath = apkPath,
            initialTab = 0,
            stagedCompareApkName = stagedCompareApk?.let { File(it).name },
            onCompareApk = {
                val base = stagedCompareApk
                if (base == null || base == apkPath) {
                    stagedCompareApk = apkPath
                    message = "Selected ${File(apkPath).name} — open Edit APK on a second APK and tap Compare APK."
                } else {
                    stagedCompareApk = null
                    activeApkCompare = base to apkPath
                }
            },
            onInstallApk = { pathToInstall ->
                FileOpener.open(context, pathToInstall).onFailure { err ->
                    message = err.message ?: "Could not launch APK installer."
                }
            },
            onChanged = { FolderSizeCache.clear(); refresh++ },
            onMessage = { msg -> message = msg },
            onDismiss = { inspectApkPath = null },
        )
    }

    activeApkCompare?.let { (leftApk, rightApk) ->
        ApkCompareSheet(
            leftPath = leftApk,
            rightPath = rightApk,
            onDismiss = { activeApkCompare = null },
        )
    }

    activeDiffPair?.let { (left, right) ->
        FileDiffScreen(
            leftItem = left,
            rightItem = right,
            onDismiss = { activeDiffPair = null },
        )
    }

    if (showBatchRename) {
        BatchRenameDialog(
            paths = sel.selected.toList(),
            onDone = { msg ->
                showBatchRename = false
                sel.selecting = false
                sel.selected.clear()
                FolderSizeCache.clear()
                message = msg
                refresh++
            },
            onDismiss = { showBatchRename = false },
        )
    }

    if (showBrowserMenu) {
        BrowserActionsDialog(
            showHidden = showHiddenGlobal,
            onToggleHidden = { AppPrefs.setShowHidden(context, it) },
            viewMode = AppPrefs.fileViewMode,
            onViewMode = { AppPrefs.setFileViewMode(context, it) },
            hasMount = activeMount != null,
            bookmarkCount = bookmarks.size,
            onOpenBookmarks = {
                showBrowserMenu = false
                bookmarks = BookmarkStore.list(context)
                showBookmarksSheet = true
            },
            onDiscoverAppStorage = {
                showBrowserMenu = false
                showAppStorageSheet = true
            },
            onAddStorage = {
                showBrowserMenu = false
                runCatching { mountLauncher.launch(null) }.onFailure {
                    message = "No system storage picker is available on this device."
                }
            },
            onRemoveStorage = {
                showBrowserMenu = false
                activeMount?.let { removeMount(it) }
            },
            onDismiss = { showBrowserMenu = false },
        )
    }

    if (showBookmarksSheet) {
        CronosBottomSheet(onDismissRequest = { showBookmarksSheet = false }, glow = CronosCyan) {
            Text("Bookmarks", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
            Text("Quick jump to pinned folders & files", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(10.dp))
            if (bookmarks.isEmpty()) {
                Text(
                    text = "No bookmarks yet. Tap the bookmark icon on the path bar to pin any folder for 1-tap access.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    bookmarks.forEach { bm ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(GlassWhite.copy(alpha = 0.05f))
                                .bounceClick(pressedScale = 0.97f) {
                                    showBookmarksSheet = false
                                    if (bm.isSaf) {
                                        val targetPane = currentActivePane()
                                        targetPane.history.clear()
                                        targetPane.category = null
                                        targetPane.path = bm.path
                                    } else if (bm.isDirectory) {
                                        jumpToPath(bm.path)
                                    } else {
                                        val parent = File(bm.path).parent
                                        if (!parent.isNullOrBlank()) jumpToPath(parent)
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (bm.isSaf) Icons.Rounded.FolderOpen else Icons.Rounded.Bookmark,
                                contentDescription = null,
                                tint = CronosCyan,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(bm.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = if (bm.isSaf) "Connected storage" else bm.path,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = {
                                    BookmarkStore.remove(context, bm.path)
                                    bookmarks = BookmarkStore.list(context)
                                },
                                modifier = Modifier.size(30.dp),
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove bookmark", tint = TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { showBookmarksSheet = false }
        }
    }

    if (showAppStorageSheet) {
        val discovered by produceState<List<DiscoveredAppStorage>?>(initialValue = null, mounts) {
            value = withContext(Dispatchers.IO) { AppStorageDiscovery.discover(context, mounts) }
        }
        CronosBottomSheet(onDismissRequest = { showAppStorageSheet = false }, glow = CronosCyan) {
            Text("App folders", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
            Text("Tap any app below to connect its shared folder", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(10.dp))
            val list = discovered
            when {
                list == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.5.dp)
                }
                list.isEmpty() -> Text(
                    text = "No third-party SAF storage providers found on this device. You can still mount any folder using Add external storage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                else -> Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    list.forEach { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(GlassWhite.copy(alpha = 0.05f))
                                .bounceClick(pressedScale = 0.97f) {
                                    showAppStorageSheet = false
                                    runCatching {
                                        mountLauncher.launch(
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                                android.provider.DocumentsContract.buildRootsUri(app.authority)
                                            } else {
                                                null
                                            },
                                        )
                                    }.onFailure {
                                        runCatching { mountLauncher.launch(null) }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = if (app.alreadyMounted) Success else CronosCyan, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            StatusPill(
                                text = if (app.alreadyMounted) "Mounted" else "Mount",
                                color = if (app.alreadyMounted) Success else CronosCyan,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth()) { showAppStorageSheet = false }
        }
    }

    pendingXapkPreview?.let { preview ->
        val selectedSplits = remember(preview.path) {
            mutableStateOf(preview.splits.filter { it.recommended }.map { it.entryName }.toSet())
        }
        val includeObb = remember(preview.path) { mutableStateOf(preview.obbs.isNotEmpty()) }
        CronosBottomSheet(onDismissRequest = { pendingXapkPreview = null }, glow = Success) {
            Text("Install App Bundle", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
            Text("${preview.fileName} · ${preview.splits.size} splits", style = MaterialTheme.typography.bodySmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(10.dp))
            Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                preview.splits.forEach { split ->
                    val checked = split.entryName in selectedSplits.value
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (checked) Success.copy(alpha = 0.09f) else GlassWhite.copy(alpha = 0.04f))
                            .bounceClick(pressedScale = 0.98f) {
                                selectedSplits.value = if (checked) {
                                    selectedSplits.value - split.entryName
                                } else {
                                    selectedSplits.value + split.entryName
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CronosSpringCheck(
                            checked = checked,
                            onCheckedChange = { on ->
                                selectedSplits.value = if (on) selectedSplits.value + split.entryName else selectedSplits.value - split.entryName
                            },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(split.displayName, style = MaterialTheme.typography.bodySmall, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${split.kind.label} · ${formatBytes(split.size)}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                        if (split.recommended) {
                            StatusPill(text = "Match", color = Success)
                        }
                    }
                }
                if (preview.obbs.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(GlassWhite.copy(alpha = 0.05f)).padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Include ${preview.obbs.size} OBB file(s)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text(formatBytes(preview.obbs.sumOf { it.size }), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                        CronosSquishSwitch(checked = includeObb.value, onCheckedChange = { includeObb.value = it })
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { pendingXapkPreview = null }
                PrimaryButton(
                    text = "Install (${selectedSplits.value.size})",
                    modifier = Modifier.weight(1f),
                    enabled = selectedSplits.value.isNotEmpty(),
                ) {
                    val chosen = selectedSplits.value
                    val obb = includeObb.value
                    val path = preview.path
                    pendingXapkPreview = null
                    scope.launch {
                        XapkInstaller.install(context.applicationContext, path, chosen, obb)
                    }
                }
            }
        }
    }

    passwordQueue.firstOrNull()?.let { locked ->
        ArchivePasswordDialog(
            archiveName = File(locked).name,
            wrong = batchPasswordWrong,
            busy = batchPasswordBusy,
            onCancel = {
                passwordQueue = passwordQueue.drop(1)
                batchPasswordWrong = false
                if (passwordQueue.isEmpty()) openBatchPlanner(batchArchives, batchPasswords)
            },
            onUnlock = { attempt ->
                batchPasswordBusy = true
                passwordScope.launch {
                    val ok = withContext(Dispatchers.IO) { ArchiveProtection.unlocks(locked, attempt) }
                    batchPasswordBusy = false
                    if (ok) {
                        batchPasswords = batchPasswords + (locked to attempt)
                        batchPasswordWrong = false
                        passwordQueue = passwordQueue.drop(1)
                        if (passwordQueue.isEmpty()) openBatchPlanner(batchArchives, batchPasswords)
                    } else {
                        batchPasswordWrong = true
                    }
                }
            },
        )
    }

    if (showBatch) {
        BatchDialog(
            batch = batch,
            onStop = { BatchExtractor.stop() },
            onHide = { showBatch = false },
            onClose = {
                showBatch = false
                BatchExtractor.clear()
            },
        )
    }

    if (showCompress) {
        CompressDialog(
            count = zipInputs.size,
            busy = bgCompress.running,
            name = zipName,
            onName = { zipName = it },
            onCancel = { showCompress = false },
            inputs = zipInputs,
            destDir = zipDestDir,
            keepFree = viewModel.defaultKeepFree(),
            progress = bgCompress.progress,
            speedBps = bgCompress.speedBps,
            onCancelCompress = { BackgroundCompression.cancel() },
            onCompress = { req ->
                val typed = req.fileName.trim()
                when {
                    typed.isBlank() || typed.contains('/') || typed.contains('\\') -> message = "Use a plain name for the archive."
                    zipInputs.isEmpty() -> message = "Nothing to compress. Select files on phone storage first."
                    SafStorage.isSaf(zipDestDir) -> message = "Open a folder on phone storage to save the archive."
                    BackgroundCompression.isRunning -> message = "Another compression is already running in the background."
                    else -> {
                        val output = File(zipDestDir, typed).absolutePath
                        val started = BackgroundCompression.start(
                            context = context,
                            output = output,
                            fileName = typed,
                            inputs = zipInputs,
                            format = req.format,
                            level = req.level,
                            password = req.password,
                            encryption = req.encryption,
                            encryptHeaders = req.encryptHeaders,
                            rawSingleFile = req.rawSingleFile,
                            splitBytes = req.splitBytes,
                            keepSources = req.keepSources,
                            keepFree = viewModel.defaultKeepFree(),
                        )
                        if (!started) {
                            message = "Another compression is already running."
                        }
                    }
                }
            },
        )
    }

    pending?.let { p ->
        ConflictDialog(
            scan = p.scan,
            onChoose = { policy ->
                pending = null
                if (p.cut && (p.paths.any { SafStorage.isSaf(it) } || SafStorage.isSaf(p.dest))) {
                    pendingMovePlan = MoveSpacePlanRequest(p.paths, p.dest, pathTitle(context, p.dest), policy)
                } else {
                    runTransfer(p.paths, p.cut, p.dest, policy)
                }
            },
            onCancel = { pending = null },
        )
    }

    pendingMovePlan?.let { req ->
        MoveSpacePlanDialog(
            request = req,
            onConfirm = {
                pendingMovePlan = null
                runTransfer(req.paths, true, req.dest, req.policy)
            },
            onCancel = { pendingMovePlan = null },
        )
    }

    if (showQuickCreateSheet) {
        CronosBottomSheet(onDismissRequest = { showQuickCreateSheet = false }, glow = CronosCyan) {
            Text("Create new", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(3.dp))
            Text(
                text = "In ${pathTitle(context, activePane.path)}",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            BrowserActionRow(Icons.Rounded.CreateNewFolder, "New folder", "Create an empty folder here") {
                showQuickCreateSheet = false
                quickFolderName = ""
                showQuickNewFolder = true
            }
            BrowserActionRow(Icons.Rounded.NoteAdd, "New file", "Create an empty text or config file here") {
                showQuickCreateSheet = false
                showQuickNewFile = true
            }
            Spacer(Modifier.height(10.dp))
            SecondaryButton("Cancel", Modifier.fillMaxWidth()) { showQuickCreateSheet = false }
        }
    }

    if (showSortSheet) {
        val ascLabel = when (sortMode) {
            SortMode.Size -> "Smallest first"
            SortMode.Date -> "Oldest first"
            else -> "Ascending (A→Z)"
        }
        val descLabel = when (sortMode) {
            SortMode.Size -> "Largest first"
            SortMode.Date -> "Newest first"
            else -> "Descending (Z→A)"
        }
        CronosBottomSheet(onDismissRequest = { showSortSheet = false }, glow = CronosCyan) {
            Text("Sort files", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            SortMode.entries.forEach { mode ->
                val picked = mode == sortMode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (picked) CronosBlue.copy(alpha = 0.22f) else GlassWhite.copy(alpha = 0.05f))
                        .bounceClick(pressedScale = 0.96f) {
                            if (sortMode != mode) {
                                sortMode = mode
                                descending = mode == SortMode.Size || mode == SortMode.Date
                            }
                            showSortSheet = false
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (picked) TextPrimary else TextSecondary,
                        fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (picked) {
                        Icon(Icons.Rounded.Check, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(18.dp))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassChip(
                    text = ascLabel,
                    selected = !descending,
                    modifier = Modifier.weight(1f),
                ) {
                    descending = false
                    showSortSheet = false
                }
                GlassChip(
                    text = descLabel,
                    selected = descending,
                    modifier = Modifier.weight(1f),
                ) {
                    descending = true
                    showSortSheet = false
                }
            }
        }
    }

    if (showQuickNewFile) {
        NewFileDialog(activePane.path, { FolderSizeCache.invalidateAffected(subtreePaths = emptyList(), parentDirs = listOf(activePane.path)); message = it; refresh++ }) { showQuickNewFile = false }
    }

    if (showQuickNewFolder) {
        CronosBottomSheet(onDismissRequest = { showQuickNewFolder = false }, glow = CronosCyan) {
            Text("New folder", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                text = pathTitle(context, activePane.path),
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = quickFolderName,
                onValueChange = { quickFolderName = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Folder name", color = TextSecondary) },
                singleLine = true,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { showQuickNewFolder = false }
                PrimaryButton("Create", Modifier.weight(1f), enabled = quickFolderName.isNotBlank()) {
                    val name = quickFolderName.trim()
                    val here = activePane.path
                    showQuickNewFolder = false
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            when {
                                SafStorage.isSaf(here) -> SafTree.createFolder(context, Uri.parse(here), name).map { name }
                                needsPrivilegedStage(here) -> PrivilegedFileAccess.createFolder(File(here, name).absolutePath).map { name }
                                else -> FileOperations.createFolder(File(here), name).map { it.name }
                            }
                        }
                        result.onSuccess {
                            if (!SafStorage.isSaf(here)) RecentHighlightStore.mark(File(here, it).absolutePath)
                            message = "Created $it."
                        }.onFailure { message = it.message ?: "Could not create folder." }
                        FolderSizeCache.invalidateAffected(subtreePaths = emptyList(), parentDirs = listOf(here))
                        refresh++
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        CronosBottomSheet(onDismissRequest = { confirmDelete = false }, glow = Danger) {
            Text("Delete ${pluralItems(sel.selected.size)}?", style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("They will be deleted permanently. Folders are deleted with everything inside them.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { confirmDelete = false }
                PrimaryButton("Delete", Modifier.weight(1f)) {
                    val paths = sel.selected.toList()
                    confirmDelete = false
                    sel.selecting = false
                    sel.selected.clear()
                    deletePaths(paths)
                }
            }
        }
    }

    selectionSingleInfo?.let { item ->
        InfoDialog(
            item = item,
            onCopied = { message = it },
            onChanged = { FolderSizeCache.invalidateAffected(subtreePaths = listOf(item.path)); refresh++ },
            onDismiss = { selectionSingleInfo = null },
        )
    }

    if (multiInfoItems.isNotEmpty()) {
        MultiDetailsSheet(
            items = multiInfoItems,
            onCopied = { message = it },
            onDismiss = { multiInfoItems = emptyList() },
        )
    }
}
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PaneView(
    pane: PaneState,
    data: PaneData,
    sel: SelectionState,
    sortMode: SortMode,
    descending: Boolean,
    onCycleSort: () -> Unit,
    onToggleDirection: () -> Unit,
    compact: Boolean,
    highlighted: Boolean,
    paneIndex: Int,
    hasUp: Boolean,
    onActivate: () -> Unit,
    onNavigate: (String) -> Unit,
    onUp: () -> Unit,
    onOpenFile: (FileItem) -> Unit,
    onExtractArchive: (FileItem) -> Unit,
    onCompress: (FileItem) -> Unit,
    onShare: (FileItem) -> Unit,
    onInstallBundle: (FileItem) -> Unit,
    onEditText: (FileItem) -> Unit,
    onOpenAs: (FileItem) -> Unit,
    onInspectApk: (FileItem) -> Unit,
    stagedDiffName: String?,
    onCompareItem: (FileItem) -> Unit,
    onMessage: (String) -> Unit,
    onChanged: () -> Unit,
    onClipboard: (List<String>, Boolean) -> Unit,
    onDelete: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val category = pane.category
    val listState = rememberLazyListState()
    var actionItem by remember { mutableStateOf<FileItem?>(null) }
    var infoItem by remember { mutableStateOf<FileItem?>(null) }
    var renameItem by remember { mutableStateOf<FileItem?>(null) }
    var deleteItem by remember { mutableStateOf<FileItem?>(null) }
    var showNewFolder by remember { mutableStateOf(false) }
    var showNewFile by remember { mutableStateOf(false) }
    var inputName by remember { mutableStateOf("") }

    val viewMode = AppPrefs.fileViewMode
    val isMediaGrid = category == Category.Images || category == Category.Movies || (!compact && viewMode == FileViewMode.Grid)
    val isCompactRow = compact || viewMode == FileViewMode.Compact
    val gridCols = if (compact) 2 else 3
    val currentPaneKey = "${pane.path}|${category?.name.orEmpty()}"
    val layoutTag = if (isMediaGrid) "G$gridCols" else "L"
    val visualLayoutTag = if (isMediaGrid) "G$gridCols" else if (isCompactRow) "C" else "L"
    val scrollKey = "$currentPaneKey|$layoutTag"
    val isCurrentFolderReady = data.loadedKey == currentPaneKey
    var lastRestoredKey by remember { mutableStateOf("") }
    var lastSortKey by remember { mutableStateOf("${sortMode.name}|$descending") }

    // Post-load zero-ghosting iOS spatial spring push/pop for folders & layout morphing
    val contentReveal = remember { Animatable(1f) }
    var lastRevealedPane by remember { mutableStateOf(currentPaneKey) }
    var lastVisualLayout by remember { mutableStateOf(visualLayoutTag) }
    var revealDir by remember { mutableFloatStateOf(0f) }
    val folderPushPx = with(LocalDensity.current) { 40.dp.toPx() }
    val folderPopPx = with(LocalDensity.current) { 32.dp.toPx() }
    val layoutLiftPx = with(LocalDensity.current) { 12.dp.toPx() }
    val pendingReveal = isCurrentFolderReady &&
        (currentPaneKey != lastRevealedPane || visualLayoutTag != lastVisualLayout)
    val pendingDir = remember(currentPaneKey, lastRevealedPane, visualLayoutTag, lastVisualLayout) {
        if (currentPaneKey == lastRevealedPane) {
            0f
        } else {
            val prevPath = lastRevealedPane.substringBefore('|')
            when {
                pane.path.length > prevPath.length -> 1f
                pane.path.length < prevPath.length -> -1f
                else -> 0f
            }
        }
    }

    LaunchedEffect(currentPaneKey, isCurrentFolderReady, visualLayoutTag) {
        if (!isCurrentFolderReady) return@LaunchedEffect
        val paneChanged = currentPaneKey != lastRevealedPane
        val layoutChanged = visualLayoutTag != lastVisualLayout
        if (!paneChanged && !layoutChanged) return@LaunchedEffect
        val prevPath = lastRevealedPane.substringBefore('|')
        revealDir = when {
            !paneChanged -> 0f
            pane.path.length > prevPath.length -> 1f
            pane.path.length < prevPath.length -> -1f
            else -> 0f
        }
        lastRevealedPane = currentPaneKey
        lastVisualLayout = visualLayoutTag
        if (MotionPrefs.enabled) {
            contentReveal.snapTo(0f)
            contentReveal.animateTo(
                targetValue = 1f,
                animationSpec = if (layoutChanged && !paneChanged) {
                    CronosMotion.iosSpatialSpring()
                } else {
                    CronosMotion.iosNavSpring()
                },
            )
        } else {
            contentReveal.snapTo(1f)
        }
    }

    // Continuously save exact scroll position of the active folder once loaded
    LaunchedEffect(scrollKey, isCurrentFolderReady) {
        if (!isCurrentFolderReady) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { pos ->
                if (lastRestoredKey == scrollKey && data.loadedKey == currentPaneKey) {
                    if (pane.scrollPositions.size > 128 && scrollKey !in pane.scrollPositions) pane.scrollPositions.clear()
                    pane.scrollPositions[scrollKey] = pos
                }
            }
    }

    // Reset current folder scroll only when the user changes Sort mode / direction
    LaunchedEffect(sortMode, descending) {
        val nextSortKey = "${sortMode.name}|$descending"
        if (nextSortKey != lastSortKey) {
            lastSortKey = nextSortKey
            pane.scrollPositions.remove(scrollKey)
            listState.scrollToItem(0, 0)
        }
    }

    // Restore exact saved scroll position (or true Grid/List row index) once the folder has finished loading
    LaunchedEffect(scrollKey, isCurrentFolderReady, data.entries.size) {
        if (!isCurrentFolderReady) return@LaunchedEffect
        if (lastRestoredKey == scrollKey) return@LaunchedEffect
        val saved = pane.scrollPositions[scrollKey]
        val rowTotal = if (isMediaGrid) {
            ((data.entries.size + gridCols - 1) / gridCols) + (if (hasUp && category == null) 1 else 0)
        } else {
            data.entries.size + (if (hasUp && category == null) 1 else 0)
        }
        val maxRow = (rowTotal - 1).coerceAtLeast(0)
        if (saved != null) {
            listState.scrollToItem(saved.first.coerceIn(0, maxRow), saved.second.coerceAtLeast(0))
        } else {
            val exited = pane.lastExitedPath
            val exitedIdx = if (exited != null) data.entries.indexOfFirst { it.path == exited } else -1
            if (exitedIdx >= 0) {
                val dataRowIdx = if (isMediaGrid) exitedIdx / gridCols else exitedIdx
                val targetRow = (dataRowIdx + (if (hasUp && category == null) 1 else 0)).coerceIn(0, maxRow)
                listState.scrollToItem((targetRow - 1).coerceAtLeast(0), 0)
            } else {
                listState.scrollToItem(0, 0)
            }
        }
        lastRestoredKey = scrollKey
    }

    // Clear return highlight pulse cleanly without affecting scroll state
    LaunchedEffect(pane.lastExitedPath, pane.lastExitedSeq, isCurrentFolderReady) {
        val exited = pane.lastExitedPath ?: return@LaunchedEffect
        if (!isCurrentFolderReady) return@LaunchedEffect
        delay(1_150L)
        if (pane.lastExitedPath == exited) {
            pane.lastExitedPath = null
        }
    }

    Column(
        modifier = modifier
            .then(
                if (compact) {
                    Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .border(
                            width = if (highlighted) 1.dp else 0.7.dp,
                            color = if (highlighted) CronosCyan.copy(alpha = 0.55f) else glassHairlineColor(0.09f),
                            shape = RoundedCornerShape(18.dp),
                        )
                        .bounceClick(pressedScale = 0.985f) { onActivate() }
                        .padding(6.dp)
                } else {
                    Modifier
                },
            ),
    ) {
        if (compact) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (highlighted) CronosCyan else glassHairlineColor(0.22f)),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = category?.label ?: pathTitle(context, pane.path),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (highlighted) TextPrimary else TextSecondary,
                    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "${data.entries.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (highlighted) CronosCyan else TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(4.dp))
        } else if (category != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (data.loading) "Scanning ${category.label.lowercase()}…" else "${category.label} · ${pluralFiles(data.entries.size)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = CronosCyan,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(4.dp))
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            val error = data.error
            when {
                error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ShizukuErrorPanel(path = pane.path, error = error, onRefresh = { FolderSizeCache.clear(); onChanged() })
                }
                !isCurrentFolderReady || (data.loading && data.entries.isEmpty()) -> {
                    var showDelayedSpinner by remember(currentPaneKey) { mutableStateOf(false) }
                    LaunchedEffect(currentPaneKey) {
                        delay(110L)
                        showDelayedSpinner = true
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (showDelayedSpinner) {
                            CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp)
                        }
                    }
                }
                category != null && data.entries.isEmpty() -> Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                    Text(category.emptyText, style = MaterialTheme.typography.bodySmall, color = TextSecondary, textAlign = TextAlign.Center)
                }
                else -> {
                    val uniqueEntries = remember(data.entries) { data.entries.distinctBy { it.path } }
                    val totalRows = uniqueEntries.size + (if (hasUp && category == null) 1 else 0)
                    var pullRefreshing by remember(pane.path, category) { mutableStateOf(false) }
                    @OptIn(ExperimentalMaterial3Api::class)
                    val pullState = rememberPullToRefreshState()
                    LaunchedEffect(pullRefreshing) {
                        if (pullRefreshing) {
                            delay(150L)
                            withTimeoutOrNull(4_000L) {
                                snapshotFlow { data.loading }.first { !it }
                            }
                            pullRefreshing = false
                        }
                    }
                    @OptIn(ExperimentalMaterial3Api::class)
                    PullToRefreshBox(
                        isRefreshing = pullRefreshing,
                        state = pullState,
                        onRefresh = {
                            if (!pullRefreshing) {
                                pullRefreshing = true
                                FolderSizeCache.clear()
                                onChanged()
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                    val isNarrowPane = LocalConfiguration.current.screenWidthDp < 600
                    val selectedSet by remember(sel) { derivedStateOf { sel.selected.toHashSet() } }
                    val highlightSet by remember { derivedStateOf { RecentHighlightStore.paths.toHashSet() } }
                    val gridRows = remember(uniqueEntries, isMediaGrid, gridCols) {
                        if (isMediaGrid) uniqueEntries.chunked(gridCols) else emptyList()
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val usePending = pendingReveal && MotionPrefs.enabled
                                val t = if (usePending) 0f else contentReveal.value
                                val dir = if (usePending) pendingDir else revealDir
                                if (t < 0.999f) {
                                    alpha = (0.35f + 0.95f * t).coerceIn(0f, 1f)
                                    if (dir != 0f) {
                                        val dist = if (dir > 0f) folderPushPx else folderPopPx
                                        translationX = (1f - t) * dist * dir
                                        val depthScale = 0.972f + 0.028f * t
                                        scaleX = depthScale
                                        scaleY = depthScale
                                    } else {
                                        translationY = (1f - t) * layoutLiftPx
                                        val morphScale = 0.955f + 0.045f * t
                                        scaleX = morphScale
                                        scaleY = morphScale
                                    }
                                }
                            },
                        contentPadding = PaddingValues(top = 4.dp, bottom = if (isNarrowPane) 112.dp else 88.dp),
                    ) {
                        if (hasUp && category == null) {
                            item(key = "..up..", contentType = "up") {
                                UpRow(compact = compact) {
                                    if (compact) onActivate()
                                    onUp()
                                }
                            }
                        }
                        if (data.entries.isEmpty() && category == null) {
                            item(key = "..empty..", contentType = "empty") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 48.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(GlassWhite.copy(alpha = 0.05f))
                                            .border(0.8.dp, glassHairlineColor(0.09f), RoundedCornerShape(16.dp)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.FolderOpen,
                                            contentDescription = null,
                                            tint = TextSecondary,
                                            modifier = Modifier.size(26.dp),
                                        )
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    Text(
                                        text = "This folder is empty",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = "Tap + to create a file or folder, or paste items here.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                        if (isMediaGrid) {
                            val cols = gridCols
                            itemsIndexed(
                                items = gridRows,
                                key = { _, row -> "grid:${row.first().path}" },
                                contentType = { _, _ -> "mediaRow" },
                            ) { _, row ->
                                Row(
                                    modifier = Modifier
                                        .animateItem(
                                            fadeInSpec = null,
                                            placementSpec = if (MotionPrefs.enabled) CronosMotion.iosPlacementSpring() else null,
                                            fadeOutSpec = null,
                                        )
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    for (item in row) {
                                        val isChecked = item.path in selectedSet
                                        val isVideo = category == Category.Movies
                                        val visualPreview = hasVisualThumbPreview(item)
                                        val iconPreview = hasIconThumbPreview(item)
                                        val extLabel = remember(item.name, item.directory) {
                                            if (item.directory) "" else item.name.substringAfterLast('.', "").uppercase().take(4)
                                        }
                                        val subCaption = remember(item.size, item.directory, data.measuringSizes) {
                                            when {
                                                item.directory && item.size > 0L -> formatBytes(item.size)
                                                item.directory && data.measuringSizes -> "…"
                                                item.directory -> "Folder"
                                                else -> formatBytes(item.size)
                                            }
                                        }
                                        val targetCardBg = when {
                                            isChecked -> CronosCyan.copy(alpha = 0.18f)
                                            IsLightTheme -> Color.White.copy(alpha = 0.72f)
                                            else -> GlassWhite.copy(alpha = 0.045f)
                                        }
                                        val targetCardRim = if (isChecked) CronosCyan else glassHairlineColor(0.08f)
                                        val latestGridChecked by rememberUpdatedState(isChecked)
                                        var keepGridAnim by remember(item.path) { mutableStateOf(isChecked) }
                                        if (isChecked && !keepGridAnim) keepGridAnim = true
                                        val cardBg = if (sel.selecting || keepGridAnim) {
                                            animateColorAsState(
                                                targetValue = targetCardBg,
                                                animationSpec = CronosMotion.fastTween(),
                                                finishedListener = {
                                                    if (!sel.selecting && !latestGridChecked) keepGridAnim = false
                                                },
                                                label = "gridCardBg",
                                            ).value
                                        } else {
                                            targetCardBg
                                        }
                                        val cardRim = if (sel.selecting || keepGridAnim) {
                                            animateColorAsState(
                                                targetValue = targetCardRim,
                                                animationSpec = CronosMotion.fastTween(),
                                                label = "gridCardRim",
                                            ).value
                                        } else {
                                            targetCardRim
                                        }
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(cardBg)
                                                .border(
                                                    width = if (isChecked) 1.5.dp else 0.7.dp,
                                                    color = cardRim,
                                                    shape = RoundedCornerShape(18.dp),
                                                )
                                                .tactileCombinedClick(
                                                    pressedScale = 0.97f,
                                                    onClick = {
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        RecentHighlightStore.clear(item.path)
                                                        if (compact) onActivate()
                                                        when {
                                                            sel.selecting -> {
                                                                toggleSelect(sel, item.path)
                                                                if (sel.selected.isEmpty()) {
                                                                    sel.selecting = false
                                                                    sel.sourcePaneIndex = null
                                                                } else {
                                                                    sel.sourcePaneIndex = paneIndex
                                                                }
                                                            }
                                                            item.directory -> {
                                                                pane.scrollPositions[scrollKey] = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
                                                                onNavigate(item.path)
                                                            }
                                                            else -> onOpenFile(item)
                                                        }
                                                    },
                                                    onLongClick = {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        if (compact) onActivate()
                                                        actionItem = item
                                                    },
                                                )
                                                .padding(horizontal = 8.dp, vertical = 9.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(if (compact) 74.dp else 86.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (visualPreview) {
                                                    FileThumb(
                                                        item = item,
                                                        size = if (compact) 74.dp else 86.dp,
                                                        fillContainer = true,
                                                    )
                                                } else {
                                                    FileThumb(
                                                        item = item,
                                                        size = when {
                                                            iconPreview -> if (compact) 48.dp else 54.dp
                                                            item.directory -> if (compact) 46.dp else 52.dp
                                                            else -> if (compact) 44.dp else 48.dp
                                                        },
                                                    )
                                                }
                                                if (extLabel.isNotEmpty() && (visualPreview || isVideo)) {
                                                    Box(
                                                        modifier = Modifier
                                                            .align(Alignment.BottomEnd)
                                                            .padding(4.dp)
                                                            .clip(RoundedCornerShape(6.dp))
                                                            .background(Color.Black.copy(alpha = 0.72f))
                                                            .padding(horizontal = 5.dp, vertical = 1.5.dp),
                                                    ) {
                                                        Text(
                                                            text = extLabel,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = Color.White,
                                                            fontSize = 9.sp,
                                                            fontWeight = FontWeight.Bold,
                                                        )
                                                    }
                                                }
                                                androidx.compose.animation.AnimatedVisibility(
                                                    visible = sel.selecting,
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .padding(3.dp),
                                                    enter = fadeIn(CronosMotion.fastTween()) + scaleIn(initialScale = 0.7f, animationSpec = CronosMotion.snappySpring()),
                                                    exit = fadeOut(CronosMotion.fastTween()) + scaleOut(targetScale = 0.7f, animationSpec = CronosMotion.fastTween()),
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(22.dp)
                                                            .clip(CircleShape)
                                                            .background(Color.Black.copy(alpha = if (isChecked) 0.62f else 0.42f)),
                                                        contentAlignment = Alignment.Center,
                                                    ) {
                                                        Icon(
                                                            imageVector = if (isChecked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                                            contentDescription = if (isChecked) "Selected" else "Not selected",
                                                            tint = if (isChecked) CronosCyan else Color.White.copy(alpha = 0.85f),
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            Spacer(Modifier.height(7.dp))
                                            Text(
                                                text = item.name,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = TextPrimary,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 2,
                                                minLines = 2,
                                                textAlign = TextAlign.Center,
                                                overflow = TextOverflow.Ellipsis,
                                                lineHeight = 15.sp,
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                text = subCaption,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = TextSecondary.copy(alpha = 0.78f),
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    repeat(cols - row.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        } else itemsIndexed(
                            items = uniqueEntries,
                            key = { _, item -> item.path },
                            contentType = { _, item -> if (item.directory) "dir" else "file" },
                        ) { index, item ->
                            val inlineCompactSize = !compact && isCompactRow && category == null
                            val rowSubtitle = remember(item.path, item.size, item.modified, item.directory, compact, inlineCompactSize, category, data.measuringSizes) {
                                when {
                                    category != null -> "${formatBytes(item.size)} · ${item.path.substringBeforeLast('/', "")}"
                                    inlineCompactSize -> ""
                                    compact -> when {
                                        !item.directory -> formatBytes(item.size)
                                        item.size > 0L -> formatBytes(item.size)
                                        data.measuringSizes -> "…"
                                        else -> "Folder"
                                    }
                                    item.directory && item.size > 0L -> "Folder · ${formatBytes(item.size)}"
                                    item.directory && data.measuringSizes -> "Folder · …"
                                    item.directory -> "Folder"
                                    else -> "${formatBytes(item.size)} · ${formatTime(item.modified)}"
                                }
                            }
                            val compactTrailingSize = remember(item.size, item.directory, inlineCompactSize, data.measuringSizes) {
                                when {
                                    !inlineCompactSize -> ""
                                    !item.directory -> formatBytes(item.size)
                                    item.size > 0L -> formatBytes(item.size)
                                    data.measuringSizes -> "…"
                                    else -> "Folder"
                                }
                            }
                            EntryRow(
                                item = item,
                                selecting = sel.selecting,
                                modifier = Modifier.animateItem(
                                    fadeInSpec = null,
                                    placementSpec = if (MotionPrefs.enabled) CronosMotion.iosPlacementSpring() else null,
                                    fadeOutSpec = null,
                                ),
                                checked = item.path in selectedSet,
                                isNew = item.path in highlightSet,
                                returnHighlightSeq = if (item.path == pane.lastExitedPath) pane.lastExitedSeq else 0,
                                compact = isCompactRow,
                                subtitle = rowSubtitle,
                                trailingSize = compactTrailingSize,
                                divider = index < uniqueEntries.lastIndex,
                                onTap = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    RecentHighlightStore.clear(item.path)
                                    if (compact) onActivate()
                                    when {
                                        sel.selecting -> {
                                            toggleSelect(sel, item.path)
                                            if (sel.selected.isEmpty()) {
                                                sel.selecting = false
                                                sel.sourcePaneIndex = null
                                            } else {
                                                sel.sourcePaneIndex = paneIndex
                                            }
                                        }
                                        item.directory -> {
                                            pane.scrollPositions[scrollKey] = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
                                            onNavigate(item.path)
                                        }
                                        else -> onOpenFile(item)
                                    }
                                },
                                onIconTap = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    RecentHighlightStore.clear(item.path)
                                    if (compact) onActivate()
                                    if (!sel.selecting) {
                                        sel.selecting = true
                                    }
                                    toggleSelect(sel, item.path)
                                    if (sel.selected.isEmpty()) {
                                        sel.selecting = false
                                        sel.sourcePaneIndex = null
                                    } else {
                                        sel.sourcePaneIndex = paneIndex
                                    }
                                },
                                onMore = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (compact) onActivate()
                                    actionItem = item
                                },
                            )
                        }
                    }
                    val scrollbarRows = if (isMediaGrid) {
                        gridRows.size + (if (hasUp && category == null) 1 else 0)
                    } else {
                        totalRows
                    }
                    FastScrollbar(
                        listState = listState,
                        totalItems = scrollbarRows,
                        modifier = Modifier.align(Alignment.CenterEnd),
                    )
                    }
                }
            }
        }
    }

    actionItem?.let { item ->
        val isBundle = !item.directory && XapkInstaller.isSplitBundle(item.name)
        val isArch = !item.directory && !isBundle && isArchive(item.name)
        val canZip = !SafStorage.isSaf(item.path) && !needsPrivilegedStage(item.path)
        val sniffedArchiveFmt by produceState<String?>(initialValue = null, item.path) {
            value = when {
                item.directory || isBundle || isArch || isDedicatedZipContainer(item.name) -> null
                SafStorage.isSaf(item.path) -> withContext(Dispatchers.IO) { detectArchiveSignature(context, Uri.parse(item.path)) }
                needsPrivilegedStage(item.path) -> withContext(Dispatchers.IO) {
                    PrivilegedFileAccess.read(item.path, 512).getOrNull()?.let { detectArchiveHeaderBytes(it, it.size, item.size) }
                }
                else -> withContext(Dispatchers.IO) {
                    detectArchiveSignature(
                        File(item.path),
                        allowSfx = isPotentialMisnamedArchive(item.name) || item.name.endsWith(".exe", ignoreCase = true),
                    )
                }
            }
        }
        CronosBottomSheet(onDismissRequest = { actionItem = null }, glow = CronosCyan) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (item.directory) "Folder" else formatBytes(item.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(12.dp))
                Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (!item.directory && !SafStorage.isSaf(item.path) && RarPackingRepair.isInterruptedRarPacking(item.name)) {
                        ActionSheetRow(Icons.Rounded.Archive, "Repair & Open RAR", Warning) {
                            actionItem = null
                            onOpenFile(item)
                        }
                    }
                    if (isBundle && !SafStorage.isSaf(item.path)) {
                        ActionSheetRow(Icons.Rounded.Apps, "Install app bundle (XAPK / APKS)", Success) {
                            actionItem = null
                            onInstallBundle(item)
                        }
                    }
                    if (!item.directory && isApkFile(item.name) && !SafStorage.isSaf(item.path) && !needsPrivilegedStage(item.path)) {
                        ActionSheetRow(Icons.Rounded.Android, "Edit APK", CronosCyan) {
                            actionItem = null
                            onInspectApk(item)
                        }
                    }
                    if (isArch || sniffedArchiveFmt != null) {
                        val extractLabel = sniffedArchiveFmt?.let { "Extract / Open as archive ($it)" } ?: "Extract archive"
                        ActionSheetRow(Icons.Rounded.Archive, extractLabel, CronosCyan) {
                            actionItem = null
                            onExtractArchive(item)
                        }
                    }
                    if (!item.directory && !isKnownBinary(item.name)) {
                        ActionSheetRow(
                            Icons.Rounded.Edit,
                            if (isTextEditable(item.name)) "Edit / View Text" else "Open as Text / Config",
                            CronosCyan,
                        ) {
                            actionItem = null
                            onEditText(item)
                        }
                        ActionSheetRow(
                            Icons.Rounded.CompareArrows,
                            if (stagedDiffName != null && stagedDiffName != item.name) "Compare with $stagedDiffName" else "Compare (Diff)…",
                            CronosBlue,
                        ) {
                            actionItem = null
                            onCompareItem(item)
                        }
                    }
                    if (!item.directory) {
                        ActionSheetRow(Icons.Rounded.OpenInNew, "Open as…", CronosCyan) {
                            actionItem = null
                            onOpenAs(item)
                        }
                        ActionSheetRow(Icons.Rounded.Share, "Share", CronosCyan) {
                            actionItem = null
                            onShare(item)
                        }
                    }
                    if (canZip) {
                        ActionSheetRow(Icons.Rounded.Archive, "Compress / Create archive", CronosBlue) {
                            actionItem = null
                            onCompress(item)
                        }
                    }
                    ActionSheetRow(Icons.Rounded.SelectAll, "Select") {
                        sel.selecting = true
                        if (item.path !in sel.selected) sel.selected.add(item.path)
                        sel.sourcePaneIndex = paneIndex
                        actionItem = null
                    }
                    ActionSheetRow(Icons.Rounded.ContentCopy, "Copy") {
                        onClipboard(listOf(item.path), false)
                        actionItem = null
                    }
                    ActionSheetRow(Icons.Rounded.DriveFileMove, "Move") {
                        onClipboard(listOf(item.path), true)
                        actionItem = null
                    }
                    if (category == null) {
                        ActionSheetRow(Icons.Rounded.Edit, "Rename") {
                            inputName = item.name
                            renameItem = item
                            actionItem = null
                        }
                    }
                    ActionSheetRow(Icons.Rounded.Info, "Properties") {
                        infoItem = item
                        actionItem = null
                    }
                    ActionSheetRow(Icons.Rounded.DeleteOutline, "Delete", Danger) {
                        deleteItem = item
                        actionItem = null
                    }
                }
        }
    }

    infoItem?.let { InfoDialog(item = it, onCopied = { onMessage(it) }, onChanged = { FolderSizeCache.invalidateAffected(subtreePaths = listOf(it.path)); onChanged() }, onDismiss = { infoItem = null }) }

    if (showNewFile) {
        NewFileDialog(pane.path, { FolderSizeCache.invalidateAffected(subtreePaths = emptyList(), parentDirs = listOf(pane.path)); onMessage(it); onChanged() }) { showNewFile = false }
    }

    if (showNewFolder) {
        CronosBottomSheet(onDismissRequest = { showNewFolder = false }, glow = CronosCyan) {
                Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text("New folder", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(inputName, { inputName = it }, Modifier.fillMaxWidth(), placeholder = { Text("Folder name", color = TextSecondary) }, singleLine = true)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Cancel", Modifier.weight(1f)) { showNewFolder = false }
                    PrimaryButton("Create", Modifier.weight(1f), enabled = inputName.isNotBlank()) {
                        val name = inputName.trim()
                        val here = pane.path
                        showNewFolder = false
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                if (SafStorage.isSaf(here)) SafTree.createFolder(context, Uri.parse(here), name).map { name }
                                else FileOperations.createFolder(File(here), name).map { it.name }
                            }
                            result.onSuccess {
                                if (!SafStorage.isSaf(here)) RecentHighlightStore.mark(File(here, it).absolutePath)
                                onMessage("Created $it.")
                            }.onFailure { onMessage(it.message ?: "Could not create folder.") }
                            FolderSizeCache.invalidateAffected(subtreePaths = emptyList(), parentDirs = listOf(here))
                            onChanged()
                        }
                    }
                }
        }
    }

    renameItem?.let { target ->
        CronosBottomSheet(onDismissRequest = { renameItem = null }, glow = CronosCyan) {
                Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text("Rename", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(inputName, { inputName = it }, Modifier.fillMaxWidth(), placeholder = { Text("New name", color = TextSecondary) }, singleLine = true)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Cancel", Modifier.weight(1f)) { renameItem = null }
                    PrimaryButton("Rename", Modifier.weight(1f), enabled = inputName.isNotBlank()) {
                        val name = inputName.trim()
                        val targetPath = target.path
                        renameItem = null
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                if (SafStorage.isSaf(targetPath)) SafTree.rename(context, Uri.parse(targetPath), name).map { name }
                                else FileOperations.rename(File(targetPath), name).map { it.name }
                            }
                            val renamedPaths = ArrayList<String>(2).apply {
                                add(targetPath)
                                if (!SafStorage.isSaf(targetPath)) {
                                    File(targetPath).parent?.let { parentDir ->
                                        add(File(parentDir, name).absolutePath)
                                    }
                                }
                            }
                            result.onSuccess {
                                if (!SafStorage.isSaf(targetPath)) {
                                    File(targetPath).parent?.let { parentDir ->
                                        RecentHighlightStore.mark(File(parentDir, it).absolutePath)
                                    }
                                }
                                onMessage("Renamed to $it.")
                            }.onFailure { onMessage(it.message ?: "Could not rename.") }
                            FolderSizeCache.invalidateAffected(subtreePaths = renamedPaths)
                            onChanged()
                        }
                    }
                }
        }
    }

    deleteItem?.let { target ->
        CronosBottomSheet(onDismissRequest = { deleteItem = null }, glow = Danger) {
                Text("Delete?", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (target.directory) "This folder and everything inside it will be deleted permanently." else "This file will be deleted permanently.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecondaryButton("Cancel", Modifier.weight(1f)) { deleteItem = null }
                    PrimaryButton("Delete", Modifier.weight(1f)) {
                        val path = target.path
                        deleteItem = null
                        onDelete(listOf(path))
                    }
                }
        }
    }
}

@Composable
private fun ActionSheetRow(
    icon: ImageVector,
    label: String,
    tint: Color = TextPrimary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .bounceClick(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = if (tint == Danger) Danger else TextPrimary, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SearchPanel(
    query: String,
    results: List<FileItem>,
    searching: Boolean,
    suggestions: List<String>,
    onPickPath: (String) -> Unit,
    onPickItem: (FileItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val typed = query.trim()
    Column(modifier = modifier.glassSurface(18.dp).padding(10.dp)) {
        if (typed.startsWith("/")) {
            Text("Jump to folder", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Spacer(Modifier.height(6.dp))
            val exact by produceState<File?>(initialValue = null, typed) {
                value = withContext(Dispatchers.IO) {
                    val elevated = PrivilegedFileAccess.canUseElevatedAccess()
                    File(typed).takeIf { (it.isDirectory && insideRoot(it.absolutePath)) || elevated }
                }
            }
            val exactDir = exact
            if (exactDir != null) {
                val label = exactDir.name.ifBlank { "/" }
                SearchRow(Icons.Rounded.FolderOpen, "Go to $label", exactDir.absolutePath) { onPickPath(exactDir.absolutePath) }
            }
            suggestions.forEach { path -> SearchRow(Icons.Rounded.Folder, File(path).name, path) { onPickPath(path) } }
            if (exactDir == null && suggestions.isEmpty()) Text("No folder matches this path yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        } else {
            Text(
                text = when {
                    searching && results.isEmpty() -> "Searching internal, external & app storage…"
                    searching -> "${pluralMatches(results.size)} so far…"
                    results.isEmpty() -> "No matches for \"$typed\""
                    else -> pluralMatches(results.size)
                },
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(6.dp))
            val uniqueResults = remember(results) { results.distinctBy { it.path } }
            LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(bottom = 88.dp)) {
                itemsIndexed(uniqueResults, key = { _, item -> item.path }, contentType = { _, item -> if (item.directory) "dir" else "file" }) { _, item ->
                    val location = remember(item.path) { FileScan.searchSubtitle(context, item) }
                    Row(
                        modifier = Modifier
                            .animateItem(
                                fadeInSpec = null,
                                placementSpec = if (MotionPrefs.enabled) CronosMotion.iosPlacementSpring() else null,
                                fadeOutSpec = null,
                            )
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .bounceClick(pressedScale = 0.98f) { onPickItem(item) }
                            .padding(horizontal = 6.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FileThumb(item = item, size = 32.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(location, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bounceClick(pressedScale = 0.98f, onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = CronosCyan, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun FilesChipStrip(chips: List<FilesChipSpec>) {
    val haptics = LocalHapticFeedback.current
    val selectedIdx = chips.indexOfFirst { it.selected }.coerceAtLeast(0)
    val activeAccent by animateColorAsState(
        targetValue = chips.getOrNull(selectedIdx)?.accent ?: CronosCyan,
        animationSpec = tween(220),
        label = "storageActiveAccent",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(16.dp)
            .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(16.dp))
            .padding(4.dp),
    ) {
        if (chips.size <= 3 && chips.isNotEmpty()) {
            val slideFraction by animateFloatAsState(
                targetValue = selectedIdx.toFloat(),
                animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.74f, stiffness = 420f) else tween(0),
                label = "storageSlideIdx",
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val count = chips.size
                val gap = 4.dp
                val segWidth = (maxWidth - gap * (count - 1)) / count
                val density = LocalDensity.current
                val stepPx = with(density) { (segWidth + gap).toPx() }

                // GPU-translated glowing spring capsule behind the active tab
                Box(
                    modifier = Modifier
                        .matchParentSize(),
                ) {
                    Box(
                        modifier = Modifier
                            .width(segWidth)
                            .fillMaxHeight()
                            .graphicsLayer { translationX = slideFraction * stepPx }
                            .clip(RoundedCornerShape(12.dp))
                            .background(activeAccent.copy(alpha = 0.18f))
                            .border(0.9.dp, activeAccent.copy(alpha = 0.48f), RoundedCornerShape(12.dp)),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    chips.forEach { chip ->
                        StorageSwitcherSegment(
                            chip = chip,
                            showOwnPill = false,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (!chip.selected) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                chip.onClick()
                            },
                        )
                    }
                }
            }
        } else {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(chips, key = { index, chip -> "${index}_${chip.text}" }) { _, chip ->
                    StorageSwitcherSegment(
                        chip = chip,
                        showOwnPill = true,
                        onClick = {
                            if (!chip.selected) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            chip.onClick()
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StorageSwitcherSegment(
    chip: FilesChipSpec,
    showOwnPill: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val segHaptics = LocalHapticFeedback.current
    val bg by animateColorAsState(
        targetValue = if (showOwnPill && chip.selected) chip.accent.copy(alpha = 0.18f) else Color.Transparent,
        animationSpec = tween(170),
        label = "storageSegBg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (showOwnPill && chip.selected) chip.accent.copy(alpha = 0.45f) else Color.Transparent,
        animationSpec = tween(170),
        label = "storageSegBorder",
    )
    val contentColor by animateColorAsState(
        targetValue = if (chip.selected) TextPrimary else TextSecondary,
        animationSpec = tween(170),
        label = "storageSegText",
    )
    val iconTint by animateColorAsState(
        targetValue = if (chip.selected) chip.accent else TextSecondary,
        animationSpec = tween(170),
        label = "storageSegIcon",
    )
    val iconScale by animateFloatAsState(
        targetValue = if (chip.selected) 1.10f else 0.96f,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosMicroSpring() else tween(0),
        label = "storageSegScale",
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(0.9.dp, borderColor, RoundedCornerShape(12.dp))
            .then(
                if (chip.onLongClick != null) {
                    Modifier.tactileCombinedClick(
                        pressedScale = 0.94f,
                        onClick = onClick,
                        onLongClick = {
                            segHaptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            chip.onLongClick.invoke()
                        },
                    )
                } else {
                    Modifier.bounceClick(pressedScale = 0.94f, onClick = onClick)
                },
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = chip.icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier
                .size(15.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                },
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = chip.text,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            fontWeight = if (chip.selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SearchBar(
    query: String,
    onQuery: (String) -> Unit,
    onClear: () -> Unit,
    focusRequester: FocusRequester,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(50))
            .background(GlassWhite.copy(alpha = 0.06f))
            .border(1.dp, glassHairlineColor(0.14f), RoundedCornerShape(50))
            .padding(start = 13.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = CronosCyan, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.weight(1f).focusRequester(focusRequester),
            singleLine = true,
            maxLines = 1,
            cursorBrush = SolidColor(CronosCyan),
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, color = TextPrimary),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("Search all storages or type / for path…", color = TextSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
        )
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .bounceClick(pressedScale = 0.85f, onClick = onClear),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Close, "Close search", tint = TextSecondary, modifier = Modifier.size(16.dp))
        }
    }
}

private data class PathCrumb(val label: String, val path: String)

private fun buildBreadcrumbs(
    context: Context,
    path: String,
    root: String,
    removableVolumes: List<ExternalVolumeInfo>,
    mountLabels: Map<Uri, String>,
): List<PathCrumb> {
    if (SafStorage.isSaf(path)) {
        val uri = Uri.parse(path)
        val tree = treeUriOf(uri) ?: return emptyList()
        val rootLabel = mountLabels[tree] ?: mountLabelOf(context, tree)
        return SafTree.buildBreadcrumbs(uri, rootLabel).map { (segLabel, segUri) ->
            PathCrumb(segLabel, segUri.toString())
        }
    }
    val crumbs = ArrayList<PathCrumb>()
    val matchedVol = removableVolumes.firstOrNull { vol ->
        path == vol.path || path.startsWith("${vol.path}/")
    }
    if (path == root || path.startsWith("$root/")) {
        crumbs.add(PathCrumb("Internal", root))
        val rel = path.removePrefix(root).trim('/')
        if (rel.isNotEmpty()) {
            var acc = root
            for (seg in rel.split('/')) {
                if (seg.isEmpty()) continue
                acc = "$acc/$seg"
                crumbs.add(PathCrumb(seg, acc))
            }
        }
    } else if (matchedVol != null) {
        crumbs.add(PathCrumb(matchedVol.label, matchedVol.path))
        val rel = path.removePrefix(matchedVol.path).trim('/')
        if (rel.isNotEmpty()) {
            var acc = matchedVol.path
            for (seg in rel.split('/')) {
                if (seg.isEmpty()) continue
                acc = "$acc/$seg"
                crumbs.add(PathCrumb(seg, acc))
            }
        }
    } else if (path.startsWith("/")) {
        crumbs.add(PathCrumb("/", "/"))
        val rel = path.trim('/')
        if (rel.isNotEmpty()) {
            var acc = ""
            for (seg in rel.split('/')) {
                if (seg.isEmpty()) continue
                acc = "$acc/$seg"
                crumbs.add(PathCrumb(seg, acc))
            }
        }
    }
    return crumbs
}

@Composable
private fun BreadcrumbBar(
    path: String,
    root: String,
    categoryLabel: String?,
    fallbackTitle: String,
    canGoUp: Boolean,
    onUp: () -> Unit,
    onNavigate: (String) -> Unit,
    removableVolumes: List<ExternalVolumeInfo> = emptyList(),
    mountLabels: Map<Uri, String> = emptyMap(),
    showBookmark: Boolean = false,
    bookmarked: Boolean = false,
    onToggleBookmark: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val crumbs = remember(path, root, categoryLabel, removableVolumes, mountLabels) {
        if (categoryLabel != null) emptyList() else buildBreadcrumbs(context, path, root, removableVolumes, mountLabels)
    }
    val rowState = rememberLazyListState()
    LaunchedEffect(crumbs.size, path) {
        if (crumbs.isNotEmpty()) {
            if (MotionPrefs.enabled) rowState.animateScrollToItem(crumbs.lastIndex) else rowState.scrollToItem(crumbs.lastIndex)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(15.dp)
            .animateContentSize(spring(dampingRatio = 0.84f, stiffness = 460f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedVisibility(
            visible = canGoUp,
            enter = cronosHorizontalRevealEnter(),
            exit = cronosHorizontalRevealExit(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(CronosBlue.copy(alpha = 0.22f))
                        .bounceClick(pressedScale = 0.88f, onClick = onUp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Up one folder", tint = CronosCyan, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(7.dp))
            }
        }
        if (!canGoUp) {
            Icon(Icons.Rounded.FolderOpen, null, tint = CronosCyan, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
        }
        if (crumbs.isEmpty()) {
            val fallbackScroll = rememberScrollState()
            val fallbackText = categoryLabel ?: fallbackTitle
            LaunchedEffect(fallbackText) {
                fallbackScroll.scrollTo(fallbackScroll.maxValue)
            }
            Text(
                text = fallbackText,
                style = MaterialTheme.typography.labelMedium,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(fallbackScroll),
            )
        } else {
            LazyRow(
                state = rowState,
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(crumbs, key = { idx, crumb -> "${crumb.path}#$idx" }) { idx, crumb ->
                    val isLast = idx == crumbs.lastIndex
                    Row(
                        modifier = Modifier.animateItem(
                            fadeInSpec = null,
                            placementSpec = if (MotionPrefs.enabled) CronosMotion.iosPlacementSpring() else null,
                            fadeOutSpec = null,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = crumb.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isLast) TextPrimary else TextSecondary,
                            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .bounceClick(enabled = !isLast, pressedScale = 0.94f) { onNavigate(crumb.path) }
                                .padding(horizontal = 5.dp, vertical = 3.dp),
                        )
                        if (!isLast) {
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = TextSecondary.copy(alpha = 0.50f),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
        }
        if (showBookmark && onToggleBookmark != null) {
            val bcHaptics = LocalHapticFeedback.current
            Spacer(Modifier.width(4.dp))
            val bmBg by animateColorAsState(
                targetValue = if (bookmarked) Warning.copy(alpha = 0.18f) else Color.Transparent,
                animationSpec = CronosMotion.fastTween(),
                label = "bmBg",
            )
            val bmTint by animateColorAsState(
                targetValue = if (bookmarked) Warning else TextSecondary.copy(alpha = 0.72f),
                animationSpec = CronosMotion.fastTween(),
                label = "bmTint",
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(bmBg)
                    .bounceClick(pressedScale = 0.84f) {
                        bcHaptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleBookmark()
                    },
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = bookmarked,
                    transitionSpec = { cronosIconMorphTransform() },
                    label = "bmIconMorph",
                ) { activeBm ->
                    Icon(
                        imageVector = if (activeBm) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        contentDescription = if (activeBm) "Remove bookmark" else "Bookmark folder",
                        tint = bmTint,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

private fun Modifier.cronosReveal(delayMillis: Int = 0): Modifier =
    this.staggeredEntrance(index = (delayMillis / 20).coerceIn(0, 8), offsetDp = 12f)

@Composable
private fun TopBar(
    title: String,
    itemCount: Int?,
    split: Boolean,
    selecting: Boolean,
    searchOpen: Boolean,
    compact: Boolean = false,
    onToggleSelect: () -> Unit,
    onToggleSearch: () -> Unit,
    onToggleSplit: () -> Unit,
    onSort: () -> Unit,
    onMore: () -> Unit,
    inlineCenter: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val subText = when {
        split -> "Dual pane"
        itemCount != null -> pluralItems(itemCount)
        else -> null
    }
    Row(
        modifier = modifier.fillMaxWidth().padding(top = if (compact) 2.dp else 4.dp, start = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (inlineCenter != null) 10.dp else 2.dp),
    ) {
        if (compact) {
            Row(
                modifier = if (inlineCenter != null) Modifier else Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subText != null) {
                    Text(
                        text = subText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (split) CronosCyan else TextSecondary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (split) CronosCyan.copy(alpha = 0.14f) else GlassWhite.copy(alpha = 0.07f))
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }
        } else {
            Column(modifier = if (inlineCenter != null) Modifier else Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = title,
                    transitionSpec = { cronosCounterTransform(increment = true) },
                    label = "topBarTitle",
                ) { targetTitle ->
                    Text(
                        text = targetTitle,
                        style = MaterialTheme.typography.headlineSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (subText != null) {
                    Text(
                        text = subText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (split) CronosCyan else TextSecondary,
                        maxLines = 1,
                    )
                }
            }
        }
        if (inlineCenter != null) {
            Box(modifier = Modifier.weight(1f)) {
                inlineCenter()
            }
        }
        TopBarIconAction(
            icon = Icons.Rounded.Checklist,
            description = if (selecting) "Exit selection" else "Select items",
            active = selecting,
            onClick = onToggleSelect,
        )
        TopBarIconAction(
            icon = Icons.Rounded.Search,
            description = "Search",
            active = searchOpen,
            onClick = onToggleSearch,
        )
        TopBarIconAction(
            icon = if (split) Icons.Rounded.ViewAgenda else Icons.Rounded.ViewColumn,
            description = if (split) "Single pane" else "Dual pane",
            active = split,
            onClick = onToggleSplit,
        )
        TopBarIconAction(
            icon = Icons.Rounded.Sort,
            description = "Sort",
            active = false,
            onClick = onSort,
        )
        TopBarIconAction(
            icon = Icons.Rounded.MoreVert,
            description = "More options",
            active = false,
            onClick = onMore,
        )
    }
}

@Composable
private fun TopBarIconAction(
    icon: ImageVector,
    description: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val bgColor by animateColorAsState(
        targetValue = if (active) CronosCyan.copy(alpha = 0.16f) else Color.Transparent,
        animationSpec = CronosMotion.fastTween(),
        label = "topBarIconBg",
    )
    val iconTint by animateColorAsState(
        targetValue = if (active) CronosCyan else TextPrimary,
        animationSpec = CronosMotion.fastTween(),
        label = "topBarIconTint",
    )
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(bgColor)
            .bounceClick(pressedScale = 0.88f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = icon,
            transitionSpec = { cronosIconMorphTransform() },
            label = "topBarIconMorph",
        ) { targetIcon ->
            Icon(
                imageVector = targetIcon,
                contentDescription = description,
                tint = iconTint,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun BatchPill(batch: BatchState, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(50.dp)
            .bounceClick(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(if (batch.running) "Extracting ${batchDone(batch)} of ${batch.items.size}" else "Batch finished", style = MaterialTheme.typography.labelMedium, color = TextPrimary, modifier = Modifier.weight(1f))
        Text("View", style = MaterialTheme.typography.labelMedium, color = CronosCyan)
    }
}

@Composable
private fun PermissionCard(onAllow: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
        GlassCard(glow = CronosCyan) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(CronosCyan.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Shield, null, tint = CronosCyan, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text("Storage access is needed", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
            Spacer(Modifier.height(6.dp))
            Text("Cronos Manager needs access to read files and open archives.", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Spacer(Modifier.height(16.dp))
            PrimaryButton("Allow access", Modifier.fillMaxWidth(), icon = Icons.Rounded.Storage, onClick = onAllow)
        }
    }
}

@Composable
private fun TransferBar(p: TransferProgress, onCancel: () -> Unit) {
    val determinate = p.totalBytes > 0L || (p.totalItems > 0 && p.doneItems > 0)
    val fraction = when {
        p.totalBytes > 0L -> (p.doneBytes.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f)
        p.totalItems > 0 -> (p.doneItems.toFloat() / p.totalItems.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    Column(Modifier.fillMaxWidth().glassSurface(18.dp).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${p.title}… ${p.doneItems} of ${p.totalItems}", style = MaterialTheme.typography.titleSmall, color = TextPrimary, modifier = Modifier.weight(1f))
            Text(
                text = if (determinate) "${(fraction * 100).toInt()}%" else "Working…",
                style = MaterialTheme.typography.labelMedium,
                color = CronosCyan,
            )
        }
        Spacer(Modifier.height(6.dp))
        if (determinate) {
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = CronosCyan, trackColor = glassTrackColor(0.08f))
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = CronosCyan, trackColor = glassTrackColor(0.08f))
        }
        Spacer(Modifier.height(5.dp))
        val detail = when {
            p.totalBytes > 0L -> "${formatBytes(p.doneBytes)} of ${formatBytes(p.totalBytes)} · ${p.current}"
            p.doneBytes > 0L -> "${formatBytes(p.doneBytes)} · ${p.current}"
            else -> p.current
        }
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(8.dp))
        SecondaryButton("Cancel", Modifier.fillMaxWidth(), onClick = onCancel)
    }
}

@Composable
private fun PasteBar(
    paths: List<String>,
    cut: Boolean,
    destination: String,
    canPaste: Boolean,
    expanded: Boolean,
    onPaste: () -> Unit,
    onRemovePath: (String) -> Unit,
    onCancel: () -> Unit,
    onExpandedChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        onDispose { onExpandedChange(false) }
    }
    val accent = if (cut) CronosBlue else CronosCyan
    val count = paths.size

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(20.dp)
            .border(0.9.dp, accent.copy(alpha = 0.34f), RoundedCornerShape(20.dp))
            .animateContentSize(animationSpec = spring(dampingRatio = 0.82f, stiffness = 440f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (cut) Icons.Rounded.DriveFileMove else Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .bounceClick(pressedScale = 0.97f) { onExpandedChange(!expanded) }
                    .padding(vertical = 2.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${pluralItems(count)} ready",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(3.dp))
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                        contentDescription = if (expanded) "Collapse queue" else "Expand queue",
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = "${if (cut) "Move" else "Paste"} → $destination",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (canPaste) accent else GlassWhite.copy(alpha = 0.08f))
                    .bounceClick(enabled = canPaste, pressedScale = 0.92f, onClick = onPaste)
                    .padding(horizontal = 13.dp, vertical = 8.dp),
            ) {
                Text(
                    text = if (cut) "Move here" else "Paste here",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (canPaste) Color(0xFF061018) else TextSecondary,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(GlassWhite.copy(alpha = 0.07f))
                    .bounceClick(pressedScale = 0.90f, onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Clear queue", tint = TextSecondary, modifier = Modifier.size(16.dp))
            }
        }

        AnimatedVisibility(
            visible = expanded && paths.isNotEmpty(),
            enter = cronosExpandEnter(),
            exit = cronosExpandExit(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(0.7.dp).background(glassHairlineColor(0.08f)))
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                paths.take(5).forEach { queuedPath ->
                    val name = remember(queuedPath) { displayNameOf(context, queuedPath) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(GlassWhite.copy(alpha = 0.04f))
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = name,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .bounceClick(pressedScale = 0.88f) { onRemovePath(queuedPath) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = TextSecondary, modifier = Modifier.size(13.dp))
                        }
                    }
                }
                if (paths.size > 5) {
                    Text(
                        text = "+${paths.size - 5} more in queue",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        modifier = Modifier.padding(start = 6.dp, top = 2.dp),
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun SelectionDock(
    count: Int,
    totalBytes: Long,
    archiveCount: Int,
    split: Boolean,
    sideLabel: String,
    canCompare: Boolean,
    onSelectAll: () -> Unit,
    onDetails: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onCompare: () -> Unit,
    onBatchRename: () -> Unit,
    onShare: () -> Unit,
    onZip: () -> Unit,
    onExtract: () -> Unit,
    onDelete: () -> Unit,
    onDone: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var showMore by remember { mutableStateOf(false) }
    val hasSelection = count > 0
    fun trigger(action: () -> Unit) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        action()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(22.dp)
            .border(0.9.dp, CronosCyan.copy(alpha = 0.24f), RoundedCornerShape(22.dp))
            .animateContentSize(animationSpec = spring(dampingRatio = 0.82f, stiffness = 460f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        // Header: Count pill + live size + Select All + Done
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(CronosCyan.copy(alpha = 0.16f))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.36f), RoundedCornerShape(50))
                    .bounceClick(enabled = hasSelection, pressedScale = 0.94f) { trigger(onDetails) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedContent(
                    targetState = count,
                    transitionSpec = { cronosCounterTransform(increment = targetState >= initialState) },
                    label = "selectionCountRoll",
                ) { n ->
                    Text(
                        text = "$n selected",
                        style = MaterialTheme.typography.labelMedium,
                        color = CronosCyan,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (hasSelection) {
                    Spacer(Modifier.width(5.dp))
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "Selection properties",
                        tint = CronosCyan,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            if (totalBytes > 0L) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatBytes(totalBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(GlassWhite.copy(alpha = 0.07f))
                    .bounceClick(pressedScale = 0.92f) { trigger(onSelectAll) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SelectAll, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("All", style = MaterialTheme.typography.labelSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(CronosBlue.copy(alpha = 0.22f))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
                    .bounceClick(pressedScale = 0.92f, onClick = onDone)
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text("Done", style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontWeight = FontWeight.Bold)
            }
        }

        Spacer(Modifier.height(10.dp))

        // Primary 5-button icon bar (zero horizontal clipping)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SelectionActionTile(
                icon = Icons.Rounded.ContentCopy,
                label = if (split) (if (sideLabel == "right") "Copy→" else "←Copy") else "Copy",
                tint = CronosCyan,
                enabled = hasSelection,
                modifier = Modifier.weight(1f),
                onClick = { trigger(onCopy) },
            )
            SelectionActionTile(
                icon = Icons.Rounded.DriveFileMove,
                label = if (split) (if (sideLabel == "right") "Move→" else "←Move") else "Move",
                tint = CronosBlue,
                enabled = hasSelection,
                modifier = Modifier.weight(1f),
                onClick = { trigger(onMove) },
            )
            SelectionActionTile(
                icon = Icons.Rounded.Share,
                label = "Share",
                tint = TextPrimary,
                enabled = hasSelection,
                modifier = Modifier.weight(1f),
                onClick = { trigger(onShare) },
            )
            SelectionActionTile(
                icon = Icons.Rounded.DeleteOutline,
                label = "Delete",
                tint = Danger,
                enabled = hasSelection,
                highlighted = hasSelection,
                modifier = Modifier.weight(1f),
                onClick = { trigger(onDelete) },
            )
            SelectionActionTile(
                icon = if (showMore) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.MoreHoriz,
                label = "More",
                tint = if (showMore || canCompare || archiveCount > 0) CronosCyan else TextSecondary,
                enabled = true,
                highlighted = showMore,
                badgeDot = !showMore && (canCompare || archiveCount > 0),
                modifier = Modifier.weight(1f),
                onClick = { showMore = !showMore },
            )
        }

        // Expandable secondary actions row (Details / Rename / Pack / Extract / Diff)
        if (showMore) {
            Spacer(Modifier.height(7.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SelectionActionTile(
                    icon = Icons.Rounded.Info,
                    label = "Details",
                    tint = CronosCyan,
                    enabled = hasSelection,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showMore = false
                        trigger(onDetails)
                    },
                )
                SelectionActionTile(
                    icon = Icons.Rounded.Edit,
                    label = "Rename",
                    tint = TextPrimary,
                    enabled = hasSelection,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showMore = false
                        trigger(onBatchRename)
                    },
                )
                SelectionActionTile(
                    icon = Icons.Rounded.Archive,
                    label = "Pack",
                    tint = CronosBlue,
                    enabled = hasSelection,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showMore = false
                        trigger(onZip)
                    },
                )
                SelectionActionTile(
                    icon = Icons.Rounded.FolderOpen,
                    label = "Extract",
                    tint = CronosCyan,
                    enabled = archiveCount > 0,
                    highlighted = archiveCount > 0,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showMore = false
                        trigger(onExtract)
                    },
                )
                if (canCompare) {
                    SelectionActionTile(
                        icon = Icons.Rounded.CompareArrows,
                        label = "Diff",
                        tint = Success,
                        enabled = true,
                        highlighted = true,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showMore = false
                            trigger(onCompare)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionActionTile(
    icon: ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean,
    highlighted: Boolean = false,
    badgeDot: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val activeTint = if (enabled) tint else TextSecondary.copy(alpha = 0.42f)
    val bg = when {
        !enabled -> GlassWhite.copy(alpha = 0.03f)
        highlighted -> tint.copy(alpha = 0.16f)
        else -> GlassWhite.copy(alpha = 0.06f)
    }
    val rim = when {
        !enabled -> glassHairlineColor(0.04f)
        highlighted -> tint.copy(alpha = 0.36f)
        else -> glassHairlineColor(0.08f)
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(0.8.dp, rim, RoundedCornerShape(14.dp))
            .bounceClick(enabled = enabled, pressedScale = 0.90f, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = activeTint,
                modifier = Modifier.size(19.dp),
            )
            if (badgeDot) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(CronosCyan),
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) TextPrimary else TextSecondary.copy(alpha = 0.42f),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BrowserActionsDialog(
    showHidden: Boolean,
    onToggleHidden: (Boolean) -> Unit,
    viewMode: FileViewMode,
    onViewMode: (FileViewMode) -> Unit,
    hasMount: Boolean,
    bookmarkCount: Int,
    onOpenBookmarks: () -> Unit,
    onDiscoverAppStorage: () -> Unit,
    onAddStorage: () -> Unit,
    onRemoveStorage: () -> Unit,
    onDismiss: () -> Unit,
) {
    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
            Text("Browser actions", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
            Text("Layout, visibility & external drives", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            Spacer(Modifier.height(10.dp))

            Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                val modes = FileViewMode.entries
                val selectedModeIdx = modes.indexOf(viewMode).coerceAtLeast(0)
                val animatedModeIdx by animateFloatAsState(
                    targetValue = selectedModeIdx.toFloat(),
                    animationSpec = if (MotionPrefs.enabled) CronosMotion.smoothSpring() else tween(0),
                    label = "viewModeSlide",
                )
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(GlassWhite.copy(alpha = 0.05f))
                        .border(0.8.dp, glassHairlineColor(0.09f), RoundedCornerShape(14.dp))
                        .padding(3.dp),
                ) {
                    val slotW = maxWidth / modes.size
                    val slotPx = with(LocalDensity.current) { slotW.toPx() }
                    Box(
                        modifier = Modifier
                            .width(slotW)
                            .height(38.dp)
                            .graphicsLayer { translationX = animatedModeIdx * slotPx }
                            .clip(RoundedCornerShape(11.dp))
                            .background(CronosBlue.copy(alpha = 0.24f))
                            .border(0.9.dp, CronosCyan.copy(alpha = 0.52f), RoundedCornerShape(11.dp)),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        modes.forEach { mode ->
                            val picked = mode == viewMode
                            val modeIcon = when (mode) {
                                FileViewMode.List -> Icons.Rounded.ViewList
                                FileViewMode.Compact -> Icons.Rounded.ViewAgenda
                                FileViewMode.Grid -> Icons.Rounded.GridView
                            }
                            val iconTint by animateColorAsState(
                                targetValue = if (picked) CronosCyan else TextSecondary,
                                animationSpec = CronosMotion.fastTween(),
                                label = "modeIconTint",
                            )
                            val labelTint by animateColorAsState(
                                targetValue = if (picked) TextPrimary else TextSecondary,
                                animationSpec = CronosMotion.fastTween(),
                                label = "modeLabelTint",
                            )
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .bounceClick(pressedScale = 0.95f) { onViewMode(mode) }
                                    .padding(horizontal = 6.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(modeIcon, contentDescription = null, tint = iconTint, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = labelTint,
                                    fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(GlassWhite.copy(alpha = 0.05f))
                        .bounceClick(pressedScale = 0.97f) { onToggleHidden(!showHidden) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Visibility, null, tint = CronosCyan, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Show hidden files", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text("Display dot-files and hidden folders", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                    CronosSquishSwitch(checked = showHidden, onCheckedChange = onToggleHidden)
                }

                if (bookmarkCount > 0) {
                    BrowserActionRow(
                        Icons.Rounded.Bookmark,
                        "Manage bookmarks ($bookmarkCount)",
                        "View full paths or unpin saved folders",
                        onOpenBookmarks,
                    )
                }
                BrowserActionRow(Icons.Rounded.Apps, "App folders", "Connect folders shared by emulators & other apps", onDiscoverAppStorage)
                BrowserActionRow(Icons.Rounded.Storage, "Add external storage", "Mount an SD card, USB drive or app storage folder", onAddStorage)
                if (hasMount) BrowserActionRow(Icons.Rounded.Close, "Remove current storage", "Unmount this external drive from Files", onRemoveStorage)
            }

            Spacer(Modifier.height(10.dp))
            SecondaryButton("Close", Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}

@Composable
private fun BrowserActionRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .bounceClick(pressedScale = 0.97f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = CronosCyan, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = TextSecondary, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun UpRow(compact: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).bounceClick(pressedScale = 0.98f, onClick = onClick).padding(horizontal = 4.dp, vertical = if (compact) 7.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.ArrowUpward, null, tint = TextSecondary, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(10.dp))
        Text("Up one folder", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
    }
}

private val EntryThumbShape = RoundedCornerShape(10.dp)
private val EntryBadgeShape = RoundedCornerShape(6.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    item: FileItem,
    selecting: Boolean,
    checked: Boolean,
    isNew: Boolean,
    returnHighlightSeq: Int = 0,
    compact: Boolean,
    subtitle: String,
    trailingSize: String = "",
    divider: Boolean,
    onTap: () -> Unit,
    onIconTap: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val targetBg = when {
        selecting && checked -> CronosBlue.copy(alpha = 0.16f)
        isNew -> CronosCyan.copy(alpha = 0.07f)
        else -> Color.Transparent
    }
    val latestTargetBg by rememberUpdatedState(targetBg)
    var keepBgAnimActive by remember(item.path) { mutableStateOf(targetBg != Color.Transparent) }
    if (targetBg != Color.Transparent && !keepBgAnimActive) {
        keepBgAnimActive = true
    }
    val rowBgState = if (keepBgAnimActive) {
        animateColorAsState(
            targetValue = targetBg,
            animationSpec = CronosMotion.fastTween(),
            finishedListener = { finalColor ->
                if (finalColor.alpha <= 0.002f && latestTargetBg == Color.Transparent) {
                    keepBgAnimActive = false
                }
            },
            label = "entryRowBg",
        )
    } else {
        null
    }
    val pulseAnim = if (returnHighlightSeq > 0) {
        val a = remember(item.path, returnHighlightSeq) { Animatable(0f) }
        LaunchedEffect(returnHighlightSeq) {
            a.snapTo(0f)
            a.animateTo(0.24f, tween(170))
            a.animateTo(0.08f, tween(160))
            a.animateTo(0.20f, tween(170))
            a.animateTo(0f, tween(380))
        }
        a
    } else {
        null
    }
    val isLight = IsLightTheme
    val pulseBase = if (isLight) CronosCyan else Color.White

    Column(modifier.fillMaxWidth()) {
        val bgMod = if (rowBgState != null || pulseAnim != null) {
            Modifier.drawBehind {
                val cr = 12.dp.toPx()
                val pa = pulseAnim?.value ?: 0f
                if (pa > 0.005f) {
                    drawRoundRect(
                        color = pulseBase.copy(alpha = pa),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(cr, cr),
                    )
                    drawRoundRect(
                        color = pulseBase.copy(alpha = (pa * 1.8f).coerceAtMost(0.55f)),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(cr, cr),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
                    )
                } else {
                    val bg = rowBgState?.value ?: Color.Transparent
                    if (bg.alpha > 0.002f) {
                        drawRoundRect(
                            color = bg,
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(cr, cr),
                        )
                    }
                }
            }
        } else {
            Modifier
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(bgMod)
                .tactileCombinedClick(
                    pressedScale = 0.986f,
                    onClick = onTap,
                    onLongClick = onMore,
                )
                .padding(horizontal = if (compact) 4.dp else 6.dp, vertical = if (compact) 8.dp else 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val thumbSize = if (compact) 28.dp else 36.dp
            Box(
                modifier = Modifier
                    .size(thumbSize)
                    .clip(EntryThumbShape)
                    .combinedClickable(
                        onClick = onIconTap,
                        onLongClick = onMore,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                FileThumb(item = item, size = thumbSize)
                androidx.compose.animation.AnimatedVisibility(
                    visible = selecting,
                    enter = fadeIn(CronosMotion.fastTween()) + scaleIn(initialScale = 0.78f, animationSpec = CronosMotion.snappySpring()),
                    exit = fadeOut(CronosMotion.fastTween()) + scaleOut(targetScale = 0.78f, animationSpec = CronosMotion.fastTween()),
                ) {
                    val checkFill by animateColorAsState(
                        targetValue = if (checked) CronosBlue.copy(alpha = 0.86f) else Color.Transparent,
                        animationSpec = CronosMotion.fastTween(),
                        label = "checkFill",
                    )
                    val checkBorder by animateColorAsState(
                        targetValue = if (checked) CronosCyan else TextSecondary.copy(alpha = 0.45f),
                        animationSpec = CronosMotion.fastTween(),
                        label = "checkBorder",
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(checkFill)
                            .border(if (checked) 1.3.dp else 1.1.dp, checkBorder, EntryThumbShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = checked,
                            enter = fadeIn(CronosMotion.fastTween()) + scaleIn(initialScale = 0.6f, animationSpec = CronosMotion.snappySpring()),
                            exit = fadeOut(CronosMotion.fastTween()) + scaleOut(targetScale = 0.6f, animationSpec = CronosMotion.fastTween()),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = Color.White,
                                modifier = Modifier.size(if (compact) 16.dp else 20.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isNew) {
                        Box(
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(CronosCyan),
                        )
                    }
                    Text(
                        text = item.name,
                        style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                        color = TextPrimary,
                        fontWeight = if (isNew) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = if (compact) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (subtitle.isNotEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (compact && trailingSize.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = trailingSize,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary.copy(alpha = 0.85f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                )
            }
            if (!selecting) {
                if (!compact && !item.directory && item.archive) {
                    val badge = remember(item.name) { item.name.substringAfterLast('.', "").uppercase().take(4) }
                    if (badge.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .clip(EntryBadgeShape)
                                .background(CronosCyan.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text(badge, style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (!compact && item.directory) {
                    Icon(Icons.Rounded.ChevronRight, null, tint = TextSecondary.copy(alpha = 0.45f), modifier = Modifier.size(17.dp))
                }
                Box(
                    modifier = Modifier
                        .size(if (compact) 32.dp else 38.dp)
                        .clip(CircleShape)
                        .bounceClick(pressedScale = 0.88f, onClick = onMore),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.MoreVert, "File actions", tint = TextSecondary, modifier = Modifier.size(if (compact) 16.dp else 18.dp))
                }
            }
        }
        if (divider) {
            Box(Modifier.fillMaxWidth().padding(start = if (compact) 36.dp else 54.dp).height(0.6.dp).background(glassHairlineColor(0.06f)))
        }
    }
}


@Composable
private fun NewFileDialog(dir: String, onResult: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("New file.txt") }
    var busy by remember { mutableStateOf(false) }

    CronosBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, glow = CronosCyan) {
            Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text("New file", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
                Spacer(Modifier.height(6.dp))
                Text("The file is created in the current folder.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = { Text("File name, e.g. notes.txt", color = TextSecondary) }, singleLine = true)
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { if (!busy) onDismiss() }
                PrimaryButton(if (busy) "Creating…" else "Create", Modifier.weight(1f), enabled = !busy && name.isNotBlank()) {
                    busy = true
                    val typed = name.trim()
                    scope.launch {
                        val created = withContext(Dispatchers.IO) {
                            when {
                                SafStorage.isSaf(dir) -> SafTree.createFile(context, Uri.parse(dir), typed).map { typed }
                                needsPrivilegedStage(dir) -> PrivilegedFileAccess.createFile(File(dir, typed).absolutePath).map { typed }
                                else -> FileTools.createFile(File(dir), typed).map { it.name }
                            }
                        }
                        busy = false
                        onResult(
                            created.fold(
                                onSuccess = {
                                    if (!SafStorage.isSaf(dir)) RecentHighlightStore.mark(File(dir, it).absolutePath)
                                    "Created $it."
                                },
                                onFailure = { it.message ?: "The file could not be created." },
                            ),
                        )
                        onDismiss()
                    }
                }
            }
    }
}

@Composable
private fun BatchDialog(batch: BatchState, onStop: () -> Unit, onHide: () -> Unit, onClose: () -> Unit) {
    CronosBottomSheet(onDismissRequest = { if (batch.running) onHide() else onClose() }, glow = CronosCyan) {
            Text("Batch extract", style = MaterialTheme.typography.titleLarge, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                if (batch.running) "${batchDone(batch)} of ${batch.items.size} done. Stop pauses the current archive and skips the rest."
                else "Finished: ${batchDone(batch)} of ${batch.items.size}.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                batch.items.forEach { item ->
                    BatchRow(item)
                    Spacer(Modifier.height(6.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
            if (batch.running) {
                SecondaryButton("Stop", Modifier.fillMaxWidth(), onClick = onStop)
                Spacer(Modifier.height(8.dp))
                SecondaryButton("Hide", Modifier.fillMaxWidth(), onClick = onHide)
            } else {
                PrimaryButton("Close", Modifier.fillMaxWidth(), onClick = onClose)
            }
    }
}

@Composable
private fun BatchRow(item: BatchItem) {
    val color = when (item.status) {
        BatchStatus.Done -> Success
        BatchStatus.Failed -> Danger
        BatchStatus.Skipped, BatchStatus.Paused -> Warning
        BatchStatus.Working -> CronosCyan
        BatchStatus.Waiting -> TextSecondary
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(GlassWhite.copy(alpha = 0.05f)).padding(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(item.name, style = MaterialTheme.typography.bodyMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(item.status.name, style = MaterialTheme.typography.labelSmall, color = color)
        }
        if (item.message.isNotBlank()) Text(item.message, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
}

@Composable
private fun InfoDialog(
    item: FileItem,
    onCopied: (String) -> Unit,
    onChanged: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val attrScope = rememberCoroutineScope()
    var attrSnap by remember(item.path) { mutableStateOf<FileAttrSnapshot?>(null) }
    var attrBusy by remember(item.path) { mutableStateOf(false) }
    var attrNote by remember(item.path) { mutableStateOf<String?>(null) }
    LaunchedEffect(item.path) {
        if (!SafStorage.isSaf(item.path)) {
            attrSnap = withContext(Dispatchers.IO) { FileAttributes.inspect(context, item.path, item.directory) }
        }
    }
    val cachedDirSize = remember(item.path, item.modified, item.directory) {
        if (item.directory) FolderSizeCache.cached(item.path, item.modified) else null
    }
    val quickDetailsState = remember(item.path) { mutableStateOf<FileDetails?>(null) }
    val liveMeasureFlow = remember(item.path) { MutableStateFlow<FolderMeasure?>(null) }
    val scanningState = remember(item.path) { mutableStateOf(item.directory && cachedDirSize == null) }

    LaunchedEffect(item.path) {
        val job = currentCoroutineContext()[Job]
        val cancelled: () -> Boolean = { job?.isActive == false }
        val isSaf = SafStorage.isSaf(item.path)
        try {
            // Phase 1: Instant metadata & direct item count (<5 ms, never stalls)
            val quick = withContext(Dispatchers.IO) {
                when {
                    isSaf -> {
                        val uri = Uri.parse(item.path)
                        val info = SafTree.inspectDocument(context, uri)
                        if (info != null) {
                            FileDetails(
                                path = info.resolvedLocalPath ?: item.path,
                                isDirectory = info.isDirectory || item.directory,
                                size = if (info.isDirectory || item.directory) 0L else info.size.coerceAtLeast(item.size),
                                items = info.directItems,
                                modified = if (info.modified > 0L) info.modified else item.modified,
                                hidden = item.name.startsWith("."),
                                readable = true,
                                writable = info.writable,
                                mime = info.mime,
                            )
                        } else {
                            FileDetails(
                                path = item.path,
                                isDirectory = item.directory,
                                size = item.size,
                                items = 0,
                                modified = item.modified,
                                hidden = item.name.startsWith("."),
                                readable = true,
                                writable = false,
                                mime = if (item.directory) "Folder" else FileOpener.mimeFor(item.name),
                            )
                        }
                    }
                    PrivilegedFileAccess.supports(item.path) ->
                        PrivilegedFileAccess.quickDetails(item.path) ?: FileTools.quickDetails(item.path)
                    File(item.path).exists() -> FileTools.quickDetails(item.path)
                    PrivilegedFileAccess.canUseElevatedAccess() ->
                        PrivilegedFileAccess.quickDetails(item.path)
                    else -> null
                }
            }
            quickDetailsState.value = quick

            // Phase 2: Cancellable live-streaming recursive size & file/folder counts for directories
            if (item.directory) {
                scanningState.value = true
                val measureGen = FolderSizeCache.currentGeneration()
                val measured = withContext(Dispatchers.IO) {
                    when {
                        isSaf -> SafTree.measureFolder(
                            context = context,
                            docUri = Uri.parse(item.path),
                            isCancelled = cancelled,
                            onProgress = { m -> liveMeasureFlow.value = m },
                        )
                        PrivilegedFileAccess.supports(item.path) ->
                            PrivilegedFileAccess.measureFolder(item.path) ?: FolderMeasure(0L, 0, 0)
                        File(item.path).let { it.isDirectory && it.canRead() } -> FileTools.measureFolderStreaming(
                            dir = File(item.path),
                            isCancelled = cancelled,
                            onProgress = { m -> liveMeasureFlow.value = m },
                        )
                        PrivilegedFileAccess.canUseElevatedAccess() ->
                            PrivilegedFileAccess.measureFolder(item.path) ?: FolderMeasure(0L, 0, 0)
                        else -> FolderMeasure(0L, 0, 0)
                    }
                }
                if (!cancelled()) {
                    liveMeasureFlow.value = measured
                    FolderSizeCache.put(item.path, quick?.modified ?: item.modified, measured.bytes, expectedGeneration = measureGen)
                }
            }
        } finally {
            scanningState.value = false
        }
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        val d = quickDetailsState.value
        val liveMeasure by liveMeasureFlow.collectAsState()
        val m = liveMeasure
        val scanning = scanningState.value
        val resolvedLocalForHash by produceState<String?>(initialValue = null, item.path, item.directory, d?.path) {
            val candidate = d?.path ?: item.path
            value = if (!item.directory && !SafStorage.isSaf(candidate)) {
                withContext(Dispatchers.IO) { if (File(candidate).canRead()) candidate else null }
            } else {
                null
            }
        }
        val hashTarget = resolvedLocalForHash
        val canHash = hashTarget != null
        val checksums by produceState<FileChecksums?>(initialValue = null, hashTarget) {
            value = if (hashTarget != null) {
                withContext(Dispatchers.IO) { runCatching { computeFileChecksums(File(hashTarget)) }.getOrNull() }
            } else {
                null
            }
        }
        val sizeText = when {
            !item.directory -> formatBytes(d?.size ?: item.size)
            m != null && scanning -> "${formatBytes(m.bytes)}…"
            m != null -> formatBytes(m.bytes)
            cachedDirSize != null -> formatBytes(cachedDirSize)
            scanning -> "Calculating…"
            else -> formatBytes(0L)
        }
        val itemsText = when {
            m != null && (m.files > 0 || m.folders > 0) -> {
                val fLabel = if (m.files == 1) "1 file" else "${m.files} files"
                val dLabel = if (m.folders == 1) "1 dir" else "${m.folders} dirs"
                if (m.folders > 0) "$fLabel · $dLabel" else fLabel
            }
            d != null -> "${d.items} direct"
            scanning -> "Scanning…"
            else -> "0 items"
        }
        val extBadge = when {
            item.directory -> "FOLDER"
            else -> item.name.substringAfterLast('.', "").uppercase().take(6).ifEmpty { "FILE" }
        }
        val typeText = when {
            item.directory -> "Folder"
            d != null && d.mime != "*/*" -> d.mime
            FileOpener.mimeFor(item.name) == "*/*" -> "File"
            else -> FileOpener.mimeFor(item.name)
        }
        val fullPath = d?.path ?: item.path
        val isHidden = d?.hidden ?: item.name.startsWith(".")
        // Hero header: Thumbnail + Name + Type pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FileThumb(item = item, size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(CronosCyan.copy(alpha = 0.16f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = extBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = CronosCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = typeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            // 2-column stat tiles: Size + Items/Modified
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PropStatTile(
                    label = "Size",
                    value = sizeText,
                    accent = CronosCyan,
                    modifier = Modifier.weight(1f),
                )
                if (item.directory) {
                    PropStatTile(
                        label = "Items inside",
                        value = itemsText,
                        accent = CronosBlue,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    PropStatTile(
                        label = "Modified",
                        value = formatTime(d?.modified ?: item.modified),
                        accent = CronosBlue,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (item.directory) {
                Spacer(Modifier.height(8.dp))
                PropStatTile(
                    label = "Last modified",
                    value = formatTime(d?.modified ?: item.modified),
                    accent = TextPrimary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            // Attributes pill strip (Readable / Writable / Hidden)
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (d != null) {
                    PropAttrPill(
                        label = if (d.readable) "Readable" else "No Read",
                        active = d.readable,
                        activeColor = Success,
                        modifier = Modifier.weight(1f),
                    )
                    val writableNow = attrSnap?.takeIf { it.canLockReadOnly }?.let { !it.readOnly } ?: d.writable
                    PropAttrPill(
                        label = if (writableNow) "Writable" else "Read-Only",
                        active = writableNow,
                        activeColor = CronosBlue,
                        modifier = Modifier.weight(1f),
                    )
                }
                PropAttrPill(
                    label = if (isHidden) "Hidden" else "Visible",
                    active = isHidden,
                    activeColor = Warning,
                    modifier = Modifier.weight(1f),
                )
            }

            // Root-only Read-Only Lock + Standalone Config Backup (zero dead switches on unrooted/SAF devices)
            val snap = attrSnap
            val showConfigBackup = snap != null && !item.directory && FileAttributes.isLikelyConfig(item.name, d?.size ?: item.size)
            val showReadOnlyLock = snap != null && snap.canLockReadOnly
            if (snap != null && (showReadOnlyLock || showConfigBackup)) {
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(GlassWhite.copy(alpha = 0.05f))
                        .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    if (showReadOnlyLock) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = if (snap.readOnly) Warning else CronosCyan,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Read-only lock (Root)", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = if (snap.readOnly) "Locked immutable — apps and games can't overwrite it."
                                    else "Locks file via root chmod + chattr +i.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                )
                            }
                            CronosSquishSwitch(
                                checked = snap.readOnly,
                                enabled = !attrBusy,
                                onCheckedChange = { want ->
                                    attrBusy = true
                                    attrNote = null
                                    attrScope.launch {
                                        val result = withContext(Dispatchers.IO) { FileAttributes.setReadOnly(item.path, want) }
                                        val refreshed = withContext(Dispatchers.IO) { FileAttributes.inspect(context, item.path, item.directory) }
                                        attrSnap = refreshed
                                        attrBusy = false
                                        when (result) {
                                            is ReadOnlyResult.Applied -> {
                                                onChanged()
                                                attrNote = when {
                                                    result.readOnly && result.viaImmutable -> "Locked read-only + immutable (root)."
                                                    result.readOnly -> "Verified read-only ON."
                                                    else -> "Writable restored."
                                                }
                                            }
                                            is ReadOnlyResult.Failed -> attrNote = result.message
                                        }
                                    }
                                },
                            )
                        }
                    }
                    if (showConfigBackup) {
                        if (showReadOnlyLock) Spacer(Modifier.height(8.dp))
                        if (!showReadOnlyLock) {
                            Text("Config snapshot", style = MaterialTheme.typography.titleSmall, color = TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Save a clean copy of this config so you can restore it in 1 tap if a game resets it.",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SecondaryButton(
                                text = if (snap.hasConfigBackup) "Update backup" else "Save backup",
                                icon = Icons.Rounded.Save,
                                modifier = Modifier.weight(1f),
                                enabled = !attrBusy,
                                onClick = {
                                    attrBusy = true
                                    attrScope.launch {
                                        val r = withContext(Dispatchers.IO) { FileAttributes.saveConfigBackup(context, item.path) }
                                        attrSnap = withContext(Dispatchers.IO) { FileAttributes.inspect(context, item.path, item.directory) }
                                        attrBusy = false
                                        attrNote = r.fold(
                                            onSuccess = { "Clean config backup saved." },
                                            onFailure = { it.message ?: "Could not save backup." },
                                        )
                                    }
                                },
                            )
                            if (snap.hasConfigBackup) {
                                PrimaryButton(
                                    text = "Restore",
                                    icon = Icons.Rounded.Restore,
                                    modifier = Modifier.weight(1f),
                                    enabled = !attrBusy,
                                    onClick = {
                                        attrBusy = true
                                        attrScope.launch {
                                            val r = withContext(Dispatchers.IO) { FileAttributes.restoreConfigBackup(context, item.path) }
                                            attrBusy = false
                                            r.onSuccess {
                                                onChanged()
                                                attrNote = "Restored your saved config backup."
                                            }.onFailure { err ->
                                                attrNote = err.message ?: "Could not restore backup."
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                    attrNote?.let { note ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = note,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (note.startsWith("Verified") || note.startsWith("Locked") || note.startsWith("Writable") || note.startsWith("Clean") || note.startsWith("Restored")) Success else Warning,
                        )
                    }
                }
            }

            // Tappable Location card with 1-tap Copy
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(GlassWhite.copy(alpha = 0.05f))
                    .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(14.dp))
                    .bounceClick(pressedScale = 0.97f) {
                        clipboard.setText(AnnotatedString(fullPath))
                        onCopied("Copied path.")
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("LOCATION", style = MaterialTheme.typography.labelSmall, color = TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = fullPath,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        color = TextPrimary,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(CronosCyan.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy path", tint = CronosCyan, modifier = Modifier.size(15.dp))
                }
            }

            if (canHash) {
                Spacer(Modifier.height(12.dp))
                Text("CHECKSUMS (TAP TO COPY)", style = MaterialTheme.typography.labelSmall, color = CronosCyan, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                val hashes = checksums
                if (hashes == null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(GlassWhite.copy(alpha = 0.04f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(color = CronosCyan, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Calculating MD5, SHA-1, SHA-256 & CRC32…", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    }
                } else {
                    HashRow("CRC32", hashes.crc32) {
                        clipboard.setText(AnnotatedString(hashes.crc32))
                        onCopied("Copied CRC32.")
                    }
                    HashRow("MD5", hashes.md5) {
                        clipboard.setText(AnnotatedString(hashes.md5))
                        onCopied("Copied MD5.")
                    }
                    HashRow("SHA-1", hashes.sha1) {
                        clipboard.setText(AnnotatedString(hashes.sha1))
                        onCopied("Copied SHA-1.")
                    }
                    HashRow("SHA-256", hashes.sha256) {
                        clipboard.setText(AnnotatedString(hashes.sha256))
                        onCopied("Copied SHA-256.")
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        SecondaryButton("Close", Modifier.fillMaxWidth(), onClick = onDismiss)
    }
}

private data class MultiMeasureSnapshot(
    val totalBytes: Long = 0L,
    val totalFiles: Int = 0,
    val totalFolders: Int = 0,
    val itemSizes: Map<String, Long> = emptyMap(),
    val scanning: Boolean = true,
)

@Composable
private fun MultiDetailsSheet(
    items: List<FileItem>,
    onCopied: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val uniqueItems = remember(items) { items.distinctBy { it.path } }
    val initialSizes = remember(uniqueItems) {
        val map = LinkedHashMap<String, Long>(uniqueItems.size)
        for (entry in uniqueItems) {
            if (!entry.directory && entry.size > 0L) {
                map[entry.path] = entry.size
            } else if (entry.directory) {
                FolderSizeCache.cached(entry.path, entry.modified)?.let { map[entry.path] = it }
            }
        }
        map
    }
    val initialBytes = remember(initialSizes) { initialSizes.values.sum() }
    val selectedFoldersCount = remember(uniqueItems) { uniqueItems.count { it.directory } }
    val selectedFilesCount = uniqueItems.size - selectedFoldersCount
    val snapshotFlow = remember(uniqueItems) {
        MutableStateFlow(
            MultiMeasureSnapshot(
                totalBytes = initialBytes,
                totalFiles = selectedFilesCount,
                totalFolders = selectedFoldersCount,
                itemSizes = initialSizes,
                scanning = true,
            ),
        )
    }

    LaunchedEffect(uniqueItems) {
        val job = currentCoroutineContext()[Job]
        val cancelled: () -> Boolean = { job?.isActive == false }
        var doneBytes = 0L
        var doneFiles = 0
        var doneFolders = 0
        val sizes = LinkedHashMap<String, Long>(uniqueItems.size)
        for ((k, v) in initialSizes) sizes[k] = v
        try {
            withContext(Dispatchers.IO) {
                for (entry in uniqueItems) {
                    if (cancelled()) break
                    val isSaf = SafStorage.isSaf(entry.path)
                    if (!entry.directory) {
                        val sz = when {
                            entry.size > 0L -> entry.size
                            isSaf -> SafTree.inspectDocument(context, Uri.parse(entry.path))?.size ?: 0L
                            PrivilegedFileAccess.supports(entry.path) ->
                                PrivilegedFileAccess.quickDetails(entry.path)?.size ?: 0L
                            else -> File(entry.path).length().coerceAtLeast(0L)
                        }
                        doneBytes += sz
                        doneFiles += 1
                        sizes[entry.path] = sz
                        snapshotFlow.value = MultiMeasureSnapshot(
                            totalBytes = doneBytes,
                            totalFiles = doneFiles,
                            totalFolders = doneFolders,
                            itemSizes = sizes.toMap(),
                            scanning = true,
                        )
                    } else {
                        doneFolders += 1
                        val baseBytes = doneBytes
                        val baseFiles = doneFiles
                        val baseFolders = doneFolders
                        val onPartial: (FolderMeasure) -> Unit = { partial ->
                            val cachedOrPartial = maxOf(partial.bytes, sizes[entry.path] ?: 0L)
                            sizes[entry.path] = cachedOrPartial
                            snapshotFlow.value = MultiMeasureSnapshot(
                                totalBytes = maxOf(baseBytes + partial.bytes, sizes.values.sum()),
                                totalFiles = baseFiles + partial.files,
                                totalFolders = baseFolders + partial.folders,
                                itemSizes = sizes.toMap(),
                                scanning = true,
                            )
                        }
                        val entryGen = FolderSizeCache.currentGeneration()
                        val measured = when {
                            isSaf -> SafTree.measureFolder(
                                context = context,
                                docUri = Uri.parse(entry.path),
                                isCancelled = cancelled,
                                onProgress = onPartial,
                            )
                            PrivilegedFileAccess.supports(entry.path) ->
                                PrivilegedFileAccess.measureFolder(entry.path) ?: FolderMeasure(0L, 0, 0)
                            File(entry.path).let { it.isDirectory && it.canRead() } -> FileTools.measureFolderStreaming(
                                dir = File(entry.path),
                                isCancelled = cancelled,
                                onProgress = onPartial,
                            )
                            PrivilegedFileAccess.canUseElevatedAccess() ->
                                PrivilegedFileAccess.measureFolder(entry.path) ?: FolderMeasure(0L, 0, 0)
                            else -> FolderMeasure(0L, 0, 0)
                        }
                        if (!cancelled()) {
                            doneBytes += measured.bytes
                            doneFiles += measured.files
                            doneFolders += measured.folders
                            sizes[entry.path] = measured.bytes
                            FolderSizeCache.put(entry.path, entry.modified, measured.bytes, expectedGeneration = entryGen)
                            snapshotFlow.value = MultiMeasureSnapshot(
                                totalBytes = doneBytes,
                                totalFiles = doneFiles,
                                totalFolders = doneFolders,
                                itemSizes = sizes.toMap(),
                                scanning = true,
                            )
                        }
                    }
                }
            }
        } finally {
            val finalTotal = if (cancelled()) snapshotFlow.value.totalBytes else doneBytes
            snapshotFlow.value = snapshotFlow.value.copy(totalBytes = finalTotal, scanning = false)
        }
    }

    val snap by snapshotFlow.collectAsState()
    val sizeText = when {
        snap.scanning && snap.totalBytes > 0L -> "${formatBytes(snap.totalBytes)}…"
        snap.scanning -> "Calculating…"
        else -> formatBytes(snap.totalBytes)
    }
    val contentsText = buildString {
        val fLabel = if (snap.totalFiles == 1) "1 file" else "${snap.totalFiles} files"
        val dLabel = if (snap.totalFolders == 1) "1 dir" else "${snap.totalFolders} dirs"
        when {
            snap.totalFiles > 0 && snap.totalFolders > 0 -> append("$fLabel · $dLabel")
            snap.totalFolders > 0 -> append(dLabel)
            else -> append(fLabel)
        }
    }
    val selectionSummary = buildString {
        if (selectedFoldersCount > 0) {
            append(if (selectedFoldersCount == 1) "1 folder" else "$selectedFoldersCount folders")
        }
        if (selectedFilesCount > 0) {
            if (isNotEmpty()) append(" · ")
            append(if (selectedFilesCount == 1) "1 file" else "$selectedFilesCount files")
        }
    }

    CronosBottomSheet(onDismissRequest = onDismiss, glow = CronosCyan) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(CronosCyan.copy(alpha = 0.14f))
                    .border(0.8.dp, CronosCyan.copy(alpha = 0.30f), RoundedCornerShape(13.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = CronosCyan, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${uniqueItems.size} items selected",
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = selectionSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
            if (snap.scanning) {
                CircularProgressIndicator(
                    color = CronosCyan,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PropStatTile(
                label = "Total size",
                value = sizeText,
                accent = CronosCyan,
                modifier = Modifier.weight(1f),
            )
            PropStatTile(
                label = "Contents",
                value = contentsText,
                accent = CronosBlue,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = "SELECTED ITEMS",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 72.dp, max = 230.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(uniqueItems, key = { it.path }) { entry ->
                val measuredSize = snap.itemSizes[entry.path]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassWhite.copy(alpha = 0.05f))
                        .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FileThumb(item = entry, size = 32.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (entry.directory) "Folder" else entry.name.substringAfterLast('.', "File").uppercase().take(8),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            fontSize = 10.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            measuredSize != null -> formatBytes(measuredSize)
                            snap.scanning -> "…"
                            else -> "0 B"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (measuredSize != null) CronosCyan else TextSecondary,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(
                text = "Copy",
                icon = Icons.Rounded.ContentCopy,
                modifier = Modifier.weight(0.42f),
                onClick = {
                    val summary = buildString {
                        append("${uniqueItems.size} items · ${formatBytes(snap.totalBytes)} ($contentsText)")
                        for (entry in uniqueItems) {
                            val sz = snap.itemSizes[entry.path]?.let(::formatBytes) ?: "—"
                            append("\n• ${entry.name} — $sz")
                        }
                    }
                    clipboard.setText(AnnotatedString(summary))
                    onCopied("Copied selection summary.")
                },
            )
            PrimaryButton(
                text = "Close",
                modifier = Modifier.weight(0.58f),
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun PropStatTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .border(0.8.dp, glassHairlineColor(0.08f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Text(
            text = label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = accent,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PropAttrPill(
    label: String,
    active: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
) {
    val tint = if (active) activeColor else TextSecondary
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) activeColor.copy(alpha = 0.14f) else GlassWhite.copy(alpha = 0.04f))
            .border(0.8.dp, if (active) activeColor.copy(alpha = 0.34f) else glassHairlineColor(0.07f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(tint))
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun HashRow(label: String, digest: String, onCopy: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(GlassWhite.copy(alpha = 0.05f))
            .bounceClick(pressedScale = 0.96f, onClick = onCopy)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = CronosCyan,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(64.dp),
        )
        Text(
            text = digest,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy $label", tint = TextSecondary, modifier = Modifier.size(14.dp))
    }
}

private fun emptyPasswords(): Map<String, String> = emptyMap()
