package org.skepsun.kototoro.video.ui.companion

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import javax.inject.Inject
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.model.LocalVideoSource
import org.skepsun.kototoro.core.nav.AppRouter
import org.skepsun.kototoro.core.network.ContentHttpClient
import org.skepsun.kototoro.core.ui.adaptive.DualScreenCoordinator
import org.skepsun.kototoro.video.player.VideoPlaybackStatus
import org.skepsun.kototoro.video.player.VideoPlayerEngine
import org.skepsun.kototoro.video.ui.VideoPlayerActivity

/**
 * Opt-in Android-system two-display integration fixture.
 *
 * The runner must create a Developer Options overlay display and pass its real logical ID
 * as duoSecondaryDisplayId. After READY_TO_REMOVE_DISPLAY:<id> is logged, the runner removes
 * that overlay and restores its original global setting, including on failure. We do not write
 * device settings from inside this test. An absent argument skips the test on ordinary CI.
 *
 * The overlay is intentionally NOT accepted by production handheld detection. Only this test
 * installs a capability into the actual video owner. Commands, playback, ActivityOptions,
 * display routing, input, and Activity/session teardown are otherwise the real implementations.
 * This is not evidence that an OEM handheld's physical panels or buttons behave identically.
 */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
@SdkSuppress(minSdkVersion = 30)
class VideoCompanionSecondaryDisplayTest {
    @get:Rule val hiltRule = HiltAndroidRule(this)

    // The Hilt test Application does not prewarm production networking during startup.
    @Inject
    @ContentHttpClient
    lateinit var contentClient: OkHttpClient

    @Test
    fun actualSecondaryDisplayControlsRealOwnerAndBackAndRemovalRevokeCapability() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val suppliedDisplay = InstrumentationRegistry.getArguments().getString("duoSecondaryDisplayId")?.toIntOrNull()
        assumeTrue("Requires an externally created overlay display and duoSecondaryDisplayId", suppliedDisplay != null)
        val displayId = requireNotNull(suppliedDisplay)
        val context = instrumentation.targetContext
        val displayManager = requireNotNull(context.getSystemService(DisplayManager::class.java))
        val activityManager = requireNotNull(context.getSystemService(ActivityManager::class.java))
        assumeTrue("Android does not advertise secondary-display Activities",
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS))
        assumeTrue("Requested test display is absent: $displayId", displayManager.getDisplay(displayId)?.isValid == true)
        val targetIntent = Intent(context, VideoCompanionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        assumeTrue("Android refused Activity start on test display $displayId",
            activityManager.isActivityStartAllowedOnDisplay(context, displayId, targetIntent))

        hiltRule.inject()
        val fixture = File.createTempFile("duo-video-", ".mp4", context.cacheDir)
        instrumentation.context.assets.open("video/duo-controls.mp4").use { input ->
            fixture.outputStream().use(input::copyTo)
        }
        val uri = Uri.fromFile(fixture)
        val ownerIntent = Intent(context, VideoPlayerActivity::class.java).setData(uri)
            .putExtra(AppRouter.KEY_URL, uri.toString())
            .putExtra(AppRouter.KEY_SOURCE, LocalVideoSource.name)
            .putExtra(AppRouter.KEY_TITLE, "Dual display local video fixture")
        val ownerType = VideoPlayerActivity::class.java
        val engineField = ownerType.getDeclaredField("videoPlayer").apply { isAccessible = true }
        val sessionField = ownerType.getDeclaredField("companionSession").apply { isAccessible = true }
        val ownerDisplayField = ownerType.getDeclaredField("companionOwnerDisplayId").apply { isAccessible = true }
        val publish = ownerType.getDeclaredMethod("publishCompanionSnapshot").apply { isAccessible = true }
        val close = ownerType.getDeclaredMethod("closeVideoCompanion").apply { isAccessible = true }
        val dispatch = ownerType.getDeclaredMethod("dispatchCompanionCommand", VideoCompanionCommand::class.java)
            .apply { isAccessible = true }
        val automation = instrumentation.uiAutomation
        val originalFlags = automation.serviceInfo.flags

        fun await(label: String, timeoutMs: Long = 20_000L, condition: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + timeoutMs
            while (SystemClock.uptimeMillis() < deadline) {
                if (condition()) return
                SystemClock.sleep(80)
            }
            error("Timed out: $label")
        }
        fun onMain(condition: () -> Boolean): Boolean {
            var result = false
            instrumentation.runOnMainSync { result = condition() }
            return result
        }
        fun activeCompanionOnSecondary(): Boolean = onMain {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            listOf(Stage.STARTED, Stage.RESUMED, Stage.PAUSED).any { stage ->
                monitor.getActivitiesInStage(stage).any {
                    it is VideoCompanionActivity && it.display?.displayId == displayId && !it.isFinishing
                }
            }
        }
        fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && (node.text?.toString() == label || node.contentDescription?.toString() == label)) return node
            for (index in 0 until node.childCount) find(node.getChild(index), label)?.let { return it }
            return null
        }
        fun control(label: String): AccessibilityNodeInfo {
            var result: AccessibilityNodeInfo? = null
            await("accessible real secondary-display control $label") {
                result = automation.windowsOnAllDisplays.get(displayId).orEmpty().firstNotNullOfOrNull { find(it.root, label) }
                result != null
            }
            return requireNotNull(result)
        }
        fun input(command: String) {
            // Official Android shell input interface: unlike undirected Instrumentation.sendPointerSync,
            // this targets the ACTUAL display without injecting events into the primary screen.
            val output = ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("input -d $displayId $command"),
            ).bufferedReader().use { it.readText() }
            assertFalse("Android input rejected command: $output", output.contains("Error", ignoreCase = true))
        }

        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            ActivityScenario.launch<VideoPlayerActivity>(ownerIntent).use { ownerScenario ->
                lateinit var originalPlayer: VideoPlayerEngine
                lateinit var actualOwner: VideoPlayerActivity
                // The 120-second low-resolution fixture survives severely janky emulator
                // startup without hitting the production <90s suspicious-short-media heuristic.
                // The longer test-only observation window changes no production timeout.
                await("real Media3 owner ready", timeoutMs = 60_000L) {
                    var ready = false
                    ownerScenario.onActivity { owner ->
                        actualOwner = owner
                        val player = engineField.get(owner) as? VideoPlayerEngine
                        if (player?.snapshot?.status == VideoPlaybackStatus.READY && player.durationMs in 119_000L..121_000L) {
                            Log.i(TAG, "OWNER_READY duration=${player.durationMs} position=${player.positionMs}")
                            originalPlayer = player
                            player.pause()
                            player.seekTo(1_000L)
                            ready = true
                        }
                    }
                    ready
                }
                await("real Media3 owner paused at starting position", timeoutMs = 60_000L) {
                    onMain {
                        originalPlayer.snapshot.status == VideoPlaybackStatus.READY &&
                            !originalPlayer.isPlaying && originalPlayer.positionMs in 500L..2_000L
                    }
                }
                fun openTestCompanion(): VideoCompanionSession {
                    lateinit var scoped: VideoCompanionSession
                    ownerScenario.onActivity { owner ->
                        val primaryDisplayId = requireNotNull(owner.display).displayId
                        assertNotEquals("Fixture must use a real, different display", primaryDisplayId, displayId)
                        assertNull("Production must reject a developer overlay as a handheld panel",
                            DualScreenCoordinator.snapshot(owner).secondaryDisplayId)
                        assertSame(originalPlayer, engineField.get(owner))
                        close.invoke(owner)
                        scoped = VideoCompanionSession(displayId) { command -> dispatch.invoke(owner, command) }
                        // Only test setup installs this capability. None of the production
                        // launch/display policy checks is changed or bypassed in shipped code.
                        sessionField.set(owner, scoped)
                        ownerDisplayField.set(owner, primaryDisplayId)
                        VideoCompanionSessions.install(scoped)
                        publish.invoke(owner)
                        assertNotNull("Real owner published a snapshot", scoped.state.value)
                        val companionIntent = Intent(targetIntent)
                            .putExtra(VideoCompanionActivity.EXTRA_TOKEN, scoped.token)
                        owner.startActivity(companionIntent, ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle())
                    }
                    await("actual companion Activity on different display $displayId") { activeCompanionOnSecondary() }
                    ownerScenario.onActivity { owner ->
                        assertTrue("Owner should remain visible", owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                        assertSame(originalPlayer, engineField.get(owner))
                    }
                    return scoped
                }
                val first = openTestCompanion()

                // Touch play on the secondary display. The real owner, not a fake command sink,
                // must resume its existing Media3 engine and publish the new playing state.
                val playBounds = Rect().also { control(context.getString(R.string.video_play)).getBoundsInScreen(it) }
                input("tap ${playBounds.centerX()} ${playBounds.centerY()}")
                await("real owner playing after secondary touch") {
                    onMain {
                        // The fixture did not install the production topology subscription;
                        // sample through the real owner publication method rather than fabricating state.
                        publish.invoke(actualOwner)
                        originalPlayer.isPlaying && first.state.value?.playing == true && originalPlayer.positionMs > 1_250L
                    }
                }

                val pause = control(context.getString(R.string.video_pause))
                var focusedControl: AccessibilityNodeInfo? = pause
                while (focusedControl != null && !focusedControl.isFocusable) focusedControl = focusedControl.parent
                val focusTarget = requireNotNull(focusedControl) { "Secondary pause has no keyboard focus target" }
                assertTrue("Secondary pause must accept input focus", focusTarget.performAction(AccessibilityNodeInfo.ACTION_FOCUS))
                input("keyevent KEYCODE_DPAD_CENTER")
                await("real owner paused after secondary DPAD center") {
                    onMain {
                        publish.invoke(actualOwner)
                        !originalPlayer.isPlaying && first.state.value?.playing == false
                    }
                }

                input("keyevent KEYCODE_BACK")
                await("secondary Back revokes the capability") { onMain { first.isClosed } }
                await("secondary Activity removed after Back") { !activeCompanionOnSecondary() }
                ownerScenario.onActivity { owner ->
                    assertTrue("Secondary Back must not dismiss the owner", owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                    assertSame(originalPlayer, engineField.get(owner))
                }

                val second = openTestCompanion()
                Log.i(TAG, "READY_TO_REMOVE_DISPLAY:$displayId")
                // External, lock-owning test runner removes the overlay now. Android may destroy
                // or relocate the window; the real companion lifecycle must revoke either way.
                await("external runner removed the overlay display", 45_000L) { displayManager.getDisplay(displayId) == null }
                await("display removal invalidated real companion capability") { onMain { second.isClosed } }
                ownerScenario.onActivity { owner ->
                    assertTrue(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                    assertSame(originalPlayer, engineField.get(owner))
                    assertNull(VideoCompanionSessions.find(second.token, displayId))
                }
            }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            fixture.delete()
        }
    }

    private companion object {
        const val TAG = "DuoSecondaryDisplayTest"
    }
}
