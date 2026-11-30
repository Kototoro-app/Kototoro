package org.skepsun.kototoro.search.ui.compose

import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.model.UnknownContentSource
import org.skepsun.kototoro.filter.data.PersistableFilter
import org.skepsun.kototoro.filter.ui.model.FilterProperty
import org.skepsun.kototoro.parsers.model.ContentListFilter

/** Exercises the production Android SearchFilterPanel saved-filter chips and accessibility state. */
@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class SearchFilterPanelUiTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Test
    fun savedFiltersRemainReachableAndSelectedAtDefaultFontScale() = verifySavedFilters(fontScale = 1.0f)

    @Test
    fun savedFiltersRemainReachableAndSelectedAtLargeFontScale() = verifySavedFilters(fontScale = 1.6f)

    @Test
    fun savedFiltersRemainReachableAndSelectedAtMaxFontScale() = verifySavedFilters(fontScale = 2.0f)

    private fun verifySavedFilters(fontScale: Float) {
        hiltRule.inject()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val shortPreset = PersistableFilter(
            name = "Short",
            source = UnknownContentSource,
            filter = ContentListFilter.EMPTY,
        )
        val longPreset = PersistableFilter(
            name = "W".repeat(PersistableFilter.MAX_TITLE_LENGTH),
            source = UnknownContentSource,
            filter = ContentListFilter.EMPTY,
        )
        val presets = listOf(shortPreset, longPreset)
        val toggledPresetIds = CopyOnWriteArrayList<Int>()
        val autoApplyEvents = CopyOnWriteArrayList<Pair<Int, Boolean>>()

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
        val fixture = requireNotNull(activity) { "SearchFilterPanel fixture did not resume" }
        var effectiveDensity = 1f
        try {
            instrumentation.runOnMainSync {
                val metrics = fixture.resources.displayMetrics
                effectiveDensity = minOf(metrics.density, metrics.widthPixels.toFloat() / 320f)
                fixture.setContent {
                    MaterialTheme {
                        CompositionLocalProvider(LocalDensity provides Density(effectiveDensity, fontScale)) {
                            var currentPresets by remember { mutableStateOf(presets) }
                            var selected by remember { mutableStateOf(emptySet<PersistableFilter>()) }
                            Box(Modifier.fillMaxSize()) {
                                SearchFilterPanel(
                                    sourceName = "Test",
                                    sortOrders = emptyList(),
                                    selectedSortOrder = null,
                                    tagGroups = emptyList(),
                                    excludedTagGroups = emptyList(),
                                    contentTypes = emptyList(),
                                    selectedContentTypes = emptySet(),
                                    states = emptyList(),
                                    selectedStates = emptySet(),
                                    locales = emptyList(),
                                    selectedLocale = null,
                                    authors = emptyList(),
                                    selectedAuthor = null,
                                    blacklistedTagCount = 0,
                                    onOpenGlobalTagBlacklist = {},
                                    onRefreshFilters = {},
                                    onSortOrderChange = {},
                                    onToggleTag = { _, _, _ -> },
                                    onToggleContentType = { _, _ -> },
                                    onToggleState = { _, _ -> },
                                    onLocaleChange = {},
                                    onAuthorChange = {},
                                    onReset = {},
                                    isTextInputTag = { false },
                                    textInputValue = { null },
                                    textInputLabel = { "" },
                                    onSetTextInputValue = { _, _ -> },
                                    modifier = Modifier.width(300.dp),
                                    fillAvailableHeight = false,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                                    savedFilters = FilterProperty(currentPresets, selected),
                                    isSaveEnabled = false,
                                    onToggleSavedFilter = { preset ->
                                        toggledPresetIds.add(preset.id)
                                        selected = if (preset in selected) selected - preset else selected + preset
                                    },
                                    onSetSavedFilterAutoEnabled = { filterId, enabled ->
                                        autoApplyEvents.add(filterId to enabled)
                                        currentPresets = currentPresets.map { item ->
                                            if (item.id == filterId) item.copy(autoEnabled = enabled) else item
                                        }
                                        selected = selected.map { item ->
                                            if (item.id == filterId) item.copy(autoEnabled = enabled) else item
                                        }.toSet()
                                    },
                                    onClose = {},
                                )
                            }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()

            val moreLabel = context.getString(R.string.more)
            val enableAutoApplyLabel = context.getString(R.string.enable_auto_apply)
            val renameLabel = context.getString(R.string.rename)
            val deleteLabel = context.getString(R.string.delete)
            val allPresetNames = presets.mapTo(mutableSetOf()) { it.name }

            for (preset in presets) {
                val otherNames = allPresetNames - preset.name
                val expectedToggleCountBefore = toggledPresetIds.size
                val toggleBefore = waitForActionableToggle(preset.name, otherNames)
                assertTrue("Preset ${preset.name} toggle must be checkable", toggleBefore.isCheckable)
                assertTrue("Preset ${preset.name} toggle must be clickable", toggleBefore.isClickable)
                assertFalse("Preset ${preset.name} should start unchecked", toggleBefore.isChecked)

                assertTrue(
                    "Preset ${preset.name} failed accessibility click at fontScale=$fontScale",
                    toggleBefore.performAction(AccessibilityNodeInfo.ACTION_CLICK),
                )
                instrumentation.waitForIdleSync()
                assertEquals(expectedToggleCountBefore + 1, toggledPresetIds.size)
                assertEquals(preset.id, toggledPresetIds.last())

                val toggleAfter = waitForActionableToggle(preset.name, otherNames, expectedChecked = true)
                assertTrue(
                    "Preset ${preset.name} must expose checked accessibility state at fontScale=$fontScale",
                    toggleAfter.isChecked,
                )

                val overflowDescription = "${preset.name}, $moreLabel"
                val (overflowNode, overflowIconBounds) = waitForActionableOverflow(overflowDescription)
                val overflowBounds = Rect().also { overflowNode.getBoundsInScreen(it) }
                val overflowWidthDp = overflowBounds.width() / effectiveDensity
                val overflowHeightDp = overflowBounds.height() / effectiveDensity
                assertTrue(
                    "Overflow for ${preset.name} shrunk below 26dp at fontScale=$fontScale: " +
                        "${overflowWidthDp}dp x ${overflowHeightDp}dp ($overflowBounds)",
                    overflowWidthDp >= 25.5f && overflowHeightDp >= 25.5f,
                )
                assertTrue(
                    "Overflow icon for ${preset.name} clipped past 300dp panel width at fontScale=$fontScale: $overflowIconBounds",
                    overflowIconBounds.width() > 0 &&
                        overflowIconBounds.height() > 0 &&
                        overflowIconBounds.right <= Math.ceil(300.0 * effectiveDensity + 2.0),
                )

                assertTrue(
                    "Overflow for ${preset.name} failed click at fontScale=$fontScale",
                    overflowNode.performAction(AccessibilityNodeInfo.ACTION_CLICK),
                )
                instrumentation.waitForIdleSync()
                assertEquals(
                    "Tapping overflow must not toggle preset ${preset.name}",
                    expectedToggleCountBefore + 1,
                    toggledPresetIds.size,
                )
                val toggleAfterMenuOpen = waitForActionableToggle(preset.name, otherNames)
                assertTrue(
                    "Opening overflow must preserve checked state for ${preset.name}",
                    toggleAfterMenuOpen.isChecked,
                )

                val autoApplyNode = waitForClickableNode(enableAutoApplyLabel)
                assertNotNull(waitForClickableNode(renameLabel))
                assertNotNull(waitForClickableNode(deleteLabel))

                val expectedAutoEventsBefore = autoApplyEvents.size
                assertTrue(
                    "Enable auto-apply failed click for ${preset.name}",
                    autoApplyNode.performAction(AccessibilityNodeInfo.ACTION_CLICK),
                )
                instrumentation.waitForIdleSync()
                assertEquals(expectedAutoEventsBefore + 1, autoApplyEvents.size)
                assertEquals(
                    "Menu action acted on wrong preset for ${preset.name}",
                    preset.id to true,
                    autoApplyEvents.last(),
                )
                val toggleAfterMenuAction = waitForActionableToggle(preset.name, otherNames, expectedChecked = true)
                assertTrue(
                    "Auto-apply menu action must preserve checked state for ${preset.name}",
                    toggleAfterMenuAction.isChecked,
                )
            }
        } finally {
            instrumentation.runOnMainSync { fixture.finish() }
        }
    }

    private fun waitForActionableToggle(
        presetName: String,
        otherPresetNames: Set<String>,
        expectedChecked: Boolean? = null,
    ): AccessibilityNodeInfo = waitForResolvedNode("toggle:$presetName(checked=$expectedChecked)") { root ->
        val labelNode = findNode(root, presetName, description = false) ?: return@waitForResolvedNode null
        var current: AccessibilityNodeInfo? = labelNode
        while (current != null) {
            if (current.isClickable && current.isCheckable) {
                val containsOther = otherPresetNames.any { findNode(current, it, description = false) != null }
                check(!containsOther) { "Toggle node for $presetName also encloses another preset" }
                if (expectedChecked != null && current.isChecked != expectedChecked) {
                    return@waitForResolvedNode null
                }
                return@waitForResolvedNode current
            }
            current = current.parent
        }
        null
    }

    private fun waitForActionableOverflow(overflowDescription: String): Pair<AccessibilityNodeInfo, Rect> =
        waitForResolvedValue("overflow:$overflowDescription") { root ->
            val iconNode = findNode(root, overflowDescription, description = true) ?: return@waitForResolvedValue null
            val iconBounds = Rect().also { iconNode.getBoundsInScreen(it) }
            var current: AccessibilityNodeInfo? = iconNode
            while (current != null) {
                if (current.isClickable && !current.isCheckable) {
                    return@waitForResolvedValue current to iconBounds
                }
                current = current.parent
            }
            null
        }

    private fun waitForClickableNode(label: String): AccessibilityNodeInfo =
        waitForResolvedValue("clickable:$label") { root ->
            val textNode = findNode(root, label, description = false) ?: return@waitForResolvedValue null
            var current: AccessibilityNodeInfo? = textNode
            while (current != null) {
                if (current.isClickable) return@waitForResolvedValue current
                current = current.parent
            }
            null
        }

    private fun waitForResolvedNode(
        tag: String,
        resolver: (AccessibilityNodeInfo) -> AccessibilityNodeInfo?,
    ): AccessibilityNodeInfo = waitForResolvedValue(tag, resolver)

    private fun <T> waitForResolvedValue(
        tag: String,
        resolver: (AccessibilityNodeInfo) -> T?,
    ): T {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            val roots = buildList {
                automation.rootInActiveWindow?.let(::add)
                automation.windows.asReversed().mapNotNullTo(this) { it.root }
            }.distinct()
            for (root in roots) {
                resolver(root)?.let { return it }
            }
            SystemClock.sleep(50)
        }
        error("Accessibility node not found: $tag")
    }

    private fun findNode(
        node: AccessibilityNodeInfo,
        label: String,
        description: Boolean,
    ): AccessibilityNodeInfo? {
        if (node.isVisibleToUser) {
            val actual = (if (description) node.contentDescription else node.text)?.toString()
            if (actual == label) return node
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                findNode(child, label, description)?.let { return it }
            }
        }
        return null
    }
}
