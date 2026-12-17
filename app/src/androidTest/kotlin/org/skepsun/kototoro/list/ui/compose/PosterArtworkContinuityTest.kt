package org.skepsun.kototoro.list.ui.compose

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.ui.compose.CompactPosterCardStyle

/** Changing the active Favorites page must not dispose the poster's artwork slot. */
@RunWith(AndroidJUnit4::class)
class PosterArtworkContinuityTest {
    @Test
    fun switchingSharedElementLayerKeepsCoverComposed() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java)
            .putExtra("scene_recovery", true)
        for (folder in listOf(false, true)) {
            val active = mutableStateOf(false)
            val attached = AtomicInteger()
            val detached = AtomicInteger()
            val states = List(2) { CountDownLatch(1) }
            ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        MaterialTheme {
                            val participates = active.value
                            SideEffect { states[if (participates) 1 else 0].countDown() }
                            TabletPosterCover(
                                title = "Existing artwork",
                                style = CompactPosterCardStyle(110.dp, 150.dp, 10.dp),
                                rimBorderBrush = Brush.horizontalGradient(listOf(
                                    Color.Transparent,
                                    Color.Transparent,
                                )),
                                modifier = Modifier.size(110.dp, 150.dp),
                                isFolder = folder,
                                coverElementModifier = if (participates) Modifier.clip(RoundedCornerShape(10.dp)) else Modifier,
                                cover = {
                                    DisposableEffect(Unit) {
                                        attached.incrementAndGet()
                                        onDispose { detached.incrementAndGet() }
                                    }
                                    Box(Modifier.matchParentSize().background(Color.Magenta))
                                }
                            )
                        }
                    }
                }
                assertTrue(states[0].await(5, TimeUnit.SECONDS))
                scenario.onActivity { active.value = true }
                assertTrue(states[1].await(5, TimeUnit.SECONDS))
                instrumentation.waitForIdleSync()
                assertEquals("Artwork was replaced for folder=$folder", 1, attached.get())
                assertEquals("Artwork was detached for folder=$folder", 0, detached.get())
            }
        }
    }
}
