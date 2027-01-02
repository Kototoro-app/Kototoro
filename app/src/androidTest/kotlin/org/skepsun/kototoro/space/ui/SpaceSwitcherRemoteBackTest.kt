package org.skepsun.kototoro.space.ui

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.prefs.UiPresentationMode
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.UiPresentationConfig

/** Production SpaceSidekick + rail entry, exercised with actual hardware key events. */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class SpaceSwitcherRemoteBackTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun tvBackAndGamepadBDismissBeforePage() = verifyRemote(UiPresentationMode.TV)

    @Test
    fun handheldDpadBackAndGamepadBDismissBeforePage() = verifyRemote(UiPresentationMode.STANDARD)

    private fun verifyRemote(mode: UiPresentationMode) = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val open = AtomicBoolean(false)
        val openerFocused = AtomicBoolean(false)
        val dismissals = AtomicInteger(0)
        val pageBacks = AtomicInteger(0)
        val config = UiPresentationConfig(mode, mode)
        instrumentation.runOnMainSync {
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalUiPresentationConfig provides config) {
                        var visible by remember { mutableStateOf(false) }
                        val opener = remember { FocusRequester() }
                        LaunchedEffect(Unit) { opener.requestFocus() }
                        Box(Modifier.fillMaxSize()) {
                            SpaceSwitcherRailButton(
                                activeSpaceId = SpaceUiState().activeSpaceId,
                                onClick = {
                                    visible = true
                                    open.set(true)
                                },
                                modifier = Modifier.focusRequester(opener).onFocusChanged {
                                    openerFocused.set(it.isFocused)
                                },
                            )
                            SpaceSidekick(
                                state = SpaceUiState(switcherVisible = visible, switcherEnabled = true),
                                onAction = {
                                    if (it == SpaceAction.DismissSwitcher) {
                                        dismissals.incrementAndGet()
                                        visible = false
                                        open.set(false)
                                    }
                                },
                                visible = false,
                                modifier = Modifier.matchParentSize(),
                            )
                            // Intentionally composed after the drawer, as page-level navigation
                            // can be registered late or re-created by navigation scene changes.
                            BackHandler { pageBacks.incrementAndGet() }
                        }
                    }
                }
            }
        }
        fun key(code: Int) {
            if (code == KeyEvent.KEYCODE_BUTTON_B) {
                ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.uiAutomation.executeShellCommand("input gamepad keyevent $code"),
                ).use { it.readBytes() }
            } else {
                instrumentation.sendKeyDownUpSync(code)
            }
            instrumentation.waitForIdleSync()
        }
        // The physical focus path puts Compose into keyboard input mode.
        key(KeyEvent.KEYCODE_DPAD_UP)
        await("rail opener focused") { openerFocused.get() }

        for ((index, dismissKey) in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE).withIndex()) {
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            await("space panel opened") { open.get() }
            await("modal input window") {
                var focused = true
                instrumentation.runOnMainSync { focused = activity.hasWindowFocus() }
                !focused
            }
            key(dismissKey)
            await("space panel dismissed") { !open.get() && dismissals.get() == index + 1 }
            await("opener regained input") {
                var focused = false
                instrumentation.runOnMainSync { focused = activity.hasWindowFocus() }
                focused && openerFocused.get()
            }
            check(pageBacks.get() == 0) { "The page handled Back through the open Space panel" }
        }

        key(KeyEvent.KEYCODE_BACK)
        await("ordinary page Back") { pageBacks.get() == 1 }
        check(dismissals.get() == 3)
    }

    private fun await(message: String, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5000
        while (!predicate() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
        check(predicate()) { message }
    }

    private fun withFixture(block: (IdleProbeActivity) -> Unit) {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val command = "am start -W --windowingMode 1 -n " +
            "${context.packageName}/${IdleProbeActivity::class.java.name} --ez scene_recovery true"
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
        var activity: IdleProbeActivity? = null
        await("fixture launched") {
            instrumentation.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<IdleProbeActivity>().firstOrNull()
            }
            activity != null
        }
        val fixture = requireNotNull(activity)
        try { block(fixture) } finally { instrumentation.runOnMainSync { fixture.finish() } }
    }
}
