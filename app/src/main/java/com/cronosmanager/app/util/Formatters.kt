package com.cronosmanager.app.util

import java.util.concurrent.ConcurrentHashMap
import java.nio.channels.FileChannel
import java.nio.ByteBuffer
import java.io.RandomAccessFile
import java.io.InputStream
import android.net.Uri
import android.content.Context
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

fun formatCount(value: Int): String =
    String.format(Locale.US, "%,d", value)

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

private val DEDICATED_ZIP_CONTAINER_EXTS = setOf(
    "apk", "xapk", "apks", "apkm", "aab",
    "docx", "docm", "dotx", "dotm",
    "xlsx", "xlsm", "xltx", "xltm",
    "pptx", "pptm", "ppsx", "ppsm", "potx",
    "odt", "ott", "fodt",
    "ods", "ots", "fods",
    "odp", "otp", "fodp",
    "epub", "jar", "aar",
)

private val MISNAMED_ARCHIVE_EXTS = setOf(
    "com", "bin", "dat", "part", "tmp", "download", "crdownload", "archive",
)

private const val ARCHIVE_SIG_CACHE_MAX = 256
private const val ARCHIVE_SIG_NONE_SENTINEL = ""
private val archiveSigCache = ConcurrentHashMap<String, String>()

fun clearArchiveSignatureCache() {
    archiveSigCache.clear()
}

/**
 * Formats that use ZIP internally but have dedicated viewers/installers (APK, XAPK, AAB,
 * Office documents, OpenDocument, EPUB) and must NOT be hijacked into Archive Viewer on tap.
 */
fun isDedicatedZipContainer(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
    return name.contains('.') && ext in DEDICATED_ZIP_CONTAINER_EXTS
}

/** Extensions (like browser-truncated `.com` URLs or extensionless files) commonly holding misnamed archives. */
fun isPotentialMisnamedArchive(name: String): Boolean {
    if (!name.contains('.')) return true
    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
    return ext in MISNAMED_ARCHIVE_EXTS
}

/** Loops [InputStream.read] until [buf] is filled or EOF so chunked SAF/pipe streams never short-read. */
fun readFullyUpTo(input: InputStream, buf: ByteArray): Int {
    var total = 0
    while (total < buf.size) {
        val n = input.read(buf, total, buf.size - total)
        if (n <= 0) break
        total += n
    }
    return total
}

private fun readChannelAt(channel: FileChannel, offset: Long, buf: ByteArray): Boolean {
    if (offset < 0L) return false
    val bb = ByteBuffer.wrap(buf)
    var pos = offset
    while (bb.hasRemaining()) {
        val n = channel.read(bb, pos)
        if (n <= 0) return false
        pos += n
    }
    return true
}

/**
 * Spec-validated magic-byte classifier for the leading 512 bytes of any file or stream.
 * Validates exact signature bytes, structural header fields, and minimum file lengths to avoid
 * false positives on random or truncated binary files.
 */
fun detectArchiveHeaderBytes(
    head: ByteArray,
    length: Int = head.size,
    totalFileLength: Long = -1L,
): String? {
    val available = minOf(length, head.size)
    if (available < 4) return null
    val effectiveLen = if (totalFileLength >= 0L) totalFileLength else available.toLong()
    fun b(i: Int) = head[i].toInt() and 0xFF
    fun u16be(i: Int) = (b(i) shl 8) or b(i + 1)

    // ZIP: local header (50 4B 03 04, >= 30B), empty EOCD (50 4B 05 06, >= 22B), or split marker (50 4B 07 08)
    if (b(0) == 0x50 && b(1) == 0x4B) {
        if (b(2) == 0x03 && b(3) == 0x04 && effectiveLen >= 30L) return "ZIP"
        if (b(2) == 0x05 && b(3) == 0x06 && effectiveLen >= 22L) return "ZIP"
        if (b(2) == 0x07 && b(3) == 0x08 && available >= 8 &&
            b(4) == 0x50 && b(5) == 0x4B && b(6) == 0x03 && b(7) == 0x04 && effectiveLen >= 34L
        ) return "ZIP"
    }

    // RAR5 (52 61 72 21 1A 07 01 00, >= 20B) & RAR4 (52 61 72 21 1A 07 00, >= 20B)
    if (available >= 7 &&
        b(0) == 0x52 && b(1) == 0x61 && b(2) == 0x72 && b(3) == 0x21 &&
        b(4) == 0x1A && b(5) == 0x07 && effectiveLen >= 20L
    ) {
        if (b(6) == 0x00) return "RAR"
        if (available >= 8 && b(6) == 0x01 && b(7) == 0x00) return "RAR"
    }

    // 7z (37 7A BC AF 27 1C, 32-byte signature header minimum)
    if (available >= 6 &&
        b(0) == 0x37 && b(1) == 0x7A && b(2) == 0xBC && b(3) == 0xAF &&
        b(4) == 0x27 && b(5) == 0x1C && effectiveLen >= 32L
    ) return "7Z"

    // GZIP (RFC 1952: 1F 8B, CM=0x08 Deflate, reserved FLG bits 0xE0 == 0, >= 18B)
    if (available >= 10 &&
        b(0) == 0x1F && b(1) == 0x8B && b(2) == 0x08 &&
        (b(3) and 0xE0) == 0 && effectiveLen >= 18L
    ) return "GZIP"

    // BZIP2 ("BZh" + blocksize '1'..'9' + pi block magic or sqrt(pi) EOS magic, >= 14B)
    if (available >= 10 &&
        b(0) == 0x42 && b(1) == 0x5A && b(2) == 0x68 && b(3) in 0x31..0x39 &&
        effectiveLen >= 14L
    ) {
        val isBlock = b(4) == 0x31 && b(5) == 0x41 && b(6) == 0x59 &&
            b(7) == 0x26 && b(8) == 0x53 && b(9) == 0x59
        val isEos = b(4) == 0x17 && b(5) == 0x72 && b(6) == 0x45 &&
            b(7) == 0x38 && b(8) == 0x50 && b(9) == 0x90
        if (isBlock || isEos) return "BZIP2"
    }

    // XZ (FD 37 7A 58 5A 00, >= 24B stream header + footer)
    if (available >= 12 &&
        b(0) == 0xFD && b(1) == 0x37 && b(2) == 0x7A && b(3) == 0x58 &&
        b(4) == 0x5A && b(5) == 0x00 && effectiveLen >= 24L
    ) return "XZ"

    // ZSTD (28 B5 2F FD) or skippable frame (50..5F 2A 4D 18), >= 8B
    if (available >= 8 && effectiveLen >= 8L) {
        val isZstd = b(0) == 0x28 && b(1) == 0xB5 && b(2) == 0x2F && b(3) == 0xFD
        val isSkippable = b(0) in 0x50..0x5F && b(1) == 0x2A && b(2) == 0x4D && b(3) == 0x18
        if (isZstd || isSkippable) return "ZSTD"
    }

    // XAR / macOS PKG ("xar!", headerSize >= 28, version == 1, >= 28B)
    if (available >= 8 &&
        b(0) == 0x78 && b(1) == 0x61 && b(2) == 0x72 && b(3) == 0x21 &&
        u16be(4) >= 28 && u16be(6) == 1 && effectiveLen >= 28L
    ) return "XAR"

    // PS4 PKG (\x7F CNT, >= 64B)
    if (b(0) == 0x7F && b(1) == 0x43 && b(2) == 0x4E && b(3) == 0x54 && effectiveLen >= 64L) {
        return "PKG"
    }

    // POSIX TAR ("ustar" at offset 257, >= 512B)
    if (available >= 263 && effectiveLen >= 512L &&
        head[257] == 'u'.code.toByte() && head[258] == 's'.code.toByte() &&
        head[259] == 't'.code.toByte() && head[260] == 'a'.code.toByte() &&
        head[261] == 'r'.code.toByte()
    ) return "TAR"

    return null
}

private fun detectChannelDeepSignature(
    channel: FileChannel,
    len: Long,
    checkIso: Boolean,
    checkDmg: Boolean,
    checkSfx: Boolean,
): String? {
    // Apple DMG UDIF checked before ISO so hybrid macOS DMG+ISO images always route to DmgArchiveEngine
    if (checkDmg && len >= 512L) {
        val koly = ByteArray(12)
        if (readChannelAt(channel, len - 512L, koly) &&
            koly[0] == 'k'.code.toByte() && koly[1] == 'o'.code.toByte() &&
            koly[2] == 'l'.code.toByte() && koly[3] == 'y'.code.toByte()
        ) {
            val ver = ((koly[4].toInt() and 0xFF) shl 24) or
                ((koly[5].toInt() and 0xFF) shl 16) or
                ((koly[6].toInt() and 0xFF) shl 8) or
                (koly[7].toInt() and 0xFF)
            val hdrSize = ((koly[8].toInt() and 0xFF) shl 24) or
                ((koly[9].toInt() and 0xFF) shl 16) or
                ((koly[10].toInt() and 0xFF) shl 8) or
                (koly[11].toInt() and 0xFF)
            if (ver == 4 && hdrSize == 512) return "DMG"
        }
    }

    // ISO 9660: "CD001" + version 0x01 at sector 16, 17, or 18 (matches Rust archive/mod.rs)
    if (checkIso && len >= 0x8006L) {
        val sig = ByteArray(6)
        for (off in longArrayOf(0x8001L, 0x8801L, 0x9001L)) {
            if (len >= off + 6L && readChannelAt(channel, off, sig) &&
                sig[0] == 'C'.code.toByte() && sig[1] == 'D'.code.toByte() &&
                sig[2] == '0'.code.toByte() && sig[3] == '0'.code.toByte() &&
                sig[4] == '1'.code.toByte() && sig[5] == 0x01.toByte()
            ) {
                return "ISO"
            }
        }
    }

    // Self-extracting ZIP: valid EOCD at tail + verified Central Directory header (PK\x01\x02)
    if (checkSfx && len >= 22L) {
        val tailLen = minOf(len, 65_558L).toInt()
        val tailStart = len - tailLen
        val tail = ByteArray(tailLen)
        if (readChannelAt(channel, tailStart, tail)) {
            fun u16le(at: Int) = (tail[at].toInt() and 0xFF) or ((tail[at + 1].toInt() and 0xFF) shl 8)
            fun u32le(at: Int): Long =
                (tail[at].toLong() and 0xFFL) or
                    ((tail[at + 1].toLong() and 0xFFL) shl 8) or
                    ((tail[at + 2].toLong() and 0xFFL) shl 16) or
                    ((tail[at + 3].toLong() and 0xFFL) shl 24)

            for (i in tailLen - 22 downTo 0) {
                if (tail[i] == 0x50.toByte() &&
                    tail[i + 1] == 0x4B.toByte() &&
                    tail[i + 2] == 0x05.toByte() &&
                    tail[i + 3] == 0x06.toByte()
                ) {
                    val commentLen = u16le(i + 20)
                    if (i + 22 + commentLen != tailLen) continue
                    val diskNum = u16le(i + 4)
                    val cdDisk = u16le(i + 6)
                    val cdEntries = u16le(i + 10)
                    val cdSize = u32le(i + 12)
                    val cdOffset = u32le(i + 16)
                    val eocdAbs = tailStart + i
                    val isZip64 = cdSize == 0xFFFF_FFFFL || cdOffset == 0xFFFF_FFFFL ||
                        diskNum == 0xFFFF || cdEntries == 0xFFFF
                    if (isZip64) {
                        // Verify ZIP64 EOCD Locator ("PK\x06\x07") immediately before EOCD
                        if (i >= 20 &&
                            tail[i - 20] == 0x50.toByte() && tail[i - 19] == 0x4B.toByte() &&
                            tail[i - 18] == 0x06.toByte() && tail[i - 17] == 0x07.toByte()
                        ) {
                            return "SFX ZIP"
                        }
                        continue
                    }
                    if (diskNum != 0 || cdDisk != 0) continue
                    if (cdSize > eocdAbs || cdOffset + cdSize > eocdAbs) continue
                    if (cdEntries == 0 && cdSize == 0L) return "SFX ZIP"
                    if (cdEntries > 0 && cdSize >= 46L) {
                        val cdActualStart = eocdAbs - cdSize
                        val cdSig = ByteArray(4)
                        if (readChannelAt(channel, cdActualStart, cdSig) &&
                            cdSig[0] == 0x50.toByte() && cdSig[1] == 0x4B.toByte() &&
                            cdSig[2] == 0x01.toByte() && cdSig[3] == 0x02.toByte()
                        ) {
                            return "SFX ZIP"
                        }
                    }
                }
            }
        }
    }
    return null
}

/** Pure sequential stream detector for non-seekable streams (reads at most 512 bytes, never buffers whole file). */
fun detectArchiveFromStream(input: InputStream, totalFileLength: Long = -1L): String? = runCatching {
    val head = ByteArray(512)
    val n = readFullyUpTo(input, head)
    detectArchiveHeaderBytes(head, n, totalFileLength)
}.getOrNull()

/**
 * Single-source-of-truth magic-byte detector for local files (Internal, SD, USB OTG).
 * Uses bounded metadata-keyed caching and reads only small header/tail slices (never full file).
 */
fun detectArchiveSignature(
    file: File,
    allowSfx: Boolean = true,
    allowDeep: Boolean = false,
): String? = runCatching {
    if (!file.isFile || !file.canRead()) return@runCatching null
    val len = file.length()
    if (len < 4L) return@runCatching null

    val lower = file.name.lowercase(Locale.US)
    val checkDeep = allowDeep || isPotentialMisnamedArchive(file.name)
    val checkIso = checkDeep || lower.endsWith(".iso")
    val checkDmg = checkDeep || lower.endsWith(".dmg")
    val checkSfx = allowSfx && (checkDeep || lower.endsWith(".exe"))

    val cacheKey = "${file.absolutePath}|$len|${file.lastModified()}|$checkIso|$checkDmg|$checkSfx"
    archiveSigCache[cacheKey]?.let { cached ->
        return@runCatching cached.ifEmpty { null }
    }

    val detected = RandomAccessFile(file, "r").use { raf ->
        val ch = raf.channel
        val head = ByteArray(minOf(len, 512L).toInt())
        val n = if (readChannelAt(ch, 0L, head)) head.size else 0
        detectArchiveHeaderBytes(head, n, len)
            ?: detectChannelDeepSignature(ch, len, checkIso, checkDmg, checkSfx)
    }

    if (archiveSigCache.size >= ARCHIVE_SIG_CACHE_MAX) archiveSigCache.clear()
    archiveSigCache[cacheKey] = detected ?: ARCHIVE_SIG_NONE_SENTINEL
    detected
}.getOrNull()

/**
 * SAF-safe magic-byte detector for `content://` URIs.
 * Uses seekable `ParcelFileDescriptor` when supported by the provider (enabling ISO/DMG/SFX tail checks
 * without loading the file into RAM), and falls back cleanly to a bounded 512-byte sequential
 * `InputStream` read for non-seekable providers, unknown sizes, or pipe-backed URIs.
 */
fun detectArchiveSignature(
    context: Context,
    uri: Uri,
    allowSfx: Boolean = true,
): String? {
    // Path 1: Seekable regular file descriptor when available (O(1) bounded reads, no double-open on negative hit)
    var fdChecked = false
    val fdResult = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val len = pfd.statSize
            if (len < 0L) return@use null
            if (len < 4L) {
                fdChecked = true
                return@use null
            }
            FileInputStream(pfd.fileDescriptor).use { fis ->
                val ch = fis.channel
                val head = ByteArray(minOf(len, 512L).toInt())
                if (!readChannelAt(ch, 0L, head)) return@use null
                fdChecked = true
                detectArchiveHeaderBytes(head, head.size, len)
                    ?: detectChannelDeepSignature(ch, len, checkIso = true, checkDmg = true, checkSfx = allowSfx)
            }
        }
    }.getOrNull()
    if (fdChecked) return fdResult

    // Path 2: Safe sequential fallback for non-seekable providers, pipes, or unknown statSize
    return runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            detectArchiveFromStream(input)
        }
    }.getOrNull()
}

/** Fast magic-byte check to verify whether a local file is actually a supported archive container. */
fun hasArchiveSignature(file: File): Boolean = detectArchiveSignature(file) != null

/** Shared UDIF DMG magic-byte validator (used by DmgArchiveEngine & Formatters). */
fun isUdifDmgFile(file: File): Boolean = runCatching {
    if (!file.isFile || !file.canRead() || file.length() < 512L) return@runCatching false
    detectArchiveSignature(file, allowSfx = false, allowDeep = true) == "DMG"
}.getOrDefault(false)

/** Shared ISO 9660 magic-byte validator (used by IsoArchiveEngine & Formatters). */
fun isIso9660File(file: File): Boolean = runCatching {
    if (!file.isFile || !file.canRead() || file.length() < 0x8006L) return@runCatching false
    detectArchiveSignature(file, allowSfx = false, allowDeep = true) == "ISO"
}.getOrDefault(false)

/** Shared XAR/macOS PKG magic-byte validator (used by XarPkgEngine & Formatters). */
fun isXarArchiveFile(file: File): Boolean = runCatching {
    if (!file.isFile || !file.canRead() || file.length() < 28L) return@runCatching false
    detectArchiveSignature(file, allowSfx = false, allowDeep = false) == "XAR"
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
