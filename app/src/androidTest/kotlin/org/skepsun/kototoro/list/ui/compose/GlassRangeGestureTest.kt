package org.skepsun.kototoro.list.ui.compose

import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import java.util.concurrent.ConcurrentHashMap

/** Real pointer passes and lazy viewport offsets, without writing anything into the device library. */
@RunWith(AndroidJUnit4::class)
class GlassRangeGestureTest {
    @Test fun reverseAndCancel() = exercise(3, LayoutDirection.Ltr)
    @Test fun reverseAndCancelRtl() = exercise(4, LayoutDirection.Rtl)
    @Test fun twoColumns() = exercise(2, LayoutDirection.Ltr)
    @Test fun sixColumns() = exercise(6, LayoutDirection.Ltr)

    private fun exercise(columns: Int, direction: LayoutDirection) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java)
            .putExtra("scene_recovery", true)
        val positions = ConcurrentHashMap<Long, Offset>()
        val grid = LazyGridState(firstVisibleItemIndex = 1 + columns * 5)
        val order = ContentSelectionOrder((1L..500L).toList())
        val padding = PaddingValues(horizontal = 12.dp, vertical = 84.dp)
        val first = 1L + columns * 5
        val anchor = first + 1
        val middle = anchor + columns
        val end = middle + columns
        val initial = setOf(end)
        var ids by mutableStateOf(initial)
        var clicks = 0
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            lateinit var target: IdleProbeActivity
            scenario.onActivity { activity ->
                target = activity
                activity.setContent {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        val selection = GlassListSelection(order, ids, true) { next, _ -> ids = next }
                        LazyVerticalGrid(GridCells.Fixed(columns), state = grid, contentPadding = padding,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize().rangeGesture(selection, grid, padding)) {
                            item(key = "header", span = { GridItemSpan(maxLineSpan) }) { Text("Header") }
                            items(order.ids.size, key = { order.ids[it] }) { index ->
                                val key = order.ids[index]
                                Box(Modifier.height(84.dp).padding(2.dp)
                                    .onGloballyPositioned { positions[key] = it.boundsInWindow().center }
                                    .background(if (key in ids) Color.Cyan else Color.LightGray)
                                    .clickable { clicks++ }, contentAlignment = Alignment.Center) {
                                    Text(key.toString(), color = Color.Black)
                                }
                            }
                        }
                    }
                }
            }
            val deadline = SystemClock.uptimeMillis() + 5_000
            while (positions[end] == null && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(30)
            val start = positions.getValue(anchor)
            var downTime = 0L
            fun send(action: Int, point: Offset, second: Offset? = null) {
                instrumentation.runOnMainSync {
                    val now = SystemClock.uptimeMillis()
                    if (action == MotionEvent.ACTION_DOWN) downTime = now
                    val finger = MotionEvent.PointerProperties().apply {
                        id = 0
                        toolType = MotionEvent.TOOL_TYPE_FINGER
                    }
                    val coords = MotionEvent.PointerCoords().apply {
                        x = point.x
                        y = point.y
                        pressure = 1f
                        size = 1f
                    }
                    val fingers = if (second == null) arrayOf(finger) else arrayOf(finger,
                        MotionEvent.PointerProperties(finger).apply { id = 1 })
                    val points = if (second == null) arrayOf(coords) else arrayOf(coords,
                        MotionEvent.PointerCoords(coords).apply { x = second.x; y = second.y })
                    val event = MotionEvent.obtain(downTime, now, action, fingers.size, fingers, points,
                        0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                    target.dispatchTouchEvent(event)
                    event.recycle()
                }
                // Waiting for an idle message queue during an edge drag could wait until
                // scrolling stops, preventing the synthetic pointer from ever being lifted.
                SystemClock.sleep(45)
            }
            fun hold(point: Offset = start) {
                send(MotionEvent.ACTION_DOWN, point)
                SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 200L)
                instrumentation.waitForIdleSync()
            }
            hold()
            assertEquals("stationary hold", initial + anchor, ids)
            send(MotionEvent.ACTION_MOVE, positions.getValue(end))
            assertEquals("forward", (anchor..end).toSet(), ids)
            send(MotionEvent.ACTION_MOVE, positions.getValue(middle))
            assertEquals("reverse", (anchor..middle).toSet() + end, ids)
            send(MotionEvent.ACTION_CANCEL, start)
            assertEquals("cancel", initial, ids)
            hold()
            send(MotionEvent.ACTION_UP, start)
            assertEquals("commit", initial + anchor, ids)
            assertEquals("no click after selection", 0, clicks)
            hold()
            send(MotionEvent.ACTION_MOVE, positions.getValue(end))
            send(MotionEvent.ACTION_UP, positions.getValue(end))
            assertTrue("subtraction", ids.isEmpty())
            assertEquals(start, positions[anchor])
            send(MotionEvent.ACTION_DOWN, start)
            send(MotionEvent.ACTION_UP, start)
            assertEquals("ordinary tap", 1, clicks)

            // Start at the trailing end of the row. The row must survive the turn,
            // and the fourth selection must replace the previous front thumbnail.
            val trailing = first + columns - 1
            hold(positions.getValue(trailing))
            send(MotionEvent.ACTION_MOVE, positions.getValue(first))
            assertEquals((first..trailing).toSet(), ids)
            send(MotionEvent.ACTION_MOVE, positions.getValue(trailing + 1))
            assertEquals((first..trailing + 1).toSet(), ids)
            assertEquals(listOf(trailing + 1, first, first + 1), ids.take(3))
            send(MotionEvent.ACTION_MOVE, positions.getValue(trailing))
            assertEquals(setOf(trailing), ids)
            send(MotionEvent.ACTION_CANCEL, positions.getValue(trailing))
            assertTrue(ids.isEmpty())
            if (columns == 3) {
                // The gap is invalid for a new hold, but a moving finger should keep selecting rows.
                val gapX = (positions.getValue(first).x + start.x) / 2
                val gap = Offset(gapX, start.y)
                hold(gap)
                send(MotionEvent.ACTION_UP, gap)
                assertTrue("gap cannot start selection", ids.isEmpty())
                hold()
                val gapEnd = Offset(gapX, positions.getValue(end).y)
                send(MotionEvent.ACTION_MOVE, gapEnd)
                assertTrue("gap selects nearest row", end - 1 in ids)
                val beforeSecond = ids
                val secondPointer = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
                send(MotionEvent.ACTION_POINTER_DOWN or secondPointer, gapEnd, start)
                assertEquals("second contact ignored", beforeSecond, ids)
                send(MotionEvent.ACTION_MOVE, positions.getValue(middle), start)
                send(MotionEvent.ACTION_POINTER_UP or secondPointer, positions.getValue(middle), start)
                assertEquals("primary continues", (anchor..middle).toSet(), ids)
                send(MotionEvent.ACTION_CANCEL, start)
                assertTrue(ids.isEmpty())
                hold()
                val bottom = Offset(gapX, grid.layoutInfo.viewportSize.height - 4f)
                send(MotionEvent.ACTION_MOVE, bottom)
                val edgeDeadline = SystemClock.uptimeMillis() + 2_000L
                while (grid.firstVisibleItemIndex <= 1 + columns * 5 &&
                    SystemClock.uptimeMillis() < edgeDeadline
                ) SystemClock.sleep(30)
                assertTrue("stationary edge scroll", grid.firstVisibleItemIndex > 1 + columns * 5)
                val firstSize = ids.size
                SystemClock.sleep(350)
                assertTrue("range followed new rows", ids.size > firstSize)
                send(MotionEvent.ACTION_CANCEL, bottom)
                assertTrue("cancel after edge scroll", ids.isEmpty())
                val stopped = grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset
                SystemClock.sleep(150)
                assertEquals(stopped, grid.firstVisibleItemIndex to grid.firstVisibleItemScrollOffset)
            }
            val beforeScroll = grid.firstVisibleItemIndex
            val from = Offset(start.x, start.y + 300f)
            send(MotionEvent.ACTION_DOWN, from)
            send(MotionEvent.ACTION_MOVE, start)
            send(MotionEvent.ACTION_UP, start)
            assertTrue("ordinary scrolling", grid.firstVisibleItemIndex > beforeScroll || grid.firstVisibleItemScrollOffset > 0)
            assertTrue(ids.isEmpty())
        }
    }
}
