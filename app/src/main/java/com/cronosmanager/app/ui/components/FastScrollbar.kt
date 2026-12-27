package com.cronosmanager.app.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

private val ScrollbarThumbShape = RoundedCornerShape(50)

/**
 * Draggable, proportional, pixel-synchronized fast scrollbar for LazyColumn lists and chunked grids.
 * Uses a 36 dp right-edge touch zone around the active thumb (+28 dp vertical slop) so dragging never
 * triggers accidental row taps, while taps away from the thumb pass straight through to row actions.
 */
@Composable
fun FastScrollbar(
    listState: LazyListState,
    totalItems: Int,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    var dragging by remember(listState) { mutableStateOf(false) }
    var visible by remember(listState) { mutableStateOf(false) }
    val dragFractionState = remember(listState) { mutableFloatStateOf(0f) }
    val dragTargetFlow = remember(listState) { MutableStateFlow<Float?>(null) }

    val metrics by remember(listState, totalItems) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val count = layout.totalItemsCount.takeIf { it > 0 } ?: totalItems
            val visibleInfos = layout.visibleItemsInfo
            val visCount = visibleInfos.size
            val canScroll = count > visCount + 1 && (listState.canScrollForward || listState.canScrollBackward)
            val avgItemPx = if (visCount > 0) {
                (visibleInfos.sumOf { it.size }.toFloat() / visCount.toFloat()).coerceAtLeast(1f)
            } else {
                1f
            }
            val maxUnits = (count - visCount).coerceAtLeast(1).toFloat()
            val fraction = when {
                !canScroll -> 0f
                !listState.canScrollBackward -> 0f
                !listState.canScrollForward -> 1f
                else -> {
                    val subOffset = (listState.firstVisibleItemScrollOffset.toFloat() / avgItemPx).coerceIn(0f, 1f)
                    ((listState.firstVisibleItemIndex.toFloat() + subOffset) / maxUnits).coerceIn(0f, 1f)
                }
            }
            val visibleRatio = if (count > 0 && visCount > 0) {
                (visCount.toFloat() / count.toFloat()).coerceIn(0.05f, 1f)
            } else {
                0.12f
            }
            ScrollbarMetrics(
                itemCount = count,
                visibleCount = visCount,
                avgItemPx = avgItemPx,
                maxUnits = maxUnits,
                fraction = fraction,
                visibleRatio = visibleRatio,
                canScroll = canScroll,
            )
        }
    }

    if (!metrics.canScroll && !dragging) return

    val isScrolling by remember(listState) { derivedStateOf { listState.isScrollInProgress } }
    LaunchedEffect(isScrolling, dragging) {
        if (isScrolling || dragging) {
            visible = true
        } else {
            delay(1100L)
            visible = false
        }
    }

    val latestMetrics by rememberUpdatedState(metrics)

    // Single conflated scroll collector eliminates 120Hz coroutine churn while dragging
    LaunchedEffect(listState) {
        dragTargetFlow.collectLatest { requestedFraction ->
            if (requestedFraction == null) return@collectLatest
            val m = latestMetrics
            val count = m.itemCount
            if (count <= 0) return@collectLatest
            val clamped = requestedFraction.coerceIn(0f, 1f)
            if (clamped >= 0.995f) {
                listState.scrollToItem((count - 1).coerceAtLeast(0), 100_000)
            } else if (clamped <= 0.002f) {
                listState.scrollToItem(0, 0)
            } else {
                val targetUnits = (clamped * m.maxUnits).coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat())
                val targetIndex = targetUnits.toInt().coerceIn(0, (count - 1).coerceAtLeast(0))
                val targetOffset = ((targetUnits - targetIndex) * m.avgItemPx).roundToInt().coerceAtLeast(0)
                listState.scrollToItem(targetIndex, targetOffset)
            }
        }
    }

    val alphaState = animateFloatAsState(
        targetValue = if (visible || dragging) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "scrollbarAlpha",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (dragging) 6.5.dp else 4.dp,
        animationSpec = tween(durationMillis = 120),
        label = "scrollbarThumbWidth",
    )

    val interactive = visible || dragging
    val railColor = glassTrackColor(if (dragging) 0.12f else 0.0f)
    val thumbRimColor = glassHairlineColor(if (dragging) 0.30f else 0.16f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(36.dp)
            .graphicsLayer { alpha = alphaState.value }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        val totalTrackPx = with(density) { maxHeight.toPx().coerceAtLeast(1f) }
        val minThumbPx = with(density) { 36.dp.toPx() }
        val maxThumbPx = minOf(with(density) { 72.dp.toPx() }, totalTrackPx * 0.22f).coerceAtLeast(minThumbPx)
        val thumbHeightPx = (minThumbPx + (maxThumbPx - minThumbPx) * metrics.visibleRatio)
            .coerceIn(minThumbPx, maxThumbPx)
        val thumbHeightDp = with(density) { thumbHeightPx.toDp() }
        val usableTrackPx = (totalTrackPx - thumbHeightPx).coerceAtLeast(1f)
        val thumbSlopPx = with(density) { 28.dp.toPx() }

        val latestUsableTrackPx by rememberUpdatedState(usableTrackPx)
        val latestThumbHeightPx by rememberUpdatedState(thumbHeightPx)

        val thumbBrush = remember(dragging, CronosCyan, CronosBlue) {
            Brush.verticalGradient(
                listOf(
                    CronosCyan.copy(alpha = if (dragging) 0.92f else 0.56f),
                    CronosBlue.copy(alpha = if (dragging) 0.92f else 0.56f),
                ),
            )
        }

        val gestureMod = if (interactive) {
            Modifier.pointerInput(listState) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = true)
                    val trackPx = latestUsableTrackPx
                    val tHeight = latestThumbHeightPx
                    val currentThumbTop = latestMetrics.fraction * trackPx
                    val hitThumb = down.position.y in (currentThumbTop - thumbSlopPx)..(currentThumbTop + tHeight + thumbSlopPx)
                    // Let touches outside the thumb pass through unconsumed so row MoreVert (⋮) buttons stay 1-tap clickable
                    if (!hitThumb) return@awaitEachGesture
                    val grabOffsetY = (down.position.y - currentThumbTop).coerceIn(0f, tHeight)
                    down.consume()
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    dragging = true

                    val initialFrac = ((down.position.y - grabOffsetY) / trackPx).coerceIn(0f, 1f)
                    dragFractionState.floatValue = initialFrac

                    val pointerId = down.id
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            change.consume()
                            val activeTrackPx = latestUsableTrackPx
                            val nextFrac = ((change.position.y - grabOffsetY) / activeTrackPx).coerceIn(0f, 1f)
                            dragFractionState.floatValue = nextFrac
                            dragTargetFlow.value = nextFrac
                        }
                    } finally {
                        dragging = false
                        dragTargetFlow.value = null
                    }
                }
            }
        } else {
            Modifier
        }

        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(36.dp)
                .then(gestureMod),
            contentAlignment = Alignment.TopEnd,
        ) {
            if (dragging) {
                Box(
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .fillMaxHeight()
                        .width(3.dp)
                        .clip(ScrollbarThumbShape)
                        .background(railColor),
                )
            }
            Box(
                modifier = Modifier
                    .padding(end = 3.dp)
                    .offset {
                        val activeFraction = if (dragging) dragFractionState.floatValue else metrics.fraction
                        IntOffset(0, (activeFraction * usableTrackPx).roundToInt())
                    }
                    .width(thumbWidth)
                    .height(thumbHeightDp)
                    .clip(ScrollbarThumbShape)
                    .background(thumbBrush)
                    .border(0.8.dp, thumbRimColor, ScrollbarThumbShape),
            )
        }
    }
}

private data class ScrollbarMetrics(
    val itemCount: Int,
    val visibleCount: Int,
    val avgItemPx: Float,
    val maxUnits: Float,
    val fraction: Float,
    val visibleRatio: Float,
    val canScroll: Boolean,
)
