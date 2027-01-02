package org.skepsun.kototoro.list.ui.compose

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Headers.Companion.headersOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.exceptions.CloudFlareProtectedException
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.UiPresentationMode
import org.skepsun.kototoro.core.ui.adaptive.LocalUiPresentationConfig
import org.skepsun.kototoro.core.ui.adaptive.UiPresentationConfig
import org.skepsun.kototoro.list.ui.model.ListModel
import org.skepsun.kototoro.list.ui.model.toErrorState
import org.skepsun.kototoro.reader.ui.ReaderLoadingErrorDialog

/** Synthetic challenge only: no requests, browser, or challenge resolution. */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class SourceErrorRemoteFocusTest {
    @get:Rule val hiltRule = HiltAndroidRule(this)

    @Test fun gridErrorPrimaryAndSecondaryAreReachable() = verify(ListMode.GRID)
    @Test fun compactListErrorPrimaryAndSecondaryAreReachable() = verify(ListMode.LIST)
    @Test fun detailedListErrorPrimaryAndSecondaryAreReachable() = verify(ListMode.DETAILED_LIST)
    @Test fun pagingRefreshErrorPrimaryAndSecondaryAreReachable() = verify(ListMode.GRID, paged = true)

    @Test fun remoteCanEnterErrorAfterTouchInput() = verify(ListMode.DETAILED_LIST, startInTouchMode = true)
    @Test fun readerChallengeDialogFocusesSolve() = verifyReaderDialog(R.string.captcha_solve)
    @Test fun readerErrorWithoutResolveActionFocusesClose() = verifyReaderDialog(0)

    private fun verifyReaderDialog(actionStringId: Int) = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val primary = AtomicInteger()
        val dismiss = AtomicInteger()
        val tv = UiPresentationConfig(UiPresentationMode.TV, UiPresentationMode.TV)
        instrumentation.runOnMainSync {
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalUiPresentationConfig provides tv) {
                        var visible by remember { mutableStateOf(true) }
                        if (visible) {
                            ReaderLoadingErrorDialog(
                                message = "Synthetic blocking reader error",
                                resolveActionStringId = actionStringId,
                                onDismiss = { dismiss.incrementAndGet(); visible = false },
                                onResolve = { primary.incrementAndGet(); visible = false },
                            )
                        }
                    }
                }
            }
        }
        val label = activity.getString(actionStringId.takeIf { it != 0 } ?: R.string.close)
        awaitAccessibilityAction(activity, label, focused = true)
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BUTTON_A)
        instrumentation.waitForIdleSync()
        if (actionStringId != 0) {
            check(primary.get() == 1 && dismiss.get() == 0) { "Gamepad A did not activate the resolve action" }
        } else {
            check(primary.get() == 0 && dismiss.get() == 1) { "Gamepad A did not activate Close" }
        }
    }

    private fun verify(mode: ListMode, paged: Boolean = false, startInTouchMode: Boolean = false) = withFixture { activity ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val error = CloudFlareProtectedException("https://example.invalid/", null, headersOf())
        val primary = AtomicInteger()
        val secondary = AtomicInteger()
        val tv = UiPresentationConfig(UiPresentationMode.TV, UiPresentationMode.TV)
        if (startInTouchMode) {
            val location = IntArray(2)
            var x = 0f
            var y = 0f
            instrumentation.runOnMainSync {
                val decor = activity.window.decorView
                decor.getLocationOnScreen(location)
                x = location[0] + decor.width / 2f
                y = location[1] + decor.height / 2f
            }
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, x, y, 0)
                try {
                    instrumentation.sendPointerSync(event)
                } finally {
                    event.recycle()
                }
            }
            await("fixture entered touch mode") { activity.window.decorView.isInTouchMode }
        }
        instrumentation.runOnMainSync {
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalUiPresentationConfig provides tv) {
                        val paging = if (paged) remember {
                            Pager(PagingConfig(pageSize = 20)) {
                                object : PagingSource<Int, ListModel>() {
                                    override fun getRefreshKey(state: PagingState<Int, ListModel>): Int? = null
                                    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, ListModel> =
                                        LoadResult.Error(error)
                                }
                            }.flow
                        }.collectAsLazyPagingItems() else null
                        KototoroContentListScreen(
                            items = if (paged) emptyList() else listOf(error.toErrorState()),
                            pagingItems = paging,
                            listMode = mode, isRefreshing = false, sharedTransitionEnabled = false,
                            onRefresh = {}, onLoadMore = {}, hasMoreItems = false, gridScale = 1f,
                            selectedItemsIds = emptySet(), onItemClick = {}, onItemLongClick = {},
                            onClearSelection = {}, onSelectionAction = {},
                            onRetry = { primary.incrementAndGet() },
                            onSecondaryAction = { secondary.incrementAndGet() },
                            tvContentFocusRequester = remember { FocusRequester() },
                        )
                    }
                }
            }
        }
        val solveLabel = activity.getString(R.string.captcha_solve)
        val browserLabel = activity.getString(R.string.open_in_browser)
        fun key(code: Int) {
            instrumentation.sendKeyDownUpSync(code)
            instrumentation.waitForIdleSync()
        }
        try {
            if (startInTouchMode) {
                awaitAccessibilityAction(activity, solveLabel, focused = false)
                key(KeyEvent.KEYCODE_DPAD_DOWN)
                await("fixture entered remote mode") { !activity.window.decorView.isInTouchMode }
            }
            // A bounded condition wait, not an injected navigation/focus action: initial Solve
            // must actually hold input focus before the first Centre is sent, including cold start.
            awaitAccessibilityAction(activity, solveLabel, focused = true)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            check(primary.get() == 1 && secondary.get() == 0) {
                "Initial focus did not activate Solve: primary=${primary.get()} secondary=${secondary.get()}"
            }
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            awaitAccessibilityAction(activity, browserLabel, focused = true)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            check(primary.get() == 1 && secondary.get() == 1) { "Down did not reach the secondary action" }
            key(KeyEvent.KEYCODE_DPAD_UP)
            awaitAccessibilityAction(activity, solveLabel, focused = true)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            check(primary.get() == 2 && secondary.get() == 1) { "Up did not return to Solve" }
            key(KeyEvent.KEYCODE_BUTTON_A)
            check(primary.get() == 3 && secondary.get() == 1) { "Gamepad A did not activate Solve" }
        } catch (failure: Throwable) {
            recordUiState(activity)
            throw failure
        }
    }

    private fun withFixture(block: (IdleProbeActivity) -> Unit) {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val command = "am start -W --windowingMode 1 -n " +
            "${context.packageName}/${IdleProbeActivity::class.java.name} --ez scene_recovery true"
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use {
            it.readBytes()
        }
        var activity: IdleProbeActivity? = null
        val deadline = SystemClock.uptimeMillis() + 5000
        while (activity == null && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync {
                activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .filterIsInstance<IdleProbeActivity>().firstOrNull()
            }
            if (activity == null) SystemClock.sleep(100)
        }
        val fixture = requireNotNull(activity)
        try {
            await("fixture owns input window") { fixture.hasWindowFocus() }
            // Opened via adb, the fixture can inherit a previous touch-mode window. Model a
            // remote opening the screen by entering keyboard mode on the empty fixture first.
            // The separate handoff test deliberately switches back to touch before mounting it.
            if (fixture.window.decorView.isInTouchMode) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
            }
            await("fixture owns remote input") { !fixture.window.decorView.isInTouchMode }
            block(fixture)
        } finally {
            instrumentation.runOnMainSync { fixture.finish() }
        }
    }

    private fun awaitAccessibilityAction(activity: IdleProbeActivity, label: String, focused: Boolean) {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val started = SystemClock.uptimeMillis()
        val deadline = started + 30_000
        while (SystemClock.uptimeMillis() < deadline) {
            val root = automation.rootInActiveWindow
            if (root != null) {
                val matching = findVisibleAction(root, label, focused)
                if (matching != null) {
                    val (action, actualLabel) = matching
                    val bounds = Rect()
                    action.getBoundsInScreen(bounds)
                    Log.i("SourceErrorRemoteFocus", "Action expected='$label' visibleLabel='$actualLabel' " +
                        "focused=${action.isFocused} bounds=$bounds readyAfterMs=${SystemClock.uptimeMillis() - started}")
                    return
                }
            }
            SystemClock.sleep(100)
        }
        recordUiState(activity)
        error("Action '$label' was not " + if (focused) "visible and focused" else "visible")
    }

    private fun findVisibleAction(
        root: AccessibilityNodeInfo,
        label: String,
        focused: Boolean,
    ): Pair<AccessibilityNodeInfo, String>? {
        // Compose's virtual accessibility tree can omit TextView children from text lookup
        // and parent queries. Use the same direct child traversal as the diagnostic tree;
        // carry the nearest clickable ancestor on the traversal path.
        var remaining = 200
        fun visit(
            node: AccessibilityNodeInfo?,
            previousAction: AccessibilityNodeInfo?,
            depth: Int,
        ): Pair<AccessibilityNodeInfo, String>? {
            if (node == null || remaining-- <= 0 || depth > 25) return null
            val action = if (node.isClickable) node else previousAction
            val actualLabel = node.text?.toString()?.takeIf { it == label }
                ?: node.contentDescription?.toString()?.takeIf { it == label }
            if (actualLabel != null && node.isVisibleToUser && action?.isVisibleToUser == true &&
                (!focused || (action.isFocusable && action.isFocused))
            ) {
                val labelBounds = Rect().also(node::getBoundsInScreen)
                val actionBounds = Rect().also(action::getBoundsInScreen)
                if (actionBounds.contains(labelBounds)) return action to actualLabel
            }
            for (index in 0 until node.childCount) {
                visit(node.getChild(index), action, depth + 1)?.let { return it }
            }
            return null
        }
        return visit(root, null, 0)
    }

    /** Evidence on synthetic error fixtures only; does not issue any accessibility actions. */
    private fun recordUiState(activity: IdleProbeActivity) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val tag = "SourceErrorRemoteFocus"
        runCatching {
            instrumentation.runOnMainSync {
                val focused = activity.currentFocus
                Log.e(tag, "WindowFocus=${activity.hasWindowFocus()} touchMode=${activity.window.decorView.isInTouchMode} " +
                    "viewFocus=${focused?.javaClass?.name} rootFocus=${activity.window.decorView.hasFocus()}")
            }
        }
        runCatching {
            val root = automation.rootInActiveWindow
            val focusedNode = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            Log.e(tag, "Accessibility input focus=${focusedNode?.text} class=${focusedNode?.className}")
            var remaining = 100
            fun dump(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null || remaining-- <= 0 || depth > 12) return
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                Log.e(tag, "${"  ".repeat(depth)}${node.className} text=${node.text} bounds=$bounds " +
                    "visible=${node.isVisibleToUser} focusable=${node.isFocusable} focused=${node.isFocused} " +
                    "clickable=${node.isClickable}")
                for (i in 0 until node.childCount) dump(node.getChild(i), depth + 1)
            }
            dump(root, 0)
        }
        runCatching {
            val screenshot = automation.takeScreenshot() ?: return@runCatching
            val path = File(instrumentation.targetContext.cacheDir, "source-error-focus-${SystemClock.uptimeMillis()}.png")
            path.outputStream().use { screenshot.compress(Bitmap.CompressFormat.PNG, 100, it) }
            screenshot.recycle()
            Log.e(tag, "Synthetic error screenshot: ${path.absolutePath}")
        }
    }

    private fun await(message: String, predicate: () -> Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = SystemClock.uptimeMillis() + 5000
        var done = false
        while (!done && SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync { done = predicate() }
            if (!done) SystemClock.sleep(50)
        }
        check(done) { message }
    }
}
