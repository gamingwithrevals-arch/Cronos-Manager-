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

data class SidecarSubtitleCandidate(
    val file: File,
    val languageCode: String?,
    val languageLabel: String,
    val isForced: Boolean,
    val isSdh: Boolean,
    val score: Int,
)

data class LoadedSubtitle(
    val displayName: String,
    val detectedCharset: String,
    val cues: List<SubtitleCue>,
    val sourcePath: String? = null,
    val sourceUri: String? = null,
)

/**
 * Pure-Kotlin subtitle engine supporting SRT, VTT, ASS/SSA, SAMI (.smi/.sami),
 * and text MicroDVD (.sub) with multi-charset detection, language-aware sidecar
 * matching, O(log N) lookup, FPS drift math, and cue-snap offset estimation.
 *
 * Note: Synchronization is deterministic (filename matching, manual offset, FPS ratio,
 * and cue-to-timestamp snapping) — not AI speech-to-text alignment.
 */
object SubtitleEngine {
    private const val MAX_SUBTITLE_BYTES = 15 * 1024 * 1024
    val SUPPORTED_EXTS = setOf("srt", "vtt", "ass", "ssa", "smi", "sami", "sub")

    val PREFERRED_LANGUAGES: List<Pair<String, String>> = listOf(
        "auto" to "Auto",
        "en" to "English",
        "hi" to "Hindi",
        "es" to "Spanish",
        "fr" to "French",
        "ja" to "Japanese",
    )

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

    private val langMap = mapOf(
        "en" to ("en" to "English"),
        "eng" to ("en" to "English"),
        "english" to ("en" to "English"),
        "hi" to ("hi" to "Hindi"),
        "hin" to ("hi" to "Hindi"),
        "hindi" to ("hi" to "Hindi"),
        "es" to ("es" to "Spanish"),
        "spa" to ("es" to "Spanish"),
        "spanish" to ("es" to "Spanish"),
        "fr" to ("fr" to "French"),
        "fre" to ("fr" to "French"),
        "fra" to ("fr" to "French"),
        "french" to ("fr" to "French"),
        "de" to ("de" to "German"),
        "ger" to ("de" to "German"),
        "deu" to ("de" to "German"),
        "ja" to ("ja" to "Japanese"),
        "jpn" to ("ja" to "Japanese"),
        "japanese" to ("ja" to "Japanese"),
        "ko" to ("ko" to "Korean"),
        "kor" to ("ko" to "Korean"),
        "zh" to ("zh" to "Chinese"),
        "chi" to ("zh" to "Chinese"),
        "zho" to ("zh" to "Chinese"),
        "ar" to ("ar" to "Arabic"),
        "ara" to ("ar" to "Arabic"),
        "ru" to ("ru" to "Russian"),
        "rus" to ("ru" to "Russian"),
        "pt" to ("pt" to "Portuguese"),
        "por" to ("pt" to "Portuguese"),
        "it" to ("it" to "Italian"),
        "ita" to ("it" to "Italian"),
        "tr" to ("tr" to "Turkish"),
        "tur" to ("tr" to "Turkish"),
        "id" to ("id" to "Indonesian"),
        "ind" to ("id" to "Indonesian"),
    )

    fun loadFromFile(
        file: File,
        encodingCode: String = "auto",
        videoFps: Double = 23.976,
    ): LoadedSubtitle? {
        if (!file.exists() || !file.isFile || file.length() > MAX_SUBTITLE_BYTES) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return decodeAndParse(
            name = file.name,
            bytes = bytes,
            encodingCode = encodingCode,
            videoFps = videoFps,
            sourcePath = file.absolutePath,
            sourceUri = null,
        )
    }

    fun loadFromUri(
        context: Context,
        uri: Uri,
        displayName: String,
        encodingCode: String = "auto",
        videoFps: Double = 23.976,
    ): LoadedSubtitle? {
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
        return decodeAndParse(
            name = displayName,
            bytes = bytes,
            encodingCode = encodingCode,
            videoFps = videoFps,
            sourcePath = null,
            sourceUri = uri.toString(),
        )
    }

    /**
     * Scans the video's parent directory and returns ALL matching sidecar subtitle files
     * ranked by release-name similarity and the user's [preferredLang].
     */
    fun findAllMatchingSubtitles(
        videoFile: File,
        preferredLang: String = "auto",
    ): List<SidecarSubtitleCandidate> {
        val parent = videoFile.parentFile ?: return emptyList()
        val siblings = runCatching {
            parent.listFiles()?.filter {
                it.isFile && it.extension.lowercase(Locale.ROOT) in SUPPORTED_EXTS
            }
        }.getOrNull() ?: return emptyList()
        if (siblings.isEmpty()) return emptyList()

        val videoBase = videoFile.nameWithoutExtension.lowercase(Locale.ROOT)
        val videoTokens = tokenize(videoBase)
        val pref = preferredLang.lowercase(Locale.ROOT)

        return siblings.mapNotNull { sub ->
            val subBase = sub.nameWithoutExtension.lowercase(Locale.ROOT)
            val (langCode, langLabel, isForced, isSdh) = detectLanguageTag(subBase)
            val baseScore = when {
                subBase == videoBase -> 1000
                subBase.startsWith("$videoBase.") || subBase.startsWith("${videoBase}_") || subBase.startsWith("$videoBase-") -> 900
                else -> {
                    val subTokens = tokenize(subBase)
                    val shared = videoTokens.intersect(subTokens).size
                    if (shared == 0) 0 else shared * 100 - abs(videoTokens.size - subTokens.size) * 10
                }
            }
            if (baseScore < 200) return@mapNotNull null

            val langBonus = when {
                pref != "auto" && langCode == pref -> 120
                pref == "auto" && langCode == "en" -> 30
                pref == "auto" && langCode == "hi" -> 20
                else -> 0
            }
            val forcedPenalty = if (isForced) -15 else 0
            SidecarSubtitleCandidate(
                file = sub,
                languageCode = langCode,
                languageLabel = langLabel,
                isForced = isForced,
                isSdh = isSdh,
                score = baseScore + langBonus + forcedPenalty,
            )
        }.sortedByDescending { it.score }
    }

    /** Convenience wrapper returning the top ranked match (preserved for callers). */
    fun findBestMatchingSubtitle(videoFile: File, preferredLang: String = "auto"): File? =
        findAllMatchingSubtitles(videoFile, preferredLang).firstOrNull()?.file

    /**
     * Returns active subtitle text for [positionMs], applying manual [offsetMs]
     * and optional [fpsSync] drift compensation via binary search O(log N).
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
     * Cue-based snap sync: calculates the offset (ms) needed to align the nearest
     * subtitle cue timestamp to the current playback position.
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

    private data class TagInfo(
        val code: String?,
        val label: String,
        val forced: Boolean,
        val sdh: Boolean,
    )

    private fun detectLanguageTag(subBaseLower: String): TagInfo {
        val parts = subBaseLower.split('.', '_', '-', ' ').filter { it.isNotBlank() }
        val tail = parts.takeLast(3)
        var code: String? = null
        var label = "Default"
        var forced = false
        var sdh = false
        for (tok in tail) {
            when (tok) {
                "forced" -> forced = true
                "sdh", "cc", "hi_cc" -> sdh = true
                else -> langMap[tok]?.let { (c, l) ->
                    code = c
                    label = l
                }
            }
        }
        val suffix = buildList {
            if (sdh) add("SDH")
            if (forced) add("Forced")
        }.joinToString(" ")
        val fullLabel = if (suffix.isNotEmpty()) "$label ($suffix)" else label
        return TagInfo(code, fullLabel, forced, sdh)
    }

    private fun decodeAndParse(
        name: String,
        bytes: ByteArray,
        encodingCode: String,
        videoFps: Double,
        sourcePath: String?,
        sourceUri: String?,
    ): LoadedSubtitle? {
        // Guard against binary VobSub .sub files (not plain text MicroDVD)
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext == "sub" && looksBinary(bytes)) return null

        val (text, charsetName) = decodeBytes(bytes, encodingCode)
        val cues = when {
            ext == "ass" || ext == "ssa" || text.contains("[Events]", ignoreCase = true) -> parseAss(text)
            ext == "smi" || ext == "sami" || text.contains("<SAMI>", ignoreCase = true) || text.contains("<SYNC", ignoreCase = true) -> parseSami(text)
            ext == "sub" -> parseMicroDvd(text, videoFps.coerceIn(12.0, 120.0))
            else -> parseSrtOrVtt(text)
        }.sortedBy { it.startMs }
        return LoadedSubtitle(
            displayName = name,
            detectedCharset = charsetName,
            cues = cues,
            sourcePath = sourcePath,
            sourceUri = sourceUri,
        )
    }

    private fun looksBinary(bytes: ByteArray): Boolean {
        val sampleLen = minOf(bytes.size, 512)
        if (sampleLen == 0) return true
        var zeros = 0
        for (i in 0 until sampleLen) {
            if (bytes[i] == 0.toByte()) zeros++
        }
        return zeros > sampleLen / 10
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
    private val samiSyncRegex = Regex("""<SYNC\s+Start\s*=\s*(\d+)[^>]*>""", RegexOption.IGNORE_CASE)
    private val brTagRegex = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val microDvdRegex = Regex("""^\{(\d+)\}\{(\d+)\}(.+)$""")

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

    private fun parseSami(raw: String): List<SubtitleCue> {
        val matches = samiSyncRegex.findAll(raw).toList()
        if (matches.isEmpty()) return emptyList()
        val out = mutableListOf<SubtitleCue>()
        for (idx in matches.indices) {
            val startMs = matches[idx].groupValues[1].toLongOrNull() ?: continue
            val bodyStart = matches[idx].range.last + 1
            val bodyEnd = if (idx + 1 < matches.size) matches[idx + 1].range.first else raw.length
            val nextStartMs = if (idx + 1 < matches.size) {
                matches[idx + 1].groupValues[1].toLongOrNull() ?: (startMs + 5000L)
            } else {
                startMs + 5000L
            }
            val cleaned = raw.substring(bodyStart, bodyEnd)
                .replace(brTagRegex, "\n")
                .replace(htmlTagRegex, "")
                .replace("&nbsp;", " ", ignoreCase = true)
                .replace("&amp;", "&", ignoreCase = true)
                .replace("&lt;", "<", ignoreCase = true)
                .replace("&gt;", ">", ignoreCase = true)
                .lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString("\n")
            if (cleaned.isNotEmpty() && nextStartMs > startMs) {
                out.add(SubtitleCue(startMs, nextStartMs, cleaned))
            }
        }
        return out
    }

    private fun parseMicroDvd(raw: String, fps: Double): List<SubtitleCue> {
        val out = mutableListOf<SubtitleCue>()
        val lines = raw.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        for (line in lines) {
            val m = microDvdRegex.matchEntire(line.trim()) ?: continue
            val startFrame = m.groupValues[1].toLongOrNull() ?: continue
            val endFrame = m.groupValues[2].toLongOrNull() ?: continue
            if (endFrame <= startFrame) continue
            val startMs = ((startFrame * 1000.0) / fps).toLong()
            val endMs = ((endFrame * 1000.0) / fps).toLong()
            val text = m.groupValues[3]
                .replace(assTagRegex, "")
                .replace("|", "\n")
                .trim()
            if (text.isNotEmpty()) {
                out.add(SubtitleCue(startMs, endMs, text))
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
