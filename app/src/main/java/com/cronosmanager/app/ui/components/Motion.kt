package com.cronosmanager.app.ui.components

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Global motion preference synchronized with Android's system Animator Duration Scale
 * so users who enable "Remove animations" in Accessibility get instant, clean transitions.
 */
object MotionPrefs {
    var enabled by mutableStateOf(true)
        private set

    fun syncFromSystem(context: Context) {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        enabled = scale > 0f
    }
}

/**
 * Centralized Material-3-aligned motion tokens for Cronos Manager.
 * Single source of truth for durations, curves, springs, and content transitions.
 */
object CronosMotion {
    const val Fast: Int = 140
    const val Medium: Int = 210
    const val Standard: Int = 260

    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)
    val StandardEasing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)

    fun <T> snappySpring(): SpringSpec<T> = spring(dampingRatio = 0.78f, stiffness = 520f)
    fun <T> smoothSpring(): SpringSpec<T> = spring(dampingRatio = 0.84f, stiffness = 420f)
    fun <T> gentleSpring(): SpringSpec<T> = spring(dampingRatio = 0.88f, stiffness = 340f)

    fun <T> fastTween(): TweenSpec<T> =
        tween(durationMillis = if (MotionPrefs.enabled) Fast else 0, easing = StandardEasing)

    fun <T> mediumTween(): TweenSpec<T> =
        tween(durationMillis = if (MotionPrefs.enabled) Medium else 0, easing = EmphasizedDecelerate)
}

/**
 * GPU-only tactile spring press animation (zero layout recomposition, 120Hz safe).
 */
fun Modifier.bounceClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    haptic: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val active = pressed && enabled && MotionPrefs.enabled
    val pressProgress by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.snappySpring() else tween(0),
        label = "bouncePress",
    )

    this
        .graphicsLayer {
            val s = 1f - (1f - pressedScale) * pressProgress
            scaleX = s
            scaleY = s
            alpha = 1f - 0.10f * pressProgress
        }
        .clickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = {
                if (haptic) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        )
}

/**
 * Subtle, GPU-only tactile press feedback for list rows and grid cards supporting tap & long-press.
 * Never triggers layout passes during 120Hz scrolling.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.tactileCombinedClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.985f,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val active = pressed && enabled && MotionPrefs.enabled
    val pressProgress by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.snappySpring() else tween(0),
        label = "rowTactilePress",
    )

    this
        .graphicsLayer {
            val s = 1f - (1f - pressedScale) * pressProgress
            scaleX = s
            scaleY = s
            alpha = 1f - 0.08f * pressProgress
        }
        .combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick,
            onLongClick = onLongClick,
        )
}

/**
 * One-shot GPU-only staggered entrance animation for top-level cards and sections.
 * Zero recompositions once settled.
 */
fun Modifier.staggeredEntrance(
    index: Int,
    offsetDp: Float = 14f,
): Modifier = composed {
    val animate = MotionPrefs.enabled
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    val offsetPx = with(LocalDensity.current) { offsetDp.dp.toPx() }

    LaunchedEffect(Unit) {
        if (animate && progress.value < 1f) {
            val waitMs = (index.coerceIn(0, 8) * 22).toLong()
            if (waitMs > 0L) delay(waitMs)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = CronosMotion.gentleSpring(),
            )
        } else if (!animate) {
            progress.snapTo(1f)
        }
    }

    this.graphicsLayer {
        val t = progress.value
        alpha = t.coerceIn(0f, 1f)
        translationY = (1f - t) * offsetPx
        val s = 0.975f + (0.025f * t)
        scaleX = s
        scaleY = s
    }
}

/**
 * GPU-only spring slide-up + gentle scale-in for every CronosBottomSheet popup.
 */
fun Modifier.sheetSlideIn(): Modifier = composed {
    val animate = MotionPrefs.enabled
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    val slidePx = with(LocalDensity.current) { 56.dp.toPx() }

    LaunchedEffect(Unit) {
        if (animate) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = CronosMotion.smoothSpring(),
            )
        } else {
            progress.snapTo(1f)
        }
    }

    this.graphicsLayer {
        val t = progress.value
        alpha = (t * 1.45f).coerceIn(0f, 1f)
        translationY = (1f - t) * slidePx
        val s = 0.96f + (0.04f * t)
        scaleX = s
        scaleY = s
    }
}

/**
 * GPU-only spring pop-in for every GlassModalCard dialog.
 */
fun Modifier.dialogPopIn(): Modifier = composed {
    val animate = MotionPrefs.enabled
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    val liftPx = with(LocalDensity.current) { 16.dp.toPx() }

    LaunchedEffect(Unit) {
        if (animate) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = CronosMotion.snappySpring(),
            )
        } else {
            progress.snapTo(1f)
        }
    }

    this.graphicsLayer {
        val t = progress.value
        alpha = (t * 1.4f).coerceIn(0f, 1f)
        translationY = (1f - t) * liftPx
        val s = 0.93f + (0.07f * t)
        scaleX = s
        scaleY = s
    }
}

fun cronosPushEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    fadeIn(tween(CronosMotion.Medium, easing = CronosMotion.EmphasizedDecelerate)) +
        slideInHorizontally(tween(CronosMotion.Standard, easing = CronosMotion.EmphasizedDecelerate)) { it / 6 } +
        scaleIn(initialScale = 0.98f, animationSpec = tween(CronosMotion.Standard, easing = CronosMotion.EmphasizedDecelerate))

fun cronosPushExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    fadeOut(tween(CronosMotion.Fast, easing = CronosMotion.EmphasizedAccelerate)) +
        slideOutHorizontally(tween(CronosMotion.Medium, easing = CronosMotion.EmphasizedAccelerate)) { -it / 14 } +
        scaleOut(targetScale = 0.965f, animationSpec = tween(CronosMotion.Medium, easing = CronosMotion.EmphasizedAccelerate))

fun cronosPopEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    fadeIn(tween(CronosMotion.Medium, easing = CronosMotion.EmphasizedDecelerate)) +
        slideInHorizontally(tween(CronosMotion.Standard, easing = CronosMotion.EmphasizedDecelerate)) { -it / 12 } +
        scaleIn(initialScale = 0.965f, animationSpec = tween(CronosMotion.Standard, easing = CronosMotion.EmphasizedDecelerate))

fun cronosPopExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    fadeOut(tween(CronosMotion.Fast, easing = CronosMotion.EmphasizedAccelerate)) +
        slideOutHorizontally(tween(CronosMotion.Medium, easing = CronosMotion.EmphasizedAccelerate)) { it / 6 } +
        scaleOut(targetScale = 0.975f, animationSpec = tween(CronosMotion.Medium, easing = CronosMotion.EmphasizedAccelerate))

fun cronosOverlayEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    fadeIn(tween(170, easing = CronosMotion.EmphasizedDecelerate)) +
        scaleIn(initialScale = 0.96f, animationSpec = CronosMotion.smoothSpring())

fun cronosOverlayExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    fadeOut(tween(120, easing = CronosMotion.EmphasizedAccelerate)) +
        scaleOut(targetScale = 0.97f, animationSpec = tween(130, easing = CronosMotion.EmphasizedAccelerate))

fun cronosDockEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    fadeIn(tween(170, easing = CronosMotion.EmphasizedDecelerate)) +
        slideInVertically(CronosMotion.smoothSpring()) { it / 2 } +
        expandVertically(tween(200, easing = CronosMotion.EmphasizedDecelerate))

fun cronosDockExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    fadeOut(tween(120, easing = CronosMotion.EmphasizedAccelerate)) +
        slideOutVertically(tween(140, easing = CronosMotion.EmphasizedAccelerate)) { it / 2 } +
        shrinkVertically(tween(150, easing = CronosMotion.EmphasizedAccelerate))

fun cronosFabEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    fadeIn(tween(160, easing = CronosMotion.EmphasizedDecelerate)) +
        scaleIn(initialScale = 0.80f, animationSpec = CronosMotion.snappySpring())

fun cronosFabExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    fadeOut(tween(110, easing = CronosMotion.EmphasizedAccelerate)) +
        scaleOut(targetScale = 0.82f, animationSpec = tween(120, easing = CronosMotion.EmphasizedAccelerate))

fun cronosExpandEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    fadeIn(tween(170, easing = CronosMotion.EmphasizedDecelerate)) +
        expandVertically(CronosMotion.smoothSpring())

fun cronosExpandExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    fadeOut(tween(120, easing = CronosMotion.EmphasizedAccelerate)) +
        shrinkVertically(tween(150, easing = CronosMotion.EmphasizedAccelerate))

fun cronosLayoutSwitchTransform(): ContentTransform = if (!MotionPrefs.enabled) {
    EnterTransition.None togetherWith ExitTransition.None
} else {
    (fadeIn(tween(180, easing = CronosMotion.EmphasizedDecelerate)) +
        scaleIn(initialScale = 0.985f, animationSpec = tween(200, easing = CronosMotion.EmphasizedDecelerate))) togetherWith
        fadeOut(tween(110, easing = CronosMotion.EmphasizedAccelerate))
}

fun cronosCounterTransform(increment: Boolean): ContentTransform = if (!MotionPrefs.enabled) {
    EnterTransition.None togetherWith ExitTransition.None
} else {
    val dir = if (increment) 1 else -1
    (fadeIn(tween(140)) + slideInVertically(tween(160, easing = CronosMotion.EmphasizedDecelerate)) { dir * it / 2 }) togetherWith
        (fadeOut(tween(100)) + slideOutVertically(tween(120, easing = CronosMotion.EmphasizedAccelerate)) { -dir * it / 2 })
}
