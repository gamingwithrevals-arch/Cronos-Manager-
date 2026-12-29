package com.cronosmanager.app.ui.components

import kotlin.math.abs
import androidx.compose.runtime.DisposableEffect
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay

private val ScrollbarThumbShape = RoundedCornerShape(50)

/**
 * Refined, subtle, truly draggable fast scrollbar for LazyColumn lists and chunked grids.
 * Uses a conflated Channel (never cancelling in-flight scrollToItem calls at 120Hz) and exact
 * pixel-space scroll synchronization (including contentPadding) so thumb and list stay 1:1
 * with zero snap-back on release.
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
    val dragChannel = remember(listState) { Channel<Float>(Channel.CONFLATED) }
    DisposableEffect(dragChannel) {
        onDispose { dragChannel.close() }
    }

    val metrics by remember(listState, totalItems) {
        derivedStateOf {
            val layout = listState.layoutInfo
            val count = layout.totalItemsCount.takeIf { it > 0 } ?: totalItems
            val visibleInfos = layout.visibleItemsInfo
            val visCount = visibleInfos.size
            val canScroll = count > 1 && (listState.canScrollForward || listState.canScrollBackward)
            val avgItemPx = if (visCount > 0) {
                (visibleInfos.sumOf { it.size }.toFloat() / visCount.toFloat()).coerceAtLeast(1f)
            } else {
                1f
            }
            val viewportPx = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(1).toFloat()
            val totalContentPx = (count * avgItemPx) + layout.beforeContentPadding + layout.afterContentPadding
            val maxScrollPx = (totalContentPx - viewportPx).coerceAtLeast(1f)

            val fraction = when {
                !canScroll -> 0f
                !listState.canScrollBackward -> 0f
                !listState.canScrollForward -> 1f
                else -> {
                    val currentPx = listState.firstVisibleItemIndex * avgItemPx +
                        listState.firstVisibleItemScrollOffset.toFloat()
                    (currentPx / maxScrollPx).coerceIn(0f, 1f)
                }
            }
            val visibleRatio = if (totalContentPx > 0f) {
                (viewportPx / totalContentPx).coerceIn(0.05f, 1f)
            } else {
                0.15f
            }
            ScrollbarMetrics(
                itemCount = count,
                avgItemPx = avgItemPx,
                viewportPx = viewportPx,
                maxScrollPx = maxScrollPx,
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

    // Conflated channel processes every drag smoothly: uses continuous scrollBy for nearby drags
    // (preserving LazyColumn prefetch & zero animator resets) and O(1) scrollToItem for long jumps.
    LaunchedEffect(listState, dragChannel) {
        for (requestedFraction in dragChannel) {
            val m = latestMetrics
            val count = m.itemCount
            if (count <= 0) continue
            val clamped = requestedFraction.coerceIn(0f, 1f)
            when {
                clamped <= 0.002f -> {
                    if (listState.canScrollBackward) {
                        listState.scrollToItem(0, 0)
                    }
                }
                clamped >= 0.995f -> {
                    if (listState.canScrollForward) {
                        listState.scrollToItem((count - 1).coerceAtLeast(0), 0)
                        listState.scroll {
                            scrollBy(m.viewportPx + m.avgItemPx * 2f)
                        }
                    }
                }
                else -> {
                    val targetPx = clamped * m.maxScrollPx
                    val currentPx = listState.firstVisibleItemIndex * m.avgItemPx +
                        listState.firstVisibleItemScrollOffset.toFloat()
                    val deltaPx = targetPx - currentPx
                    if (abs(deltaPx) <= m.viewportPx * 1.5f) {
                        if (abs(deltaPx) >= 1f) {
                            listState.scroll {
                                scrollBy(deltaPx)
                            }
                        }
                    } else {
                        val targetIndex = (targetPx / m.avgItemPx).toInt().coerceIn(0, (count - 1).coerceAtLeast(0))
                        val targetOffset = (targetPx - targetIndex * m.avgItemPx).roundToInt().coerceAtLeast(0)
                        listState.scrollToItem(targetIndex, targetOffset)
                    }
                }
            }
        }
    }

    val alphaState = animateFloatAsState(
        targetValue = if (visible || dragging) 1f else 0f,
        animationSpec = if (MotionPrefs.enabled) tween(durationMillis = CronosMotion.Fast) else tween(0),
        label = "scrollbarAlpha",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (dragging) 7.dp else 4.dp,
        animationSpec = if (MotionPrefs.enabled) CronosMotion.iosMicroSpring() else tween(0),
        label = "scrollbarThumbWidth",
    )

    val interactive = visible || dragging
    val railColor = glassTrackColor(if (dragging) 0.12f else 0.0f)
    val thumbRimColor = glassHairlineColor(if (dragging) 0.30f else 0.16f)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(36.dp)
            .graphicsLayer {
                val a = alphaState.value
                alpha = a
                scaleX = 0.85f + 0.15f * a
            }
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
                    CronosCyan.copy(alpha = if (dragging) 0.92f else 0.58f),
                    CronosBlue.copy(alpha = if (dragging) 0.92f else 0.58f),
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
                    // Let taps outside the thumb pass straight through to row MoreVert (⋮) actions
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
                            dragChannel.trySend(nextFrac)
                        }
                    } finally {
                        dragChannel.trySend(dragFractionState.floatValue)
                        dragging = false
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
    val avgItemPx: Float,
    val viewportPx: Float,
    val maxScrollPx: Float,
    val fraction: Float,
    val visibleRatio: Float,
    val canScroll: Boolean,
)
