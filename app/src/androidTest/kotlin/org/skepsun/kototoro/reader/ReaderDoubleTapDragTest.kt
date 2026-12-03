package org.skepsun.kototoro.reader

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import coil3.ImageLoader
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.model.LocalMangaSource
import org.skepsun.kototoro.reader.ui.compose.ComposeDoublePageReader
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderImagePipeline
import org.skepsun.kototoro.reader.ui.compose.ComposeReaderImageState
import org.skepsun.kototoro.reader.ui.compose.ComposeScenePagedReader
import org.skepsun.kototoro.reader.ui.compose.ComposeWebtoonReader
import org.skepsun.kototoro.reader.ui.pager.ReaderPage
import java.io.File
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class ReaderDoubleTapDragTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun doublePageRespondsToDoubleTapDrag() = verifyDrag(doublePage = true)

    @Test
    fun webtoonRespondsToDoubleTapDrag() = verifyDrag(doublePage = false)

    @Test
    fun sceneDoublePageRespondsToDoubleTapDrag() = verifyDrag(doublePage = true, scene = true)

    private fun verifyDrag(doublePage: Boolean, scene: Boolean = false) {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixture = File(context.cacheDir, "legacy-reader-zoom-stripe.png")
        val bitmap = Bitmap.createBitmap(600, 1200, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawRect(0f, 500f, 600f, 700f, Paint().apply { color = Color.RED })
        fixture.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val uri = Uri.fromFile(fixture)
        val count = if (doublePage) 2 else 1
        val pages = List(count) { index ->
            ReaderPage(index + 1L, uri.toString(), null, null, 1, index, LocalMangaSource)
        }
        val pipeline = object : ComposeReaderImagePipeline {
            override fun observe(page: ReaderPage, force: Boolean) =
                flowOf(ComposeReaderImageState.OriginalReady(uri))
        }
        val imageLoader = ImageLoader(context)
        val bounds = AtomicReference<Rect>()
        val captureBounds = Modifier.onGloballyPositioned { bounds.set(it.boundsInWindow()) }
        val activity = instrumentation.launchProbe()
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    MaterialTheme {
                        when {
                            scene -> ComposeScenePagedReader(
                                pages = pages,
                                initialPage = 0,
                                isDoublePage = true,
                                imageLoader = imageLoader,
                                imagePipeline = pipeline,
                                onPagesChanged = { _, _, _ -> },
                                isAnimationEnabled = false,
                                modifier = captureBounds,
                            )
                            doublePage -> ComposeDoublePageReader(
                                pages = pages,
                                initialPage = 0,
                                reverseLayout = false,
                                imageLoader = imageLoader,
                                imagePipeline = pipeline,
                                onPagesChanged = { _, _ -> },
                                isAnimationEnabled = false,
                                modifier = captureBounds,
                            )
                            else -> ComposeWebtoonReader(
                                pages = pages,
                                initialPage = 0,
                                initialScroll = 0,
                                imageLoader = imageLoader,
                                imagePipeline = pipeline,
                                onPagesChanged = { _, _, _ -> },
                                onInternalScrollChanged = { _, _ -> },
                                isZoomEnabled = true,
                                isAnimationEnabled = false,
                                modifier = captureBounds,
                            )
                        }
                    }
                }
            }
            var initialStripe = IntRange.EMPTY
            waitUntil("Reader did not display the zoom fixture") {
                val area = bounds.get() ?: return@waitUntil false
                initialStripe = findRedStripe(instrumentation, area)
                initialStripe.count() >= 20
            }
            val area = checkNotNull(bounds.get())
            val focusX = area.left + area.width / 4f
            val focusY = (initialStripe.first + initialStripe.last) / 2f
            val drag = area.height * 0.14f
            val originalHeight = initialStripe.count()

            instrumentation.doubleTapDrag(focusX, focusY, drag)
            waitUntil("Downward drag did not increase the stripe to an intermediate zoom") {
                findRedStripe(instrumentation, area).count() in
                    (originalHeight * 1.35f).toInt()..(originalHeight * 1.9f).toInt()
            }

            instrumentation.doubleTapDrag(focusX, focusY, -drag)
            waitUntil("Upward drag did not return the stripe to its original size") {
                findRedStripe(instrumentation, area).count() in
                    (originalHeight * 0.9f).toInt()..(originalHeight * 1.15f).toInt()
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            imageLoader.shutdown()
        }
    }

    private fun Instrumentation.launchProbe(): IdleProbeActivity {
        val component = "${targetContext.packageName}/${IdleProbeActivity::class.java.name}"
        val command = "am start -W --windowingMode 1 -n $component --ez scene_recovery true"
        ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(command)).use {
            it.readBytes()
        }
        var activity: IdleProbeActivity? = null
        waitUntil("Zoom fixture activity did not resume") {
            runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<IdleProbeActivity>().firstOrNull()
            }
            activity != null
        }
        return checkNotNull(activity)
    }

    private fun findRedStripe(instrumentation: Instrumentation, area: Rect): IntRange {
        val shot = instrumentation.uiAutomation.takeScreenshot() ?: return IntRange.EMPTY
        try {
            val x = (area.left + area.width / 4f).toInt().coerceIn(0, shot.width - 1)
            val start = area.top.toInt().coerceAtLeast(0)
            val end = area.bottom.toInt().coerceAtMost(shot.height)
            val redPixels = (start until end).filter { y ->
                val color = shot.getPixel(x, y)
                Color.red(color) > 220 && Color.green(color) < 40 && Color.blue(color) < 40
            }
            return if (redPixels.isEmpty()) IntRange.EMPTY else redPixels.first()..redPixels.last()
        } finally {
            shot.recycle()
        }
    }

    private fun Instrumentation.doubleTapDrag(x: Float, y: Float, distance: Float) {
        fun send(downTime: Long, action: Int, atY: Float) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, atY, 0)
            try {
                sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }

        val firstTap = SystemClock.uptimeMillis()
        send(firstTap, MotionEvent.ACTION_DOWN, y)
        SystemClock.sleep(25)
        send(firstTap, MotionEvent.ACTION_UP, y)
        SystemClock.sleep(65)
        val secondTap = SystemClock.uptimeMillis()
        send(secondTap, MotionEvent.ACTION_DOWN, y)
        for (step in 1..12) {
            SystemClock.sleep(16)
            send(secondTap, MotionEvent.ACTION_MOVE, y + distance * step / 12f)
        }
        send(secondTap, MotionEvent.ACTION_UP, y + distance)
    }

    private fun waitUntil(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(100)
        }
        assertTrue(message, false)
    }
}
