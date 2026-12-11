package com.cronoszip.app.data

import android.util.Base64
import java.io.ByteArrayOutputStream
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
    private const val ROOT_PROBE_TIMEOUT_MILLIS = 8_000L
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

    fun supports(path: String): Boolean = needsElevatedListing(path)

    fun list(path: String, options: ListOptions): List<FileItem>? {
        if (!needsElevatedListing(path)) return null
        val script = """
            dir=${'$'}1
            cd "${'$'}dir" 2>/dev/null || { echo "Cannot open directory: ${'$'}dir" >&2; exit 2; }
            err=${'$'}(ls -1A 2>&1 >/dev/null)
            code=${'$'}?
            if [ "${'$'}code" -ne 0 ]; then
                printf '%s\n' "${'$'}err" >&2
                exit "${'$'}code"
            fi
            ls -1A | while IFS= read -r name; do
                [ -n "${'$'}name" ] || continue
                if [ -d "${'$'}name" ]; then kind=d; else kind=f; fi
                meta=${'$'}(stat -c '%s	%Y' "${'$'}name" 2>/dev/null) || meta="0	0"
                printf '%s\t%s\t%s\n' "${'$'}kind" "${'$'}meta" "${'$'}name"
            done
        """.trimIndent()
        val result = runScript(script, listOf(path)).getOrElse { error ->
            val message = error.message ?: "Elevated directory listing failed."
            FileListing.recordError(message)
            throw IllegalStateException(message, error)
        }
        if (result.exitCode != 0) {
            val raw = result.errorMessage("Elevated directory listing failed.")
            val message = if (raw.contains("Permission denied", ignoreCase = true) && !isRootActive()) {
                "Permission denied: this system folder requires Root (su). With Shizuku, open /storage/emulated/0/Android/data or /Android/obb."
            } else {
                raw
            }
            FileListing.recordError(message)
            throw IllegalStateException(message)
        }

        FileListing.recordError(null)
        return result.stdout.lineSequence()
            .mapNotNull { line ->
                val fields = line.split('\t', limit = 4)
                if (fields.size != 4) return@mapNotNull null
                val name = fields[3].takeIf(String::isNotEmpty) ?: return@mapNotNull null
                if (!options.showHidden && name.startsWith(".")) return@mapNotNull null
                val directory = fields[0] == "d"
                FileItem(
                    name = name,
                    path = if (path == "/") "/$name" else "${path.trimEnd('/')}/$name",
                    directory = directory,
                    size = if (directory) 0L else fields[1].toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                    modified = (fields[2].toLongOrNull() ?: 0L) * 1000L,
                    archive = !directory && com.cronoszip.app.util.isArchive(name),
                )
            }
            .let { FileSort.sort(it.toList(), options.sort, options.descending) }
    }
    fun createFolder(path: String): Result<Unit> = runScriptResult(
        "mkdir \"${'$'}1\"",
        listOf(path),
    )

    fun createFile(path: String): Result<Unit> = runScriptResult(
        "set -C; : > \"${'$'}1\"",
        listOf(path),
    )

    fun rename(source: String, target: String): Result<Unit> = runScriptResult(
        "if [ -e \"${'$'}2\" ] || [ -L \"${'$'}2\" ]; then echo 'A file with that name already exists.' >&2; exit 4; fi; mv \"${'$'}1\" \"${'$'}2\"",
        listOf(source, target),
    )

    fun delete(path: String): Result<Unit> = runScriptResult(
        "rm -rf \"${'$'}1\"",
        listOf(path),
    )

    fun read(path: String): Result<ByteArray> = runScript(
        "base64 \"${'$'}1\"",
        listOf(path),
    ).map { result ->
        if (result.exitCode != 0) throw IllegalStateException(result.errorMessage("Could not read the file."))
        Base64.decode(result.stdout.trim(), Base64.DEFAULT)
    }

    fun readRange(path: String, offset: Long, length: Int): Result<ByteArray> =
        runScript(
            "dd if=\"${'$'}1\" bs=262144 skip=${'$'}(( ${'$'}2 / 262144 )) count=${'$'}(( (${'$'}3 + 262143) / 262144 )) 2>/dev/null | head -c \"${'$'}3\" | base64",
            listOf(path, offset.toString(), length.toString()),
        ).map { result ->
            if (result.exitCode != 0) throw IllegalStateException(result.errorMessage("Could not read this file."))
            Base64.decode(result.stdout.trim(), Base64.DEFAULT)
        }

    fun write(path: String, content: ByteArray): Result<Unit> =
        runScriptResult("cat > \"${'$'}1\"", listOf(path), content)

    fun transfer(
        kind: TransferKind,
        source: String,
        destinationDirectory: String?,
        policy: ConflictPolicy,
    ): Result<Boolean> {
        val script = """
            src=${'$'}1
            dest=${'$'}2
            action=${'$'}3
            policy=${'$'}4
            name=${'$'}{src##*/}
            target="${'$'}dest/${'$'}name"
            if [ -e "${'$'}target" ] || [ -L "${'$'}target" ]; then
                case "${'$'}policy" in
                    skip) exit 0 ;;
                    replace) rm -rf "${'$'}target" ;;
                    keep)
                        dot=${'$'}{name##*.}
                        if [ "${'$'}dot" != "${'$'}name" ]; then base=${'$'}{name%.*}; ext=".${'$'}dot"
                        else base=${'$'}name; ext=; fi
                        index=1
                        while [ -e "${'$'}target" ] || [ -L "${'$'}target" ]; do
                            target="${'$'}dest/${'$'}base (${'$'}index)${'$'}ext"
                            index=${'$'}((index + 1))
                        done
                        ;;
                    merge)
                        if [ -d "${'$'}src" ] && [ -d "${'$'}target" ]; then
                            cp -R "${'$'}src"/. "${'$'}target"/ || exit 3
                            if [ "${'$'}action" = move ]; then rm -rf "${'$'}src" || exit 4; fi
                            exit 0
                        fi
                        rm -rf "${'$'}target"
                        ;;
                esac
            fi
            if [ "${'$'}action" = move ]; then mv "${'$'}src" "${'$'}target"
            else cp -R "${'$'}src" "${'$'}target"; fi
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
        ).map { result ->
            if (result.exitCode != 0) throw IllegalStateException(result.errorMessage("The file operation failed."))
            true
        }
    }

    private fun runScriptResult(script: String, args: List<String>, input: ByteArray? = null): Result<Unit> =
        runScript(script, args, input).map { result ->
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
    ): Result<CommandResult> = runCatching {
        if (isRootActive()) {
            val shellCommand = "sh -c ${quote(script)} sh ${args.joinToString(" ", transform = ::quote)}"
            execute(arrayOf("su", "-c", shellCommand), input)
        } else {
            if (!runCatching { ShizukuHelper.hasPermission() }.getOrDefault(false)) {
                throw SecurityException("Root or Shizuku access is not available.")
            }
            executeShizuku(arrayOf("sh", "-c", script, "sh", *args.toTypedArray()), input)
        }
    }

    private fun checkRoot(): Boolean {
        val result = runCatching {
            execute(arrayOf("su", "-c", "id"), timeoutMillis = ROOT_PROBE_TIMEOUT_MILLIS)
        }.getOrNull() ?: return false
        return result.exitCode == 0 && result.stdout.contains("uid=0")
    }

    private fun executeShizuku(command: Array<String>, input: ByteArray?): CommandResult =
        executeProcess(input, COMMAND_TIMEOUT_MILLIS) {
            shizukuProcessMethod.invoke(null, command, null, null) as? java.lang.Process
                ?: throw IllegalStateException("Shizuku did not start a shell process.")
        }

    private fun execute(
        command: Array<String>,
        input: ByteArray? = null,
        timeoutMillis: Long = COMMAND_TIMEOUT_MILLIS,
    ): CommandResult = executeProcess(input, timeoutMillis) { Runtime.getRuntime().exec(command) }

    private fun executeProcess(
        input: ByteArray?,
        timeoutMillis: Long,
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
        waiter.join(timeoutMillis)
        if (waiter.isAlive || exitCode.get() == Int.MIN_VALUE) {
            runCatching { process.destroy() }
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
