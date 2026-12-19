package org.skepsun.kototoro.list.ui.compose

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.compose.performSelectionHapticFeedback
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle

@Composable
internal fun useGlassSelection() = LocalInterfaceStyle.current == InterfaceStyle.IOS &&
    !LocalUiPresentationConfig.current.isTv

class GlassListSelection(
    val order: ContentSelectionOrder,
    val ids: Set<Long>,
    val active: Boolean,
    val update: (Set<Long>, Boolean) -> Unit,
)

// Layout offsets exclude the content padding. The Long lazy key is the displayed card identity,
// including for a folder. No Paging get() calls, index arithmetic or assumptions about columns.
private fun ScrollableState.hit(point: Offset, left: Float, order: ContentSelectionOrder? = null): Long? = when (this) {
    is LazyGridState -> {
        val layout = layoutInfo
        val x = point.x - left
        val y = point.y + layout.viewportStartOffset
        var nearest: Long? = null
        var bestRow = Float.POSITIVE_INFINITY
        var bestColumn = Float.POSITIVE_INFINITY
        for (cell in layout.visibleItemsInfo) {
            val key = cell.key as? Long ?: continue
            if (order != null && order.position(key) == null) continue
            val dx = x - cell.offset.x
            val dy = y - cell.offset.y
            if (dx >= 0 && dx < cell.size.width && dy >= 0 && dy < cell.size.height) {
                nearest = key
                break
            }
            if (order == null) continue
            val row = maxOf(-dy, dy - cell.size.height, 0f)
            val column = maxOf(-dx, dx - cell.size.width, 0f)
            if (row < bestRow || row == bestRow && column < bestColumn) {
                nearest = key
                bestRow = row
                bestColumn = column
            }
        }
        nearest
    }
    is LazyListState -> {
        val layout = layoutInfo
        val y = point.y + layout.viewportStartOffset
        var nearest: Long? = null
        var best = Float.POSITIVE_INFINITY
        for (cell in layout.visibleItemsInfo) {
            val key = cell.key as? Long ?: continue
            if (order != null && order.position(key) == null) continue
            val dy = y - cell.offset
            if (dy >= 0 && dy < cell.size) {
                nearest = key
                break
            }
            val distance = maxOf(-dy, dy - cell.size)
            if (order != null && distance < best) {
                best = distance
                nearest = key
            }
        }
        nearest
    }
    else -> null
}

// Taps and range snapshots expose the most recently selected title first. This keeps
// artwork independent of hash iteration order without copying the selection on each move.
internal fun Set<Long>.toggleTitle(id: Long, newestFirst: Boolean): Set<Long> = when {
    id in this -> this - id
    newestFirst -> setOf(id) + this
    else -> this + id
}

private class DragSelection(
    private val keys: Set<Long>,
    private val additions: List<Long>,
    private val original: List<Long>,
) : AbstractSet<Long>() {
    override val size get() = keys.size
    override fun contains(element: Long) = element in keys
    override fun iterator() = (additions.asReversed().asSequence() +
        original.asSequence().filter(keys::contains)).iterator()
}

@Composable
internal fun Modifier.rangeGesture(
    selection: GlassListSelection?,
    scroll: ScrollableState,
    padding: PaddingValues,
): Modifier {
    if (selection == null) return this
    val latest by rememberUpdatedState(selection)
    val overlay = LocalSelectionOverlay.current
    val insets by rememberUpdatedState(padding)
    val top by rememberUpdatedState(
        WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding() + 64.dp,
    )
    val bottom by rememberUpdatedState(
        WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues().calculateBottomPadding() + selectionBottomInset,
    )
    val haptics = LocalHapticFeedback.current
    val layoutDirection = LocalLayoutDirection.current
    return pointerInput(scroll, haptics, layoutDirection) {
        coroutineScope {
            awaitEachGesture {
                // Start after the child clickable consumed DOWN. Starting in Initial would let
                // awaitLongPressOrCancellation see that same consumed DOWN as a cancellation.
                val down = awaitFirstDown(requireUnconsumed = false)
                val left = insets.calculateLeftPadding(layoutDirection).toPx()
                val anchor = scroll.hit(down.position, left) ?: return@awaitEachGesture
                // Let the pager, pull-to-refresh or list win until a stationary hold succeeds.
                val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                val start = latest
                if (start.order.position(anchor) == null || scroll.hit(press.position, left) != anchor) {
                    return@awaitEachGesture
                }
                val result = mutableStateSetOf<Long>().apply { addAll(start.ids) }
                val original = start.ids.toList()
                val additions = mutableStateListOf<Long>()
                val range = ContentRangeSelection(start.ids, result, start.order, anchor) { id, added ->
                    if (added) additions.add(id)
                    else if (additions.lastOrNull() == id) additions.removeAt(additions.lastIndex)
                    else additions.remove(id)
                }
                // These are SnapshotStateSet/SnapshotStateList member functions. Their immutable
                // snapshots share storage, unlike the general Kotlin collection extensions.
                fun snapshot() = DragSelection(result.toSet(), additions.toList(), original)
                val anchorRow = (scroll as? LazyGridState)?.layoutInfo?.visibleItemsInfo
                    ?.firstOrNull { it.key == anchor }?.row?.takeIf { it >= 0 }
                var point = press.position
                var dragged = false
                var committed = false
                var invalid = false
                var lastTick = press.uptimeMillis
                val height = size.height
                val edge = 60.dp.toPx()
                val speed = 920.dp.toPx()
                fun move(now: Long) {
                    val id = scroll.hit(point, left, latest.order) ?: return
                    val sameRow = anchorRow != null && scroll.layoutInfo.visibleItemsInfo
                        .firstOrNull { it.key == id }?.row == anchorRow
                    if (range.moveTo(id, onAnchorRow = sameRow)) {
                        latest.update(snapshot(), true)
                        if (now - lastTick >= 60L) {
                            haptics.performSelectionHapticFeedback()
                            lastTick = now
                        }
                    }
                }
                range.moveTo(anchor)
                overlay?.dragging = !start.active
                start.update(snapshot(), true)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                val autoScroll = launch {
                    var previous = withFrameNanos { it }
                    while (true) {
                        val frame = withFrameNanos { it }
                        val seconds = ((frame - previous) / 1e9f).coerceIn(0f, .05f)
                        previous = frame
                        if (!range.accept(latest.order)) {
                            invalid = true
                            latest.update(range.cancel(latest.order), start.active)
                            break
                        }
                        // A still hold, even on a partially visible card, toggles exactly once.
                        if (!dragged) continue
                        val velocity = selectionScrollSpeed(
                            point.y, top.toPx(), height - bottom.toPx(), edge,
                        )
                        val canScroll = when {
                            velocity > 0f -> scroll.canScrollForward
                            velocity < 0f -> scroll.canScrollBackward
                            else -> false
                        }
                        if (canScroll && scroll.scrollBy(velocity * speed * seconds) != 0f) {
                            move(frame / 1_000_000)
                        }
                    }
                }
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.singleOrNull { it.id == press.id } ?: break
                        if (change.isConsumed) break
                        // Own every contact until release, but only the original finger moves the endpoint.
                        event.changes.forEach { it.consume() }
                        if (invalid || !range.accept(latest.order)) break
                        point = change.position
                        if ((point - press.position).getDistance() > viewConfiguration.touchSlop) dragged = true
                        if (dragged) move(change.uptimeMillis)
                        if (!change.pressed) {
                            committed = true
                            if (dragged) haptics.performSelectionHapticFeedback()
                            autoScroll.cancel()
                            var remaining = event.changes.any { it.pressed }
                            while (remaining) {
                                val tail = awaitPointerEvent(PointerEventPass.Initial)
                                tail.changes.forEach { it.consume() }
                                remaining = tail.changes.any { it.pressed }
                            }
                            break
                        }
                    }
                } finally {
                    autoScroll.cancel()
                    overlay?.dragging = false
                    if (!committed && !invalid) latest.update(range.cancel(latest.order), start.active)
                }
            }
        }
    }
}
