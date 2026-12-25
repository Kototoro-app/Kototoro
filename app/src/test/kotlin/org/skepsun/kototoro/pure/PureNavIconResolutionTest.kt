package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.core.prefs.NavItem
import org.skepsun.kototoro.core.prefs.pureMainNavItems
import org.skepsun.kototoro.core.ui.widgets.premiumIconResId
import org.skepsun.kototoro.main.ui.compose.pureNavItemIconRes

/**
 * Regression test ensuring Kototoro Pure navigation chrome never passes XML `<selector>` or
 * `<animated-selector>` drawables to Compose's `painterResource(...)`, which throws
 * `IllegalArgumentException: Only VectorDrawables and rasterized asset types are supported`.
 */
class PureNavIconResolutionTest {

    private val selectorDrawables = setOf(
        R.drawable.ic_home_selector,
        R.drawable.ic_history_selector,
        R.drawable.ic_favourites_selector,
        R.drawable.ic_storage_selector,
        R.drawable.ic_explore_selector,
        R.drawable.ic_discover_selector,
        R.drawable.ic_suggestion_selector,
        R.drawable.ic_feed_selector,
        R.drawable.ic_updated_selector,
        R.drawable.ic_bookmark_selector,
    )

    @Test
    fun pureMainNavItemsResolveToConcreteVectorIcons() {
        assertEquals(4, pureMainNavItems.size)

        assertEquals(R.drawable.ic_explore_normal, pureNavItemIconRes(NavItem.EXPLORE, selected = false))
        assertEquals(R.drawable.ic_explore_checked, pureNavItemIconRes(NavItem.EXPLORE, selected = true))

        assertEquals(R.drawable.ic_heart_outline, pureNavItemIconRes(NavItem.FAVORITES, selected = false))
        assertEquals(R.drawable.ic_heart, pureNavItemIconRes(NavItem.FAVORITES, selected = true))

        assertEquals(R.drawable.ic_history, pureNavItemIconRes(NavItem.RECORDS, selected = false))
        assertEquals(R.drawable.ic_history, pureNavItemIconRes(NavItem.RECORDS, selected = true))

        assertEquals(R.drawable.ic_settings, pureNavItemIconRes(NavItem.SETTINGS, selected = false))
        assertEquals(R.drawable.ic_settings, pureNavItemIconRes(NavItem.SETTINGS, selected = true))

        pureMainNavItems.forEach { item ->
            for (selected in listOf(false, true)) {
                val resolved = pureNavItemIconRes(item, selected)
                assertFalse(
                    resolved in selectorDrawables,
                    "Pure nav item $item (selected=$selected) resolved to a selector drawable",
                )
                assertNotEquals(
                    R.drawable.ic_home,
                    resolved,
                    "Pure nav item $item (selected=$selected) unexpectedly fell back to ic_home",
                )
            }
        }
    }

    @Test
    fun allNavItemsResolveToNonSelectorIconsInPremiumIconResolver() {
        NavItem.entries.forEach { item ->
            for (selected in listOf(false, true)) {
                val resolved = premiumIconResId(item.id, selected)
                assertFalse(
                    resolved in selectorDrawables,
                    "NavItem $item (selected=$selected) resolved to a selector drawable",
                )
            }
        }
    }
}
