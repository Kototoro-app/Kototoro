package org.skepsun.kototoro.video.ui.companion

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Window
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
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt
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
 * The runner creates a native emulator secondary display (or a Developer Options overlay)
 * and passes its real logical ID as duoSecondaryDisplayId. After READY_TO_REMOVE_DISPLAY:<id>
 * is logged, the runner removes the test display and restores its original state, including on
 * failure. We do not write device settings from inside this test. An absent argument skips CI.
 *
 * A development emulator display is intentionally NOT accepted by production handheld detection. Only this test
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
    fun actualSecondaryDisplayControlsRealOwnerAndBackAndRemovalRevokeCapability() =
        runSecondaryDisplayFixture(verifyInput = true)

    /**
     * Separate opt-in scope for a real logical display whose secure input route cannot be
     * exercised by the emulator's overlay. Proves the windows, existing player, and removal
     * lifecycle only. The full test above still requires genuine secondary input.
     * Run the two methods in separate instrumentation processes (Hilt cache isolation).
     */
    @Test
    fun actualSecondaryDisplayLifecycleAndRemovalPreserveOwner() =
        runSecondaryDisplayFixture(verifyInput = false)

    private fun runSecondaryDisplayFixture(verifyInput: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val suppliedDisplay = InstrumentationRegistry.getArguments().getString("duoSecondaryDisplayId")?.toIntOrNull()
        assumeTrue("Requires an externally created test display and duoSecondaryDisplayId", suppliedDisplay != null)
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
        val inputProbes = mutableListOf<SecondaryWindowInputProbe>()
        val receivedCommands = CopyOnWriteArrayList<VideoCompanionCommand>()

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
        /** Must be invoked on the instrumentation main thread. */
        fun actualCompanion(): VideoCompanionActivity? {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            return listOf(Stage.STARTED, Stage.RESUMED, Stage.PAUSED).asSequence()
                .flatMap { monitor.getActivitiesInStage(it).asSequence() }
                .filterIsInstance<VideoCompanionActivity>()
                .firstOrNull { it.display?.displayId == displayId && !it.isFinishing }
        }
        fun activeCompanionOnSecondary(): Boolean = onMain { actualCompanion() != null }

        fun recordUiState(reason: String, session: VideoCompanionSession) {
            var secondaryWindow: Window? = null
            runCatching {
                instrumentation.runOnMainSync {
                    val activity = actualCompanion()
                    secondaryWindow = activity?.window
                    val decor = secondaryWindow?.decorView
                    val state = session.state.value
                    // Only flags/counters: never dump title or stream metadata from a real device.
                    Log.i(TAG, "UI_DIAGNOSTIC $reason sessionClosed=${session.isClosed} snapshotPresent=${state != null}" +
                        " playing=${state?.playing} loading=${state?.loading} locked=${state?.locked}" +
                        " position=${state?.positionMs} duration=${state?.durationMs}")
                    Log.i(TAG, "UI_DIAGNOSTIC actualDisplay=${activity?.display?.displayId}" +
                        " lifecycle=${activity?.lifecycle?.currentState} windowFocus=${activity?.hasWindowFocus()}" +
                        " decorShown=${decor?.isShown} decorSize=${decor?.width}x${decor?.height}" +
                        " touchMode=${decor?.isInTouchMode} flags=${secondaryWindow?.attributes?.flags}" +
                        " decorAccessibilityWindowId=${decor?.createAccessibilityNodeInfo()?.windowId}")
                }
            }.onFailure { Log.w(TAG, "Could not query actual secondary Activity", it) }

            runCatching {
                val windows = automation.windowsOnAllDisplays
                Log.i(TAG, "UI_DIAGNOSTIC reportedDisplays=${(0 until windows.size()).map(windows::keyAt)} wanted=$displayId")
                var remaining = 180
                fun dump(node: AccessibilityNodeInfo?, depth: Int) {
                    if (node == null || remaining-- <= 0 || depth > 14) return
                    val bounds = Rect().also(node::getBoundsInScreen)
                    Log.i(TAG, "NODE ${" ".repeat(depth)} window=${node.windowId} text=${node.text}" +
                        " description=${node.contentDescription} class=${node.className}" +
                        " visible=${node.isVisibleToUser} enabled=${node.isEnabled} clickable=${node.isClickable}" +
                        " focusable=${node.isFocusable} focused=${node.isFocused} bounds=$bounds children=${node.childCount}")
                    for (index in 0 until node.childCount) dump(node.getChild(index), depth + 1)
                }
                for (index in 0 until windows.size()) {
                    val key = windows.keyAt(index)
                    for (window in windows.valueAt(index)) {
                        Log.i(TAG, "WINDOW mapDisplay=$key actualDisplay=${window.displayId} id=${window.id}" +
                            " active=${window.isActive} focused=${window.isFocused} type=${window.type}" +
                            " title=${window.title.takeIf { window.displayId == displayId }}")
                        // The fixture only uses synthetic metadata, but trace only the target tree.
                        if (window.displayId == displayId) {
                            val root = window.root
                            if (root?.packageName?.toString() == context.packageName) dump(root, 0)
                        }
                    }
                }
                val active = automation.rootInActiveWindow
                Log.i(TAG, "ACTIVE_ROOT display=${active?.window?.displayId} window=${active?.windowId}" +
                    " children=${active?.childCount}")
                if (active?.window?.displayId == displayId &&
                    active.packageName?.toString() == context.packageName) dump(active, 0)
            }.onFailure { Log.w(TAG, "Could not query secondary accessibility windows", it) }

            // Public Android Window screenshot API; secure windows may reject capture or render
            // black. Never clear FLAG_SECURE or fabricate a capture from the primary display.
            if (Build.VERSION.SDK_INT >= 34) {
                runCatching {
                    val target = secondaryWindow
                    val screenshot = if (target == null) null else automation.takeScreenshot(target)
                    if (screenshot == null) {
                        Log.i(TAG, "UI_DIAGNOSTIC secondary Window screenshot unavailable (possibly FLAG_SECURE)")
                    } else {
                        try {
                            val file = File(context.getExternalFilesDir(null), "duo-secondary-window-${SystemClock.uptimeMillis()}.png")
                            file.outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            var nonBlack = 0
                            for (y in 0 until screenshot.height step 16) for (x in 0 until screenshot.width step 16) {
                                if (screenshot.getPixel(x, y) and 0x00ffffff != 0) nonBlack++
                            }
                            Log.i(TAG, "UI_DIAGNOSTIC secondary Window capture=${file.name} size=${screenshot.width}x${screenshot.height}" +
                                " nonBlackSamples=$nonBlack")
                        } finally {
                            screenshot.recycle()
                        }
                    }
                }.onFailure { Log.w(TAG, "Secondary Window screenshot refused", it) }
            }
        }

        fun inspectComposeControl(stringId: Int): CompanionComposeInspection.Inspection? {
            var inspection: CompanionComposeInspection.Inspection? = null
            instrumentation.runOnMainSync {
                val activity = actualCompanion() ?: return@runOnMainSync
                inspection = CompanionComposeInspection.inspect(activity, displayId, activity.getString(stringId))
            }
            return inspection
        }
        fun recordComposeState(reason: String, inspection: CompanionComposeInspection.Inspection?) {
            Log.i(TAG, "COMPOSE_DIAGNOSTIC $reason actualDisplay=${inspection?.displayId}" +
                " root=${inspection?.rootWidth}x${inspection?.rootHeight} windowFocus=${inspection?.windowFocused}" +
                " target=${inspection?.control} focus=${inspection?.focused}")
            inspection?.trace.orEmpty().forEach { Log.i(TAG, "COMPOSE_NODE $it") }
        }
        fun control(stringId: Int, session: VideoCompanionSession): CompanionComposeInspection.Control {
            var latest: CompanionComposeInspection.Inspection? = null
            val label = context.getString(stringId)
            try {
                await("real placed Compose secondary-display control '$label'", timeoutMs = 35_000L) {
                    latest = inspectComposeControl(stringId)
                    // The actual touch is allowed to move window focus from the primary
                    // display to this already attached, visible and placed secondary control.
                    latest?.control != null
                }
            } catch (failure: IllegalStateException) {
                recordComposeState("missing $label", latest)
                recordUiState("missing control $label", session)
                throw failure
            }
            recordComposeState("located $label", latest)
            return requireNotNull(latest?.control)
        }
        fun input(command: String) {
            // Official Android shell input interface: unlike undirected Instrumentation.sendPointerSync,
            // this targets the ACTUAL display without injecting events into the primary screen.
            val output = ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("input -d $displayId $command"),
            ).bufferedReader().use { it.readText() }
            assertFalse("Android input rejected command: $output", output.contains("Error", ignoreCase = true))
        }

        fun focusUsingDpad(stringId: Int, session: VideoCompanionSession) {
            // Only public per-display key events change focus. Semantics is an observer,
            // never an invocation shortcut such as RequestFocus or OnClick.
            val attempted = HashMap<Int?, MutableSet<String>>()
            val allDirections = listOf("KEYCODE_DPAD_DOWN", "KEYCODE_DPAD_RIGHT", "KEYCODE_DPAD_UP", "KEYCODE_DPAD_LEFT")
            repeat(14) {
                val inspection = inspectComposeControl(stringId)
                val target = inspection?.control
                val focused = inspection?.focused
                if (inspection?.windowFocused == true &&
                    (target?.focused == true || (target != null && target.semanticsId == focused?.semanticsId))) return
                val preferred = if (target != null && focused != null) {
                    val dx = target.bounds.centerX() - focused.bounds.centerX()
                    val dy = target.bounds.centerY() - focused.bounds.centerY()
                    val horizontal = if (dx > 0) "KEYCODE_DPAD_RIGHT" else "KEYCODE_DPAD_LEFT"
                    val vertical = if (dy > 0) "KEYCODE_DPAD_DOWN" else "KEYCODE_DPAD_UP"
                    if (kotlin.math.abs(dy) > kotlin.math.abs(dx)) listOf(vertical, horizontal)
                    else listOf(horizontal, vertical)
                } else emptyList()
                val triedFromHere = attempted.getOrPut(focused?.semanticsId) { HashSet() }
                val direction = (preferred + allDirections).firstOrNull { triedFromHere.add(it) } ?: return@repeat
                Log.i(TAG, "SECONDARY_DPAD direction=$direction from=$focused target=$target")
                input("keyevent $direction")
                // Wait for actual focus to settle rather than piling up events while the emulator
                // skips frames. If a direction cannot move focus, try another observed route.
                val settleUntil = SystemClock.uptimeMillis() + 2_500L
                while (SystemClock.uptimeMillis() < settleUntil) {
                    val next = inspectComposeControl(stringId)
                    if (next?.windowFocused == true && (next.control?.focused == true ||
                        (next.control != null && next.control.semanticsId == next.focused?.semanticsId))) return
                    if (next?.focused?.semanticsId != focused?.semanticsId) break
                    SystemClock.sleep(100)
                }
            }
            recordComposeState("DPAD could not reach target", inspectComposeControl(stringId))
            recordUiState("DPAD could not reach target", session)
            error("Actual secondary DPAD navigation could not focus ${context.getString(stringId)}")
        }

        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            ActivityScenario.launch<VideoPlayerActivity>(ownerIntent).use { ownerScenario ->
                lateinit var originalPlayer: VideoPlayerEngine
                lateinit var actualOwner: VideoPlayerActivity
                lateinit var ownerInput: SecondaryWindowInputProbe
                lateinit var secondaryInput: SecondaryWindowInputProbe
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
                ownerScenario.onActivity { owner ->
                    ownerInput = SecondaryWindowInputProbe.attach(owner, "owner")
                    inputProbes += ownerInput
                }
                fun openTestCompanion(): VideoCompanionSession {
                    lateinit var scoped: VideoCompanionSession
                    ownerScenario.onActivity { owner ->
                        val primaryDisplayId = requireNotNull(owner.display).displayId
                        assertNotEquals("Fixture must use a real, different display", primaryDisplayId, displayId)
                        assertNull("Production must reject a development emulator display as a handheld panel",
                            DualScreenCoordinator.snapshot(owner).secondaryDisplayId)
                        assertSame(originalPlayer, engineField.get(owner))
                        close.invoke(owner)
                        scoped = VideoCompanionSession(displayId) { command ->
                            receivedCommands += command
                            val before = scoped.state.value
                            val revision = when (command) {
                                is VideoCompanionCommand.TogglePlayback -> command.revision
                                is VideoCompanionCommand.Seek -> command.revision
                                is VideoCompanionCommand.Episode -> command.revision
                                is VideoCompanionCommand.Stream -> command.revision
                            }
                            Log.i(TAG, "REAL_COMMAND kind=${command.javaClass.simpleName} revision=$revision" +
                                " currentRevision=${before?.revision} capabilityCurrent=${VideoCompanionSessions.find(scoped.token, displayId) === scoped}" +
                                " ownerLifecycle=${owner.lifecycle.currentState} loading=${before?.loading} locked=${before?.locked}" +
                                " playingBefore=${originalPlayer.isPlaying}")
                            dispatch.invoke(owner, command)
                            Log.i(TAG, "REAL_COMMAND_DELEGATED kind=${command.javaClass.simpleName}" +
                                " playingImmediate=${originalPlayer.isPlaying} sessionPlaying=${scoped.state.value?.playing}")
                        }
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
                    instrumentation.runOnMainSync {
                        secondaryInput = SecondaryWindowInputProbe.attach(requireNotNull(actualCompanion()), "secondary")
                        inputProbes += secondaryInput
                    }
                    ownerScenario.onActivity { owner ->
                        assertTrue("Owner should remain visible", owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                        assertSame(originalPlayer, engineField.get(owner))
                    }
                    return scoped
                }
                val first = openTestCompanion()
                Log.i(TAG, "COMPANION_WINDOW_READY:$displayId")
                try {
                    await("real secondary owner snapshot ready to play", timeoutMs = 35_000L) {
                        onMain {
                            publish.invoke(actualOwner)
                            val snapshot = first.state.value
                            snapshot != null && !snapshot.loading && !snapshot.locked && !snapshot.playing &&
                                snapshot.durationMs in 119_000L..121_000L
                        }
                    }
                } catch (failure: IllegalStateException) {
                    recordUiState("owner session not ready", first)
                    throw failure
                }
                recordUiState("opened actual secondary", first)

                val second = if (verifyInput) {
                    // Touch play on the secondary display. The real owner, not a fake command sink,
                    // must resume its existing Media3 engine and publish the new playing state.
                    val playBounds = control(R.string.video_play, first).bounds
                    val touchStart = secondaryInput.touches.size
                    val ownerTouchStart = ownerInput.touches.size
                    val commandStart = receivedCommands.size
                    input("tap ${playBounds.centerX()} ${playBounds.centerY()}")
                    try {
                        await("actual Android touch DOWN and UP delivered to secondary window") {
                            val delivered = secondaryInput.touches.drop(touchStart)
                            delivered.any { it.action == MotionEvent.ACTION_DOWN } &&
                                delivered.any { it.action == MotionEvent.ACTION_UP }
                        }
                    } catch (failure: IllegalStateException) {
                        Log.e(TAG, "TOUCH_DELIVERY_FAILURE target=$playBounds secondaryNew=${secondaryInput.touches.drop(touchStart)}" +
                            " ownerNew=${ownerInput.touches.drop(ownerTouchStart)} commandsNew=${receivedCommands.size - commandStart}")
                        recordUiState("no actual secondary touch delivery", first)
                        throw failure
                    }
                    assertTrue("Actual secondary touch must land in the placed Play control",
                        secondaryInput.touches.drop(touchStart).any { it.action == MotionEvent.ACTION_UP &&
                            playBounds.contains(it.rawX.roundToInt(), it.rawY.roundToInt()) })
                    await("actual secondary touch reached the real session command sink") {
                        receivedCommands.drop(commandStart).any { it is VideoCompanionCommand.TogglePlayback }
                    }
                    await("real owner playing after secondary touch") {
                        onMain {
                            // The fixture did not install the production topology subscription;
                            // sample through the real owner publication method rather than fabricating state.
                            publish.invoke(actualOwner)
                            originalPlayer.isPlaying && first.state.value?.playing == true && originalPlayer.positionMs > 1_250L
                        }
                    }

                    control(R.string.video_pause, first)
                    focusUsingDpad(R.string.video_pause, first)
                    val keyStart = secondaryInput.keys.size
                    val pauseCommandStart = receivedCommands.size
                    input("keyevent KEYCODE_DPAD_CENTER")
                    await("actual DPAD CENTER DOWN and UP delivered to secondary window") {
                        val delivered = secondaryInput.keys.drop(keyStart).filter { it.keyCode == KeyEvent.KEYCODE_DPAD_CENTER }
                        delivered.any { it.action == KeyEvent.ACTION_DOWN } && delivered.any { it.action == KeyEvent.ACTION_UP }
                    }
                    await("actual DPAD center reached the real session command sink") {
                        receivedCommands.drop(pauseCommandStart).any { it is VideoCompanionCommand.TogglePlayback }
                    }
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
                    openTestCompanion()
                } else {
                    // Lifecycle-only scope: prepare/play the existing owner directly as a test
                    // fixture, NOT a simulated secondary click or evidence of controller input.
                    // Verify that real playback continues while both Activity windows are alive.
                    ownerScenario.onActivity { owner ->
                        assertTrue(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                        assertSame(originalPlayer, engineField.get(owner))
                        originalPlayer.play()
                    }
                    await("existing owner playing with actual secondary window", timeoutMs = 35_000L) {
                        onMain {
                            publish.invoke(actualOwner)
                            originalPlayer.isPlaying && originalPlayer.positionMs > 1_250L &&
                                first.state.value?.playing == true
                        } && activeCompanionOnSecondary()
                    }
                    await("actual secondary Activity is resumed alongside the playing owner") {
                        onMain { actualCompanion()?.lifecycle?.currentState == Lifecycle.State.RESUMED }
                    }
                    assertTrue("Lifecycle-only fixture must not manufacture companion commands", receivedCommands.isEmpty())
                    Log.i(TAG, "SECONDARY_LIFECYCLE_ONLY_OWNER_PLAYING display=$displayId")
                    first
                }
                Log.i(TAG, "READY_TO_REMOVE_DISPLAY:$displayId")
                // External, lock-owning test runner removes the test display now. Android may destroy
                // or relocate the window; the real companion lifecycle must revoke either way.
                await("external runner removed the test display", 45_000L) { displayManager.getDisplay(displayId) == null }
                await("display removal invalidated real companion capability") { onMain { second.isClosed } }
                if (!verifyInput) {
                    var initialPosition = 0L
                    instrumentation.runOnMainSync { initialPosition = originalPlayer.positionMs }
                    await("existing Media3 owner advances after secondary display removal", timeoutMs = 35_000L) {
                        onMain { originalPlayer.isPlaying && originalPlayer.positionMs > initialPosition + 250L }
                    }
                }
                ownerScenario.onActivity { owner ->
                    assertTrue(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
                    assertSame(originalPlayer, engineField.get(owner))
                    assertNull(VideoCompanionSessions.find(second.token, displayId))
                    if (!verifyInput) {
                        assertTrue("Lifecycle-only fixture must never manufacture secondary commands", receivedCommands.isEmpty())
                    }
                }
            }
        } finally {
            instrumentation.runOnMainSync { inputProbes.asReversed().forEach(SecondaryWindowInputProbe::detach) }
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            fixture.delete()
        }
    }

    private companion object {
        const val TAG = "DuoSecondaryDisplayTest"
    }
}
