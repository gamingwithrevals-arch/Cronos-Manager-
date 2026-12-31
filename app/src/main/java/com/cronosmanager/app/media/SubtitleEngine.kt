package com.cronosmanager.app.media

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import kotlin.math.abs

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

data class SubtitleEncodingOption(
    val code: String,
    val label: String,
)

enum class SubtitleFpsSync(val label: String, val ratio: Double) {
    NONE("1:1", 1.0),
    FILM_TO_PAL("23.976→25", 23.976 / 25.0),
    PAL_TO_FILM("25→23.976", 25.0 / 23.976),
    FILM_TO_24("23.976→24", 23.976 / 24.0),
    CINE_TO_FILM("24→23.976", 24.0 / 23.976),
}

data class LoadedSubtitle(
    val displayName: String,
    val detectedCharset: String,
    val cues: List<SubtitleCue>,
)

/**
 * Pure-Kotlin subtitle engine reverse-engineered from REX Player's SubtitleEncodingUtils
 * and SubtitleOps, with zero external JNI/mpv dependencies.
 */
object SubtitleEngine {
    private const val MAX_SUBTITLE_BYTES = 15 * 1024 * 1024
    val SUPPORTED_EXTS = setOf("srt", "vtt", "ass", "ssa")

    val ENCODINGS: List<SubtitleEncodingOption> = listOf(
        SubtitleEncodingOption("auto", "Auto"),
        SubtitleEncodingOption("UTF-8", "UTF-8"),
        SubtitleEncodingOption("windows-1252", "Western (1252)"),
        SubtitleEncodingOption("windows-1256", "Arabic (1256)"),
        SubtitleEncodingOption("windows-1251", "Cyrillic (1251)"),
        SubtitleEncodingOption("windows-1250", "Central EU (1250)"),
        SubtitleEncodingOption("GB18030", "Chinese (GB18030)"),
        SubtitleEncodingOption("Shift_JIS", "Japanese (Shift-JIS)"),
        SubtitleEncodingOption("EUC-KR", "Korean (EUC-KR)"),
        SubtitleEncodingOption("ISO-8859-1", "Latin-1"),
    )

    fun loadFromFile(file: File, encodingCode: String = "auto"): LoadedSubtitle? {
        if (!file.exists() || !file.isFile || file.length() > MAX_SUBTITLE_BYTES) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return decodeAndParse(file.name, bytes, encodingCode)
    }

    fun loadFromUri(context: Context, uri: Uri, displayName: String, encodingCode: String = "auto"): LoadedSubtitle? {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_SUBTITLE_BYTES) return@use null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return null
        return decodeAndParse(displayName, bytes, encodingCode)
    }

    /**
     * Smart same-folder matcher: scores exact basename matches, language suffixes,
     * and normalized movie/episode tokens (e.g. S01E02) to pick the best sidecar subtitle.
     */
    fun findBestMatchingSubtitle(videoFile: File): File? {
        val parent = videoFile.parentFile ?: return null
        val siblings = parent.listFiles()?.filter {
            it.isFile && it.extension.lowercase(Locale.ROOT) in SUPPORTED_EXTS
        } ?: return null
        if (siblings.isEmpty()) return null

        val videoBase = videoFile.nameWithoutExtension.lowercase(Locale.ROOT)
        val videoTokens = tokenize(videoBase)

        return siblings.mapNotNull { sub ->
            val subBase = sub.nameWithoutExtension.lowercase(Locale.ROOT)
            val score = when {
                subBase == videoBase -> 1000
                subBase.startsWith("$videoBase.") || subBase.startsWith("${videoBase}_") || subBase.startsWith("$videoBase-") -> 900
                else -> {
                    val subTokens = tokenize(subBase)
                    val shared = videoTokens.intersect(subTokens).size
                    if (shared == 0) 0 else shared * 100 - abs(videoTokens.size - subTokens.size) * 10
                }
            }
            val langBonus = when {
                subBase.endsWith(".en") || subBase.endsWith(".eng") -> 25
                subBase.endsWith(".hi") || subBase.endsWith(".hin") -> 15
                else -> 0
            }
            val total = score + langBonus
            if (total >= 200) sub to total else null
        }.maxByOrNull { it.second }?.first
    }

    /**
     * Returns the active subtitle text for [positionMs], applying manual [offsetMs]
     * and optional [fpsSync] drift compensation via binary search (O(log N)).
     */
    fun findCueAt(
        cues: List<SubtitleCue>,
        positionMs: Long,
        offsetMs: Long = 0L,
        fpsSync: SubtitleFpsSync = SubtitleFpsSync.NONE,
    ): String? {
        if (cues.isEmpty()) return null
        val lookupMs = ((positionMs - offsetMs).toDouble() * fpsSync.ratio).toLong()
        var lo = 0
        var hi = cues.lastIndex
        var matchIdx = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val c = cues[mid]
            if (lookupMs < c.startMs) {
                hi = mid - 1
            } else if (lookupMs > c.endMs) {
                lo = mid + 1
            } else {
                matchIdx = mid
                break
            }
        }
        if (matchIdx < 0) return null
        val lines = mutableListOf<String>()
        var i = matchIdx
        while (i >= 0 && cues[i].endMs >= lookupMs) i--
        i++
        while (i < cues.size && cues[i].startMs <= lookupMs) {
            if (lookupMs in cues[i].startMs..cues[i].endMs) {
                lines.add(cues[i].text)
            }
            i++
        }
        return lines.joinToString("\n").ifBlank { null }
    }

    /**
     * One-tap smart sync: calculates the exact offset (ms) needed to snap the nearest
     * subtitle cue to the current playback position.
     */
    fun estimateSnapOffsetMs(
        cues: List<SubtitleCue>,
        positionMs: Long,
        currentOffsetMs: Long,
        fpsSync: SubtitleFpsSync = SubtitleFpsSync.NONE,
    ): Long {
        if (cues.isEmpty()) return currentOffsetMs
        val effectivePos = ((positionMs - currentOffsetMs).toDouble() * fpsSync.ratio).toLong()
        val nearest = cues.minByOrNull { abs(it.startMs - effectivePos) } ?: return currentOffsetMs
        val idealPos = (nearest.startMs.toDouble() / fpsSync.ratio).toLong()
        return (positionMs - idealPos).coerceIn(-60_000L, 60_000L)
    }

    private fun decodeAndParse(name: String, bytes: ByteArray, encodingCode: String): LoadedSubtitle {
        val (text, charsetName) = decodeBytes(bytes, encodingCode)
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val cues = when {
            ext == "ass" || ext == "ssa" || text.contains("[Events]") -> parseAss(text)
            else -> parseSrtOrVtt(text)
        }.sortedBy { it.startMs }
        return LoadedSubtitle(displayName = name, detectedCharset = charsetName, cues = cues)
    }

    private fun decodeBytes(bytes: ByteArray, encodingCode: String): Pair<String, String> {
        if (encodingCode != "auto") {
            val cs = runCatching { Charset.forName(encodingCode) }.getOrDefault(Charsets.UTF_8)
            return String(bytes, cs).removePrefix("\uFEFF") to cs.name()
        }
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8) to "UTF-8 (BOM)"
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE) to "UTF-16LE"
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE) to "UTF-16BE"
        }
        val strictUtf8 = runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        }.getOrNull()
        if (strictUtf8 != null) return strictUtf8 to "UTF-8"

        val cp1252 = runCatching { Charset.forName("windows-1252") }.getOrDefault(Charsets.ISO_8859_1)
        return String(bytes, cp1252) to cp1252.name()
    }

    private val timeRegex = Regex("""(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{2,3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})[.,](\d{2,3})""")
    private val htmlTagRegex = Regex("""<[^>]+>""")
    private val assTagRegex = Regex("""\{[^}]*\}""")

    private fun parseSrtOrVtt(raw: String): List<SubtitleCue> {
        val out = mutableListOf<SubtitleCue>()
        val lines = raw.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        var i = 0
        while (i < lines.size) {
            val m = timeRegex.find(lines[i])
            if (m != null) {
                val start = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3], m.groupValues[4])
                val end = toMs(m.groupValues[5], m.groupValues[6], m.groupValues[7], m.groupValues[8])
                i++
                val sb = StringBuilder()
                while (i < lines.size && lines[i].isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(lines[i].trim())
                    i++
                }
                val clean = sb.toString()
                    .replace(htmlTagRegex, "")
                    .replace(assTagRegex, "")
                    .trim()
                if (clean.isNotEmpty() && end >= start) {
                    out.add(SubtitleCue(start, end, clean))
                }
            } else {
                i++
            }
        }
        return out
    }

    private fun parseAss(raw: String): List<SubtitleCue> {
        val out = mutableListOf<SubtitleCue>()
        val lines = raw.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        for (line in lines) {
            if (!line.startsWith("Dialogue:", ignoreCase = true)) continue
            val payload = line.substringAfter(':')
            val parts = payload.split(",", limit = 10)
            if (parts.size < 10) continue
            val start = parseAssTime(parts[1].trim()) ?: continue
            val end = parseAssTime(parts[2].trim()) ?: continue
            val text = parts[9]
                .replace(assTagRegex, "")
                .replace("\\N", "\n")
                .replace("\\n", "\n")
                .replace("\\h", " ")
                .trim()
            if (text.isNotEmpty() && end >= start) {
                out.add(SubtitleCue(start, end, text))
            }
        }
        return out
    }

    private fun toMs(hRaw: String, mRaw: String, sRaw: String, msRaw: String): Long {
        val h = hRaw.removeSuffix(":").toLongOrNull() ?: 0L
        val m = mRaw.toLongOrNull() ?: 0L
        val s = sRaw.toLongOrNull() ?: 0L
        val ms = when (msRaw.length) {
            2 -> (msRaw.toLongOrNull() ?: 0L) * 10L
            else -> msRaw.take(3).toLongOrNull() ?: 0L
        }
        return ((h * 3600L) + (m * 60L) + s) * 1000L + ms
    }

    private fun parseAssTime(ts: String): Long? {
        val parts = ts.split(":", ".")
        if (parts.size < 4) return null
        val h = parts[0].toLongOrNull() ?: return null
        val m = parts[1].toLongOrNull() ?: return null
        val s = parts[2].toLongOrNull() ?: return null
        val cs = parts[3].take(2).toLongOrNull() ?: return null
        return ((h * 3600L) + (m * 60L) + s) * 1000L + cs * 10L
    }

    private fun tokenize(name: String): Set<String> =
        name.split(Regex("""[^a-z0-9]+"""))
            .filter { it.length >= 2 }
            .toSet()
}
