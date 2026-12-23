package com.cronosmanager.app.ui.components

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.util.function.Consumer
import kotlin.math.roundToInt
import org.lsposed.hiddenapibypass.HiddenApiBypass

enum class WindowBlurTier {
    AndroidCrossWindow,
    SamsungSemBlur,
    None,
}

/**
 * Cross-OEM real hardware blur bridge for translucent popup activities (QuickExtractActivity).
 *
 * - On Pixel / Xiaomi / OnePlus / AOSP Android 12+: uses public WindowManager cross-window blur
 *   (FLAG_BLUR_BEHIND + blurBehindRadius) with live enable/disable listening.
 * - On Samsung One UI (where AOSP cross-window blur is disabled for 3rd-party apps): uses
 *   Samsung native android.view.SemBlurInfo$Builder (BLUR_MODE_WINDOW = 0) and
 *   View.semSetBlurInfo with HiddenApiBypass and Android 15/16 hidden_ method fallbacks,
 *   providing hardware SurfaceFlinger frosted glass clipped to the exact rounded sheet bounds.
 * - On Android 8-11, Battery Saver, or Reduce Transparency: cleanly falls back to a rich
 *   high-opacity smoked surface so underlying icons never bleed through unblurred.
 */
object NativeWindowBlur {

    private class SemBlurHandles(
        val builderCtor: Constructor<*>,
        val setRadius: Method,
        val setBackgroundColor: Method?,
        val setCornerRadiusSingle: Method?,
        val setCornerRadiusQuad: Method?,
        val build: Method,
        val semSetBlurInfo: Method,
    )

    private val semHandles: SemBlurHandles? by lazy { resolveSemBlurHandles() }

    fun isBlurAllowedBySystem(context: Context): Boolean {
        val powerSave = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        }.getOrDefault(false)
        if (powerSave) return false

        val reduceTransparency = runCatching {
            Settings.System.getInt(context.contentResolver, "accessibility_reduce_transparency", 0) == 1
        }.getOrDefault(false)
        if (reduceTransparency) return false

        val devDisabled = runCatching {
            Settings.Global.getInt(context.contentResolver, "disable_window_blurs", 0) == 1
        }.getOrDefault(false)
        if (devDisabled) return false

        return true
    }

    fun isSamsungSemBlurAvailable(): Boolean = semHandles != null

    /** Configures AOSP Android 12+ behind-window blur and returns a cleanup lambda for onDestroy. */
    fun bindCrossWindowBlur(
        context: Context,
        window: Window,
        windowManager: WindowManager,
        onTierChanged: (WindowBlurTier) -> Unit,
    ): () -> Unit {
        val density = context.resources.displayMetrics.density
        val aospRadiusPx = (26f * density).roundToInt().coerceIn(52, 96)

        fun applyForAospState(aospEnabled: Boolean) {
            val allowed = isBlurAllowedBySystem(context)
            if (allowed && aospEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    val lp = window.attributes
                    lp.blurBehindRadius = aospRadiusPx
                    window.attributes = lp
                }
                onTierChanged(WindowBlurTier.AndroidCrossWindow)
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                        val lp = window.attributes
                        lp.blurBehindRadius = 0
                        window.attributes = lp
                    }
                }
                val fallbackTier = if (allowed && isSamsungSemBlurAvailable()) {
                    WindowBlurTier.SamsungSemBlur
                } else {
                    WindowBlurTier.None
                }
                onTierChanged(fallbackTier)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val initialAosp = runCatching { windowManager.isCrossWindowBlurEnabled }.getOrDefault(false)
            applyForAospState(initialAosp)
            val listener = Consumer<Boolean> { enabled ->
                applyForAospState(enabled)
            }
            val registered = runCatching {
                windowManager.addCrossWindowBlurEnabledListener(context.mainExecutor, listener)
                true
            }.getOrDefault(false)
            return {
                if (registered) {
                    runCatching { windowManager.removeCrossWindowBlurEnabledListener(listener) }
                }
            }
        }

        applyForAospState(false)
        return {}
    }

    fun applySemBlur(
        view: View,
        radiusPx: Int,
        cornerRadiusPx: Float,
        backgroundColor: Int = Color.TRANSPARENT,
    ): Boolean {
        val h = semHandles ?: return false
        return runCatching {
            val builder = h.builderCtor.newInstance(0) // BLUR_MODE_WINDOW = 0
            h.setRadius.invoke(builder, radiusPx.coerceIn(1, 400))
            h.setBackgroundColor?.invoke(builder, backgroundColor)
            when {
                h.setCornerRadiusSingle != null -> h.setCornerRadiusSingle.invoke(builder, cornerRadiusPx)
                h.setCornerRadiusQuad != null -> h.setCornerRadiusQuad.invoke(
                    builder,
                    cornerRadiusPx,
                    cornerRadiusPx,
                    cornerRadiusPx,
                    cornerRadiusPx,
                )
            }
            val blurInfo = h.build.invoke(builder) ?: return false
            h.semSetBlurInfo.invoke(view, blurInfo)
            true
        }.getOrDefault(false)
    }

    fun clearSemBlur(view: View) {
        val h = semHandles ?: return
        runCatching { h.semSetBlurInfo.invoke(view, null) }
    }

    private fun resolveSemBlurHandles(): SemBlurHandles? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching {
                    HiddenApiBypass.addHiddenApiExemptions(
                        "Landroid/view/SemBlurInfo",
                        "Landroid/view/View",
                    )
                }
            }
            val blurInfoClass = Class.forName("android.view.SemBlurInfo")
            val builderClass = Class.forName("android.view.SemBlurInfo\$Builder")
            val intType = Int::class.javaPrimitiveType!!
            val floatType = Float::class.javaPrimitiveType!!

            val ctor = findConstructor(builderClass, intType) ?: return null
            val builderMethods = collectMethods(builderClass)
            val viewMethods = collectMethods(View::class.java)

            val preferHidden = Build.VERSION.SDK_INT >= 35
            val setRadius = findMethod(
                builderMethods,
                if (preferHidden) listOf("hidden_setRadius", "setRadius") else listOf("setRadius", "hidden_setRadius"),
                intType,
            ) ?: return null
            val setBackgroundColor = findMethod(
                builderMethods,
                if (preferHidden) listOf("hidden_setBackgroundColor", "setBackgroundColor") else listOf("setBackgroundColor", "hidden_setBackgroundColor"),
                intType,
            )
            val setCornerSingle = findMethod(
                builderMethods,
                if (preferHidden) listOf("hidden_setBackgroundCornerRadius", "setBackgroundCornerRadius") else listOf("setBackgroundCornerRadius", "hidden_setBackgroundCornerRadius"),
                floatType,
            )
            val setCornerQuad = findMethod(
                builderMethods,
                if (preferHidden) listOf("hidden_setBackgroundCornerRadius", "setBackgroundCornerRadius") else listOf("setBackgroundCornerRadius", "hidden_setBackgroundCornerRadius"),
                floatType,
                floatType,
                floatType,
                floatType,
            )
            val build = findMethod(
                builderMethods,
                if (preferHidden) listOf("hidden_build", "build") else listOf("build", "hidden_build"),
            ) ?: return null
            val semSetBlurInfo = findMethod(
                viewMethods,
                if (preferHidden) listOf("hidden_semSetBlurInfo", "semSetBlurInfo") else listOf("semSetBlurInfo", "hidden_semSetBlurInfo"),
                blurInfoClass,
            ) ?: return null

            SemBlurHandles(
                builderCtor = ctor,
                setRadius = setRadius,
                setBackgroundColor = setBackgroundColor,
                setCornerRadiusSingle = setCornerSingle,
                setCornerRadiusQuad = setCornerQuad,
                build = build,
                semSetBlurInfo = semSetBlurInfo,
            )
        }.getOrNull()
    }

    private fun findConstructor(clazz: Class<*>, vararg paramTypes: Class<*>): Constructor<*>? {
        runCatching {
            val c = clazz.getDeclaredConstructor(*paramTypes)
            c.isAccessible = true
            return c
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val c = HiddenApiBypass.getDeclaredConstructor(clazz, *paramTypes)
                c.isAccessible = true
                return c
            }
        }
        return null
    }

    private fun collectMethods(clazz: Class<*>): List<Method> {
        val out = ArrayList<Method>(64)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                for (exec in HiddenApiBypass.getDeclaredMethods(clazz)) {
                    if (exec is Method) out.add(exec)
                }
            }
        }
        runCatching { out.addAll(clazz.declaredMethods) }
        runCatching { out.addAll(clazz.methods) }
        return out
    }

    private fun findMethod(
        methods: List<Method>,
        names: List<String>,
        vararg paramTypes: Class<*>,
    ): Method? {
        for (targetName in names) {
            val found = methods.firstOrNull { m ->
                m.name == targetName && m.parameterTypes.contentEquals(paramTypes)
            }
            if (found != null) {
                runCatching { found.isAccessible = true }
                return found
            }
        }
        return null
    }
}

/**
 * Transparent native Android View mounted behind a rounded Compose sheet or card on Samsung One UI
 * (WindowBlurTier.SamsungSemBlur). Applies View.semSetBlurInfo once attached and laid out so
 * SurfaceFlinger GPU-blurs whatever app or wallpaper sits behind the translucent activity window.
 */
@Composable
fun SamsungSemBlurBackdrop(
    enabled: Boolean,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    onAppliedChanged: (Boolean) -> Unit = {},
) {
    if (!enabled) return
    val density = LocalDensity.current
    val cornerPx = with(density) { cornerRadius.toPx() }
    val blurRadiusPx = remember(density.density) {
        (46f * density.density).roundToInt().coerceIn(96, 190)
    }
    val viewHolder = remember { arrayOfNulls<View>(1) }

    DisposableEffect(Unit) {
        onDispose {
            viewHolder[0]?.let { NativeWindowBlur.clearSemBlur(it) }
            viewHolder[0] = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            View(ctx).apply {
                background = null
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
                    }
                }
                addOnAttachStateChangeListener(
                    object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) {
                            val ok = NativeWindowBlur.applySemBlur(v, blurRadiusPx, cornerPx)
                            onAppliedChanged(ok)
                        }

                        override fun onViewDetachedFromWindow(v: View) {
                            NativeWindowBlur.clearSemBlur(v)
                        }
                    },
                )
                addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or, ob ->
                    val sizeChanged = (r - l) != (or - ol) || (b - t) != (ob - ot)
                    if (sizeChanged && v.width > 0 && v.height > 0 && v.isAttachedToWindow) {
                        v.invalidateOutline()
                        val ok = NativeWindowBlur.applySemBlur(v, blurRadiusPx, cornerPx)
                        onAppliedChanged(ok)
                    }
                }
                viewHolder[0] = this
            }
        },
        update = { view ->
            viewHolder[0] = view
            view.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, cornerPx)
                }
            }
            view.invalidateOutline()
            if (view.isAttachedToWindow) {
                val ok = NativeWindowBlur.applySemBlur(view, blurRadiusPx, cornerPx)
                onAppliedChanged(ok)
            }
        },
    )
}
