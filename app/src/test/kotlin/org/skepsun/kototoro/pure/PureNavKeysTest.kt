package org.skepsun.kototoro.pure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.skepsun.kototoro.R
import org.skepsun.kototoro.main.ui.compose.bottomNavItemIdForTopLevelKey
import org.skepsun.kototoro.main.ui.compose.topLevelKeyForBottomNavItem
import org.skepsun.kototoro.main.ui.navigation3.ExploreNavKey
import org.skepsun.kototoro.main.ui.navigation3.FavoritesNavKey
import org.skepsun.kototoro.main.ui.navigation3.RecordsNavKey
import org.skepsun.kototoro.main.ui.navigation3.SettingsNavKey
import org.skepsun.kototoro.main.ui.navigation3.allTopLevelNavKeys
import org.skepsun.kototoro.main.ui.navigation3.decodeTopLevelNavKey
import org.skepsun.kototoro.main.ui.navigation3.encodeTopLevelNavKey

class PureNavKeysTest {

    @Test
    fun pureNavKeysAreRegisteredAndRoundTrip() {
        assertTrue(RecordsNavKey in allTopLevelNavKeys)
        assertTrue(SettingsNavKey in allTopLevelNavKeys)
        assertEquals("records", encodeTopLevelNavKey(RecordsNavKey))
        assertEquals("settings", encodeTopLevelNavKey(SettingsNavKey))
        assertEquals(RecordsNavKey, decodeTopLevelNavKey("records"))
        assertEquals(SettingsNavKey, decodeTopLevelNavKey("settings"))
    }

    @Test
    fun pureNavIdsMapBidirectionallyToTopLevelKeys() {
        assertEquals(ExploreNavKey, topLevelKeyForBottomNavItem(R.id.nav_explore))
        assertEquals(FavoritesNavKey, topLevelKeyForBottomNavItem(R.id.nav_favorites))
        assertEquals(RecordsNavKey, topLevelKeyForBottomNavItem(R.id.nav_records))
        assertEquals(SettingsNavKey, topLevelKeyForBottomNavItem(R.id.nav_settings))
        assertEquals(R.id.nav_records, bottomNavItemIdForTopLevelKey(RecordsNavKey))
        assertEquals(R.id.nav_settings, bottomNavItemIdForTopLevelKey(SettingsNavKey))
    }
}
