package org.skepsun.kototoro.main.ui

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.core.prefs.AppSettings
import org.skepsun.kototoro.explore.ui.model.BrowseGroupTab
import org.skepsun.kototoro.parsers.model.ContentType
import org.skepsun.kototoro.search.ui.suggestion.SearchSuggestionViewModel

class MainChromeControllerTest {

    private val settings = mockk<AppSettings>(relaxed = true) {
        every { isShowContentTypeFilter } returns true
        every { isShowSourceTagFilter } returns true
        every { isShowLanguagePresetFilter } returns true
    }
    private val suggestions = mockk<SearchSuggestionViewModel>(relaxed = true)
    private val controller = MainChromeController(settings, suggestions) { error("no view needed") }

    private fun page(tab: BrowseGroupTab) = mockk<SearchBarFilterCallback>(relaxed = true) {
        every { getSelectedContentType() } returns tab
        every { getSelectedSourceTags() } returns emptySet()
        every { getSourceTagEntries() } returns emptyList()
        every { isContentTypeFilterVisible() } returns true
        every { getFilterPanelContent() } returns null
    }

    @Test
    fun `a page leaving after the next one took over changes nothing`() {
        val leaving = page(BrowseGroupTab.Content)
        val entering = page(BrowseGroupTab.Novel)
        controller.setActiveFilterCallback(leaving)
        controller.setActiveFilterCallback(entering)

        controller.clearActiveFilterCallback(leaving)

        assertSame(entering, controller.currentFilterCallback)
        assertEquals(ContentType.NOVEL, controller.activeFilterContentType)
        verify(exactly = 1) { entering.getFilterPanelContent() }
    }

    @Test
    fun `a page leaving on top hands the filters back`() {
        val below = page(BrowseGroupTab.Content)
        val top = page(BrowseGroupTab.Novel)
        controller.setActiveFilterCallback(below)
        controller.setActiveFilterCallback(top)

        controller.clearActiveFilterCallback(top)

        assertSame(below, controller.currentFilterCallback)
        assertEquals(ContentType.MANGA, controller.activeFilterContentType)
    }

    @Test
    fun `the last page leaving clears the filters`() {
        val only = page(BrowseGroupTab.Novel)
        controller.setActiveFilterCallback(only)

        controller.clearActiveFilterCallback(only)

        assertNull(controller.currentFilterCallback)
        assertNull(controller.activeFilterContentType)
    }
}
