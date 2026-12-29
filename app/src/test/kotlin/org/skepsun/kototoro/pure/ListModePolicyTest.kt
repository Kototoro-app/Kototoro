package org.skepsun.kototoro.pure

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.ListMode
import org.skepsun.kototoro.core.prefs.ListModePolicy
import org.skepsun.kototoro.list.ui.ListDisplaySection
import org.skepsun.kototoro.main.ui.compose.KototoroTopBarMenuAction
import org.skepsun.kototoro.main.ui.compose.PureRecordsFilter
import org.skepsun.kototoro.main.ui.compose.PureRecordsPolicy
import org.skepsun.kototoro.main.ui.compose.inlineTopBarActions
import org.skepsun.kototoro.main.ui.compose.resolveTopBarDisplayOptionsCapabilities
import org.skepsun.kototoro.main.ui.compose.shouldHidePureTopBarActions
import org.skepsun.kototoro.main.ui.navigation3.DiscoverNavKey
import org.skepsun.kototoro.main.ui.navigation3.ExploreNavKey
import org.skepsun.kototoro.main.ui.navigation3.FavoritesNavKey
import org.skepsun.kototoro.main.ui.navigation3.HistoryNavKey
import org.skepsun.kototoro.main.ui.navigation3.LocalNavKey
import org.skepsun.kototoro.main.ui.navigation3.RecordsNavKey
import org.skepsun.kototoro.main.ui.navigation3.SettingsNavKey
import org.skepsun.kototoro.main.ui.navigation3.SuggestionsNavKey
import org.skepsun.kototoro.main.ui.navigation3.UpdatedNavKey

/** The rules of both editions; they do not depend on the flavor under test. */
class ListModePolicyTest {

    private val pure = ListModePolicy.of(isPure = true)
    private val standard = ListModePolicy.of(isPure = false)

    @Test
    fun `pure offers four layouts and standard all six`() {
        pure.modes shouldBe listOf(ListMode.LIST, ListMode.DETAILED_LIST, ListMode.GRID, ListMode.COMPACT_GRID)
        standard.modes shouldBe ListMode.entries
    }

    @Test
    fun `pure maps movie layouts and standard keeps every layout`() {
        pure.normalize(ListMode.MOVIE_GRID) shouldBe ListMode.GRID
        pure.normalize(ListMode.COMPACT_MOVIE_GRID) shouldBe ListMode.COMPACT_GRID
        pure.modes.forEach { pure.normalize(it) shouldBe it }
        ListMode.entries.forEach { standard.normalize(it) shouldBe it }
    }

    @Test
    fun `defaults and fallbacks of both editions`() {
        ListDisplaySection.entries.forEach { section ->
            pure.resolve(section, own = null, general = ListMode.LIST) shouldBe ListMode.COMPACT_GRID
            standard.resolve(section, own = null, general = null) shouldBe ListMode.GRID
            standard.resolve(section, own = null, general = ListMode.LIST) shouldBe
                if (section == ListDisplaySection.BROWSE) ListMode.GRID else ListMode.LIST
        }
        standard.resolve(null, own = null, general = ListMode.MOVIE_GRID) shouldBe ListMode.MOVIE_GRID
    }

    @Test
    fun `pure hides the size slider in list layouts and standard always shows it`() {
        ListMode.entries.forEach { mode ->
            pure.showsGridSize(supportsModes = true, mode = mode) shouldBe mode.isGrid
            // A page without a layout choice does not follow the layout, so its slider stays.
            pure.showsGridSize(supportsModes = false, mode = mode) shouldBe true
            standard.showsGridSize(supportsModes = true, mode = mode) shouldBe true
        }
    }

    @Test
    fun `pure offers layouts on every list page but not on the browse rails`() {
        listOf(FavoritesNavKey, HistoryNavKey, UpdatedNavKey, SuggestionsNavKey, LocalNavKey).forEach { key ->
            val capabilities = resolveTopBarDisplayOptionsCapabilities(key, isPureEdition = true)
            capabilities.supportsDisplayModeMenu shouldBe true
            capabilities.supportsGridSizeSlider shouldBe true
        }
        listOf(ExploreNavKey, DiscoverNavKey).forEach { key ->
            resolveTopBarDisplayOptionsCapabilities(key, isPureEdition = true).supportsDisplayModeMenu shouldBe false
            resolveTopBarDisplayOptionsCapabilities(key, isPureEdition = false).supportsDisplayModeMenu shouldBe true
        }
    }

    @Test
    fun `records and settings stay without the overflow menu and only page actions become buttons`() {
        shouldHidePureTopBarActions(RecordsNavKey, isPureEdition = true) shouldBe true
        shouldHidePureTopBarActions(SettingsNavKey, isPureEdition = true) shouldBe true

        val actions = listOf(KototoroTopBarMenuAction(titleRes = 1, iconRes = 2) {})
        inlineTopBarActions(showMoreActions = false, actions = actions).map { it.iconRes } shouldBe listOf(2)
        inlineTopBarActions(showMoreActions = false, actions = emptyList()) shouldBe emptyList()
        inlineTopBarActions(showMoreActions = true, actions = actions) shouldBe emptyList()
    }

    @Test
    fun `records segments use the options of the pages they replace`() {
        PureRecordsFilter.entries.associateWith(PureRecordsPolicy::displaySectionOf) shouldBe mapOf(
            PureRecordsFilter.ALL to ListDisplaySection.FEED,
            PureRecordsFilter.HISTORY to ListDisplaySection.HISTORY,
            PureRecordsFilter.BOOKMARKS to ListDisplaySection.FEED,
            PureRecordsFilter.UPDATES to ListDisplaySection.UPDATED,
            PureRecordsFilter.DOWNLOADS to ListDisplaySection.LOCAL,
        )
    }
}
