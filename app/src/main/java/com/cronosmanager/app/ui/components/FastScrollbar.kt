package com.cronosmanager.app.ui.components

import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.cronosmanager.app.ui.theme.CronosBlue
import com.cronosmanager.app.ui.theme.CronosCyan
import com.cronosmanager.app.ui.theme.IsLightTheme
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val ScrollbarThumbShape = RoundedCornerShape(50)

/** Zero-recomposition draggable frosted-glass fast scrollbar for long directory lists. */
@Composable
fun FastScrollbar(
    listState: LazyListState,
    totalItems: Int,
    modifier: Modifier = Modifier,
) {
    if (totalItems < 24) return

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val dragFractionState = remember { mutableFloatStateOf(0f) }
    var scrollJob by remember { mutableStateOf<Job?>(null) }

    val isScrolling by remember(listState) { derivedStateOf { listState.isScrollInProgress } }
    LaunchedEffect(isScrolling, dragging) {
        if (isScrolling || dragging) {
            visible = true
        } else {
            delay(1100)
            visible = false
        }
    }

    val alphaState = animateFloatAsState(
        targetValue = if (visible || dragging) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "scrollbarAlpha",
    )

    val scrollFractionState = remember(listState, totalItems) {
        derivedStateOf {
            val visibleCount = listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1)
            val maxFirst = (totalItems - visibleCount).coerceAtLeast(1)
            (listState.firstVisibleItemIndex.toFloat() / maxFirst.toFloat()).coerceIn(0f, 1f)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxHeight()
            .width(24.dp)
            .graphicsLayer { alpha = alphaState.value }
            .padding(vertical = 6.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        val thumbHeight = 46.dp
        val trackHeightPx = with(density) { (maxHeight - thumbHeight).toPx().coerceAtLeast(1f) }
        val thumbBrush = remember(dragging, CronosCyan, CronosBlue) {
            Brush.verticalGradient(
                listOf(
                    CronosCyan.copy(alpha = if (dragging) 0.95f else 0.78f),
                    CronosBlue.copy(alpha = if (dragging) 0.95f else 0.78f),
                ),
            )
        }

        Box(
            modifier = Modifier
                .offset {
                    val activeFraction = if (dragging) dragFractionState.floatValue else scrollFractionState.value
                    IntOffset(0, (activeFraction * trackHeightPx).roundToInt())
                }
                .width(if (dragging) 10.dp else 6.dp)
                .height(thumbHeight)
                .clip(ScrollbarThumbShape)
                .background(thumbBrush)
                .border(
                    0.8.dp,
                    if (IsLightTheme) Color(0xFF0F172A).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.42f),
                    ScrollbarThumbShape,
                )
                .pointerInput(totalItems, trackHeightPx) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            dragging = true
                            dragFractionState.floatValue = scrollFractionState.value
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            val next = (dragFractionState.floatValue + dragAmount / trackHeightPx).coerceIn(0f, 1f)
                            dragFractionState.floatValue = next
                            val targetIndex = (next * (totalItems - 1)).roundToInt().coerceIn(0, totalItems - 1)
                            scrollJob?.cancel()
                            scrollJob = scope.launch { listState.scrollToItem(targetIndex) }
                        },
                    )
                },
        )
    }
}
