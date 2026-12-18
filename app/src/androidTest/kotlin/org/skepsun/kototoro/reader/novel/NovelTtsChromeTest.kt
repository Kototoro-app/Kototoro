package org.skepsun.kototoro.reader.novel

import android.content.Intent
import androidx.preference.PreferenceManager
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.view.InputDevice
import android.view.MotionEvent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import org.junit.Rule
import org.junit.Before
import dagger.hilt.android.EntryPointAccessors
import org.skepsun.kototoro.core.BaseApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.prefs.ReaderControl
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.model.LocalNovelSource
import org.skepsun.kototoro.core.model.parcelable.ParcelableContent
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.local.data.input.LocalContentParser
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.reader.novel.compose.NovelChromeTheme
import org.skepsun.kototoro.reader.novel.compose.NovelComposeReaderUiState
import org.skepsun.kototoro.reader.novel.compose.NovelReaderBottomChrome
import org.skepsun.kototoro.reader.novel.compose.NovelReaderChromeCallbacks
import org.skepsun.kototoro.reader.novel.compose.NovelReaderTopChrome
import org.skepsun.kototoro.reader.novel.tts.TtsState
import org.skepsun.kototoro.reader.novel.tts.TtsPlaybackSpeed

/** Tests production reader chrome with deterministic speech state; doesn't replace an audio E2E. */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class NovelTtsChromeTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext

    @Before
    fun prepareAppGraph() {
        hiltRule.inject()
        val entry = EntryPointAccessors.fromApplication(context, BaseApp.BaseAppEntryPoint::class.java)
        // Production initializes the network graph off-main before the first themed activity.
        entry.ireaderExtensionManager()
        entry.cloudstreamRuntimeManager()
        entry.imageLoader()
    }

    @Test
    fun miniDockCoexistsWithProgressAndWorksWithChromeHiddenOrOnOnePage() {
        var state by mutableStateOf(
            NovelComposeReaderUiState(
                workTitle = "The last train", chapterTitle = "The station in the mist",
                controlsVisible = true, progressMax = 7f, progressValue = 2f, progressLabel = "3 / 8",
            ),
        )
        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scene ->
            scene.onActivity { activity ->
                activity.setContent {
                    KototoroTheme {
                        val palette = novelReaderPalette(NovelReaderThemePreset.PAPER, false)
                        val callbacks = NovelReaderChromeCallbacks(
                            onShowTtsControls = { state = state.copy(ttsControlsVisible = true) },
                            onHideTtsControls = { state = state.copy(ttsControlsVisible = false) },
                            onTtsPlayPause = {
                                state = state.copy(
                                    ttsState = if (state.ttsState == TtsState.PLAYING) TtsState.PAUSED else TtsState.PLAYING,
                                )
                            },
                            onTtsClose = { state = state.copy(hasTtsSession = false, ttsControlsVisible = false) },
                        )
                        NovelChromeTheme(palette, enabled = true) {
                            Box(Modifier.fillMaxSize().background(Color(palette.backgroundColor))) {
                                Column(Modifier.padding(horizontal = 26.dp, vertical = 118.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                                    Text("The station in the mist", fontSize = 25.sp, color = Color(palette.textColor))
                                    Text("Fog rose from between the tracks. In the distance, the signal was still lit for a train that had not arrived.", fontSize = 18.sp, color = Color(palette.textColor))
                                    Text("Lin closed the book and looked across the platform. The rain had let up, but water still fell from the eaves.", fontSize = 18.sp, color = Color(palette.textColor))
                                    Text("He slipped the ticket deeper into his pocket and stood up.", fontSize = 18.sp, color = Color(palette.textColor))
                                }
                                Box(Modifier.align(Alignment.TopCenter)) { NovelReaderTopChrome(state, callbacks, false) }
                                Box(Modifier.align(Alignment.BottomCenter)) {
                                    NovelReaderBottomChrome(state, callbacks, setOf(ReaderControl.TTS), true, false)
                                }
                            }
                        }
                    }
                }
            }
            awaitLabel(context.getString(org.skepsun.kototoro.R.string.prev_chapter))
            screenshot("01-reader")
            scene.onActivity {
                state = state.copy(hasTtsSession = true, ttsState = TtsState.PLAYING, ttsHighlightRange = 12..20)
            }
            awaitLabel(context.getString(org.skepsun.kototoro.R.string.novel_reader_tts_playing))
            assertNotNull(awaitLabel(context.getString(org.skepsun.kototoro.R.string.prev_chapter)))
            screenshot("02-dock-with-progress")
            scene.onActivity { state = state.copy(controlsVisible = false, progressMax = 0f) }
            awaitLabel(context.getString(org.skepsun.kototoro.R.string.novel_reader_tts_stop))
            assertFalse(state.controlsVisible)
            awaitLabel(context.getString(org.skepsun.kototoro.R.string.pause))
            val chapterLabel = context.getString(org.skepsun.kototoro.R.string.prev_chapter)
            val until = SystemClock.uptimeMillis() + 5000
            while (lookup(inst.uiAutomation.rootInActiveWindow, chapterLabel, exact = true) != null) {
                check(SystemClock.uptimeMillis() < until) { "Reading progress did not hide" }
                SystemClock.sleep(120)
            }
            awaitLabel(context.getString(org.skepsun.kototoro.R.string.novel_reader_tts_stop))
            screenshot("03-single-page-hidden-chrome")
        }
    }

    @Test
    fun localNovelOpensAndPlaysWithTheSystemEngine() {
        com.github.tvbox.osc.base.App.init(context)
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val previousControls = prefs.getStringSet(AppSettings.KEY_NOVEL_READER_CONTROLS, null)?.toSet()
        val previousEngine = prefs.getString("tts_engine_type", null)
        val previousSpeed = if (prefs.contains(TtsPlaybackSpeed.KEY)) TtsPlaybackSpeed.read(prefs) else null
        val book = File(context.cacheDir, "tts-dock-sample.txt")
        book.writeText(
            "The station in the mist\n\n" +
                "Fog rose from between the old tracks. The distant signal was still lit for a train that had not arrived. " +
                "Lin closed his book and looked across the platform. The rain had let up, but water still fell from the eaves. " +
                "He remembered a postcard that had never been sent. On the back, there was only one line. " +
                "Come back when the lights are on. He slipped the ticket deeper into his pocket and stood up.",
        )
        val local = kotlinx.coroutines.runBlocking { LocalContentParser(book).getContent(withDetails = true).manga }
        val novel = local.copy(source = LocalNovelSource, chapters = local.chapters?.map { it.copy(source = LocalNovelSource) })
        val intent = Intent(context, NovelReaderActivity::class.java)
            .putExtra(AppRouter.KEY_MANGA, ParcelableContent(novel)).putExtra(AppRouter.KEY_ID, novel.id)
        prefs.edit().putStringSet(AppSettings.KEY_NOVEL_READER_CONTROLS, setOf(ReaderControl.TTS.name))
            .putString("tts_engine_type", "SYSTEM").putFloat(TtsPlaybackSpeed.KEY, 1f).commit()
        try {
            ActivityScenario.launch<NovelReaderActivity>(intent).use {
                awaitLabel("Fog rose", exact = false)
                SystemClock.sleep(1700)
                screenshot("05-local-novel")
                clickLabel(context.getString(org.skepsun.kototoro.R.string.novel_read_aloud))
                awaitLabel(context.getString(org.skepsun.kototoro.R.string.pause))
                screenshot("06-local-novel-playing")
                clickLabel(context.getString(org.skepsun.kototoro.R.string.pause))
                val paused = context.getString(org.skepsun.kototoro.R.string.novel_reader_tts_paused)
                val panel = context.getString(org.skepsun.kototoro.R.string.novel_reader_tts_controls)
                awaitLabel(paused)
                val beforePanel = screenshot("07-before-speech-panel")
                clickLabel(paused)
                awaitLabel(panel)
                val withPanel = screenshot("08-light-speech-scrim")
                // Sample the same uncovered paper in both frames, away from the text margin.
                assertTrue("The speech panel obscured the paper behind it",
                    paperBrightness(withPanel) >= paperBrightness(beforePanel) * 0.86)
                beforePanel.recycle()
                withPanel.recycle()

                val speed = context.getString(org.skepsun.kototoro.R.string.tts_speed)
                clickLabel(speed, exact = false)
                clickLabel(TtsPlaybackSpeed.label(1.25f))
                assertEquals(1.25f, TtsPlaybackSpeed.read(prefs), 0.001f)
                awaitLabel(panel)
                clickLabel(context.getString(org.skepsun.kototoro.R.string.novel_reader_tts_voice))
                awaitLabel(context.getString(org.skepsun.kototoro.R.string.tts_system_voice_default))
                inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                awaitLabel(panel)
                inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                awaitLabel(paused)
                clickLabel(context.getString(org.skepsun.kototoro.R.string.novel_reader_tts_stop))
            }
        } finally {
            prefs.edit().putStringSet(AppSettings.KEY_NOVEL_READER_CONTROLS, previousControls)
                .putString("tts_engine_type", previousEngine).apply {
                    if (previousSpeed == null) remove(TtsPlaybackSpeed.KEY) else putFloat(TtsPlaybackSpeed.KEY, previousSpeed)
                }.commit()
            book.delete()
        }
    }

    private fun awaitLabel(label: String, exact: Boolean = true): AccessibilityNodeInfo {
        val until = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < until) {
            val found = lookup(inst.uiAutomation.rootInActiveWindow, label, exact)
            if (found != null) return found
            SystemClock.sleep(150)
        }
        error("Missing label: $label")
    }

    private fun lookup(node: AccessibilityNodeInfo?, label: String, exact: Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (listOfNotNull(node.text, node.contentDescription).any {
            if (exact) it.toString() == label else it.contains(label)
        }) return node
        return (0 until node.childCount).firstNotNullOfOrNull { lookup(node.getChild(it), label, exact) }
    }

    private fun clickLabel(label: String, exact: Boolean = true) {
        val labelNode = awaitLabel(label, exact)
        val bounds = Rect().also(labelNode::getBoundsInScreen)
        check(!bounds.isEmpty) { "Empty bounds: $label" }
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try {
                assertTrue("Input dispatch failed: $label", inst.uiAutomation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
        SystemClock.sleep(350)
    }

    private fun paperBrightness(bitmap: Bitmap): Double {
        val color = bitmap.getPixel(bitmap.width * 4 / 100, bitmap.height * 40 / 100)
        return 0.2126 * AndroidColor.red(color) + 0.7152 * AndroidColor.green(color) + 0.0722 * AndroidColor.blue(color)
    }

    private fun screenshot(name: String): Bitmap {
        inst.waitForIdleSync()
        SystemClock.sleep(650)
        val folder = File(context.getExternalFilesDir(null), "novel-tts-qa").apply { mkdirs() }
        val bitmap = requireNotNull(inst.uiAutomation.takeScreenshot())
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }
}
