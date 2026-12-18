package com.cronosmanager.app.data

import android.content.Context

data class CronosSettings(
    val keepFreeGb: Int = 1,
    val keepArchiveByDefault: Boolean = false,
    val verifyFirstByDefault: Boolean = false,
    val animations: Boolean = true,
) {
    val keepFreeBytes: Long
        get() = DEFAULT_KEEP_FREE
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("cronoszip.settings", Context.MODE_PRIVATE)

    fun load(): CronosSettings = CronosSettings(
        keepFreeGb = 1,
        keepArchiveByDefault = prefs.getBoolean("keepArchive", false),
        verifyFirstByDefault = prefs.getBoolean("verifyFirst", false),
        animations = prefs.getBoolean("animations", true),
    )

    fun save(settings: CronosSettings) {
        prefs.edit()
            .putInt("keepFreeGb", 1)
            .putBoolean("keepArchive", settings.keepArchiveByDefault)
            .putBoolean("verifyFirst", settings.verifyFirstByDefault)
            .putBoolean("animations", settings.animations)
            .apply()
    }
}
