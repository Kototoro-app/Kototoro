package org.skepsun.kototoro.list.ui.compose

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.prefs.InterfaceStyle
import org.skepsun.kototoro.core.ui.compose.LocalLiquidGlassBackdrop
import org.skepsun.kototoro.core.ui.glass.GlassComponentRole
import org.skepsun.kototoro.core.ui.glass.GlassDefaults
import org.skepsun.kototoro.core.ui.glass.GlassPrefs
import org.skepsun.kototoro.core.ui.glass.LocalGlassPrefs
import org.skepsun.kototoro.core.ui.glass.SharedLiquidGlassSurface
import org.skepsun.kototoro.core.ui.glass.emptyGlassTuningState
import org.skepsun.kototoro.core.ui.theme.KototoroTheme
import org.skepsun.kototoro.core.ui.theme.LocalInterfaceStyle
import org.skepsun.kototoro.list.ui.model.ContentGridModel
import org.skepsun.kototoro.parsers.model.Content
import org.skepsun.kototoro.parsers.model.ContentSource
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.main.ui.compose.ContentSelectionTopBarOverrideState
import org.skepsun.kototoro.main.ui.compose.GlassSelectionChrome
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class GlassSelectionChromeTest {
    @Test
    fun liveLensFollowsSelectionPillFromRoundToPinchedAndBack() {
        class Frame(val width: Int, val pinched: Boolean = false) {
            val drawn = CountDownLatch(1)
        }

        // Stretch after the first draw so the lens is observing a measured round outline before the pinch.
        val frames = listOf(Frame(90), Frame(180), Frame(180, pinched = true), Frame(180))
        var current by mutableStateOf(frames.first())
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java)
            .putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val backdrop = rememberLayerBackdrop()
                    Box(Modifier.fillMaxSize().layerBackdrop(backdrop))
                    val frame = current
                    SharedLiquidGlassSurface(
                        backdrop = backdrop,
                        tuning = remember { emptyGlassTuningState() },
                        style = GlassDefaults.topBarChromeStyle(),
                        componentRole = GlassComponentRole.PillControl,
                        shape = if (frame.pinched) {
                            PinchedCapsule(selectionPillFrame(.5f, merging = false), mirrored = false)
                        } else CircleShape,
                        lensEnabled = !frame.pinched,
                        pressFeedbackEnabled = false,
                        modifier = Modifier.size(frame.width.dp, 48.dp).drawWithContent {
                            drawContent()
                            frame.drawn.countDown()
                        },
                    ) { }
                }
            }
            frames.forEachIndexed { index, frame ->
                instrumentation.runOnMainSync { current = frame }
                assertTrue("Pill frame $index was not drawn", frame.drawn.await(5, TimeUnit.SECONDS))
            }
        }
    }

    @Test
    fun catalogueKeepsReviewAccessibleAndNewCardsStartSelected() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, IdleProbeActivity::class.java)
            .putExtra("scene_recovery", true)
        var selecting by mutableStateOf(true)
        val shell = SelectionOverlayState()
        var firstScale: Float? = null
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalSelectionOverlay provides shell) {
                        if (shell.nestedSelections == 0) {
                            Box(Modifier.size(32.dp).semantics { contentDescription = "Space handle" })
                        }
                        Box(Modifier.fillMaxSize().behindSelectionReview()) {
                            val child = rememberCatalogueOverlay(selecting)
                            CompositionLocalProvider(LocalSelectionOverlay provides child) {
                                if (selecting) {
                                    DisposableEffect(child) {
                                        child.reviewing = true
                                        onDispose { child.reviewing = false }
                                    }
                                    Box(Modifier.size(100.dp)
                                        .rangeSelectionCover(RangeSelectionCover(true, false), true, RectangleShape)
                                        .onGloballyPositioned {
                                            if (firstScale == null) firstScale = it.boundsInRoot().width / it.size.width
                                        }
                                        .semantics { contentDescription = "Catalogue review" })
                                }
                            }
                        }
                    }
                }
            }
            node("Catalogue review")
            instrumentation.waitForIdleSync()
            assertAbsent("Space handle")
            instrumentation.runOnMainSync {
                assertTrue(!shell.reviewing && shell.nestedSelections == 1)
                assertTrue("Initial cover scale was $firstScale", firstScale!! in 0.935f..0.945f)
                selecting = false
            }
            node("Space handle")
            instrumentation.runOnMainSync { assertTrue(shell.nestedSelections == 0) }
        }
    }

    @Test
    fun narrowRtlWithLargeTextExposesCountAndDisablesEmptyActions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        val order = ContentSelectionOrder(listOf(1L, 2L, 3L))
        var ids by mutableStateOf(emptySet<Long>())
        var closed = false
        var sourceActions by mutableStateOf(false)
        var reduced by mutableStateOf(true)
        var lastAction: SelectionAction? = null
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    KototoroTheme(darkTheme = false, dynamicColor = false) {
                        CompositionLocalProvider(
                            LocalLayoutDirection provides LayoutDirection.Rtl,
                            LocalDensity provides Density(LocalDensity.current.density, fontScale = 1.5f),
                            LocalInterfaceStyle provides InterfaceStyle.IOS,
                            LocalGlassPrefs provides GlassPrefs(true, reduced, 65),
                        ) {
                            val state = ContentSelectionTopBarOverrideState(
                                glass = GlassSelectionChrome(ids, order, emptyMap()),
                                selectedCount = ids.size,
                                isAllNonLocal = true,
                                isSingleSelection = false,
                                includeContextualActions = !sourceActions,
                                supportedActions = buildSet {
                                    add(SelectionAction.SELECT_ALL)
                                    if (!sourceActions) add(SelectionAction.PIN)
                                    add(SelectionAction.FAVOURITE)
                                    add(SelectionAction.SAVE)
                                    add(SelectionAction.SHARE)
                                },
                                onDeselectAll = { ids = emptySet() },
                                onClearSelection = { closed = true },
                                onActionClick = {
                                    lastAction = it
                                    if (it == SelectionAction.SELECT_ALL) ids = order.ids.toSet()
                                },
                            )
                            StandaloneSelectionHost {
                                val backdrop = rememberLayerBackdrop()
                                Box(Modifier.fillMaxSize().layerBackdrop(backdrop))
                                CompositionLocalProvider(LocalLiquidGlassBackdrop provides backdrop) {
                                    Box(Modifier.align(AbsoluteAlignment.CenterLeft).width(300.dp).fillMaxHeight()) {
                                        GlassSelectionHeader(state, Modifier.align(Alignment.TopCenter))
                                        GlassSelectionToolbar(state)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            fun count(n: Int) = context.resources.getQuantityString(R.plurals.selection_count, n, n)
            fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
            val selectLabel = context.getString(R.string.select_all)
            val clearLabel = context.getString(R.string.selection_clear_all)
            val pin = context.getString(R.string.pin)
            node(count(0))
            node(pin, enabled = false)
            val select = node(selectLabel, clickable = true)
            val selectSlot = bounds(select)
            assertAbsent(clearLabel)
            assertTrue(select.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            node(count(3))
            assertAbsent(selectLabel)
            assertTrue(bounds(node(clearLabel, clickable = true)) == selectSlot)
            node(pin, enabled = true)
            node(context.getString(R.string.selection_favourite), enabled = true)
            node(context.getString(R.string.more), enabled = true)
            // A source can have exactly three actions, even with every loaded title selected.
            instrumentation.runOnMainSync { sourceActions = true }
            node(context.getString(R.string.download), enabled = true)
            val more = node(context.getString(R.string.more), clickable = true)
            val anchor = bounds(more)
            assertTrue(more.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val share = node(context.getString(R.string.share), clickable = true)
            val menu = bounds(share)
            assertTrue("RTL menu aligns with More", menu.left < anchor.right && menu.right > anchor.left)
            assertTrue("RTL menu above dock", menu.bottom <= anchor.top)
            assertAbsent(context.getString(R.string.migrate))
            assertTrue(share.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.runOnMainSync {
                assertTrue(lastAction == SelectionAction.SHARE)
                sourceActions = false
                ids = setOf(2L)
            }
            node(count(1))
            assertTrue(node(context.getString(R.string.more), clickable = true)
                .performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val partialShare = node(context.getString(R.string.share), clickable = true)
            // The header exposes a content description. Only an overflow row would expose this text.
            assertTrue(instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText(selectLabel)
                .none { it.isVisibleToUser && it.text?.toString() == selectLabel })
            assertTrue(partialShare.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val partialSelect = node(selectLabel, clickable = true)
            val clearSlot = bounds(node(clearLabel, clickable = true))
            assertTrue(selectSlot.right < clearSlot.left)
            assertTrue(bounds(partialSelect) == selectSlot)
            assertTrue(partialSelect.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            node(count(3))
            assertAbsent(selectLabel)
            instrumentation.runOnMainSync { ids = setOf(1L, 3L) }
            node(count(2))
            val clear = node(clearLabel, clickable = true)
            assertTrue(bounds(clear) == clearSlot)
            assertTrue(bounds(node(selectLabel, clickable = true)) == selectSlot)
            assertTrue(clear.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            node(count(0))
            assertAbsent(clearLabel)
            assertTrue(bounds(node(selectLabel, clickable = true)) == selectSlot)
            node(pin, enabled = false)
            assertTrue(!closed)
            // Run a real split and merge as well as the reduced-effects transitions above.
            instrumentation.runOnMainSync {
                reduced = false
                ids = setOf(1L)
            }
            node(clearLabel, clickable = true)
            val deadline = SystemClock.uptimeMillis() + 5_000
            while (bounds(node(clearLabel, clickable = true)) != clearSlot && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(16)
            }
            val animatedClear = node(clearLabel, clickable = true)
            assertTrue(bounds(animatedClear) == clearSlot)
            assertTrue(animatedClear.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            node(count(0))
            assertTrue(bounds(node(selectLabel, clickable = true)) == selectSlot)
            val close = node(context.getString(R.string.close), clickable = true)
            assertTrue(close.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.runOnMainSync { assertTrue(closed) }
        }
    }

    @Test
    fun reviewIncludesOlderCoversAndDispatchesOnlyTheRemainingSelection() {
        verifyReview(rail = null)
    }

    @Test
    fun rightRailKeepsCloseAfterSelectAndOpensTheFullReviewInRtl() {
        verifyReview(rail = SelectionRail(onLeft = false, width = 88.dp))
    }

    @Test
    fun shortLeftRailRetainsAllThreeActionSlotsBelowTheHeader() {
        verifyReview(rail = SelectionRail(onLeft = true), short = true)
    }

    @Test
    fun tinyWindowFallsBackToHorizontalActions() {
        verifyReview(rail = SelectionRail(onLeft = false), tiny = true)
    }

    private fun verifyReview(rail: SelectionRail?, short: Boolean = false, tiny: Boolean = false) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        val source = object : ContentSource {
            override val name = "test"
            override val locale = "en"
            override val contentType = ContentType.MANGA
        }
        val cards = (1L..5L).associateWith { id ->
            val book = Content(id, "Book $id", emptySet(), "", "", 0f, null, null, emptySet(), null,
                emptySet(), source = source)
            ContentGridModel(book, null, counter = 0, progress = null, isFavorite = false, isSaved = false)
        }
        val order = ContentSelectionOrder(cards.keys)
        var ids by mutableStateOf(cards.keys.toSet())
        var dispatched: Set<Long>? = null
        var backgroundFocused = false
        var closed = false
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    KototoroTheme(darkTheme = false, dynamicColor = false) {
                        CompositionLocalProvider(
                            LocalInterfaceStyle provides InterfaceStyle.IOS,
                            LocalGlassPrefs provides GlassPrefs(rail != null, true, 65),
                            LocalLayoutDirection provides LayoutDirection.Rtl,
                            LocalSelectionRail provides rail,
                        ) {
                            val state = ContentSelectionTopBarOverrideState(
                                glass = GlassSelectionChrome(ids, order, cards),
                                selectedCount = ids.size,
                                isAllNonLocal = true,
                                isSingleSelection = ids.size == 1,
                                supportedActions = setOf(SelectionAction.PIN, SelectionAction.FAVOURITE,
                                    SelectionAction.SAVE, SelectionAction.SHARE),
                                onDeselect = { ids = ids - it },
                                onClearSelection = { closed = true },
                                onActionClick = { if (it == SelectionAction.PIN) dispatched = ids },
                            )
                            val window = if (short || tiny) {
                                Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top).height(if (tiny) 152.dp else 320.dp)
                                    .consumeWindowInsets(WindowInsets.safeDrawing)
                            } else Modifier.fillMaxSize()
                            StandaloneSelectionHost {
                                Box(window) {
                                    Box(Modifier.size(40.dp).behindSelectionReview()) {
                                        Box(Modifier.fillMaxSize()
                                            .onFocusChanged { if (it.isFocused) backgroundFocused = true }
                                            .focusable().semantics { contentDescription = "Background library" })
                                    }
                                    GlassSelectionHeader(state, Modifier.align(Alignment.TopCenter))
                                    GlassSelectionToolbar(state)
                                }
                            }
                        }
                    }
                }
            }
            fun click(label: String) {
                assertTrue(node(label, clickable = true).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            val review = context.getString(R.string.selection_review_description)
            fun bounds(label: String) = Rect().also { node(label, clickable = true).getBoundsInScreen(it) }
            val minTarget = with(Density(context)) { 48.dp.roundToPx() }
            if (rail == null) {
                assertTrue(bounds(context.getString(R.string.close)).width() == minTarget)
            } else {
                val stack = bounds(review)
                val pin = bounds(context.getString(R.string.pin))
                val favourite = bounds(context.getString(R.string.selection_favourite))
                val more = bounds(context.getString(R.string.more))
                if (tiny) {
                    assertTrue(stack.centerY() == pin.centerY() && pin.centerY() == more.centerY())
                    assertTrue(more.height() >= minTarget)
                    return@use
                }
                assertTrue(stack.bottom < pin.top && pin.bottom <= favourite.top && favourite.bottom <= more.top)
                assertTrue(stack.centerX() == pin.centerX() && pin.centerX() == more.centerX())
                val close = bounds(context.getString(R.string.close))
                assertTrue(close.bottom < stack.top)
                assertTrue(close.width() == stack.width() && close.height() == stack.width())
                if (rail.onLeft) assertTrue(stack.right < close.left)
                else assertTrue(kotlin.math.abs(close.centerX() - stack.centerX()) <= 1)
                if (short) {
                    assertTrue(pin.height() >= minTarget && more.height() >= minTarget)
                    click(review)
                    click(context.getString(R.string.collapse))
                    node(review, clickable = true)
                    return@use
                }
            }
            node("Background library")
            click(review)
            node(context.getString(R.string.collapse))
            instrumentation.waitForIdleSync()
            assertAbsent(context.getString(R.string.close))
            assertAbsent("Background library")
            if (rail == null) {
                instrumentation.runOnMainSync { backgroundFocused = false }
                repeat(14) { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB) }
                instrumentation.runOnMainSync { assertTrue(!backgroundFocused) }
            }
            click(context.getString(R.string.selection_deselect, "Book 5"))
            click(context.getString(R.string.collapse))
            node(review, clickable = true)
            node("Background library")
            instrumentation.runOnMainSync { assertTrue(ids == setOf(1L, 2L, 3L, 4L)) }
            if (rail != null) {
                val close = bounds(context.getString(R.string.close))
                val select = bounds(context.getString(R.string.select_all))
                assertTrue(bounds(context.getString(R.string.selection_clear_all)).right < select.left)
                assertTrue(select.right < close.left && close.bottom < bounds(review).top)
            }
            click(review)
            node(context.getString(R.string.collapse))
            click(context.getString(R.string.pin))
            node(review, clickable = true)
            instrumentation.runOnMainSync {
                assertTrue(dispatched == ids)
                assertTrue(!closed)
                ids = setOf(2L)
            }
            click(review)
            click(context.getString(R.string.selection_deselect, "Book 2"))
            node(context.getString(R.string.select_all), clickable = true)
            instrumentation.runOnMainSync { assertTrue(ids.isEmpty() && !closed) }
        }
    }

    private fun assertAbsent(label: String) {
        assertTrue("Unexpected control: $label", findNode(label) == null)
    }

    private fun findNode(label: String, enabled: Boolean? = null, clickable: Boolean = false): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            // Compose exposes a button's Text and its clickable parent separately.
            if (node.isVisibleToUser && (node.contentDescription?.toString() == label || node.text?.toString() == label)) {
                val control = if (clickable) generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
                    else node
                if (control != null && (enabled == null || control.isEnabled == enabled)) return control
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { child -> find(child)?.let { return it } }
            }
            return null
        }
        return InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow?.let(::find)
    }

    private fun node(label: String, enabled: Boolean? = null, clickable: Boolean = false): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            findNode(label, enabled, clickable)?.let { return it }
            SystemClock.sleep(50)
        }
        error("Unavailable selection control $label (enabled=$enabled, clickable=$clickable)")
    }
}
