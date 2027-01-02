package org.skepsun.kototoro.video.ui.compose

import android.graphics.Rect
import android.graphics.Bitmap
import android.os.SystemClock
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.ui.text.AndroidUiStrings
import org.skepsun.kototoro.core.prefs.UiPresentationMode
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.UiPresentationConfig
import org.skepsun.kototoro.core.ui.text.LocalUiStrings
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.parsers.model.ContentChapter
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.video.ui.groupPlayerChapters

/** Uses real layout/accessibility bounds, including clipping by scroll containers. */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class VideoPlayerControlsLayoutTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun narrowToolbarKeepsChapterNavigationVisible() = verifyControls(widthDp = 320, fontScale = 1f)

    @Test
    fun largeFontKeepsCoreActionsVisibleAndClickable() = verifyControls(widthDp = 360, fontScale = 1.5f)

    @Test
    fun wideToolbarKeepsCoreActionsVisibleAndClickable() = verifyControls(widthDp = 840, fontScale = 1f)

    @Test
    fun timelineScrubShowsRealFramesAndCommitsOnlyOnRelease() = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val video = File.createTempFile("scrub-colors-", ".mp4", context.cacheDir)
        instrumentation.context.assets.open("video/scrub-colors.mp4").use { input ->
            video.outputStream().use(input::copyTo)
        }
        val preview = org.skepsun.kototoro.video.ui.VideoScrubPreviewController(
            activity.lifecycleScope,
        )
        val seeks = CopyOnWriteArrayList<Long>()
        val seekOrigins = CopyOnWriteArrayList<String>()
        var generation by mutableStateOf(0L)
        var locked by mutableStateOf(false)
        var allowFrames by mutableStateOf(true)
        fun awaitFrame(color: Int) {
            val deadline = SystemClock.uptimeMillis() + 8_000
            while (SystemClock.uptimeMillis() < deadline) {
                var pixel: Int? = null
                instrumentation.runOnMainSync {
                    val frame = preview.frame?.bitmap?.asAndroidBitmap()
                    if (frame != null) pixel = frame.getPixel(frame.width / 2, frame.height / 2)
                }
                if (pixel != null) {
                    val c = pixel!!
                    val channels = listOf(android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c))
                    if (channels[color] > 180 && channels.withIndex().all { (i, v) -> i == color || v < 80 }) return
                }
                SystemClock.sleep(80)
            }
            error("Did not receive color channel $color")
        }
        fun sliderNode(): AccessibilityNodeInfo {
            fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                if (node == null) return null
                if (node.rangeInfo != null) return node
                for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
                return null
            }
            val deadline = SystemClock.uptimeMillis() + 5_000
            while (SystemClock.uptimeMillis() < deadline) {
                find(instrumentation.uiAutomation.rootInActiveWindow)?.let { node ->
                    return node
                }
                SystemClock.sleep(50)
            }
            error("No timeline in accessibility tree")
        }
        fun sliderBounds() = Rect().also(sliderNode()::getBoundsInScreen)
        fun motion(down: Long, action: Int, bounds: Rect, fraction: Float) {
            val x = bounds.left + bounds.width() * fraction
            val event = android.view.MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, bounds.exactCenterY(), 0)
            event.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    MaterialTheme(colorScheme = darkColorScheme()) {
                        CompositionLocalProvider(LocalUiStrings provides AndroidUiStrings(activity)) {
                            Box(Modifier.fillMaxSize().background(Color(0xff161b24))) {
                                val capturedGeneration = generation
                                VideoPlayerControls(
                                    state = VideoPlayerControlState(title = "Synthetic scrub test", durationMs = 12_000,
                                        positionMs = 1_000, canSeek = true, isScreenLocked = locked),
                                    onAction = { if (it is VideoPlayerAction.SeekTo) {
                                        seeks += it.positionMs
                                        seekOrigins += "material:" + it.positionMs
                                    } },
                                    timelineScrub = VideoTimelineScrub(
                                        sessionKey = capturedGeneration,
                                        frame = preview.frame,
                                        isCurrent = { generation == capturedGeneration && !locked },
                                        onPreview = { position -> preview.request(position, 12_000) {
                                            if (!allowFrames) null else org.skepsun.kototoro.video.player.createVideoScrubFrameSource(
                                                activity, org.skepsun.kototoro.video.player.PlaybackRequest(
                                                    "fixture", android.net.Uri.fromFile(video),
                                                    org.skepsun.kototoro.video.player.PlaybackMediaKind.PROGRESSIVE,
                                                ), okhttp3.OkHttpClient(),
                                            )
                                        } },
                                        onFinish = { position ->
                                            preview.end()
                                            if (position != null) {
                                                seeks += position
                                                seekOrigins += "finish:" + position
                                            }
                                        },
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            val bounds = sliderBounds()
            val firstDown = SystemClock.uptimeMillis()
            motion(firstDown, android.view.MotionEvent.ACTION_DOWN, bounds, 0.18f)
            awaitFrame(0)
            motion(firstDown, android.view.MotionEvent.ACTION_MOVE, bounds, 0.58f)
            awaitFrame(1)
            motion(firstDown, android.view.MotionEvent.ACTION_MOVE, bounds, 0.88f)
            awaitFrame(2)
            assertTrue("No seek while dragging", seeks.isEmpty())
            // Native extraction completion precedes the Popup window's next draw,
            // so poll the rendered screenshot rather than racing that compositor.
            val deadline = SystemClock.uptimeMillis() + 3_000
            var screenshot = instrumentation.uiAutomation.takeScreenshot()
            var blueBottom = -1
            while (SystemClock.uptimeMillis() < deadline) {
                blueBottom = -1
                for (y in 0 until screenshot.height step 4) for (x in 0 until screenshot.width step 4) {
                    val c = screenshot.getPixel(x, y)
                    if (android.graphics.Color.blue(c) > 180 && android.graphics.Color.red(c) < 70 &&
                        android.graphics.Color.green(c) < 70) blueBottom = y
                }
                if (blueBottom >= 0) break
                screenshot.recycle()
                SystemClock.sleep(120)
                screenshot = instrumentation.uiAutomation.takeScreenshot()
            }
            val output = File(context.getExternalFilesDir(null), "timeline-scrub-preview.png")
            output.outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
            screenshot.recycle()
            val captionHeight = (activity.resources.displayMetrics.density * 26).toInt()
            assertTrue("Real thumbnail is drawn above the slider, blueBottom=$blueBottom, bounds=$bounds",
                blueBottom > 0 && blueBottom + captionHeight < bounds.top)
            motion(firstDown, android.view.MotionEvent.ACTION_UP, bounds, 0.88f)
            instrumentation.waitForIdleSync()
            assertEquals(1, seeks.size)
            assertTrue("Release target was the dragged position", seeks.single() in 9_500..11_500)
            instrumentation.runOnMainSync { assertNull(preview.frame) }

            val secondDown = SystemClock.uptimeMillis()
            motion(secondDown, android.view.MotionEvent.ACTION_DOWN, bounds, 0.18f)
            awaitFrame(0)
            motion(secondDown, android.view.MotionEvent.ACTION_CANCEL, bounds, 0.18f)
            instrumentation.waitForIdleSync()
            assertEquals(1, seeks.size)
            instrumentation.runOnMainSync { assertNull(preview.frame) }

            val thirdDown = SystemClock.uptimeMillis()
            motion(thirdDown, android.view.MotionEvent.ACTION_DOWN, bounds, 0.58f)
            awaitFrame(1)
            assertEquals("No late seek before lock: $seekOrigins", 1, seeks.size)
            instrumentation.runOnMainSync { generation++; preview.reset(); locked = true }
            instrumentation.waitForIdleSync()
            motion(thirdDown, android.view.MotionEvent.ACTION_UP, bounds, 0.58f)
            instrumentation.waitForIdleSync()
            assertEquals("Lock cancels without seek: $seekOrigins", 1, seeks.size)
            instrumentation.runOnMainSync {
                locked = false
                generation++
                preview.reset()
            }
            instrumentation.waitForIdleSync()
            val switchedBounds = sliderBounds()
            val switchingDown = SystemClock.uptimeMillis()
            motion(switchingDown, android.view.MotionEvent.ACTION_DOWN, switchedBounds, 0.58f)
            awaitFrame(1)
            instrumentation.runOnMainSync { generation++; preview.reset() }
            instrumentation.waitForIdleSync()
            motion(switchingDown, android.view.MotionEvent.ACTION_MOVE, switchedBounds, 0.82f)
            motion(switchingDown, android.view.MotionEvent.ACTION_UP, switchedBounds, 0.82f)
            instrumentation.waitForIdleSync()
            assertEquals("Old pointer cannot seek the newly selected video: $seekOrigins", 1, seeks.size)
            instrumentation.runOnMainSync {
                assertNull(preview.frame)
                allowFrames = false
            }
            val fallbackBounds = sliderBounds()
            val fallbackDown = SystemClock.uptimeMillis()
            motion(fallbackDown, android.view.MotionEvent.ACTION_DOWN, fallbackBounds, 0.45f)
            SystemClock.sleep(400)
            instrumentation.runOnMainSync { assertNull(preview.frame) }
            assertEquals("Unavailable thumbnails do not seek while dragging", 1, seeks.size)
            motion(fallbackDown, android.view.MotionEvent.ACTION_UP, fallbackBounds, 0.45f)
            instrumentation.waitForIdleSync()
            assertEquals("Time-only fallback still seeks once", 2, seeks.size)
            val arguments = android.os.Bundle().apply {
                putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 0.25f)
            }
            assertTrue("Accessibility can set progress without a touch drag",
                sliderNode().performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, arguments))
            instrumentation.waitForIdleSync()
            assertEquals("Accessibility seek remains immediate and single", 3, seeks.size)
            assertTrue(seeks.last() in 2_900..3_100)
        } finally {
            instrumentation.runOnMainSync { preview.reset() }
            video.delete()
        }
    }

    @Test
    fun tvTimelineKeepsDpadSeekWithoutThumbnailProvider() = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val seeks = CopyOnWriteArrayList<Long>()
        val previewCalls = AtomicInteger()
        val tv = UiPresentationConfig(UiPresentationMode.TV, UiPresentationMode.TV)
        instrumentation.runOnMainSync {
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalUiStrings provides AndroidUiStrings(activity),
                        LocalUiPresentationConfig provides tv,
                    ) {
                        Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                            VideoPlayerBottomControls(
                                state = VideoPlayerControlState(durationMs = 30_000, positionMs = 4_000, canSeek = true),
                                onAction = { if (it is VideoPlayerAction.SeekTo) seeks += it.positionMs },
                                timelineScrub = VideoTimelineScrub("tv", null,
                                    onPreview = { previewCalls.incrementAndGet() },
                                    onFinish = { previewCalls.incrementAndGet() }),
                            )
                        }
                    }
                }
            }
        }
        instrumentation.waitForIdleSync()
        fun timeline(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.viewIdResourceName == "video-seek-slider" && node.isFocusable) return node
            for (i in 0 until node.childCount) timeline(node.getChild(i))?.let { return it }
            return null
        }
        val deadline = SystemClock.uptimeMillis() + 5_000
        var slider: AccessibilityNodeInfo? = null
        while (slider == null && SystemClock.uptimeMillis() < deadline) {
            slider = timeline(instrumentation.uiAutomation.rootInActiveWindow)
            if (slider == null) SystemClock.sleep(50)
        }
        assertTrue("TV seek slider keeps physical focus",
            requireNotNull(slider).performAction(AccessibilityNodeInfo.ACTION_FOCUS))
        instrumentation.waitForIdleSync()
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_LEFT)
        instrumentation.waitForIdleSync()
        assertEquals(listOf(14_000L, 0L), seeks.toList())
        assertEquals(0, previewCalls.get())
    }

    @Test
    fun tvMarkerRetainsDpadFocusAndVisibleTimeAcrossToggles() = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var marked by mutableStateOf(true)
        val intro = activity.getString(R.string.video_mark_intro)
        val tv = UiPresentationConfig(UiPresentationMode.TV, UiPresentationMode.TV)
        val metrics = activity.resources.displayMetrics
        // Exercise the wide TV controls even when the instrumentation device is a phone.
        val density = minOf(metrics.density, metrics.widthPixels.toFloat() / 960f)
        instrumentation.runOnMainSync {
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalUiStrings provides AndroidUiStrings(activity),
                        LocalUiPresentationConfig provides tv,
                        LocalFloatingPlayerControls provides true,
                        LocalDensity provides Density(density, 1f),
                    ) {
                        Box(Modifier.width(960.dp)) {
                            VideoPlayerBottomControls(
                                state = VideoPlayerControlState(introEndMs = if (marked) 125_000L else 0L),
                                onAction = { if (it == VideoPlayerAction.ToggleIntroMarker) marked = !marked },
                            )
                        }
                    }
                }
            }
        }
        val ui = instrumentation.uiAutomation
        val clock = "$intro 02:05"
        boundsOf(clock)
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        instrumentation.waitForIdleSync()
        fun focusTarget(label: String): AccessibilityNodeInfo {
            var node = findNode(ui.rootInActiveWindow, label)
            while (node != null && !node.isFocusable) node = node.parent
            return requireNotNull(node) { describeTree(ui.rootInActiveWindow) }
        }
        focusTarget(clock).let { node ->
            assertTrue("TV marker must accept focus: ${describeTree(ui.rootInActiveWindow)}",
                node.isFocused || node.performAction(AccessibilityNodeInfo.ACTION_FOCUS))
        }
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
        boundsOf(intro)
        assertTrue(focusTarget(intro).isFocused)
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
        boundsOf(clock)
        assertTrue(focusTarget(clock).isFocused)
    }

    private enum class Mode { Portrait, Landscape, Pip, Locked, Tv, NoChapters }

    @Test
    fun portraitEpisodesScrollAndSelectWithoutReplacingPlayer() = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val source = object : ContentSource {
            override val name = "fixture"
            override val locale = "en"
            override val contentType = ContentType.VIDEO
        }
        val chapters = (1L..100L).map { id ->
            ContentChapter(
                id = id, title = "Episode $id", number = id.toFloat(), volume = 0, url = "/$id",
                scanlator = null, uploadDate = 0, branch = if (id <= 50) "Season 1" else "Season 2", source = source,
            )
        }
        val selections = CopyOnWriteArrayList<Long>()
        val creations = AtomicInteger()
        var currentId by mutableStateOf(1L)
        var mode by mutableStateOf(Mode.Portrait)
        var showEpisodes by mutableStateOf(false)
        instrumentation.runOnMainSync {
            val metrics = activity.resources.displayMetrics
            val density = minOf(metrics.density, metrics.widthPixels / 640f, metrics.heightPixels / 800f)
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalUiStrings provides AndroidUiStrings(activity),
                        LocalDensity provides Density(density, fontScale = 1.5f),
                        LocalFloatingPlayerControls provides true,
                    ) {
                        val size = when (mode) {
                            Mode.Landscape -> Modifier.size(640.dp, 320.dp)
                            Mode.Pip -> Modifier.size(240.dp, 135.dp)
                            else -> Modifier.size(320.dp, 800.dp)
                        }
                        Box(size.semantics { contentDescription = "Window" }) {
                            VideoPlaybackLayout(
                                showEpisodes = mode == Mode.Portrait && showEpisodes,
                                animateEpisodeResize = mode == Mode.Portrait,
                                onCollapseEpisodes = { showEpisodes = false },
                                videoAspect = 16f / 9f,
                                title = "Series",
                                description = "Synopsis",
                                chapters = if (mode == Mode.NoChapters) emptyList() else chapters,
                                currentChapterId = currentId,
                                onChapterSelected = { selections.add(it.id) },
                            ) { compactPreview ->
                                Box(Modifier.fillMaxSize().semantics { contentDescription = "Video" }) {
                                    AndroidView(
                                        factory = { context -> View(context).also { creations.incrementAndGet() } },
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    if (mode == Mode.Portrait) {
                                        VideoPlayerControls(
                                            state = VideoPlayerControlState(canSeek = true, hasNextChapter = true),
                                            onAction = { action ->
                                                if (action is VideoPlayerAction.OpenChapterSelection) {
                                                    showEpisodes = !showEpisodes
                                                }
                                            },
                                            compactPreview = compactPreview,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        instrumentation.waitForIdleSync()
        fun node(label: String) = findNode(automation.rootInActiveWindow, label)?.takeIf { it.refresh() }
        fun await(label: String, matches: (AccessibilityNodeInfo) -> Boolean = { true }): AccessibilityNodeInfo {
            val deadline = SystemClock.uptimeMillis() + 15_000
            while (SystemClock.uptimeMillis() < deadline) {
                node(label)?.takeIf(matches)?.let { return it }
                SystemClock.sleep(50)
            }
            error("Missing $label in ${describeTree(automation.rootInActiveWindow)}")
        }
        fun bounds(label: String) = Rect().also { await(label).getBoundsInScreen(it) }
        fun shellInput(command: String) {
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("input $command")).use {
                it.readBytes()
            }
            instrumentation.waitForIdleSync()
        }
        fun click(label: String) {
            val rect = bounds(label)
            shellInput("tap ${rect.centerX()} ${rect.centerY()}")
        }

        val fullscreen = bounds("Video")
        fun awaitSettledPreview() {
            val expectedHeight = fullscreen.width() * 9f / 16f
            await("Video") { kotlin.math.abs(Rect().also(it::getBoundsInScreen).height() - expectedHeight) < 2f }
        }
        assertEquals(bounds("Window"), fullscreen)
        assertNull(node("Episode 1"))
        click("Chapters")
        awaitSettledPreview()
        click("Episode 1")
        assertTrue(selections.isEmpty())
        assertTrue(bounds("Episode 1").top >= bounds("Video").bottom)
        assertNull(node("Synopsis"))
        assertNull(node("Episode 51"))

        click("Episode 2")
        assertEquals(listOf(2L), selections.toList())
        instrumentation.runOnMainSync { currentId = 2L }
        click("Episode 2")
        assertEquals(listOf(2L), selections.toList())
        val visibleEpisodes = bounds("Episode 7")
        val firstRow = bounds("Episode 1")
        val eighthRowTop = bounds("Episode 8").top
        shellInput("swipe ${visibleEpisodes.centerX()} ${visibleEpisodes.centerY()} ${firstRow.centerX()} ${firstRow.centerY()} 300")
        await("Episode 8") { Rect().also(it::getBoundsInScreen).top < eighthRowTop }
        assertNull(node("Episode 51"))

        click("Season 1")
        click("Season 2")
        click("Episode 51")
        assertNull(node("Episode 2"))
        assertEquals(listOf(2L, 51L), selections.toList())
        instrumentation.runOnMainSync { currentId = 51L }
        await("Episode 51")

        click(activity.getString(R.string.collapse))
        await("Video") { Rect().also(it::getBoundsInScreen) == fullscreen }
        assertNull(node("Episode 51"))
        click("Chapters")
        awaitSettledPreview()
        click("Episode 51")
        assertEquals(listOf(2L, 51L), selections.toList())

        for (target in Mode.entries.drop(1)) {
            instrumentation.runOnMainSync { mode = target }
            await("Video") { Rect().also(it::getBoundsInScreen) == bounds("Window") }
            assertNull(node("Episode 51"))
            instrumentation.runOnMainSync { mode = Mode.Portrait }
            await("Episode 51")
            assertEquals(1, creations.get())
        }
    }

    @Test
    fun landscapeEpisodeScrollSurvivesPagerSettling() = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val chapters = fixtureChapters(100) { if (it <= 50) "Season 1" else "Season 2" }
        instrumentation.runOnMainSync {
            activity.setContent {
                MaterialTheme {
                    VideoChapterDialog(
                        state = VideoChapterDialogState(
                            title = "Series",
                            groups = groupPlayerChapters(chapters),
                            currentChapterId = 1L,
                            initialPage = 0,
                            initialGridView = false,
                            ungroupedTitle = "Ungrouped",
                        ),
                        onDismissRequest = {},
                        onChapterSelected = {},
                        onGridViewChanged = {},
                    )
                }
            }
        }
        fun node(label: String) = findNode(automation.rootInActiveWindow, label)?.takeIf { it.isVisibleToUser }
        boundsOf("Episode 1")
        repeat(3) {
            if (node("Episode 1") == null) return@repeat
            val rows = (1..50).mapNotNull { node("Episode $it") }
                .map { Rect().also(it::getBoundsInScreen) }
            val start = rows.last()
            val end = rows.first()
            automationInput("swipe ${start.centerX()} ${start.centerY()} ${start.centerX()} ${end.top + 3} 300")
            SystemClock.sleep(350)
        }
        assertNull("The test must scroll away from the first episode", node("Episode 1"))
        // Release a short horizontal drag below the page-switch threshold. This may start
        // the pager's gesture, but it must not restore the inactive grid's initial index.
        val visibleRows = (2..50).mapNotNull { node("Episode $it") }
        val row = Rect().also(visibleRows[visibleRows.size / 2]::getBoundsInScreen)
        val dx = row.width() / 5
        automationInput("swipe ${row.centerX()} ${row.centerY()} ${row.centerX() - dx} ${row.centerY()} 500")
        SystemClock.sleep(650)
        assertNull("Settling the pager must not reset the visible list", node("Episode 1"))
        assertNull("The short drag must leave the same group visible", node("Episode 51"))
    }

    @Test
    fun ungroupedPortraitHeaderUsesDarkSurfaceForeground() = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val foreground = Color(0xffa7e3dd)
        val chapters = fixtureChapters(12)
        instrumentation.runOnMainSync {
            activity.setContent {
                MaterialTheme(colorScheme = darkColorScheme(surface = Color(0xff121212), onSurface = foreground)) {
                    CompositionLocalProvider(
                        LocalContentColor provides Color.Black,
                    ) {
                        VideoPlaybackLayout(
                            showEpisodes = true,
                            animateEpisodeResize = true,
                            videoAspect = 16f / 9f,
                            onCollapseEpisodes = {},
                            title = "Fixture",
                            description = null,
                            chapters = chapters,
                            currentChapterId = 1L,
                            onChapterSelected = {},
                            player = {},
                        )
                    }
                }
            }
        }
        val label = activity.getString(R.string.chapters)
        val deadline = SystemClock.uptimeMillis() + 6_000
        val expected = foreground.toArgb()
        var hasForeground = false
        while (!hasForeground && SystemClock.uptimeMillis() < deadline) {
            val header = boundsOf(label)
            val screenshot = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                hasForeground = (header.top.coerceAtLeast(0) until header.bottom.coerceAtMost(screenshot.height)).any { y ->
                    (header.left.coerceAtLeast(0) until header.right.coerceAtMost(screenshot.width)).any { x ->
                        val pixel = screenshot.getPixel(x, y)
                        (0..16 step 8).all { shift ->
                            kotlin.math.abs((pixel shr shift and 255) - (expected shr shift and 255)) <= 12
                        }
                    }
                }
                if (!hasForeground && SystemClock.uptimeMillis() + 500 >= deadline) {
                    File(activity.cacheDir, "episode-header-dark-test.png").outputStream().use {
                        screenshot.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                }
            } finally {
                screenshot.recycle()
            }
            if (!hasForeground) SystemClock.sleep(150)
        }
        assertTrue("The portrait header must use onSurface instead of the black ambient color", hasForeground)
    }

    private fun fixtureChapters(count: Int, branch: (Long) -> String? = { null }): List<ContentChapter> {
        val source = object : ContentSource {
            override val name = "fixture"
            override val locale = "en"
            override val contentType = ContentType.VIDEO
        }
        return (1L..count.toLong()).map { id ->
            ContentChapter(
                id = id, title = "Episode $id", number = id.toFloat(), volume = 0, url = "/$id",
                scanlator = null, uploadDate = 0, branch = branch(id), source = source,
            )
        }
    }

    private fun boundsOf(label: String): Rect {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            val node = findNode(automation.rootInActiveWindow, label)
            if (node != null && node.isVisibleToUser) return Rect().also(node::getBoundsInScreen)
            SystemClock.sleep(50)
        }
        error("Missing $label in ${describeTree(automation.rootInActiveWindow)}")
    }

    private fun automationInput(input: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input $input")).use {
            it.readBytes()
        }
        instrumentation.waitForIdleSync()
    }

    private fun withFixture(block: (IdleProbeActivity) -> Unit) {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // Shell launch also works on devices that block startActivitySync from background instrumentation.
        val command = "am start -W --windowingMode 1 -n " +
            "${context.packageName}/${IdleProbeActivity::class.java.name} --ez scene_recovery true"
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use {
            it.readBytes()
        }
        var activity: IdleProbeActivity? = null
        val launchDeadline = SystemClock.uptimeMillis() + 5_000
        while (activity == null && SystemClock.uptimeMillis() < launchDeadline) {
            instrumentation.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<IdleProbeActivity>().firstOrNull()
            }
            if (activity == null) SystemClock.sleep(100)
        }
        val fixture = requireNotNull(activity) { "Toolbar fixture did not resume" }
        try {
            block(fixture)
        } finally {
            instrumentation.runOnMainSync { fixture.finish() }
        }
    }

    private fun verifyControls(widthDp: Int, fontScale: Float) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val actions = CopyOnWriteArrayList<VideoPlayerAction>()
        withFixture { fixture ->
            instrumentation.runOnMainSync {
                val activity = fixture
                val metrics = activity.resources.displayMetrics
                val density = minOf(metrics.density, metrics.widthPixels.toFloat() / widthDp)
                activity.setContent {
                    MaterialTheme {
                        // The row reads its labels through the shared UiStrings catalog; without the Android provider it
                        // falls back to the raw resource names ("rotate_screen"), which no user ever sees.
                        CompositionLocalProvider(
                            LocalUiStrings provides AndroidUiStrings(activity),
                            LocalDensity provides Density(density, fontScale),
                        ) {
                            Box(Modifier.width(widthDp.dp).background(Color.Black)) {
                                VideoPlayerBottomControls(
                                    state = VideoPlayerControlState(
                                        hasPreviousChapter = true,
                                        hasNextChapter = true,
                                        qualityLabel = "1080p",
                                        chapterGroupLabel = "A very long chapter group label",
                                    ),
                                    onAction = actions::add,
                                )
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            val expected = listOf(
                "Previous chapter" to VideoPlayerAction.PreviousChapter,
                "Next chapter" to VideoPlayerAction.NextChapter,
                "Lock controls" to VideoPlayerAction.ToggleScreenLock,
                context.getString(R.string.rotate_screen) to VideoPlayerAction.ToggleFullscreen,
            )
            expected.forEach { (description, action) ->
                val deadline = SystemClock.uptimeMillis() + 5_000
                var node: AccessibilityNodeInfo? = null
                while (node == null && SystemClock.uptimeMillis() < deadline) {
                    node = findNode(instrumentation.uiAutomation.rootInActiveWindow, description)
                    if (node == null) SystemClock.sleep(100)
                }
                val bounds = Rect()
                node?.getBoundsInScreen(bounds)
                if (node == null || bounds.width() < 20) {
                    android.util.Log.i(
                        "PlayerControlsLayout",
                        "missing [$description] at ${widthDp}dp / font $fontScale; tree: " +
                            describeTree(instrumentation.uiAutomation.rootInActiveWindow),
                    )
                }
                assertTrue("$description is clipped at ${widthDp}dp / font $fontScale: $bounds", bounds.width() >= 20)
                assertTrue("$description must accept clicks", node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                instrumentation.waitForIdleSync()
                assertTrue("$description must invoke its original action", actions.contains(action))
            }
            listOf("Chapters").forEach { description ->
                var node = findNode(instrumentation.uiAutomation.rootInActiveWindow, description)
                while (node != null && !node.isClickable) node = node.parent
                assertTrue("$description must be accessible", node != null)
                assertTrue(node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                instrumentation.waitForIdleSync()
                assertTrue("$description must dispatch its action", actions.any {
                    it is VideoPlayerAction.OpenChapterSelection
                })
            }
            // Above the narrow tier the speed label is drawn in the row; at the narrow tier the row gives its place up
            // and the same control comes from the overflow menu, which must therefore be reachable in the row.
            val effectiveWidth = widthDp / fontScale
            val overflowLabel = context.getString(R.string.options)
            if (effectiveWidth >= 380f) {
                var node = findNode(instrumentation.uiAutomation.rootInActiveWindow, "1.00x")
                while (node != null && !node.isClickable) node = node.parent
                assertTrue("1.00x must be accessible at ${widthDp}dp / font $fontScale", node != null)
                assertTrue(node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                instrumentation.waitForIdleSync()
                assertTrue(actions.any { it is VideoPlayerAction.OpenPlaybackSpeed })
                assertNull(
                    "The bottom toolbar has nothing behind it, so it must not duplicate the top options menu",
                    findNode(instrumentation.uiAutomation.rootInActiveWindow, overflowLabel),
                )
            } else {
                var node = findNode(instrumentation.uiAutomation.rootInActiveWindow, overflowLabel)
                while (node != null && !node.isClickable) node = node.parent
                assertTrue("The overflow must be accessible at ${widthDp}dp / font $fontScale", node != null)
                assertTrue(node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                instrumentation.waitForIdleSync()
                assertTrue(actions.any { it is VideoPlayerAction.OpenMore })
            }
            // Wait for the system launch transition before capturing the composed toolbar.
            SystemClock.sleep(600)
            instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                // Kept in the app cache: `adb shell run-as <applicationId> cat cache/<name>` still reaches it while the
                // app is installed, which is how these shots were reviewed on a device.
                try {
                    File(context.cacheDir, "video-toolbar-$widthDp-$fontScale.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    private fun describeTree(node: AccessibilityNodeInfo?, depth: Int = 0): String {
        if (node == null) return ""
        val label = node.contentDescription?.toString() ?: node.text?.toString()
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val line = "${"  ".repeat(depth)}${node.className} [$label] $bounds\n"
        return buildString {
            append(line)
            for (index in 0 until node.childCount) append(describeTree(node.getChild(index), depth + 1))
        }
    }

    private fun findNode(node: AccessibilityNodeInfo?, description: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val label = node.contentDescription?.toString()
        if (label == description || node.text?.toString() == description ||
            description == "Chapters" && label?.startsWith("Chapters,") == true
        ) return node
        for (index in 0 until node.childCount) {
            findNode(node.getChild(index), description)?.let { return it }
        }
        return null
    }

}
