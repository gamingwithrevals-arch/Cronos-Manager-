package com.cronosmanager.app.data

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.security.MessageDigest
import java.util.Locale

data class FileAttrSnapshot(
    val readOnly: Boolean,
    val isSharedFuse: Boolean,
    val supportsChmod: Boolean,
    val hasConfigBackup: Boolean,
    val backupTimestamp: Long,
)

sealed interface ReadOnlyResult {
    data class Applied(val readOnly: Boolean, val viaImmutable: Boolean = false) : ReadOnlyResult
    data class FuseBlocked(val message: String) : ReadOnlyResult
    data class Failed(val message: String) : ReadOnlyResult
}

/**
 * Verified Read-Only attribute manager + 1-tap Config Backup/Restore for game .ini/.cfg files.
 *
 * Unlike naive chmod toggles, every write-bit change is immediately re-verified via Os.stat()
 * so Android 11+ FUSE shared storage (/storage/emulated/0) never fakes a read-only state.
 * Works natively on Linux/ext4 paths (Winlator/Bannerlator/GameHub Wine drive_c, Termux,
 * Android/data via Shizuku/Root) and supports optional Root `chattr +i` immutable locking.
 */
object FileAttributes {
    private val CONFIG_EXTS = setOf(
        "ini", "cfg", "conf", "config", "json", "xml", "reg", "txt",
        "toml", "yaml", "yml", "properties", "prop", "inf", "env", "vdf",
    )

    fun isLikelyConfig(fileName: String, sizeBytes: Long): Boolean {
        if (sizeBytes > 4L * 1024L * 1024L) return false
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in CONFIG_EXTS) return true
        // Extensionless game config files (e.g. ENGINESETTINGS, settings, options)
        return !fileName.contains('.') && sizeBytes in 1L..(512L * 1024L)
    }

    fun isSharedStoragePath(path: String): Boolean {
        val norm = path.trim()
        return norm.startsWith("/storage/emulated/") || norm.startsWith("/sdcard/")
    }

    fun isReadOnlyNow(path: String): Boolean = runCatching {
        (Os.stat(path).st_mode and OsConstants.S_IWUSR) == 0
    }.getOrElse {
        val f = File(path)
        f.exists() && !f.canWrite()
    }

    fun inspect(context: Context, path: String, isDirectory: Boolean): FileAttrSnapshot {
        val backupFile = if (!isDirectory) backupFileFor(context, path) else null
        val hasBackup = backupFile?.isFile == true
        val backupTs = if (hasBackup) backupFile?.lastModified() ?: 0L else 0L
        val ro = isReadOnlyNow(path)
        val fuse = isSharedStoragePath(path)
        return FileAttrSnapshot(
            readOnly = ro,
            isSharedFuse = fuse,
            supportsChmod = !SafStorage.isSaf(path),
            hasConfigBackup = hasBackup,
            backupTimestamp = backupTs,
        )
    }

    fun setReadOnly(path: String, readOnly: Boolean): ReadOnlyResult {
        if (SafStorage.isSaf(path)) {
            return ReadOnlyResult.Failed("Mounted app storage does not expose POSIX write permissions.")
        }
        val file = File(path)
        // Step 1: Try direct POSIX Os.chmod (works natively in ext4/container/app-private storage)
        val directTried = runCatching {
            val mode = Os.stat(path).st_mode
            val writeBits = OsConstants.S_IWUSR or OsConstants.S_IWGRP or OsConstants.S_IWOTH
            val newMode = if (readOnly) mode and writeBits.inv() else mode or OsConstants.S_IWUSR
            Os.chmod(path, newMode)
            true
        }.getOrElse {
            runCatching { file.setWritable(!readOnly, true) }.getOrDefault(false)
        }

        if (directTried && isReadOnlyNow(path) == readOnly) {
            return ReadOnlyResult.Applied(readOnly)
        }

        // Step 2: If Shizuku or Root is active, apply via elevated shell (+ chattr +i on Root when locking)
        if (PrivilegedFileAccess.canUseElevatedAccess()) {
            val quoted = "'" + path.replace("'", "'\\''") + "'"
            val cmd = if (readOnly) {
                if (PrivilegedFileAccess.isRootActive()) {
                    "chmod a-w $quoted && (chattr +i $quoted 2>/dev/null || true)"
                } else {
                    "chmod a-w $quoted"
                }
            } else {
                if (PrivilegedFileAccess.isRootActive()) {
                    "(chattr -i $quoted 2>/dev/null || true) && chmod u+w $quoted"
                } else {
                    "chmod u+w $quoted"
                }
            }
            val elevated = PrivilegedFileAccess.runElevatedShell(cmd)
            if (elevated.isSuccess) {
                val nowRo = isReadOnlyNow(path)
                if (nowRo == readOnly) {
                    return ReadOnlyResult.Applied(readOnly, viaImmutable = PrivilegedFileAccess.isRootActive() && readOnly)
                }
            }
        }

        // Step 3: Honest FUSE feedback — never fake an ON switch!
        return if (isSharedStoragePath(path)) {
            ReadOnlyResult.FuseBlocked(
                "Android's shared storage (FUSE) blocks chmod without Root. Read-only works inside Linux/container folders — use Save Config Backup below to protect this file here.",
            )
        } else {
            ReadOnlyResult.Failed("Could not change Read-only permission on this file.")
        }
    }

    fun saveConfigBackup(context: Context, path: String): Result<File> = runCatching {
        val src = File(path)
        if (!src.isFile || !src.canRead()) throw IllegalStateException("File cannot be read.")
        if (src.length() > 4L * 1024L * 1024L) throw IllegalStateException("Config backup supports files up to 4 MB.")
        val dst = backupFileFor(context, path)
        dst.parentFile?.mkdirs()
        src.inputStream().use { input ->
            dst.outputStream().use { output -> input.copyTo(output, 32 * 1024) }
        }
        dst
    }

    fun restoreConfigBackup(context: Context, path: String): Result<Unit> = runCatching {
        val bak = backupFileFor(context, path)
        if (!bak.isFile) throw IllegalStateException("No saved backup found for this file.")
        val dst = File(path)
        if (isReadOnlyNow(path)) {
            setReadOnly(path, false)
        }
        bak.inputStream().use { input ->
            dst.outputStream().use { output -> input.copyTo(output, 32 * 1024) }
        }
    }

    fun deleteConfigBackup(context: Context, path: String) {
        runCatching { backupFileFor(context, path).delete() }
    }

    private fun backupFileFor(context: Context, path: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray(Charsets.UTF_8))
        val key = digest.take(12).joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, "config-backups"), "$key.bak")
    }
}
