package com.cronosmanager.app.data

import java.util.concurrent.atomic.AtomicBoolean
import android.os.Build
import android.util.Base64
import com.cronosmanager.app.util.FileOpener
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

data class PrivilegedAccessStatus(
    val rootAvailable: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuPermission: Boolean = false,
) {
    val rootActive: Boolean get() = rootAvailable && AppPrefs.rootAccessEnabled
}

object PrivilegedFileAccess {
    private const val ROOT_CACHE_MILLIS = 30_000L
    private const val COMMAND_TIMEOUT_MILLIS = 30_000L
    private const val TRANSFER_TIMEOUT_MILLIS = 30L * 60L * 1000L
    private const val ROOT_PROBE_TIMEOUT_MILLIS = 8_000L
    private const val DEFAULT_MAX_READ_BYTES = 16 * 1024 * 1024
    private val cacheLock = Any()
    private var cachedRoot: Boolean? = null
    private var rootCheckedAt = 0L
    private val shizukuProcessMethod by lazy {
        Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        ).apply { isAccessible = true }
    }

    suspend fun detect(forceRefresh: Boolean = false): PrivilegedAccessStatus = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val root = synchronized(cacheLock) {
            if (!forceRefresh && cachedRoot != null && now - rootCheckedAt < ROOT_CACHE_MILLIS) {
                cachedRoot
            } else {
                null
            }
        } ?: checkRoot().also { result ->
            synchronized(cacheLock) {
                cachedRoot = result
                rootCheckedAt = System.currentTimeMillis()
            }
        }
        val running = runCatching { ShizukuHelper.isRunning() }.getOrDefault(false)
        val permission = running && runCatching { ShizukuHelper.hasPermission() }.getOrDefault(false)
        PrivilegedAccessStatus(root, running, permission)
    }

    fun rootAvailableFromCache(): Boolean = synchronized(cacheLock) { cachedRoot == true }

    fun isRootActive(): Boolean = AppPrefs.rootAccessEnabled && rootAvailableFromCache()

    fun canUseElevatedAccess(): Boolean =
        isRootActive() || runCatching { ShizukuHelper.hasPermission() }.getOrDefault(false)

    fun needsElevatedListing(path: String): Boolean =
        requiresElevatedListing(path) && canUseElevatedAccess()

    fun requiresElevatedListing(path: String): Boolean {
        val normalized = path.trimEnd('/').ifEmpty { "/" }
        val protectedAndroid = ShizukuHelper.isProtectedAndroidSubdir(normalized)
        val isDeviceRoot = normalized == "/" ||
            (!normalized.startsWith("/storage/") && !normalized.startsWith("/sdcard"))
        return protectedAndroid || isDeviceRoot
    }

    fun supports(path: String): Boolean {
        val normalized = path.trimEnd('/').ifEmpty { "/" }
        if (!isRootActive() && isOwnPrivatePath(normalized)) return false
        return needsElevatedListing(normalized)
    }

    fun list(path: String, options: ListOptions): List<FileItem>? {
        val normalized = path.trimEnd('/').ifEmpty { "/" }
        if (!needsElevatedListing(normalized)) return null
        if (!isRootActive() && isOwnPrivatePath(normalized)) return null

        val script = """
            dir=${'$'}1
            cd "${'$'}dir" 2>/dev/null || { echo "Cannot open directory: ${'$'}dir" >&2; exit 2; }
            names=${'$'}(ls -1A 2>/dev/null)
            if [ -z "${'$'}names" ]; then
                ls -1A >/dev/null || exit ${'$'}?
                exit 0
            fi
            set -f
            IFS=${'$'}(printf '\n_')
            IFS=${'$'}{IFS%_}
            set --
            count=0
            for name in ${'$'}names; do
                [ -n "${'$'}name" ] || continue
                if [ -d "./${'$'}name" ]; then kind=d; else kind=f; fi
                printf 'K\t%s\t%s\n' "${'$'}kind" "${'$'}name"
                set -- "${'$'}@" "${'$'}name"
                count=${'$'}((count + 1))
                if [ "${'$'}count" -ge 80 ]; then
                    stat -c 'S${'\t'}%s${'\t'}%Y${'\t'}%n' -- "${'$'}@" 2>/dev/null
                    set --
                    count=0
                fi
            done
            if [ "${'$'}count" -gt 0 ]; then
                stat -c 'S${'\t'}%s${'\t'}%Y${'\t'}%n' -- "${'$'}@" 2>/dev/null
            fi
            exit 0
        """.trimIndent()

        val result = runScript(script, listOf(normalized)).getOrElse { error ->
            val fallback = virtualFallbackList(normalized, options)
            if (fallback != null) {
                FileListing.recordError(null)
                return fallback
            }
            val message = error.message ?: "Elevated directory listing failed."
            FileListing.recordError(message)
            throw IllegalStateException(message, error)
        }

        val kinds = LinkedHashMap<String, Boolean>()
        val stats = HashMap<String, Pair<Long, Long>>()
        result.stdout.lineSequence().forEach { line ->
            when {
                line.startsWith("K\t") -> {
                    val fields = line.split('\t', limit = 3)
                    if (fields.size == 3 && fields[2].isNotEmpty()) {
                        kinds[fields[2]] = fields[1] == "d"
                    }
                }
                line.startsWith("S\t") -> {
                    val fields = line.split('\t', limit = 4)
                    if (fields.size == 4 && fields[3].isNotEmpty()) {
                        val size = fields[1].toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                        val mtime = (fields[2].toLongOrNull() ?: 0L) * 1000L
                        stats[fields[3]] = size to mtime
                    }
                }
            }
        }

        if (kinds.isEmpty() && result.exitCode != 0) {
            val fallback = virtualFallbackList(normalized, options)
            if (fallback != null) {
                FileListing.recordError(null)
                return fallback
            }
            if (isAndroidDataOrObbRoot(normalized)) {
                val probed = probeAndroidPackageDirs(normalized, options)
                if (probed.isNotEmpty()) {
                    FileListing.recordError(null)
                    return probed
                }
            }
            val raw = result.errorMessage("Elevated directory listing failed.")
            val message = if (raw.contains("Permission denied", ignoreCase = true) && !isRootActive()) {
                "Android blocks direct reading of $normalized without Root (su). With Shizuku you can browse /data/app, /data/local/tmp, /storage/emulated/0/Android/data, and /Android/obb."
            } else {
                raw
            }
            FileListing.recordError(message)
            throw IllegalStateException(message)
        }

        if (kinds.isEmpty() && isAndroidDataOrObbRoot(normalized)) {
            val probed = probeAndroidPackageDirs(normalized, options)
            if (probed.isNotEmpty()) {
                FileListing.recordError(null)
                return probed
            }
        }

        FileListing.recordError(null)
        return kinds.entries
            .mapNotNull { (name, directory) ->
                if (!options.showHidden && name.startsWith(".")) return@mapNotNull null
                val (size, modified) = stats[name] ?: (0L to 0L)
                FileItem(
                    name = name,
                    path = if (normalized == "/") "/$name" else "$normalized/$name",
                    directory = directory,
                    size = if (directory) 0L else size,
                    modified = modified,
                    archive = !directory && com.cronosmanager.app.util.isArchive(name),
                )
            }
            .let { FileSort.sort(it, options.sort, options.descending) }
    }

    private fun isAndroidDataOrObbRoot(normalized: String): Boolean {
        val lower = normalized.lowercase()
        return lower.endsWith("/android/data") || lower.endsWith("/android/obb")
    }

    private fun ownPackageName(): String? = runCatching {
        File("/proc/self/cmdline")
            .readBytes()
            .takeWhile { it != 0.toByte() }
            .toByteArray()
            .toString(StandardCharsets.UTF_8)
            .trim()
            .substringBefore(':')
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun isOwnPrivatePath(normalized: String): Boolean {
        val pkg = ownPackageName() ?: return false
        return normalized == "/data/data/$pkg" ||
            normalized.startsWith("/data/data/$pkg/") ||
            normalized == "/data/user/0/$pkg" ||
            normalized.startsWith("/data/user/0/$pkg/")
    }

    private fun listInstalledPackagePaths(): List<Pair<String, String>> {
        val result = runScript(
            "pm list packages -f 2>/dev/null || cmd package list packages -f 2>/dev/null",
            emptyList(),
        ).getOrNull() ?: return emptyList()
        return result.stdout.lineSequence()
            .mapNotNull { rawLine ->
                val trimmed = rawLine.trim()
                if (!trimmed.startsWith("package:")) return@mapNotNull null
                val body = trimmed.removePrefix("package:")
                val eq = body.lastIndexOf('=')
                if (eq <= 0 || eq >= body.lastIndex) return@mapNotNull null
                val apkPath = body.substring(0, eq).trim()
                val pkg = body.substring(eq + 1).trim()
                if (apkPath.isEmpty() || pkg.isEmpty()) return@mapNotNull null
                pkg to apkPath
            }
            .toList()
    }

    private fun virtualFallbackList(normalized: String, options: ListOptions): List<FileItem>? {
        if (isRootActive()) return null
        return when {
            normalized == "/data" -> {
                val items = listOf("app", "data", "local", "user").map { name ->
                    FileItem(
                        name = name,
                        path = "/data/$name",
                        directory = true,
                        size = 0L,
                        modified = 0L,
                        archive = false,
                    )
                }
                FileSort.sort(items, options.sort, options.descending)
            }
            normalized == "/data/local" -> listOf(
                FileItem(
                    name = "tmp",
                    path = "/data/local/tmp",
                    directory = true,
                    size = 0L,
                    modified = 0L,
                    archive = false,
                ),
            )
            normalized == "/data/user" -> listOf(
                FileItem(
                    name = "0",
                    path = "/data/user/0",
                    directory = true,
                    size = 0L,
                    modified = 0L,
                    archive = false,
                ),
            )
            normalized == "/data/app" -> {
                val seen = LinkedHashSet<String>()
                val items = listInstalledPackagePaths()
                    .mapNotNull { (pkg, apkPath) ->
                        if (!apkPath.startsWith("/data/app/")) return@mapNotNull null
                        val dir = File(apkPath).parentFile ?: return@mapNotNull null
                        if (!seen.add(dir.absolutePath)) return@mapNotNull null
                        FileItem(
                            name = pkg,
                            path = dir.absolutePath,
                            directory = true,
                            size = 0L,
                            modified = dir.lastModified(),
                            archive = false,
                        )
                    }
                if (items.isEmpty()) null else FileSort.sort(items, options.sort, options.descending)
            }
            normalized.startsWith("/data/app/") -> {
                val seen = LinkedHashSet<String>()
                val items = listInstalledPackagePaths()
                    .mapNotNull { (pkg, apkPath) ->
                        val dir = File(apkPath).parentFile ?: return@mapNotNull null
                        if (dir.parent != normalized) return@mapNotNull null
                        if (!seen.add(dir.absolutePath)) return@mapNotNull null
                        FileItem(
                            name = pkg,
                            path = dir.absolutePath,
                            directory = true,
                            size = 0L,
                            modified = dir.lastModified(),
                            archive = false,
                        )
                    }
                if (items.isEmpty()) null else FileSort.sort(items, options.sort, options.descending)
            }
            normalized == "/data/data" || normalized == "/data/user/0" -> {
                val pkg = ownPackageName() ?: return null
                val ownPath = "$normalized/$pkg"
                listOf(
                    FileItem(
                        name = pkg,
                        path = ownPath,
                        directory = true,
                        size = 0L,
                        modified = File(ownPath).lastModified(),
                        archive = false,
                    ),
                )
            }
            else -> null
        }
    }

    private fun probeAndroidPackageDirs(dir: String, options: ListOptions): List<FileItem> {
        val packages = listInstalledPackagePaths().map { it.first }.distinct()
        if (packages.isEmpty()) return emptyList()
        val script = """
            dir=${'$'}1
            set --
            count=0
            while IFS= read -r pkg; do
                [ -n "${'$'}pkg" ] || continue
                if [ -d "${'$'}dir/${'$'}pkg" ]; then
                    printf 'K\t%s\n' "${'$'}pkg"
                    set -- "${'$'}@" "${'$'}dir/${'$'}pkg"
                    count=${'$'}((count + 1))
                    if [ "${'$'}count" -ge 80 ]; then
                        stat -c 'S${'\t'}%Y${'\t'}%n' -- "${'$'}@" 2>/dev/null
                        set --
                        count=0
                    fi
                fi
            done
            if [ "${'$'}count" -gt 0 ]; then
                stat -c 'S${'\t'}%Y${'\t'}%n' -- "${'$'}@" 2>/dev/null
            fi
            exit 0
        """.trimIndent()
        val payload = (packages.joinToString("\n") + "\n").toByteArray(StandardCharsets.UTF_8)
        val result = runScript(script, listOf(dir), payload).getOrNull() ?: return emptyList()
        val found = LinkedHashSet<String>()
        val times = HashMap<String, Long>()
        result.stdout.lineSequence().forEach { line ->
            when {
                line.startsWith("K\t") -> {
                    val pkg = line.substring(2)
                    if (pkg.isNotEmpty()) found.add(pkg)
                }
                line.startsWith("S\t") -> {
                    val fields = line.split('\t', limit = 3)
                    if (fields.size == 3) {
                        val pkg = fields[2].substringAfterLast('/')
                        val mtime = (fields[1].toLongOrNull() ?: 0L) * 1000L
                        if (pkg.isNotEmpty()) times[pkg] = mtime
                    }
                }
            }
        }
        return found
            .map { pkg ->
                FileItem(
                    name = pkg,
                    path = "$dir/$pkg",
                    directory = true,
                    size = 0L,
                    modified = times[pkg] ?: 0L,
                    archive = false,
                )
            }
            .let { FileSort.sort(it, options.sort, options.descending) }
    }
    fun createFolder(path: String): Result<Unit> = runScriptResult(
        """
            p=${'$'}1
            while [ "${'$'}p" != "/" ] && [ "${'$'}{p%/}" != "${'$'}p" ]; do p=${'$'}{p%/}; done
            if [ -z "${'$'}p" ] || [ "${'$'}p" = "/" ]; then echo 'Invalid folder path.' >&2; exit 2; fi
            if [ -e "${'$'}p" ] || [ -L "${'$'}p" ]; then echo 'A file with that name already exists.' >&2; exit 4; fi
            mkdir -- "${'$'}p"
        """.trimIndent(),
        listOf(path),
    )

    fun createFile(path: String): Result<Unit> = runScriptResult(
        "set -C; : > \"${'$'}1\"",
        listOf(path),
    )

    fun rename(source: String, target: String): Result<Unit> = runScriptResult(
        """
            src=${'$'}1
            dst=${'$'}2
            while [ "${'$'}src" != "/" ] && [ "${'$'}{src%/}" != "${'$'}src" ]; do src=${'$'}{src%/}; done
            while [ "${'$'}dst" != "/" ] && [ "${'$'}{dst%/}" != "${'$'}dst" ]; do dst=${'$'}{dst%/}; done
            if [ ! -e "${'$'}src" ] && [ ! -L "${'$'}src" ]; then echo 'The item no longer exists.' >&2; exit 2; fi
            if [ -e "${'$'}dst" ] || [ -L "${'$'}dst" ]; then
                if [ "${'$'}src" -ef "${'$'}dst" ] && [ "${'$'}src" != "${'$'}dst" ]; then
                    dir=${'$'}{src%/*}
                    base=${'$'}{src##*/}
                    tmp="${'$'}dir/.cronos-case-${'$'}${'$'}-${'$'}base"
                    mv -- "${'$'}src" "${'$'}tmp" || exit 3
                    if ! mv -- "${'$'}tmp" "${'$'}dst"; then
                        mv -- "${'$'}tmp" "${'$'}src" || true
                        exit 4
                    fi
                    exit 0
                fi
                echo 'A file with that name already exists.' >&2
                exit 4
            fi
            mv -- "${'$'}src" "${'$'}dst"
        """.trimIndent(),
        listOf(source, target),
    )

    fun delete(path: String, cancelToken: AtomicBoolean? = null): Result<Unit> = runScriptResult(
        """
            p=${'$'}1
            while [ "${'$'}p" != "/" ] && [ "${'$'}{p%/}" != "${'$'}p" ]; do p=${'$'}{p%/}; done
            if [ -z "${'$'}p" ] || [ "${'$'}p" = "/" ]; then echo 'Refusing to delete root path.' >&2; exit 2; fi
            rm -rf -- "${'$'}p"
        """.trimIndent(),
        listOf(path),
        timeoutMillis = TRANSFER_TIMEOUT_MILLIS,
        cancelToken = cancelToken,
    )

    fun read(path: String, maxBytes: Int = DEFAULT_MAX_READ_BYTES): Result<ByteArray> = runScript(
        "head -c \"${'$'}2\" \"${'$'}1\" | base64",
        listOf(path, maxBytes.coerceAtLeast(1).toString()),
    ).map { result ->
        if (result.exitCode != 0) throw IllegalStateException(result.errorMessage("Could not read the file."))
        Base64.decode(result.stdout.trim(), Base64.DEFAULT)
    }

    fun readRange(path: String, offset: Long, length: Int): Result<ByteArray> {
        if (length <= 0 || offset < 0L) return Result.success(ByteArray(0))
        val blockSize = 262_144L
        val skipBlocks = offset / blockSize
        val drop = (offset % blockSize).toInt()
        val needBytes = drop.toLong() + length.toLong()
        val countBlocks = (needBytes + blockSize - 1L) / blockSize
        return runScript(
            "dd if=\"${'$'}1\" bs=262144 skip=\"${'$'}2\" count=\"${'$'}3\" 2>/dev/null | head -c \"${'$'}4\" | base64",
            listOf(path, skipBlocks.toString(), countBlocks.toString(), needBytes.toString()),
        ).map { result ->
            if (result.exitCode != 0) throw IllegalStateException(result.errorMessage("Could not read this file."))
            val decoded = Base64.decode(result.stdout.trim(), Base64.DEFAULT)
            if (decoded.size <= drop) {
                ByteArray(0)
            } else {
                decoded.copyOfRange(drop, minOf(decoded.size, drop + length))
            }
        }
    }

    fun write(path: String, content: ByteArray): Result<Unit> =
        runScriptResult("cat > \"${'$'}1\"", listOf(path), content)

    fun transfer(
        kind: TransferKind,
        source: String,
        destinationDirectory: String?,
        policy: ConflictPolicy,
        cancelToken: AtomicBoolean? = null,
    ): Result<Boolean> {
        val script = """
            src=${'$'}1
            dest=${'$'}2
            action=${'$'}3
            policy=${'$'}4
            while [ "${'$'}src" != "/" ] && [ "${'$'}{src%/}" != "${'$'}src" ]; do src=${'$'}{src%/}; done
            while [ "${'$'}dest" != "/" ] && [ "${'$'}{dest%/}" != "${'$'}dest" ]; do dest=${'$'}{dest%/}; done
            name=${'$'}{src##*/}
            if [ -z "${'$'}name" ] || [ "${'$'}name" = "/" ] || [ "${'$'}name" = "." ] || [ "${'$'}name" = ".." ]; then
                echo "Invalid source path." >&2
                exit 2
            fi
            target="${'$'}dest/${'$'}name"
            merge_skip() {
                s=${'$'}1
                d=${'$'}2
                mkdir -p -- "${'$'}d" || return 1
                for entry in "${'$'}s"/* "${'$'}s"/.[!.]* "${'$'}s"/..?*; do
                    [ -e "${'$'}entry" ] || [ -L "${'$'}entry" ] || continue
                    base=${'$'}{entry##*/}
                    dst="${'$'}d/${'$'}base"
                    if [ -d "${'$'}entry" ] && [ ! -L "${'$'}entry" ]; then
                        if [ -d "${'$'}dst" ] && [ ! -L "${'$'}dst" ]; then
                            ( merge_skip "${'$'}entry" "${'$'}dst" ) || return 1
                        elif [ ! -e "${'$'}dst" ] && [ ! -L "${'$'}dst" ]; then
                            if [ "${'$'}action" = move ]; then
                                mv -- "${'$'}entry" "${'$'}dst" || return 1
                            else
                                cp -R -P -- "${'$'}entry" "${'$'}dst" || return 1
                            fi
                        fi
                    else
                        if [ ! -e "${'$'}dst" ] && [ ! -L "${'$'}dst" ]; then
                            if [ "${'$'}action" = move ]; then
                                mv -- "${'$'}entry" "${'$'}dst" || return 1
                            else
                                cp -R -P -- "${'$'}entry" "${'$'}dst" || return 1
                            fi
                        fi
                    fi
                done
                if [ "${'$'}action" = move ]; then
                    rmdir -- "${'$'}s" 2>/dev/null || true
                fi
                return 0
            }
            merge_replace() {
                s=${'$'}1
                d=${'$'}2
                mkdir -p -- "${'$'}d" || return 1
                for entry in "${'$'}s"/* "${'$'}s"/.[!.]* "${'$'}s"/..?*; do
                    [ -e "${'$'}entry" ] || [ -L "${'$'}entry" ] || continue
                    base=${'$'}{entry##*/}
                    dst="${'$'}d/${'$'}base"
                    if [ -d "${'$'}entry" ] && [ ! -L "${'$'}entry" ]; then
                        if [ -d "${'$'}dst" ] && [ ! -L "${'$'}dst" ]; then
                            ( merge_replace "${'$'}entry" "${'$'}dst" ) || return ${'$'}?
                        elif [ -e "${'$'}dst" ] || [ -L "${'$'}dst" ]; then
                            echo "Cannot replace file with a folder — choose Keep both to rename." >&2
                            return 6
                        else
                            if [ "${'$'}action" = move ]; then
                                mv -- "${'$'}entry" "${'$'}dst" || return 1
                            else
                                cp -R -P -- "${'$'}entry" "${'$'}dst" || return 1
                            fi
                        fi
                    else
                        if [ -d "${'$'}dst" ] && [ ! -L "${'$'}dst" ]; then
                            echo "Cannot replace folder with a file — choose Keep both to rename." >&2
                            return 6
                        elif [ -e "${'$'}dst" ] || [ -L "${'$'}dst" ]; then
                            etmp="${'$'}d/.cronos-tmp-${'$'}${'$'}-${'$'}base"
                            ebak="${'$'}d/.cronos-bak-${'$'}${'$'}-${'$'}base"
                            rm -rf -- "${'$'}etmp" "${'$'}ebak"
                            if [ "${'$'}action" = move ]; then
                                mv -- "${'$'}entry" "${'$'}etmp" || { rm -rf -- "${'$'}etmp"; return 3; }
                            else
                                cp -R -P -- "${'$'}entry" "${'$'}etmp" || { rm -rf -- "${'$'}etmp"; return 3; }
                            fi
                            if ! mv -- "${'$'}dst" "${'$'}ebak"; then
                                if [ "${'$'}action" = move ] && [ ! -e "${'$'}entry" ] && [ ! -L "${'$'}entry" ]; then
                                    mv -- "${'$'}etmp" "${'$'}entry" || true
                                else
                                    rm -rf -- "${'$'}etmp"
                                fi
                                return 4
                            fi
                            if ! mv -- "${'$'}etmp" "${'$'}dst"; then
                                mv -- "${'$'}ebak" "${'$'}dst" || true
                                if [ "${'$'}action" = move ] && [ ! -e "${'$'}entry" ] && [ ! -L "${'$'}entry" ]; then
                                    mv -- "${'$'}etmp" "${'$'}entry" || true
                                else
                                    rm -rf -- "${'$'}etmp"
                                fi
                                return 5
                            fi
                            rm -rf -- "${'$'}ebak"
                        else
                            if [ "${'$'}action" = move ]; then
                                mv -- "${'$'}entry" "${'$'}dst" || return 1
                            else
                                cp -R -P -- "${'$'}entry" "${'$'}dst" || return 1
                            fi
                        fi
                    fi
                done
                if [ "${'$'}action" = move ]; then
                    rmdir -- "${'$'}s" 2>/dev/null || true
                fi
                return 0
            }
            if [ "${'$'}src" = "${'$'}target" ]; then
                if [ "${'$'}action" = move ]; then echo "CRONOS_SKIPPED"; exit 0; fi
                policy=keep
            fi
            if [ -e "${'$'}target" ] || [ -L "${'$'}target" ]; then
                case "${'$'}policy" in
                    skip)
                        if [ -d "${'$'}src" ] && [ -d "${'$'}target" ]; then
                            merge_skip "${'$'}src" "${'$'}target" || exit 3
                            exit 0
                        fi
                        echo "CRONOS_SKIPPED"
                        exit 0
                        ;;
                    replace|merge)
                        if [ -d "${'$'}src" ] && [ -d "${'$'}target" ]; then
                            merge_replace "${'$'}src" "${'$'}target"
                            rc=${'$'}?
                            exit ${'$'}rc
                        fi
                        if [ -d "${'$'}src" ] && [ ! -d "${'$'}target" ]; then
                            echo "Cannot replace file with a folder — choose Keep both to rename." >&2
                            exit 6
                        fi
                        if [ ! -d "${'$'}src" ] && [ -d "${'$'}target" ]; then
                            echo "Cannot replace folder with a file — choose Keep both to rename." >&2
                            exit 6
                        fi
                        tmp="${'$'}dest/.cronos-tmp-${'$'}${'$'}-${'$'}name"
                        bak="${'$'}dest/.cronos-bak-${'$'}${'$'}-${'$'}name"
                        rm -rf -- "${'$'}tmp" "${'$'}bak"
                        if [ "${'$'}action" = move ]; then
                            mv -- "${'$'}src" "${'$'}tmp" || { rm -rf -- "${'$'}tmp"; exit 3; }
                        else
                            cp -R -P -- "${'$'}src" "${'$'}tmp" || { rm -rf -- "${'$'}tmp"; exit 3; }
                        fi
                        if ! mv -- "${'$'}target" "${'$'}bak"; then
                            if [ "${'$'}action" = move ] && [ ! -e "${'$'}src" ] && [ ! -L "${'$'}src" ]; then
                                mv -- "${'$'}tmp" "${'$'}src" || true
                            else
                                rm -rf -- "${'$'}tmp"
                            fi
                            exit 4
                        fi
                        if ! mv -- "${'$'}tmp" "${'$'}target"; then
                            mv -- "${'$'}bak" "${'$'}target" || true
                            if [ "${'$'}action" = move ] && [ ! -e "${'$'}src" ] && [ ! -L "${'$'}src" ]; then
                                mv -- "${'$'}tmp" "${'$'}src" || true
                            else
                                rm -rf -- "${'$'}tmp"
                            fi
                            exit 5
                        fi
                        rm -rf -- "${'$'}bak"
                        exit 0
                        ;;
                    keep)
                        if [ -d "${'$'}src" ]; then
                            base=${'$'}name; ext=
                        else
                            dot=${'$'}{name##*.}
                            if [ "${'$'}dot" != "${'$'}name" ] && [ -n "${'$'}{name%.*}" ]; then
                                base=${'$'}{name%.*}; ext=".${'$'}dot"
                            else
                                base=${'$'}name; ext=
                            fi
                        fi
                        index=1
                        while [ -e "${'$'}target" ] || [ -L "${'$'}target" ]; do
                            target="${'$'}dest/${'$'}base (${'$'}index)${'$'}ext"
                            index=${'$'}((index + 1))
                        done
                        ;;
                esac
            fi
            if [ "${'$'}action" = move ]; then mv -- "${'$'}src" "${'$'}target"
            else cp -R -P -- "${'$'}src" "${'$'}target"; fi
        """.trimIndent()
        return runScript(
            script,
            listOf(
                source,
                destinationDirectory ?: return Result.failure(IllegalArgumentException("Choose a destination folder.")),
                if (kind == TransferKind.Move) "move" else "copy",
                when (policy) {
                    ConflictPolicy.Skip -> "skip"
                    ConflictPolicy.Replace -> "replace"
                    ConflictPolicy.Merge -> "merge"
                    ConflictPolicy.KeepBoth -> "keep"
                },
            ),
            timeoutMillis = TRANSFER_TIMEOUT_MILLIS,
            cancelToken = cancelToken,
        ).map { result ->
            if (result.exitCode != 0) throw IllegalStateException(result.errorMessage("The file operation failed."))
            !result.stdout.contains("CRONOS_SKIPPED")
        }
    }

    /** Instant metadata + direct child count for protected Android/data, Android/obb, or Root paths. */
    fun quickDetails(path: String): FileDetails? {
        val normalized = path.trimEnd('/').ifEmpty { "/" }
        if (!canUseElevatedAccess()) return null
        val script = """
            p=${'$'}1
            [ -e "${'$'}p" ] || exit 2
            if [ -d "${'$'}p" ]; then
                kind=d
                size=0
                items=${'$'}(ls -1A "${'$'}p" 2>/dev/null | wc -l)
            else
                kind=f
                size=${'$'}(stat -c '%s' "${'$'}p" 2>/dev/null || wc -c < "${'$'}p" 2>/dev/null || echo 0)
                items=0
            fi
            mtime=${'$'}(stat -c '%Y' "${'$'}p" 2>/dev/null || echo 0)
            r=0; [ -r "${'$'}p" ] && r=1
            w=0; [ -w "${'$'}p" ] && w=1
            printf '%s\t%s\t%s\t%s\t%s\t%s\n' "${'$'}kind" "${'$'}size" "${'$'}items" "${'$'}mtime" "${'$'}r" "${'$'}w"
        """.trimIndent()
        val out = runScript(script, listOf(normalized), timeoutMillis = 12_000L).getOrNull() ?: return null
        if (out.exitCode != 0) return null
        val parts = out.stdout.trim().split('\t')
        if (parts.size < 6) return null
        val isDir = parts[0] == "d"
        val size = parts[1].trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val items = parts[2].trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
        val modified = (parts[3].trim().toLongOrNull() ?: 0L) * 1000L
        val readable = parts[4].trim() == "1"
        val writable = parts[5].trim() == "1"
        val name = normalized.substringAfterLast('/').ifEmpty { "/" }
        return FileDetails(
            path = normalized,
            isDirectory = isDir,
            size = size,
            items = items,
            modified = modified,
            hidden = name.startsWith("."),
            readable = readable,
            writable = writable,
            mime = if (isDir) "Folder" else FileOpener.mimeFor(name),
        )
    }

    /** Fast single-shot recursive size & item counts for protected folders via `du -sk` + `find`. */
    fun measureFolder(path: String): FolderMeasure? {
        val normalized = path.trimEnd('/').ifEmpty { "/" }
        if (!canUseElevatedAccess()) return null
        val script = """
            p=${'$'}1
            [ -d "${'$'}p" ] || exit 2
            set -- ${'$'}(du -sk "${'$'}p" 2>/dev/null)
            kb=${'$'}{1:-0}
            files=${'$'}(find "${'$'}p" -mindepth 1 -type f 2>/dev/null | wc -l)
            dirs=${'$'}(find "${'$'}p" -mindepth 1 -type d 2>/dev/null | wc -l)
            printf '%s\t%s\t%s\n' "${'$'}{kb:-0}" "${'$'}{files:-0}" "${'$'}{dirs:-0}"
        """.trimIndent()
        val out = runScript(script, listOf(normalized), timeoutMillis = 30_000L).getOrNull() ?: return null
        if (out.exitCode != 0) return null
        val parts = out.stdout.trim().split('\t')
        if (parts.size < 3) return null
        val kb = parts[0].trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val files = parts[1].trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
        val dirs = parts[2].trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
        return FolderMeasure(bytes = kb * 1024L, files = files, folders = dirs)
    }

    fun runElevatedShell(script: String, timeoutMillis: Long = COMMAND_TIMEOUT_MILLIS): Result<String> =
        runScript(script, emptyList(), null, timeoutMillis).map { result ->
            if (result.exitCode != 0) {
                throw IllegalStateException(result.errorMessage("Elevated command failed."))
            }
            result.stdout.trim()
        }

    private fun runScriptResult(
        script: String,
        args: List<String>,
        input: ByteArray? = null,
        timeoutMillis: Long = COMMAND_TIMEOUT_MILLIS,
        cancelToken: AtomicBoolean? = null,
    ): Result<Unit> =
        runScript(script, args, input, timeoutMillis, cancelToken).map { result ->
            if (result.exitCode != 0) {
                throw IllegalStateException(result.errorMessage("The elevated file operation failed."))
            }
        }

    private data class CommandResult(val exitCode: Int, val stdout: String, val stderr: String) {
        fun errorMessage(fallback: String): String =
            stderr.trim().ifBlank { stdout.trim() }.ifBlank { fallback }
    }

    private fun runScript(
        script: String,
        args: List<String>,
        input: ByteArray? = null,
        timeoutMillis: Long = COMMAND_TIMEOUT_MILLIS,
        cancelToken: AtomicBoolean? = null,
    ): Result<CommandResult> = runCatching {
        if (isRootActive()) {
            val shellCommand = "sh -c ${quote(script)} sh ${args.joinToString(" ", transform = ::quote)}"
            execute(arrayOf("su", "-c", shellCommand), input, timeoutMillis, cancelToken)
        } else {
            if (!runCatching { ShizukuHelper.hasPermission() }.getOrDefault(false)) {
                throw SecurityException("Root or Shizuku access is not available.")
            }
            executeShizuku(arrayOf("sh", "-c", script, "sh", *args.toTypedArray()), input, timeoutMillis, cancelToken)
        }
    }

    private fun checkRoot(): Boolean {
        val result = runCatching {
            execute(arrayOf("su", "-c", "id"), timeoutMillis = ROOT_PROBE_TIMEOUT_MILLIS)
        }.getOrNull() ?: return false
        return result.exitCode == 0 && result.stdout.contains("uid=0")
    }

    private fun executeShizuku(
        command: Array<String>,
        input: ByteArray?,
        timeoutMillis: Long = COMMAND_TIMEOUT_MILLIS,
        cancelToken: AtomicBoolean? = null,
    ): CommandResult =
        executeProcess(input, timeoutMillis, cancelToken) {
            shizukuProcessMethod.invoke(null, command, null, null) as? java.lang.Process
                ?: throw IllegalStateException("Shizuku did not start a shell process.")
        }

    private fun execute(
        command: Array<String>,
        input: ByteArray? = null,
        timeoutMillis: Long = COMMAND_TIMEOUT_MILLIS,
        cancelToken: AtomicBoolean? = null,
    ): CommandResult = executeProcess(input, timeoutMillis, cancelToken) { Runtime.getRuntime().exec(command) }

    private fun executeProcess(
        input: ByteArray?,
        timeoutMillis: Long,
        cancelToken: AtomicBoolean?,
        start: () -> java.lang.Process,
    ): CommandResult {
        val process = start()
        val output = ByteArrayOutputStream()
        val errorOutput = ByteArrayOutputStream()
        val exitCode = AtomicInteger(Int.MIN_VALUE)
        val reader = thread(isDaemon = true, name = "privileged-command-output") {
            runCatching { process.inputStream.use { stream -> stream.copyTo(output) } }
        }
        val errorReader = thread(isDaemon = true, name = "privileged-command-errors") {
            runCatching { process.errorStream.use { stream -> stream.copyTo(errorOutput) } }
        }
        val waiter = thread(isDaemon = true, name = "privileged-command-wait") {
            runCatching { exitCode.set(process.waitFor()) }
        }
        try {
            process.outputStream.use { stream ->
                input?.let {
                    stream.write(it)
                    stream.flush()
                }
            }
        } catch (error: Exception) {
            runCatching { process.destroy() }
            throw error
        }
        val deadlineNs = System.nanoTime() + timeoutMillis * 1_000_000L
        while (waiter.isAlive) {
            if (cancelToken != null && FileTransfer.isCancelled(cancelToken)) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) process.destroyForcibly()
                    else process.destroy()
                }
                waiter.join(500)
                reader.join(500)
                errorReader.join(500)
                throw InterruptedException("Cancelled")
            }
            val remainingMs = (deadlineNs - System.nanoTime()) / 1_000_000L
            if (remainingMs <= 0L) break
            waiter.join(minOf(150L, remainingMs))
        }
        if (waiter.isAlive || exitCode.get() == Int.MIN_VALUE) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) process.destroyForcibly()
                else process.destroy()
            }
            waiter.join(1_000)
            reader.join(1_000)
            errorReader.join(1_000)
            throw IllegalStateException("The elevated command timed out.")
        }
        reader.join(2_000)
        errorReader.join(2_000)
        return CommandResult(
            exitCode = exitCode.get(),
            stdout = String(output.toByteArray(), StandardCharsets.UTF_8),
            stderr = String(errorOutput.toByteArray(), StandardCharsets.UTF_8),
        )
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun InputStream.copyTo(output: ByteArrayOutputStream) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = read(buffer)
            if (count < 0) return
            output.write(buffer, 0, count)
        }
    }
}
