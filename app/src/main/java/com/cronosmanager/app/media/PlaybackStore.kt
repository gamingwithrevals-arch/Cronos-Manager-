package com.cronosmanager.app.media

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

enum class VideoDecoderMode(val label: String) {
    AUTO("Auto (HW)"),
    HW_STRICT("HW Priority"),
    SW_FALLBACK("SW Safe"),
}

enum class AudioEqPreset(val label: String, val bassBoost: Int, val bandOffsetsDb: IntArray) {
    FLAT("Flat", 0, intArrayOf(0, 0, 0, 0, 0)),
    BASS("Bass Boost", 850, intArrayOf(10, 7, -2, 1, 3)),
    VOCAL("Clear Voice", 0, intArrayOf(-6, -2, 8, 7, 2)),
    CINEMA("Cinema", 650, intArrayOf(8, 4, -1, 5, 7)),
    BRIGHT("Vibrant", 250, intArrayOf(3, 0, 3, 8, 10)),
    CUSTOM("Custom", 350, intArrayOf(0, 0, 0, 0, 0)),
}

data class SubtitleStyleState(
    val enabled: Boolean = true,
    val fontSizeSp: Float = 20f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val outlineEnabled: Boolean = true,
    val shadowEnabled: Boolean = true,
    val textColor: Color = Color.White,
    val bgAlpha: Float = 0.55f,
    val bottomPaddingPercent: Float = 0.09f,
    val offsetMs: Long = 0L,
    val fpsSync: SubtitleFpsSync = SubtitleFpsSync.NONE,
    val encodingCode: String = "auto",
)

data class VideoColorState(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val warmth: Float = 0f,
) {
    val isDefault: Boolean
        get() = brightness == 0f && contrast == 1f && saturation == 1f && warmth == 0f
}

@Serializable
data class ResumeEntry(
    val path: String,
    val fileSize: Long,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
)

@Serializable
data class HistoryEntry(
    val path: String,
    val title: String,
    val artist: String = "",
    val isVideo: Boolean,
    val durationMs: Long = 0L,
    val lastPlayedAtMs: Long,
)

@Serializable
data class MediaTrackMemory(
    val externalSubPath: String? = null,
    val externalSubUri: String? = null,
    val externalSubName: String? = null,
    val subtitleDisabled: Boolean = false,
    val subtitleOffsetMs: Long = 0L,
    val fpsSyncName: String = SubtitleFpsSync.NONE.name,
    val preferredAudioLabel: String? = null,
    val preferredEmbeddedSubLabel: String? = null,
    val updatedAtMs: Long = 0L,
)

@Serializable
data class MediaHistoryData(
    val resumePositions: Map<String, ResumeEntry> = emptyMap(),
    val recentlyPlayed: List<HistoryEntry> = emptyList(),
    val savedAudioQueue: List<String> = emptyList(),
    val savedAudioIndex: Int = 0,
    val trackMemories: Map<String, MediaTrackMemory> = emptyMap(),
)

/**
 * Split persistence layer:
 * - SharedPreferences for lightweight scalar player, subtitle appearance & language preferences.
 * - Atomic JSON file (kotlinx.serialization) for resume positions, history, queue & per-media track/subtitle memory.
 */
object PlaybackStore {
    private const val PREF_NAME = "cronos_media_prefs"
    private const val HISTORY_FILE = "cronos_media_history.json"
    private const val MAX_HISTORY = 150
    private const val MAX_RESUME = 150
    private const val MAX_TRACK_MEMORY = 150

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var cachedHistory: MediaHistoryData? = null
    private val historyLock = Any()

    // --- Scalar preferences ---

    fun loadDecoderMode(context: Context): VideoDecoderMode {
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString("decoder_mode", VideoDecoderMode.AUTO.name)
        return VideoDecoderMode.entries.firstOrNull { it.name == raw } ?: VideoDecoderMode.AUTO
    }

    fun saveDecoderMode(context: Context, mode: VideoDecoderMode) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString("decoder_mode", mode.name).apply()
    }

    fun loadEqPreset(context: Context): AudioEqPreset {
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString("eq_preset", AudioEqPreset.FLAT.name)
        return AudioEqPreset.entries.firstOrNull { it.name == raw } ?: AudioEqPreset.FLAT
    }

    fun saveEqPreset(context: Context, preset: AudioEqPreset) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString("eq_preset", preset.name).apply()
    }

    fun loadCustomEqBands(context: Context): List<Int> {
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString("custom_eq_bands", null) ?: return listOf(0, 0, 0, 0, 0)
        val parsed = raw.split(",").mapNotNull { it.toIntOrNull()?.coerceIn(-12, 12) }
        return if (parsed.size == 5) parsed else listOf(0, 0, 0, 0, 0)
    }

    fun saveCustomEqBands(context: Context, bands: List<Int>) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString("custom_eq_bands", bands.take(5).joinToString(",")).apply()
    }

    fun loadLoudnessBoost(context: Context): Int =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getInt("loudness_boost_pct", 0).coerceIn(0, 100)

    fun saveLoudnessBoost(context: Context, percent: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putInt("loudness_boost_pct", percent.coerceIn(0, 100)).apply()
    }

    fun loadAspectMode(context: Context): Int =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt("aspect_mode", 0)

    fun saveAspectMode(context: Context, mode: Int) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putInt("aspect_mode", mode).apply()
    }

    fun loadPreferredSubtitleLang(context: Context): String =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString("preferred_sub_lang", "auto") ?: "auto"

    fun savePreferredSubtitleLang(context: Context, langCode: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit().putString("preferred_sub_lang", langCode).apply()
    }

    fun loadSubtitleStyle(context: Context): SubtitleStyleState {
        val sp = context.getSharedPreferences("cronos_subtitle_prefs", Context.MODE_PRIVATE)
        return SubtitleStyleState(
            enabled = sp.getBoolean("sub_enabled", true),
            fontSizeSp = sp.getFloat("sub_font_size", 20f).coerceIn(14f, 36f),
            bold = sp.getBoolean("sub_bold", false),
            italic = sp.getBoolean("sub_italic", false),
            outlineEnabled = sp.getBoolean("sub_outline", true),
            shadowEnabled = sp.getBoolean("sub_shadow", true),
            textColor = Color(sp.getInt("sub_color_argb", Color.White.toArgb())),
            bgAlpha = sp.getFloat("sub_bg_alpha", 0.55f).coerceIn(0f, 0.85f),
            bottomPaddingPercent = sp.getFloat("sub_bottom_pad", 0.09f).coerceIn(0.04f, 0.40f),
            encodingCode = sp.getString("sub_encoding", "auto") ?: "auto",
        )
    }

    fun saveSubtitleStyle(context: Context, state: SubtitleStyleState) {
        context.getSharedPreferences("cronos_subtitle_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("sub_enabled", state.enabled)
            .putFloat("sub_font_size", state.fontSizeSp)
            .putBoolean("sub_bold", state.bold)
            .putBoolean("sub_italic", state.italic)
            .putBoolean("sub_outline", state.outlineEnabled)
            .putBoolean("sub_shadow", state.shadowEnabled)
            .putInt("sub_color_argb", state.textColor.toArgb())
            .putFloat("sub_bg_alpha", state.bgAlpha)
            .putFloat("sub_bottom_pad", state.bottomPaddingPercent)
            .putString("sub_encoding", state.encodingCode)
            .apply()
    }

    // --- Structured atomic JSON store ---

    fun readHistory(context: Context): MediaHistoryData {
        cachedHistory?.let { return it }
        synchronized(historyLock) {
            cachedHistory?.let { return it }
            val file = File(context.filesDir, HISTORY_FILE)
            val parsed = if (file.exists()) {
                runCatching { json.decodeFromString<MediaHistoryData>(file.readText()) }
                    .getOrDefault(MediaHistoryData())
            } else {
                MediaHistoryData()
            }
            cachedHistory = parsed
            return parsed
        }
    }

    private fun writeHistory(context: Context, data: MediaHistoryData) {
        synchronized(historyLock) {
            cachedHistory = data
            runCatching {
                val target = File(context.filesDir, HISTORY_FILE)
                val tmp = File(context.filesDir, "$HISTORY_FILE.tmp")
                tmp.writeText(json.encodeToString(data))
                if (!tmp.renameTo(target)) {
                    target.writeText(tmp.readText())
                    tmp.delete()
                }
            }
        }
    }

    fun getTrackMemory(context: Context, mediaPath: String): MediaTrackMemory? =
        readHistory(context).trackMemories[mediaPath]

    fun saveTrackMemory(context: Context, mediaPath: String, memory: MediaTrackMemory) {
        if (mediaPath.isBlank()) return
        val current = readHistory(context)
        val map = current.trackMemories.toMutableMap()
        map[mediaPath] = memory.copy(updatedAtMs = System.currentTimeMillis())
        if (map.size > MAX_TRACK_MEMORY) {
            val oldest = map.entries.minByOrNull { it.value.updatedAtMs }?.key
            if (oldest != null) map.remove(oldest)
        }
        writeHistory(context, current.copy(trackMemories = map))
    }

    fun getResumePositionMs(context: Context, file: File): Long {
        val entry = readHistory(context).resumePositions[file.absolutePath] ?: return 0L
        if (entry.fileSize != file.length()) return 0L
        if (entry.durationMs > 0 && entry.positionMs >= (entry.durationMs * 0.95).toLong()) return 0L
        return entry.positionMs.coerceAtLeast(0L)
    }

    fun saveResumePosition(context: Context, file: File, positionMs: Long, durationMs: Long) {
        if (!file.exists() || durationMs <= 10_000L) return
        val current = readHistory(context)
        val map = current.resumePositions.toMutableMap()
        if (positionMs < 3_000L || positionMs >= (durationMs * 0.95).toLong()) {
            map.remove(file.absolutePath)
        } else {
            map[file.absolutePath] = ResumeEntry(
                path = file.absolutePath,
                fileSize = file.length(),
                positionMs = positionMs,
                durationMs = durationMs,
                updatedAtMs = System.currentTimeMillis(),
            )
            if (map.size > MAX_RESUME) {
                val oldestKey = map.values.minByOrNull { it.updatedAtMs }?.path
                if (oldestKey != null) map.remove(oldestKey)
            }
        }
        writeHistory(context, current.copy(resumePositions = map))
    }

    fun recordPlayed(
        context: Context,
        path: String,
        title: String,
        artist: String,
        isVideo: Boolean,
        durationMs: Long,
    ) {
        val current = readHistory(context)
        val filtered = current.recentlyPlayed.filterNot { it.path == path }
        val updated = listOf(
            HistoryEntry(
                path = path,
                title = title,
                artist = artist,
                isVideo = isVideo,
                durationMs = durationMs,
                lastPlayedAtMs = System.currentTimeMillis(),
            ),
        ) + filtered.take(MAX_HISTORY - 1)
        writeHistory(context, current.copy(recentlyPlayed = updated))
    }

    fun saveAudioQueue(context: Context, paths: List<String>, index: Int) {
        val current = readHistory(context)
        writeHistory(
            context,
            current.copy(
                savedAudioQueue = paths.take(500),
                savedAudioIndex = index.coerceIn(0, (paths.size - 1).coerceAtLeast(0)),
            ),
        )
    }
}
