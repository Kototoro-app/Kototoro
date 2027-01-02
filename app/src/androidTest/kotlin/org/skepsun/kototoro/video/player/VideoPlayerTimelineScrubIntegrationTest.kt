package org.skepsun.kototoro.video.player

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import javax.inject.Inject
import okhttp3.OkHttpClient
import org.skepsun.kototoro.core.network.ContentHttpClient
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.parcelable.ParcelableContent
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.core.model.LocalVideoSource
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.video.ui.VideoPlayerActivity

/** Real Activity/Media3 startup and seek route, with a local original video only. */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class VideoPlayerTimelineScrubIntegrationTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    // Production startup prewarms this singleton off the UI thread; the Hilt test app has no
    // KototoroApp startup, so request it on the instrumentation thread before creating Activity.
    @Inject @ContentHttpClient lateinit var contentClient: OkHttpClient

    @Inject lateinit var settings: AppSettings

    @Test
    fun savedMarkersCanBeReadAndClearedFromPlayerOptions() {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val ui = instrumentation.uiAutomation
        val fixture = File.createTempFile("skip-marker-", ".mp4", context.cacheDir)
        val uri = Uri.fromFile(fixture)
        val work = Content(
            id = 987654001L, title = "Marker fixture", altTitles = emptySet(),
            url = uri.toString(), publicUrl = uri.toString(), rating = -1f, contentRating = null,
            coverUrl = null, tags = emptySet(), state = null, authors = emptySet(), source = LocalVideoSource,
        )
        fun openWork(item: Content) = ActivityScenario.launch<VideoPlayerActivity>(
            Intent(context, VideoPlayerActivity::class.java).setData(uri)
                .putExtra(AppRouter.KEY_URL, uri.toString())
                .putExtra(AppRouter.KEY_SOURCE, LocalVideoSource.name)
                .putExtra(AppRouter.KEY_MANGA, ParcelableContent(item)),
        )
        fun find(node: AccessibilityNodeInfo?, label: String, visibleOnly: Boolean = true): AccessibilityNodeInfo? {
            if (node == null) return null
            if ((node.text?.toString() == label || node.contentDescription?.toString() == label) &&
                (!visibleOnly || node.isVisibleToUser)) return node
            for (i in 0 until node.childCount) find(node.getChild(i), label, visibleOnly)?.let { return it }
            return null
        }
        fun waitFor(label: String): AccessibilityNodeInfo {
            val until = SystemClock.uptimeMillis() + 8_000L
            while (SystemClock.uptimeMillis() < until) {
                find(ui.rootInActiveWindow, label)?.let { return it }
                SystemClock.sleep(80)
            }
            error("Player did not display $label")
        }
        fun click(label: String) {
            var target: AccessibilityNodeInfo? = waitFor(label)
            while (target != null && !target.isClickable) target = target.parent
            check(target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) { "Cannot click $label" }
        }
        val intro = context.getString(R.string.video_mark_intro)
        val outro = context.getString(R.string.video_mark_outro)
        val more = context.getString(R.string.options)
        fun openOptions() {
            instrumentation.waitForIdleSync()
            if (find(ui.rootInActiveWindow, more) == null) {
                // The production overlay auto-hides on touch devices. Tap an empty part of the video.
                val screen = requireNotNull(ui.takeScreenshot())
                val x = screen.width * .2f
                val y = screen.height * .3f
                screen.recycle()
                val down = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                    MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply {
                        source = InputDevice.SOURCE_TOUCHSCREEN
                        instrumentation.sendPointerSync(this)
                        recycle()
                    }
                }
            }
            click(more)
        }
        val oldOrientation = settings.videoOrientation
        settings.videoOrientation = org.skepsun.kototoro.core.prefs.VideoOrientation.PORTRAIT
        val other = work.copy(id = work.id + 1, title = "Other fixture")
        try {
            instrumentation.context.assets.open("video/scrub-colors.mp4").use { input ->
                fixture.outputStream().use(input::copyTo)
            }
            // Long and short positions use the same clock irrespective of this episode's duration.
            settings.setIntroEndMs(work.id, 2_000L)
            settings.setOutroStartMs(work.id, 3_725_000L)
            openWork(work).use { scenario ->
                // Keep the fixture still while selecting its current position in the actual menu.
                val engineField = VideoPlayerActivity::class.java.getDeclaredField("videoPlayer").apply { isAccessible = true }
                var prepared = false
                val deadline = SystemClock.uptimeMillis() + 12_000L
                while (!prepared && SystemClock.uptimeMillis() < deadline) {
                    scenario.onActivity {
                        val player = engineField.get(it) as? VideoPlayerEngine
                        if (player?.snapshot?.status == VideoPlaybackStatus.READY) {
                            player.pause()
                            player.seekTo(6_000L)
                            prepared = true
                        }
                    }
                    if (!prepared) SystemClock.sleep(80)
                }
                check(prepared) { "Local fixture not ready" }
                openOptions()
                waitFor("$intro 00:02")
                waitFor("$outro 01:02:05")
                ui.takeScreenshot()?.let { bitmap ->
                    File(context.getExternalFilesDir(null), "saved-player-markers.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                }
                click("$intro 00:02")
                openOptions()
                waitFor(intro)
                waitFor("$outro 01:02:05")
                assertEquals(0L, settings.getIntroEndMs(work.id))
                click(intro)
                openOptions()
                waitFor("$intro 00:06")
                assertEquals(6_000L, settings.getIntroEndMs(work.id))
            }
            openWork(other).use {
                openOptions()
                waitFor(intro)
                waitFor(outro)
                assertTrue(find(ui.rootInActiveWindow, "$outro 01:02:05", false) == null)
            }
        } finally {
            settings.videoOrientation = oldOrientation
            settings.clearIntroEndMs(work.id)
            settings.clearOutroStartMs(work.id)
            fixture.delete()
        }
    }

    @Test
    fun localVideoPlayerShowsTargetFrameWithoutSeekingUntilRelease() {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fixture = File.createTempFile("scrub-player-", ".mp4", context.cacheDir)
        instrumentation.context.assets.open("video/scrub-colors.mp4").use { input ->
            fixture.outputStream().use(input::copyTo)
        }
        val uri = Uri.fromFile(fixture)
        val intent = Intent(context, VideoPlayerActivity::class.java)
            .setData(uri)
            .putExtra(AppRouter.KEY_URL, uri.toString())
            .putExtra(AppRouter.KEY_SOURCE, LocalVideoSource.name)
            .putExtra(AppRouter.KEY_TITLE, "Synthetic playback")
        fun await(label: String, condition: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 12_000
            while (SystemClock.uptimeMillis() < deadline) {
                if (condition()) return
                SystemClock.sleep(100)
            }
            error("Timed out: $label")
        }
        fun bounds(node: AccessibilityNodeInfo?): Rect? {
            if (node == null) return null
            if (node.rangeInfo != null && node.isEnabled) return Rect().also(node::getBoundsInScreen)
            for (i in 0 until node.childCount) bounds(node.getChild(i))?.let { return it }
            return null
        }
        fun motion(down: Long, action: Int, x: Float, y: Float) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        try {
            ActivityScenario.launch<VideoPlayerActivity>(intent).use { scenario ->
                val engineField = VideoPlayerActivity::class.java.getDeclaredField("videoPlayer").apply { isAccessible = true }
                var engine: VideoPlayerEngine? = null
                var ready = false
                await("Media3 local playback ready") {
                    scenario.onActivity {
                        engine = engineField.get(it) as? VideoPlayerEngine
                        ready = engine?.snapshot?.status == VideoPlaybackStatus.READY &&
                            (engine?.durationMs ?: 0L) in 11_000L..13_000L
                    }
                    ready
                }
                val player = requireNotNull(engine)
                scenario.onActivity {
                    player.pause()
                    player.seekTo(1_000)
                }
                await("prepare red starting frame") {
                    var positioned = false
                    scenario.onActivity { positioned = player.positionMs in 500..2_000 }
                    positioned
                }
                val seeks = AtomicInteger()
                scenario.onActivity { player.addListener(object : VideoPlayerEngine.Listener {
                    override fun onSeek(positionMs: Long) { seeks.incrementAndGet() }
                }) }
                var slider = bounds(instrumentation.uiAutomation.rootInActiveWindow)
                if (slider == null) {
                    val display = instrumentation.uiAutomation.takeScreenshot()
                    val down = SystemClock.uptimeMillis()
                    val x = display.width * 0.2f
                    val y = display.height * 0.3f
                    display.recycle()
                    motion(down, MotionEvent.ACTION_DOWN, x, y)
                    motion(down, MotionEvent.ACTION_UP, x, y)
                }
                await("visible timeline") {
                    slider = bounds(instrumentation.uiAutomation.rootInActiveWindow)
                    slider != null
                }
                val track = requireNotNull(slider)
                val down = SystemClock.uptimeMillis()
                val targetX = track.left + track.width() * 0.86f
                motion(down, MotionEvent.ACTION_DOWN, track.left + track.width() * 0.18f, track.exactCenterY())
                motion(down, MotionEvent.ACTION_MOVE, targetX, track.exactCenterY())
                var screenshot: Bitmap? = null
                try {
                    await("visible blue thumbnail at 10 seconds") {
                        screenshot?.recycle()
                        screenshot = instrumentation.uiAutomation.takeScreenshot()
                        val image = requireNotNull(screenshot)
                        // Actual playback remains red; a solid blue rectangle above the scrubber
                        // can only be the decoded thumbnail, not the purple slider or text.
                        val left = (targetX.toInt() - image.width / 3).coerceAtLeast(0)
                        val right = (targetX.toInt() + image.width / 3).coerceAtMost(image.width)
                        val top = (track.top - image.height / 3).coerceAtLeast(0)
                        val bottom = track.top.coerceAtMost(image.height)
                        var blue = 0
                        for (y in top until bottom step 4) for (x in left until right step 4) {
                            val pixel = image.getPixel(x, y)
                            if (Color.blue(pixel) > 180 && Color.red(pixel) < 70 && Color.green(pixel) < 70) blue++
                        }
                        blue >= 100
                    }
                    scenario.onActivity { assertTrue("Primary video is still at the starting position", player.positionMs < 4_000) }
                    assertEquals("No real seeks during drag", 0, seeks.get())
                    File(context.getExternalFilesDir(null), "timeline-real-player.png").outputStream().use {
                        requireNotNull(screenshot).compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally {
                    screenshot?.recycle()
                    motion(down, MotionEvent.ACTION_UP, targetX, track.exactCenterY())
                }
                await("one real seek on release") {
                    var reached = false
                    scenario.onActivity { reached = player.positionMs in 9_500..11_500 }
                    reached
                }
                assertEquals(1, seeks.get())

                // Drive the production lock and generation invalidation methods between
                // pointer events, the race a normal synchronous UI click cannot reproduce.
                val enterLock = VideoPlayerActivity::class.java.getDeclaredMethod("enterScreenLock").apply { isAccessible = true }
                val exitLock = VideoPlayerActivity::class.java.getDeclaredMethod("exitScreenLock").apply { isAccessible = true }
                val resetPreview = VideoPlayerActivity::class.java.getDeclaredMethod("resetTimelinePreview").apply { isAccessible = true }
                fun currentTrack(): Rect {
                    var result: Rect? = null
                    await("ready timeline after state change") {
                        result = bounds(instrumentation.uiAutomation.rootInActiveWindow)
                        result != null
                    }
                    return requireNotNull(result)
                }
                fun touchBegin(current: Rect, fraction: Float): Pair<Long, Float> {
                    val time = SystemClock.uptimeMillis()
                    val x = current.left + current.width() * fraction
                    motion(time, MotionEvent.ACTION_DOWN, x, current.exactCenterY())
                    SystemClock.sleep(120)
                    return time to x
                }
                val lockTrack = currentTrack()
                val (lockDown, lockX) = touchBegin(lockTrack, 0.18f)
                scenario.onActivity { enterLock.invoke(it) }
                motion(lockDown, MotionEvent.ACTION_UP, lockX, lockTrack.exactCenterY())
                SystemClock.sleep(250)
                assertEquals("Real player receives no stale seek after locking", 1, seeks.get())
                scenario.onActivity { exitLock.invoke(it) }
                val freshTrack = currentTrack()
                val (freshDown, freshX) = touchBegin(freshTrack, 0.25f)
                motion(freshDown, MotionEvent.ACTION_UP, freshX, freshTrack.exactCenterY())
                await("fresh drag after unlock") { seeks.get() == 2 }
                val switchTrack = currentTrack()
                val (switchDown, switchX) = touchBegin(switchTrack, 0.80f)
                scenario.onActivity { resetPreview.invoke(it) }
                motion(switchDown, MotionEvent.ACTION_UP, switchX, switchTrack.exactCenterY())
                SystemClock.sleep(250)
                assertEquals("Real player receives no stale seek after media generation invalidates", 2, seeks.get())
                val finalTrack = currentTrack()
                val (finalDown, finalX) = touchBegin(finalTrack, 0.65f)
                motion(finalDown, MotionEvent.ACTION_UP, finalX, finalTrack.exactCenterY())
                await("fresh drag after generation invalidates") {
                    var reached = false
                    scenario.onActivity { reached = player.positionMs in 7_000..8_500 }
                    seeks.get() == 3 && reached
                }
            }
        } finally {
            fixture.delete()
        }
    }
}
