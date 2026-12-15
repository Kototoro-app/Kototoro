package org.skepsun.kototoro.settings.compose

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity

@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class SettingsSliderPreferenceInstrumentedTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun trackTapCommitsOnceAndDragWorksInBothDirections() {
        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) verifySlider(direction)
    }

    private fun verifySlider(direction: LayoutDirection) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val changes = CopyOnWriteArrayList<Int>()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java)
            .putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalLayoutDirection provides direction) {
                        MaterialTheme {
                            var current by remember { mutableIntStateOf(100) }
                            Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp)) {
                                SettingsSliderPreference(
                                    title = "Percentage",
                                    value = current,
                                    valueRange = 50..200,
                                    step = 5,
                                    valueText = { "$it%" },
                                    onValueChange = {
                                        current = it
                                        changes.add(it)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            val bounds = awaitSeekBarBounds { it == 100f }
            fun x(fraction: Float) = bounds.left + bounds.width() *
                (if (direction == LayoutDirection.Ltr) fraction else 1f - fraction)
            val y = bounds.exactCenterY()
            val low = x(0.08f)
            tap(low, y)
            awaitSeekBarBounds { it < 100f }
            assertEquals("Single track tap reverted in $direction, changes=$changes", 1, changes.size)
            assertTrue(changes.single() < 100)

            drag(low, y, x(0.88f), y)
            awaitSeekBarBounds { it > 100f }
            assertTrue("Drag failed in $direction, changes=$changes", changes.last() > 100)
        }
    }

    private fun awaitSeekBarBounds(accept: (Float) -> Boolean): android.graphics.Rect {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 5_000L
        while (SystemClock.uptimeMillis() < deadline) {
            val root = automation.rootInActiveWindow
            if (root != null) {
                val found = findNode(root) { node ->
                    val range = node.rangeInfo
                    range != null && range.min == 50f && range.max == 200f && accept(range.current)
                }
                if (found != null) {
                    val rect = android.graphics.Rect()
                    found.getBoundsInScreen(rect)
                    if (rect.width() > 0 && rect.height() > 0) return rect
                }
            }
            SystemClock.sleep(25L)
        }
        error("Timed out waiting for SeekBar accessibility node")
    }

    private fun findNode(
        node: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findNode(child, predicate)?.let { return it }
        }
        return null
    }

    private fun tap(x: Float, y: Float) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 40L, MotionEvent.ACTION_UP, x, y, 0)
        try {
            instrumentation.sendPointerSync(down)
            SystemClock.sleep(40L)
            instrumentation.sendPointerSync(up)
            instrumentation.waitForIdleSync()
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    private fun drag(fromX: Float, fromY: Float, toX: Float, toY: Float) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val downTime = SystemClock.uptimeMillis()
        val steps = 8
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, fromX, fromY, 0)
        instrumentation.sendPointerSync(down)
        down.recycle()
        for (i in 1..steps) {
            SystemClock.sleep(16L)
            val fraction = i.toFloat() / steps
            val x = fromX + (toX - fromX) * fraction
            val y = fromY + (toY - fromY) * fraction
            val move = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, x, y, 0)
            instrumentation.sendPointerSync(move)
            move.recycle()
        }
        val up = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, toX, toY, 0)
        instrumentation.sendPointerSync(up)
        up.recycle()
        instrumentation.waitForIdleSync()
    }
}
