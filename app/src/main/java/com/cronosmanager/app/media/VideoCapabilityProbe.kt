package com.cronosmanager.app.media

import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import java.io.File

data class MediaTrackSummary(
    val kind: String,
    val mime: String,
    val detail: String,
)

data class VideoFileReport(
    val fileName: String,
    val fileSizeBytes: Long,
    val tracks: List<MediaTrackSummary>,
    val hwDecoders: List<String>,
    val hwEncoders: List<String>,
)

/**
 * Pure-Android MediaExtractor + MediaCodecList capability inspector (zero native bloat).
 */
object VideoCapabilityProbe {
    fun inspect(file: File): VideoFileReport {
        val tracks = mutableListOf<MediaTrackSummary>()
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: "unknown"
                when {
                    mime.startsWith("video/") -> {
                        val w = fmt.intOrZero(MediaFormat.KEY_WIDTH)
                        val h = fmt.intOrZero(MediaFormat.KEY_HEIGHT)
                        val fps = fmt.intOrZero(MediaFormat.KEY_FRAME_RATE)
                        val br = fmt.intOrZero(MediaFormat.KEY_BIT_RATE)
                        val parts = buildList {
                            if (w > 0 && h > 0) add("${w}×${h}")
                            if (fps > 0) add("${fps}fps")
                            if (br > 0) add("${br / 1000} kbps")
                        }
                        tracks.add(MediaTrackSummary("Video", mime.removePrefix("video/").uppercase(), parts.joinToString(" · ")))
                    }
                    mime.startsWith("audio/") -> {
                        val ch = fmt.intOrZero(MediaFormat.KEY_CHANNEL_COUNT)
                        val sr = fmt.intOrZero(MediaFormat.KEY_SAMPLE_RATE)
                        val lang = cleanLangCode(fmt.getString(MediaFormat.KEY_LANGUAGE))
                        val chLabel = when (ch) {
                            1 -> "Mono"
                            2 -> "Stereo"
                            6 -> "5.1"
                            8 -> "7.1"
                            else -> if (ch > 0) "${ch}ch" else ""
                        }
                        val parts = buildList {
                            if (chLabel.isNotEmpty()) add(chLabel)
                            if (sr > 0) add("${sr / 1000}kHz")
                            if (lang != null) add(lang)
                        }
                        val codec = when {
                            mime.contains("mp4a", ignoreCase = true) -> "AAC"
                            mime.contains("opus", ignoreCase = true) -> "Opus"
                            mime.contains("flac", ignoreCase = true) -> "FLAC"
                            mime.contains("ac3", ignoreCase = true) -> "Dolby AC-3"
                            mime.contains("eac3", ignoreCase = true) -> "Dolby E-AC-3"
                            else -> mime.removePrefix("audio/").uppercase()
                        }
                        tracks.add(MediaTrackSummary("Audio", codec, parts.joinToString(" · ")))
                    }
                    else -> {
                        val lang = cleanLangCode(fmt.getString(MediaFormat.KEY_LANGUAGE)) ?: "Default"
                        tracks.add(MediaTrackSummary("Subtitle", mime.substringAfter('/').uppercase(), lang))
                    }
                }
            }
        } catch (_: Throwable) {
            // Gracefully return codec probe even if container is unsupported by MediaExtractor
        } finally {
            runCatching { extractor.release() }
        }

        val (dec, enc) = probeHardwareCodecs()
        return VideoFileReport(
            fileName = file.name,
            fileSizeBytes = file.length(),
            tracks = tracks,
            hwDecoders = dec,
            hwEncoders = enc,
        )
    }

    private fun probeHardwareCodecs(): Pair<List<String>, List<String>> {
        val targetMimes = listOf(
            "video/avc" to "H.264",
            "video/hevc" to "HEVC",
            "video/av01" to "AV1",
            "video/x-vnd.on2.vp9" to "VP9",
            "video/dolby-vision" to "Dolby Vision",
        )
        val dec = linkedSetOf<String>()
        val enc = linkedSetOf<String>()
        val infos = runCatching { MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos }.getOrNull() ?: emptyArray()
        for (info in infos) {
            val isHw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                info.isHardwareAccelerated
            } else {
                !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                    !info.name.startsWith("c2.android.", ignoreCase = true)
            }
            if (!isHw) continue
            for ((mime, label) in targetMimes) {
                if (info.supportedTypes.any { it.equals(mime, ignoreCase = true) }) {
                    if (info.isEncoder) enc.add(label) else dec.add(label)
                }
            }
        }
        return dec.toList() to enc.toList()
    }

    private fun cleanLangCode(raw: String?): String? {
        val s = raw?.trim()?.lowercase() ?: return null
        if (s.length !in 2..3 || !s.all { it in 'a'..'z' } || s == "und" || s == "unk" || s == "mul") return null
        return when (s) {
            "en", "eng" -> "English"
            "hi", "hin" -> "Hindi"
            "es", "spa" -> "Spanish"
            "fr", "fre", "fra" -> "French"
            "ja", "jpn" -> "Japanese"
            "ko", "kor" -> "Korean"
            "de", "deu", "ger" -> "German"
            "zh", "zho", "chi" -> "Chinese"
            "ar", "ara" -> "Arabic"
            "ru", "rus" -> "Russian"
            else -> s.uppercase()
        }
    }

    private fun MediaFormat.intOrZero(key: String): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(0) else 0
}
