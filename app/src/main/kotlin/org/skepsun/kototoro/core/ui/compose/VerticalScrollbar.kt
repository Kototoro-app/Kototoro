package org.skepsun.kototoro.core.ui.compose

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputEventHandler
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.skepsun.kototoro.R
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

private const val SCROLLBAR_HIDE_DELAY_MS = 1000L

/**
 * Width of the scrollbar's drag strip, which owns every touch landing inside it. Trailing-edge
 * controls on scrollable content have to stay clear of this strip or their taps become drags.
 */
internal val FastScrollTouchWidth = 36.dp
private val FastScrollInsetEnd = 2.dp

/**
 * CompositionLocal indicating whether a scrollbar is actively visible or being dragged.
 * Used by parent chrome and overlay elements (e.g. Space switcher handle) to dynamically avoid overlapping.
 */
val LocalScrollbarActive = compositionLocalOf<MutableState<Boolean>> { mutableStateOf(false) }

@Immutable
data class ScrollbarTimelineSection(
    val label: String,
    val firstItemIndex: Int,
    val itemCount: Int,
)

@Immutable
data class ScrollbarTimeline(
    val sections: List<ScrollbarTimelineSection>,
    val zeroHeightIndices: Set<Int> = emptySet(),
) {
    fun sectionIndexForItem(itemIndex: Int): Int {
        if (sections.isEmpty()) return -1
        var low = 0
        var high = sections.lastIndex
        var result = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (sections[mid].firstItemIndex <= itemIndex) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    fun labelForItem(itemIndex: Int): String? {
        val index = sectionIndexForItem(itemIndex)
        return sections.getOrNull(index)?.label
    }
}

private data class ScrollbarTimelineMarker(
    val position: Float,
    val intensity: Float,
)

@Composable
fun BoxScope.VerticalScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    width: Dp = dimensionResource(R.dimen.fastscroll_handle_width),
    color: Color = Color.Unspecified,
    trackColor: Color = Color.Transparent,
    draggable: Boolean = true,
    alwaysVisible: Boolean = false,
    endInset: Dp = FastScrollInsetEnd,
    labelProvider: ((Int) -> String)? = null,
    timeline: ScrollbarTimeline? = null,
) {
    val estimator = remember { ScrollbarSectionEstimator() }
    val zeroHeightIndices = timeline?.zeroHeightIndices ?: emptySet()
    estimator.setZeroHeightIndices(zeroHeightIndices)
    var lastRequestedIndex by remember { mutableIntStateOf(-1) }
    var lastRequestedOffset by remember { mutableIntStateOf(-1) }
    var lastDragFraction by remember { mutableFloatStateOf(-1f) }
    var lastDragUsedJump by remember { mutableStateOf(false) }

    fun targetIndexForFraction(fraction: Float, layoutInfo: LazyListLayoutInfo): Int {
        val totalItems = layoutInfo.totalItemsCount
        if (totalItems <= 0) return 0
        if (fraction <= 0.001f) return 0
        if (fraction >= 0.999f) return totalItems - 1
        return estimator.findItemAndOffsetForFraction(fraction, layoutInfo).first
    }

    fun activeDragItemIndex(fraction: Float): Int {
        val layoutInfo = state.layoutInfo
        return if (!lastDragUsedJump && fraction > 0.001f && fraction < 0.999f) {
            layoutInfo.visibleItemsInfo.firstOrNull { it.size > 0 }?.index
                ?: state.firstVisibleItemIndex
        } else {
            targetIndexForFraction(fraction, layoutInfo)
        }
    }

    FastScrollbar(
        modifier = modifier,
        contentPadding = contentPadding,
        width = width,
        color = color,
        trackColor = trackColor,
        draggable = draggable,
        alwaysVisible = alwaysVisible,
        endInset = endInset,
        labelProvider = labelProvider,
        scrollTimelineLabelProvider = timeline?.let { currentTimeline ->
            {
                val topIndex = state.layoutInfo.visibleItemsInfo
                    .firstOrNull { it.size > 0 }
                    ?.index
                    ?: state.firstVisibleItemIndex
                currentTimeline.labelForItem(topIndex)
            }
        },
        timelineLabelProvider = timeline?.let { currentTimeline ->
            { fraction ->
                currentTimeline.labelForItem(activeDragItemIndex(fraction))
            }
        },
        timelineSectionProvider = timeline?.let { currentTimeline ->
            { fraction ->
                currentTimeline.sectionIndexForItem(activeDragItemIndex(fraction))
            }
        },
        timelineMarkerProvider = timeline?.let { currentTimeline ->
            {
                val sections = currentTimeline.sections
                if (sections.isEmpty()) {
                    emptyList()
                } else {
                    val layoutInfo = state.layoutInfo
                    val maxItemCount = sections.maxOf { it.itemCount }.coerceAtLeast(1)
                    val maxLogCount = ln((maxItemCount + 1).toDouble()).toFloat().coerceAtLeast(1f)
                    sections.map { section ->
                        val logCount = ln((section.itemCount.coerceAtLeast(1) + 1).toDouble()).toFloat()
                        ScrollbarTimelineMarker(
                            position = estimator.estimateFractionForItem(section.firstItemIndex, layoutInfo),
                            intensity = (logCount / maxLogCount).coerceIn(0f, 1f),
                        )
                    }
                }
            }
        },
        totalItemsCount = { state.layoutInfo.totalItemsCount },
        visibleItemsCount = { state.layoutInfo.visibleItemsInfo.size },
        scrollFraction = { estimator.computeFraction(state.layoutInfo) },
        isScrollInProgress = { state.isScrollInProgress },
        onDragLifecycleChanged = { dragging, grabbedHandle, startFraction ->
            lastRequestedIndex = -1
            lastRequestedOffset = -1
            lastDragUsedJump = false
            lastDragFraction = if (dragging && grabbedHandle) startFraction else -1f
        },
        onFastScrollToFraction = { fraction ->
            val layoutInfo = state.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            if (totalItems <= 0) return@FastScrollbar

            if (fraction <= 0.001f) {
                lastDragFraction = 0f
                lastDragUsedJump = true
                if (lastRequestedIndex != 0 || lastRequestedOffset != 0) {
                    lastRequestedIndex = 0
                    lastRequestedOffset = 0
                    state.requestScrollToItem(0, 0)
                }
                return@FastScrollbar
            }
            if (fraction >= 0.999f) {
                lastDragFraction = 1f
                lastDragUsedJump = true
                val endIdx = totalItems - 1
                if (lastRequestedIndex != endIdx || lastRequestedOffset != Int.MAX_VALUE) {
                    lastRequestedIndex = endIdx
                    lastRequestedOffset = Int.MAX_VALUE
                    state.requestScrollToItem(endIdx, Int.MAX_VALUE)
                }
                return@FastScrollbar
            }

            val prevFraction = lastDragFraction
            lastDragFraction = fraction
            if (prevFraction >= 0f) {
                val maxScrollPx = estimator.getTotalScrollRange(layoutInfo)
                val deltaPx = (fraction - prevFraction) * maxScrollPx
                val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset)
                    .toFloat()
                    .coerceAtLeast(1f)
                if (abs(deltaPx) <= viewportHeight * 1.5f) {
                    lastDragUsedJump = false
                    lastRequestedIndex = -1
                    lastRequestedOffset = -1
                    if (deltaPx.isFinite() && deltaPx != 0f) {
                        state.dispatchRawDelta(deltaPx)
                    }
                    return@FastScrollbar
                }
            }

            lastDragUsedJump = true
            val (targetIndex, targetOffset) = estimator.findItemAndOffsetForFraction(fraction, layoutInfo)
            if (targetIndex != lastRequestedIndex || targetOffset != lastRequestedOffset) {
                lastRequestedIndex = targetIndex
                lastRequestedOffset = targetOffset
                state.requestScrollToItem(targetIndex, targetOffset)
            }
        },
    )
}

@Composable
fun BoxScope.VerticalScrollbar(
    state: LazyGridState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    width: Dp = dimensionResource(R.dimen.fastscroll_handle_width),
    color: Color = Color.Unspecified,
    trackColor: Color = Color.Transparent,
    draggable: Boolean = true,
    alwaysVisible: Boolean = false,
    endInset: Dp = FastScrollInsetEnd,
    labelProvider: ((Int) -> String)? = null,
) {
    val estimator = remember { GridScrollbarEstimator() }
    FastScrollbar(
        modifier = modifier,
        contentPadding = contentPadding,
        width = width,
        color = color,
        trackColor = trackColor,
        draggable = draggable,
        alwaysVisible = alwaysVisible,
        endInset = endInset,
        labelProvider = labelProvider,
        scrollTimelineLabelProvider = null,
        timelineLabelProvider = null,
        timelineSectionProvider = null,
        timelineMarkerProvider = null,
        totalItemsCount = { state.layoutInfo.totalItemsCount },
        visibleItemsCount = { state.layoutInfo.visibleItemsInfo.size },
        scrollFraction = { estimator.computeFraction(state) },
        isScrollInProgress = { state.isScrollInProgress },
        onDragLifecycleChanged = { _, _, _ -> },
        onFastScrollToFraction = { fraction ->
            val layoutInfo = state.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            if (totalItems <= 0) return@FastScrollbar
            if (fraction <= 0.001f) {
                state.requestScrollToItem(0, 0)
                return@FastScrollbar
            }
            if (fraction >= 0.999f) {
                state.requestScrollToItem(totalItems - 1, Int.MAX_VALUE)
                return@FastScrollbar
            }
            val (_, targetOffset, targetIndex) = estimator.findRowAndOffsetForFraction(fraction, layoutInfo)
            state.requestScrollToItem(targetIndex, targetOffset)
        },
    )
}

@Composable
private fun BoxScope.FastScrollbar(
    modifier: Modifier,
    contentPadding: PaddingValues,
    width: Dp,
    color: Color,
    trackColor: Color,
    draggable: Boolean,
    alwaysVisible: Boolean,
    endInset: Dp,
    labelProvider: ((Int) -> String)?,
    scrollTimelineLabelProvider: (() -> String?)?,
    timelineLabelProvider: ((Float) -> String?)?,
    timelineSectionProvider: ((Float) -> Int)?,
    timelineMarkerProvider: (() -> List<ScrollbarTimelineMarker>)?,
    totalItemsCount: () -> Int,
    visibleItemsCount: () -> Int,
    scrollFraction: () -> Float,
    isScrollInProgress: () -> Boolean,
    onDragLifecycleChanged: (dragging: Boolean, grabbedHandle: Boolean, startFraction: Float) -> Unit,
    onFastScrollToFraction: (Float) -> Unit,
) {
    val rootView = LocalView.current
    val localScrollbarActive = LocalScrollbarActive.current
    val showScrollbar by remember {
        derivedStateOf {
            val totalItems = totalItemsCount()
            totalItems > 0 && totalItems > visibleItemsCount()
        }
    }

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var keepVisible by remember { mutableStateOf(false) }
    var lastBubbleIndex by remember { mutableIntStateOf(-1) }
    var trackHeightPx by remember { mutableFloatStateOf(0f) }
    var bubbleText by remember { mutableStateOf<String?>(null) }
    val scrolling = isScrollInProgress()

    LaunchedEffect(scrolling, isDragging, showScrollbar) {
        if ((scrolling || isDragging) && showScrollbar) {
            keepVisible = true
        } else {
            delay(SCROLLBAR_HIDE_DELAY_MS)
            keepVisible = false
        }
    }

    val isActive = showScrollbar && (alwaysVisible || keepVisible || isDragging)
    // The pointer handler outlives recompositions, so it reads these through updated state.
    val currentIsActive by rememberUpdatedState(isActive)
    val latestScrollFraction by rememberUpdatedState(scrollFraction)
    DisposableEffect(isActive) {
        localScrollbarActive.value = isActive
        onDispose {
            localScrollbarActive.value = false
        }
    }

    val targetAlpha = if (isActive) 1f else 0f
    val alpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = if (targetAlpha > 0f) 150 else 300),
        label = "ScrollbarAlpha",
    )

    val density = LocalDensity.current
    val handleColor = if (color == Color.Unspecified) {
        if (isDragging) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        }
    } else {
        color
    }
    val handleHeight = dimensionResource(R.dimen.fastscroll_handle_height)
    val handleRadius = dimensionResource(R.dimen.fastscroll_handle_radius)
    val scrollbarMarginTop = dimensionResource(R.dimen.fastscroll_scrollbar_margin_top)
    val scrollbarMarginBottom = dimensionResource(R.dimen.fastscroll_scrollbar_margin_bottom)
    val layoutDirection = LocalLayoutDirection.current
    val effectiveTopPadding = contentPadding.calculateTopPadding() + scrollbarMarginTop
    val effectiveBottomPadding = contentPadding.calculateBottomPadding() + scrollbarMarginBottom
    val effectiveEndPadding = contentPadding.calculateEndPadding(layoutDirection)
    val handleWidthPx = with(density) { width.toPx() }
    val handleHeightPx = with(density) { handleHeight.toPx() }
    val handleRadiusPx = with(density) { handleRadius.toPx() }
    val handleEndPaddingPx = with(density) { endInset.toPx() }

    Box(
        modifier = modifier
            .align(Alignment.CenterEnd)
            .fillMaxHeight()
            .padding(
                top = effectiveTopPadding,
                bottom = effectiveBottomPadding,
                end = effectiveEndPadding,
            )
            .width(FastScrollTouchWidth)
            .then(
                if (draggable) {
                    Modifier.fastScrollbarPointerInput(
                        rootView = rootView,
                        showScrollbar = { showScrollbar },
                        handleVisible = { currentIsActive },
                        handleFraction = { if (isDragging) dragFraction else latestScrollFraction() },
                        handleHeightPx = handleHeightPx,
                        onDragStart = { grabbedHandle, startFraction ->
                            isDragging = true
                            keepVisible = true
                            lastBubbleIndex = -1
                            onDragLifecycleChanged(true, grabbedHandle, startFraction)
                        },
                        onDragStop = {
                            isDragging = false
                            bubbleText = null
                            onDragLifecycleChanged(false, false, 0f)
                        },
                        onDragFraction = { fraction ->
                            dragFraction = fraction
                            onFastScrollToFraction(fraction)
                            if (timelineLabelProvider != null) {
                                val sectionIndex = timelineSectionProvider?.invoke(fraction) ?: -1
                                if (sectionIndex != lastBubbleIndex) {
                                    if (lastBubbleIndex >= 0) {
                                        rootView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    lastBubbleIndex = sectionIndex
                                }
                                val newLabel = timelineLabelProvider(fraction)
                                if (newLabel != bubbleText) {
                                    bubbleText = newLabel
                                }
                            } else if (labelProvider != null) {
                                val total = totalItemsCount()
                                if (total > 0) {
                                    val targetIndex = (fraction * (total - 1)).roundToInt().coerceIn(0, total - 1)
                                    if (targetIndex != lastBubbleIndex) {
                                        lastBubbleIndex = targetIndex
                                        val newLabel = labelProvider(targetIndex)
                                        if (newLabel != bubbleText) {
                                            bubbleText = newLabel
                                            rootView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        }
                                    }
                                }
                            }
                        },
                    )
                } else {
                    Modifier
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { size -> trackHeightPx = size.height.toFloat() },
        ) {
            val totalItems = totalItemsCount()
            val visibleItems = visibleItemsCount()
            val currentScrollFraction = if (isDragging) {
                dragFraction
            } else {
                scrollFraction()
            }
            val barHeightPx = handleHeightPx.coerceAtMost(trackHeightPx)
            val barTopPx = (trackHeightPx - barHeightPx) * currentScrollFraction.coerceIn(0f, 1f)
            val timelineLabel = if (scrolling && !isDragging) {
                scrollTimelineLabelProvider?.invoke()
            } else {
                null
            }
            val visibleBubbleText = if (isDragging) bubbleText else timelineLabel

            if (draggable && isActive) {
                // Exclude only the handle from system gestures: excluding the whole track would swallow
                // the edge back gesture along the full height of every scrolled list.
                Box(
                    modifier = Modifier
                        .offset { IntOffset(0, barTopPx.roundToInt()) }
                        .fillMaxWidth()
                        .height(handleHeight)
                        .systemGestureExclusion(),
                )
            }

            Canvas(modifier = Modifier.fillMaxSize()) {
                if (alpha <= 0f || !showScrollbar || totalItems <= 0 || visibleItems <= 0 || totalItems <= visibleItems) {
                    return@Canvas
                }

                val barLeft = size.width - handleEndPaddingPx - handleWidthPx
                val trackWidthPx = (handleWidthPx / 3f).coerceAtLeast(1f)
                drawRoundRect(
                    color = trackColor.copy(alpha = trackColor.alpha * alpha),
                    topLeft = Offset(
                        x = barLeft + (handleWidthPx - trackWidthPx) / 2f,
                        y = 0f,
                    ),
                    size = Size(trackWidthPx, size.height),
                        cornerRadius = CornerRadius(trackWidthPx / 2f),
                    )
                timelineMarkerProvider?.invoke()?.forEach { marker ->
                    val markerY = (size.height - barHeightPx) * marker.position + barHeightPx / 2f
                    val markerRadius = (trackWidthPx * (0.55f + marker.intensity * 0.55f))
                        .coerceIn(1.5f, 3.5f)
                    drawCircle(
                        color = handleColor.copy(alpha = 0.58f * alpha),
                        radius = markerRadius,
                        center = Offset(
                            x = barLeft + handleWidthPx / 2f,
                            y = markerY,
                        ),
                    )
                }
                drawRoundRect(
                    color = handleColor.copy(alpha = handleColor.alpha * alpha),
                    topLeft = Offset(barLeft, barTopPx),
                    size = Size(handleWidthPx, barHeightPx),
                    cornerRadius = CornerRadius(handleRadiusPx),
                )
            }

            if ((isDragging || scrolling) && !visibleBubbleText.isNullOrEmpty() && alpha > 0f && showScrollbar) {
                FastScrollBubble(
                    text = visibleBubbleText.orEmpty(),
                    barTopPx = barTopPx,
                    barHeightPx = barHeightPx,
                    trackHeightPx = trackHeightPx,
                    alpha = alpha,
                    endOffset = endInset + width + 10.dp,
                    isDragging = isDragging,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
        }
    }
}

@Composable
private fun FastScrollBubble(
    text: String,
    barTopPx: Float,
    barHeightPx: Float,
    trackHeightPx: Float,
    alpha: Float,
    endOffset: Dp,
    isDragging: Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val minHeight = 28.dp
    val minHeightPx = with(density) { minHeight.toPx() }
    val bubbleTopPx = (barTopPx + barHeightPx / 2f - minHeightPx / 2f)
        .coerceIn(0f, (trackHeightPx - minHeightPx).coerceAtLeast(0f))
    val containerColor = if (isDragging) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = if (isDragging) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val border = if (isDragging) {
        null
    } else {
        BorderStroke(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.24f))
    }
    Surface(
        modifier = modifier
            .wrapContentSize(unbounded = true, align = Alignment.TopEnd)
            .padding(end = endOffset)
            .offset { IntOffset(0, bubbleTopPx.roundToInt()) }
            .graphicsLayer { this.alpha = alpha }
            .heightIn(min = minHeight)
            .widthIn(min = minHeight),
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        border = border,
        shadowElevation = if (isDragging) 3.dp else 2.dp,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun Modifier.fastScrollbarPointerInput(
    rootView: View,
    showScrollbar: () -> Boolean,
    handleVisible: () -> Boolean,
    handleFraction: () -> Float,
    handleHeightPx: Float,
    onDragStart: (grabbedHandle: Boolean, startFraction: Float) -> Unit,
    onDragStop: () -> Unit,
    onDragFraction: (fraction: Float) -> Unit,
): Modifier = this then SiblingSharedPointerInputElement(rootView, handleHeightPx) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (!showScrollbar()) {
            return@awaitEachGesture
        }
        val slop = viewConfiguration.touchSlop
        // Both the handle and the track only start a drag on a deliberate vertical move. A touch that
        // moves sideways first is the edge back gesture (pager) and must not be consumed here.
        var startY = down.position.y
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if (!change.pressed) return@awaitEachGesture
            val delta = change.position - down.position
            if (abs(delta.x) > slop && abs(delta.x) >= abs(delta.y)) return@awaitEachGesture
            if (abs(delta.y) > slop) {
                // The content under the band sees this gesture too; claim it before its own drag starts.
                change.consume()
                startY = change.position.y
                break
            }
        }

        rootView.parent?.requestDisallowInterceptTouchEvent(true)
        val startFraction = handleFraction().coerceIn(0f, 1f)
        val availableHeight = (size.height - handleHeightPx).coerceAtLeast(1f)
        val currentHandleTop = availableHeight * startFraction
        // Preserve the touch offset inside the handle when the user grabs the handle directly,
        // so dragging from the top (or bottom) of the handle moves 1:1 with zero dead zone or jump.
        val grabbedHandle = handleVisible() && down.position.y in currentHandleTop..(currentHandleTop + handleHeightPx)
        val grabOffset = if (grabbedHandle) {
            down.position.y - currentHandleTop
        } else {
            handleHeightPx / 2f
        }
        onDragStart(grabbedHandle, startFraction)
        down.consume()

        fun updateFraction(y: Float) {
            val currentAvailableHeight = (size.height - handleHeightPx).coerceAtLeast(1f)
            val fraction = (y - grabOffset).coerceIn(0f, currentAvailableHeight) / currentAvailableHeight
            onDragFraction(fraction)
        }

        try {
            updateFraction(startY)
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    break
                }
                change.consume()
                updateFraction(change.position.y)
            }
        } finally {
            onDragStop()
            rootView.parent?.requestDisallowInterceptTouchEvent(false)
        }
    }
}

/**
 * A pointer input that lets the content it overlaps see the same touches. The fast scroller's band is a
 * sibling drawn over the list's right edge; as a plain `pointerInput` it kept every touch there to itself,
 * so nothing under the last 36dp of the screen could be tapped even while no scrollbar was showing.
 */
private data class SiblingSharedPointerInputElement(
    private val key1: Any?,
    private val key2: Any?,
    private val handler: PointerInputEventHandler,
) : ModifierNodeElement<SiblingSharedPointerInputNode>() {
    override fun create() = SiblingSharedPointerInputNode(handler)

    override fun update(node: SiblingSharedPointerInputNode) = node.update(handler)

    // The handler reads its inputs through state, like a keyed pointerInput block: only the keys restart it.
    override fun equals(other: Any?): Boolean =
        other is SiblingSharedPointerInputElement && key1 == other.key1 && key2 == other.key2

    override fun hashCode(): Int = 31 * key1.hashCode() + key2.hashCode()
}

private class SiblingSharedPointerInputNode(
    handler: PointerInputEventHandler,
) : DelegatingNode(), PointerInputModifierNode {
    private val input = delegate(SuspendingPointerInputModifierNode(handler))

    fun update(handler: PointerInputEventHandler) {
        input.pointerInputEventHandler = handler
    }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) =
        input.onPointerEvent(pointerEvent, pass, bounds)

    override fun onCancelPointerInput() = input.onCancelPointerInput()

    override fun sharePointerInputWithSiblings(): Boolean = true
}

internal class ItemHeightTracker(initialCapacity: Int = 128) {
    private var capacity = initialCapacity
    private var treeHeight = LongArray(capacity + 1)
    private var treeCount = IntArray(capacity + 1)
    private var heights = IntArray(capacity) { UNKNOWN_HEIGHT }

    var totalKnownCount: Int = 0
        private set
    var totalPositiveCount: Int = 0
        private set
    var totalKnownHeight: Long = 0L
        private set

    fun reset(expectedCapacity: Int = 128) {
        val newCap = maxOf(expectedCapacity, 16)
        capacity = newCap
        treeHeight = LongArray(newCap + 1)
        treeCount = IntArray(newCap + 1)
        heights = IntArray(newCap) { UNKNOWN_HEIGHT }
        totalKnownCount = 0
        totalPositiveCount = 0
        totalKnownHeight = 0L
    }

    fun ensureCapacity(requiredSize: Int) {
        if (requiredSize > capacity) {
            val newCap = maxOf(requiredSize, capacity * 2)
            val oldHeights = heights
            val newHeights = IntArray(newCap) { UNKNOWN_HEIGHT }
            System.arraycopy(oldHeights, 0, newHeights, 0, minOf(oldHeights.size, newCap))
            heights = newHeights

            val newTreeHeight = LongArray(newCap + 1)
            val newTreeCount = IntArray(newCap + 1)
            for (i in oldHeights.indices) {
                val h = oldHeights[i]
                if (h != UNKNOWN_HEIGHT) {
                    if (h > 0) {
                        addLong(newTreeHeight, i + 1, h.toLong(), newCap)
                    }
                    addInt(newTreeCount, i + 1, 1, newCap)
                }
            }
            treeHeight = newTreeHeight
            treeCount = newTreeCount
            capacity = newCap
        }
    }

    fun setHeight(index: Int, height: Int) {
        if (index < 0 || height < 0) return
        ensureCapacity(index + 1)
        val oldHeight = heights[index]
        if (oldHeight == height) return
        heights[index] = height
        if (oldHeight == UNKNOWN_HEIGHT) {
            totalKnownCount++
            addInt(treeCount, index + 1, 1, capacity)
            if (height > 0) {
                totalPositiveCount++
                addLong(treeHeight, index + 1, height.toLong(), capacity)
                totalKnownHeight += height.toLong()
            }
        } else {
            val delta = (height - oldHeight).toLong()
            if (delta != 0L) {
                addLong(treeHeight, index + 1, delta, capacity)
                totalKnownHeight += delta
            }
            if (oldHeight == 0 && height > 0) {
                totalPositiveCount++
            } else if (oldHeight > 0 && height == 0) {
                totalPositiveCount--
            }
        }
    }

    fun getHeight(index: Int): Int {
        if (index < 0 || index >= capacity) return UNKNOWN_HEIGHT
        return heights[index]
    }

    fun getKnownHeightBefore(untilIndex: Int): Long {
        if (untilIndex <= 0) return 0L
        return queryLong(treeHeight, minOf(untilIndex, capacity))
    }

    fun getKnownCountBefore(untilIndex: Int): Int {
        if (untilIndex <= 0) return 0
        return queryInt(treeCount, minOf(untilIndex, capacity))
    }

    private fun addLong(tree: LongArray, index: Int, delta: Long, cap: Int) {
        var idx = index
        while (idx <= cap) {
            tree[idx] += delta
            idx += idx and -idx
        }
    }

    private fun addInt(tree: IntArray, index: Int, delta: Int, cap: Int) {
        var idx = index
        while (idx <= cap) {
            tree[idx] += delta
            idx += idx and -idx
        }
    }

    private fun queryLong(tree: LongArray, index: Int): Long {
        var sum = 0L
        var idx = index
        while (idx > 0) {
            sum += tree[idx]
            idx -= idx and -idx
        }
        return sum
    }

    private fun queryInt(tree: IntArray, index: Int): Int {
        var sum = 0
        var idx = index
        while (idx > 0) {
            sum += tree[idx]
            idx -= idx and -idx
        }
        return sum
    }

    companion object {
        const val UNKNOWN_HEIGHT = -1
    }
}

internal class ScrollbarSectionEstimator {
    private val tracker = ItemHeightTracker()
    private val observedHeights = HashMap<Int, Int>()
    private var cachedTypicalHeight = 0f
    private var typicalHeightDirty = true
    private var lastTotalItems = 0
    private var smoothedTotalHeight = 0f
    private var zeroHeightIndices: Set<Int> = emptySet()

    fun setZeroHeightIndices(indices: Set<Int>) {
        if (zeroHeightIndices == indices) return
        zeroHeightIndices = indices
        if (lastTotalItems > 0) {
            tracker.reset(lastTotalItems)
            observedHeights.clear()
            cachedTypicalHeight = 0f
            typicalHeightDirty = true
            smoothedTotalHeight = 0f
            applyZeroHeightIndices(lastTotalItems)
        }
    }

    private fun recordObservedHeight(index: Int, size: Int) {
        if (size <= 0) return
        val prev = observedHeights.put(index, size)
        if (prev != size) {
            typicalHeightDirty = true
        }
    }

    private fun applyZeroHeightIndices(totalItems: Int) {
        for (index in zeroHeightIndices) {
            if (index in 0 until totalItems) {
                tracker.setHeight(index, 0)
            }
        }
    }

    /**
     * Uses the median of observed positive item heights so tall top headers (e.g. Feed's
     * UpdatedContentCarousel) do not inflate the estimated height of regular list items below.
     */
    private fun averageItemHeight(layoutInfo: LazyListLayoutInfo): Float {
        if (observedHeights.isNotEmpty()) {
            if (typicalHeightDirty || cachedTypicalHeight <= 0f) {
                val sorted = IntArray(observedHeights.size)
                var i = 0
                for (h in observedHeights.values) {
                    sorted[i++] = h
                }
                sorted.sort()
                val mid = sorted.size / 2
                cachedTypicalHeight = if (sorted.size % 2 == 1) {
                    sorted[mid].toFloat()
                } else {
                    (sorted[mid - 1] + sorted[mid]) / 2f
                }
                typicalHeightDirty = false
            }
            return cachedTypicalHeight
        }
        val positiveSizes = layoutInfo.visibleItemsInfo.filter { it.size > 0 }
        return if (positiveSizes.isNotEmpty()) {
            positiveSizes.map { it.size }.average().toFloat()
        } else {
            100f
        }
    }

    private fun ensurePrimed(layoutInfo: LazyListLayoutInfo) {
        val totalItems = layoutInfo.totalItemsCount
        if (totalItems <= 0) return
        val resetNeeded = totalItems != lastTotalItems
        if (resetNeeded) {
            lastTotalItems = totalItems
            tracker.reset(totalItems)
            observedHeights.clear()
            cachedTypicalHeight = 0f
            typicalHeightDirty = true
            smoothedTotalHeight = 0f
            applyZeroHeightIndices(totalItems)
        }
        if (resetNeeded || smoothedTotalHeight <= 0f) {
            for (item in layoutInfo.visibleItemsInfo) {
                tracker.setHeight(item.index, item.size)
                recordObservedHeight(item.index, item.size)
            }
            val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).toFloat()
            val avgItemHeight = averageItemHeight(layoutInfo)
            val unknownTotal = (totalItems - tracker.totalKnownCount).coerceAtLeast(0)
            val estimatedTotalHeight = tracker.totalKnownHeight + unknownTotal * avgItemHeight
            smoothedTotalHeight = (estimatedTotalHeight - viewportHeight).coerceAtLeast(1f)
        }
    }

    fun computeFraction(layoutInfo: LazyListLayoutInfo): Float {
        val visibleItems = layoutInfo.visibleItemsInfo
        val totalItems = layoutInfo.totalItemsCount
        if (visibleItems.isEmpty() || totalItems <= visibleItems.size) {
            return 0f
        }
        if (totalItems != lastTotalItems) {
            lastTotalItems = totalItems
            tracker.reset(totalItems)
            observedHeights.clear()
            cachedTypicalHeight = 0f
            typicalHeightDirty = true
            smoothedTotalHeight = 0f
            applyZeroHeightIndices(totalItems)
        }

        for (item in visibleItems) {
            tracker.setHeight(item.index, item.size)
            recordObservedHeight(item.index, item.size)
        }

        val topItem = visibleItems.firstOrNull { it.size > 0 } ?: visibleItems.first()
        val bottomItem = visibleItems.last()
        val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).toFloat()

        val avgItemHeight = averageItemHeight(layoutInfo)

        val knownBefore = tracker.getKnownHeightBefore(topItem.index)
        val countBefore = tracker.getKnownCountBefore(topItem.index)
        val unknownBefore = (topItem.index - countBefore).coerceAtLeast(0)
        val scrolledPx = (knownBefore + unknownBefore * avgItemHeight - topItem.offset).coerceAtLeast(0f)

        val unknownTotal = (totalItems - tracker.totalKnownCount).coerceAtLeast(0)
        val estimatedTotalHeight = tracker.totalKnownHeight + unknownTotal * avgItemHeight
        val maxScrollPx = (estimatedTotalHeight - viewportHeight).coerceAtLeast(1f)

        smoothedTotalHeight = if (smoothedTotalHeight <= 0f) {
            maxScrollPx
        } else {
            smoothedTotalHeight * 0.95f + maxScrollPx * 0.05f
        }

        val firstVisible = visibleItems.first()
        if (firstVisible.index == 0 && firstVisible.offset >= 0) {
            return 0f
        }
        if (bottomItem.index == totalItems - 1) {
            val bottomOffset = (bottomItem.offset + bottomItem.size).toFloat()
            if (bottomOffset <= viewportHeight) {
                return 1f
            }
        }

        return (scrolledPx / smoothedTotalHeight).coerceIn(0f, 1f)
    }

    fun getTotalScrollRange(layoutInfo: LazyListLayoutInfo): Float {
        ensurePrimed(layoutInfo)
        val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).toFloat()
        return if (smoothedTotalHeight > 0f) smoothedTotalHeight else viewportHeight
    }

    fun estimateFractionForItem(index: Int, layoutInfo: LazyListLayoutInfo): Float {
        val totalItems = layoutInfo.totalItemsCount
        if (totalItems <= 0) return 0f
        val maxScrollPx = getTotalScrollRange(layoutInfo)
        if (maxScrollPx <= 0f) return 0f
        val clampedIndex = index.coerceIn(0, totalItems - 1)
        val avgItemHeight = averageItemHeight(layoutInfo)
        val known = tracker.getKnownHeightBefore(clampedIndex)
        val count = tracker.getKnownCountBefore(clampedIndex)
        val unknown = (clampedIndex - count).coerceAtLeast(0)
        val startOfIndex = known + unknown * avgItemHeight
        return (startOfIndex / maxScrollPx).coerceIn(0f, 1f)
    }

    fun findItemAndOffsetForFraction(fraction: Float, layoutInfo: LazyListLayoutInfo): Pair<Int, Int> {
        val totalItems = layoutInfo.totalItemsCount
        if (totalItems <= 0) return 0 to 0
        if (fraction <= 0.001f) return 0 to 0
        if (fraction >= 0.999f) return (totalItems - 1) to Int.MAX_VALUE

        val maxScrollPx = getTotalScrollRange(layoutInfo)
        val targetPx = (fraction * maxScrollPx).coerceAtLeast(0f)

        // Cache actual visible heights without mutating tracker/smoothedTotalHeight so the
        // drag scale stays frozen while each item's intra-item offset uses its true pixel height.
        for (item in layoutInfo.visibleItemsInfo) {
            if (item.size > 0) {
                observedHeights[item.index] = item.size
            }
        }

        val avgItemHeight = averageItemHeight(layoutInfo)

        var low = 0
        var high = totalItems - 1
        var bestIndex = 0
        var bestOffset = 0
        var bestProgress = 0f

        while (low <= high) {
            val mid = (low + high) ushr 1
            val known = tracker.getKnownHeightBefore(mid)
            val count = tracker.getKnownCountBefore(mid)
            val unknown = (mid - count).coerceAtLeast(0)
            val startOfMid = known + unknown * avgItemHeight

            val knownHeight = tracker.getHeight(mid)
            val midHeight = if (knownHeight != ItemHeightTracker.UNKNOWN_HEIGHT) {
                knownHeight
            } else {
                avgItemHeight.toInt().coerceAtLeast(1)
            }
            val endOfMid = startOfMid + midHeight

            if (targetPx < startOfMid) {
                high = mid - 1
            } else if (targetPx >= endOfMid) {
                low = mid + 1
            } else {
                bestIndex = mid
                bestOffset = (targetPx - startOfMid).toInt().coerceAtLeast(0)
                bestProgress = if (midHeight > 0) {
                    ((targetPx - startOfMid) / midHeight).coerceIn(0f, 1f)
                } else {
                    0f
                }
                break
            }
            if (midHeight > 0) {
                bestIndex = mid
                bestOffset = (targetPx - startOfMid).toInt().coerceAtLeast(0)
                bestProgress = ((targetPx - startOfMid) / midHeight).coerceIn(0f, 1f)
            }
        }

        if (tracker.getHeight(bestIndex) == 0) {
            var next = bestIndex + 1
            while (next < totalItems && tracker.getHeight(next) == 0) {
                next++
            }
            if (next < totalItems) {
                bestIndex = next
                bestOffset = 0
                bestProgress = 0f
            }
        }

        val clampedIndex = bestIndex.coerceIn(0, totalItems - 1)
        val realHeight = observedHeights[clampedIndex]
        val finalOffset = if (realHeight != null && realHeight > 0) {
            (bestProgress * realHeight).roundToInt().coerceIn(0, realHeight - 1)
        } else {
            bestOffset
        }

        return clampedIndex to finalOffset
    }

    fun getMaxSections(): Float {
        val avg = if (tracker.totalPositiveCount > 0) {
            tracker.totalKnownHeight.toFloat() / tracker.totalPositiveCount
        } else {
            100f
        }
        return (smoothedTotalHeight / avg.coerceAtLeast(1f)).coerceAtLeast(1f)
    }
}

internal class GridScrollbarEstimator {
    private val tracker = ItemHeightTracker()
    private var lastKnownColumns = 1
    private var lastTotalItems = 0
    private var smoothedTotalHeight = 0f

    fun computeFraction(state: LazyGridState): Float = computeFraction(state.layoutInfo)

    fun computeFraction(layoutInfo: androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo): Float {
        val visibleItems = layoutInfo.visibleItemsInfo
        val totalItems = layoutInfo.totalItemsCount
        if (visibleItems.isEmpty() || totalItems <= visibleItems.size) {
            return 0f
        }
        if (totalItems != lastTotalItems) {
            lastTotalItems = totalItems
            tracker.reset(totalItems)
            smoothedTotalHeight = 0f
        }

        val rowsInView = visibleItems.groupBy { it.row }
        for ((row, items) in rowsInView) {
            val rowHeight = items.maxOf { it.size.height }
            tracker.setHeight(row, rowHeight)
        }

        val maxColsInView = rowsInView.maxOfOrNull { it.value.size } ?: 1
        if (maxColsInView > lastKnownColumns) {
            lastKnownColumns = maxColsInView
        }

        val startRow = visibleItems.minOf { it.row }
        val startRowOffset = visibleItems.filter { it.row == startRow }.minOf { it.offset.y }
        val endRow = visibleItems.maxOf { it.row }
        val endRowBottom = visibleItems.filter { it.row == endRow }.maxOf { it.offset.y + it.size.height }
        val lastVisibleItemIndex = visibleItems.maxOf { it.index }
        val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).toFloat()

        val avgRowHeight = if (tracker.totalKnownCount > 0) {
            tracker.totalKnownHeight.toFloat() / tracker.totalKnownCount
        } else {
            rowsInView.values.map { it.maxOf { item -> item.size.height } }.average().takeIf { it > 0 }?.toFloat() ?: 200f
        }

        val knownBefore = tracker.getKnownHeightBefore(startRow)
        val countBefore = tracker.getKnownCountBefore(startRow)
        val unknownBefore = (startRow - countBefore).coerceAtLeast(0)
        val scrolledPx = (knownBefore + unknownBefore * avgRowHeight - startRowOffset).coerceAtLeast(0f)

        val columnCount = maxOf(lastKnownColumns, 1)
        val remainingItems = (totalItems - 1 - lastVisibleItemIndex).coerceAtLeast(0)
        val remainingRows = kotlin.math.ceil(remainingItems.toFloat() / columnCount).toInt()
        val totalEstimatedRows = maxOf(endRow + 1 + remainingRows, tracker.totalKnownCount)

        val unknownTotalRows = (totalEstimatedRows - tracker.totalKnownCount).coerceAtLeast(0)
        val estimatedTotalHeight = tracker.totalKnownHeight + unknownTotalRows * avgRowHeight
        val maxScrollPx = (estimatedTotalHeight - viewportHeight).coerceAtLeast(1f)

        smoothedTotalHeight = if (smoothedTotalHeight <= 0f) {
            maxScrollPx
        } else {
            smoothedTotalHeight * 0.95f + maxScrollPx * 0.05f
        }

        if (startRow == 0 && startRowOffset >= 0) {
            return 0f
        }
        if (lastVisibleItemIndex == totalItems - 1 && endRowBottom <= viewportHeight) {
            return 1f
        }

        return (scrolledPx / smoothedTotalHeight).coerceIn(0f, 1f)
    }

    fun getTotalScrollRange(layoutInfo: androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo): Float {
        val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).toFloat()
        return if (smoothedTotalHeight > 0f) smoothedTotalHeight else viewportHeight
    }

    fun findRowAndOffsetForFraction(fraction: Float, layoutInfo: androidx.compose.foundation.lazy.grid.LazyGridLayoutInfo): Triple<Int, Int, Int> {
        val totalItems = layoutInfo.totalItemsCount
        if (totalItems <= 0) return Triple(0, 0, 0)
        if (fraction <= 0.001f) return Triple(0, 0, 0)
        if (fraction >= 0.999f) return Triple(Int.MAX_VALUE, Int.MAX_VALUE, totalItems - 1)

        val maxScrollPx = getTotalScrollRange(layoutInfo)
        val targetPx = (fraction * maxScrollPx).coerceAtLeast(0f)

        val avgRowHeight = if (tracker.totalKnownCount > 0) {
            tracker.totalKnownHeight.toFloat() / tracker.totalKnownCount
        } else {
            200f
        }

        val columnCount = maxOf(lastKnownColumns, 1)
        val totalEstimatedRows = maxOf(tracker.totalKnownCount, (totalItems + columnCount - 1) / columnCount)

        var low = 0
        var high = totalEstimatedRows - 1
        var bestRow = 0
        var bestOffset = 0

        while (low <= high) {
            val mid = (low + high) ushr 1
            val known = tracker.getKnownHeightBefore(mid)
            val count = tracker.getKnownCountBefore(mid)
            val unknown = (mid - count).coerceAtLeast(0)
            val startOfMid = known + unknown * avgRowHeight

            val midHeight = tracker.getHeight(mid).takeIf { it > 0 } ?: avgRowHeight.toInt().coerceAtLeast(1)
            val endOfMid = startOfMid + midHeight

            if (targetPx < startOfMid) {
                high = mid - 1
            } else if (targetPx >= endOfMid) {
                low = mid + 1
            } else {
                bestRow = mid
                bestOffset = (targetPx - startOfMid).toInt().coerceAtLeast(0)
                break
            }
            bestRow = mid
            bestOffset = (targetPx - startOfMid).toInt().coerceAtLeast(0)
        }

        val targetIndex = (bestRow * columnCount).coerceIn(0, totalItems - 1)
        return Triple(bestRow, bestOffset, targetIndex)
    }

    fun getEstimatedTotalRows(): Float {
        val avg = if (tracker.totalKnownCount > 0) {
            tracker.totalKnownHeight.toFloat() / tracker.totalKnownCount
        } else {
            200f
        }
        return (smoothedTotalHeight / avg.coerceAtLeast(1f)).coerceAtLeast(1f)
    }

    fun getColumnCount(): Int = lastKnownColumns.coerceAtLeast(1)
}
