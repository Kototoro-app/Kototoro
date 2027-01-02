package org.skepsun.kototoro.video.ui.companion

import android.content.Intent
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.network.ContentHttpClient
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.core.ui.adaptive.UiPresentationMode

/**
 * Default-display test fixture for the real non-exported companion Activity.
 * This is independent of device eligibility and does not represent a real physical handheld.
 */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
@SdkSuppress(minSdkVersion = 30)
class VideoCompanionActivityTest {
    @get:Rule val hiltRule = HiltAndroidRule(this)

    // The production app prewarms networking; the Hilt test Application does not.
    @Inject
    @ContentHttpClient
    lateinit var contentClient: OkHttpClient

    @Inject
    lateinit var settings: AppSettings

    private fun snapshot() = VideoCompanionSnapshot(
        revision = 1,
        title = "Local video fixture",
        subtitle = "Chapter one",
        positionMs = 1000,
        durationMs = 12000,
        playing = false,
        locked = false,
        loading = false,
        episodes = listOf(CompanionEpisode(10, "One"), CompanionEpisode(20, "Two")),
        episodeId = 10,
        streams = listOf("Local A", "Local B"),
        streamIndex = 0,
    )

    private fun await(label: String, timeoutMs: Long = 20_000L, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(80)
        }
        error("Timed out: $label")
    }

    private fun inspect(
        scenario: ActivityScenario<VideoCompanionActivity>,
        label: String,
    ): CompanionComposeInspection.Inspection? {
        var result: CompanionComposeInspection.Inspection? = null
        scenario.onActivity { activity ->
            result = CompanionComposeInspection.inspect(activity, Display.DEFAULT_DISPLAY, label)
        }
        return result
    }

    private fun control(scenario: ActivityScenario<VideoCompanionActivity>, label: String): CompanionComposeInspection.Control {
        var result: CompanionComposeInspection.Control? = null
        await("real placed companion control '$label'") {
            result = inspect(scenario, label)?.control
            result != null
        }
        return requireNotNull(result)
    }

    @Test
    fun realControlSurfaceRoutesOnlyToCurrentSessionAndRevocationFinishesActivity() {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val originalMode = settings.uiPresentationMode
        val commands = CopyOnWriteArrayList<VideoCompanionCommand>()
        val session = VideoCompanionSession(Display.DEFAULT_DISPLAY) { commands.add(it) }
        try {
            // Manual Standard must keep the same compact, touch-driven UI on every display.
            settings.uiPresentationMode = UiPresentationMode.STANDARD
            instrumentation.runOnMainSync {
                VideoCompanionSessions.install(session)
                session.publish(snapshot())
            }
            val intent = Intent(context, VideoCompanionActivity::class.java)
                .putExtra(VideoCompanionActivity.EXTRA_TOKEN, session.token)
            ActivityScenario.launch<VideoCompanionActivity>(intent).use { scenario ->
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                fun tap(label: String) {
                    val bounds = control(scenario, label).bounds
                    val before = commands.size
                    val down = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                            bounds.exactCenterX(), bounds.exactCenterY(), 0).apply {
                            source = InputDevice.SOURCE_TOUCHSCREEN
                            instrumentation.sendPointerSync(this)
                            recycle()
                        }
                    }
                    // Tabs do not issue a command; only the real buttons/rows do.
                    if (label != context.getString(R.string.video_quality)) {
                        await("actual Standard touch command '$label'") { commands.size == before + 1 }
                    }
                }
                tap(context.getString(R.string.video_play))
                tap("Two")
                tap(context.getString(R.string.video_quality))
                tap("Local B")
                assertEquals(
                    listOf(VideoCompanionCommand.TogglePlayback(1), VideoCompanionCommand.Episode(1, 20),
                        VideoCompanionCommand.Stream(1, 1)),
                    commands.toList(),
                )
                instrumentation.runOnMainSync { VideoCompanionSessions.release(session) }
                await("revocation closes the real Standard Activity") { scenario.state == Lifecycle.State.DESTROYED }
            }
        } finally {
            instrumentation.runOnMainSync { VideoCompanionSessions.release(session) }
            settings.uiPresentationMode = originalMode
        }
    }

    @Test
    fun realTvControllerDpadGamepadAAndBackDriveFocusedCompanion() {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val originalMode = settings.uiPresentationMode
        val commands = CopyOnWriteArrayList<VideoCompanionCommand>()
        val session = VideoCompanionSession(Display.DEFAULT_DISPLAY) { commands.add(it) }
        var inputProbe: SecondaryWindowInputProbe? = null
        try {
            settings.uiPresentationMode = UiPresentationMode.TV
            instrumentation.runOnMainSync {
                VideoCompanionSessions.install(session)
                session.publish(snapshot())
            }
            val intent = Intent(context, VideoCompanionActivity::class.java)
                .putExtra(VideoCompanionActivity.EXTRA_TOKEN, session.token)
            ActivityScenario.launch<VideoCompanionActivity>(intent).use { scenario ->
                scenario.onActivity { inputProbe = SecondaryWindowInputProbe.attach(it, "default-tv-companion") }
                val probe = requireNotNull(inputProbe)

                fun focusWithDpad(label: String) {
                    // Focus must be real. This also lets Android leave touch mode naturally
                    // if this test follows a touchscreen test on the same emulator.
                    val attempted = mutableMapOf<Int?, MutableSet<Int>>()
                    repeat(12) {
                        val inspection = inspect(scenario, label)
                        val target = inspection?.control
                        val focused = inspection?.focused
                        if (inspection?.windowFocused == true &&
                            (target?.focused == true || (target != null && target.semanticsId == focused?.semanticsId))) return
                        val preferred = if (target != null && focused != null) {
                            val dx = target.bounds.centerX() - focused.bounds.centerX()
                            val dy = target.bounds.centerY() - focused.bounds.centerY()
                            val h = if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                            val v = if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                            if (kotlin.math.abs(dy) > kotlin.math.abs(dx)) listOf(v, h) else listOf(h, v)
                        } else emptyList()
                        val tried = attempted.getOrPut(focused?.semanticsId) { mutableSetOf() }
                        val key = (preferred + listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT,
                            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT)).firstOrNull { tried.add(it) }
                            ?: return@repeat
                        instrumentation.sendKeyDownUpSync(key)
                        val settleUntil = SystemClock.uptimeMillis() + 2_500L
                        while (SystemClock.uptimeMillis() < settleUntil) {
                            val next = inspect(scenario, label)
                            if (next?.windowFocused == true && (next.control?.focused == true ||
                                (next.control != null && next.control.semanticsId == next.focused?.semanticsId))) return
                            if (next?.focused?.semanticsId != focused?.semanticsId) break
                            SystemClock.sleep(100)
                        }
                    }
                    error("Real DPAD focus could not reach '$label'")
                }

                val play = context.getString(R.string.video_play)
                control(scenario, play)
                focusWithDpad(play)
                val keyStart = probe.keys.size
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER)
                await("one real DPAD center playback command") { commands.size == 1 }
                assertTrue(probe.keys.drop(keyStart).any { it.keyCode == KeyEvent.KEYCODE_DPAD_CENTER && it.action == KeyEvent.ACTION_UP })
                assertEquals(VideoCompanionCommand.TogglePlayback(1), commands.single())

                // A test owner publishes that playback changed; the same genuine UI
                // now renders Pause. The dispatch callback is never invoked by this fixture.
                instrumentation.runOnMainSync { session.publish(snapshot().copy(playing = true)) }
                val pause = context.getString(R.string.video_pause)
                control(scenario, pause)
                focusWithDpad(pause)
                val gamepadKeyStart = probe.keys.size
                val down = SystemClock.uptimeMillis()
                for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                    instrumentation.sendKeySync(KeyEvent(down, SystemClock.uptimeMillis(), action,
                        KeyEvent.KEYCODE_BUTTON_A, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_GAMEPAD))
                }
                await("one real gamepad A playback command") { commands.size == 2 }
                val delivered = probe.keys.drop(gamepadKeyStart).filter { it.keyCode == KeyEvent.KEYCODE_BUTTON_A }
                assertTrue(delivered.any { it.action == KeyEvent.ACTION_DOWN })
                assertTrue(delivered.any { it.action == KeyEvent.ACTION_UP })
                assertEquals(listOf(VideoCompanionCommand.TogglePlayback(1), VideoCompanionCommand.TogglePlayback(1)), commands.toList())

                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                await("real Back closes the TV companion") { scenario.state == Lifecycle.State.DESTROYED }
                instrumentation.runOnMainSync { assertTrue(session.isClosed) }
                assertEquals(2, commands.size)
            }
        } finally {
            instrumentation.runOnMainSync {
                inputProbe?.detach()
                VideoCompanionSessions.release(session)
            }
            settings.uiPresentationMode = originalMode
        }
    }
}
