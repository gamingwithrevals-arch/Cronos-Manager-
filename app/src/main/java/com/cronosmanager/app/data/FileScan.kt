package com.cronosmanager.app.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import com.cronosmanager.app.util.isArchive
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import java.util.concurrent.ConcurrentHashMap

object FileScan {
    private const val MAX_RESULTS = 5000
    private const val MAX_SAF_DIRS = 3000
    private const val SAF_CACHE_TTL_MS = 15_000L
    private const val SAF_CACHE_MAX_DIRS = 256

    private data class CachedSafDir(val timestamp: Long, val items: List<FileItem>)
    private val safDirCache = ConcurrentHashMap<String, CachedSafDir>()

    private fun listSafCached(context: Context, treeUri: Uri, docId: String): List<FileItem>? {
        val key = "${treeUri.authority}|$docId"
        val now = System.currentTimeMillis()
        safDirCache[key]?.takeIf { now - it.timestamp < SAF_CACHE_TTL_MS }?.let { return it.items }
        val loaded = SafTree.list(context, treeUri, docId).getOrNull() ?: return null
        if (safDirCache.size >= SAF_CACHE_MAX_DIRS) safDirCache.clear()
        safDirCache[key] = CachedSafDir(now, loaded)
        return loaded
    }
    private const val MAX_SAF_DEPTH = 14
    private const val EMIT_EVERY_MS = 300L
    private const val MOUNTS_PREFS = "cronoszip.mounts"
    private const val MOUNTS_KEY = "trees"

    private val skippedInsideAndroid = setOf("data", "obb", "obj", "sandbox")

    private val skippedCategoryDirs = setOf(
        "games", "emulator stuff", "winlator", "bannerlator", "gamehub", "mobox", "exagear",
        "retroarch", "ppsspp", "dolphin-emu", "aethersx2", "nethersx2", "yuzu", "sudachi",
        "citra", "duckstation", "flycast", "vita3k", "roms", "steamapps",
        "cache", "caches", "temp", "tmp", "logs", "log", "crashdumps",
        "thumbnails", "thumb", "thumbs", "shader_cache", "shaders",
        "stickers", "whatsapp stickers", "whatsapp animated gifs", "whatsapp voice notes",
        "whatsapp audio", "sent", "private", "statuses", "profile photos", "wallpaper",
        "backups", "databases", "lost.dir",
    )

    private fun isSymlinkSafe(file: File): Boolean =
        runCatching { Files.isSymbolicLink(file.toPath()) }.getOrDefault(false)

    fun mountedTreeUris(context: Context): List<Uri> {
        val prefs = context.applicationContext.getSharedPreferences(MOUNTS_PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getStringSet(MOUNTS_KEY, emptySet()).orEmpty()
        val persisted = runCatching {
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission }
                .map { it.uri }
                .filter { SafTree.treeUriOf(it) != null || it.pathSegments.contains("tree") }
        }.getOrDefault(emptyList())
        val ordered = LinkedHashMap<String, Uri>()
        saved.sorted().forEach { raw -> ordered[raw] = Uri.parse(raw) }
        persisted.forEach { uri -> ordered.putIfAbsent(uri.toString(), uri) }
        return ordered.values.toList()
    }

    fun externalRootDirs(context: Context): List<File> {
        val seen = LinkedHashSet<String>()
        val roots = mutableListOf<File>()
        val primaryPath = runCatching { Environment.getExternalStorageDirectory().canonicalPath }.getOrNull()
        if (primaryPath != null) seen.add(primaryPath)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val sm = context.getSystemService(StorageManager::class.java)
            sm?.storageVolumes
                ?.filter { it.isRemovable && it.state == Environment.MEDIA_MOUNTED }
                ?.forEach { volume ->
                    val dir = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        volume.directory
                    } else {
                        volume.uuid?.let { File("/storage/$it") }
                    }
                    if (dir != null && dir.isDirectory && dir.canRead()) {
                        val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
                        if (seen.add(key)) roots.add(dir)
                    }
                }
        }

        File("/storage").listFiles()?.forEach { candidate ->
            val name = candidate.name
            if (candidate.isDirectory && candidate.canRead() && name != "emulated" && name != "self") {
                val key = runCatching { candidate.canonicalPath }.getOrDefault(candidate.absolutePath)
                if (seen.add(key)) roots.add(candidate)
            }
        }
        return roots
    }

    fun mountLabel(context: Context, treeUri: Uri): String {
        val authority = treeUri.authority
        if (authority != null) {
            val label = runCatching {
                val pm = context.packageManager
                val provider = pm.resolveContentProvider(authority, 0)
                val appInfo = provider?.applicationInfo ?: return@runCatching null
                pm.getApplicationLabel(appInfo).toString()
            }.getOrNull()
            if (!label.isNullOrBlank()) return label
        }
        return SafStorage.displayName(context, treeUri) ?: "Mounted storage"
    }

    fun searchSubtitle(context: Context, item: FileItem): String {
        if (!SafStorage.isSaf(item.path)) {
            return File(item.path).parent.orEmpty()
        }
        val uri = Uri.parse(item.path)
        val tree = SafTree.treeUriOf(uri)
        val label = tree?.let { mountLabel(context, it) } ?: "App storage"
        val docId = item.documentId ?: runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull().orEmpty()
        val parentDoc = docId.trimEnd('/').substringBeforeLast('/', "").substringAfterLast(':')
        return if (parentDoc.isNotBlank() && parentDoc != item.name) "$label · $parentDoc" else label
    }

    fun find(root: File, match: (File) -> Boolean): Flow<List<FileItem>> = flow {
        val found = ArrayList<FileItem>()
        var lastEmit = System.currentTimeMillis()
        var lastEmittedSize = 0
        val queue = ArrayDeque<File>()
        queue.addLast(root)
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val dir = queue.removeFirst()
            val isAndroidDir = dir.name == "Android"
            val children = dir.listFiles() ?: continue
            for (child in children) {
                val name = child.name
                if (name.startsWith(".")) continue
                if (child.isDirectory) {
                    if (!(isAndroidDir && name in skippedInsideAndroid) && !isSymlinkSafe(child)) {
                        queue.addLast(child)
                    }
                }
                if (match(child)) {
                    found.add(toItem(child))
                    if (found.size >= MAX_RESULTS) break
                }
            }
            val now = System.currentTimeMillis()
            if (found.size > lastEmittedSize && now - lastEmit >= EMIT_EVERY_MS) {
                emit(found.toList())
                lastEmit = now
                lastEmittedSize = found.size
            }
            if (found.size >= MAX_RESULTS) break
        }
        emit(found.toList())
    }.flowOn(Dispatchers.IO)

    /**
     * Clean category scan for Quick Access (Images, Movies, Music, Documents, etc.).
     * When [filterJunk] is true, respects `.nomedia` markers and skips game/emulator/app-cache
     * and messaging-sticker directories so user media and documents stay clutter-free.
     */
    fun findCategory(
        root: File,
        filterJunk: Boolean,
        match: (File) -> Boolean,
    ): Flow<List<FileItem>> = flow {
        val found = ArrayList<FileItem>()
        var lastEmit = System.currentTimeMillis()
        var lastEmittedSize = 0
        val queue = ArrayDeque<File>()
        queue.addLast(root)
        while (queue.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val dir = queue.removeFirst()
            val isRoot = dir == root
            val isAndroidDir = dir.name.equals("Android", ignoreCase = true)
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue

            if (filterJunk && !isRoot) {
                var hasNoMediaOrPcBinaries = false
                for (child in children) {
                    val lower = child.name.lowercase()
                    if (lower == ".nomedia" || (child.isFile && (lower.endsWith(".exe") || lower.endsWith(".dll")))) {
                        hasNoMediaOrPcBinaries = true
                        break
                    }
                }
                if (hasNoMediaOrPcBinaries) continue
            }

            for (child in children) {
                val name = child.name
                if (name.startsWith(".")) continue
                val lower = name.lowercase()
                if (child.isDirectory) {
                    if (isAndroidDir && lower in skippedInsideAndroid) continue
                    if (filterJunk && lower in skippedCategoryDirs) continue
                    if (!isSymlinkSafe(child)) {
                        queue.addLast(child)
                    }
                } else if (match(child)) {
                    found.add(toItem(child))
                    if (found.size >= MAX_RESULTS) break
                }
            }
            val now = System.currentTimeMillis()
            if (found.size > lastEmittedSize && now - lastEmit >= EMIT_EVERY_MS) {
                emit(found.toList())
                lastEmit = now
                lastEmittedSize = found.size
            }
            if (found.size >= MAX_RESULTS) break
        }
        emit(found.toList())
    }.flowOn(Dispatchers.IO)

    fun findEverywhere(
        context: Context,
        localRoots: List<File>,
        mountUris: List<Uri> = mountedTreeUris(context),
        priorityMountUri: Uri? = null,
        matchName: (String) -> Boolean,
    ): Flow<List<FileItem>> = flow {
        val found = ArrayList<FileItem>()
        val seenPaths = HashSet<String>()
        var lastEmit = System.currentTimeMillis()
        var lastEmittedSize = 0

        suspend fun maybeEmit(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (force || (found.size > lastEmittedSize && now - lastEmit >= EMIT_EVERY_MS)) {
                emit(found.toList())
                lastEmit = now
                lastEmittedSize = found.size
            }
        }

        suspend fun scanSafTree(treeUri: Uri) {
            if (found.size >= MAX_RESULTS) return
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return
            val visited = HashSet<String>()
            val queue = ArrayDeque<Triple<String, String, Int>>()
            queue.addLast(Triple(rootDocId, "", 0))
            visited.add(rootDocId)
            var dirsScanned = 0

            while (queue.isNotEmpty() && found.size < MAX_RESULTS && dirsScanned < MAX_SAF_DIRS) {
                currentCoroutineContext().ensureActive()
                val (docId, parentName, depth) = queue.removeFirst()
                dirsScanned++
                val children = listSafCached(context, treeUri, docId) ?: continue
                val inDosDevices = parentName.equals("dosdevices", ignoreCase = true)
                for (child in children) {
                    if (inDosDevices && child.name.equals("z:", ignoreCase = true)) continue
                    if (matchName(child.name) && seenPaths.add(child.path)) {
                        found.add(child)
                        if (found.size >= MAX_RESULTS) break
                    }
                    val childId = child.documentId
                    if (child.directory && childId != null && depth < MAX_SAF_DEPTH && visited.add(childId)) {
                        queue.addLast(Triple(childId, child.name, depth + 1))
                    }
                }
                maybeEmit()
            }
        }

        suspend fun scanLocalRoot(root: File) {
            if (!root.isDirectory || !root.canRead() || found.size >= MAX_RESULTS) return
            val queue = ArrayDeque<File>()
            queue.addLast(root)
            while (queue.isNotEmpty() && found.size < MAX_RESULTS) {
                currentCoroutineContext().ensureActive()
                val dir = queue.removeFirst()
                val isAndroidDir = dir.name == "Android"
                val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
                for (child in children) {
                    val name = child.name
                    if (!AppPrefs.showHidden && name.startsWith(".")) continue
                    if (child.isDirectory) {
                        if (!(isAndroidDir && name in skippedInsideAndroid) && !isSymlinkSafe(child)) {
                            queue.addLast(child)
                        }
                    }
                    if (matchName(name) && seenPaths.add(child.absolutePath)) {
                        found.add(toItem(child))
                        if (found.size >= MAX_RESULTS) break
                    }
                }
                maybeEmit()
            }
        }

        val orderedMounts = buildList {
            if (priorityMountUri != null) add(priorityMountUri)
            mountUris.forEach { uri -> if (uri != priorityMountUri) add(uri) }
        }

        if (priorityMountUri != null) {
            scanSafTree(priorityMountUri)
        }

        val allLocalRoots = LinkedHashMap<String, File>()
        (localRoots + externalRootDirs(context)).forEach { dir ->
            val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            allLocalRoots.putIfAbsent(key, dir)
        }
        for (dir in allLocalRoots.values) {
            scanLocalRoot(dir)
        }

        for (mount in orderedMounts) {
            if (mount == priorityMountUri) continue
            scanSafTree(mount)
        }

        maybeEmit(force = true)
    }.flowOn(Dispatchers.IO)

    private fun toItem(f: File): FileItem = FileItem(
        name = f.name,
        path = f.absolutePath,
        directory = f.isDirectory,
        size = if (f.isDirectory) 0L else f.length(),
        modified = f.lastModified(),
        archive = f.isFile && isArchive(f.name),
    )
}
