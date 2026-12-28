package org.skepsun.kototoro.list.ui.compose

import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.layout.Layout
import kotlinx.coroutines.flow.first
import org.skepsun.kototoro.core.ui.compose.LocalNavAnimatedVisibilityScope
import org.skepsun.kototoro.core.ui.compose.returnCoverMillis

/** What was on screen when a grid gave way to the page it had opened. */
internal class LeftGrid(val width: Int, val opened: Int, val items: List<Item>) {
    class Item(val key: Int, val row: Int, val height: Int)

    fun toIntArray(): IntArray = IntArray(HEADER + items.size * FIELDS) { i ->
        when (i) {
            0 -> width
            1 -> opened
            else -> items[(i - HEADER) / FIELDS].run {
                when ((i - HEADER) % FIELDS) {
                    0 -> key
                    1 -> row
                    else -> height
                }
            }
        }
    }

    companion object {
        private const val HEADER = 2
        private const val FIELDS = 3

        fun of(saved: IntArray) = LeftGrid(
            width = saved[0],
            opened = saved[1],
            items = (HEADER until saved.size step FIELDS).map { Item(saved[it], saved[it + 1], saved[it + 2]) },
        )
    }
}

/**
 * Spreads the rebuilding of a grid over the first frames of the way back from a page it opened.
 *
 * The page takes the grid's place, so going back builds every visible card again. In one go that took several frames'
 * time and the page stood still. Here the first frame has only the card whose cover flies back. The others follow row
 * by row while the page still hides them. Until then an empty box of the same size keeps the place of each.
 */
internal class GridReturnBuild(private val left: LeftGrid? = null) {
    private class Waiting(val height: Int, val isBuilt: MutableState<Boolean>)

    private var waiting = emptyMap<Int, Waiting>()
    private var rows = emptyList<MutableState<Boolean>>()
    private var limitNanos = 0L

    /** The card tapped last, normally the one that opened a page. Without one, the grid comes back in one go. */
    private var opened: Int? = left?.opened

    fun onOpen(key: Any) {
        opened = key.hashCode()
    }

    /** Until now the way back could still be cancelled. From here on another way may lead out of the grid. */
    fun onReturned() {
        if (opened == left?.opened) opened = null
    }

    /**
     * Holds the cards back while a page covers the grid for [coverMillis]. Only a grid of the same [width] can keep
     * the places that it had.
     */
    fun start(width: Int, coverMillis: Int) {
        if (left == null || left.width != width || coverMillis <= 0) return
        limitNanos = coverMillis * 1_000_000L / ROWS_LIMIT_DIVISOR
        val byRow = left.items.groupBy { it.row }.toSortedMap().mapValues { mutableStateOf(false) }
        waiting = left.items.filter { it.key != left.opened }
            .associate { it.key to Waiting(it.height, byRow.getValue(it.row)) }
        rows = byRow.values.toList()
    }

    /** The height to keep free for a card that is not there yet, or null once it is its turn. */
    fun heightToKeep(key: Any): Int? = waiting[key.hashCode()]?.takeIf { !it.isBuilt.value }?.height

    suspend fun run() {
        var start = 0L
        for (i in rows.indices) {
            // Set inside the frame. After it, each row would have to wait for yet another one.
            val isLate = withFrameNanos { now ->
                if (i == 0) start = now
                val isLate = now - start >= limitNanos
                for (row in if (isLate) rows.drop(i) else listOf(rows[i])) row.value = true
                isLate
            }
            if (isLate) break
        }
    }

    fun leave(state: LazyGridState): LeftGrid? {
        val opened = opened ?: return null
        val layout = state.layoutInfo
        return LeftGrid(
            width = layout.viewportSize.width,
            opened = opened,
            items = layout.visibleItemsInfo.map { LeftGrid.Item(it.key.hashCode(), it.row, it.size.height) },
        )
    }

    private companion object {
        /**
         * The part of the way back that the rows may take. The page gets more transparent all the time, so a slow
         * screen gets the last ones together.
         */
        const val ROWS_LIMIT_DIVISOR = 7
    }
}

@Composable
internal fun rememberGridReturnBuild(state: LazyGridState, width: Int): GridReturnBuild {
    val build = rememberSaveable(
        saver = Saver(
            save = { it.leave(state)?.toIntArray() },
            restore = { saved: IntArray -> GridReturnBuild(LeftGrid.of(saved)) },
        ),
    ) { GridReturnBuild() }
    val transition = LocalNavAnimatedVisibilityScope.current?.transition
    val coverMillis = returnCoverMillis()
    // Asked once, while the grid enters the composition.
    remember(build) { build.start(width, coverMillis) }
    LaunchedEffect(build, transition) {
        build.run()
        if (transition != null) snapshotFlow { transition.currentState }.first { it == EnterExitState.Visible }
        build.onReturned()
    }
    return build
}

/** Shows [content] once [key] has its turn, and keeps its place free until then. */
@Composable
internal fun GridReturnItem(build: GridReturnBuild, key: Any, content: @Composable () -> Unit) {
    val height = build.heightToKeep(key)
    if (height == null) {
        content()
    } else {
        Layout { _, constraints -> layout(constraints.maxWidth, height) {} }
    }
}
