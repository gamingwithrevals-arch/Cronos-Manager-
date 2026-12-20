package com.cronosmanager.app.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor

enum class AppIconStyle(val aliasSuffix: String) {
    Default(".MainActivityAliasDefault"),
    Red(".MainActivityAliasRed"),
    Green(".MainActivityAliasGreen"),
    Purple(".MainActivityAliasPurple"),
    Amber(".MainActivityAliasAmber"),
    Light(".MainActivityAliasLight"),
}

/**
 * Syncs the Android home-screen launcher icon with the user's selected theme / accent color
 * via manifest activity-aliases.
 *
 * Updates are deferred until the app moves to the background (MainActivity.onStop) so
 * changing themes or dragging the color wheel never kicks the user out of the app.
 */
object AppIconManager {
    @Volatile
    private var pendingSync: Boolean = false

    fun resolveStyle(mode: ThemeMode, lightMode: Boolean, customColor: Int): AppIconStyle {
        if (lightMode) return AppIconStyle.Light
        if (mode != ThemeMode.Custom) return AppIconStyle.Default
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(customColor, hsv)
        val hue = hsv[0]
        val sat = hsv[1]
        if (sat < 0.18f) return AppIconStyle.Default
        return when {
            hue < 22f || hue >= 335f -> AppIconStyle.Red
            hue < 65f -> AppIconStyle.Amber
            hue < 165f -> AppIconStyle.Green
            hue < 255f -> AppIconStyle.Default
            else -> AppIconStyle.Purple
        }
    }

    /** Marks the launcher icon to be synced silently the next time the app goes to background. */
    fun markPendingSync() {
        pendingSync = true
    }

    /** Applies the pending icon change safely in onStop() when the user leaves the app. */
    fun applyPendingIfNeeded(context: Context) {
        if (!pendingSync) return
        pendingSync = false
        val target = resolveStyle(AppPrefs.themeMode, AppPrefs.lightMode, AppPrefs.customThemeColor)
        apply(context, target)
    }

    fun apply(context: Context, target: AppIconStyle) {
        runCatching {
            val appCtx = context.applicationContext
            val pm = appCtx.packageManager
            val pkg = appCtx.packageName
            val targetCn = ComponentName(pkg, pkg + target.aliasSuffix)
            val currentState = pm.getComponentEnabledSetting(targetCn)
            val alreadyActive = currentState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                (target == AppIconStyle.Default && currentState == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            if (alreadyActive) return

            pm.setComponentEnabledSetting(
                targetCn,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            for (style in AppIconStyle.entries) {
                if (style == target) continue
                val cn = ComponentName(pkg, pkg + style.aliasSuffix)
                if (pm.getComponentEnabledSetting(cn) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        cn,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }
    }
}
