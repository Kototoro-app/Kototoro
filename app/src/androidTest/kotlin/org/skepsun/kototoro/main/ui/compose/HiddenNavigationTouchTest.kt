package org.skepsun.kototoro.main.ui.compose

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarState
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.ui.compose.OriginChromeVisibilityHost

@RunWith(AndroidJUnit4::class)
class HiddenNavigationTouchTest {
    @Test
    fun sameEdgeCoordinatesTapThePageOnlyWhenChromeIsHidden() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java)
            .putExtra("scene_recovery", true)
        val showing = mutableStateOf(true)
        val top = AtomicReference<Offset>()
        val bottom = AtomicReference<Offset>()
        var pageTaps = 0
        var navTaps = 0

        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val edgeTapPx = with(LocalDensity.current) { 20.dp.toPx() }
                    Box(Modifier.fillMaxSize().onGloballyPositioned { coords ->
                        val midX = coords.size.width / 2f
                        top.set(coords.localToWindow(Offset(midX, edgeTapPx)))
                        bottom.set(coords.localToWindow(Offset(midX, coords.size.height - edgeTapPx)))
                    }) {
                        Box(Modifier.fillMaxSize().clickable { pageTaps++ })
                        OriginChromeVisibilityHost(isVisible = { showing.value }) {
                            for (edge in listOf(Alignment.TopCenter, Alignment.BottomCenter)) {
                                Box(
                                    Modifier.align(edge).fillMaxWidth().height(60.dp)
                                        .clickable { navTaps++ },
                                )
                            }
                        }
                    }
                }
            }
            awaitFrames(scenario)

            fun tapBoth() {
                scenario.onActivity { activity ->
                    for (position in listOf(requireNotNull(top.get()), requireNotNull(bottom.get()))) {
                        val now = SystemClock.uptimeMillis()
                        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                            val event = MotionEvent.obtain(now, now, action, position.x, position.y, 0)
                            try {
                                activity.dispatchTouchEvent(event)
                            } finally {
                                event.recycle()
                            }
                        }
                    }
                }
                instrumentation.waitForIdleSync()
            }

            tapBoth()
            assertEquals(2, navTaps)
            assertEquals(0, pageTaps)

            scenario.onActivity { showing.value = false }
            awaitFrames(scenario)
            tapBoth()
            assertEquals(2, navTaps)
            assertEquals(2, pageTaps)

            scenario.onActivity { showing.value = true }
            awaitFrames(scenario)
            tapBoth()
            assertEquals(4, navTaps)
            assertEquals(2, pageTaps)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun shortReverseDragMovesLazyListBeforeToolbarFinishesRevealing() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java)
            .putExtra("scene_recovery", true)
        val list = AtomicReference<LazyListState>()
        val toolbar = AtomicReference<TopAppBarState>()
        val center = AtomicReference<Offset>()
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val listState = rememberLazyListState(initialFirstVisibleItemIndex = 15, initialFirstVisibleItemScrollOffset = 96)
                    val toolbarState = rememberTopAppBarState(
                        initialHeightOffsetLimit = -240f,
                        initialHeightOffset = -240f,
                    )
                    val material = TopAppBarDefaults.enterAlwaysScrollBehavior(state = toolbarState)
                    SideEffect {
                        list.set(listState)
                        toolbar.set(toolbarState)
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize()
                            .nestedScroll(scrollContentWhileRevealingTopBar(material.nestedScrollConnection))
                            .onGloballyPositioned {
                                center.set(it.localToWindow(Offset(it.size.width / 2f, it.size.height / 2f)))
                            },
                    ) {
                        items(80) { Box(Modifier.fillMaxWidth().height(100.dp)) }
                    }
                }
            }
            awaitFrames(scenario)
            val start = requireNotNull(center.get())
            val downTime = SystemClock.uptimeMillis()
            fun dispatch(action: Int, yDelta: Float) {
                scenario.onActivity { activity ->
                    val event = MotionEvent.obtain(
                        downTime, SystemClock.uptimeMillis(), action, start.x, start.y + yDelta, 0,
                    )
                    try {
                        activity.dispatchTouchEvent(event)
                    } finally {
                        event.recycle()
                    }
                }
            }
            try {
                dispatch(MotionEvent.ACTION_DOWN, 0f)
                for (delta in listOf(16f, 32f, 48f, 72f)) {
                    dispatch(MotionEvent.ACTION_MOVE, delta)
                    awaitFrames(scenario)
                }
                scenario.onActivity {
                    assertTrue("Toolbar should already move but remain partly hidden", toolbar.get().heightOffset in -239f..-1f)
                    assertEquals(15, list.get().firstVisibleItemIndex)
                    assertTrue("List should also move before finger lift", list.get().firstVisibleItemScrollOffset < 96)
                }
            } finally {
                dispatch(MotionEvent.ACTION_CANCEL, 72f)
            }
        }
    }

    private fun awaitFrames(scenario: ActivityScenario<IdleProbeActivity>) {
        val drawn = CountDownLatch(1)
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            decor.postOnAnimation { decor.postOnAnimation { drawn.countDown() } }
        }
        assertTrue("Timed out waiting for layout frames", drawn.await(5, TimeUnit.SECONDS))
    }
}
