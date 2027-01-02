package org.skepsun.kototoro.video.ui.companion

import android.content.Intent
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.network.ContentHttpClient
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The virtual/default display is used strictly as a test fixture, not accepted as a
 * production handheld panel. Exercise the real non-exported Activity and accessible UI.
 */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class VideoCompanionActivityTest {
    @get:Rule val hiltRule = HiltAndroidRule(this)

    // The production app prewarms the network singleton before the themed UI is composed.
    // HiltAndroidTest uses a different Application, so initialize the real dependency on
    // the instrumentation thread (as VideoPlayerTimelineScrubIntegrationTest does).
    @Inject
    @ContentHttpClient
    lateinit var contentClient: OkHttpClient

    @Test
    fun realControlSurfaceRoutesOnlyToCurrentSessionAndRevocationFinishesActivity() {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val commands = CopyOnWriteArrayList<VideoCompanionCommand>()
        val session = VideoCompanionSession(Display.DEFAULT_DISPLAY) { commands.add(it) }
        val snapshot = VideoCompanionSnapshot(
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
        instrumentation.runOnMainSync {
            VideoCompanionSessions.install(session)
            session.publish(snapshot)
        }
        fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && (node.text?.toString() == label || node.contentDescription?.toString() == label)) {
                return node
            }
            for (index in 0 until node.childCount) find(node.getChild(index), label)?.let { return it }
            return null
        }
        fun click(label: String) {
            val deadline = SystemClock.uptimeMillis() + 8_000L
            while (SystemClock.uptimeMillis() < deadline) {
                var node = find(instrumentation.uiAutomation.rootInActiveWindow, label)
                while (node != null && !node.isClickable) node = node.parent
                if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
                    instrumentation.waitForIdleSync()
                    return
                }
                SystemClock.sleep(80)
            }
            error("No accessible control for $label")
        }
        try {
            val intent = Intent(context, VideoCompanionActivity::class.java)
                .putExtra(VideoCompanionActivity.EXTRA_TOKEN, session.token)
            ActivityScenario.launch<VideoCompanionActivity>(intent).use { scenario ->
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
                click(context.getString(R.string.video_play))
                click("Two")
                click(context.getString(R.string.video_quality))
                click("Local B")
                assertEquals(
                    listOf(VideoCompanionCommand.TogglePlayback(1), VideoCompanionCommand.Episode(1, 20),
                        VideoCompanionCommand.Stream(1, 1)),
                    commands.toList(),
                )
                instrumentation.runOnMainSync { VideoCompanionSessions.release(session) }
                val deadline = SystemClock.uptimeMillis() + 8_000L
                while (scenario.state != Lifecycle.State.DESTROYED && SystemClock.uptimeMillis() < deadline) {
                    SystemClock.sleep(80)
                }
                assertEquals(Lifecycle.State.DESTROYED, scenario.state)
            }
        } finally {
            instrumentation.runOnMainSync { VideoCompanionSessions.release(session) }
        }
    }
}
