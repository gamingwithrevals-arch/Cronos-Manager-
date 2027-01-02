package com.cronosmanager.app.download

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DownloadSettingsState(
    val maxSimultaneousDownloads: Int = 3,
    val defaultFolder: String = "",
    val wifiOnly: Boolean = false,
    val autoRetryAndResume: Boolean = true,
    val notificationsEnabled: Boolean = true,
    /** Speed limit in bytes per second; 0L means Unlimited. */
    val speedLimitBps: Long = 0L,
    /** Hidden Advanced Diagnostic selector for A/B transport benchmarking. */
    val transportMode: TransportMode = TransportMode.AUTO_OKHTTP,
)

/**
 * Persistent user settings for Cronos Download Manager (6 essential controls + remembered folder).
 */
object DownloadSettings {
    private const val PREFS_NAME = "cronos_download_settings"
    private const val KEY_MAX_SIMULTANEOUS = "max_simultaneous"
    private const val KEY_DEFAULT_FOLDER = "default_folder"
    private const val KEY_WIFI_ONLY = "wifi_only"
    private const val KEY_AUTO_RETRY = "auto_retry_resume"
    private const val KEY_NOTIFICATIONS = "notifications_enabled"
    private const val KEY_SPEED_LIMIT_BPS = "speed_limit_bps"
    private const val KEY_TRANSPORT_MODE = "transport_mode"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _state = MutableStateFlow(DownloadSettingsState())
    val state: StateFlow<DownloadSettingsState> = _state.asStateFlow()

    fun load(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        val modeName = sp.getString(KEY_TRANSPORT_MODE, TransportMode.AUTO_OKHTTP.name).orEmpty()
        val parsedMode = when (modeName) {
            TransportMode.OKHTTP_HTTP2.name -> TransportMode.OKHTTP_HTTP2
            else -> TransportMode.AUTO_OKHTTP
        }
        _state.value = DownloadSettingsState(
            maxSimultaneousDownloads = sp.getInt(KEY_MAX_SIMULTANEOUS, 3).coerceIn(1, 5),
            defaultFolder = sp.getString(KEY_DEFAULT_FOLDER, "").orEmpty(),
            wifiOnly = sp.getBoolean(KEY_WIFI_ONLY, false),
            autoRetryAndResume = sp.getBoolean(KEY_AUTO_RETRY, true),
            notificationsEnabled = sp.getBoolean(KEY_NOTIFICATIONS, true),
            speedLimitBps = sp.getLong(KEY_SPEED_LIMIT_BPS, 0L).coerceAtLeast(0L),
            transportMode = parsedMode,
        )
    }

    fun update(transform: (DownloadSettingsState) -> DownloadSettingsState) {
        val next = transform(_state.value).let {
            it.copy(
                maxSimultaneousDownloads = it.maxSimultaneousDownloads.coerceIn(1, 5),
                speedLimitBps = it.speedLimitBps.coerceAtLeast(0L),
            )
        }
        _state.value = next
        prefs?.edit()
            ?.putInt(KEY_MAX_SIMULTANEOUS, next.maxSimultaneousDownloads)
            ?.putString(KEY_DEFAULT_FOLDER, next.defaultFolder)
            ?.putBoolean(KEY_WIFI_ONLY, next.wifiOnly)
            ?.putBoolean(KEY_AUTO_RETRY, next.autoRetryAndResume)
            ?.putBoolean(KEY_NOTIFICATIONS, next.notificationsEnabled)
            ?.putLong(KEY_SPEED_LIMIT_BPS, next.speedLimitBps)
            ?.putString(KEY_TRANSPORT_MODE, next.transportMode.name)
            ?.apply()
    }

    fun rememberFolder(path: String) {
        if (path.isBlank()) return
        update { it.copy(defaultFolder = path) }
    }
}
