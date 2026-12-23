package com.cronosmanager.app.util

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.CRC32

data class FileChecksums(
    val md5: String,
    val sha1: String,
    val sha256: String,
    val crc32: String,
)

fun computeFileChecksums(file: File): FileChecksums? {
    if (!file.isFile || !file.canRead()) return null
    val md5 = MessageDigest.getInstance("MD5")
    val sha1 = MessageDigest.getInstance("SHA-1")
    val sha256 = MessageDigest.getInstance("SHA-256")
    val crc32 = CRC32()
    val buffer = ByteArray(256 * 1024)

    FileInputStream(file).use { input ->
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            md5.update(buffer, 0, read)
            sha1.update(buffer, 0, read)
            sha256.update(buffer, 0, read)
            crc32.update(buffer, 0, read)
        }
    }

    return FileChecksums(
        md5 = md5.digest().toHex(),
        sha1 = sha1.digest().toHex(),
        sha256 = sha256.digest().toHex(),
        crc32 = String.format(Locale.US, "%08x", crc32.value),
    )
}

private fun ByteArray.toHex(): String {
    val out = CharArray(size * 2)
    val digits = "0123456789abcdef"
    for (i in indices) {
        val v = this[i].toInt() and 0xff
        out[i * 2] = digits[v ushr 4]
        out[i * 2 + 1] = digits[v and 0x0f]
    }
    return String(out)
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unit = -1
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (value >= 100) {
        String.format(Locale.US, "%.0f %s", value, units[unit])
    } else {
        String.format(Locale.US, "%.1f %s", value, units[unit])
    }
}

fun formatSpeed(bytesPerSecond: Double): String {
    if (bytesPerSecond <= 0.0 || !bytesPerSecond.isFinite()) return "--"
    return "${formatBytes(bytesPerSecond.toLong())}/s"
}

fun formatDuration(seconds: Long): String {
    if (seconds <= 0 || seconds == Long.MAX_VALUE) return "--"
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return when {
        hours > 0 -> "${hours}h ${minutes}m"
        minutes > 0 -> "${minutes}m ${secs}s"
        else -> "${secs}s"
    }
}

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM, HH:mm")

fun formatTime(millis: Long?): String {
    if (millis == null || millis <= 0) return ""
    return Instant.ofEpochMilli(millis)
        .atZone(ZoneId.systemDefault())
        .format(TIME_FORMATTER)
}

fun fileName(path: String): String = path.substringAfterLast('/').ifEmpty { path }

fun formatPercent(fraction: Float): String =
    String.format(Locale.US, "%d%%", (fraction.coerceIn(0f, 1f) * 100).toInt())

fun formatCount(value: Int): String =
    String.format(Locale.US, "%,d", value)

fun formatRatio(done: Long, total: Long): String =
    "${formatBytes(done)} / ${formatBytes(total)}"

fun prettyFormat(format: String): String = when (format.lowercase()) {
    "zip" -> "ZIP"
    "zip-split" -> "SPLIT ZIP"
    "7z" -> "7Z"
    "tar" -> "TAR"
    "tar.gz", "tgz" -> "TAR.GZ"
    "tar.xz", "txz" -> "TAR.XZ"
    "tar.zst", "tzst" -> "TAR.ZST"
    "tar.bz2", "tbz2", "tbz" -> "TAR.BZ2"
    "rar" -> "RAR"
    "pkg" -> "PKG"
    "dmg" -> "DMG"
    "iso" -> "ISO"
    else -> format.uppercase(Locale.US)
}

fun isArchive(name: String): Boolean {
    val lower = name.lowercase(Locale.US)
    if (lower.endsWith(".zip") || lower.endsWith(".7z") || lower.endsWith(".tar") ||
        lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".tar.xz") ||
        lower.endsWith(".txz") || lower.endsWith(".tar.zst") || lower.endsWith(".tzst") ||
        lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".tbz") ||
        lower.endsWith(".rar") || lower.endsWith(".pkg") || lower.endsWith(".dmg") || lower.endsWith(".iso") || lower.endsWith(".z01") ||
        lower.endsWith(".exe")
    ) {
        return true
    }
    val tail = lower.substringAfterLast('.', "")
    return tail.length == 3 && tail.all { it.isDigit() }
}

/** Exponential moving-average speed smoother for jitter-free extraction/compression ETAs. */
class RollingEta(private val alpha: Double = 0.28) {
    private var lastBytes: Long = -1L
    private var lastAtMs: Long = 0L
    private var emaSpeed: Double = 0.0

    fun reset(nowMs: Long = 0L) {
        lastBytes = -1L
        lastAtMs = nowMs
        emaSpeed = 0.0
    }

    fun update(doneBytes: Long, nowMs: Long = System.currentTimeMillis()): Double {
        if (lastBytes < 0L || doneBytes < lastBytes) {
            lastBytes = doneBytes
            lastAtMs = nowMs
            return emaSpeed
        }
        val dtMs = nowMs - lastAtMs
        if (dtMs < 220L) return emaSpeed
        val delta = (doneBytes - lastBytes).coerceAtLeast(0L)
        val instant = delta.toDouble() * 1000.0 / dtMs.toDouble()
        emaSpeed = if (emaSpeed <= 0.0) instant else (alpha * instant) + ((1.0 - alpha) * emaSpeed)
        lastBytes = doneBytes
        lastAtMs = nowMs
        return emaSpeed
    }
}
