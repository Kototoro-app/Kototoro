package org.skepsun.kototoro.details.ui.compose

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.dev.IdleProbeActivity
import org.skepsun.kototoro.core.ui.text.AndroidUiStrings
import org.skepsun.kototoro.core.ui.text.LocalUiStrings
import org.skepsun.kototoro.details.ui.MetadataSearchSectionUiState
import org.skepsun.kototoro.scrobbling.common.domain.model.ScrobblerService
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteItem
import org.skepsun.kototoro.tracking.discovery.domain.TrackingSiteMatchResult

@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class TrackingSuggestionCardTest {
    @get:Rule val hilt = HiltAndroidRule(this)
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun normalWidth() = checkCard(360, 1f)
    @Test fun narrowLargeText() = checkCard(300, 1.5f)

    private fun checkCard(width: Int, scale: Float) {
        hilt.inject()
        val item = TrackingSiteItem(
            service = ScrobblerService.ANILIST, remoteId = 7L, title = "Monster",
            coverUrl = "android.resource://${context.packageName}/${R.drawable.ic_appwidget_shelf}",
            mediaType = "Manga", startYear = 1994,
        )
        val match = TrackingSiteMatchResult(item.service, item.remoteId, confidence = 1f, title = item.title, catalogItem = item)
        val actions = CopyOnWriteArrayList<String>()
        val cardHeightPx = AtomicInteger()
        val panel = mutableStateOf(false)
        val second = item.copy(title = "Other match", remoteId = 8L)
        val intent = Intent(context, IdleProbeActivity::class.java).putExtra("scene_recovery", true)
        ActivityScenario.launch<IdleProbeActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        CompositionLocalProvider(
                            LocalUiStrings provides AndroidUiStrings(activity),
                            LocalDensity provides Density(LocalDensity.current.density, scale),
                        ) {
                            Box(Modifier.statusBarsPadding().width(width.dp)) {
                                TrackingSuggestionRow(
                                    isRead = true,
                                    match = match, onOpenClick = { actions += "preview" },
                                    onViewAll = { actions += "all"; panel.value = scale == 1f }, onBindClick = { actions += "bind" },
                                    onIgnoreClick = { actions += it.name },
                                    modifier = Modifier.onSizeChanged { cardHeightPx.set(it.height) },
                                )
                            }
                            if (panel.value) MetadataSourceSheet(
                                initialServiceId = item.service.id,
                                suggestedSections = listOf(MetadataSearchSectionUiState(item.service, listOf(item, second))),
                                onBindSuggestion = { actions += "panel bind" }, currentOptions = emptyList(),
                                selectedOption = null, searchServices = listOf(item.service), authorizedServices = emptySet(),
                                searchQuery = item.title, searchSections = emptyList(), isLoading = false, hasSearched = false,
                                currentContent = null, unavailableText = "", scrobblingStatuses = emptyArray(),
                                busy = false, onDismissRequest = { panel.value = false }, onSelectOption = {},
                                onRemoveOption = {}, onSearchQueryChange = {}, onSearch = { actions += "search" },
                                onBindResult = { actions += "manual bind" }, onOpenResult = { actions += it.title; panel.value = false },
                                onSaveTracking = { _, _, _, _ -> },
                            )
                        }
                    }
                }
            }
            awaitNode(item.title)
            val heightDp = cardHeightPx.get() / context.resources.displayMetrics.density
            assertTrue("Compact card measured ${heightDp}dp", heightDp in 1f..(if (scale == 1f) 124f else 156f))
            click(item.title)
            click(context.getString(R.string.tracking_suggestion_all))
            if (scale == 1f) {
                click(second.title)
                assertEquals(second.title, actions.removeAt(actions.lastIndex))
            }
            click(context.getString(R.string.details_tracking_link))
            click(context.getString(android.R.string.cancel))
            assertEquals(listOf("preview", "all"), actions.toList())
            click(context.getString(R.string.more))
            click(context.getString(R.string.tracking_suggestion_disable_source))
            assertEquals("SOURCE", actions.last())
            click(context.getString(R.string.details_tracking_link))
            awaitNode(context.getString(R.string.tracking_suggestion_confirm, context.getString(item.service.titleResId)))
            click(context.getString(R.string.details_tracking_link))
            assertEquals(listOf("preview", "all", "SOURCE", "bind"), actions.toList())
        }
    }

    private fun click(label: String) {
        var node = awaitNode(label)
        while (!node.isClickable) node = requireNotNull(node.parent) { "Not clickable: $label" }
        assertTrue(label, node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        instrumentation.waitForIdleSync()
        instrumentation.uiAutomation.waitForIdle(150, 3000)
    }

    private fun awaitNode(label: String): AccessibilityNodeInfo {
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
            return null
        }
        val deadline = SystemClock.uptimeMillis() + 5000
        while (SystemClock.uptimeMillis() < deadline) {
            find(instrumentation.uiAutomation.rootInActiveWindow)?.let { return it }
            SystemClock.sleep(100)
        }
        error("Missing action: $label")
    }
}
