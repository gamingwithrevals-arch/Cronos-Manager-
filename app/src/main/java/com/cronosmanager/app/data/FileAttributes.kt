package com.cronosmanager.app.data

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.security.MessageDigest
import java.util.Locale

data class FileAttrSnapshot(
    val readOnly: Boolean,
    val canLockReadOnly: Boolean,
    val hasConfigBackup: Boolean,
    val backupTimestamp: Long,
)

sealed interface ReadOnlyResult {
    data class Applied(val readOnly: Boolean, val viaImmutable: Boolean = false) : ReadOnlyResult
    data class Failed(val message: String) : ReadOnlyResult
}

/**
 * Root-backed Read-Only / Immutable file lock + universal 1-tap Config Backup & Restore.
 *
 * Android 11+ shared storage (FUSE) and SAF providers block non-root chmod, so the Read-only
 * lock option is strictly gated on active Root access and targets the underlying ext4/f2fs
 * backing path (`/data/media/0/...`) with `chmod a-w` + `chattr +i` for true enforcement.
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
        return !fileName.contains('.') && sizeBytes in 1L..(512L * 1024L)
    }

    fun canUseReadOnlyLock(path: String): Boolean =
        !SafStorage.isSaf(path) && AppPrefs.rootAccessEnabled && PrivilegedFileAccess.isRootActive()

    /** Maps Android FUSE shared storage paths to their real ext4/f2fs backing path for Root chattr/chmod. */
    private fun rootBackingPath(path: String): String {
        val norm = path.trim()
        return when {
            norm.startsWith("/storage/emulated/") -> "/data/media/" + norm.removePrefix("/storage/emulated/")
            norm == "/sdcard" -> "/data/media/0"
            norm.startsWith("/sdcard/") -> "/data/media/0/" + norm.removePrefix("/sdcard/")
            else -> norm
        }
    }

    private fun isImmutableViaRoot(backingPath: String): Boolean {
        if (!PrivilegedFileAccess.isRootActive()) return false
        val quoted = "'" + backingPath.replace("'", "'\\''") + "'"
        val out = PrivilegedFileAccess.runElevatedShell("lsattr -d $quoted 2>/dev/null").getOrNull().orEmpty().trim()
        val attrs = out.substringBefore(' ', "")
        return attrs.contains('i')
    }

    fun isReadOnlyNow(path: String): Boolean {
        if (PrivilegedFileAccess.isRootActive()) {
            val backing = rootBackingPath(path)
            if (isImmutableViaRoot(backing)) return true
            val quoted = "'" + backing.replace("'", "'\\''") + "'"
            val modeOct = PrivilegedFileAccess.runElevatedShell("stat -c %a $quoted 2>/dev/null").getOrNull()?.trim()
            val ownerDigit = modeOct?.takeIf { it.length >= 3 }?.let { it[it.length - 3].digitToIntOrNull() }
            if (ownerDigit != null) return (ownerDigit and 2) == 0
        }
        return runCatching {
            (Os.stat(path).st_mode and OsConstants.S_IWUSR) == 0
        }.getOrElse {
            val f = File(path)
            f.exists() && !f.canWrite()
        }
    }

    fun inspect(context: Context, path: String, isDirectory: Boolean): FileAttrSnapshot {
        val backupFile = if (!isDirectory) backupFileFor(context, path) else null
        val hasBackup = backupFile?.isFile == true
        val backupTs = if (hasBackup) backupFile?.lastModified() ?: 0L else 0L
        val canLock = canUseReadOnlyLock(path)
        val ro = if (canLock) isReadOnlyNow(path) else false
        return FileAttrSnapshot(
            readOnly = ro,
            canLockReadOnly = canLock,
            hasConfigBackup = hasBackup,
            backupTimestamp = backupTs,
        )
    }

    fun setReadOnly(path: String, readOnly: Boolean): ReadOnlyResult {
        if (!canUseReadOnlyLock(path)) {
            return ReadOnlyResult.Failed("Root access is required to lock files read-only.")
        }
        val backing = rootBackingPath(path)
        val quoted = "'" + backing.replace("'", "'\\''") + "'"
        val cmd = if (readOnly) {
            "chmod a-w $quoted && (chattr +i $quoted 2>/dev/null || true)"
        } else {
            "(chattr -i $quoted 2>/dev/null || true) && chmod u+w $quoted"
        }
        val res = PrivilegedFileAccess.runElevatedShell(cmd)
        if (res.isFailure) {
            return ReadOnlyResult.Failed(res.exceptionOrNull()?.message ?: "Could not update file lock via Root.")
        }
        val nowRo = isReadOnlyNow(path)
        return if (nowRo == readOnly) {
            val imm = readOnly && isImmutableViaRoot(backing)
            ReadOnlyResult.Applied(readOnly = readOnly, viaImmutable = imm)
        } else {
            ReadOnlyResult.Failed("Filesystem refused the read-only attribute on this path.")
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
        if (canUseReadOnlyLock(path) && isReadOnlyNow(path)) {
            setReadOnly(path, false)
        }
        bak.inputStream().use { input ->
            dst.outputStream().use { output -> input.copyTo(output, 32 * 1024) }
        }
    }

    private fun backupFileFor(context: Context, path: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(path.toByteArray(Charsets.UTF_8))
        val key = digest.take(12).joinToString("") { "%02x".format(it) }
        return File(File(context.filesDir, "config-backups"), "$key.bak")
    }
}
