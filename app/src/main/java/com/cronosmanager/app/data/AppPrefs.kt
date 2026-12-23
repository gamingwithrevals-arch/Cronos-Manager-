package com.cronosmanager.app.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Available app theme palettes. */
enum class ThemeMode(val label: String, val description: String) {
    Cronos("Cronos blue", "The original Cronos Manager deep navy glass look."),
    Material("Phone colors (Material You)", "Dynamic accents from your wallpaper (Android 12+)."),
    PureMaterial("Pure Material You", "Solid Material You surfaces without glass (Android 12+)."),
    Custom("Custom color", "Pick any accent color with the color wheel across the app."),
}

/** Directory display layout in Files. */
enum class FileViewMode(val label: String) {
    List("List"),
    Compact("Compact"),
    Grid("Grid"),
}

/** App-wide display and browsing preferences, persisted immediately and restored on launch. */
object AppPrefs {
    private const val PREFS = "cronoszip.prefs"
    private const val KEY_AMOLED = "amoled"
    private const val KEY_LIGHT_MODE = "light_mode"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_CUSTOM_THEME_COLOR = "custom_theme_color"
    private const val KEY_SHOW_HIDDEN = "show_hidden"
    private const val KEY_ROOT_ACCESS_ENABLED = "root_access_enabled"
    private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
    private const val KEY_FILE_VIEW_MODE = "file_view_mode"
    private var loaded = false

    var amoled by mutableStateOf(false)
        private set

    var lightMode by mutableStateOf(false)
        private set

    var themeMode by mutableStateOf(ThemeMode.Cronos)
        private set

    var customThemeColor by mutableStateOf(0xFF2F7CFF.toInt())
        private set

    var showHidden by mutableStateOf(false)
        private set

    var rootAccessEnabled by mutableStateOf(false)
        private set

    var onboardingCompleted by mutableStateOf(false)
        private set

    var fileViewMode by mutableStateOf(FileViewMode.List)
        private set


    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = preferences(context)
        lightMode = prefs.getBoolean(KEY_LIGHT_MODE, false)
        amoled = if (lightMode) false else prefs.getBoolean(KEY_AMOLED, false)
        themeMode = prefs.getString(KEY_THEME_MODE, null)
            ?.let { saved -> ThemeMode.entries.firstOrNull { it.name == saved } }
            ?: ThemeMode.Cronos
        customThemeColor = prefs.getInt(KEY_CUSTOM_THEME_COLOR, 0xFF2F7CFF.toInt())
        showHidden = prefs.getBoolean(KEY_SHOW_HIDDEN, false)
        rootAccessEnabled = prefs.getBoolean(KEY_ROOT_ACCESS_ENABLED, false)
        onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false)
        fileViewMode = prefs.getString(KEY_FILE_VIEW_MODE, null)
            ?.let { saved -> FileViewMode.entries.firstOrNull { it.name == saved } }
            ?: FileViewMode.List
    }

    fun setAmoled(context: Context, value: Boolean) {
        load(context)
        amoled = value
        if (value) lightMode = false
        preferences(context).edit()
            .putBoolean(KEY_AMOLED, value)
            .apply { if (value) putBoolean(KEY_LIGHT_MODE, false) }
            .apply()
        AppIconManager.markPendingSync()
    }

    fun setLightMode(context: Context, value: Boolean) {
        load(context)
        lightMode = value
        if (value) amoled = false
        preferences(context).edit()
            .putBoolean(KEY_LIGHT_MODE, value)
            .apply { if (value) putBoolean(KEY_AMOLED, false) }
            .apply()
        AppIconManager.markPendingSync()
    }

    fun setShowHidden(context: Context, value: Boolean) {
        load(context)
        showHidden = value
        preferences(context).edit().putBoolean(KEY_SHOW_HIDDEN, value).apply()
    }

    fun setRootAccessEnabled(context: Context, value: Boolean) {
        load(context)
        rootAccessEnabled = value
        preferences(context).edit().putBoolean(KEY_ROOT_ACCESS_ENABLED, value).apply()
    }

    fun setFileViewMode(context: Context, mode: FileViewMode) {
        load(context)
        fileViewMode = mode
        preferences(context).edit().putString(KEY_FILE_VIEW_MODE, mode.name).apply()
    }

    fun setOnboardingCompleted(context: Context, value: Boolean) {
        load(context)
        onboardingCompleted = value
        preferences(context).edit().putBoolean(KEY_ONBOARDING_COMPLETED, value).apply()
    }

    fun setTheme(context: Context, mode: ThemeMode) {
        load(context)
        themeMode = mode
        preferences(context).edit().putString(KEY_THEME_MODE, mode.name).apply()
        AppIconManager.markPendingSync()
    }

    fun setCustomThemeColor(context: Context, argb: Int) {
        load(context)
        customThemeColor = argb
        themeMode = ThemeMode.Custom
        preferences(context).edit()
            .putInt(KEY_CUSTOM_THEME_COLOR, argb)
            .putString(KEY_THEME_MODE, ThemeMode.Custom.name)
            .apply()
        AppIconManager.markPendingSync()
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
