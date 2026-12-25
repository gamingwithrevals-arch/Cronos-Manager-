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
    val safe = bytes.coerceAtLeast(0L)
    if (safe < 1024L) return "$safe B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = safe.toDouble()
    var unit = -1
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    if (value >= 1023.5 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (value >= 100.0) {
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
        lower.endsWith(".rar") || lower.endsWith(".pkg") || lower.endsWith(".dmg") ||
        lower.endsWith(".iso") || lower.endsWith(".z01")
    ) {
        return true
    }
    val tail = lower.substringAfterLast('.', "")
    return tail.length == 3 && tail.all { it.isDigit() }
}

/** Fast magic-byte check to verify whether a local file is actually a supported archive container. */
fun hasArchiveSignature(file: File): Boolean = runCatching {
    if (!file.isFile || !file.canRead() || file.length() < 4L) return@runCatching false
    val head = ByteArray(512)
    val n = FileInputStream(file).use { it.read(head) }
    if (n < 4) return@runCatching false
    fun b(i: Int) = head[i].toInt() and 0xFF
    // ZIP (PK / PK / PK)
    if (b(0) == 0x50 && b(1) == 0x4B && (b(2) == 0x03 || b(2) == 0x05 || b(2) == 0x07)) return@runCatching true
    // 7z (37 7A BC AF 27 1C)
    if (n >= 6 && b(0) == 0x37 && b(1) == 0x7A && b(2) == 0xBC && b(3) == 0xAF && b(4) == 0x27 && b(5) == 0x1C) return@runCatching true
    // RAR4 / RAR5 (Rar!)
    if (n >= 6 && b(0) == 0x52 && b(1) == 0x61 && b(2) == 0x72 && b(3) == 0x21 && b(4) == 0x1A && b(5) == 0x07) return@runCatching true
    // GZIP (1F 8B)
    if (b(0) == 0x1F && b(1) == 0x8B) return@runCatching true
    // BZIP2 (BZh)
    if (b(0) == 0x42 && b(1) == 0x5A && b(2) == 0x68) return@runCatching true
    // XZ (FD 37 7A 58 5A 00)
    if (n >= 6 && b(0) == 0xFD && b(1) == 0x37 && b(2) == 0x7A && b(3) == 0x58 && b(4) == 0x5A && b(5) == 0x00) return@runCatching true
    // ZSTD (28 B5 2F FD)
    if (b(0) == 0x28 && b(1) == 0xB5 && b(2) == 0x2F && b(3) == 0xFD) return@runCatching true
    // XAR / macOS PKG (xar!)
    if (b(0) == 0x78 && b(1) == 0x61 && b(2) == 0x72 && b(3) == 0x21) return@runCatching true
    // PS4 PKG (CNT)
    if (b(0) == 0x7F && b(1) == 0x43 && b(2) == 0x4E && b(3) == 0x54) return@runCatching true
    // TAR ("ustar" at offset 257)
    if (n >= 262 && head[257] == 'u'.code.toByte() && head[258] == 's'.code.toByte() &&
        head[259] == 't'.code.toByte() && head[260] == 'a'.code.toByte() && head[261] == 'r'.code.toByte()
    ) return@runCatching true
    // ISO 9660 ("CD001" at 0x8001) or Apple DMG ("koly" in last 512 bytes)
    val lower = file.name.lowercase(Locale.US)
    if (lower.endsWith(".iso") && file.length() >= 0x8006L) {
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(0x8001L)
            val sig = ByteArray(5)
            raf.readFully(sig)
            if (String(sig, Charsets.US_ASCII) == "CD001") return@runCatching true
        }
    }
    if (lower.endsWith(".dmg") && file.length() >= 512L) {
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(file.length() - 512L)
            val sig = ByteArray(4)
            raf.readFully(sig)
            if (String(sig, Charsets.US_ASCII) == "koly") return@runCatching true
        }
    }
    false
}.getOrDefault(false)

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
