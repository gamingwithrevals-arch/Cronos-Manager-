package com.cronoszip.app.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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

/** Global motion switch synced from Settings -> Screen transitions. */
object MotionPrefs {
    var enabled by mutableStateOf(true)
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
    val scale by animateFloatAsState(
        targetValue = if (active) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = 520f,
        ),
        label = "bounceScale",
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (active) 0.88f else 1f,
        animationSpec = tween(durationMillis = 90),
        label = "bounceAlpha",
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            alpha = pressAlpha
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
 * GPU-only tactile spring press for rows supporting both tap and long-press (120Hz LazyColumn safe).
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.bounceCombinedClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.982f,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val active = pressed && enabled && MotionPrefs.enabled
    val scale by animateFloatAsState(
        targetValue = if (active) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = 540f,
        ),
        label = "rowBounceScale",
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (active) 0.86f else 1f,
        animationSpec = tween(durationMillis = 85),
        label = "rowBounceAlpha",
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            alpha = pressAlpha
        }
        .combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick,
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongClick()
            },
        )
}

/**
 * One-shot GPU-only staggered entrance animation for top-level cards and sections.
 * Zero recompositions once settled.
 */
fun Modifier.staggeredEntrance(
    index: Int,
    offsetDp: Float = 16f,
): Modifier = composed {
    val animate = MotionPrefs.enabled
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    val offsetPx = with(LocalDensity.current) { offsetDp.dp.toPx() }

    LaunchedEffect(Unit) {
        if (animate && progress.value < 1f) {
            val waitMs = (index.coerceIn(0, 8) * 24).toLong()
            if (waitMs > 0L) delay(waitMs)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.82f,
                    stiffness = 380f,
                ),
            )
        } else if (!animate) {
            progress.snapTo(1f)
        }
    }

    this.graphicsLayer {
        val t = progress.value
        alpha = t.coerceIn(0f, 1f)
        translationY = (1f - t) * offsetPx
        val s = 0.97f + (0.03f * t)
        scaleX = s
        scaleY = s
    }
}

/**
 * GPU-only spring slide-up + scale-in for every CronosBottomSheet popup.
 */
fun Modifier.sheetSlideIn(): Modifier = composed {
    val animate = MotionPrefs.enabled
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    val slidePx = with(LocalDensity.current) { 64.dp.toPx() }

    LaunchedEffect(Unit) {
        if (animate) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.80f,
                    stiffness = 430f,
                ),
            )
        } else {
            progress.snapTo(1f)
        }
    }

    this.graphicsLayer {
        val t = progress.value
        alpha = (t * 1.4f).coerceIn(0f, 1f)
        translationY = (1f - t) * slidePx
        val s = 0.95f + (0.05f * t)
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
    val liftPx = with(LocalDensity.current) { 18.dp.toPx() }

    LaunchedEffect(Unit) {
        if (animate) {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.76f,
                    stiffness = 460f,
                ),
            )
        } else {
            progress.snapTo(1f)
        }
    }

    this.graphicsLayer {
        val t = progress.value
        alpha = (t * 1.35f).coerceIn(0f, 1f)
        translationY = (1f - t) * liftPx
        val s = 0.92f + (0.08f * t)
        scaleX = s
        scaleY = s
    }
}

fun cronosTabEnter(direction: Int = 0): EnterTransition {
    val base = fadeIn(tween(190, easing = FastOutSlowInEasing)) +
        scaleIn(initialScale = 0.982f, animationSpec = tween(210, easing = FastOutSlowInEasing))
    return when {
        direction > 0 -> base + slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 12 }
        direction < 0 -> base + slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 12 }
        else -> base
    }
}

fun cronosTabExit(direction: Int = 0): ExitTransition {
    val base = fadeOut(tween(130, easing = FastOutSlowInEasing))
    return when {
        direction > 0 -> base + slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { -it / 18 }
        direction < 0 -> base + slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { it / 18 }
        else -> base
    }
}

fun cronosPushEnter(): EnterTransition =
    fadeIn(tween(200, easing = FastOutSlowInEasing)) +
        slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 6 } +
        scaleIn(initialScale = 0.98f, animationSpec = tween(240, easing = FastOutSlowInEasing))

fun cronosPushExit(): ExitTransition =
    fadeOut(tween(160, easing = FastOutSlowInEasing)) +
        slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 14 } +
        scaleOut(targetScale = 0.96f, animationSpec = tween(220, easing = FastOutSlowInEasing))

fun cronosPopEnter(): EnterTransition =
    fadeIn(tween(190, easing = FastOutSlowInEasing)) +
        slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it / 12 } +
        scaleIn(initialScale = 0.96f, animationSpec = tween(240, easing = FastOutSlowInEasing))

fun cronosPopExit(): ExitTransition =
    fadeOut(tween(150, easing = FastOutSlowInEasing)) +
        slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 6 } +
        scaleOut(targetScale = 0.97f, animationSpec = tween(200, easing = FastOutSlowInEasing))

fun cronosOverlayEnter(): EnterTransition =
    fadeIn(tween(180, easing = FastOutSlowInEasing)) +
        scaleIn(initialScale = 0.95f, animationSpec = spring(dampingRatio = 0.80f, stiffness = 460f))

fun cronosOverlayExit(): ExitTransition =
    fadeOut(tween(130, easing = FastOutSlowInEasing)) +
        scaleOut(targetScale = 0.96f, animationSpec = tween(140))

fun cronosDockEnter(): EnterTransition =
    fadeIn(tween(170)) +
        slideInVertically(spring(dampingRatio = 0.78f, stiffness = 440f)) { it / 2 } +
        expandVertically(tween(200, easing = FastOutSlowInEasing))

fun cronosDockExit(): ExitTransition =
    fadeOut(tween(130)) +
        slideOutVertically(tween(150)) { it / 2 } +
        shrinkVertically(tween(160))
