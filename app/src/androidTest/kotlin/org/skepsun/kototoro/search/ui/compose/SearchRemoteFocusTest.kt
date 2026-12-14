package org.skepsun.kototoro.search.ui.compose

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.concurrent.atomic.AtomicReference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.core.prefs.UiPresentationMode
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.UiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.tvDownFocusLink
import org.skepsun.kototoro.parsers.model.ContentTag
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.list.ui.compose.KototoroContentListScreen
import org.skepsun.kototoro.list.ui.model.ContentGridModel

/** Real D-pad events against the production tag strip and preview, with synthetic works. */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class SearchRemoteFocusTest {
    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun tagAndPreviewReturnToOriginatingCard() = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val focused = AtomicReference("")
        val actions = AtomicReference("")
        val tv = UiPresentationConfig(UiPresentationMode.TV, UiPresentationMode.TV)
        val works = (1L..6L).map { id ->
            ContentGridModel(
                manga = Content(
                    id = id, title = "Work $id", altTitles = emptySet(), url = "/$id", publicUrl = "",
                    rating = -1f, contentRating = null, coverUrl = null, tags = emptySet(),
                    state = null, authors = emptySet(), source = UnknownContentSource,
                ),
                override = null, counter = 0, progress = null, isFavorite = false, isSaved = false,
            )
        }
        instrumentation.runOnMainSync {
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalUiPresentationConfig provides tv) {
                        val card = remember { FocusRequester() }
                        val group = remember { FocusRequester() }
                        var preview by remember { mutableStateOf<Content?>(null) }
                        Box(Modifier.fillMaxSize()) {
                            KototoroContentListScreen(
                                items = works,
                                listMode = ListMode.GRID,
                                isRefreshing = false,
                                sharedTransitionEnabled = false,
                                onRefresh = {}, onLoadMore = {}, hasMoreItems = false, gridScale = 1f,
                                selectedItemsIds = emptySet(),
                                onItemClick = { preview = it.manga; actions.set("opened:${it.id}") },
                                onItemLongClick = {}, onClearSelection = {}, onSelectionAction = {},
                                contentPadding = PaddingValues(top = 84.dp),
                                tvContentFocusRequester = card,
                                modifier = Modifier.onFocusChanged {
                                    if (it.hasFocus) focused.set("grid")
                                }.focusRequester(group).focusGroup(),
                            )
                            SourceTagsPinnedRow(
                                tags = listOf(ContentTag("Tag", "tag", UnknownContentSource)),
                                selectedTags = emptySet(),
                                activeQuery = null,
                                onClearActiveQuery = {},
                                onToggleTag = { _, _ -> actions.set("tag") },
                                modifier = Modifier.tvDownFocusLink(card).tvDownFocusLink(group),
                            )
                            SearchPreviewHost(
                                visible = preview != null,
                                onDismiss = { preview = null; actions.set("closed") },
                                modifier = Modifier.align(Alignment.TopEnd).width(340.dp).fillMaxHeight(),
                            ) {
                                SearchPreviewCard(
                                    content = requireNotNull(preview),
                                    isLoading = false, hasLoadError = false,
                                    onClose = { preview = null; actions.set("closed") }, onRetry = {},
                                    onRead = { actions.set("preview") }, onOpenDetails = { actions.set("preview") },
                                    onAddToFavorites = { actions.set("preview") }, onOpenChapter = {},
                                    modifier = Modifier.fillMaxSize().onFocusChanged {
                                        if (it.hasFocus) focused.set("preview")
                                    }.focusGroup(),
                                )
                            }
                        }
                    }
                }
            }
        }
        fun await(value: AtomicReference<String>, expected: String) {
            val deadline = SystemClock.uptimeMillis() + 5000
            while (value.get() != expected && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
            check(value.get() == expected) { "Expected $expected, got ${value.get()}" }
        }
        fun key(code: Int) {
            instrumentation.sendKeyDownUpSync(code)
            instrumentation.waitForIdleSync()
        }
        await(focused, "grid")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        key(KeyEvent.KEYCODE_DPAD_UP)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await(actions, "tag")
        focused.set("")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        await(focused, "grid")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await(actions, "opened:2")
        await(focused, "preview")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await(actions, "preview")
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_BACK)
        await(actions, "closed")
        // onDismissRequest runs before the window manager has returned input to the grid.
        // Process-idle alone is not a window-focus barrier.
        val deadline = SystemClock.uptimeMillis() + 5_000
        var windowFocused = false
        while (!windowFocused && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync { windowFocused = activity.hasWindowFocus() }
            if (!windowFocused) SystemClock.sleep(50)
        }
        check(windowFocused) { "The preview did not release its input window" }
        instrumentation.waitForIdleSync()
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        await(actions, "opened:2")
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
        val fixture = requireNotNull(activity) { "TV search fixture did not resume" }
        try {
            block(fixture)
        } finally {
            instrumentation.runOnMainSync { fixture.finish() }
        }
    }
}
