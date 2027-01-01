package com.cronosmanager.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.data.AppPrefs
import com.cronosmanager.app.data.ThemeMode
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.Danger
import com.cronosmanager.app.ui.theme.GlassWhite
import com.cronosmanager.app.ui.theme.IsLightTheme
import com.cronosmanager.app.ui.theme.SolidSurface
import com.cronosmanager.app.ui.theme.SolidSurfaceRim
import com.cronosmanager.app.ui.theme.Success
import com.cronosmanager.app.ui.theme.TextPrimary
import com.cronosmanager.app.ui.theme.TextSecondary
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// =============================================================================
// 1. CronosSquishSwitch — reverse-engineered from React Bits SquishSwitch.tsx
//    Verified constants: MAX_STRETCH=0.4, STRETCH_SPEED=600, stretch=36,
//    colorDuration=320ms, scaleX = stretchOf(v)*swell, scaleY = swell/stretchOf(v).
// =============================================================================
@Composable
fun CronosSquishSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    trackOffColor: Color = if (IsLightTheme) Color(0xFFD6DEE8) else Color(0xFF252528),
    trackOnColor: Color = CronosBlue,
    thumbColor: Color = Color.White,
    width: Dp = 54.dp,
    height: Dp = 30.dp,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val insetDp = 3.dp
    val thumbDp = height - insetDp * 2
    val minPx = with(density) { insetDp.toPx() }
    val maxPx = with(density) { (width - insetDp - thumbDp).toPx() }.coerceAtLeast(minPx)
    val midPx = (minPx + maxPx) / 2f

    val x = remember { Animatable(if (checked) maxPx else minPx) }
    var dragging by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    var velocityPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(checked, maxPx) {
        if (!dragging) {
            val target = if (checked) maxPx else minPx
            if (MotionPrefs.enabled) {
                x.animateTo(target, spring(dampingRatio = 0.72f, stiffness = 460f))
            } else {
                x.snapTo(target)
            }
        }
    }

    val swell by animateFloatAsState(
        targetValue = if (pressed && enabled && MotionPrefs.enabled) 1.08f else 1f,
        animationSpec = if (MotionPrefs.enabled) spring(dampingRatio = 0.74f, stiffness = 520f) else tween(0),
        label = "squishSwell",
    )
    val gain = if (MotionPrefs.enabled) 0.36f else 0f
    val stretchFactor = 1f + min(0.4f, abs(velocityPx) / 600f) * gain
    val trackBg by animateColorAsState(
        targetValue = if (checked) trackOnColor else trackOffColor,
        animationSpec = if (MotionPrefs.enabled) tween(320, easing = CronosMotion.ReactBitsEaseOut) else tween(0),
        label = "squishTrack",
    )

    Box(
        modifier = modifier
            .size(width, height)
            .clip(RoundedCornerShape(height / 2))
            .background(trackBg.copy(alpha = if (enabled) 1f else 0.45f))
            .semantics { role = Role.Switch }
            .pointerInput(enabled, checked, minPx, maxPx) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onCheckedChange(!checked)
                    },
                )
            }
            .pointerInput(enabled, checked, minPx, maxPx) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragging = true
                        pressed = true
                    },
                    onDragEnd = {
                        dragging = false
                        pressed = false
                        velocityPx = 0f
                        val next = x.value >= midPx
                        if (next != checked) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onCheckedChange(next)
                        } else {
                            scope.launch {
                                x.animateTo(if (checked) maxPx else minPx, spring(0.72f, 460f))
                            }
                        }
                    },
                    onDragCancel = {
                        dragging = false
                        pressed = false
                        velocityPx = 0f
                        scope.launch { x.animateTo(if (checked) maxPx else minPx, spring(0.72f, 460f)) }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        velocityPx = dragAmount * 30f
                        scope.launch {
                            x.snapTo((x.value + dragAmount).coerceIn(minPx, maxPx))
                        }
                    },
                )
            },
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset(x.value.roundToInt(), 0) }
                .size(thumbDp)
                .graphicsLayer {
                    scaleX = stretchFactor * swell
                    scaleY = (swell / stretchFactor).coerceAtLeast(0.72f)
                }
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

// =============================================================================
// 2. CronosSpringCheck — reverse-engineered from React Bits SpringCheck.tsx
//    Verified constants: VISUAL_DURATION=240ms, SWELL=0.35, tick reveal 0.26..1.0.
// =============================================================================
@Composable
fun CronosSpringCheck(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 24.dp,
    cornerRadius: Dp = 7.dp,
    fillColor: Color = CronosCyan,
    checkColor: Color = Color(0xFF0A0A0A),
) {
    val haptics = LocalHapticFeedback.current
    val progress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = if (MotionPrefs.enabled) {
            spring(dampingRatio = 0.62f, stiffness = 480f)
        } else {
            tween(0)
        },
        label = "springCheck",
    )
    val held = progress.coerceIn(0f, 1f)
    val boxScale = 1f + 0.35f * (progress - 1f).coerceAtLeast(0f)
    val tickDraw = ((held - 0.26f) / 0.74f).coerceIn(0f, 1f)
    val borderColor = if (IsLightTheme) Color(0xFF94A3B8) else GlassWhite.copy(alpha = 0.35f)

    Box(
        modifier = modifier
            .size(40.dp)
            .semantics { role = Role.Checkbox }
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = boxScale
                    scaleY = boxScale
                }
                .clip(RoundedCornerShape(cornerRadius))
                .border(1.5.dp, if (checked) fillColor else borderColor, RoundedCornerShape(cornerRadius)),
            contentAlignment = Alignment.Center,
        ) {
        val cbFullPath = remember { Path() }
        val cbDstPath = remember { Path() }
        val cbMeasure = remember { PathMeasure() }
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (held > 0.01f) {
                val r = cornerRadius.toPx()
                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(
                        this.size.width * (1f - held) / 2f,
                        this.size.height * (1f - held) / 2f,
                    ),
                    size = Size(this.size.width * held, this.size.height * held),
                    cornerRadius = CornerRadius(r, r),
                )
            }
            if (tickDraw > 0.01f) {
                val w = this.size.width
                val h = this.size.height
                cbFullPath.reset()
                cbFullPath.moveTo(w * 0.24f, h * 0.52f)
                cbFullPath.lineTo(w * 0.43f, h * 0.71f)
                cbFullPath.lineTo(w * 0.76f, h * 0.32f)
                cbDstPath.reset()
                cbMeasure.setPath(cbFullPath, false)
                cbMeasure.getSegment(0f, cbMeasure.length * tickDraw, cbDstPath, true)
                drawPath(
                    path = cbDstPath,
                    color = checkColor,
                    style = Stroke(width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
        }
    }
}

// =============================================================================
// 3. CronosSegmentedPill — reverse-engineered from React Bits RubberSegment.tsx
//    Verified constants: SPRING_UI (duration 300ms / bounce 0), DILATE=0.19.
// =============================================================================
@Composable
fun <T> CronosSegmentedPill(
    items: List<T>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    labelOf: (T) -> String,
    modifier: Modifier = Modifier,
    accentColor: Color = CronosCyan,
    height: Dp = 40.dp,
) {
    if (items.isEmpty()) return
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var containerWidthPx by remember { mutableIntStateOf(0) }
    val safeIdx = selectedIndex.coerceIn(0, items.lastIndex)
    val slotWidthPx = if (containerWidthPx > 0) containerWidthPx.toFloat() / items.size else 0f

    val indicatorOffset by animateFloatAsState(
        targetValue = safeIdx * slotWidthPx,
        animationSpec = if (MotionPrefs.enabled) {
            spring(dampingRatio = 0.82f, stiffness = 420f)
        } else {
            tween(0)
        },
        label = "segmentSlide",
    )
    val delta = abs(indicatorOffset - safeIdx * slotWidthPx)
    val dilate = if (MotionPrefs.enabled && slotWidthPx > 1f) {
        1f + (delta / slotWidthPx).coerceIn(0f, 1f) * 0.19f
    } else {
        1f
    }

    val trackBg = if (IsLightTheme) Color(0x14000000) else GlassWhite.copy(alpha = 0.07f)
    val pillBg = accentColor.copy(alpha = if (IsLightTheme) 0.22f else 0.26f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(12.dp))
            .background(trackBg)
            .padding(3.dp)
            .onSizeChanged { containerWidthPx = it.width },
    ) {
        if (slotWidthPx > 0f) {
            val slotDp = with(density) { slotWidthPx.toDp() }
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(slotDp)
                    .offset { IntOffset(indicatorOffset.roundToInt(), 0) }
                    .graphicsLayer { scaleX = dilate }
                    .clip(RoundedCornerShape(9.dp))
                    .background(pillBg)
                    .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(9.dp)),
            )
        }
        Row(modifier = Modifier.fillMaxSize()) {
            items.forEachIndexed { idx, item ->
                val active = idx == safeIdx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            if (idx != safeIdx) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelect(idx)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelOf(item),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) TextPrimary else TextSecondary,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

// =============================================================================
// 4. CronosHoldActionButton — reverse-engineered from React Bits HoldButton.tsx
//    Verified constants: linear hold fill, cubic ease-out release, pressScale=0.97.
// =============================================================================
@Composable
fun CronosHoldActionButton(
    label: String,
    doneLabel: String = "Confirmed",
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    holdDurationMs: Int = 900,
    releaseDurationMs: Int = 260,
    fillColor: Color = Danger,
    backgroundColor: Color = Danger.copy(alpha = 0.16f),
    enabled: Boolean = true,
) {
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var holding by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }

    val scale by animateFloatAsState(
        targetValue = if (holding && MotionPrefs.enabled) 0.97f else 1f,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosMicroSpring() else tween(0),
        label = "holdScale",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(14.dp))
            .background(backgroundColor)
            .border(1.dp, fillColor.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .pointerInput(enabled, holdDurationMs) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    holding = true
                    confirmed = false
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val job = scope.launch {
                        progress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(holdDurationMs, easing = LinearEasing),
                        )
                        if (holding) {
                            confirmed = true
                            holding = false
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onConfirmed()
                            delay(650)
                            confirmed = false
                            progress.animateTo(0f, tween(releaseDurationMs, easing = FastOutSlowInEasing))
                        }
                    }
                    waitForUpOrCancellation()
                    if (!confirmed) {
                        holding = false
                        job.cancel()
                        scope.launch {
                            progress.animateTo(0f, tween(releaseDurationMs, easing = CronosMotion.ReactBitsEaseOut))
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                .align(Alignment.CenterStart)
                .background(fillColor.copy(alpha = 0.85f)),
        )
        Text(
            text = if (confirmed) doneLabel else label,
            style = MaterialTheme.typography.labelLarge,
            color = TextPrimary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

// =============================================================================
// 5. CronosStatusMark — reverse-engineered from React Bits StatusMark.tsx
//    Verified constants: spinDuration=1100ms, arcLength=0.68, drawDuration=240ms.
// =============================================================================
enum class CronosStatusState { Pending, Running, Done, Failed }

@Composable
fun CronosStatusMark(
    status: CronosStatusState,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    runningColor: Color = CronosCyan,
    doneColor: Color = Success,
    errorColor: Color = Danger,
) {
    val activeColor by animateColorAsState(
        targetValue = when (status) {
            CronosStatusState.Pending -> TextSecondary
            CronosStatusState.Running -> runningColor
            CronosStatusState.Done -> doneColor
            CronosStatusState.Failed -> errorColor
        },
        animationSpec = if (MotionPrefs.enabled) tween(260) else tween(0),
        label = "statusColor",
    )
    val drawProgress by animateFloatAsState(
        targetValue = if (status == CronosStatusState.Done || status == CronosStatusState.Failed) 1f else 0f,
        animationSpec = if (MotionPrefs.enabled) tween(240, easing = CronosMotion.ReactBitsMorphEase) else tween(0),
        label = "statusDraw",
    )
    val spinAngleState = if (status == CronosStatusState.Running && MotionPrefs.enabled) {
        val inf = rememberInfiniteTransition(label = "statusSpin")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
            label = "statusAngle",
        )
    } else {
        null
    }
    val glyphFullPath = remember { Path() }
    val glyphDstPath = remember { Path() }
    val glyphMeasure = remember { PathMeasure() }

    Canvas(modifier = modifier.size(size)) {
        val spinAngle = spinAngleState?.value ?: 0f
        val sw = this.size.minDimension * 0.11f
        val pad = sw
        val arcSize = Size(this.size.width - pad * 2, this.size.height - pad * 2)
        when (status) {
            CronosStatusState.Pending -> {
                drawArc(
                    color = activeColor.copy(alpha = 0.65f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(
                        width = sw,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(sw * 1.4f, sw * 2.2f)),
                    ),
                )
            }
            CronosStatusState.Running -> {
                drawArc(
                    color = activeColor,
                    startAngle = spinAngle,
                    sweepAngle = 360f * 0.68f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = sw, cap = StrokeCap.Round),
                )
            }
            CronosStatusState.Done -> {
                drawCircle(color = activeColor.copy(alpha = 0.12f))
                drawArc(
                    color = activeColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = sw),
                )
                if (drawProgress > 0.01f) {
                    val w = this.size.width
                    val h = this.size.height
                    glyphFullPath.reset()
                    glyphFullPath.moveTo(w * 0.30f, h * 0.51f)
                    glyphFullPath.lineTo(w * 0.44f, h * 0.64f)
                    glyphFullPath.lineTo(w * 0.71f, h * 0.36f)
                    glyphDstPath.reset()
                    glyphMeasure.setPath(glyphFullPath, false)
                    glyphMeasure.getSegment(0f, glyphMeasure.length * drawProgress, glyphDstPath, true)
                    drawPath(glyphDstPath, activeColor, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            CronosStatusState.Failed -> {
                drawCircle(color = activeColor.copy(alpha = 0.12f))
                drawArc(
                    color = activeColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(pad, pad),
                    size = arcSize,
                    style = Stroke(width = sw),
                )
                if (drawProgress > 0.01f) {
                    val w = this.size.width
                    val h = this.size.height
                    drawLine(
                        color = activeColor,
                        start = Offset(w * 0.35f, h * 0.35f),
                        end = Offset(w * (0.35f + 0.30f * drawProgress), h * (0.35f + 0.30f * drawProgress)),
                        strokeWidth = sw,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = activeColor,
                        start = Offset(w * 0.65f, h * 0.35f),
                        end = Offset(w * (0.65f - 0.30f * drawProgress), h * (0.35f + 0.30f * drawProgress)),
                        strokeWidth = sw,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

// =============================================================================
// 6. CronosLatticeLoader — reverse-engineered from React Bits LatticeLoader.tsx
//    Verified 3x3 orbit pattern: [0,1,2,7,null,3,6,5,4], loop=8; marks done/error.
// =============================================================================
@Composable
fun CronosLatticeLoader(
    modifier: Modifier = Modifier,
    status: CronosStatusState = CronosStatusState.Running,
    color: Color = CronosCyan,
    doneColor: Color = Success,
    errorColor: Color = Danger,
    size: Dp = 24.dp,
) {
    val phaseState = if (status == CronosStatusState.Running && MotionPrefs.enabled) {
        val inf = rememberInfiniteTransition(label = "lattice")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 8f,
            animationSpec = infiniteRepeatable(tween(960, easing = LinearEasing)),
            label = "latticePhase",
        )
    } else {
        null
    }
    val orbitOrder = remember { intArrayOf(0, 1, 2, 7, -1, 3, 6, 5, 4) }
    val doneCells = remember { setOf(2, 3, 5, 7) }
    val errorCells = remember { setOf(0, 2, 4, 6, 8) }

    Canvas(modifier = modifier.size(size)) {
        val phase = phaseState?.value ?: 0f
        val gap = this.size.minDimension * 0.12f
        val cell = (this.size.minDimension - gap * 2f) / 3f
        val r = cell * 0.32f
        for (idx in 0 until 9) {
            val row = idx / 3
            val col = idx % 3
            val left = col * (cell + gap)
            val top = row * (cell + gap)
            val (cellColor, alpha) = when (status) {
                CronosStatusState.Done -> doneColor to if (idx in doneCells) 1f else 0.18f
                CronosStatusState.Failed -> errorColor to if (idx in errorCells) 1f else 0.18f
                else -> {
                    val order = orbitOrder[idx]
                    val a = if (order < 0) {
                        0.15f
                    } else if (!MotionPrefs.enabled) {
                        0.55f
                    } else {
                        val dist = ((phase - order) % 8f + 8f) % 8f
                        (1f - (dist / 3.2f)).coerceIn(0.18f, 1f)
                    }
                    color to a
                }
            }
            drawRoundRect(
                color = cellColor.copy(alpha = alpha),
                topLeft = Offset(left, top),
                size = Size(cell, cell),
                cornerRadius = CornerRadius(r, r),
            )
        }
    }
}

// =============================================================================
// 7. CronosSwipeRow — reverse-engineered from React Bits SwipeRow.tsx
//    Verified constants: rubberband(o, dim, 0.55), EASE_OUT [0.23,1,0.32,1].
// =============================================================================
@Composable
fun CronosSwipeRow(
    onSwipeAction: () -> Unit,
    actionLabel: String = "Dismiss",
    actionColor: Color = Danger,
    modifier: Modifier = Modifier,
    actionWidth: Dp = 84.dp,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val revealPx = with(density) { actionWidth.toPx() }
    val offsetX = remember { Animatable(0f) }
    var triggeredHaptic by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxWidth()) {
        if (offsetX.value < -2f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(actionColor.copy(alpha = 0.88f))
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onSwipeAction()
                        scope.launch { offsetX.animateTo(0f, tween(220, easing = CronosMotion.ReactBitsEaseOut)) }
                    }
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(enabled, revealPx) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { triggeredHaptic = false },
                        onDragEnd = {
                            val current = offsetX.value
                            scope.launch {
                                if (current <= -revealPx * 1.45f) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onSwipeAction()
                                    offsetX.animateTo(0f, tween(220, easing = CronosMotion.ReactBitsEaseOut))
                                } else if (current <= -revealPx * 0.5f) {
                                    offsetX.animateTo(-revealPx, spring(0.85f, 420f))
                                } else {
                                    offsetX.animateTo(0f, tween(220, easing = CronosMotion.ReactBitsEaseOut))
                                }
                            }
                        },
                        onDragCancel = {
                            scope.launch { offsetX.animateTo(0f, tween(220, easing = CronosMotion.ReactBitsEaseOut)) }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            val raw = offsetX.value + dragAmount
                            if (raw < 0f) {
                                change.consume()
                                val damped = if (raw < -revealPx) {
                                    -revealPx + CronosMotion.rubberband(raw + revealPx, revealPx, 0.55f)
                                } else {
                                    raw
                                }
                                if (!triggeredHaptic && damped <= -revealPx * 1.45f) {
                                    triggeredHaptic = true
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                scope.launch { offsetX.snapTo(damped) }
                            }
                        },
                    )
                },
            content = content,
        )
    }
}

// =============================================================================
// 8. CronosSwipeToast — reverse-engineered from React Bits SwipeToast.tsx
//    Verified constants: swipeDistance=40.dp, EASE_OUT [0.23,1,0.32,1], fuse bar.
// =============================================================================
@Composable
fun CronosSwipeToast(
    message: String,
    status: CronosStatusState = CronosStatusState.Done,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = CronosCyan,
    durationMs: Int = 3200,
    hazeState: HazeState? = LocalContentHazeState.current,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismissThreshold = with(density) { 40.dp.toPx() }
    val dragY = remember { Animatable(0f) }
    val fuse = remember { Animatable(1f) }

    LaunchedEffect(message) {
        dragY.snapTo(0f)
        fuse.snapTo(1f)
        if (durationMs > 0) {
            fuse.animateTo(0f, tween(durationMs, easing = LinearEasing))
            onDismiss()
        }
    }

    val shape = RoundedCornerShape(16.dp)
    val fallbackBg = if (AppPrefs.themeMode == ThemeMode.PureMaterial) SolidSurface else if (IsLightTheme) Color(0xF2FFFFFF) else Color(0xEB18181B)
    val surfaceMod = if (hazeState != null && AppPrefs.themeMode != ThemeMode.PureMaterial) {
        Modifier
            .clip(shape)
            .hazeChild(
                state = hazeState,
                style = cronosSheetHazeStyle(IsLightTheme),
            )
            .border(0.9.dp, cronosSpecularBorder(IsLightTheme), shape)
    } else if (AppPrefs.themeMode == ThemeMode.PureMaterial) {
        Modifier
            .clip(shape)
            .background(fallbackBg)
            .border(0.8.dp, SolidSurfaceRim, shape)
    } else {
        Modifier
            .clip(shape)
            .background(fallbackBg)
            .border(1.dp, accentColor.copy(alpha = 0.32f), shape)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .offset { IntOffset(0, dragY.value.roundToInt()) }
            .then(surfaceMod)
            .pointerInput(dismissThreshold) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            if (abs(dragY.value) >= dismissThreshold) {
                                onDismiss()
                            } else {
                                dragY.animateTo(0f, spring(0.8f, 450f))
                            }
                        }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        scope.launch { dragY.snapTo(dragY.value + dragAmount) }
                    },
                )
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CronosStatusMark(status = status, size = 20.dp, runningColor = accentColor)
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(fuse.value.coerceIn(0f, 1f))
                .height(2.dp)
                .background(accentColor.copy(alpha = 0.85f)),
        )
    }
}

// =============================================================================
// 9. CronosElasticSlider — reverse-engineered from React Bits ElasticSlider.tsx
//    Track grows on press/drag + rubberband overscroll stretch at 0% / 100%.
// =============================================================================
@Composable
fun CronosElasticSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    activeColor: Color = CronosCyan,
    trackColor: Color = if (IsLightTheme) Color(0x22000000) else GlassWhite.copy(alpha = 0.16f),
    onValueChangeFinished: (() -> Unit)? = null,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    var dragging by remember { mutableStateOf(false) }
    var overscroll by remember { mutableFloatStateOf(0f) }
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val latestOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)

    val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start).coerceAtLeast(1e-6f))
        .coerceIn(0f, 1f)
    val trackHeight by animateDpAsState(
        targetValue = if (dragging && MotionPrefs.enabled) 10.dp else 6.dp,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosMicroSpring() else tween(0),
        label = "elasticTrackH",
    )
    val stretch by animateFloatAsState(
        targetValue = if (MotionPrefs.enabled) 1f + (abs(overscroll) / 240f).coerceIn(0f, 0.08f) else 1f,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosMicroSpring() else tween(0),
        label = "elasticStretch",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(32.dp)
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(enabled, valueRange) {
                detectTapGestures { offset ->
                    if (!enabled) return@detectTapGestures
                    val f = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
                    latestOnValueChange(valueRange.start + f * (valueRange.endInclusive - valueRange.start))
                    latestOnValueChangeFinished?.invoke()
                }
            }
            .pointerInput(enabled, valueRange) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        if (!enabled) return@detectHorizontalDragGestures
                        dragging = true
                        overscroll = 0f
                        val f = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
                        latestOnValueChange(valueRange.start + f * (valueRange.endInclusive - valueRange.start))
                    },
                    onDragEnd = {
                        if (dragging) {
                            dragging = false
                            overscroll = 0f
                            latestOnValueChangeFinished?.invoke()
                        }
                    },
                    onDragCancel = {
                        if (dragging) {
                            dragging = false
                            overscroll = 0f
                            latestOnValueChangeFinished?.invoke()
                        }
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (!enabled) return@detectHorizontalDragGestures
                        val rawX = change.position.x
                        overscroll = when {
                            rawX < 0f -> CronosMotion.rubberband(rawX, widthPx.toFloat(), 0.55f)
                            rawX > widthPx -> CronosMotion.rubberband(rawX - widthPx, widthPx.toFloat(), 0.55f)
                            else -> 0f
                        }
                        val f = (rawX / widthPx.toFloat()).coerceIn(0f, 1f)
                        latestOnValueChange(valueRange.start + f * (valueRange.endInclusive - valueRange.start))
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(trackHeight)
                .graphicsLayer { scaleX = stretch }
                .clip(RoundedCornerShape(trackHeight / 2))
                .background(trackColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .background(activeColor),
            )
        }
    }
}

// =============================================================================
// 10. CronosRollingNumber & CronosCountUpText — Counter.tsx & CountUp.tsx
// =============================================================================
@Composable
fun CronosRollingNumber(
    value: Int,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.titleMedium,
    color: Color = TextPrimary,
    prefix: String = "",
    suffix: String = "",
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        if (prefix.isNotEmpty()) Text(prefix, style = style, color = color)
        val digits = value.toString()
        digits.forEachIndexed { idx, ch ->
            AnimatedContent(
                targetState = ch,
                transitionSpec = {
                    if (!MotionPrefs.enabled) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                        val up = targetState >= initialState
                        (slideInVertically(tween(220, easing = CronosMotion.ReactBitsEaseOut)) { if (up) it else -it } + fadeIn(tween(180)))
                            .togetherWith(slideOutVertically(tween(200, easing = CronosMotion.ReactBitsEaseOut)) { if (up) -it else it } + fadeOut(tween(140)))
                    }
                },
                label = "digit_$idx",
            ) { digit ->
                Text(digit.toString(), style = style, color = color)
            }
        }
        if (suffix.isNotEmpty()) Text(suffix, style = style, color = color)
    }
}

@Composable
fun CronosCountUpText(
    targetValue: Float,
    format: (Float) -> String,
    modifier: Modifier = Modifier,
    durationMs: Int = 650,
    style: TextStyle = MaterialTheme.typography.headlineMedium,
    color: Color = TextPrimary,
) {
    val anim = remember { Animatable(if (MotionPrefs.enabled) 0f else targetValue) }
    LaunchedEffect(targetValue, MotionPrefs.enabled) {
        if (MotionPrefs.enabled) {
            anim.animateTo(targetValue, tween(durationMs, easing = CronosMotion.ReactBitsEaseOut))
        } else {
            anim.snapTo(targetValue)
        }
    }
    Text(text = format(anim.value), style = style, color = color, modifier = modifier)
}

// =============================================================================
// 11. cronosAnimatedBorder — reverse-engineered from BorderGlow.tsx (active-only)
// =============================================================================
@Composable
fun Modifier.cronosAnimatedBorder(
    active: Boolean,
    cornerRadius: Dp = 18.dp,
    borderWidth: Dp = 1.5.dp,
    colors: List<Color> = listOf(CronosCyan, CronosBlue, Color.Transparent, CronosCyan),
): Modifier {
    if (!active) return this
    val angleState = if (MotionPrefs.enabled) {
        val inf = rememberInfiniteTransition(label = "borderGlow")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
            label = "borderGlowAngle",
        )
    } else {
        null
    }
    return this.drawWithCache {
        val strokePx = borderWidth.toPx()
        val stroke = Stroke(width = strokePx)
        val r = cornerRadius.toPx()
        val cr = CornerRadius(r, r)
        val sweepBrush = Brush.sweepGradient(colors)
        onDrawWithContent {
            drawContent()
            rotate(angleState?.value ?: 0f) {
                drawRoundRect(
                    brush = sweepBrush,
                    cornerRadius = cr,
                    style = stroke,
                )
            }
        }
    }
}

// =============================================================================
// 12. CronosClickSpark — reverse-engineered from ClickSpark.tsx
//     Verified ease-out: 1 - (1 - t)^3, 8 radial sparks, 360ms duration.
// =============================================================================
private data class SparkBurst(val origin: Offset, val startMs: Long)

@Composable
fun CronosClickSpark(
    modifier: Modifier = Modifier,
    sparkColor: Color = CronosCyan,
    sparkCount: Int = 8,
    sparkRadiusDp: Dp = 22.dp,
    durationMs: Long = 360L,
    content: @Composable BoxScope.(triggerSpark: (Offset) -> Unit) -> Unit,
) {
    val density = LocalDensity.current
    val radiusPx = with(density) { sparkRadiusDp.toPx() }
    val bursts = remember { mutableStateListOf<SparkBurst>() }
    var nowMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(bursts.size) {
        while (bursts.isNotEmpty()) {
            nowMs = System.currentTimeMillis()
            bursts.removeAll { nowMs - it.startMs >= durationMs }
            delay(16L)
        }
    }

    Box(modifier = modifier) {
        content { origin ->
            if (MotionPrefs.enabled) {
                if (bursts.size >= 8) bursts.removeAt(0)
                bursts.add(SparkBurst(origin, System.currentTimeMillis()))
            }
        }
        if (bursts.isNotEmpty() && MotionPrefs.enabled) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val tNow = nowMs
                for (burst in bursts) {
                    val raw = ((tNow - burst.startMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    val eased = 1f - (1f - raw).pow(3)
                    val alpha = (1f - raw).coerceIn(0f, 1f)
                    val inner = radiusPx * eased * 0.55f
                    val outer = radiusPx * eased
                    for (i in 0 until sparkCount) {
                        val rad = (2.0 * PI * i / sparkCount).toFloat()
                        val dx = cos(rad)
                        val dy = sin(rad)
                        drawLine(
                            color = sparkColor.copy(alpha = alpha),
                            start = Offset(burst.origin.x + dx * inner, burst.origin.y + dy * inner),
                            end = Offset(burst.origin.x + dx * outer, burst.origin.y + dy * outer),
                            strokeWidth = 2.2f,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
    }
}

// =============================================================================
// 13. CronosShimmerText — reverse-engineered from ShinyText.tsx (loading-only)
// =============================================================================
@Composable
fun CronosShimmerText(
    text: String,
    modifier: Modifier = Modifier,
    active: Boolean = true,
    baseColor: Color = TextSecondary,
    shineColor: Color = TextPrimary,
    style: TextStyle = MaterialTheme.typography.bodyMedium,
) {
    if (!active || !MotionPrefs.enabled) {
        Text(text = text, style = style, color = baseColor, modifier = modifier)
        return
    }
    val inf = rememberInfiniteTransition(label = "shimmerText")
    val t by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart),
        label = "shimmerPhase",
    )
    // ShinyText smooth easing: 0.5 - cos(PI * t) / 2
    // Kept as a tiny isolated leaf Text without forcing an offscreen GPU FBO + render-target switch.
    val shimmerColors = remember(baseColor, shineColor) { listOf(baseColor, shineColor, baseColor) }
    val smooth = (0.5 - cos(PI * t) / 2.0).toFloat()
    val shift = -200f + smooth * 600f
    val brush = Brush.linearGradient(
        colors = shimmerColors,
        start = Offset(shift, 0f),
        end = Offset(shift + 180f, 0f),
    )
    Text(
        text = text,
        style = style.copy(brush = brush),
        modifier = modifier,
    )
}
