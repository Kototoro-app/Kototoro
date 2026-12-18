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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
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
            instrumentation.waitForIdleSync()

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
            instrumentation.waitForIdleSync()
            tapBoth()
            assertEquals(2, navTaps)
            assertEquals(2, pageTaps)

            scenario.onActivity { showing.value = true }
            instrumentation.waitForIdleSync()
            tapBoth()
            assertEquals(4, navTaps)
            assertEquals(2, pageTaps)
        }
    }
}
