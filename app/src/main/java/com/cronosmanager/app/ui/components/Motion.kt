package com.cronosmanager.app.ui.components

import androidx.compose.ui.unit.IntSize
import android.content.Context
import android.provider.Settings
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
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
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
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
 * Centralized Apple/iOS-inspired spring physics & spatial motion system for Cronos Manager.
 * Single source of truth for springs, curves, transitions, and interruptible gesture physics.
 */
object CronosMotion {
    const val Fast: Int = 135
    const val Medium: Int = 210
    const val Standard: Int = 280

    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)
    val StandardEasing = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)

    // Reverse-engineered from React Bits (RubberSegment, SwipeRow, SwipeToast, StatusMark)
    val ReactBitsEaseOut = CubicBezierEasing(0.23f, 1.0f, 0.32f, 1.0f)
    val ReactBitsMorphEase = CubicBezierEasing(0.77f, 0.0f, 0.175f, 1.0f)

    /** React Bits rubberband resistance formula: (over * dim * c) / (dim + c * |over|). */
    fun rubberband(over: Float, dim: Float, c: Float = 0.55f): Float {
        if (dim <= 0f) return 0f
        return (over * dim * c) / (dim + c * abs(over))
    }

    // Apple-calibrated damped springs (smooth, fluid, velocity-preserving, zero cartoon bounce)
    fun <T> iosNavSpring(): SpringSpec<T> = spring(dampingRatio = 0.92f, stiffness = 350f)
    fun <T> iosSheetSpring(): SpringSpec<T> = spring(dampingRatio = 0.88f, stiffness = 380f)
    fun <T> iosDismissSpring(): SpringSpec<T> = spring(dampingRatio = 1.0f, stiffness = 460f)
    fun <T> iosSpatialSpring(): SpringSpec<T> = spring(dampingRatio = 0.86f, stiffness = 420f)
    fun <T> iosMicroSpring(): SpringSpec<T> = spring(dampingRatio = 0.74f, stiffness = 560f)
    fun <T> iosLiquidSpring(): SpringSpec<T> = spring(dampingRatio = 0.78f, stiffness = 390f)

    fun iosNavOffsetSpring(): SpringSpec<IntOffset> = spring(
        dampingRatio = 0.92f,
        stiffness = 380f,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )

    fun iosSheetOffsetSpring(): SpringSpec<IntOffset> = spring(
        dampingRatio = 0.88f,
        stiffness = 400f,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )

    fun iosDismissOffsetSpring(): SpringSpec<IntOffset> = spring(
        dampingRatio = 1.0f,
        stiffness = 480f,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )

    fun iosMicroOffsetSpring(): SpringSpec<IntOffset> = spring(
        dampingRatio = 0.78f,
        stiffness = 560f,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )

    fun iosSizeSpring(): SpringSpec<IntSize> = spring(
        dampingRatio = 0.88f,
        stiffness = 440f,
        visibilityThreshold = IntSize.VisibilityThreshold,
    )

    fun iosPlacementSpring(): SpringSpec<IntOffset> = spring(
        dampingRatio = 0.88f,
        stiffness = 400f,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )

    // Backward-compatible aliases mapped to the unified iOS physics palette
    fun <T> snappySpring(): SpringSpec<T> = iosMicroSpring()
    fun <T> smoothSpring(): SpringSpec<T> = iosSpatialSpring()
    fun <T> gentleSpring(): SpringSpec<T> = iosNavSpring()

    fun <T> fastTween(): TweenSpec<T> =
        tween(durationMillis = if (MotionPrefs.enabled) Fast else 0, easing = StandardEasing)

    fun <T> mediumTween(): TweenSpec<T> =
        tween(durationMillis = if (MotionPrefs.enabled) Medium else 0, easing = EmphasizedDecelerate)
}

/**
 * GPU-only immediate tactile spring press animation (zero layout recomposition, 120Hz safe).
 */
private class TactilePressNode(
    var interactionSource: MutableInteractionSource,
    var enabled: Boolean,
    var pressedScale: Float,
    var alphaDrop: Float,
) : Modifier.Node(), LayoutModifierNode {
    private val progress = Animatable(0f)
    private var isLayerActive by mutableStateOf(false)
    private var collectJob: Job? = null

    override fun onAttach() {
        isLayerActive = false
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            if (progress.value != 0f) {
                progress.snapTo(0f)
            }
            startCollectingInternal()
        }
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        isLayerActive = false
    }

    fun update(
        interactionSource: MutableInteractionSource,
        enabled: Boolean,
        pressedScale: Float,
        alphaDrop: Float,
    ) {
        val sourceChanged = this.interactionSource != interactionSource
        this.interactionSource = interactionSource
        this.enabled = enabled
        this.pressedScale = pressedScale
        this.alphaDrop = alphaDrop
        if (sourceChanged && isAttached) {
            startCollecting()
        }
    }

    private fun startCollecting() {
        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            startCollectingInternal()
        }
    }

    private suspend fun startCollectingInternal() {
        interactionSource.interactions.collectLatest { interaction ->
                val target = when {
                    !enabled || !MotionPrefs.enabled -> 0f
                    interaction is PressInteraction.Press -> 1f
                    interaction is PressInteraction.Release || interaction is PressInteraction.Cancel -> 0f
                    else -> return@collectLatest
                }
                if (target > 0f || progress.value > 0.001f) {
                    isLayerActive = true
                }
                try {
                    if (MotionPrefs.enabled) {
                        progress.animateTo(target, CronosMotion.iosMicroSpring())
                    } else {
                        progress.snapTo(target)
                    }
                } finally {
                    if (progress.value <= 0.001f) {
                        isLayerActive = false
                    }
                }
            }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            if (!isLayerActive) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    val p = progress.value
                    val s = 1f - (1f - pressedScale) * p
                    scaleX = s
                    scaleY = s
                    alpha = 1f - alphaDrop * p
                }
            }
        }
    }
}

private data class TactilePressElement(
    val interactionSource: MutableInteractionSource,
    val enabled: Boolean,
    val pressedScale: Float,
    val alphaDrop: Float,
) : ModifierNodeElement<TactilePressNode>() {
    override fun create(): TactilePressNode =
        TactilePressNode(interactionSource, enabled, pressedScale, alphaDrop)

    override fun update(node: TactilePressNode) {
        node.update(interactionSource, enabled, pressedScale, alphaDrop)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "tactilePress"
        properties["enabled"] = enabled
        properties["pressedScale"] = pressedScale
    }
}

/**
 * Reusable Modifier.Node press feedback attached to an existing [MutableInteractionSource].
 */
fun Modifier.tactilePress(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    alphaDrop: Float = 0.10f,
): Modifier = this then TactilePressElement(interactionSource, enabled, pressedScale, alphaDrop)

fun Modifier.bounceClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    haptic: Boolean = true,
    onClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    val haptics = LocalHapticFeedback.current
    this
        .tactilePress(
            interactionSource = interactionSource,
            enabled = enabled,
            pressedScale = pressedScale,
            alphaDrop = 0.10f,
        )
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
 * Immediate GPU-only tactile press feedback for list rows & grid cards supporting tap & long-press.
 * Uses TactilePressNode (Modifier.Node) for lightweight graphicsLayer updates during scrolling.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.tactileCombinedClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.985f,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    this
        .tactilePress(
            interactionSource = interactionSource,
            enabled = enabled,
            pressedScale = pressedScale,
            alphaDrop = 0.08f,
        )
        .combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            enabled = enabled,
            onClick = onClick,
            onLongClick = onLongClick,
        )
}

private enum class EntrancePreset { Stagger, Sheet, Dialog }

/**
 * Unified zero-recomposition Modifier.Node for one-shot spring entrances.
 * Uses a two-state [isLayerActive] flag so `progress.value` is read strictly inside
 * `placeWithLayer` (0 layout/placement passes per frame) and drops the GPU layer once settled.
 */
private class SpringEntranceNode(
    var preset: EntrancePreset,
    var delayMs: Long,
    var offsetDp: Float,
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    private val progress = Animatable(if (MotionPrefs.enabled) 0f else 1f)
    private var isLayerActive by mutableStateOf(MotionPrefs.enabled)
    private var animJob: Job? = null

    override fun onAttach() {
        if (!MotionPrefs.enabled) {
            isLayerActive = false
            if (progress.value < 1f) {
                animJob = coroutineScope.launch { progress.snapTo(1f) }
            }
            return
        }
        if (progress.value >= 0.999f) {
            isLayerActive = false
            return
        }
        isLayerActive = true
        animJob?.cancel()
        animJob = coroutineScope.launch {
            try {
                if (delayMs > 0L) delay(delayMs)
                val spec = when (preset) {
                    EntrancePreset.Stagger -> CronosMotion.iosNavSpring<Float>()
                    EntrancePreset.Sheet, EntrancePreset.Dialog -> CronosMotion.iosSheetSpring<Float>()
                }
                progress.animateTo(targetValue = 1f, animationSpec = spec)
            } finally {
                if (progress.value >= 0.999f) {
                    isLayerActive = false
                }
            }
        }
    }

    override fun onDetach() {
        animJob?.cancel()
        animJob = null
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        val offsetPx = with(currentValueOf(LocalDensity)) { offsetDp.dp.toPx() }
        return layout(placeable.width, placeable.height) {
            if (!isLayerActive) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    val live = progress.value
                    when (preset) {
                        EntrancePreset.Stagger -> {
                            alpha = (live * 1.35f).coerceIn(0f, 1f)
                            translationY = (1f - live) * offsetPx
                            val s = 0.965f + (0.035f * live)
                            scaleX = s
                            scaleY = s
                        }
                        EntrancePreset.Sheet -> {
                            transformOrigin = TransformOrigin(0.5f, 1f)
                            alpha = (live * 1.6f).coerceIn(0f, 1f)
                            translationY = (1f - live) * offsetPx
                            val s = 0.965f + (0.035f * live)
                            scaleX = s
                            scaleY = s
                        }
                        EntrancePreset.Dialog -> {
                            alpha = (live * 1.5f).coerceIn(0f, 1f)
                            translationY = (1f - live) * offsetPx
                            val s = 0.89f + (0.11f * live)
                            scaleX = s
                            scaleY = s
                        }
                    }
                }
            }
        }
    }
}

private data class SpringEntranceElement(
    val preset: EntrancePreset,
    val delayMs: Long,
    val offsetDp: Float,
) : ModifierNodeElement<SpringEntranceNode>() {
    override fun create(): SpringEntranceNode = SpringEntranceNode(preset, delayMs, offsetDp)

    override fun update(node: SpringEntranceNode) {
        node.preset = preset
        node.delayMs = delayMs
        node.offsetDp = offsetDp
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "springEntrance"
        properties["preset"] = preset.name
        properties["delayMs"] = delayMs
    }
}

/**
 * One-shot GPU-only staggered spring rise for top-level cards and sections.
 */
fun Modifier.staggeredEntrance(
    index: Int,
    offsetDp: Float = 16f,
): Modifier = this then SpringEntranceElement(
    preset = EntrancePreset.Stagger,
    delayMs = (index.coerceIn(0, 8) * 20).toLong(),
    offsetDp = offsetDp,
)

/**
 * GPU-only iOS spring slide-up + bottom-anchored scale-in for every CronosBottomSheet popup.
 */
fun Modifier.sheetSlideIn(): Modifier = this then SpringEntranceElement(
    preset = EntrancePreset.Sheet,
    delayMs = 0L,
    offsetDp = 96f,
)

/**
 * GPU-only iOS spring popover scale-in for GlassModalCard dialogs.
 */
fun Modifier.dialogPopIn(): Modifier = this then SpringEntranceElement(
    preset = EntrancePreset.Dialog,
    delayMs = 0L,
    offsetDp = 20f,
)

// --- Apple/iOS Spatial Navigation Transitions (Spring-Driven, Not Generic Crossfades) ---

fun cronosPushEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    slideInHorizontally(CronosMotion.iosNavOffsetSpring()) { it / 2 } +
        scaleIn(initialScale = 0.97f, animationSpec = CronosMotion.iosNavSpring()) +
        fadeIn(tween(150, easing = CronosMotion.EmphasizedDecelerate))

fun cronosPushExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    slideOutHorizontally(CronosMotion.iosNavOffsetSpring()) { -it / 5 } +
        scaleOut(targetScale = 0.955f, animationSpec = CronosMotion.iosNavSpring()) +
        fadeOut(tween(150, easing = CronosMotion.EmphasizedAccelerate))

fun cronosPopEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    slideInHorizontally(CronosMotion.iosNavOffsetSpring()) { -it / 5 } +
        scaleIn(initialScale = 0.955f, animationSpec = CronosMotion.iosNavSpring()) +
        fadeIn(tween(140, easing = CronosMotion.EmphasizedDecelerate))

fun cronosPopExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    slideOutHorizontally(CronosMotion.iosNavOffsetSpring()) { it / 2 } +
        scaleOut(targetScale = 0.97f, animationSpec = CronosMotion.iosNavSpring()) +
        fadeOut(tween(130, easing = CronosMotion.EmphasizedAccelerate))

fun cronosTabEnter(dir: Int): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    slideInHorizontally(CronosMotion.iosNavOffsetSpring()) { dir * it / 4 } +
        scaleIn(initialScale = 0.97f, animationSpec = CronosMotion.iosNavSpring()) +
        fadeIn(tween(150, easing = CronosMotion.EmphasizedDecelerate))

fun cronosTabExit(dir: Int): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    slideOutHorizontally(CronosMotion.iosNavOffsetSpring()) { -dir * it / 5 } +
        scaleOut(targetScale = 0.975f, animationSpec = CronosMotion.iosNavSpring()) +
        fadeOut(tween(120, easing = CronosMotion.EmphasizedAccelerate))

fun cronosOverlayEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    scaleIn(initialScale = 0.92f, animationSpec = CronosMotion.iosSheetSpring()) +
        fadeIn(tween(150, easing = CronosMotion.EmphasizedDecelerate))

fun cronosOverlayExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    scaleOut(targetScale = 0.95f, animationSpec = CronosMotion.iosDismissSpring()) +
        fadeOut(tween(120, easing = CronosMotion.EmphasizedAccelerate))

/** Source-connected expansion for Dashboard Search rising from the top search bar. */
fun cronosSearchExpandEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    slideInVertically(CronosMotion.iosSheetOffsetSpring()) { -it / 12 } +
        scaleIn(
            initialScale = 0.94f,
            transformOrigin = TransformOrigin(0.5f, 0.12f),
            animationSpec = CronosMotion.iosSheetSpring(),
        ) +
        fadeIn(tween(140, easing = CronosMotion.EmphasizedDecelerate))

fun cronosSearchExpandExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    slideOutVertically(CronosMotion.iosDismissOffsetSpring()) { -it / 14 } +
        scaleOut(
            targetScale = 0.95f,
            transformOrigin = TransformOrigin(0.5f, 0.12f),
            animationSpec = CronosMotion.iosDismissSpring(),
        ) +
        fadeOut(tween(120, easing = CronosMotion.EmphasizedAccelerate))

fun cronosDockEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    slideInVertically(CronosMotion.iosSheetOffsetSpring()) { it * 2 / 3 } +
        expandVertically(CronosMotion.iosSizeSpring()) +
        fadeIn(tween(150, easing = CronosMotion.EmphasizedDecelerate))

fun cronosDockExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    slideOutVertically(CronosMotion.iosDismissOffsetSpring()) { it * 2 / 3 } +
        shrinkVertically(CronosMotion.iosSizeSpring()) +
        fadeOut(tween(120, easing = CronosMotion.EmphasizedAccelerate))

fun cronosFabEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    scaleIn(initialScale = 0.72f, animationSpec = CronosMotion.iosMicroSpring()) +
        fadeIn(tween(140, easing = CronosMotion.EmphasizedDecelerate))

fun cronosFabExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    scaleOut(targetScale = 0.76f, animationSpec = CronosMotion.iosDismissSpring()) +
        fadeOut(tween(105, easing = CronosMotion.EmphasizedAccelerate))

fun cronosExpandEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    expandVertically(CronosMotion.iosSizeSpring(), expandFrom = Alignment.Top) +
        fadeIn(tween(150, easing = CronosMotion.EmphasizedDecelerate))

fun cronosExpandExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    shrinkVertically(CronosMotion.iosSizeSpring(), shrinkTowards = Alignment.Top) +
        fadeOut(tween(115, easing = CronosMotion.EmphasizedAccelerate))

fun cronosHorizontalRevealEnter(): EnterTransition = if (!MotionPrefs.enabled) EnterTransition.None else
    expandHorizontally(CronosMotion.iosSizeSpring(), expandFrom = Alignment.Start) +
        scaleIn(initialScale = 0.85f, animationSpec = CronosMotion.iosMicroSpring()) +
        fadeIn(tween(130, easing = CronosMotion.EmphasizedDecelerate))

fun cronosHorizontalRevealExit(): ExitTransition = if (!MotionPrefs.enabled) ExitTransition.None else
    shrinkHorizontally(CronosMotion.iosSizeSpring(), shrinkTowards = Alignment.Start) +
        scaleOut(targetScale = 0.85f, animationSpec = CronosMotion.iosDismissSpring()) +
        fadeOut(tween(100, easing = CronosMotion.EmphasizedAccelerate))

/** Spatial morph for Single-Pane / Dual-Pane / Search shell switching (not a flat fade). */
fun cronosLayoutSwitchTransform(): ContentTransform = if (!MotionPrefs.enabled) {
    EnterTransition.None togetherWith ExitTransition.None
} else {
    (slideInVertically(CronosMotion.iosSheetOffsetSpring()) { it / 28 } +
        scaleIn(initialScale = 0.955f, animationSpec = CronosMotion.iosSpatialSpring()) +
        fadeIn(tween(160, easing = CronosMotion.EmphasizedDecelerate))) togetherWith
        (scaleOut(targetScale = 0.975f, animationSpec = CronosMotion.iosDismissSpring()) +
            fadeOut(tween(105, easing = CronosMotion.EmphasizedAccelerate)))
}

/** Crisp spring morph for toolbar & control icons switching state (e.g. Dual-Pane, Bookmark). */
fun cronosIconMorphTransform(): ContentTransform = if (!MotionPrefs.enabled) {
    EnterTransition.None togetherWith ExitTransition.None
} else {
    (scaleIn(initialScale = 0.65f, animationSpec = CronosMotion.iosMicroSpring()) +
        fadeIn(tween(110, easing = CronosMotion.EmphasizedDecelerate))) togetherWith
        (scaleOut(targetScale = 0.65f, animationSpec = CronosMotion.iosDismissSpring()) +
            fadeOut(tween(90, easing = CronosMotion.EmphasizedAccelerate)))
}

/** Directional rolling counter for selection counts and header titles. */
fun cronosCounterTransform(increment: Boolean): ContentTransform = if (!MotionPrefs.enabled) {
    EnterTransition.None togetherWith ExitTransition.None
} else {
    val dir = if (increment) 1 else -1
    (slideInVertically(CronosMotion.iosMicroOffsetSpring()) { dir * it * 2 / 3 } +
        fadeIn(tween(120))) togetherWith
        (slideOutVertically(CronosMotion.iosDismissOffsetSpring()) { -dir * it * 2 / 3 } +
            fadeOut(tween(90)))
}
